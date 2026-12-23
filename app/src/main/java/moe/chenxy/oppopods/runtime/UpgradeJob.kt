package moe.chenxy.oppopods.runtime

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.hook.COMPAT_QUERY
import moe.chenxy.oppopods.runtime.HostContract.Action

class UpgradeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) UpgradeJob.schedule(context)
    }
}

private const val TAG = "OppoPods-Upgrade"
private const val STORE = "oppopods_upgrade"
private const val JOB = 0x4f5055

// A resident host cannot resolve the new APK's anonymous ResultReceiver subclass.
// Parcel just its Binder and send a boot-class ResultReceiver over the process boundary.
internal fun ResultReceiver.forHost(): ResultReceiver {
    val parcel = android.os.Parcel.obtain()
    return try {
        writeToParcel(parcel, 0)
        parcel.setDataPosition(0)
        ResultReceiver.CREATOR.createFromParcel(parcel)
    } finally {
        parcel.recycle()
    }
}

private data class RunningHost(val pkg: String, val process: String, val revision: String?, val hooks: String)

private suspend fun Context.probe(packages: Set<String>): List<RunningHost> {
    val observed = ConcurrentHashMap<String, RunningHost>()
    for (pkg in packages) {
        val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
            override fun onReceiveResult(resultCode: Int, data: Bundle?) {
                val name = data?.getString(HostContract.PROCESS) ?: return
                if (HostContract.matchesProcess(pkg, name)) {
                    observed[name] = RunningHost(pkg, name, data.getString(HostContract.REV),
                        data.getString("hooks").orEmpty())
                }
            }
        }
        sendToHost(pkg, Intent(COMPAT_QUERY).putExtra("reply", receiver.forHost()))
    }
    delay(1400)
    return observed.values.toList()
}

/** The one-time migration from hooks without a self-reload receiver only targets Bluetooth. */
private fun legacyRoot(command: String): Boolean = runCatching {
    val process = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
    try {
        process.waitFor(25, TimeUnit.SECONDS) && process.exitValue() == 0
    } finally {
        if (process.isAlive) process.destroy()
    }
}.getOrDefault(false)

private suspend fun Context.requestReload(host: RunningHost, install: Long): Boolean {
    val result = CompletableDeferred<Boolean>()
    val reply = object : ResultReceiver(Handler(Looper.getMainLooper())) {
        override fun onReceiveResult(resultCode: Int, data: Bundle?) {
            result.complete(resultCode == 0)
        }
    }
    sendToHost(host.pkg, Intent(HostContract.RELOAD)
        .putExtra(HostContract.PROCESS, host.process)
        .putExtra("loaded", host.revision)
        .putExtra(HostContract.REV, HostContract.revisions.getValue(host.pkg))
        .putExtra(HostContract.INSTALL, install)
        .putExtra(HostContract.CODE, BuildConfig.VERSION_CODE)
        .putExtra("reply", reply.forHost()))
    return withTimeoutOrNull(2500) { result.await() } == true
}

class UpgradeJob : JobService() {
    private var task: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        task = CoroutineScope(Dispatchers.IO).launch {
            val retry = try {
                reconcile()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Upgrade check failed", e)
                false
            }
            withContext(Dispatchers.Main) { jobFinished(params, retry) }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return true
    }

    private suspend fun reconcile(): Boolean {
        val prefs = getSharedPreferences(STORE, MODE_PRIVATE)
        val install = packageManager.getPackageInfo(packageName, 0).lastUpdateTime
        if (prefs.getLong("done", 0) == install) return false
        if (prefs.getLong("install", 0) != install) {
            if (!prefs.edit().clear().putLong("install", install).commit()) return true
        }
        RuntimeSettings.publish(this)
        ConfigManager.syncLeAudio(this)
        val hosts = probe(HostContract.revisions.keys)
        val busy = HostContract.busy(this)
        var deferred = false
        var failed = false
        var bluetooth = "未收到蓝牙回执"
        for (host in hosts.sortedBy { it.process }) {
            currentCoroutineContext().ensureActive()
            val bt = host.process == HostContract.BT
            val key = "requested." + host.process
            val decision = HostContract.decide(host.pkg, host.process, host.revision, host.hooks,
                busy, prefs.getBoolean(key, false))
            Log.i(TAG, "process=${host.process} decision=$decision loaded=${host.revision} target=${HostContract.revisions[host.pkg]}")
            when (decision) {
                Action.UNKNOWN -> continue
                Action.KEEP -> {
                    if (bt) bluetooth = if (prefs.getBoolean(key, false)) "蓝牙重载已确认" else "蓝牙兼容，已保留连接"
                    continue
                }
                Action.DEFER -> {
                    deferred = true
                    if (bt) bluetooth = "通话或播放结束后自动重载蓝牙"
                    continue
                }
                Action.ALREADY_REQUESTED -> {
                    if (bt) bluetooth = "已请求蓝牙重载，等待新版回执"
                    failed = true
                    continue
                }
                else -> Unit
            }
            if (decision == Action.MIGRATE) {
                // Obtain authorization before the last process and audio checks, never after.
                if (!legacyRoot("test \"$(id -u)\" = 0")) {
                    bluetooth = "旧版蓝牙模块需要一次 Root 授权或手动重载"
                    failed = true
                    continue
                }
                val live = probe(setOf(HostContract.BT)).singleOrNull { it.process == HostContract.BT }
                if (live == null || HostContract.decide(live.pkg, live.process, live.revision, live.hooks,
                        false, false) != Action.MIGRATE) {
                    deferred = true
                    continue
                }
            }
            if (HostContract.busy(this)) { deferred = true; continue }
            if (packageManager.getPackageInfo(packageName, 0).lastUpdateTime != install) return false
            currentCoroutineContext().ensureActive()
            // Durable before sending. Even if the job is stopped here it cannot loop on a host.
            if (!prefs.edit().putBoolean(key, true).commit()) return true
            val sent = if (decision == Action.MIGRATE) {
                legacyRoot("set -- $(pidof com.android.bluetooth); [ \"$#\" = 1 ] && kill -TERM \"$1\"")
            } else requestReload(host, install)
            if (!sent) {
                if (bt) bluetooth = "蓝牙重载未确认，请检查模块权限"
                failed = true
                continue
            }
            if (bt) {
                var verified = false
                for (wait in listOf(2300L, 4000L, 6500L)) {
                    delay(wait)
                    verified = probe(setOf(host.pkg)).any {
                        it.process == host.process && it.revision == HostContract.revisions[it.pkg]
                    }
                    if (verified) break
                }
                bluetooth = if (verified) "蓝牙重载已确认" else "已请求蓝牙重载，等待新版回执"
                if (!verified) failed = true
                Log.i(TAG, "Bluetooth reload verified=$verified")
            }
        }
        val missing = hosts.none { it.process == HostContract.BT }
        val tries = prefs.getInt("checks", 0) + 1
        val retry = deferred || (missing && tries < 3)
        val update = prefs.edit().putString("status", bluetooth).putInt("checks", tries)
        if (!retry && !failed && !missing) update.putLong("done", install)
        update.commit()
        Log.i(TAG, "Update check complete: $bluetooth retry=$retry")
        return retry
    }

    companion object {
        fun status(context: Context): String? {
            val prefs = context.getSharedPreferences(STORE, MODE_PRIVATE)
            val install = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            if (prefs.getLong("install", 0) != install) return null
            return prefs.getString("status", null)
        }

        fun onStatus(context: Context, changed: (String?) -> Unit): () -> Unit {
            val prefs = context.getSharedPreferences(STORE, MODE_PRIVATE)
            val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
                if (key == null || key == "status") changed(status(context))
            }
            prefs.registerOnSharedPreferenceChangeListener(listener)
            changed(status(context))
            return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
        }

        @Synchronized
        fun schedule(context: Context) {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            if (info.lastUpdateTime <= info.firstInstallTime) return
            val prefs = context.getSharedPreferences(STORE, MODE_PRIVATE)
            if (prefs.getLong("done", 0) == info.lastUpdateTime) return
            val jobs = context.getSystemService(JobScheduler::class.java)
            if (jobs.getPendingJob(JOB)?.extras?.getLong("install") == info.lastUpdateTime) return
            val job = JobInfo.Builder(JOB, ComponentName(context, UpgradeJob::class.java))
                .setExtras(android.os.PersistableBundle().apply { putLong("install", info.lastUpdateTime) })
                .setOverrideDeadline(0)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_LINEAR)
                .build()
            Log.i(TAG, "Update ${BuildConfig.VERSION_CODE} scheduled=${jobs.schedule(job)}")
        }
    }
}
