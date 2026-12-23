package moe.chenxy.melody.core.protocol

import moe.chenxy.melody.core.session.FirmwareVersionEntry
import moe.chenxy.melody.core.session.MacAddressKey

/**
 * OPOv1 核心协议命令码常量（对应 `com.oplus.melody.btsdk`）。
 */
object OpoCmd {
    // --- 查询类 0x0100..0x0136 ---
    const val QUERY_PROTOCOL_BITMAP = 0x0100
    const val NEGOTIATE_MTU = 0x0101
    const val QUERY_PROTOCOL_TYPE = 0x0102
    const val QUERY_PRODUCT_ID = 0x0103
    const val QUERY_DEVICE_INFO = 0x0104
    const val QUERY_FIRMWARE = 0x0105
    const val QUERY_BATTERY = 0x0106
    const val QUERY_BT_NAME = 0x0107
    const val QUERY_KEY_FUNCTION = 0x0108
    const val QUERY_EAR_STATUS = 0x0109
    const val QUERY_COLOR_ID = 0x010B
    const val QUERY_ANC_MODE = 0x010C
    const val QUERY_FEATURE_SWITCH = 0x010D
    const val QUERY_EQ_PRESET = 0x010F
    const val QUERY_MULTI_CONNECT_DEVICES = 0x0112
    const val QUERY_CURRENT_CODEC = 0x0114
    const val QUERY_FIT_DETECTION = 0x0115
    const val QUERY_WEAR_CALIBRATION = 0x0116
    const val QUERY_CUSTOM_DRESS = 0x0117
    const val QUERY_VOLUME = 0x0118
    const val QUERY_SPATIAL_EFFECT_LEGACY = 0x0119
    const val QUERY_PERSONAL_NOISE_EXIST = 0x011A
    const val QUERY_VOICE_COMMAND = 0x011C
    const val QUERY_SMART_CALL = 0x011D
    const val QUERY_AUDIO_STATUS = 0x011E
    const val QUERY_SPATIAL_HEAD = 0x011F
    const val QUERY_EQ_INFO = 0x0121
    const val QUERY_EQ_ALL = 0x0122
    const val QUERY_CODEC_LIST = 0x0123
    const val QUERY_BASS_ENGINE = 0x0124
    const val QUERY_HEARING_ENHANCEMENT = 0x0125
    const val QUERY_ZEN_MODE = 0x0126
    const val QUERY_HEARING_STATE = 0x0127
    const val QUERY_ZEN_MODE_INFO = 0x0129
    const val QUERY_SPATIAL_AUDIO = 0x012A
    const val QUERY_GAME_SOUND = 0x012B
    const val QUERY_VOICE_WAKE = 0x012E
    const val QUERY_LE_BR_SWITCH = 0x012F
    const val QUERY_PROMPT_VOLUME = 0x0130
    const val QUERY_SPEECH_PERCEPTION = 0x0131
    const val QUERY_PRIORITY_DEVICE = 0x0132
    const val QUERY_TAP_LEVEL = 0x0133
    const val QUERY_HEAD_MOTION = 0x0134
    const val QUERY_AI_TRANSLATE = 0x0135
    const val QUERY_AI_CLEAR_CALL = 0x0136

    // --- 通知订阅与推送 0x0200..0x0205 ---
    const val QUERY_NOTIFY_CAPABILITY = 0x0200
    const val REGISTER_NOTIFY = 0x0201
    const val REGISTER_NOTIFY_ALT = 0x0202
    const val CANCEL_NOTIFY = 0x0203
    const val NOTIFY_EVENT = 0x0204
    const val REGISTER_MULTI_NOTIFY = 0x0205

    // --- 控制/设置类 0x0400..0x0435 ---
    const val SET_FIND_DEVICE = 0x0400
    const val SET_KEY_FUNCTION = 0x0401
    const val SET_ANC_CYCLE = 0x0404 // SET_ANC_MODE, subcommand 02
    const val SET_FEATURE_SWITCH = 0x0403
    const val SET_ANC_MODE = 0x0404
    const val SET_FACTORY_RESET = 0x0405
    const val SET_EQ_PRESET = 0x0406
    const val SET_VOLUME = 0x0407
    const val SET_OTA_START = 0x0408
    const val SET_FIT_DETECTION = 0x0409
    const val SET_MULTI_CONNECT_LEGACY = 0x040B
    const val SET_BT_NAME = 0x040D
    const val SET_FIT_ACTION = 0x040E
    const val SET_CAMERA_STATE = 0x040F
    const val SET_LOW_LATENCY = 0x0410
    const val SET_VOLUME_CONTROL = 0x0411
    const val SET_PERSONAL_NOISE = 0x0412
    const val SET_HOST_STATE = 0x0413
    const val SET_SMART_CALL = 0x0414
    const val SET_SPATIAL_HEAD = 0x0415
    const val SET_KEY_CONFIG = 0x0416
    const val SET_EQ_MODE = 0x0417
    const val SET_EQ_DETAIL = 0x0418
    const val SET_VOICE_COMMAND = 0x0419
    const val SET_HIGH_AUDIO = 0x041A
    const val SET_BASS_ENGINE = 0x041B
    const val SET_HEARING_ENHANCEMENT = 0x041C
    const val SET_HEARING_DATA = 0x041D
    const val SET_AI_SUMMARY = 0x041E
    const val SET_HEARING_TEST = 0x041F
    const val SET_ZEN_MODE = 0x0420
    const val SET_ZEN_MODE_AUDIO = 0x0421
    const val SET_SPATIAL_AUDIO = 0x0422
    const val SET_GAME_SOUND = 0x0423
    const val SET_VOICE_WAKE = 0x0424
    const val SET_VOICE_ASSIST = 0x0425
    const val SET_VOICE_ASSIST_CONFIG = 0x0426
    const val SET_PROMPT_VOLUME = 0x0427
    const val SET_SPEECH_PERCEPTION = 0x0428
    const val SET_MULTI_CONNECT_ACTION = 0x0429
    const val SET_TAP_LEVEL = 0x042D
    const val SET_AI_TRANSLATE_CONFIG = 0x042E
    const val SET_HEAD_MOTION = 0x0431
    const val SET_AI_TRANSLATE = 0x0432
    const val SET_AI_CLEAR_CALL = 0x0433
    const val SET_LONG_PRESS_MODE = 0x0435

    // --- 设备主动上行/事件 0x0500..0x0510 ---
    const val DEVICE_TIME_REQUEST = 0x0500
    const val DEVICE_KEY_NOTIFY = 0x0501
    const val CAMERA_SHUTTER_REQUEST = 0x0502
    const val FEATURE_SWITCH_NOTIFY = 0x0503
    const val EQ_PRESET_NOTIFY = 0x0504
    const val SPATIAL_AUDIO_NOTIFY = 0x0510

    // --- 扩展与 OTA 命令 ---
    const val QUERY_SYSTEM_CONFIG = 0x0F00
    const val QUERY_OTA_INFO = 0x0F03
    const val QUERY_EXTENSION_CAPS = 0x0F04
    const val OTA_PREPARE = 0xEF01
    const val OTA_INFO = 0xEF02
    const val OTA_DATA = 0xEF03
    const val OTA_VERIFY = 0xEF04
    const val OTA_COMMIT = 0xEF06
    const val OTA_ZEN_AUDIO_PREPARE = 0xEF07
    const val OTA_ZEN_AUDIO_DATA = 0xEF08
    const val OTA_ZEN_AUDIO_VERIFY = 0xEF09
}

/**
 * 通用开关特征 ID（用于 `0x010D` 批量查询 / `0x0403` 设置 / `0x0503` 主动上报）。
 */
object OpoFeatureId {
    const val WEAR_DETECTION = 0x04
    const val IN_EAR_AUTO_ANSWER = 0x05
    const val LOW_LATENCY = 0x06
    const val AUTO_CALL_OR_WIND = 0x0B
    const val PERSONAL_NOISE = 0x0C
    const val CAMERA_SHUTTER = 0x0D
    const val DUAL_DEVICE_CONNECTION = 0x11
    const val DEVICE_LOST_REMIND = 0x16
    const val LONG_POWER_MODE = 0x17
    const val HI_RES = 0x18
    const val SPATIAL_SOUND_SWITCH = 0x1B
    const val CONTROL_AUTO_VOLUME = 0x1C
    const val ZEN_OR_SPEECH_SWITCH = 0x1E
    const val GAME_MODE_MAIN = 0x28
    const val LONG_PRESS_VOLUME = 0x37
    const val SLEEP_DETECTION = 0x3A
    const val HEAD_MOTION = 0x3B

    /** 常用连接初始化批量查询的特征列表。 */
    val DEFAULT_QUERY_IDS: List<Int> = listOf(
        WEAR_DETECTION,
        IN_EAR_AUTO_ANSWER,
        LOW_LATENCY,
        AUTO_CALL_OR_WIND,
        PERSONAL_NOISE,
        CAMERA_SHUTTER,
        DUAL_DEVICE_CONNECTION,
        DEVICE_LOST_REMIND,
        LONG_POWER_MODE,
        HI_RES,
        SPATIAL_SOUND_SWITCH,
        CONTROL_AUTO_VOLUME,
        ZEN_OR_SPEECH_SWITCH,
        GAME_MODE_MAIN,
        LONG_PRESS_VOLUME,
        SLEEP_DETECTION,
        HEAD_MOTION,
    )
}

/** 异步通知事件类型常量（用于 `0x0200` / `0x0204` / `0x0205` / `0x8202`）。 */
object OpoNotifyEventType {
    const val BATTERY = 1
    const val WEAR_STATUS = 2
    const val ANC_MODE = 3
    const val GAME_MODE = 5
    const val MULTI_CONNECT_DEVICES = 6
    const val EQ_PRESET = 9
    const val PUBLIC_EVENT = 15
}

/** 多设备操作码（命令 `0x0429`）。 */
object MultiConnectOp {
    const val CONNECT = 1
    const val DISCONNECT = 2
    const val UNPAIR = 3
    const val SET_PRIORITY = 4
}

/** 官方高清音频编码枚举（命令 `0x041A` / `0x8114` / `0x8123`）。 */
object OpoCodecType {
    const val SBC = 1
    const val AAC = 2
    const val APTX = 3
    const val APTX_HD = 4
    const val LDAC = 5
    const val LHDC_V3 = 6
    const val LC3 = 7
    const val LHDC_V5 = 8
}

/** 耳机电池组件状态。 */
data class BatteryEntry(
    val component: Int,
    val level: Int,
    val charging: Boolean,
)

/** 耳机佩戴组件状态。 */
data class WearEntry(
    val component: Int,
    val rawState: Int,
    val wearing: Boolean,
    val inCase: Boolean,
    val disconnected: Boolean,
    val boxCoverClosed: Boolean?,
)

/** 产品 ID 解析结果（含官方旧款 PID 重映射与衍生配色）。 */
data class ProductIdResult(
    val productIdHex: String,
    val productIdInt: Int,
    val rawProductIdInt: Int,
    val derivedColorId: Int?,
)

/** 支持编码掩码解析结果（`0x8123`）。 */
data class CodecMaskResult(
    val rawMask: Int,
    val supportedCodecs: List<Int>,
)

/** 多设备列表单条记录（`0x8112` / `0x0204 [06]`）。 */
data class MultiConnectEntry(
    val address: String,
    val name: String,
    val state: Int,
    val flags: Int,
    val connected: Boolean,
    val isCurrentHost: Boolean,
    val isMainAudio: Boolean,
    val isPlaying: Boolean,
    val deviceType: Int,
)

/** 优先连接设备状态（`0x8132` / `0x0204 [15] bit2`）。 */
data class PriorityDeviceResult(
    val highLevel: Boolean,
    val isAutoMode: Boolean,
    val address: String?,
)

/** 异步推送事件解析结果（`0x0204` / `0x8202`）。 */
sealed interface AsyncNotificationEvent {
    val eventType: Int

    data class BatteryChanged(
        val entries: List<BatteryEntry>,
    ) : AsyncNotificationEvent {
        override val eventType: Int = OpoNotifyEventType.BATTERY
    }

    data class WearChanged(
        val entries: List<WearEntry>,
    ) : AsyncNotificationEvent {
        override val eventType: Int = OpoNotifyEventType.WEAR_STATUS
    }

    data class AncModeChanged(
        val rawPayload: ByteArray,
    ) : AsyncNotificationEvent {
        override val eventType: Int = OpoNotifyEventType.ANC_MODE
    }

    data class GameModeChanged(
        val enabled: Boolean,
        val rawPayload: ByteArray,
    ) : AsyncNotificationEvent {
        override val eventType: Int = OpoNotifyEventType.GAME_MODE
    }

    data class MultiConnectChanged(
        val entries: List<MultiConnectEntry>,
    ) : AsyncNotificationEvent {
        override val eventType: Int = OpoNotifyEventType.MULTI_CONNECT_DEVICES
    }

    data class EqPresetChanged(
        val presetId: Int,
        val rawPayload: ByteArray,
    ) : AsyncNotificationEvent {
        override val eventType: Int = OpoNotifyEventType.EQ_PRESET
    }

    data class PublicEvent(
        val mask: Int,
        val priorityDevice: PriorityDeviceResult?,
        val extraByte: Int?,
        val rawPayload: ByteArray,
    ) : AsyncNotificationEvent {
        override val eventType: Int = OpoNotifyEventType.PUBLIC_EVENT
    }

    data class Unknown(
        override val eventType: Int,
        val rawPayload: ByteArray,
    ) : AsyncNotificationEvent
}

/**
 * OPOv1 纯 Kotlin 协议命令编解码器（零 Android 依赖，可在 JVM 单元测试运行）。
 */
object OpoProtocolCodec {

    private const val LEGACY_PID_060414 = 0x060414
    private const val LEGACY_PID_060814 = 0x060814
    private const val LEGACY_PID_068414 = 0x068414
    private const val LEGACY_PID_068814 = 0x068814

    private val CODEC_MASK_TABLE = intArrayOf(1, 2, 3, 4, 5, 6, 7, 8)

    // ---------------------------------------------------------------------
    // MTU 协商（0x0101 / 0x8101）
    // ---------------------------------------------------------------------

    /** 构造 MTU 协商请求，默认请求 512 字节（小端 `[0x00, 0x02]`）。 */
    fun buildMtuRequest(
        seq: Int = 0,
        targetMtu: Int = OpoV1Framer.DEFAULT_MTU,
    ): OpoPacket {
        val clamped = targetMtu.coerceIn(64, 4096)
        val payload = byteArrayOf(
            (clamped and 0xFF).toByte(),
            ((clamped ushr 8) and 0xFF).toByte(),
        )
        return OpoPacket(cmd = OpoCmd.NEGOTIATE_MTU, seq = seq and 0xFF, payload = payload)
    }

    /** 解析 `0x8101` MTU 响应，成功时返回协商后的 MTU 值，否则返回 `null`。 */
    fun parseMtuResponse(packet: OpoPacket): Int? {
        if ((packet.cmd and 0xFFFF) != (OpoCmd.NEGOTIATE_MTU or OpoPacket.RESPONSE_MASK)) return null
        val p = packet.payload
        if (p.size != 3 || (p[0].toInt() and 0xFF) != 0) return null
        val mtu = (p[1].toInt() and 0xFF) or ((p[2].toInt() and 0xFF) shl 8)
        return mtu.takeIf { it > 0 }
    }

    // ---------------------------------------------------------------------
    // ProductId（0x0103 / 0x8103）与 ColorId（0x010B / 0x810B）
    // ---------------------------------------------------------------------

    /** 构造 Product ID 查询包（`0x0103`）。 */
    fun buildProductIdQuery(seq: Int = 0): OpoPacket =
        OpoPacket(cmd = OpoCmd.QUERY_PRODUCT_ID, seq = seq and 0xFF)

    /**
     * 解析 `0x8103` Product ID 响应（含官方旧款 PID 重映射：`1048832..1048834 -> 0x060414` 等）。
     */
    fun parseProductIdResponse(packet: OpoPacket): ProductIdResult? {
        if ((packet.cmd and 0xFFFF) != (OpoCmd.QUERY_PRODUCT_ID or OpoPacket.RESPONSE_MASK)) return null
        val p = packet.payload
        if (p.size != 4 || (p[0].toInt() and 0xFF) != 0) return null
        val rawPid = (p[1].toInt() and 0xFF) or
            ((p[2].toInt() and 0xFF) shl 8) or
            ((p[3].toInt() and 0xFF) shl 16)
        val mappedPid = remapLegacyProductId(rawPid)
        val derivedColor = if (mappedPid != rawPid) (rawPid and 0xFF) + 1 else null
        return ProductIdResult(
            productIdHex = "%06X".format(mappedPid),
            productIdInt = mappedPid,
            rawProductIdInt = rawPid,
            derivedColorId = derivedColor,
        )
    }

    /** 官方 `commands/m` 中的旧款 24-bit PID 重映射表。 */
    fun remapLegacyProductId(rawPid: Int): Int = when (rawPid) {
        in 1_048_832..1_048_834 -> LEGACY_PID_060414 // 0x100100..0x100102
        in 1_049_088..1_049_090 -> LEGACY_PID_060814 // 0x100200..0x100202
        in 1_081_600..1_081_602 -> LEGACY_PID_068414 // 0x108100..0x108102
        in 1_081_856..1_081_858 -> LEGACY_PID_068814 // 0x108200..0x108202
        else -> rawPid
    }

    /** 构造耳机配色 ID 查询包（`0x010B`）。 */
    fun buildColorIdQuery(seq: Int = 0): OpoPacket =
        OpoPacket(cmd = OpoCmd.QUERY_COLOR_ID, seq = seq and 0xFF)

    /** 解析 `0x810B` 配色 ID 响应（`[status, colorId]`）。 */
    fun parseColorIdResponse(packet: OpoPacket): Int? {
        if ((packet.cmd and 0xFFFF) != (OpoCmd.QUERY_COLOR_ID or OpoPacket.RESPONSE_MASK)) return null
        val p = packet.payload
        if (p.size < 2 || (p[0].toInt() and 0xFF) != 0) return null
        return p[1].toInt() and 0xFF
    }

    // ---------------------------------------------------------------------
    // 固件版本（0x0105 / 0x8105）
    // ---------------------------------------------------------------------

    /** 构造固件版本查询包（`0x0105`）。 */
    fun buildFirmwareQuery(seq: Int = 0): OpoPacket =
        OpoPacket(cmd = OpoCmd.QUERY_FIRMWARE, seq = seq and 0xFF)

    /** 解析 `0x8105` 固件版本响应（`[status, count, "component,type,version,..."]`）。 */
    fun parseFirmwareResponse(packet: OpoPacket): List<FirmwareVersionEntry>? {
        if ((packet.cmd and 0xFFFF) != (OpoCmd.QUERY_FIRMWARE or OpoPacket.RESPONSE_MASK)) return null
        val p = packet.payload
        if (p.size < 3 || (p[0].toInt() and 0xFF) != 0) return null
        val count = p[1].toInt() and 0xFF
        if (count == 0) return emptyList()
        val text = p.copyOfRange(2, p.size)
            .toString(Charsets.UTF_8)
            .trim('\u0000', ' ', '\r', '\n')
        if (text.isEmpty()) return null
        val parts = text.split(',').map { it.trim() }
        if (parts.size < 3) return null
        val result = ArrayList<FirmwareVersionEntry>(parts.size / 3)
        var i = 0
        while (i + 2 < parts.size) {
            val comp = parts[i].toIntOrNull() ?: return null
            val vType = parts[i + 1].toIntOrNull() ?: return null
            result.add(FirmwareVersionEntry(component = comp, versionType = vType, version = parts[i + 2]))
            i += 3
        }
        return result.takeIf { it.isNotEmpty() }
    }

    // ---------------------------------------------------------------------
    // Feature Switch 查询（0x010D / 0x810D）与设置（0x0403 / 0x8403）
    // ---------------------------------------------------------------------

    /** 构造通用特征开关批量查询包（`0x010D`），payload 为 `[count, id1, id2, ...]`。 */
    fun buildFeatureQuery(
        featureIds: List<Int> = OpoFeatureId.DEFAULT_QUERY_IDS,
        seq: Int = 0,
    ): OpoPacket {
        val count = featureIds.size.coerceAtMost(255)
        val payload = ByteArray(1 + count)
        payload[0] = count.toByte()
        for (i in 0 until count) {
            payload[1 + i] = (featureIds[i] and 0xFF).toByte()
        }
        return OpoPacket(cmd = OpoCmd.QUERY_FEATURE_SWITCH, seq = seq and 0xFF, payload = payload)
    }

    /**
     * 解析 `0x810D` 批量特征开关响应，payload 为 `[status, count, id1, val1, ...]`；
     * 亦兼容单特征推流 `0x0503` / `0x8503`。
     */
    fun parseFeatureQueryResponse(packet: OpoPacket): Map<Int, Boolean>? {
        val cmd = packet.cmd and 0xFFFF
        val p = packet.payload
        if (cmd == (OpoCmd.QUERY_FEATURE_SWITCH or OpoPacket.RESPONSE_MASK)) {
            if (p.size < 2 || (p[0].toInt() and 0xFF) != 0) return null
            val count = p[1].toInt() and 0xFF
            val result = LinkedHashMap<Int, Boolean>(count)
            var cursor = 2
            var parsed = 0
            while (parsed < count && cursor + 1 < p.size) {
                val id = p[cursor].toInt() and 0xFF
                val state = (p[cursor + 1].toInt() and 0xFF) != 0
                result[id] = state
                cursor += 2
                parsed++
            }
            return result
        }
        if (cmd == OpoCmd.FEATURE_SWITCH_NOTIFY || cmd == (OpoCmd.FEATURE_SWITCH_NOTIFY or OpoPacket.RESPONSE_MASK)) {
            if (p.size < 2) return null
            // 支持 [id, val] 或 [count, id, val, ...]
            if (p.size == 2) {
                return mapOf((p[0].toInt() and 0xFF) to ((p[1].toInt() and 0xFF) != 0))
            }
            val count = p[0].toInt() and 0xFF
            if (p.size == 1 + count * 2) {
                val result = LinkedHashMap<Int, Boolean>(count)
                for (i in 0 until count) {
                    val id = p[1 + i * 2].toInt() and 0xFF
                    val state = (p[2 + i * 2].toInt() and 0xFF) != 0
                    result[id] = state
                }
                return result
            }
            return mapOf((p[0].toInt() and 0xFF) to ((p[1].toInt() and 0xFF) != 0))
        }
        return null
    }

    /** 构造通用特征开关设置包（`0x0403`），payload 为 `[featureId, 0/1]`。 */
    fun buildFeatureSet(featureId: Int, enabled: Boolean, seq: Int = 0): OpoPacket =
        OpoPacket(
            cmd = OpoCmd.SET_FEATURE_SWITCH,
            seq = seq and 0xFF,
            payload = byteArrayOf((featureId and 0xFF).toByte(), if (enabled) 0x01 else 0x00),
        )

    /** 解析 `0x8403` 特征设置 ACK 状态码（0 表示成功）。 */
    fun parseFeatureSetAck(packet: OpoPacket): Int? {
        if ((packet.cmd and 0xFFFF) != (OpoCmd.SET_FEATURE_SWITCH or OpoPacket.RESPONSE_MASK)) return null
        val p = packet.payload
        return if (p.isEmpty()) 0 else (p[0].toInt() and 0xFF)
    }

    // ---------------------------------------------------------------------
    // 高清音频 / 编码列表（0x041A / 0x8123 / 0x8114）
    // ---------------------------------------------------------------------

    /**
     * 构造高清音频设置包（`0x041A`），payload 为 `[codecType, hiRes, allCap]`。
     */
    fun buildHighAudioSet(
        codecType: Int,
        hiRes: Boolean,
        allCap: Boolean = false,
        seq: Int = 0,
    ): OpoPacket = OpoPacket(
        cmd = OpoCmd.SET_HIGH_AUDIO,
        seq = seq and 0xFF,
        payload = byteArrayOf(
            (codecType and 0xFF).toByte(),
            if (hiRes) 0x01 else 0x00,
            if (allCap) 0x01 else 0x00,
        ),
    )

    /** 解析 `0x841A` 高清音频设置 ACK 状态码（0 表示成功）。 */
    fun parseHighAudioAck(packet: OpoPacket): Int? {
        if ((packet.cmd and 0xFFFF) != (OpoCmd.SET_HIGH_AUDIO or OpoPacket.RESPONSE_MASK)) return null
        val p = packet.payload
        return if (p.isEmpty()) 0 else (p[0].toInt() and 0xFF)
    }

    /** 构造支持编码列表掩码查询包（`0x0123`）。 */
    fun buildCodecMaskQuery(seq: Int = 0): OpoPacket =
        OpoPacket(cmd = OpoCmd.QUERY_CODEC_LIST, seq = seq and 0xFF)

    /** 解析 `0x8123` 支持编码列表响应，payload `[status, mask...]`。 */
    fun parseCodecMaskResponse(packet: OpoPacket): CodecMaskResult? {
        if ((packet.cmd and 0xFFFF) != (OpoCmd.QUERY_CODEC_LIST or OpoPacket.RESPONSE_MASK)) return null
        val p = packet.payload
        if (p.size < 2 || (p[0].toInt() and 0xFF) != 0) return null
        // 官方 commands/m 使用 LWa/a;.h(1, payload) 解析从 offset=1 起的小端无符号整数掩码
        var mask = 0
        val maskBytes = minOf(p.size - 1, 4)
        for (i in 0 until maskBytes) {
            mask = mask or ((p[1 + i].toInt() and 0xFF) shl (i * 8))
        }
        val codecs = ArrayList<Int>(8)
        for (bit in CODEC_MASK_TABLE.indices) {
            if ((mask and (1 shl bit)) != 0) {
                codecs.add(CODEC_MASK_TABLE[bit])
            }
        }
        return CodecMaskResult(rawMask = mask, supportedCodecs = codecs)
    }

    /** 构造当前编码类型查询包（`0x0114`）。 */
    fun buildCurrentCodecQuery(seq: Int = 0): OpoPacket =
        OpoPacket(cmd = OpoCmd.QUERY_CURRENT_CODEC, seq = seq and 0xFF)

    /** 解析 `0x8114` 当前编码类型响应（`[status, codecType]`）。 */
    fun parseCurrentCodecResponse(packet: OpoPacket): Int? {
        if ((packet.cmd and 0xFFFF) != (OpoCmd.QUERY_CURRENT_CODEC or OpoPacket.RESPONSE_MASK)) return null
        val p = packet.payload
        if (p.size < 2 || (p[0].toInt() and 0xFF) != 0) return null
        return p[1].toInt() and 0xFF
    }

    // ---------------------------------------------------------------------
    // 多设备列表 / 优先设备 / 主动控制（0x0112 / 0x0132 / 0x0429）
    // ---------------------------------------------------------------------

    /** 构造已配对/多连接来源设备列表查询包（`0x0112`）。 */
    fun buildMultiConnectQuery(seq: Int = 0): OpoPacket =
        OpoPacket(cmd = OpoCmd.QUERY_MULTI_CONNECT_DEVICES, seq = seq and 0xFF)

    /**
     * 解析多设备条目列表。支持：
     * - `0x8112` 查询响应：`[status, count, entries...]`
     * - `0x0204` 事件 `6` 推送：`[0x06, count, entries...]`
     *
     * 单条布局：`<MAC 6B 小端反序> <len> <state> <flags> <nameLen> <name(UTF-8)> [extras]`，
     * 下一条起始偏移 = `entryStart + 7 + len`。
     */
    fun parseMultiConnectEntries(packet: OpoPacket): List<MultiConnectEntry>? {
        val cmd = packet.cmd and 0xFFFF
        val p = packet.payload
        val countOffset = when (cmd) {
            (OpoCmd.QUERY_MULTI_CONNECT_DEVICES or OpoPacket.RESPONSE_MASK) -> {
                if (p.size < 2 || (p[0].toInt() and 0xFF) != 0) return null
                1
            }
            OpoCmd.NOTIFY_EVENT, (OpoCmd.NOTIFY_EVENT or OpoPacket.RESPONSE_MASK) -> {
                if (p.size < 2 || (p[0].toInt() and 0xFF) != OpoNotifyEventType.MULTI_CONNECT_DEVICES) return null
                1
            }
            else -> return null
        }
        return parseMultiConnectEntriesPayload(p, countOffset)
    }

    private fun parseMultiConnectEntriesPayload(p: ByteArray, countOffset: Int): List<MultiConnectEntry>? {
        if (countOffset >= p.size) return null
        val count = p[countOffset].toInt() and 0xFF
        var cursor = countOffset + 1
        val result = ArrayList<MultiConnectEntry>(count)
        repeat(count) {
            if (cursor + 10 > p.size) return null
            val mac = MacAddressKey.fromLittleEndianBytes(p, cursor)
            val entryLen = p[cursor + 6].toInt() and 0xFF
            val state = p[cursor + 7].toInt() and 0xFF
            val flags = p[cursor + 8].toInt() and 0xFF
            val nameLen = p[cursor + 9].toInt() and 0xFF
            val nameStart = cursor + 10
            if (entryLen < nameLen + 3 || nameStart + nameLengthGuard(nameLen) > p.size) return null
            val name = p.copyOfRange(nameStart, nameStart + nameLen)
                .toString(Charsets.UTF_8)
                .trim('\u0000', ' ')
            cursor += 7 + entryLen
            if (mac != "00:00:00:00:00:00") {
                result.add(
                    MultiConnectEntry(
                        address = mac,
                        name = name.ifBlank { mac },
                        state = state,
                        flags = flags,
                        connected = state != 0,
                        isCurrentHost = (flags and 0x01) != 0,
                        isMainAudio = (flags and 0x02) != 0,
                        isPlaying = (flags and 0x04) != 0,
                        deviceType = (flags ushr 3) and 0x07,
                    ),
                )
            }
        }
        return result
    }

    private fun nameLengthGuard(len: Int): Int = len.coerceAtLeast(0)

    /**
     * 构造优先连接设备查询包（`0x0132`）。
     *
     * @param highLevel `true` 传 `[0x02]`（高优先级设备），`false` 传 `[0x01]`（低优先级设备）
     */
    fun buildPriorityDeviceQuery(highLevel: Boolean = true, seq: Int = 0): OpoPacket =
        OpoPacket(
            cmd = OpoCmd.QUERY_PRIORITY_DEVICE,
            seq = seq and 0xFF,
            payload = byteArrayOf(if (highLevel) 0x02 else 0x01),
        )

    /**
     * 解析优先设备状态，同时兼容：
     * 1. `0x8132` 查询响应：`[status(0), level(1/2), flag, (MAC 6B 小端反序 可选)]`
     * 2. `0x0204` 事件 `15` 公共位掩码 bit2 推送：`[0x0F, maskLo, maskHi, autoFlag, (MAC 6B 小端反序 可选)]`
     */
    fun parsePriorityDeviceResponse(packet: OpoPacket): PriorityDeviceResult? {
        val cmd = packet.cmd and 0xFFFF
        val p = packet.payload
        return when (cmd) {
            (OpoCmd.QUERY_PRIORITY_DEVICE or OpoPacket.RESPONSE_MASK) -> {
                if (p.size < 3 || (p[0].toInt() and 0xFF) != 0) return null
                val level = p[1].toInt() and 0xFF
                if (level != 1 && level != 2) return null
                val highLevel = level == 2
                val flag = p[2].toInt() and 0xFF
                if (highLevel) {
                    val isAuto = flag == 0
                    val addr = if (!isAuto && p.size >= 9) MacAddressKey.fromLittleEndianBytes(p, 3) else null
                    PriorityDeviceResult(highLevel = true, isAutoMode = isAuto, address = addr)
                } else {
                    val hasLow = flag != 0
                    val addr = if (hasLow && p.size >= 9) MacAddressKey.fromLittleEndianBytes(p, 3) else null
                    PriorityDeviceResult(highLevel = false, isAutoMode = !hasLow, address = addr)
                }
            }
            OpoCmd.NOTIFY_EVENT, (OpoCmd.NOTIFY_EVENT or OpoPacket.RESPONSE_MASK) -> {
                if (p.size < 4 || (p[0].toInt() and 0xFF) != OpoNotifyEventType.PUBLIC_EVENT) return null
                val mask = (p[1].toInt() and 0xFF) or ((p[2].toInt() and 0xFF) shl 8)
                if ((mask and 0x04) == 0) return null
                val flag = p[3].toInt() and 0xFF
                val isAuto = flag == 0
                val addr = if (!isAuto && p.size >= 10) MacAddressKey.fromLittleEndianBytes(p, 4) else null
                PriorityDeviceResult(highLevel = true, isAutoMode = isAuto, address = addr)
            }
            else -> null
        }
    }

    /**
     * 构造多设备控制命令包（`0x0429`）：
     * - `opType = 1 / 2 / 3`（连接/断开/取消配对）：`[opType, MAC(6B 大端序)]`
     * - `opType = 4` 且 `autoPriority = true`：`[4, 0]`（自动优先）
     * - `opType = 4` 且 `autoPriority = false`：`[4, 1, MAC(6B 大端序)]`（指定优先设备）
     */
    fun buildMultiConnectAction(
        opType: Int,
        macBytesOrNull: ByteArray?,
        autoPriority: Boolean = false,
        seq: Int = 0,
    ): OpoPacket {
        val payload = when (opType) {
            MultiConnectOp.SET_PRIORITY -> {
                if (autoPriority || macBytesOrNull == null) {
                    byteArrayOf(MultiConnectOp.SET_PRIORITY.toByte(), 0x00)
                } else {
                    require(macBytesOrNull.size == 6) { "MAC 字节长度必须为 6，当前为 ${macBytesOrNull.size}" }
                    ByteArray(8).also {
                        it[0] = MultiConnectOp.SET_PRIORITY.toByte()
                        it[1] = 0x01
                        macBytesOrNull.copyInto(it, 2)
                    }
                }
            }
            MultiConnectOp.CONNECT, MultiConnectOp.DISCONNECT, MultiConnectOp.UNPAIR -> {
                require(macBytesOrNull != null && macBytesOrNull.size == 6) {
                    "操作 $opType 需要 6 字节大端 MAC 地址"
                }
                ByteArray(7).also {
                    it[0] = opType.toByte()
                    macBytesOrNull.copyInto(it, 1)
                }
            }
            else -> throw IllegalArgumentException("不支持的多设备操作类型 opType=$opType")
        }
        return OpoPacket(cmd = OpoCmd.SET_MULTI_CONNECT_ACTION, seq = seq and 0xFF, payload = payload)
    }

    /** 接受字符串 MAC 地址的 `0x0429` 构造便利函数。 */
    fun buildMultiConnectActionForAddress(
        opType: Int,
        address: String?,
        autoPriority: Boolean = false,
        seq: Int = 0,
    ): OpoPacket = buildMultiConnectAction(
        opType = opType,
        macBytesOrNull = address?.let(MacAddressKey::toBigEndianBytes),
        autoPriority = autoPriority,
        seq = seq,
    )

    // ---------------------------------------------------------------------
    // 异步通知订阅与事件解析（0x0200 / 0x0201 / 0x0204 / 0x0205 / 0x8202）
    // ---------------------------------------------------------------------

    /** 构造通知能力查询包（`0x0200`）。 */
    fun buildNotifyCapabilityQuery(seq: Int = 0): OpoPacket =
        OpoPacket(cmd = OpoCmd.QUERY_NOTIFY_CAPABILITY, seq = seq and 0xFF)

    /** 解析 `0x8200` 支持的通知事件 ID 列表（`[status, count, id1, id2, ...]`）。 */
    fun parseNotifyCapabilityResponse(packet: OpoPacket): List<Int>? {
        if ((packet.cmd and 0xFFFF) != (OpoCmd.QUERY_NOTIFY_CAPABILITY or OpoPacket.RESPONSE_MASK)) return null
        val p = packet.payload
        if (p.size < 2 || (p[0].toInt() and 0xFF) != 0) return null
        val count = p[1].toInt() and 0xFF
        val result = ArrayList<Int>(count)
        for (i in 0 until minOf(count, p.size - 2)) {
            result.add(p[2 + i].toInt() and 0xFF)
        }
        return result
    }

    /**
     * 构造异步通知注册包。
     *
     * @param useMultiCmd `true` 生成 `0x0205` `[count, id1, ...]`；`false` 生成 `0x0201` `[id1]`（单事件老协议）
     */
    fun buildNotifyRegister(
        eventIds: List<Int>,
        useMultiCmd: Boolean = true,
        seq: Int = 0,
    ): OpoPacket {
        if (!useMultiCmd) {
            val firstId = eventIds.firstOrNull() ?: OpoNotifyEventType.BATTERY
            return OpoPacket(
                cmd = OpoCmd.REGISTER_NOTIFY,
                seq = seq and 0xFF,
                payload = byteArrayOf((firstId and 0xFF).toByte()),
            )
        }
        val count = eventIds.size.coerceAtMost(255)
        val payload = ByteArray(1 + count)
        payload[0] = count.toByte()
        for (i in 0 until count) {
            payload[1 + i] = (eventIds[i] and 0xFF).toByte()
        }
        return OpoPacket(cmd = OpoCmd.REGISTER_MULTI_NOTIFY, seq = seq and 0xFF, payload = payload)
    }

    /**
     * 解析 `0x0204`（主动推送）或 `0x8202`（注册后回推）异步通知事件。
     */
    fun parseAsyncNotification(packet: OpoPacket): AsyncNotificationEvent? {
        val cmd = packet.cmd and 0xFFFF
        if (cmd != OpoCmd.NOTIFY_EVENT &&
            cmd != (OpoCmd.NOTIFY_EVENT or OpoPacket.RESPONSE_MASK) &&
            cmd != (OpoCmd.REGISTER_NOTIFY_ALT or OpoPacket.RESPONSE_MASK)
        ) {
            return null
        }
        val p = packet.payload
        if (p.isEmpty()) return null
        val eventType = p[0].toInt() and 0xFF
        return when (eventType) {
            OpoNotifyEventType.BATTERY -> parseBatteryNotification(p)
            OpoNotifyEventType.WEAR_STATUS -> parseWearNotification(p)
            OpoNotifyEventType.ANC_MODE -> AsyncNotificationEvent.AncModeChanged(p.copyOf())
            OpoNotifyEventType.GAME_MODE -> {
                val enabled = p.size >= 2 && (p[1].toInt() and 0xFF) != 0
                AsyncNotificationEvent.GameModeChanged(enabled = enabled, rawPayload = p.copyOf())
            }
            OpoNotifyEventType.MULTI_CONNECT_DEVICES -> {
                val entries = parseMultiConnectEntriesPayload(p, countOffset = 1) ?: return null
                AsyncNotificationEvent.MultiConnectChanged(entries)
            }
            OpoNotifyEventType.EQ_PRESET -> {
                val presetId = if (p.size >= 2) p[1].toInt() and 0xFF else 0
                AsyncNotificationEvent.EqPresetChanged(presetId = presetId, rawPayload = p.copyOf())
            }
            OpoNotifyEventType.PUBLIC_EVENT -> parsePublicEventNotification(p)
            else -> AsyncNotificationEvent.Unknown(eventType = eventType, rawPayload = p.copyOf())
        }
    }

    private fun parseBatteryNotification(p: ByteArray): AsyncNotificationEvent.BatteryChanged? {
        if (p.size < 2) return null
        val count = p[1].toInt() and 0xFF
        if (p.size < 2 + count * 2) return null
        val entries = ArrayList<BatteryEntry>(count)
        for (i in 0 until count) {
            val comp = p[2 + i * 2].toInt() and 0xFF
            val raw = p[3 + i * 2].toInt() and 0xFF
            entries.add(
                BatteryEntry(
                    component = comp,
                    level = raw and 0x7F,
                    charging = (raw and 0x80) != 0,
                ),
            )
        }
        return AsyncNotificationEvent.BatteryChanged(entries)
    }

    private fun parseWearNotification(p: ByteArray): AsyncNotificationEvent.WearChanged? {
        if (p.size < 2) return null
        val count = p[1].toInt() and 0xFF
        if (p.size < 2 + count * 2) return null
        val entries = ArrayList<WearEntry>(count)
        for (i in 0 until count) {
            val comp = p[2 + i * 2].toInt() and 0xFF
            val raw = p[3 + i * 2].toInt() and 0xFF
            entries.add(
                WearEntry(
                    component = comp,
                    rawState = raw,
                    wearing = raw == 0x07,
                    inCase = raw == 0x04,
                    disconnected = raw == 0x00,
                    boxCoverClosed = if (comp == 3) (raw and 0x04) == 0 else null,
                ),
            )
        }
        return AsyncNotificationEvent.WearChanged(entries)
    }

    private fun parsePublicEventNotification(p: ByteArray): AsyncNotificationEvent.PublicEvent? {
        if (p.size < 4) return null
        val mask = (p[1].toInt() and 0xFF) or ((p[2].toInt() and 0xFF) shl 8)
        val priority = if ((mask and 0x04) != 0) {
            val flag = p[3].toInt() and 0xFF
            val isAuto = flag == 0
            val addr = if (!isAuto && p.size >= 10) MacAddressKey.fromLittleEndianBytes(p, 4) else null
            PriorityDeviceResult(highLevel = true, isAutoMode = isAuto, address = addr)
        } else {
            null
        }
        val extraByte = if ((mask and 0x01) != 0) p[3].toInt() and 0xFF else null
        return AsyncNotificationEvent.PublicEvent(
            mask = mask,
            priorityDevice = priority,
            extraByte = extraByte,
            rawPayload = p.copyOf(),
        )
    }
}
