package moe.chenxy.oppopods.ui

import android.content.SharedPreferences
import moe.chenxy.oppopods.bluetooth.EarphoneAddresses
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.pods.Tier1Capabilities

private const val SPATIAL_AUDIO_PREF_KEY = "spatial_audio_mode"

/** 生成按规范化 MAC 隔离的空间音频配置键；地址无效时返回 null。 */
internal fun spatialAudioModePrefKey(
    earphoneAddresses: EarphoneAddresses,
    address: String?,
): String? {
    val trimmed = address?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return "${SPATIAL_AUDIO_PREF_KEY}_${earphoneAddresses.canonical(trimmed)}"
}

/** 读取指定 MAC 的空间音频模式；若该设备尚未迁移过独立键，则回退读取旧全局配置。 */
internal fun readSpatialAudioMode(
    prefs: SharedPreferences,
    earphoneAddresses: EarphoneAddresses,
    address: String?,
): Int {
    val macKey = spatialAudioModePrefKey(earphoneAddresses, address)
    val raw = when {
        macKey != null && prefs.contains(macKey) ->
            prefs.getInt(macKey, ConfigManager.SPATIAL_AUDIO_OFF)
        else ->
            prefs.getInt(SPATIAL_AUDIO_PREF_KEY, ConfigManager.SPATIAL_AUDIO_OFF)
    }
    return raw.coerceIn(
        ConfigManager.SPATIAL_AUDIO_OFF,
        ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING,
    )
}

/** 写入指定 MAC 的空间音频模式，并返回归一化后的模式值。 */
internal fun writeSpatialAudioMode(
    prefs: SharedPreferences,
    earphoneAddresses: EarphoneAddresses,
    address: String?,
    mode: Int,
): Int {
    val normalized = mode.coerceIn(
        ConfigManager.SPATIAL_AUDIO_OFF,
        ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING,
    )
    val key = spatialAudioModePrefKey(earphoneAddresses, address) ?: SPATIAL_AUDIO_PREF_KEY
    prefs.edit().putInt(key, normalized).apply()
    return normalized
}

/**
 * 校验状态广播是否属于当前目标设备：
 * 当界面已绑定有效地址且广播携带非空地址时，必须通过 [EarphoneAddresses.same] 匹配；
 * 任一侧地址为空时不阻断，以兼容无地址旧广播及冷启动先行消息。
 */
internal fun matchesTargetEarphone(
    earphoneAddresses: EarphoneAddresses,
    targetAddress: String?,
    broadcastAddress: String?,
): Boolean {
    if (targetAddress.isNullOrBlank() || broadcastAddress.isNullOrBlank()) return true
    return earphoneAddresses.same(targetAddress, broadcastAddress)
}

/** Control-ready addresses and read-back state for the device list, shared by both pickers. */
internal data class ConnectedEarphones(private val hiResByAddress: Map<String, Boolean> = emptyMap()) {
    fun addresses(roles: EarphoneAddresses): Set<String> =
        hiResByAddress.keys.mapNotNull(roles::controlAddress).toSet()

    fun missingFrom(roles: EarphoneAddresses, tracked: List<String>): Set<String> =
        addresses(roles) - tracked.mapNotNull(roles::controlAddress).toSet()

    fun hiResAddresses(roles: EarphoneAddresses): Set<String> =
        hiResByAddress.filterValues { it }.keys.mapNotNull(roles::controlAddress).toSet()

    fun connected(roles: EarphoneAddresses, address: String) =
        if (roles.isAudioOnly(address) || address.isBlank()) this
        else withHiRes(roles, address, hiRes = null, allowNew = true)

    fun updateHiRes(roles: EarphoneAddresses, address: String, enabled: Boolean) =
        withHiRes(roles, address, enabled, allowNew = false)

    private fun withHiRes(roles: EarphoneAddresses, address: String, hiRes: Boolean?, allowNew: Boolean): ConnectedEarphones {
        val matching = hiResByAddress.filterKeys { roles.same(it, address) }
        if (matching.isEmpty() && !allowNew) return this
        val value = hiRes ?: matching.values.any { it }
        return ConnectedEarphones((hiResByAddress - matching.keys) + (roles.canonical(address) to value))
    }

    fun disconnected(roles: EarphoneAddresses, address: String): ConnectedEarphones =
        ConnectedEarphones(hiResByAddress.filterKeys { !roles.same(it, address) })
}

/** Discovery and replay broadcasts always update the device list, but only the selected device owns detail state. */
internal fun acceptsEarphoneDetails(
    roles: EarphoneAddresses,
    incomingAddress: String,
    selection: String?,
    currentAddress: String,
): Boolean {
    val target = selection?.takeIf { it.isNotBlank() } ?: currentAddress
    return target.isBlank() || roles.same(target, incomingAddress)
}

/** Manual requests own the timeout and failure dialog. Background recovery never opens one. */
internal data class ConnectionFeedback(
    val requested: String? = null,
    val recovering: String? = null,
    val failed: String? = null,
) {
    fun settled(roles: EarphoneAddresses, address: String?): ConnectionFeedback = copy(
        requested = requested?.takeUnless { roles.same(it, address) },
        recovering = recovering?.takeUnless { roles.same(it, address) },
        failed = failed?.takeUnless { roles.same(it, address) },
    )

    fun error(roles: EarphoneAddresses, address: String?): ConnectionFeedback =
        if (roles.same(requested, address)) ConnectionFeedback(failed = requested)
        else copy(recovering = recovering?.takeUnless { roles.same(it, address) })

    fun progress(roles: EarphoneAddresses, address: String?): ConnectionFeedback =
        if (requested != null || address.isNullOrBlank() || roles.same(failed, address)) this
        else copy(recovering = address)
}

/** 结合静态机型能力与运行时探测结果判定双设备远程管理是否可用。 */
internal fun isDualDeviceControlEnabled(
    connected: Boolean,
    tier1Capabilities: Tier1Capabilities,
    runtimeControlSupported: Boolean?,
): Boolean {
    if (!connected || !tier1Capabilities.multiDeviceControlSupported) return false
    return runtimeControlSupported != false
}
