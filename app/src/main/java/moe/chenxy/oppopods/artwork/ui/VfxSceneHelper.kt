package moe.chenxy.oppopods.artwork.ui

import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.Filament
import com.google.android.filament.Renderer
import com.google.android.filament.View
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.utils.Float3
import com.google.android.filament.utils.KTX1Loader
import com.google.android.filament.utils.Utils
import com.google.android.filament.utils.scale
import com.google.android.filament.utils.translation
import com.google.android.filament.utils.transpose
import moe.chenxy.oppopods.artwork.VfxModel
import java.nio.ByteBuffer
import kotlin.math.cos
import kotlin.math.sin

internal object VfxSceneHelper {
    private const val MODEL_CENTER_Z = -4f
    private const val CAMERA_NEAR = 0.5
    private const val CAMERA_FAR = 100.0
    private const val CAMERA_FOV = 45.0

    fun ensureInitialized() {
        Filament.init()
        Gltfio.init()
        Utils.init()
    }

    fun configureTranslucentView(view: View, renderer: Renderer, config: VfxModel.Config) {
        view.blendMode = View.BlendMode.TRANSLUCENT
        view.ambientOcclusion = View.AmbientOcclusion.SSAO
        view.ambientOcclusionOptions = view.ambientOcclusionOptions.apply {
            enabled = config.enableSSAO
        }
        view.isShadowingEnabled = config.enableShadow
        view.bloomOptions = view.bloomOptions.apply {
            enabled = config.enableBloom
        }
        renderer.clearOptions = Renderer.ClearOptions().apply {
            clear = true
            setClearColor(0.0, 0.0, 0.0, 0.0)
        }
    }

    fun applyUnitCubeTransform(engine: Engine, asset: FilamentAsset, modelScale: Float) {
        val centerPoint = Float3(0f, 0f, MODEL_CENTER_Z)
        val bbox = asset.boundingBox
        val center = Float3(bbox.center[0], bbox.center[1], bbox.center[2])
        val halfExtent = Float3(bbox.halfExtent[0], bbox.halfExtent[1], bbox.halfExtent[2])
        val maxExtent = 2f * maxOf(halfExtent.x, halfExtent.y, halfExtent.z)
        require(maxExtent.isFinite() && maxExtent > 0f) { "Invalid model bounding box extent: $maxExtent" }
        val scaleFactor = (2f / maxExtent) * modelScale.coerceAtLeast(0.01f)
        val adjustedCenter = center - centerPoint / scaleFactor
        val transform = scale(Float3(scaleFactor)) * translation(-adjustedCenter)
        val manager = engine.transformManager
        manager.setTransform(
            manager.getInstance(asset.root),
            transpose(transform).toFloatArray(),
        )
    }

    fun createIndirectLightBundle(
        engine: Engine,
        bytes: ByteArray,
        config: VfxModel.Config,
    ): KTX1Loader.IndirectLightBundle {
        val bundle = KTX1Loader.createIndirectLight(engine, directBuffer(bytes))
        bundle.indirectLight?.let { light ->
            light.intensity = config.iblIntensity
            if (config.iblAngle.isNotEmpty()) {
                light.setRotation(rotationY(config.iblAngle.getOrElse(1) { 0f }))
            }
        }
        return bundle
    }

    fun applyMaterials(asset: FilamentAsset, config: VfxModel.Config) {
        val instances = asset.instance.materialInstances
        for (material in config.materials) {
            for (instance in instances) {
                if (instance.name != material.name) continue
                for (property in material.properties) {
                    when (property.type) {
                        4 -> runCatching { instance.setParameter(property.name, property.value) }
                        7 -> runCatching {
                            instance.setParameter(
                                property.name,
                                property.color[0],
                                property.color[1],
                                property.color[2],
                                property.color[3],
                            )
                        }
                        else -> Unit
                    }
                }
            }
        }
    }

    fun applyDirectionalLight(engine: Engine, lightEntity: Int, config: VfxModel.Config) {
        val manager = engine.lightManager
        val instance = manager.getInstance(lightEntity)
        manager.setIntensity(instance, config.lightIntensity)
        if (config.lightDirection.size >= 3 && config.lightDirection.any { it != 0f }) {
            manager.setDirection(
                instance,
                config.lightDirection[0],
                config.lightDirection[1],
                config.lightDirection[2],
            )
        }
    }

    fun positionOrbitCamera(
        camera: Camera,
        width: Int,
        height: Int,
        distance: Float,
        yawDegrees: Float,
        pitchDegrees: Float,
        targetY: Double = -0.26,
        targetZ: Double = MODEL_CENTER_Z.toDouble(),
    ) {
        val yawRad = Math.toRadians(yawDegrees.toDouble())
        val pitchRad = Math.toRadians(pitchDegrees.toDouble())
        val horizontal = distance * cos(pitchRad)
        camera.setProjection(
            CAMERA_FOV,
            width.toDouble() / height.coerceAtLeast(1),
            CAMERA_NEAR,
            CAMERA_FAR,
            Camera.Fov.VERTICAL,
        )
        camera.lookAt(
            horizontal * sin(yawRad),
            targetY + distance * sin(pitchRad),
            targetZ + horizontal * cos(yawRad),
            0.0,
            targetY,
            targetZ,
            0.0,
            1.0,
            0.0,
        )
    }

    fun easeInOutCubic(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return if (t < 0.5f) {
            4f * t * t * t
        } else {
            val u = -2f * t + 2f
            1f - (u * u * u) / 2f
        }
    }

    fun rotationY(degrees: Float): FloatArray {
        val radians = Math.toRadians(degrees.toDouble())
        val c = cos(radians).toFloat()
        val s = sin(radians).toFloat()
        return floatArrayOf(
            c, 0f, s,
            0f, 1f, 0f,
            -s, 0f, c,
        )
    }

    fun directBuffer(bytes: ByteArray): ByteBuffer =
        ByteBuffer.allocateDirect(bytes.size).apply {
            put(bytes)
            flip()
        }
}
