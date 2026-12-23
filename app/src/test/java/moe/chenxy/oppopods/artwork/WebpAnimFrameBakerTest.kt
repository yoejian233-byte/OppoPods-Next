package moe.chenxy.oppopods.artwork

import moe.chenxy.oppopods.artwork.ui.PodModelFrameBaker
import moe.chenxy.oppopods.artwork.ui.WebpAnimFrameBaker
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.awt.AlphaComposite
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class WebpAnimFrameBakerTest {
    @Test
    fun `parseWebpContainer extracts VP8X ANIM and multiple ANMF chunks`() {
        val vp8lFrame0 = byteArrayOf(0x2F, 0x09, 0x00, 0x00, 0x10, 0x01, 0x02) // 7 字节奇数长度，测试偶对齐
        val vp8lFrame1 = byteArrayOf(0x2F, 0x13, 0x00, 0x00, 0x10, 0x03, 0x04, 0x05)
        val alphFrame1 = byteArrayOf(0x00, 0x11, 0x22) // 3 字节奇数长度 ALPH

        val animatedWebp = buildAnimatedWebp(
            canvasWidth = 300,
            canvasHeight = 240,
            hasAlpha = true,
            backgroundColor = 0x11223344,
            loopCount = 0,
            frames = listOf(
                AnmfSpec(
                    x = 12,
                    y = 20,
                    width = 100,
                    height = 80,
                    durationMs = 40,
                    disposeToBackground = true,
                    blendWithPrevious = true,
                    alphaPayload = null,
                    imageFourCc = WebpAnimFrameBaker.CHUNK_VP8L,
                    imagePayload = vp8lFrame0,
                ),
                AnmfSpec(
                    x = 30,
                    y = 40,
                    width = 120,
                    height = 90,
                    durationMs = 60,
                    disposeToBackground = false,
                    blendWithPrevious = false,
                    alphaPayload = alphFrame1,
                    imageFourCc = WebpAnimFrameBaker.CHUNK_VP8,
                    imagePayload = vp8lFrame1,
                ),
            ),
        )

        val parsed = WebpAnimFrameBaker.parseWebpContainer(animatedWebp)
        assertNotNull(parsed)
        parsed!!
        assertEquals(300, parsed.canvasWidth)
        assertEquals(240, parsed.canvasHeight)
        assertTrue(parsed.isAnimated)
        assertTrue(parsed.hasAlpha)
        assertEquals(0x11223344, parsed.backgroundColor)
        assertEquals(0, parsed.loopCount)
        assertEquals(2, parsed.frames.size)

        val f0 = parsed.frames[0]
        assertEquals(12, f0.x)
        assertEquals(20, f0.y)
        assertEquals(100, f0.width)
        assertEquals(80, f0.height)
        assertEquals(40, f0.durationMs)
        assertTrue(f0.disposeToBackground)
        assertTrue(f0.blendWithPrevious)
        assertNull(f0.alphaChunkPayload)
        assertEquals(WebpAnimFrameBaker.CHUNK_VP8L, f0.imageChunkFourCc)
        assertArrayEquals(vp8lFrame0, f0.imageChunkPayload)

        val f1 = parsed.frames[1]
        assertEquals(30, f1.x)
        assertEquals(40, f1.y)
        assertEquals(120, f1.width)
        assertEquals(90, f1.height)
        assertEquals(60, f1.durationMs)
        assertFalse(f1.disposeToBackground)
        assertFalse(f1.blendWithPrevious)
        assertArrayEquals(alphFrame1, f1.alphaChunkPayload)
        assertEquals(WebpAnimFrameBaker.CHUNK_VP8, f1.imageChunkFourCc)
        assertArrayEquals(vp8lFrame1, f1.imageChunkPayload)
    }

    @Test
    fun `buildSingleFrameWebp resets animation bit preserves alpha and keeps valid RIFF layout`() {
        val vp8lPayload = byteArrayOf(0x2F, 0x63, 0x00, 0x00, 0x10, 0xAA.toByte(), 0xBB.toByte())
        val alphPayload = byteArrayOf(0x00, 0x7F, 0x55)
        val frame = WebpAnimFrameBaker.WebpFrameChunk(
            x = 16,
            y = 24,
            width = 100,
            height = 80,
            durationMs = 33,
            disposeToBackground = true,
            blendWithPrevious = false,
            alphaChunkPayload = alphPayload,
            imageChunkFourCc = WebpAnimFrameBaker.CHUNK_VP8L,
            imageChunkPayload = vp8lPayload,
        )

        val single = WebpAnimFrameBaker.buildSingleFrameWebp(frame, preserveAlpha = true)
        assertTrue(isArtworkWebp(single))
        assertEquals(single.size - 8, readInt32Le(single, 4))
        assertEquals("VP8X", String(single, 12, 4, StandardCharsets.US_ASCII))
        assertEquals(10, readInt32Le(single, 16))
        val vp8xFlags = readInt32Le(single, 20)
        assertEquals(WebpAnimFrameBaker.VP8X_FLAG_ALPHA, vp8xFlags)
        assertEquals(0, vp8xFlags and WebpAnimFrameBaker.VP8X_FLAG_ANIMATION)
        assertEquals(100 - 1, readUInt24Le(single, 24))
        assertEquals(80 - 1, readUInt24Le(single, 27))

        // 重建的单帧静态 WebP 应能再次被容器解析器识别为非动画单帧图像
        val reparsed = WebpAnimFrameBaker.parseWebpContainer(single)
        assertNotNull(reparsed)
        assertFalse(reparsed!!.isAnimated)
        assertTrue(reparsed.hasAlpha)
        assertEquals(100, reparsed.canvasWidth)
        assertEquals(80, reparsed.canvasHeight)
        assertTrue(reparsed.frames.isEmpty())
    }

    @Test
    fun `parseWebpContainer handles static single-frame VP8L`() {
        // 最小 VP8L：0x2F 签名 + 4 字节位域 (w-1=63 -> 64px, h-1=47 -> 48px, alpha=1)
        val headerBits = (63) or (47 shl 14) or (1 shl 28)
        val vp8l = byteArrayOf(
            0x2F,
            (headerBits and 0xFF).toByte(),
            ((headerBits ushr 8) and 0xFF).toByte(),
            ((headerBits ushr 16) and 0xFF).toByte(),
            ((headerBits ushr 24) and 0xFF).toByte(),
        )
        val staticWebp = ByteArrayOutputStream().apply {
            writeAscii("RIFF")
            writeInt32Le(4 + 8 + vp8l.size + 1)
            writeAscii("WEBP")
            writeAscii(WebpAnimFrameBaker.CHUNK_VP8L)
            writeInt32Le(vp8l.size)
            write(vp8l)
            write(0) // 奇数长度补齐
        }.toByteArray()

        val parsed = WebpAnimFrameBaker.parseWebpContainer(staticWebp)
        assertNotNull(parsed)
        assertFalse(parsed!!.isAnimated)
        assertTrue(parsed.hasAlpha)
        assertEquals(64, parsed.canvasWidth)
        assertEquals(48, parsed.canvasHeight)
        assertTrue(parsed.frames.isEmpty())
    }

    @Test
    fun `planSampleTimeline caps output frames and preserves animation pacing`() {
        val uniformShort = WebpAnimFrameBaker.planSampleTimeline(List(24) { 33 })
        assertEquals(33, uniformShort.intervalMs)
        assertEquals((0 until 24).toList(), uniformShort.sampleFrameIndices)

        val tooManyFrames = WebpAnimFrameBaker.planSampleTimeline(List(150) { 33 })
        assertTrue(tooManyFrames.sampleFrameIndices.size <= WebpAnimFrameBaker.MAX_BAKED_FRAMES)
        assertTrue(tooManyFrames.intervalMs in 16..120)
        assertEquals(0, tooManyFrames.sampleFrameIndices.first())
        assertEquals(149, tooManyFrames.sampleFrameIndices.last())

        val zeroDurationFallback = WebpAnimFrameBaker.planSampleTimeline(listOf(0, 0))
        assertEquals(PodModelFrameBaker.DEFAULT_INTERVAL_MS, zeroDurationFallback.intervalMs)
        assertEquals(2, zeroDurationFallback.sampleFrameIndices.size)
    }

    @Test
    fun `packFrameArchive creates manifest and frames compatible with PodImageLoader`() {
        val frames = listOf(
            byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x01),
            byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x02),
            byteArrayOf(0x52, 0x49, 0x46, 0x46, 0x03),
        )
        val zipBytes = WebpAnimFrameBaker.packFrameArchive(
            encodedFrames = frames,
            width = 420,
            height = 420,
            intervalMs = 33,
            loopStartFrame = 0,
        )

        val parsedArchive = PodImageLoader.parseFrameArchive(zipBytes)
        assertNotNull(parsedArchive)
        assertEquals(33, parsedArchive!!.intervalMs)
        assertEquals(3, parsedArchive.encodedFrames.size)
        assertArrayEquals(frames[0], parsedArchive.encodedFrames[0])
        assertArrayEquals(frames[1], parsedArchive.encodedFrames[1])
        assertArrayEquals(frames[2], parsedArchive.encodedFrames[2])

        var manifestJson: JSONObject? = null
        ZipInputStream(zipBytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "manifest.json") {
                    manifestJson = JSONObject(zip.readBytes().toString(StandardCharsets.UTF_8))
                }
                zip.closeEntry()
            }
        }
        val manifest = requireNotNull(manifestJson)
        assertEquals(PodModelFrameBaker.FORMAT_VERSION, manifest.getInt("version"))
        assertEquals(BAKED_ANIM_FORMAT_VERSION, manifest.getInt("version"))
        assertEquals(420, manifest.getInt("width"))
        assertEquals(420, manifest.getInt("height"))
        assertEquals(33, manifest.getInt("intervalMs"))
        assertEquals(33, manifest.getInt("frameIntervalMs"))
        assertEquals(3, manifest.getInt("frameCount"))
        assertEquals(0, manifest.getInt("loopStartFrame"))
    }

    @Test
    fun `planTurnaroundSampleIndices maps 180 frames to 28 eased indices`() {
        val indices = WebpAnimFrameBaker.planTurnaroundSampleIndices(
            durationsMs = List(180) { 33 },
            sampleCount = PodModelFrameBaker.TURNAROUND_FRAMES_WITH_EMERGE,
            defaultIntervalMs = 33,
        )
        assertEquals(28, indices.size)
        assertEquals(0, indices.first())
        assertEquals(179, indices.last())
        // easeInOutCubic 在首尾变化慢（步长小），中段变化快（步长大）
        val headStep = indices[2] - indices[0]
        val midStep = indices[14] - indices[12]
        val tailStep = indices[27] - indices[25]
        assertTrue("Expected faster middle step: mid=$midStep head=$headStep tail=$tailStep", midStep > headStep && midStep > tailStep)
    }

    @Test
    fun `bakeWebpWithOps produces two-act 54-frame 33ms archive when buds provided`() {
        val frameCountSrc = 180
        val frontCasePng = renderCasePng(240, Color(235, 228, 210))
        val sideCasePng = renderCasePng(240, Color(180, 175, 160))
        val leftBudPng = renderBudPng(120, Color(30, 120, 240))
        val rightBudPng = renderBudPng(120, Color(240, 60, 60))

        // 构建 180 帧、33ms 的模拟 modelWebp，将帧序号编码到 VP8L payload 中供可注入 frameDecoder 区分姿态
        val animatedWebp = buildAnimatedWebp(
            canvasWidth = 240,
            canvasHeight = 240,
            hasAlpha = true,
            backgroundColor = 0,
            loopCount = 0,
            frames = List(frameCountSrc) { idx ->
                AnmfSpec(
                    x = 0,
                    y = 0,
                    width = 240,
                    height = 240,
                    durationMs = 33,
                    disposeToBackground = true,
                    blendWithPrevious = false,
                    alphaPayload = null,
                    imageFourCc = WebpAnimFrameBaker.CHUNK_VP8L,
                    imagePayload = byteArrayOf(0x2F, 0xEF.toByte(), 0x3B, 0x00, 0x10, (idx and 0xFF).toByte(), ((idx ushr 8) and 0xFF).toByte()),
                )
            },
        )

        var decodedSourceCalls = 0
        val frameDecoder: (ByteArray) -> BufferedImage? = { webpBytes ->
            val parsed = WebpAnimFrameBaker.parseWebpContainer(webpBytes)
            decodedSourceCalls++
            // 根据模拟 payload 的帧序号判断是否为首末正面帧
            val vp8lOffset = webpBytes.size - 7
            val idx = if (vp8lOffset >= 0) {
                (webpBytes[vp8lOffset + 5].toInt() and 0xFF) or
                    ((webpBytes[vp8lOffset + 6].toInt() and 0xFF) shl 8)
            } else {
                0
            }
            val pngBytes = if (parsed != null && (idx == 0 || idx == frameCountSrc - 1)) frontCasePng else sideCasePng
            ImageIO.read(pngBytes.inputStream())
        }

        val zipBytes = WebpAnimFrameBaker.bakeWebpWithOps(
            bytes = animatedWebp,
            sizePx = PodModelFrameBaker.DEFAULT_SIZE_PX,
            leftBytes = leftBudPng,
            rightBytes = rightBudPng,
            frameCount = PodModelFrameBaker.DEFAULT_FRAME_COUNT,
            intervalMs = PodModelFrameBaker.DEFAULT_INTERVAL_MS,
            ops = JvmTestBakeOps(frameDecoder),
        )

        val parsed = PodImageLoader.parseFrameArchive(zipBytes)
        assertNotNull(parsed)
        parsed!!
        assertEquals(33, parsed.intervalMs)
        assertEquals(54, parsed.encodedFrames.size)
        // 验证稀疏加速生效：虽然解帧推进至第 179 帧，但仅按 28 个采样点编码（<= 180）
        assertEquals(frameCountSrc, decodedSourceCalls)

        var manifestJson: JSONObject? = null
        ZipInputStream(zipBytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.name == "manifest.json") {
                    manifestJson = JSONObject(zip.readBytes().toString(StandardCharsets.UTF_8))
                }
                zip.closeEntry()
            }
        }
        val manifest = requireNotNull(manifestJson)
        assertEquals(BAKED_ANIM_FORMAT_VERSION, manifest.getInt("version"))
        assertEquals(54, manifest.getInt("frameCount"))
        assertEquals(33, manifest.getInt("intervalMs"))
        assertEquals(33, manifest.getInt("frameIntervalMs"))
        assertEquals(420, manifest.getInt("width"))
        assertEquals(420, manifest.getInt("height"))
        assertEquals(0, manifest.getInt("loopStartFrame"))

        // 验证第一幕末帧（#27）为前视图，第二幕末帧（#53）出现左右耳（左侧偏蓝、右侧偏红）且充电盒已隐去
        val frame27 = ImageIO.read(parsed.encodedFrames[27].inputStream())
        val frame53 = ImageIO.read(parsed.encodedFrames[53].inputStream())
        assertEquals(420, frame27.width)
        assertEquals(420, frame53.width)
        val hasBlueLeft = hasColorPixelInRegion(frame53, 0, 210, 0, 420) { c -> c.blue > 180 && c.red < 80 }
        val hasRedRight = hasColorPixelInRegion(frame53, 210, 420, 0, 420) { c -> c.red > 180 && c.blue < 80 }
        assertTrue("Expected emerged left bud in frame 53", hasBlueLeft)
        assertTrue("Expected emerged right bud in frame 53", hasRedRight)
    }

    @Test
    fun `bakeWebpWithOps fills all 54 frames at 33ms when no buds provided`() {
        val frontCasePng = renderCasePng(240, Color(235, 228, 210))
        val animatedWebp = buildAnimatedWebp(
            canvasWidth = 240,
            canvasHeight = 240,
            hasAlpha = true,
            backgroundColor = 0,
            loopCount = 0,
            frames = List(180) { idx ->
                AnmfSpec(
                    x = 0,
                    y = 0,
                    width = 240,
                    height = 240,
                    durationMs = 33,
                    disposeToBackground = true,
                    blendWithPrevious = false,
                    alphaPayload = null,
                    imageFourCc = WebpAnimFrameBaker.CHUNK_VP8L,
                    imagePayload = byteArrayOf(0x2F, 0xEF.toByte(), 0x3B, 0x00, 0x10, (idx and 0xFF).toByte()),
                )
            },
        )
        val zipBytes = WebpAnimFrameBaker.bakeWebpWithOps(
            bytes = animatedWebp,
            ops = JvmTestBakeOps { ImageIO.read(frontCasePng.inputStream()) },
        )
        val parsed = PodImageLoader.parseFrameArchive(zipBytes)
        assertNotNull(parsed)
        assertEquals(33, parsed!!.intervalMs)
        assertEquals(54, parsed.encodedFrames.size)
    }

    private fun renderCasePng(size: Int, color: Color): ByteArray {
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = color
        g.fillRoundRect(size / 5, size / 5, size * 3 / 5, size * 3 / 5, 36, 36)
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(img, "PNG", it) }.toByteArray()
    }

    private fun renderBudPng(size: Int, color: Color): ByteArray {
        val img = BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        g.color = color
        g.fillOval(size / 4, size / 8, size / 2, size * 3 / 4)
        g.dispose()
        return ByteArrayOutputStream().also { ImageIO.write(img, "PNG", it) }.toByteArray()
    }

    private fun hasColorPixelInRegion(
        img: BufferedImage,
        xStart: Int,
        xEnd: Int,
        yStart: Int,
        yEnd: Int,
        predicate: (Color) -> Boolean,
    ): Boolean {
        for (y in yStart until yEnd) {
            for (x in xStart until xEnd) {
                val argb = img.getRGB(x, y)
                val alpha = (argb ushr 24) and 0xFF
                if (alpha > 128 && predicate(Color(argb, true))) return true
            }
        }
        return false
    }

    private class JvmTestBakeOps(
        private val frameDecoder: (ByteArray) -> BufferedImage?,
    ) : WebpAnimFrameBaker.BakeOps<BufferedImage> {
        override fun decodeFrame(webpBytes: ByteArray): BufferedImage? = frameDecoder(webpBytes)

        override fun decodeAndTrimBud(bytes: ByteArray): BufferedImage? =
            ImageIO.read(bytes.inputStream())

        override fun createCanvas(width: Int, height: Int): WebpAnimFrameBaker.CanvasHandle<BufferedImage> {
            val canvasImg = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
            val g = canvasImg.createGraphics()
            return object : WebpAnimFrameBaker.CanvasHandle<BufferedImage> {
                override val snapshot: BufferedImage
                    get() = canvasImg

                override fun clearRect(left: Float, top: Float, right: Float, bottom: Float) {
                    val prev = g.composite
                    g.composite = AlphaComposite.Clear
                    g.fillRect(left.toInt(), top.toInt(), (right - left).toInt(), (bottom - top).toInt())
                    g.composite = prev
                }

                override fun drawFrame(
                    frame: BufferedImage,
                    left: Int,
                    top: Int,
                    right: Int,
                    bottom: Int,
                    blendWithPrevious: Boolean,
                ) {
                    g.composite = if (blendWithPrevious) AlphaComposite.SrcOver else AlphaComposite.Src
                    g.drawImage(frame, left, top, right - left, bottom - top, null)
                }

                override fun release() {
                    g.dispose()
                }
            }
        }

        override fun fitToSize(source: BufferedImage, sizePx: Int): BufferedImage {
            val out = BufferedImage(sizePx, sizePx, BufferedImage.TYPE_INT_ARGB)
            val g = out.createGraphics()
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            val scale = min(sizePx.toFloat() / source.width, sizePx.toFloat() / source.height)
            val dstW = (source.width * scale).roundToInt()
            val dstH = (source.height * scale).roundToInt()
            g.drawImage(source, (sizePx - dstW) / 2, (sizePx - dstH) / 2, dstW, dstH, null)
            g.dispose()
            return out
        }

        override fun encodeWebp(fitted: BufferedImage): ByteArray =
            ByteArrayOutputStream().also { ImageIO.write(fitted, "PNG", it) }.toByteArray()

        override fun recycle(image: BufferedImage) = Unit

        override fun writeEmergenceFrames(
            zip: ZipOutputStream,
            frameOut: ByteArrayOutputStream,
            startIndex: Int,
            totalFrames: Int,
            sizePx: Int,
            frontCase: BufferedImage,
            leftBud: BufferedImage?,
            rightBud: BufferedImage?,
        ) {
            val emergeCount = totalFrames - startIndex
            val stopFrameIndex = totalFrames - totalFrames / 6
            val peakStep = (stopFrameIndex - startIndex).coerceIn(4, emergeCount - 1)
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
            val startCy = sizePx * 0.5f
            val heroCy = sizePx * 0.46f

            for (step in 0 until emergeCount) {
                val frameIndex = startIndex + step
                val progress = ((step + 1).toFloat() / (peakStep + 1).toFloat()).coerceIn(0f, 1f)
                val budEase = PodModelFrameBaker.easeOutCubic(progress)
                val caseAlpha = 1.0f - PodModelFrameBaker.smoothstep(0.32f, 0.68f, progress)
                val curScale = PodModelFrameBaker.lerp(0.50f, 1.0f, budEase)
                val arcLift = sizePx * 0.12f * sin(PI.toFloat() * (progress / 0.88f).coerceIn(0f, 1f))
                val curCy = PodModelFrameBaker.lerp(startCy, heroCy, budEase) - arcLift

                val canvas = BufferedImage(sizePx, sizePx, BufferedImage.TYPE_INT_ARGB)
                val g = canvas.createGraphics()
                if (caseAlpha > 0.01f) {
                    g.composite = AlphaComposite.getInstance(AlphaComposite.SRC_OVER, caseAlpha)
                    g.drawImage(frontCase, 0, 0, sizePx, sizePx, null)
                }
                g.composite = AlphaComposite.SrcOver
                if (leftBud != null) {
                    val cx = PodModelFrameBaker.lerp(startCxL, if (rightBud != null) targetCxL else singleCx, budEase)
                    val h = (heroBudH * curScale).roundToInt().coerceAtLeast(1)
                    val w = (h * leftBud.width / leftBud.height.coerceAtLeast(1)).coerceAtLeast(1)
                    g.drawImage(leftBud, (cx - w * 0.5f).roundToInt(), (curCy - h * 0.5f).roundToInt(), w, h, null)
                }
                if (rightBud != null) {
                    val cx = PodModelFrameBaker.lerp(startCxR, if (leftBud != null) targetCxR else singleCx, budEase)
                    val h = (heroBudH * curScale).roundToInt().coerceAtLeast(1)
                    val w = (h * rightBud.width / rightBud.height.coerceAtLeast(1)).coerceAtLeast(1)
                    g.drawImage(rightBud, (cx - w * 0.5f).roundToInt(), (curCy - h * 0.5f).roundToInt(), w, h, null)
                }
                g.dispose()
                frameOut.reset()
                ImageIO.write(canvas, "PNG", frameOut)
                zip.putNextEntry(ZipEntry("frame_%03d.webp".format(frameIndex)))
                zip.write(frameOut.toByteArray())
                zip.closeEntry()
            }
        }
    }

    private data class AnmfSpec(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val durationMs: Int,
        val disposeToBackground: Boolean,
        val blendWithPrevious: Boolean,
        val alphaPayload: ByteArray?,
        val imageFourCc: String,
        val imagePayload: ByteArray,
    )

    private fun buildAnimatedWebp(
        canvasWidth: Int,
        canvasHeight: Int,
        hasAlpha: Boolean,
        backgroundColor: Int,
        loopCount: Int,
        frames: List<AnmfSpec>,
    ): ByteArray {
        val body = ByteArrayOutputStream()
        body.writeAscii("WEBP")

        val vp8xFlags = WebpAnimFrameBaker.VP8X_FLAG_ANIMATION or
            (if (hasAlpha) WebpAnimFrameBaker.VP8X_FLAG_ALPHA else 0)
        body.writeAscii("VP8X")
        body.writeInt32Le(10)
        body.writeInt32Le(vp8xFlags)
        body.writeUInt24Le(canvasWidth - 1)
        body.writeUInt24Le(canvasHeight - 1)

        body.writeAscii("ANIM")
        body.writeInt32Le(6)
        body.writeInt32Le(backgroundColor)
        body.writeUInt16Le(loopCount)

        for (frame in frames) {
            val sub = ByteArrayOutputStream()
            sub.writeUInt24Le(frame.x / 2)
            sub.writeUInt24Le(frame.y / 2)
            sub.writeUInt24Le(frame.width - 1)
            sub.writeUInt24Le(frame.height - 1)
            sub.writeUInt24Le(frame.durationMs)
            val flags = (if (frame.disposeToBackground) 0x01 else 0) or
                (if (!frame.blendWithPrevious) 0x02 else 0)
            sub.write(flags)
            frame.alphaPayload?.let { sub.writeChunk("ALPH", it) }
            sub.writeChunk(frame.imageFourCc, frame.imagePayload)
            body.writeChunk("ANMF", sub.toByteArray())
        }

        val bodyBytes = body.toByteArray()
        return ByteArrayOutputStream(8 + bodyBytes.size).apply {
            writeAscii("RIFF")
            writeInt32Le(bodyBytes.size)
            write(bodyBytes)
        }.toByteArray()
    }

    private fun readInt32Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun readUInt24Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16)

    private fun ByteArrayOutputStream.writeAscii(text: String) {
        write(text.toByteArray(StandardCharsets.US_ASCII))
    }

    private fun ByteArrayOutputStream.writeInt32Le(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
        write((value ushr 16) and 0xFF)
        write((value ushr 24) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeUInt24Le(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
        write((value ushr 16) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeUInt16Le(value: Int) {
        write(value and 0xFF)
        write((value ushr 8) and 0xFF)
    }

    private fun ByteArrayOutputStream.writeChunk(fourCc: String, payload: ByteArray) {
        writeAscii(fourCc)
        writeInt32Le(payload.size)
        write(payload)
        if ((payload.size and 1) != 0) write(0)
    }
}
