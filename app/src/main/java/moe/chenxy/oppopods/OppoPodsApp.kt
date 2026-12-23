package moe.chenxy.oppopods

import android.app.Application
import android.content.Context
import android.util.Log
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import moe.chenxy.oppopods.artwork.PodImagePrefs
import moe.chenxy.oppopods.artwork.ui.PodModelFrameBaker
import moe.chenxy.oppopods.config.A2dpPreferences
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.config.ConnectionPopupPreferences
import moe.chenxy.oppopods.runtime.FeedbackFaults
import moe.chenxy.oppopods.utils.AppVisibility
import java.util.concurrent.CopyOnWriteArraySet

class OppoPodsApp : Application(), XposedServiceHelper.OnServiceListener {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        FeedbackFaults.installCrashCapture(this)
    }

    override fun onCreate() {
        super.onCreate()
        FeedbackFaults.bind(this)
        AppVisibility.install(this)
        moe.chenxy.oppopods.runtime.RuntimeSettings.install(this)
        XposedServiceHelper.registerListener(this)
        appScope.launch {
            PodModelFrameBaker.bakeMissingCachedModels(this@OppoPodsApp)
        }
    }

    override fun onServiceBind(service: XposedService) {
        Log.d(TAG, "LSPosed service bound api=${service.apiVersion} framework=${service.frameworkName}/${service.frameworkVersionCode}")
        xposedService = service
        val prefs = getSharedPreferences(ConfigManager.PREFS_NAME, MODE_PRIVATE)
        ConfigManager.save(prefs, service, ConfigManager.refreshFromPrefs(prefs))
        ConfigManager.syncLeAudio(this)
        moe.chenxy.oppopods.runtime.RuntimeSettings.publish(this)
        PodImagePrefs.syncToService(prefs, service)
        ConnectionPopupPreferences.sync(prefs, service)
        A2dpPreferences.sync(getSharedPreferences(A2dpPreferences.PREFS_NAME, MODE_PRIVATE), service)
        appScope.launch {
            PodModelFrameBaker.bakeMissingCachedModels(this@OppoPodsApp)
        }
        notifyListeners(service)
    }

    override fun onServiceDied(service: XposedService) {
        if (xposedService == service) {
            Log.d(TAG, "LSPosed service died")
            xposedService = null
            notifyListeners(null)
        }
    }

    private fun notifyListeners(service: XposedService?) {
        listeners.forEach { it(service) }
    }

    companion object {
        private const val TAG = "OppoPods-App"

        @Volatile
        var xposedService: XposedService? = null
            private set

        private val listeners = CopyOnWriteArraySet<(XposedService?) -> Unit>()

        fun addServiceListener(listener: (XposedService?) -> Unit) {
            listeners.add(listener)
            listener(xposedService)
        }

        fun removeServiceListener(listener: (XposedService?) -> Unit) {
            listeners.remove(listener)
        }
    }
}
