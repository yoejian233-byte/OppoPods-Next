package moe.chenxy.oppopods.hook.milink

import android.content.SharedPreferences
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import moe.chenxy.melody.core.session.MacAddressKey
import moe.chenxy.oppopods.artwork.EarphonePref
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.pods.DeviceCapabilities
import moe.chenxy.oppopods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.oppopods.utils.miuiStrongToast.data.PodParams

/**
 * 单个蓝牙设备在 MiLink / Settings Hook 中的隔离状态快照。
 */
internal data class MiLinkDeviceState(
    val address: String,
    val productId: String? = null,
    val deviceName: String? = null,
    val anc: Int = 1,
    val ancDepthHint: Int = 0,
    val gameMode: Boolean = false,
    val transparencyVocal: Boolean = false,
    val spatialAudioMode: Int = ConfigManager.SPATIAL_AUDIO_OFF,
    val leftBattery: Int = 0,
    val leftCharging: Boolean = false,
    val leftConnected: Boolean = false,
    val rightBattery: Int = 0,
    val rightCharging: Boolean = false,
    val rightConnected: Boolean = false,
    val caseBattery: Int = 0,
    val caseCharging: Boolean = false,
    val caseConnected: Boolean = false,
    val findRinging: Boolean = false,
    val windReduction: Boolean? = null, // current session only, never persist
    val connected: Boolean = false,
) {
    fun toBatteryParams(): BatteryParams = BatteryParams(
        left = PodParams(leftBattery, leftCharging, leftConnected, 0),
        right = PodParams(rightBattery, rightCharging, rightConnected, 0),
        case = PodParams(caseBattery, caseCharging, caseConnected, 0),
    )

    fun withBattery(battery: BatteryParams): MiLinkDeviceState = copy(
        leftBattery = battery.left?.battery ?: 0,
        leftCharging = battery.left?.isCharging == true,
        leftConnected = battery.left?.isConnected == true,
        rightBattery = battery.right?.battery ?: 0,
        rightCharging = battery.right?.isCharging == true,
        rightConnected = battery.right?.isConnected == true,
        caseBattery = battery.case?.battery ?: 0,
        caseCharging = battery.case?.isCharging == true,
        caseConnected = battery.case?.isConnected == true,
    )

    fun hasAnyBattery(): Boolean = leftConnected || rightConnected || caseConnected
}

/**
 * 按规范化 MAC 地址隔离的宿主状态仓库。
 *
 * 所有状态均以 `mac_<CANONICAL_MAC>_<field>` 前缀持久化在宿主进程自身的 SharedPreferences
 * （如 `oppopods_milink_state`）中，避免多副耳机互相污染，也不写入只读的 XSharedPreferences。
 */
internal class MiLinkDeviceStore(initialPrefs: SharedPreferences? = null) {
    @Volatile
    private var prefs: SharedPreferences? = initialPrefs

    @Volatile
    private var activeAddress: String? = initialPrefs?.getString(KEY_ACTIVE_ADDRESS, null)?.let(::normalizeMac)

    private val states = ConcurrentHashMap<String, MiLinkDeviceState>()
    private val dirtyInMemory = ConcurrentHashMap.newKeySet<String>()

    init {
        initialPrefs?.let(::loadAllFromPrefs)
    }

    @Synchronized
    fun attachPrefs(newPrefs: SharedPreferences?) {
        if (newPrefs == null || newPrefs === prefs) return
        val wasUnattached = prefs == null
        prefs = newPrefs
        if (activeAddress == null) {
            activeAddress = newPrefs.getString(KEY_ACTIVE_ADDRESS, null)?.let(::normalizeMac)
        } else if (wasUnattached) {
            newPrefs.edit().putString(KEY_ACTIVE_ADDRESS, activeAddress).apply()
        }
        // 先将在 prefs 尚未就绪时写入的内存变更落盘，再加载其余已持久化设备
        val dirtySnapshot = dirtyInMemory.toList()
        dirtySnapshot.forEach { mac ->
            states[mac]?.let { writeDeviceToPrefs(newPrefs, it) }
            dirtyInMemory.remove(mac)
        }
        loadAllFromPrefs(newPrefs)
    }

    fun getActiveAddress(): String? {
        val current = activeAddress
        if (current != null) return current
        val loaded = prefs?.getString(KEY_ACTIVE_ADDRESS, null)?.let(::normalizeMac)
        if (loaded != null) activeAddress = loaded
        return loaded
    }

    @Synchronized
    fun setActiveAddress(address: String?) {
        val mac = normalizeMac(address) ?: return
        if (activeAddress == mac) return
        activeAddress = mac
        prefs?.edit()?.putString(KEY_ACTIVE_ADDRESS, mac)?.apply()
    }

    fun stateFor(address: String?): MiLinkDeviceState? {
        val mac = normalizeMac(address) ?: return null
        states[mac]?.let { return it }
        val p = prefs ?: return null
        val loaded = readDeviceFromPrefs(p, mac) ?: return null
        states.putIfAbsent(mac, loaded)
        return states[mac]
    }

    fun allStates(): List<MiLinkDeviceState> {
        prefs?.let(::loadAllFromPrefs)
        return states.values.toList()
    }

    fun knownAddresses(): Set<String> {
        prefs?.let(::loadAllFromPrefs)
        return states.keys.toSet()
    }

    @Synchronized
    fun update(
        address: String?,
        makeActive: Boolean = false,
        transform: (MiLinkDeviceState) -> MiLinkDeviceState,
    ): MiLinkDeviceState? {
        val mac = normalizeMac(address) ?: return null
        val previous = stateFor(mac)
        val updated = transform(previous ?: MiLinkDeviceState(address = mac)).copy(address = mac)
        val activeChanged = makeActive && activeAddress != mac
        if (previous == updated && !activeChanged) return previous

        states[mac] = updated
        if (activeChanged) activeAddress = mac
        val p = prefs
        if (p == null) {
            dirtyInMemory.add(mac)
        } else {
            // Connection and live control flags have no persisted representation.
            val persistedChanged = previous == null || (previous != updated && previous.copy(
                connected = updated.connected,
                findRinging = updated.findRinging,
                windReduction = updated.windReduction,
            ) != updated)
            if (persistedChanged) {
                writeDeviceToPrefs(p, updated, activeChanged)
            } else if (activeChanged) {
                p.edit().putString(KEY_ACTIVE_ADDRESS, mac).apply()
            }
            dirtyInMemory.remove(mac)
        }
        return updated
    }

    @Synchronized
    fun markConnected(
        address: String?,
        deviceName: String? = null,
        productId: String? = null,
    ): MiLinkDeviceState? {
        val normalizedName = deviceName?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedProductId = productId?.trim()?.takeIf { it.isNotEmpty() }
        return update(address, makeActive = true) { current ->
            current.copy(
                connected = true,
                deviceName = normalizedName ?: current.deviceName,
                productId = normalizedProductId ?: current.productId,
            )
        }
    }

    fun markDisconnected(address: String?): MiLinkDeviceState? {
        val mac = normalizeMac(address) ?: return null
        val updated = update(mac, makeActive = false) { current ->
            current.copy(connected = false, findRinging = false, windReduction = null)
        }
        if (activeAddress == mac) {
            val nextActive = states.values.firstOrNull { it.connected }?.address
            activeAddress = nextActive
            prefs?.edit()?.apply {
                if (nextActive != null) putString(KEY_ACTIVE_ADDRESS, nextActive) else remove(KEY_ACTIVE_ADDRESS)
                apply()
            }
        }
        return updated
    }

    @Synchronized
    fun clearDevice(address: String?) {
        val mac = normalizeMac(address) ?: return
        states.remove(mac)
        dirtyInMemory.remove(mac)
        if (activeAddress == mac) {
            val nextActive = states.values.firstOrNull { it.connected }?.address
                ?: states.keys.firstOrNull()
            activeAddress = nextActive
            prefs?.edit()?.apply {
                if (nextActive != null) putString(KEY_ACTIVE_ADDRESS, nextActive) else remove(KEY_ACTIVE_ADDRESS)
                apply()
            }
        }
        val p = prefs ?: return
        val prefix = keyPrefix(mac)
        p.edit().apply {
            ALL_FIELDS.forEach { field -> remove(prefix + field) }
            apply()
        }
    }

    /** A named card may use our controls only when its title uniquely identifies the headset. */
    fun resolveAddressForDeviceName(
        deviceName: String?,
        imagePrefs: List<EarphonePref> = emptyList(),
        bondedMatches: List<String> = emptyList(),
        auxiliaryBle: Set<String> = emptySet(),
    ): String? {
        val targetName = deviceName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val candidates = allStates().filter { it.deviceName?.trim().equals(targetName, ignoreCase = true) }.map { it.address } +
            imagePrefs.filter { it.name.trim().equals(targetName, ignoreCase = true) }.map { it.address } +
            bondedMatches
        // A case can be bonded under the exact name of the audio device.
        val excluded = auxiliaryBle.mapNotNull(MacAddressKey::normalizeOrNull).toSet()
        return candidates.mapNotNull(MacAddressKey::normalizeOrNull).distinct()
            .filterNot { it in excluded }.singleOrNull()
    }

    private fun loadAllFromPrefs(p: SharedPreferences) {
        val macs = discoverPersistedMacs(p)
        macs.forEach { mac ->
            if (!states.containsKey(mac)) {
                readDeviceFromPrefs(p, mac)?.let { states.putIfAbsent(mac, it) }
            }
        }
    }

    private fun discoverPersistedMacs(p: SharedPreferences): Set<String> {
        val out = linkedSetOf<String>()
        runCatching { p.all.keys }.getOrNull()?.forEach { key ->
            if (key.startsWith(MAC_KEY_PREFIX)) {
                val rest = key.removePrefix(MAC_KEY_PREFIX)
                val sep = rest.indexOf('_')
                if (sep > 0) {
                    normalizeMac(rest.substring(0, sep))?.let(out::add)
                }
            }
        }
        return out
    }

    private fun readDeviceFromPrefs(p: SharedPreferences, mac: String): MiLinkDeviceState? {
        val prefix = keyPrefix(mac)
        val hasAnyKey = ALL_FIELDS.any { p.contains(prefix + it) }
        if (!hasAnyKey) return null
        return MiLinkDeviceState(
            address = mac,
            productId = p.getString(prefix + FIELD_PRODUCT_ID, null),
            deviceName = p.getString(prefix + FIELD_DEVICE_NAME, null),
            anc = p.getInt(prefix + FIELD_ANC, 1),
            ancDepthHint = p.getInt(prefix + FIELD_ANC_DEPTH_HINT, 0),
            gameMode = p.getBoolean(prefix + FIELD_GAME_MODE, false),
            transparencyVocal = p.getBoolean(prefix + FIELD_TRANSPARENCY_VOCAL, false),
            spatialAudioMode = p.getInt(prefix + FIELD_SPATIAL_AUDIO_MODE, ConfigManager.SPATIAL_AUDIO_OFF)
                .coerceIn(ConfigManager.SPATIAL_AUDIO_OFF, ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING),
            leftBattery = p.getInt(prefix + FIELD_LEFT_BATTERY, 0),
            leftCharging = p.getBoolean(prefix + FIELD_LEFT_CHARGING, false),
            leftConnected = p.getBoolean(prefix + FIELD_LEFT_CONNECTED, false),
            rightBattery = p.getInt(prefix + FIELD_RIGHT_BATTERY, 0),
            rightCharging = p.getBoolean(prefix + FIELD_RIGHT_CHARGING, false),
            rightConnected = p.getBoolean(prefix + FIELD_RIGHT_CONNECTED, false),
            caseBattery = p.getInt(prefix + FIELD_CASE_BATTERY, 0),
            caseCharging = p.getBoolean(prefix + FIELD_CASE_CHARGING, false),
            caseConnected = p.getBoolean(prefix + FIELD_CASE_CONNECTED, false),
            connected = false,
        )
    }

    private fun writeDeviceToPrefs(p: SharedPreferences, state: MiLinkDeviceState, makeActive: Boolean = false) {
        val prefix = keyPrefix(state.address)
        val editor = p.edit()
        if (makeActive) editor.putString(KEY_ACTIVE_ADDRESS, state.address)
        editor
            .putString(prefix + FIELD_PRODUCT_ID, state.productId)
            .putString(prefix + FIELD_DEVICE_NAME, state.deviceName)
            .putInt(prefix + FIELD_ANC, state.anc)
            .putInt(prefix + FIELD_ANC_DEPTH_HINT, state.ancDepthHint)
            .putBoolean(prefix + FIELD_GAME_MODE, state.gameMode)
            .putBoolean(prefix + FIELD_TRANSPARENCY_VOCAL, state.transparencyVocal)
            .putInt(prefix + FIELD_SPATIAL_AUDIO_MODE, state.spatialAudioMode)
            .putInt(prefix + FIELD_LEFT_BATTERY, state.leftBattery)
            .putBoolean(prefix + FIELD_LEFT_CHARGING, state.leftCharging)
            .putBoolean(prefix + FIELD_LEFT_CONNECTED, state.leftConnected)
            .putInt(prefix + FIELD_RIGHT_BATTERY, state.rightBattery)
            .putBoolean(prefix + FIELD_RIGHT_CHARGING, state.rightCharging)
            .putBoolean(prefix + FIELD_RIGHT_CONNECTED, state.rightConnected)
            .putInt(prefix + FIELD_CASE_BATTERY, state.caseBattery)
            .putBoolean(prefix + FIELD_CASE_CHARGING, state.caseCharging)
            .putBoolean(prefix + FIELD_CASE_CONNECTED, state.caseConnected)
            .apply()
    }

    companion object {
        const val KEY_ACTIVE_ADDRESS = "active_address"
        private const val MAC_KEY_PREFIX = "mac_"

        private const val FIELD_PRODUCT_ID = "product_id"
        private const val FIELD_DEVICE_NAME = "device_name"
        private const val FIELD_ANC = "anc"
        private const val FIELD_ANC_DEPTH_HINT = "anc_depth_hint"
        private const val FIELD_GAME_MODE = "game_mode"
        private const val FIELD_TRANSPARENCY_VOCAL = "transparency_vocal"
        private const val FIELD_SPATIAL_AUDIO_MODE = "spatial_audio_mode"
        private const val FIELD_LEFT_BATTERY = "left_battery"
        private const val FIELD_LEFT_CHARGING = "left_charging"
        private const val FIELD_LEFT_CONNECTED = "left_connected"
        private const val FIELD_RIGHT_BATTERY = "right_battery"
        private const val FIELD_RIGHT_CHARGING = "right_charging"
        private const val FIELD_RIGHT_CONNECTED = "right_connected"
        private const val FIELD_CASE_BATTERY = "case_battery"
        private const val FIELD_CASE_CHARGING = "case_charging"
        private const val FIELD_CASE_CONNECTED = "case_connected"
        private const val FIELD_FIND_RINGING = "find_ringing"

        private val ALL_FIELDS = listOf(
            FIELD_PRODUCT_ID,
            FIELD_DEVICE_NAME,
            FIELD_ANC,
            FIELD_ANC_DEPTH_HINT,
            FIELD_GAME_MODE,
            FIELD_TRANSPARENCY_VOCAL,
            FIELD_SPATIAL_AUDIO_MODE,
            FIELD_LEFT_BATTERY,
            FIELD_LEFT_CHARGING,
            FIELD_LEFT_CONNECTED,
            FIELD_RIGHT_BATTERY,
            FIELD_RIGHT_CHARGING,
            FIELD_RIGHT_CONNECTED,
            FIELD_CASE_BATTERY,
            FIELD_CASE_CHARGING,
            FIELD_CASE_CONNECTED,
            FIELD_FIND_RINGING,
        )

        // Keep the native height budget. Avoid starving the controls on small/unknown layouts.
        fun controlsHeight(limit: Int, window: Int, header: Int): Int? {
            val total = minOf(limit, window)
            if (total <= 0 || header <= 0 || header > total - total / 3) return null
            return total - header
        }

        fun detailArtwork(title: String?, address: String?, images: List<EarphonePref>): EarphonePref? {
            val name = title?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val mac = MacAddressKey.normalizeOrNull(address)
            if (mac != null && mac != "00:00:00:00:00:00" && mac != "02:00:00:00:00:00") {
                return images.firstOrNull {
                    MacAddressKey.normalizeOrNull(it.address) == mac && it.name.trim().equals(name, ignoreCase = true)
                }
            }
            return images.singleOrNull { it.name.trim().equals(name, ignoreCase = true) }
        }

        fun normalizeMac(address: String?): String? =
            address?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }

        fun keyPrefix(canonicalMac: String): String = "$MAC_KEY_PREFIX${canonicalMac}_"

        /**
         * 判断广播来源 MAC 是否命中当前展示卡片的 MAC。
         * 当卡片尚未绑定具体 MAC 时允许刷新；双方均有 MAC 时必须严格一致。
         */
        fun matchesTargetAddress(targetAddress: String?, incomingAddress: String?): Boolean {
            val target = normalizeMac(targetAddress) ?: return true
            val incoming = normalizeMac(incomingAddress) ?: return true
            return target == incoming
        }

        /**
         * 判断空间音效面板是否应对当前设备启用。
         * 支持完整空间音频（含头部追踪）或仅支持空间音效开关（如 Clip2 spatialTypes=[0,1]）时均返回 true。
         */
        fun spatialPanelEnabled(
            capabilities: DeviceCapabilities,
            enabledFeatures: Set<Int>,
        ): Boolean = ConfigManager.MILINK_CARD_SPATIAL_AUDIO in enabledFeatures &&
            (capabilities.spatialAudioSupported || capabilities.spatialSoundSwitchSupported)

        /**
         * 将目标空间音效模式规范化到当前设备能力允许的范围内：
         * 仅支持开关（[DeviceCapabilities.spatialSoundSwitchSupported] 且不支持头部追踪）时，
         * 不允许输出或下发 `2`（头部追踪），仅在 `0` 与 `1` 之间切换。
         */
        fun clampSpatialMode(mode: Int, capabilities: DeviceCapabilities): Int {
            val clamped = mode.coerceIn(ConfigManager.SPATIAL_AUDIO_OFF, ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING)
            return when {
                capabilities.spatialAudioSupported -> clamped
                capabilities.spatialSoundSwitchSupported -> {
                    if (clamped == ConfigManager.SPATIAL_AUDIO_OFF) {
                        ConfigManager.SPATIAL_AUDIO_OFF
                    } else {
                        ConfigManager.SPATIAL_AUDIO_FIXED
                    }
                }
                else -> ConfigManager.SPATIAL_AUDIO_OFF
            }
        }

        /**
         * 返回 MiLink `AncBatteryModel.deviceSpatialType`：
         * 支持头部追踪返回 `1`，仅开关或不支持返回 `0`。
         */
        fun miLinkDeviceSpatialType(capabilities: DeviceCapabilities, panelEnabled: Boolean): Int =
            if (panelEnabled && capabilities.spatialAudioSupported) 1 else 0

        /**
         * 生成卡片图库缓存键，包含规范化 MAC、路径、文件最后修改时间及长度，确保新下载图库后立即失效刷新。
         */
        fun buildCardArtworkStamp(address: String?, path: String?): String? {
            val mac = normalizeMac(address) ?: return null
            val cleanPath = path?.takeIf { it.isNotBlank() } ?: return null
            val file = File(cleanPath)
            val lastModified = runCatching { file.lastModified() }.getOrDefault(0L)
            val length = runCatching { file.length() }.getOrDefault(0L)
            return "$mac|$cleanPath|$lastModified|$length"
        }

        /**
         * 根据设备是否支持 ANC 构造 `checkSupport` / `getDeviceInfo` 返回串。
         * 无降噪机型清除第 17 位能力标记，保留 fakeDeviceId 以便系统正常识别电量与设备页。
         */
        fun buildSupportString(fakeDeviceId: String, ancSupported: Boolean): String =
            if (ancSupported) {
                "$fakeDeviceId,000000000000000010000000"
            } else {
                "$fakeDeviceId,000000000000000000000000"
            }

        /**
         * 构造 Settings `updateAtUiInfo` 载荷，无降噪机型仅注入电量并置空降噪模式与档位列表。
         */
        fun settingsAtUiInfoPayload(
            ancSupported: Boolean,
            ancModeCode: String,
            batteryString: String,
        ): String {
            return if (ancSupported) {
                "$ancModeCode|0100;0101;0102;0103;0200;0201|$batteryString|00"
            } else {
                "0||$batteryString|00"
            }
        }
    }
}
