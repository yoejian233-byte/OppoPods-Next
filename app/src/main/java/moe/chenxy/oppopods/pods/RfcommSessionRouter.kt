package moe.chenxy.oppopods.pods

import moe.chenxy.melody.core.protocol.OpoCmd
import moe.chenxy.melody.core.protocol.OpoFeatureId
import moe.chenxy.melody.core.protocol.OpoNotifyEventType
import moe.chenxy.melody.core.protocol.OpoPacket
import moe.chenxy.melody.core.session.MacAddressKey
import java.util.Locale

/**
 * 纯 Kotlin 多设备会话路由与 OPOv1 兼容辅助工具（零 Android 依赖，可在 JVM 单元测试运行）。
 */
internal object RfcommSessionRouter {

    /** 标定流程命令集合，发包时保留原序列号以便内部状态机匹配。 */
    private val CALIBRATION_COMMANDS = setOf(
        CalibrationProtocol.CMD_FIT,
        CalibrationProtocol.CMD_HEARING_DETECT,
        CalibrationProtocol.CMD_HEARING_PARAMS,
        CalibrationProtocol.CMD_RESTORE,
        CalibrationProtocol.CMD_EAR_SCAN_SAVE,
        CalibrationProtocol.CMD_CURRENT_HEARING,
        CalibrationProtocol.CMD_FILTER,
        CalibrationProtocol.CMD_CURRENT_EAR_SCAN,
        CalibrationProtocol.CMD_EAR_SCAN_FILTER,
        CalibrationProtocol.CMD_WEAR_STATUS,
    )

    /** 0x010D 初始化批量查询开关 ID 列表（覆盖常规功能及 Enco Clip2 的 0x06/0x1B/0x16/0x18/0x11/0x1C/0x37）。 */
    val INIT_FEATURE_QUERY_IDS: List<Int> = listOf(
        OpoFeatureId.WEAR_DETECTION,
        OpoFeatureId.IN_EAR_AUTO_ANSWER,
        OpoFeatureId.LOW_LATENCY,
        OpoFeatureId.AUTO_CALL_OR_WIND,
        OpoFeatureId.PERSONAL_NOISE,
        OpoFeatureId.CAMERA_SHUTTER,
        OpoFeatureId.DUAL_DEVICE_CONNECTION,
        0x13,
        OpoFeatureId.DEVICE_LOST_REMIND,
        OpoFeatureId.LONG_POWER_MODE,
        OpoFeatureId.HI_RES,
        OpoFeatureId.SPATIAL_SOUND_SWITCH,
        OpoFeatureId.CONTROL_AUTO_VOLUME,
        OpoFeatureId.ZEN_OR_SPEECH_SWITCH,
        0x27,
        OpoFeatureId.GAME_MODE_MAIN,
        Tier1FeatureId.LONG_PRESS_VOLUME,
        OpoFeatureId.LONG_PRESS_VOLUME,
        OpoFeatureId.SLEEP_DETECTION,
        OpoFeatureId.HEAD_MOTION,
    ).distinct()

    /** 规范化蓝牙 MAC 地址；无效地址返回 null。 */
    fun normalizeMacOrNull(address: String?): String? {
        if (address.isNullOrBlank()) return null
        return MacAddressKey.normalizeOrNull(address)
    }

    /** 规范化蓝牙 MAC 地址；若非标准 12 位十六进制则回退大写去空白字符串。 */
    fun normalizeMac(address: String): String =
        MacAddressKey.normalizeOrNull(address) ?: address.trim().uppercase(Locale.ROOT)

    /**
     * 按请求 MAC 精确路由会话；仅当 [requestedAddress] 缺失或为空白时回退至 [activeAddress]。
     * 若明确传入了 [requestedAddress] 但不在 [sessions] 中，必须返回 null，严禁误路由到其他耳机。
     */
    fun <T> resolveTarget(
        sessions: Map<String, T>,
        requestedAddress: String?,
        activeAddress: String?,
    ): T? {
        if (!requestedAddress.isNullOrBlank()) {
            val key = normalizeMacOrNull(requestedAddress) ?: return null
            return sessions[key]
        }
        val activeKey = normalizeMacOrNull(activeAddress) ?: return null
        return sessions[activeKey]
    }

    /**
     * 某台设备断开后重新计算 `activeAddress`：
     * 若原活跃设备仍在线则保持不变，否则优先切向仍有连接的其他会话，无会话时返回 null。
     */
    fun selectNextActiveAddress(
        remainingConnectedFlags: Map<String, Boolean>,
        currentActiveAddress: String?,
    ): String? {
        val currentKey = normalizeMacOrNull(currentActiveAddress)
        if (currentKey != null && remainingConnectedFlags.containsKey(currentKey)) {
            return currentKey
        }
        return remainingConnectedFlags.entries.firstOrNull { it.value }?.key
            ?: remainingConnectedFlags.keys.firstOrNull()
    }

    /** 判断包是否包含其他配对源设备的 MAC/名称（日志脱敏，避免泄露隐私）。 */
    fun isSensitiveDevicePacket(packet: OpoPacket): Boolean = when (packet.baseCmd) {
        OpoCmd.QUERY_MULTI_CONNECT_DEVICES,
        OpoCmd.SET_MULTI_CONNECT_ACTION,
        OpoCmd.QUERY_PRIORITY_DEVICE -> true
        OpoCmd.NOTIFY_EVENT ->
            (packet.payload.firstOrNull()?.toInt()?.and(0xFF)) == OpoNotifyEventType.MULTI_CONNECT_DEVICES
        else -> false
    }

    /**
     * 判断发包时是否需要保留原包自带的 `seq`：
     * - 响应包（如 0x8500）需回显设备请求 seq；
     * - 0x0403 Hi-Res 写入（seq=0x18）与 Tier1 开关（seq=0x80|fid）依赖 seq 回显归因；
     * - 0x0404 通透人声增强（seq=0x57）与标定命令保留约定 seq。
     */
    fun shouldPreserveExplicitSeq(packet: OpoPacket): Boolean {
        if (packet.isResponse) return true
        if (packet.baseCmd == OpoCmd.SET_FEATURE_SWITCH &&
            (packet.seq == Enums.HI_RES_SEQ || (packet.seq and 0xC0) == 0x80)
        ) {
            return true
        }
        if (packet.baseCmd == OpoCmd.SET_ANC_MODE && packet.seq == 0x57) {
            return true
        }
        return packet.baseCmd in CALIBRATION_COMMANDS
    }
}
