package moe.chenxy.oppopods.artwork.ui

import android.content.Context
import android.graphics.SurfaceTexture
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import android.view.View.OnAttachStateChangeListener
import com.google.android.filament.Engine
import com.google.android.filament.IndirectLight
import com.google.android.filament.android.UiHelper
import com.google.android.filament.utils.ModelViewer
import moe.chenxy.oppopods.artwork.VfxModel

internal class PodModelController(
    context: Context,
    model: VfxModel,
    private val onReady: () -> Unit,
    private val onFailure: () -> Unit,
) {
    val view = TextureView(context).apply { isOpaque = false }

    private val choreographer = Choreographer.getInstance()
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply { isOpaque = false }
    private val engine = createEngine()
    private val viewer: ModelViewer
    private var indirectLight: IndirectLight? = null
    private var attached = false
    private var released = false
    private var running = false
    private var ready = false
    private var submittedModelFrame = false
    private var observedModelFrame = false
    private var failed = false
    private var lastFrameNanos = 0L
    private var lastDrawableFrame = 0L

    private val defaultDistance = 3.75f
    private var distance = defaultDistance
    private var targetDistance = distance
    private var yaw = 0f
    private var pitch = 0f
    private var dragX = 0f
    private var dragY = 0f
    private var velocityX = 0f
    private var velocityY = 0f
    private var touching = false
    private var recoverAt = 0L
    private var recoverDistance = distance
    private var recoverPitch = 0f

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running || released || failed) return
            runCatching { renderFrame(frameTimeNanos) }.onFailure(::fail)
            if (running) choreographer.postFrameCallback(this)
        }
    }

    init {
        // ModelViewer owns the engine once the TextureView has been attached.
        // Register first so frame callbacks and our light are released before its detach listener.
        view.addOnAttachStateChangeListener(object : OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: android.view.View) {
                attached = true
            }

            override fun onViewDetachedFromWindow(v: android.view.View) {
                released = true
                stop()
                runCatching { releaseLight() }
                if (!failed) onFailure()
            }
        })
        viewer = try {
            ModelViewer(view, engine, uiHelper, null)
        } catch (error: Throwable) {
            runCatching { engine.destroy() }
            throw error
        }
        try {
            guardSurfaceCallbacks()
            observeFirstTextureFrame()
            VfxSceneHelper.configureTranslucentView(viewer.view, viewer.renderer, model.config)
            viewer.loadModelGlb(VfxSceneHelper.directBuffer(model.opaqueGlb()))
            val asset = viewer.asset
            check(asset?.renderableEntities?.isNotEmpty() == true)
            checkNotNull(asset)
            VfxSceneHelper.applyUnitCubeTransform(engine, asset, model.config.modelScale)
            model.ibl?.let { applyIndirectLight(it, model.config) }
            VfxSceneHelper.applyMaterials(asset, model.config)
            VfxSceneHelper.applyDirectionalLight(engine, viewer.light, model.config)
        } catch (error: Throwable) {
            release()
            throw error
        }
    }

    fun start() {
        if (running || released || failed) return
        running = true
        lastFrameNanos = 0L
        lastDrawableFrame = SystemClock.uptimeMillis()
        choreographer.postFrameCallback(frameCallback)
    }

    fun stop() {
        running = false
        choreographer.removeFrameCallback(frameCallback)
    }

    fun release() {
        stop()
        if (released || attached) return
        released = true
        runCatching { releaseLight() }
        runCatching { viewer.destroy() }
    }

    fun beginTouch() {
        touching = true
        recoverAt = 0L
        dragX = 0f
        dragY = 0f
    }

    fun drag(dx: Float, dy: Float) {
        dragX = dx
        dragY = dy
    }

    fun zoom(scale: Float) {
        if (scale.isFinite() && scale > 0f) {
            targetDistance = (targetDistance / scale).coerceIn(defaultDistance * 0.75f, defaultDistance * 1.5f)
        }
    }

    fun endTouch() {
        touching = false
        dragX = 0f
        dragY = 0f
        recoverAt = SystemClock.uptimeMillis() + 2_000L
    }

    private fun renderFrame(frameTimeNanos: Long) {
        val now = SystemClock.uptimeMillis()
        val delta = if (lastFrameNanos == 0L) 0.0166f
            else ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastFrameNanos = frameTimeNanos
        if (view.width > 0 && view.height > 0) {
            updateCamera(delta, now)
            if (viewer.render(frameTimeNanos) && viewer.progress >= 1f) {
                if (ready) lastDrawableFrame = now
                submittedModelFrame = true
            }
        }
        check(now - lastDrawableFrame < 8_000L) { "Earbud model did not draw a frame" }
    }

    private fun updateCamera(delta: Float, now: Long) {
        val damp = (7.2f * delta).coerceIn(0f, 1f)
        velocityX += (dragX - velocityX) * damp
        velocityY += (dragY - velocityY) * damp
        yaw -= velocityX * 21f * delta
        pitch = (pitch + velocityY * 21f * delta).coerceIn(-85f, 85f)

        if (touching || now < recoverAt) {
            distance += (targetDistance - distance) * damp
            recoverDistance = distance
            recoverPitch = pitch
        } else if (recoverAt != 0L) {
            val progress = ((now - recoverAt) / 1_200f).coerceIn(0f, 1f)
            val ease = VfxSceneHelper.easeInOutCubic(progress)
            distance = recoverDistance + (defaultDistance - recoverDistance) * ease
            pitch = recoverPitch * (1f - ease)
            if (progress == 1f) {
                recoverAt = 0L
                targetDistance = defaultDistance
            }
        } else {
            yaw = (yaw + 20f * delta) % 360f
        }

        VfxSceneHelper.positionOrbitCamera(
            camera = viewer.camera,
            width = view.width,
            height = view.height,
            distance = distance,
            yawDegrees = yaw,
            pitchDegrees = pitch,
        )
    }

    private fun observeFirstTextureFrame() {
        val listener = checkNotNull(view.surfaceTextureListener)
        view.surfaceTextureListener = object : TextureView.SurfaceTextureListener by listener {
            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {
                listener.onSurfaceTextureUpdated(surface)
                if (ready || !submittedModelFrame || released || failed) return
                // A queued startup buffer can still arrive after the first model frame is submitted.
                if (!observedModelFrame) {
                    observedModelFrame = true
                    return
                }
                ready = true
                lastDrawableFrame = SystemClock.uptimeMillis()
                onReady()
            }
        }
    }

    private fun guardSurfaceCallbacks() {
        val callback = checkNotNull(uiHelper.renderCallback)
        uiHelper.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                runCatching { callback.onNativeWindowChanged(surface) }.onFailure(::fail)
            }

            override fun onResized(width: Int, height: Int) {
                runCatching { callback.onResized(width, height) }.onFailure(::fail)
            }

            override fun onDetachedFromSurface() {
                runCatching { callback.onDetachedFromSurface() }.onFailure(::fail)
            }
        }
    }

    private fun fail(error: Throwable) {
        if (released || failed) return
        failed = true
        stop()
        Log.w("OppoPods-Artwork", "Earbud model rendering failed", error)
        onFailure()
    }

    private fun releaseLight() {
        val light = indirectLight ?: return
        viewer.scene.indirectLight = null
        engine.destroyIndirectLight(light)
        indirectLight = null
    }

    private fun applyIndirectLight(bytes: ByteArray, config: VfxModel.Config) {
        val bundle = VfxSceneHelper.createIndirectLightBundle(engine, bytes, config)
        viewer.indirectLightCubemap = bundle.cubemap
        val light = bundle.indirectLight ?: return
        indirectLight = light
        viewer.scene.indirectLight = light
    }

    private fun createEngine(): Engine {
        VfxSceneHelper.ensureInitialized()
        return Engine.create()
    }
}
