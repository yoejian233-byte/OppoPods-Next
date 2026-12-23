package moe.chenxy.oppopods.hook

import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.RequiresApi
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import moe.chenxy.oppopods.config.A2dpPreferences
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.hook.leaudio.OppoLeAudioHook
import moe.chenxy.oppopods.hook.milink.MiLinkServiceHook
import moe.chenxy.oppopods.hook.popup.MiuiNativePopupHook
import moe.chenxy.oppopods.hook.settings.SettingsLhdcHook

class HookEntry : XposedModule() {
    private val TAG = "OppoPods-HookEntry"
    private val configListeners = mutableListOf<SharedPreferences.OnSharedPreferenceChangeListener>()

    @RequiresApi(Build.VERSION_CODES.Q)
    override fun onPackageLoaded(param: PackageLoadedParam) {
        if (!param.isFirstPackage || HyperCompatibility.currentMajor == null) return
        if (param.packageName !in setOf("com.android.bluetooth", "com.android.settings",
                "com.xiaomi.bluetooth", "com.milink.service")) return
        Log.module = this
        fun install(name: String, create: () -> HookContext) {
            HookHealth.install(name) {
                val hook = create()
                hook.feature = name
                loadHook(hook, param.defaultClassLoader, param.packageName)
            }
        }
        install("诊断") { CompatibilityReceiver() }
        when (param.packageName) {
            "com.android.bluetooth" -> {
                install("连接") { HeadsetStateDispatcher }
                install("LE Audio") { OppoLeAudioHook() }
                install("电量") { BluetoothUpstreamHeadsetHook() }
                install("状态栏") { ForceStatusBarHeadsetIconGuard }
                install("A2DP") { A2dpSampleRateHook(getRemotePreferences(A2dpPreferences.PREFS_NAME)) }
            }
            "com.android.settings" -> install("LHDC") { SettingsLhdcHook }
            "com.milink.service" -> install("MiLink") { MiLinkServiceHook }
            "com.xiaomi.bluetooth" -> {
                install("提示") { MiBluetoothToastHook }
                install("电量") { BluetoothUpstreamHeadsetHook() }
                install("状态栏") { ForceStatusBarHeadsetIconGuard }
                install("原生弹窗") { MiuiNativePopupHook() }
            }
        }
    }

    private fun loadHook(hook: HookContext, classLoader: ClassLoader, packageName: String) {
        hook.module = this
        hook.appClassLoader = classLoader
        hook.packageName = packageName
        if (hook is CompatibilityReceiver) return hook.onHook()
        hook.prefs = getRemotePreferences("oppopods_settings")
        Log.d(TAG, "loadHook package=$packageName hook=${hook.javaClass.simpleName}")
        if (configListeners.isNotEmpty()) return hook.onHook()
        ConfigManager.init(hook.prefs)
        val updates = HookHealth.guard("配置更新")
        val configListener = SharedPreferences.OnSharedPreferenceChangeListener { sharedPreferences, key ->
            if (key == ConfigManager.PREF_KEY_CONFIG_JSON) {
                updates.run(Unit) { ConfigManager.refreshFromPrefs(sharedPreferences) }
            }
        }
        hook.prefs.registerOnSharedPreferenceChangeListener(configListener)
        configListeners.add(configListener)
        hook.onHook()
    }
}
