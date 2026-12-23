package moe.chenxy.oppopods.artwork

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.bluetooth.BluetoothAdapter
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.util.Log
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.OppoPodsApp
import moe.chenxy.oppopods.artwork.ui.PodModelFrameBaker
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.pods.DeviceModelRegistry
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction

internal object PodArtworkDownload {
    const val ACTION_AUTO_DOWNLOAD = "chen.action.oppopods.download_pod_artwork"
    private const val AUTO_DOWNLOAD_PREF = "auto_pod_artwork_download"
    private val productIdPattern = Regex("[0-9A-Fa-f]{6}")

    enum class Status { WAITING, DOWNLOADING, DONE, FAILED }

    private val _status = MutableStateFlow<Map<String, Status>>(emptyMap())
    val status = _status.asStateFlow()

    fun isAutoEnabled(context: Context): Boolean = prefs(context).getBoolean(AUTO_DOWNLOAD_PREF, true)

    fun setAutoEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(AUTO_DOWNLOAD_PREF, enabled).apply()
        if (enabled) return
        val scheduler = scheduler(context)
        scheduler.allPendingJobs.filter { job ->
            job.service.className == PodArtworkDownloadService::class.java.name &&
                !job.extras.getBoolean("manual")
        }.forEach { job ->
            scheduler.cancel(job.id)
            job.extras.getString("address")?.let { updateStatus(it, null) }
        }
    }

    fun identifyModel(context: Context, reportedId: String?, name: String): String? =
        reportedId?.takeIf { it != "000000" && productIdPattern.matches(it) }?.uppercase()
            ?: DeviceModelRegistry.byDeviceName(context, name)?.modelId?.takeIf(productIdPattern::matches)

    fun onEarbudsConnected(
        context: Context,
        address: String,
        name: String,
        reportedProductId: String?,
        color: Int?,
        connectedAt: Long,
    ) {
        val productId = identifyModel(context, reportedProductId, name) ?: return
        runCatching {
            context.sendBroadcast(Intent(ACTION_AUTO_DOWNLOAD).apply {
                setClassName(BuildConfig.APPLICATION_ID, PodArtworkConnectionReceiver::class.java.name)
                putExtra("address", address)
                putExtra("device_name", name)
                putExtra("product_id", productId)
                putExtra("artwork_color", color ?: -1)
                putExtra("connected_at", connectedAt)
            })
        }.onFailure { Log.w("OppoPods-Images", "Could not request earphone artwork", it) }
    }

    fun schedule(
        context: Context,
        address: String,
        name: String,
        productId: String,
        color: Int?,
        manual: Boolean,
        connectedAt: Long = 0L,
    ) {
        val key = address.uppercase()
        if (!BluetoothAdapter.checkBluetoothAddress(key) || !productIdPattern.matches(productId)) return
        val reportedColor = color?.takeIf { it in 0..15 }
        val prefs = prefs(context)
        if (!manual && (!isAutoEnabled(context) || connectedAt <= PodImagePrefs.clearedAt(prefs, key))) return
        val saved = PodImagePrefs.find(prefs, key)
        val hasPrebaked = hasPrebakedFile(context, productId, reportedColor)
        val hasModel = saved?.modelFile(productId, reportedColor) != null
        if (!manual && (saved?.animFile(productId, reportedColor) != null || (!hasPrebaked && !hasModel))) return
        val scheduler = scheduler(context)
        val id = jobId(key)
        val component = ComponentName(context, PodArtworkDownloadService::class.java)
        scheduler.getPendingJob(id)?.let { pending ->
            if (pending.service == component) {
                val pendingColor = pending.extras.getInt("color", -1)
                val modelChanged = !productId.equals(pending.extras.getString("product_id"), ignoreCase = true)
                val colorChanged = reportedColor != null && reportedColor != pendingColor
                if (pending.extras.getBoolean("manual") || (!manual && !modelChanged && !colorChanged)) return
            }
            scheduler.cancel(id)
        }
        val extras = PersistableBundle().apply {
            putString("address", key)
            putString("name", name)
            putString("product_id", productId)
            putInt("color", reportedColor ?: -1)
            putBoolean("manual", manual)
            putLong("connected_at", connectedAt)
            putLong("requested_at", System.currentTimeMillis())
        }
        fun job(expedited: Boolean): JobInfo =
            JobInfo.Builder(id, component)
                .setExtras(extras)
                .setExpedited(expedited)
                .build()
        val expedited = manual && runCatching {
            scheduler.schedule(job(true)) == JobScheduler.RESULT_SUCCESS
        }.getOrDefault(false)
        val scheduled = expedited || runCatching { scheduler.schedule(job(false)) == JobScheduler.RESULT_SUCCESS }
            .onFailure { Log.w("OppoPods-Images", "Could not schedule local artwork preparation", it) }
            .getOrDefault(false)
        updateStatus(key, if (scheduled) Status.WAITING else Status.FAILED)
    }

    fun cancel(context: Context, address: String) {
        val key = address.uppercase()
        scheduler(context).cancel(jobId(key))
        updateStatus(key, null)
    }

    fun updateStatus(address: String, value: Status?) {
        _status.update { if (value == null) it - address else it + (address to value) }
    }

    fun prefs(context: Context) = context.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)

    /** 获取指定产品 ID 的默认配色编号：优先取模型注册表预设（>= 0），再回退到目录/内置映射 */
    internal fun defaultColor(productId: String, context: Context? = null): Int {
        val registryColor = context?.let {
            runCatching { DeviceModelRegistry.byProductId(it, productId)?.defaultColor }.getOrNull()
        }
        if (registryColor != null && registryColor >= 0) return registryColor
        return DeviceModelRegistry.defaultColorForModel(productId, context)
    }

    /** 本地动画优先采用耳机上报的配色，再尝试默认色和已知配色。 */
    internal fun modelColorCandidates(
        productId: String,
        reportedColor: Int?,
        context: Context? = null,
    ): List<Int> {
        val modelDefault = defaultColor(productId, context)
        val fetch14Colors = DeviceModelRegistry.fetch14ColorsForModel(productId, context)
        return (listOfNotNull(reportedColor, modelDefault) + fetch14Colors)
            .filter { it in 0..15 }
            .distinct()
    }

    internal fun prebakedFrameFile(context: Context, productId: String, color: Int): File =
        File(context.filesDir, "prebaked_frames/${productId.uppercase()}_${color}_frames_v${BAKED_ANIM_FORMAT_VERSION}.zip")

    private fun hasPrebakedFile(context: Context, productId: String, reportedColor: Int?): Boolean =
        modelColorCandidates(productId, reportedColor, context)
            .any { prebakedFrameFile(context, productId, it).isFile }

    private fun readValidPrebakedBytes(file: File): ByteArray? {
        if (!file.isFile || file.length() !in 1L..(64L * 1024 * 1024L)) return null
        val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
        return bytes.takeIf { PodImageLoader.parseFrameArchive(it) != null }
    }

    private fun scheduler(context: Context) = requireNotNull(context.getSystemService(JobScheduler::class.java))

    private fun jobId(address: String): Int = 0x50000000 or (address.hashCode() and 0x0FFFFFFF)

    suspend fun prepareLocalAnimation(
        context: Context,
        address: String,
        name: String,
        productId: String,
        preferredColor: Int,
        manual: Boolean,
        connectedAt: Long,
        requestedAt: Long,
    ): Status? = withContext(Dispatchers.IO) {
        val prefs = prefs(context)
        fun stillRequested(): Boolean {
            ensureActive()
            val clearedAt = PodImagePrefs.clearedAt(prefs, address)
            return requestedAt > clearedAt && (manual || (connectedAt > clearedAt && isAutoEnabled(context)))
        }

        if (!stillRequested()) return@withContext null
        val saved = PodImagePrefs.find(prefs, address)
        val reportedColor = preferredColor.takeIf { it in 0..15 }
        val modelColors = modelColorCandidates(productId, reportedColor, context)
        val service = OppoPodsApp.xposedService
        var animBaked = false

        // 优先使用本地预渲染动画。
        val existingAnimReady = !manual && saved?.animFile(productId, reportedColor) != null
        var installedPrebaked = false
        if (!existingAnimReady) {
            for (candidateColor in modelColors) {
                if (!stillRequested()) return@withContext null
                val prebakedFile = prebakedFrameFile(context, productId, candidateColor)
                val prebakedBytes = readValidPrebakedBytes(prebakedFile) ?: continue
                if (!stillRequested()) return@withContext null
                if (PodImagePrefs.saveModelAnimation(
                        context = context,
                        prefs = prefs,
                        service = service,
                        address = address,
                        productId = productId.uppercase(),
                        color = candidateColor,
                        animVersion = BAKED_ANIM_FORMAT_VERSION,
                        bytes = prebakedBytes,
                        requestedAt = requestedAt,
                        name = name,
                        createModelIfMissing = true,
                    )
                ) {
                    installedPrebaked = true
                    animBaked = true
                    notifyArtworkUpdated(context)
                    break
                }
            }
        }

        if (!stillRequested()) return@withContext null
        val latestSaved = PodImagePrefs.find(prefs, address)
        val modelMeta = latestSaved?.modelArtwork
        val modelFile = latestSaved?.modelFile(productId, reportedColor)
        if (!installedPrebaked && modelFile != null && modelMeta != null &&
            latestSaved.animFile(modelMeta.productId, modelMeta.color) == null
        ) {
            val prebakedBytes = readValidPrebakedBytes(
                prebakedFrameFile(context, modelMeta.productId, modelMeta.color),
            )
            animBaked = if (prebakedBytes != null) {
                PodImagePrefs.saveModelAnimation(
                    context = context,
                    prefs = prefs,
                    service = service,
                    address = address,
                    productId = modelMeta.productId,
                    color = modelMeta.color,
                    animVersion = BAKED_ANIM_FORMAT_VERSION,
                    bytes = prebakedBytes,
                    requestedAt = requestedAt,
                    name = name,
                    createModelIfMissing = true,
                ).also { if (it) notifyArtworkUpdated(context) }
            } else {
                PodModelFrameBaker.bakeForEarphone(
                    context = context,
                    prefs = prefs,
                    service = service,
                    address = address,
                    productId = modelMeta.productId,
                    color = modelMeta.color,
                    modelFile = modelFile,
                    requestedAt = requestedAt,
                )
            }
        }
        if (!stillRequested()) return@withContext null
        when {
            animBaked || latestSaved?.animFile(productId, reportedColor) != null -> Status.DONE
            manual -> Status.FAILED
            else -> null
        }
    }

    private fun notifyArtworkUpdated(context: Context) {
        runCatching {
            context.sendBroadcast(Intent(OppoPodsAction.ACTION_CONFIG_CHANGED).apply {
                setPackage("com.xiaomi.bluetooth")
            })
        }
    }
}

class PodArtworkConnectionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PodArtworkDownload.ACTION_AUTO_DOWNLOAD) return
        val address = intent.getStringExtra("address") ?: return
        val productId = intent.getStringExtra("product_id") ?: return
        PodArtworkDownload.schedule(
            context = context,
            address = address,
            name = intent.getStringExtra("device_name").orEmpty(),
            productId = productId,
            color = intent.getIntExtra("artwork_color", -1).takeIf { it >= 0 },
            manual = false,
            connectedAt = intent.getLongExtra("connected_at", 0),
        )
    }
}

class PodArtworkDownloadService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val jobs = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val extras = params.extras
        val address = extras.getString("address") ?: return false
        val product = extras.getString("product_id") ?: return false
        PodArtworkDownload.updateStatus(address, PodArtworkDownload.Status.DOWNLOADING)
        jobs[params.jobId] = scope.launch {
            val status = try {
                PodArtworkDownload.prepareLocalAnimation(
                    applicationContext, address, extras.getString("name").orEmpty(), product,
                    extras.getInt("color"), extras.getBoolean("manual"), extras.getLong("connected_at"),
                    extras.getLong("requested_at"),
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("OppoPods-Images", "Local artwork preparation failed", error)
                PodArtworkDownload.Status.FAILED
            }
            currentCoroutineContext().ensureActive()
            PodArtworkDownload.updateStatus(address, status)
            jobs.remove(params.jobId)
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        params.extras.getString("address")?.let { PodArtworkDownload.updateStatus(it, null) }
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
