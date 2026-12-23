package moe.chenxy.oppopods.artwork.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.Rect
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import com.google.android.filament.Colors
import com.google.android.filament.Engine
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.SwapChainFlags
import com.google.android.filament.Texture
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.MaterialProvider
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import moe.chenxy.oppopods.OppoPodsApp
import moe.chenxy.oppopods.artwork.BAKED_ANIM_FORMAT_VERSION
import moe.chenxy.oppopods.artwork.PodImagePrefs
import moe.chenxy.oppopods.artwork.PodImageResource
import moe.chenxy.oppopods.artwork.VfxModel
import moe.chenxy.oppopods.artwork.isArtworkWebp
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Offscreen Filament baker that renders a `.vfxms` 3D earbud model once into a
 * lightweight ZIP archive of transparent WebP turnaround + emergence frames for Xiaomi's native popup.
 */
internal object PodModelFrameBaker {
    private const val TAG = "OppoPods-FrameBaker"
    const val FORMAT_VERSION = BAKED_ANIM_FORMAT_VERSION
    const val DEFAULT_SIZE_PX = 420
    const val DEFAULT_FRAME_COUNT = 54
    const val DEFAULT_INTERVAL_MS = 33
    internal const val TURNAROUND_FRAMES_WITH_EMERGE = 28
    private const val TURNAROUND_FRAMES_MODEL_ONLY = 33
    private const val DEFAULT_DISTANCE = 3.35f
    private const val APPROACH_DISTANCE = 3.10f
    private const val MODEL_ONLY_ZOOM_DISTANCE = 2.40f
    private const val DEFAULT_PITCH_DEGREES = 8f
    private const val DEFAULT_TARGET_Y = 0.0
    private const val WEBP_QUALITY = 90

    private val bakerExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "OppoPods-ModelBaker").apply { isDaemon = true }
    }
    private val bakerDispatcher = bakerExecutor.asCoroutineDispatcher()

    suspend fun bakeForEarphone(
        context: Context,
        prefs: SharedPreferences,
        service: XposedService?,
        address: String,
        productId: String,
        color: Int,
        modelFile: File,
        requestedAt: Long,
    ): Boolean = withContext(bakerDispatcher) {
        if (!modelFile.isFile) return@withContext false
        val existing = PodImagePrefs.find(prefs, address)
        if (existing?.animFile(productId, color) != null) return@withContext true

        val leftBytes = existing?.imageFile(PodImageResource.LEFT)?.let { file ->
            runCatching { file.readBytes() }.getOrNull()
        }
        val rightBytes = existing?.imageFile(PodImageResource.RIGHT)?.let { file ->
            runCatching { file.readBytes() }.getOrNull()
        }
        val modelBytes = modelFile.readBytes()
        val isWebpModel = isArtworkWebp(modelBytes)
        val bytes = runCatching {
            if (isWebpModel) {
                // 动态或静态 WebP 模型图直接解析帧容器并烘焙为原生弹窗两段式帧序列
                WebpAnimFrameBaker.bakeWebpToZipBytes(
                    bytes = modelBytes,
                    leftBytes = leftBytes,
                    rightBytes = rightBytes,
                )
            } else {
                val vfxModel = checkNotNull(VfxModel.parse(modelBytes)) {
                    "Invalid VfxModel file: ${modelFile.name}"
                }
                bakeModelToZipBytes(
                    model = vfxModel,
                    leftBytes = leftBytes,
                    rightBytes = rightBytes,
                )
            }
        }.onFailure {
            Log.w(TAG, "Failed baking frame sequence for $address ($productId/$color, webp=$isWebpModel)", it)
        }.getOrNull() ?: return@withContext false

        val saved = PodImagePrefs.saveModelAnimation(
            context = context,
            prefs = prefs,
            service = service ?: OppoPodsApp.xposedService,
            address = address,
            productId = productId,
            color = color,
            animVersion = FORMAT_VERSION,
            bytes = bytes,
            requestedAt = requestedAt,
        )
        if (saved) {
            Log.i(TAG, "Baked ${DEFAULT_FRAME_COUNT}x${DEFAULT_SIZE_PX}px frames (${bytes.size / 1024}KB) for $address")
            runCatching {
                context.sendBroadcast(Intent(OppoPodsAction.ACTION_CONFIG_CHANGED).apply {
                    setPackage("com.xiaomi.bluetooth")
                })
            }
        }
        saved
    }

    suspend fun bakeMissingCachedModels(context: Context) {
        val prefs = context.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
        val service = OppoPodsApp.xposedService
        val candidates = PodImagePrefs.load(prefs).filter { earphone ->
            val model = earphone.modelArtwork ?: return@filter false
            File(model.path).isFile && earphone.animFile(model.productId, model.color) == null
        }
        if (candidates.isEmpty()) return
        val now = System.currentTimeMillis()
        for (earphone in candidates) {
            val model = earphone.modelArtwork ?: continue
            val file = File(model.path)
            if (!file.isFile) continue
            if (PodImagePrefs.clearedAt(prefs, earphone.address) >= now) continue
            bakeForEarphone(
                context = context,
                prefs = prefs,
                service = service,
                address = earphone.address,
                productId = model.productId,
                color = model.color,
                modelFile = file,
                requestedAt = now,
            )
        }
    }

    internal fun bakeModelToZipBytes(
        model: VfxModel,
        sizePx: Int = DEFAULT_SIZE_PX,
        frameCount: Int = DEFAULT_FRAME_COUNT,
        intervalMs: Int = DEFAULT_INTERVAL_MS,
        flipVertically: Boolean = false,
        leftBytes: ByteArray? = null,
        rightBytes: ByteArray? = null,
    ): ByteArray {
        require(sizePx in 64..1024) { "Unsupported sizePx: $sizePx" }
        require(frameCount in 12..180) { "Unsupported frameCount: $frameCount" }
        require(intervalMs in 10..200) { "Unsupported intervalMs: $intervalMs" }

        val leftBud = leftBytes?.let(::decodeAndTrimBud)
        val rightBud = rightBytes?.let(::decodeAndTrimBud)
        val hasBudOverlay = leftBud != null || rightBud != null
        val turnaroundCount = if (hasBudOverlay) {
            minOf(TURNAROUND_FRAMES_WITH_EMERGE, frameCount - 4).coerceAtLeast(2)
        } else {
            minOf(TURNAROUND_FRAMES_MODEL_ONLY, frameCount - 2).coerceAtLeast(2)
        }

        VfxSceneHelper.ensureInitialized()
        val readbackThread = HandlerThread("VfxFrameReadback").apply { start() }
        val readbackHandler = Handler(readbackThread.looper)

        var engine: Engine? = null
        var swapChain: SwapChain? = null
        var renderer: Renderer? = null
        var scene: Scene? = null
        var view: View? = null
        var cameraEntity = 0
        var lightEntity = 0
        var materialProvider: MaterialProvider? = null
        var assetLoader: AssetLoader? = null
        var resourceLoader: ResourceLoader? = null
        var asset: FilamentAsset? = null
        var indirectLight: IndirectLight? = null
        var indirectLightCubemap: Texture? = null
        var frontCaseBitmap: Bitmap? = null

        try {
            val eng = Engine.create().also { engine = it }
            val sc = eng.createSwapChain(
                sizePx,
                sizePx,
                SwapChainFlags.CONFIG_TRANSPARENT or SwapChainFlags.CONFIG_READABLE,
            ).also { swapChain = it }
            val ren = eng.createRenderer().also { renderer = it }
            val scn = eng.createScene().also { scene = it }
            cameraEntity = eng.entityManager.create()
            val camera = eng.createCamera(cameraEntity).apply {
                setExposure(16f, 0.008f, 100f)
            }
            val filView = eng.createView().apply {
                setScene(scn)
                setCamera(camera)
                viewport = Viewport(0, 0, sizePx, sizePx)
            }.also { view = it }
            VfxSceneHelper.configureTranslucentView(filView, ren, model.config)

            val matProvider = UbershaderProvider(eng).also { materialProvider = it }
            val loader = AssetLoader(eng, matProvider, eng.entityManager).also { assetLoader = it }
            val glbAsset = checkNotNull(loader.createAsset(VfxSceneHelper.directBuffer(model.opaqueGlb()))) {
                "Could not load Filament GLB asset"
            }.also { asset = it }
            val resLoader = ResourceLoader(eng, true).also { resourceLoader = it }
            resLoader.loadResources(glbAsset)
            glbAsset.releaseSourceData()

            populateScene(eng, scn, glbAsset)
            check(glbAsset.renderableEntities.isNotEmpty()) { "Model has no renderable entities" }
            VfxSceneHelper.applyUnitCubeTransform(eng, glbAsset, model.config.modelScale)

            model.ibl?.let { iblBytes ->
                val bundle = VfxSceneHelper.createIndirectLightBundle(eng, iblBytes, model.config)
                indirectLightCubemap = bundle.cubemap
                bundle.indirectLight?.let { il ->
                    indirectLight = il
                    scn.indirectLight = il
                }
            }
            VfxSceneHelper.applyMaterials(glbAsset, model.config)

            lightEntity = eng.entityManager.create()
            val cct = Colors.cct(6500f, null)
            LightManager.Builder(LightManager.Type.SUN)
                .color(cct[0], cct[1], cct[2])
                .intensity(100_000f)
                .direction(0f, -1f, 0f)
                .castShadows(true)
                .build(eng, lightEntity)
            scn.addEntity(lightEntity)
            VfxSceneHelper.applyDirectionalLight(eng, lightEntity, model.config)

            val animator = runCatching { glbAsset.instance.animator }.getOrNull()
                ?.takeIf { it.animationCount > 0 }
            val animDuration = animator?.getAnimationDuration(0)?.coerceAtLeast(0f) ?: 0f

            val pixelBuffer = ByteBuffer.allocateDirect(sizePx * sizePx * 4)
            val rawBitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val flipMatrix = if (flipVertically) Matrix().apply { postScale(1f, -1f) } else null
            var frameTimeNanos = 16_666_667L
            val frameIntervalNanos = intervalMs.toLong() * 1_000_000L

            // Warm up pipeline / IBL cubemaps / SSAO before capturing frame 0.
            VfxSceneHelper.positionOrbitCamera(
                camera = camera,
                width = sizePx,
                height = sizePx,
                distance = DEFAULT_DISTANCE,
                yawDegrees = 0f,
                pitchDegrees = DEFAULT_PITCH_DEGREES,
                targetY = DEFAULT_TARGET_Y,
            )
            repeat(2) {
                if (beginFrameWithRetry(ren, sc, frameTimeNanos)) {
                    ren.render(filView)
                    ren.endFrame()
                    eng.flushAndWait()
                }
                frameTimeNanos += frameIntervalNanos
            }

            val archiveOut = ByteArrayOutputStream(frameCount * 18 * 1024)
            val frameOut = ByteArrayOutputStream(32 * 1024)
            ZipOutputStream(archiveOut).use { zip ->
                zip.setLevel(Deflater.NO_COMPRESSION)
                val renderFramesCount = if (hasBudOverlay) turnaroundCount else frameCount

                for (index in 0 until renderFramesCount) {
                    val yaw: Float
                    val distance: Float
                    val pitch: Float
                    val targetY: Double
                    val gltfProgress: Float
                    if (index < turnaroundCount) {
                        val turnProgress = index.toFloat() / (turnaroundCount - 1).toFloat()
                        val eased = VfxSceneHelper.easeInOutCubic(turnProgress)
                        yaw = 360f * eased
                        distance = lerp(DEFAULT_DISTANCE, APPROACH_DISTANCE, eased)
                        pitch = DEFAULT_PITCH_DEGREES
                        targetY = DEFAULT_TARGET_Y
                        gltfProgress = turnProgress
                    } else {
                        val zoomFrac = (index - turnaroundCount + 1).toFloat() /
                            (frameCount - turnaroundCount).toFloat()
                        val zoomEase = easeOutCubic(zoomFrac)
                        yaw = 0f
                        distance = lerp(APPROACH_DISTANCE, MODEL_ONLY_ZOOM_DISTANCE, zoomEase)
                        pitch = lerp(DEFAULT_PITCH_DEGREES, 2f, zoomEase)
                        targetY = lerp(0f, 0.08f, zoomEase).toDouble()
                        gltfProgress = 1f
                    }

                    if (animator != null && animDuration > 0f) {
                        animator.applyAnimation(0, animDuration * gltfProgress)
                        animator.updateBoneMatrices()
                    }
                    VfxSceneHelper.positionOrbitCamera(
                        camera = camera,
                        width = sizePx,
                        height = sizePx,
                        distance = distance,
                        yawDegrees = yaw,
                        pitchDegrees = pitch,
                        targetY = targetY,
                    )

                    check(beginFrameWithRetry(ren, sc, frameTimeNanos)) {
                        "Filament renderer did not begin offscreen frame $index"
                    }
                    ren.render(filView)
                    val latch = CountDownLatch(1)
                    pixelBuffer.clear()
                    val descriptor = Texture.PixelBufferDescriptor(
                        pixelBuffer,
                        Texture.Format.RGBA,
                        Texture.Type.UBYTE,
                        1,
                        0,
                        0,
                        0,
                        readbackHandler,
                    ) {
                        latch.countDown()
                    }
                    ren.readPixels(0, 0, sizePx, sizePx, descriptor)
                    ren.endFrame()
                    eng.flushAndWait()
                    check(latch.await(5, TimeUnit.SECONDS)) {
                        "Timed out reading back offscreen frame $index"
                    }

                    pixelBuffer.rewind()
                    rawBitmap.copyPixelsFromBuffer(pixelBuffer)
                    val encodedSource = if (flipMatrix != null) {
                        Bitmap.createBitmap(rawBitmap, 0, 0, sizePx, sizePx, flipMatrix, false)
                    } else {
                        rawBitmap
                    }
                    try {
                        if (hasBudOverlay && index == turnaroundCount - 1) {
                            frontCaseBitmap = encodedSource.copy(Bitmap.Config.ARGB_8888, false)
                        }
                        writeEncodedFrame(zip, frameOut, index, encodedSource)
                    } finally {
                        if (encodedSource !== rawBitmap) encodedSource.recycle()
                    }
                    frameTimeNanos += frameIntervalNanos
                }

                val capturedFrontCase = frontCaseBitmap
                if (hasBudOverlay && capturedFrontCase != null && turnaroundCount < frameCount) {
                    writeBudEmergenceFrames(
                        zip = zip,
                        frameOut = frameOut,
                        startIndex = turnaroundCount,
                        totalFrames = frameCount,
                        sizePx = sizePx,
                        frontCase = capturedFrontCase,
                        leftBud = leftBud,
                        rightBud = rightBud,
                    )
                }

                val manifest = JSONObject().apply {
                    put("version", FORMAT_VERSION)
                    put("frameCount", frameCount)
                    put("intervalMs", intervalMs)
                    put("frameIntervalMs", intervalMs)
                    put("width", sizePx)
                    put("height", sizePx)
                    put("loopStartFrame", 0)
                }
                zip.putNextEntry(ZipEntry("manifest.json"))
                zip.write(manifest.toString().toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            rawBitmap.recycle()
            return archiveOut.toByteArray()
        } finally {
            frontCaseBitmap?.recycle()
            leftBud?.recycle()
            rightBud?.recycle()
            val eng = engine
            if (eng != null) {
                runCatching { scene?.indirectLight = null }
                runCatching { indirectLight?.let(eng::destroyIndirectLight) }
                runCatching { indirectLightCubemap?.let(eng::destroyTexture) }
                runCatching {
                    asset?.let { a ->
                        scene?.removeEntities(a.entities)
                        assetLoader?.destroyAsset(a)
                    }
                }
                runCatching { assetLoader?.destroy() }
                runCatching { resourceLoader?.destroy() }
                runCatching { materialProvider?.destroy() }
                if (lightEntity != 0) {
                    runCatching { scene?.remove(lightEntity) }
                    runCatching { eng.destroyEntity(lightEntity) }
                    runCatching { eng.entityManager.destroy(lightEntity) }
                }
                if (cameraEntity != 0) {
                    runCatching { eng.destroyCameraComponent(cameraEntity) }
                    runCatching { eng.entityManager.destroy(cameraEntity) }
                }
                runCatching { view?.let(eng::destroyView) }
                runCatching { scene?.let(eng::destroyScene) }
                runCatching { renderer?.let(eng::destroyRenderer) }
                runCatching { swapChain?.let(eng::destroySwapChain) }
                runCatching { eng.destroy() }
            }
            readbackThread.quitSafely()
        }
    }

    internal fun writeEncodedFrame(
        zip: ZipOutputStream,
        frameOut: ByteArrayOutputStream,
        index: Int,
        bitmap: Bitmap,
    ) {
        frameOut.reset()
        check(bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, WEBP_QUALITY, frameOut)) {
            "Failed encoding WebP frame $index"
        }
        val entryName = "frame_%03d.webp".format(index)
        zip.putNextEntry(ZipEntry(entryName))
        zip.write(frameOut.toByteArray())
        zip.closeEntry()
    }

    /**
     * Composites the second act: earbuds rising out of the front open-case rim while
     * the 3D charging case smoothly recedes beneath them before the UI crossfade triggers.
     */
    internal fun writeBudEmergenceFrames(
        zip: ZipOutputStream,
        frameOut: ByteArrayOutputStream,
        startIndex: Int,
        totalFrames: Int,
        sizePx: Int,
        frontCase: Bitmap,
        leftBud: Bitmap?,
        rightBud: Bitmap?,
    ) {
        val emergeCount = totalFrames - startIndex
        val stopFrameIndex = totalFrames - totalFrames / 6
        val peakStep = (stopFrameIndex - startIndex).coerceIn(4, emergeCount - 1)
        val caseBounds = computeOpaqueBounds(frontCase)
        val rimY0 = caseBounds.top + caseBounds.height() * 0.44f

        val heroBudH = sizePx * 0.46f
        val leftHeroW = leftBud?.let { heroBudH * it.width / it.height.coerceAtLeast(1) } ?: 0f
        val rightHeroW = rightBud?.let { heroBudH * it.width / it.height.coerceAtLeast(1) } ?: 0f
        val gap = if (leftBud != null && rightBud != null) sizePx * 0.06f else 0f
        val pairWidth = leftHeroW + rightHeroW + gap
        val targetCxL = sizePx * 0.5f - pairWidth * 0.5f + leftHeroW * 0.5f
        val targetCxR = sizePx * 0.5f + pairWidth * 0.5f - rightHeroW * 0.5f
        val singleCx = sizePx * 0.5f

        val startCxL = if (rightBud != null) sizePx * 0.305f else singleCx
        val startCxR = if (leftBud != null) sizePx * 0.695f else singleCx
        val startCy = rimY0 + heroBudH * 0.25f
        val heroCy = sizePx * 0.46f

        val canvasBitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        val casePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val budPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val caseMatrix = Matrix()
        val budMatrix = Matrix()
        val center = sizePx * 0.5f

        try {
            for (step in 0 until emergeCount) {
                val frameIndex = startIndex + step
                val progress = ((step + 1).toFloat() / (peakStep + 1).toFloat()).coerceIn(0f, 1f)
                val budEase = easeOutCubic(progress)
                val caseEase = easeOutCubic(progress)

                val caseScale = lerp(1.0f, 0.76f, caseEase)
                val caseShiftY = sizePx * 0.23f * caseEase
                val caseAlpha = 1.0f - smoothstep(0.32f, 0.68f, progress)

                val curScale = lerp(0.50f, 1.0f, budEase)
                val budAlpha = smoothstep(0.0f, 0.14f, progress)
                val arcPhase = (progress / 0.88f).coerceIn(0f, 1f)
                val arcLift = sizePx * 0.12f * sin(PI.toFloat() * arcPhase)
                val hoverY = if (step > peakStep) {
                    sin((step - peakStep).toFloat() * 0.55f) * sizePx * 0.004f
                } else {
                    0f
                }
                val curCy = lerp(startCy, heroCy, budEase) - arcLift + hoverY

                canvas.drawColor(0, PorterDuff.Mode.CLEAR)
                caseMatrix.reset()
                caseMatrix.postScale(caseScale, caseScale, center, center)
                caseMatrix.postTranslate(0f, caseShiftY)

                if (caseAlpha > 0.01f) {
                    casePaint.alpha = (caseAlpha * 255f).roundToInt().coerceIn(0, 255)
                    canvas.save()
                    canvas.concat(caseMatrix)
                    if (progress < 0.34f) {
                        // Draw open upper half behind emerging buds while front shell still occludes stems.
                        canvas.clipRect(0f, 0f, sizePx.toFloat(), rimY0)
                    }
                    canvas.drawBitmap(frontCase, 0f, 0f, casePaint)
                    canvas.restore()
                }

                budPaint.alpha = (budAlpha * 255f).roundToInt().coerceIn(0, 255)
                if (leftBud != null) {
                    val cx = lerp(startCxL, if (rightBud != null) targetCxL else singleCx, budEase)
                    val angle = lerp(-10f, 0f, budEase)
                    drawTransformedBud(canvas, leftBud, budMatrix, budPaint, heroBudH * curScale, cx, curCy, angle)
                }
                if (rightBud != null) {
                    val cx = lerp(startCxR, if (leftBud != null) targetCxR else singleCx, budEase)
                    val angle = lerp(10f, 0f, budEase)
                    drawTransformedBud(canvas, rightBud, budMatrix, budPaint, heroBudH * curScale, cx, curCy, angle)
                }

                if (caseAlpha > 0.01f && progress < 0.34f) {
                    canvas.save()
                    canvas.concat(caseMatrix)
                    canvas.clipRect(0f, rimY0, sizePx.toFloat(), sizePx.toFloat())
                    canvas.drawBitmap(frontCase, 0f, 0f, casePaint)
                    canvas.restore()
                }

                writeEncodedFrame(zip, frameOut, frameIndex, canvasBitmap)
            }
        } finally {
            canvasBitmap.recycle()
        }
    }

    private fun drawTransformedBud(
        canvas: Canvas,
        bud: Bitmap,
        matrix: Matrix,
        paint: Paint,
        targetHeight: Float,
        centerX: Float,
        centerY: Float,
        tiltDegrees: Float,
    ) {
        val scale = targetHeight / bud.height.coerceAtLeast(1).toFloat()
        matrix.reset()
        matrix.postTranslate(-bud.width * 0.5f, -bud.height * 0.5f)
        matrix.postScale(scale, scale)
        if (tiltDegrees != 0f) matrix.postRotate(tiltDegrees)
        matrix.postTranslate(centerX, centerY)
        canvas.drawBitmap(bud, matrix, paint)
    }

    internal fun decodeAndTrimBud(bytes: ByteArray): Bitmap? {
        val decoded = runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }.getOrNull()
            ?: return null
        val bounds = computeOpaqueBounds(decoded)
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            decoded.recycle()
            return null
        }
        if (bounds.left == 0 && bounds.top == 0 &&
            bounds.width() == decoded.width && bounds.height() == decoded.height
        ) {
            return decoded
        }
        return try {
            Bitmap.createBitmap(decoded, bounds.left, bounds.top, bounds.width(), bounds.height())
        } finally {
            decoded.recycle()
        }
    }

    internal fun computeOpaqueBounds(bitmap: Bitmap): Rect {
        val w = bitmap.width
        val h = bitmap.height
        val row = IntArray(w)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if ((row[x] ushr 24) > 8) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        return if (maxX >= minX && maxY >= minY) {
            Rect(minX, minY, maxX + 1, maxY + 1)
        } else {
            Rect(0, 0, w, h)
        }
    }

    internal fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction

    internal fun easeOutCubic(t: Float): Float {
        val clamped = t.coerceIn(0f, 1f)
        val inv = 1f - clamped
        return 1f - inv * inv * inv
    }

    internal fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
        if (edge1 <= edge0) return if (x >= edge1) 1f else 0f
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun beginFrameWithRetry(renderer: Renderer, swapChain: SwapChain, startNanos: Long): Boolean {
        var timestamp = startNanos
        repeat(4) {
            if (renderer.beginFrame(swapChain, timestamp)) return true
            timestamp += 16_666_667L
        }
        return false
    }

    private fun populateScene(engine: Engine, scene: Scene, asset: FilamentAsset) {
        val renderables = engine.renderableManager
        val buffer = IntArray(128)
        while (true) {
            val count = asset.popRenderables(buffer)
            if (count == 0) break
            val entities = buffer.copyOf(count)
            for (entity in entities) {
                val instance = renderables.getInstance(entity)
                renderables.setScreenSpaceContactShadows(instance, true)
            }
            scene.addEntities(entities)
        }
        scene.addEntities(asset.lightEntities)
    }
}
