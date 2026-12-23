package moe.chenxy.oppopods.hook

import android.app.Application
import android.app.Instrumentation
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.ResultReceiver
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.pods.DeviceModelRegistry
import moe.chenxy.oppopods.runtime.FeedbackFaults
import moe.chenxy.oppopods.runtime.HostContract

internal const val COMPAT_QUERY = "moe.chenxy.oppopods.COMPAT_QUERY"

/** The receiver is local to a running host. Only the installed app may change its state. */
internal class CompatibilityReceiver : HookContext() {
    private var requested = false
    private var lastInstall = 0L
    private val main = Handler(Looper.getMainLooper())
    private var pendingCheck: Runnable? = null

    private fun installedRevision(app: Application): String? {
        val info = app.packageManager.getApplicationInfo(
            BuildConfig.APPLICATION_ID, android.content.pm.PackageManager.GET_META_DATA,
        )
        return HostContract.parseMetadata(info.metaData?.getString("oppopods.runtime.$packageName"))
    }

    // A system package-replacement broadcast can reach a running host even when HyperOS
    // defers launching the module app. Never load executable code from the updated APK.
    private fun checkInstalled(app: Application, process: String, revision: String) {
        if (requested) return
        val target = runCatching { installedRevision(app) }.getOrNull() ?: return
        val busy = if (target != revision) HostContract.busy(app) else false
        val action = HostContract.decide(packageName, process, target, "", busy, requested)
        Log.i("OppoPods-Upgrade", "Resident check process=$process decision=$action")
        when (action) {
            HostContract.Action.KEEP -> DeviceModelRegistry.invalidateCatalogs()
            HostContract.Action.DEFER -> scheduleCheck(app, process, revision, 60_000)
            HostContract.Action.RELOAD -> {
                requested = true
                Process.sendSignal(Process.myPid(), 15)
            }
            else -> Unit
        }
    }

    private fun scheduleCheck(app: Application, process: String, revision: String, wait: Long) {
        pendingCheck?.let { main.removeCallbacks(it) }
        pendingCheck = Runnable { checkInstalled(app, process, revision) }.also { main.postDelayed(it, wait) }
    }

    override fun onHook() {
        val method = Instrumentation::class.java.getDeclaredMethod("callApplicationOnCreate", Application::class.java)
        hookAfter(method) {
            val app = args.firstOrNull() as? Application ?: return@hookAfter
            if (app.packageName != packageName) return@hookAfter
            val process = Application.getProcessName()
            val revision = HostContract.revisions[packageName] ?: return@hookAfter
            FeedbackFaults.bind(app)
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action == Intent.ACTION_PACKAGE_REPLACED &&
                        intent.data?.schemeSpecificPart == BuildConfig.APPLICATION_ID) {
                        scheduleCheck(app, process, revision, 3500)
                    }
                }
            }, IntentFilter(Intent.ACTION_PACKAGE_REPLACED).apply {
                addDataScheme("package")
                addDataSchemeSpecificPart(BuildConfig.APPLICATION_ID, android.os.PatternMatcher.PATTERN_LITERAL)
            }, Context.RECEIVER_EXPORTED)
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (sentFromPackage != BuildConfig.APPLICATION_ID || intent.`package` != packageName) return
                    runCatching {
                        if (sentFromUid != context.packageManager.getPackageUid(BuildConfig.APPLICATION_ID, 0)) return
                        when (intent.action) {
                            COMPAT_QUERY -> {
                                val reply = intent.getParcelableExtra("reply", ResultReceiver::class.java) ?: return
                                reply.send(0, Bundle().apply {
                                    putString(HostContract.PROCESS, process)
                                    putString("hooks", HookHealth.summary())
                                    putString(FeedbackFaults.RECEIPT, FeedbackFaults.snapshot())
                                    putString(HostContract.REV, revision)
                                    putString(HostContract.VERSION, BuildConfig.VERSION_NAME)
                                    putInt(HostContract.CODE, BuildConfig.VERSION_CODE)
                                })
                            }
                            HostContract.SYNC -> {
                                val install = intent.getLongExtra(HostContract.INSTALL, 0)
                                if (install < lastInstall) return
                                if (install > lastInstall && intent.getIntExtra(HostContract.CODE, 0) != BuildConfig.VERSION_CODE) {
                                    DeviceModelRegistry.invalidateCatalogs()
                                }
                                lastInstall = install
                                ConfigManager.acceptRuntimeSettings(
                                    intent.getStringExtra("config") ?: return,
                                    intent.getBooleanExtra("skipLandscape", true),
                                    intent.getLongExtra("serial", 0),
                                )
                            }
                            HostContract.RELOAD -> {
                                if (requested || intent.getStringExtra(HostContract.PROCESS) != process ||
                                    intent.getStringExtra("loaded") != revision) return
                                val target = intent.getStringExtra(HostContract.REV) ?: return
                                if (HostContract.decide(packageName, process, target, "", false, false) !=
                                    HostContract.Action.RELOAD) return
                                val update = intent.getLongExtra(HostContract.INSTALL, 0)
                                val code = intent.getIntExtra(HostContract.CODE, 0)
                                val reply = intent.getParcelableExtra("reply", ResultReceiver::class.java) ?: return
                                val installed = app.packageManager.getPackageInfo(BuildConfig.APPLICATION_ID, 0)
                                if (update <= 0 || installed.lastUpdateTime != update ||
                                    installed.longVersionCode != code.toLong() || installedRevision(app) != target) return
                                if (HostContract.busy(app)) {
                                    scheduleCheck(app, process, revision, 60_000)
                                    reply.send(1, null)
                                    return
                                }
                                // The host rechecks its own installed metadata immediately before acting.
                                scheduleCheck(app, process, revision, 180)
                                reply.send(0, null)
                            }
                        }
                    }.onFailure { Log.w("OppoPods-Upgrade", "Host request failed", it) }
                }
            }, IntentFilter(COMPAT_QUERY).apply {
                addAction(HostContract.SYNC)
                addAction(HostContract.RELOAD)
            }, Context.RECEIVER_EXPORTED)
        }
    }
}
