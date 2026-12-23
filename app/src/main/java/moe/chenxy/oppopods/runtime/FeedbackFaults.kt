package moe.chenxy.oppopods.runtime

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.os.Process
import android.util.AtomicFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import moe.chenxy.oppopods.BuildConfig
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

@Serializable
internal data class FeedbackFrame(val owner: String, val method: String, val line: Int)

@Serializable
internal data class FeedbackFault(
    val kind: String,
    val at: Long,
    val operation: String,
    val versionCode: Int,
    val exception: String?,
    val cause: String?,
    val frames: List<FeedbackFrame>,
    val command: Int?,
    val status: Int?,
) {
    companion object {
        private val name = Regex("[A-Za-z_$][A-Za-z0-9_$]{0,127}")
        private val mac = Regex("(?i)[0-9a-f]{12}")
        private fun symbol(value: String) = name.matches(value) && !mac.containsMatchIn(value)
        private fun owner(value: String) = value.length <= 128 && value.split('.').all(::symbol)
        private fun method(value: String) = value == "<init>" || value == "<clinit>" || symbol(value)
        private val operations = setOf("process", "compatibility_query", "hook", "hook_paused", "hook_install",
            "rfcomm_connect", "rfcomm_read", "control_send", "control_unavailable", "control_rejected",
            "control_timeout", "control_readback_missing", "control_mismatch")

        fun create(kind: String, operation: String, error: Throwable? = null, command: Int? = null,
                   status: Int? = null, at: Long = System.currentTimeMillis()): FeedbackFault {
            val root = error?.cause?.takeUnless { it === error }
            val frames = sequenceOf(root, error).filterNotNull().flatMap { it.stackTrace.asSequence() }
                .filter { owner(it.className) && method(it.methodName) }
                .map { FeedbackFrame(it.className, it.methodName, it.lineNumber.coerceIn(-2, 1_000_000)) }
                .distinct().take(8).toList()
            return FeedbackFault(kind, at, operation, BuildConfig.VERSION_CODE,
                error?.javaClass?.name?.takeIf(::owner), root?.javaClass?.name?.takeIf(::owner), frames,
                command?.takeIf { it in 0..65535 }, status?.takeIf { it in 0..255 })
        }

        fun usable(fault: FeedbackFault, now: Long): Boolean =
            fault.at in (now - 7 * 86_400_000L)..(now + 60_000) && fault.versionCode > 0 &&
                fault.operation in operations && fault.frames.size <= 8 &&
                (fault.exception == null || owner(fault.exception)) && (fault.cause == null || owner(fault.cause)) &&
                fault.frames.all { owner(it.owner) && method(it.method) && it.line in -2..1_000_000 } &&
                (fault.command == null || fault.command in 0..65535) && (fault.status == null || fault.status in 0..255) &&
                fault.kind in setOf("app_crash", "app_native_crash", "app_anr", "app_error", "hook_error", "control_error")
    }
}

@Serializable
internal data class FeedbackDiagnostic(val source: String, val process: String, val event: FeedbackFault)

/** One bounded journal per package/process. Only the existing app-authenticated receipt exports host events. */
internal object FeedbackFaults {
    const val RECEIPT = "feedbackFaults"
    const val APP = "moe.chenxy.oppopods"
    private const val MAX_EVENTS = 6
    private const val MAX_SNAPSHOT = 18_432
    private val lock = Any()
    private val recent = ArrayDeque<FeedbackFault>()
    private val bound = AtomicBoolean()
    private val handlingCrash = AtomicBoolean()
    private val writer by lazy { Executors.newSingleThreadExecutor { Thread(it, "OppoPods-feedback") } }
    @Volatile private var journal: AtomicFile? = null
    private var writeScheduled = false

    fun bind(app: Application) {
        if (!bound.compareAndSet(false, true)) return
        runCatching {
            val process = Application.getProcessName()
            val prefix = "${app.packageName}:"
            val suffix = when {
                process == app.packageName -> "main"
                process.startsWith(prefix) -> {
                    val name = process.removePrefix(prefix).takeIf { Regex("[A-Za-z0-9_.]{1,80}").matches(it) } ?: return
                    "host-$name"
                }
                else -> return
            }
            val file = AtomicFile(File(app.noBackupFilesDir, "oppopods-feedback/$suffix.json"))
            writer.execute {
                val stored = decode(read(file))
                synchronized(lock) {
                    val pending = recent.isNotEmpty()
                    val all = (stored + recent).distinct().sortedBy { it.at }.takeLast(MAX_EVENTS)
                    recent.clear()
                    recent.addAll(all)
                    journal = file
                    if (pending) scheduleWrite()
                }
            }
        }
    }

    fun installCrashCapture(app: Application) {
        val file = runCatching { crashFile(app) }.getOrNull()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                if (file != null && handlingCrash.compareAndSet(false, true)) {
                    val event = FeedbackFault.create("app_crash", "process", error)
                    write(file, Json.encodeToString(listOf(event)))
                }
            } catch (_: Throwable) {
                // Crash capture must never replace Android's original crash handling.
            } finally {
                if (previous != null) previous.uncaughtException(thread, error) else {
                    Process.killProcess(Process.myPid())
                    exitProcess(10)
                }
            }
        }
    }

    fun record(kind: String, operation: String, error: Throwable? = null, command: Int? = null, status: Int? = null) {
        runCatching {
            val event = FeedbackFault.create(kind, operation, error, command, status)
            synchronized(lock) {
                if (recent.any { it.copy(at = event.at) == event && event.at - it.at in 0..15_000 }) return
                if (recent.size == MAX_EVENTS) recent.removeFirst()
                recent.addLast(event)
                scheduleWrite()
            }
        }
    }

    // Called under lock. Snapshot outside disk I/O so callbacks and control transactions can continue.
    private fun scheduleWrite() {
        val file = journal ?: return
        if (writeScheduled) return
        writeScheduled = true
        writer.execute {
            val snapshot = synchronized(lock) {
                writeScheduled = false
                recent.toList()
            }
            runCatching { write(file, Json.encodeToString(snapshot)) }
        }
    }

    fun decode(value: String?): List<FeedbackFault> {
        if (value.isNullOrEmpty() || value.length > MAX_SNAPSHOT) return emptyList()
        val now = System.currentTimeMillis()
        return runCatching {
            Json.decodeFromString<List<FeedbackFault>>(value).take(MAX_EVENTS).filter { FeedbackFault.usable(it, now) }
        }.getOrDefault(emptyList())
    }

    fun snapshot(): String = Json.encodeToString(synchronized(lock) { recent.toList() })

    fun appEvents(app: Application): List<FeedbackDiagnostic> {
        val crash = decode(runCatching { read(crashFile(app)) }.getOrNull())
        val exits = runCatching {
            val updated = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
            val now = System.currentTimeMillis()
            app.getSystemService(ActivityManager::class.java)
                ?.getHistoricalProcessExitReasons(app.packageName, 0, 12).orEmpty()
                .filter { it.processName == app.packageName && it.timestamp in maxOf(updated, now - 7 * 86_400_000L)..now }
                .mapNotNull { exit ->
                    val kind = when (exit.reason) {
                        ApplicationExitInfo.REASON_CRASH -> "app_crash"
                        ApplicationExitInfo.REASON_CRASH_NATIVE -> "app_native_crash"
                        ApplicationExitInfo.REASON_ANR -> "app_anr"
                        else -> return@mapNotNull null
                    }
                    if (kind == "app_crash" && crash.any { it.at in (exit.timestamp - 30_000)..exit.timestamp }) {
                        return@mapNotNull null
                    }
                    FeedbackFault.create(kind, "process", at = exit.timestamp)
                }
        }.getOrDefault(emptyList())
        return (crash + decode(snapshot()) + exits).map { FeedbackDiagnostic(APP, "main", it) }
    }

    private fun crashFile(app: Application) = AtomicFile(File(app.noBackupFilesDir, "oppopods-feedback/crash.json"))

    private fun read(file: AtomicFile): String? = runCatching {
        file.openRead().use { input -> input.readNBytes(MAX_SNAPSHOT + 1).takeIf { it.size <= MAX_SNAPSHOT }?.decodeToString() }
    }.getOrNull()

    private fun write(file: AtomicFile, value: String) {
        val stream = file.startWrite()
        try {
            stream.write(value.encodeToByteArray())
            file.finishWrite(stream)
        } catch (error: Throwable) {
            file.failWrite(stream)
            throw error
        }
    }
}
