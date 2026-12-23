package moe.chenxy.oppopods.debug

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.WindowManager
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.runBlocking
import moe.chenxy.oppopods.artwork.BAKED_ANIM_FORMAT_VERSION
import moe.chenxy.oppopods.artwork.PodImageLoader
import moe.chenxy.oppopods.artwork.PodImagePrefs
import moe.chenxy.oppopods.artwork.VfxModel
import moe.chenxy.oppopods.artwork.ui.PodModelFrameBaker
import moe.chenxy.oppopods.artwork.ui.WebpAnimFrameBaker
import moe.chenxy.oppopods.config.ConfigManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 仅用于 Debug 构建的真机批量帧动画烘焙入口。
 * 按目录名顺序读取 filesDir/batch_in 下全部 <productId>_<color> 模型目录并输出至 filesDir/batch_out。
 */
class BatchBakeActivity : Activity() {
    private lateinit var statusView: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        statusView = TextView(this).apply {
            setBackgroundColor(Color.parseColor("#121212"))
            setTextColor(Color.parseColor("#E0E0E0"))
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setPadding(32, 48, 32, 48)
            text = "等待启动批量烘焙..."
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#121212"))
            addView(statusView)
        }
        setContentView(scroll)

        val inDir = intent?.getStringExtra(EXTRA_BATCH_IN_DIR)?.let(::File) ?: File(filesDir, "batch_in")
        val outDir = intent?.getStringExtra(EXTRA_BATCH_OUT_DIR)?.let(::File) ?: File(filesDir, "batch_out")
        val bakeCached = intent?.getBooleanExtra(EXTRA_BAKE_CACHED, false) == true

        if (running.compareAndSet(false, true)) {
            Thread({
                try {
                    runBatch(inDir, outDir, bakeCached)
                } finally {
                    running.set(false)
                }
            }, "OppoPods-BatchBake").apply {
                isDaemon = true
                start()
            }
        } else {
            appendStatus("批量烘焙任务已在后台执行中...")
        }
    }

    private fun runBatch(inDir: File, outDir: File, bakeCached: Boolean) {
        val dirs = inDir.listFiles { file -> file.isDirectory }
            ?.sortedBy { it.name }
            .orEmpty()

        if (dirs.isEmpty()) {
            updateStatus("未发现 batch_in 目录模型，开始检查本机已缓存耳机模型 (bakeCached=$bakeCached)...")
            val cacheSummary = refreshCachedModels()
            updateStatus(cacheSummary)
            return
        }

        val batchStartMs = SystemClock.elapsedRealtime()
        outDir.mkdirs()
        val doneFile = File(outDir, "DONE.json")
        val doneTmp = File(outDir, "DONE.json.tmp")
        val progressFile = File(outDir, "progress.txt")
        doneFile.delete()
        doneTmp.delete()
        progressFile.delete()

        val total = dirs.size
        updateStatus("开始批量烘焙: 共 $total 个目录 (v$BAKED_ANIM_FORMAT_VERSION)\n输入: ${inDir.absolutePath}\n输出: ${outDir.absolutePath}")
        progressFile.writeText("0/$total starting\n", Charsets.UTF_8)

        val resultsArray = JSONArray()
        val logLines = ArrayList<String>(total)
        var succeeded = 0
        var failed = 0

        for ((idx, dir) in dirs.withIndex()) {
            val itemStartMs = SystemClock.elapsedRealtime()
            val dirName = dir.name
            var productId = dirName.substringBefore('_').uppercase()
            var color = dirName.substringAfter('_', "-1").toIntOrNull() ?: -1
            var modelName = ""
            var format = ""
            var outputFileName = "${dirName}_frames_v${BAKED_ANIM_FORMAT_VERSION}.zip"
            var outputBytes = 0
            var frameCount = 0
            var intervalMs = 0
            var errorMsg: String? = null
            var success = false

            runCatching {
                val metaFile = File(dir, "meta.json")
                require(metaFile.isFile) { "缺少 meta.json" }
                val meta = JSONObject(metaFile.readText(Charsets.UTF_8))
                productId = meta.optString("productId", productId).uppercase()
                if (meta.has("color")) color = meta.optInt("color", color)
                modelName = meta.optString("name", "")
                format = meta.optString("format", "")
                outputFileName = "${productId}_${color}_frames_v${BAKED_ANIM_FORMAT_VERSION}.zip"

                val modelFile = File(dir, "model.bin")
                require(modelFile.isFile) { "缺少 model.bin" }
                val modelBytes = modelFile.readBytes()
                val leftBytes = File(dir, "left.png").takeIf { it.isFile }?.readBytes()
                val rightBytes = File(dir, "right.png").takeIf { it.isFile }?.readBytes()

                val zipBytes = when (format) {
                    "vfxms" -> {
                        val vfxModel = checkNotNull(VfxModel.parse(modelBytes)) {
                            "VfxModel.parse 失败 (bytes=${modelBytes.size})"
                        }
                        PodModelFrameBaker.bakeModelToZipBytes(
                            model = vfxModel,
                            leftBytes = leftBytes,
                            rightBytes = rightBytes,
                        )
                    }
                    "modelWebp" -> {
                        WebpAnimFrameBaker.bakeWebpToZipBytes(
                            bytes = modelBytes,
                            leftBytes = leftBytes,
                            rightBytes = rightBytes,
                        )
                    }
                    else -> error("未知模型格式: '$format'")
                }

                val parsed = checkNotNull(PodImageLoader.parseFrameArchive(zipBytes)) {
                    "PodImageLoader.parseFrameArchive 校验失败"
                }
                frameCount = parsed.encodedFrames.size
                intervalMs = parsed.intervalMs
                outputBytes = zipBytes.size

                val targetFile = File(outDir, outputFileName)
                val tmpFile = File(outDir, "$outputFileName.tmp")
                tmpFile.writeBytes(zipBytes)
                check(tmpFile.renameTo(targetFile)) { "重命名输出文件失败: ${targetFile.name}" }
                success = true
            }.onFailure { throwable ->
                val detail = buildString {
                    append(throwable.javaClass.simpleName)
                    append(": ")
                    append(throwable.message.orEmpty())
                    throwable.cause?.let { cause ->
                        append(" <- ")
                        append(cause.javaClass.simpleName)
                        append(": ")
                        append(cause.message.orEmpty())
                    }
                }
                errorMsg = detail
                Log.e(TAG, "烘焙失败 [$dirName] ($format)", throwable)
            }

            val itemDurationMs = SystemClock.elapsedRealtime() - itemStartMs
            if (success) succeeded++ else failed++

            val itemObj = JSONObject().apply {
                put("dir", dirName)
                put("productId", productId)
                put("color", color)
                put("name", modelName)
                put("format", format)
                put("durationMs", itemDurationMs)
                put("outputFile", if (success) outputFileName else JSONObject.NULL)
                put("outputBytes", outputBytes)
                put("frameCount", frameCount)
                put("intervalMs", intervalMs)
                put("success", success)
                put("error", errorMsg ?: JSONObject.NULL)
            }
            resultsArray.put(itemObj)

            val summaryLine = if (success) {
                "[${idx + 1}/$total] OK   $dirName ($format) frames=$frameCount interval=${intervalMs}ms size=${outputBytes / 1024}KB ${itemDurationMs}ms"
            } else {
                "[${idx + 1}/$total] FAIL $dirName ($format) ${itemDurationMs}ms err=$errorMsg"
            }
            logLines += summaryLine
            Log.i(TAG, summaryLine)

            val progressText = buildString {
                appendLine("progress: ${idx + 1}/$total ok=$succeeded fail=$failed elapsed=${SystemClock.elapsedRealtime() - batchStartMs}ms")
                appendLine("last: $summaryLine")
                for (line in logLines) {
                    appendLine(line)
                }
            }
            progressFile.writeText(progressText, Charsets.UTF_8)
            updateStatus(progressText)
        }

        val totalDurationMs = SystemClock.elapsedRealtime() - batchStartMs
        val doneJson = JSONObject().apply {
            put("total", total)
            put("succeeded", succeeded)
            put("failed", failed)
            put("totalDurationMs", totalDurationMs)
            put("finishedAtMs", System.currentTimeMillis())
            put("results", resultsArray)
        }
        doneTmp.writeText(doneJson.toString(2), Charsets.UTF_8)
        check(doneTmp.renameTo(doneFile)) { "写入 DONE.json 失败" }

        val cacheSummary = if (bakeCached) "\n" + refreshCachedModels() else ""
        val finalHeader = "全部完成: $succeeded/$total 成功, $failed 失败, 总耗时 ${totalDurationMs}ms$cacheSummary\n"
        updateStatus(finalHeader + logLines.joinToString("\n"))
    }

    private fun refreshCachedModels(): String {
        val startMs = SystemClock.elapsedRealtime()
        runBlocking {
            PodModelFrameBaker.bakeMissingCachedModels(this@BatchBakeActivity)
        }
        val prefs = getSharedPreferences(ConfigManager.PREFS_NAME, MODE_PRIVATE)
        val entries = PodImagePrefs.load(prefs)
        val summary = buildString {
            appendLine("缓存动画重烘焙完成 (${SystemClock.elapsedRealtime() - startMs}ms, target=v$BAKED_ANIM_FORMAT_VERSION):")
            for (entry in entries) {
                val model = entry.modelArtwork
                val ready = model != null && entry.animFile(model.productId, model.color) != null
                appendLine("  ${entry.address} (${entry.name}) pid=${model?.productId} color=${model?.color} animVer=${model?.animVersion} ready=$ready")
            }
        }
        Log.i(TAG, summary)
        return summary
    }

    private fun updateStatus(text: String) {
        runOnUiThread { statusView.text = text }
    }

    private fun appendStatus(line: String) {
        runOnUiThread { statusView.text = "${statusView.text}\n$line" }
    }

    companion object {
        private const val TAG = "OppoPods-BatchBake"
        const val EXTRA_BATCH_IN_DIR = "batch_in_dir"
        const val EXTRA_BATCH_OUT_DIR = "batch_out_dir"
        const val EXTRA_BAKE_CACHED = "bakeCached"
        private val running = AtomicBoolean(false)
    }
}
