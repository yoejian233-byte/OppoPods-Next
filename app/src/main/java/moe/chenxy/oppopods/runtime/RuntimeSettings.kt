package moe.chenxy.oppopods.runtime

import android.app.BroadcastOptions
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.config.ConnectionPopupPreferences

internal fun Context.sendToHost(pkg: String, intent: Intent) {
    require(pkg in HostContract.revisions)
    sendBroadcast(intent.setPackage(pkg).addFlags(
        Intent.FLAG_RECEIVER_REGISTERED_ONLY or Intent.FLAG_RECEIVER_FOREGROUND
    ), null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
}

internal object RuntimeSettings {
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null

    fun install(context: Context) {
        val prefs = context.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
        listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == ConfigManager.PREF_KEY_CONFIG_JSON || key == ConnectionPopupPreferences.KEY_SKIP_LANDSCAPE) {
                publish(context)
            }
        }.also { prefs.registerOnSharedPreferenceChangeListener(it) }
    }

    @Synchronized
    fun publish(context: Context) {
        val prefs = context.getSharedPreferences(ConfigManager.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(ConfigManager.PREF_KEY_CONFIG_JSON, null) ?: return
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        val serial = SystemClock.elapsedRealtimeNanos()
        for (pkg in HostContract.revisions.keys) {
            runCatching {
                context.sendToHost(pkg, Intent(HostContract.SYNC)
                    .putExtra(HostContract.CODE, BuildConfig.VERSION_CODE)
                    .putExtra(HostContract.INSTALL, installed)
                    .putExtra("config", raw)
                    .putExtra("skipLandscape", ConnectionPopupPreferences.skipsLandscape(prefs))
                    .putExtra("serial", serial))
            }.onFailure { android.util.Log.w("OppoPods-Upgrade", "Settings delivery failed for $pkg", it) }
        }
    }
}
