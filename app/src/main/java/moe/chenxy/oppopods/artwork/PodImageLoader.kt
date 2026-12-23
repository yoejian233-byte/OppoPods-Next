package moe.chenxy.oppopods.artwork

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.hook.HookResourceResolver
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

object PodImageLoader {
    private const val MODULE_PACKAGE = "moe.chenxy.oppopods"

    data class FrameSequence(
        val frames: List<Bitmap>,
        val intervalMs: Int,
    )

    internal data class RawFrameArchive(
        val intervalMs: Int,
        val encodedFrames: List<ByteArray>,
    )

    fun loadBitmap(
        context: Context,
        prefs: SharedPreferences,
        address: String,
        resource: PodImageResource,
        fallbackResId: Int,
        fallbackEntryName: String? = null,
    ): Bitmap? {
        val earphone = runCatching { PodImagePrefs.find(prefs, address) }.getOrNull()
        val custom = runCatching {
            earphone?.imageUri(resource)?.let { uri -> decodeUri(context, uri) }
        }.getOrNull()
        if (custom != null) {
            //android.util.Log.d("OppoPods-PodImage", "loaded custom $resource for ${earphone?.address}")
            return custom
        }

        return decodeModuleDrawable(context, fallbackEntryName, fallbackResId)
    }

    fun loadBitmapWithCustomFallback(
        context: Context,
        prefs: SharedPreferences,
        address: String,
        resource: PodImageResource,
        customFallbackResource: PodImageResource,
        fallbackResId: Int,
        fallbackEntryName: String? = null,
    ): Bitmap? {
        val earphone = runCatching { PodImagePrefs.find(prefs, address) }.getOrNull()
        val custom = runCatching {
            earphone?.imageUri(resource)?.let { uri -> decodeUri(context, uri) }
                ?: earphone?.imageUri(customFallbackResource)?.let { uri -> decodeUri(context, uri) }
        }.getOrNull()
        if (custom != null) {
            //android.util.Log.d("OppoPods-PodImage", "loaded custom $resource for ${earphone?.address}")
            return custom
        }

        return decodeModuleDrawable(context, fallbackEntryName, fallbackResId)
    }

    private fun decodeModuleDrawable(
        context: Context,
        fallbackEntryName: String?,
        fallbackResId: Int,
    ): Bitmap? {
        val moduleContext = runCatching {
            context.createPackageContext(MODULE_PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
        }.getOrNull() ?: return null
        val resolvedId = if (fallbackEntryName != null) {
            HookResourceResolver.getDrawableId(moduleContext, fallbackEntryName, fallbackResId)
        } else {
            fallbackResId
        }
        return BitmapFactory.decodeResource(moduleContext.resources, resolvedId)
    }

    fun loadBoxBitmap(context: Context, prefs: SharedPreferences, address: String): Bitmap? {
        return loadBitmap(
            context = context,
            prefs = prefs,
            address = address,
            resource = PodImageResource.BOX,
            fallbackResId = R.drawable.img_box,
            fallbackEntryName = "img_box",
        )
    }


    fun loadIslandLeftBitmap(context: Context, prefs: SharedPreferences, address: String): Bitmap? {
        return loadBitmapWithCustomFallback(
            context = context,
            prefs = prefs,
            address = address,
            resource = PodImageResource.LEFT,
            customFallbackResource = PodImageResource.BOX,
            fallbackResId = R.drawable.img_left,
            fallbackEntryName = "img_left",
        )
    }

    fun loadIslandRightBitmap(context: Context, prefs: SharedPreferences, address: String): Bitmap? {
        return loadBitmapWithCustomFallback(
            context = context,
            prefs = prefs,
            address = address,
            resource = PodImageResource.RIGHT,
            customFallbackResource = PodImageResource.BOX,
            fallbackResId = R.drawable.img_right,
            fallbackEntryName = "img_right",
        )
    }

    fun loadModelAnimation(context: Context, prefs: SharedPreferences, address: String): FrameSequence? {
        val earphone = runCatching { PodImagePrefs.find(prefs, address) }.getOrNull() ?: return null
        val uri = earphone.animUri() ?: return null
        return runCatching {
            val archiveBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return null
            decodeFrameSequenceArchive(archiveBytes)
        }.getOrNull()
    }

    internal fun decodeFrameSequenceArchive(archiveBytes: ByteArray): FrameSequence? {
        val raw = parseFrameArchive(archiveBytes) ?: return null
        val bitmaps = ArrayList<Bitmap>(raw.encodedFrames.size)
        try {
            raw.encodedFrames.forEach { bytes ->
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: error("Corrupt frame image in archive")
                bitmaps += bmp
            }
        } catch (_: Throwable) {
            bitmaps.forEach { it.recycle() }
            return null
        }
        return FrameSequence(frames = bitmaps, intervalMs = raw.intervalMs)
    }

    internal fun parseFrameArchive(archiveBytes: ByteArray): RawFrameArchive? {
        var version = 0
        var intervalMs = 33
        val encodedFrames = sortedMapOf<String, ByteArray>()
        ZipInputStream(archiveBytes.inputStream()).use { zip ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) {
                    val out = ByteArrayOutputStream()
                    while (true) {
                        val read = zip.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                    }
                    val bytes = out.toByteArray()
                    when {
                        entry.name == "manifest.json" -> {
                            val manifest = JSONObject(bytes.toString(Charsets.UTF_8))
                            version = manifest.optInt("version", 0)
                            intervalMs = manifest.optInt("intervalMs", 33).coerceIn(16, 120)
                        }
                        entry.name.startsWith("frame_") && entry.name.endsWith(".webp") && bytes.isNotEmpty() -> {
                            encodedFrames[entry.name] = bytes
                        }
                    }
                }
                zip.closeEntry()
            }
        }
        if (version != BAKED_ANIM_FORMAT_VERSION || encodedFrames.size < 2) return null
        return RawFrameArchive(intervalMs = intervalMs, encodedFrames = encodedFrames.values.toList())
    }

    private fun decodeUri(context: Context, uri: android.net.Uri): Bitmap? {
        return runCatching {
            context.contentResolver.openInputStream(uri).use { input ->
                input?.let { BitmapFactory.decodeStream(it) }
            }
        }.getOrNull()
    }
}
