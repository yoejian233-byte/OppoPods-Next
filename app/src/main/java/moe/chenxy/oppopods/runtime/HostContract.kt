package moe.chenxy.oppopods.runtime

import android.content.Context
import android.media.AudioManager
import moe.chenxy.oppopods.BuildConfig

/** Wire constants are shared by APKs built at different times. */
internal object HostContract {
    const val BT = "com.android.bluetooth"
    const val SYNC = "moe.chenxy.oppopods.RUNTIME_SETTINGS"
    const val RELOAD = "moe.chenxy.oppopods.RELOAD_CHANGED_HOST"
    const val REV = "runtimeRevision"
    const val INSTALL = "installTime"
    const val VERSION = "moduleVersion"
    const val PROCESS = "process"
    const val CODE = "moduleCode"
    val revisions = mapOf(
        BT to BuildConfig.RUNTIME_BT,
        "com.xiaomi.bluetooth" to BuildConfig.RUNTIME_XIAOMI,
        "com.milink.service" to BuildConfig.RUNTIME_MILINK,
        "com.android.settings" to BuildConfig.RUNTIME_SETTINGS,
    )

    private val digestPattern = Regex("[0-9a-f]{32}")

    fun parseMetadata(value: String?): String? =
        value?.takeIf { it.startsWith("v1:") }?.substring(3)?.takeIf(digestPattern::matches)

    fun busy(context: Context): Boolean = runCatching {
        val audio = context.getSystemService(AudioManager::class.java)
        audio.mode != AudioManager.MODE_NORMAL || audio.isMusicActive
    }.getOrDefault(true)

    fun matchesProcess(pkg: String, process: String) =
        pkg in revisions && (process == pkg || process.startsWith("$pkg:"))

    enum class Action { KEEP, RELOAD, MIGRATE, DEFER, UNKNOWN, ALREADY_REQUESTED }

    fun decide(pkg: String, process: String, revision: String?, legacyHooks: String,
               busy: Boolean, requested: Boolean): Action {
        if (!matchesProcess(pkg, process)) return Action.UNKNOWN
        if (revision == revisions[pkg]) return Action.KEEP
        val legacy = revision == null && process == BT && pkg == BT && "A2DP ×" in legacyHooks
        if (!legacy && (revision == null || !digestPattern.matches(revision))) return Action.UNKNOWN
        if (requested) return Action.ALREADY_REQUESTED
        if (busy) return Action.DEFER
        return if (legacy) Action.MIGRATE else Action.RELOAD
    }
}
