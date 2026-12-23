package moe.chenxy.oppopods.pods

import kotlinx.serialization.Serializable
import moe.chenxy.oppopods.pods.CalibrationProtocol.commandOf
import moe.chenxy.oppopods.pods.CalibrationProtocol.payloadOf

/** 第一梯队 OPPO SPP 扩展指令码 */
object Tier1Cmd {
    const val FIND_DEVICE_SET = 0x0400
    const val FIND_DEVICE_RESPONSE = 0x8400

    const val KEY_FUNCTION_QUERY = 0x0108
    const val KEY_FUNCTION_RESPONSE = 0x8108
    const val KEY_FUNCTION_SET = 0x0401
    const val KEY_FUNCTION_SET_RESPONSE = 0x8401
    const val KEY_FUNCTION_NOTIFY = 0x0501

    const val NOISE_CYCLE_QUERY = 0x010C
    const val NOISE_CYCLE_RESPONSE = 0x810C
    const val NOISE_CYCLE_SET = Cmd.SET_ANC
    const val NOISE_CYCLE_SET_RESPONSE = 0x8404

    const val PERSONAL_NOISE_EXIST_QUERY = 0x011A
    const val PERSONAL_NOISE_EXIST_RESPONSE = 0x811A
    const val PERSONAL_NOISE_ACTION = 0x0412
    const val PERSONAL_NOISE_ACTION_RESPONSE = 0x8412

    const val SMART_CALL_QUERY = 0x011D
    const val SMART_CALL_RESPONSE = 0x811D
    const val SMART_CALL_SET = 0x0414
    const val SMART_CALL_SET_RESPONSE = 0x8414

    const val BASS_ENGINE_QUERY = 0x0124
    const val BASS_ENGINE_RESPONSE = 0x8124
    const val BASS_ENGINE_SET = 0x041B
    const val BASS_ENGINE_SET_RESPONSE = 0x841B
    const val BASS_ENGINE_NOTIFY = 0x0508

    const val PROMPT_VOLUME_QUERY = 0x0130
    const val PROMPT_VOLUME_RESPONSE = 0x8130
    const val PROMPT_VOLUME_SET = 0x0427
    const val PROMPT_VOLUME_SET_RESPONSE = 0x8427

    const val TAP_LEVEL_QUERY = 0x0133
    const val TAP_LEVEL_RESPONSE = 0x8133
    const val TAP_LEVEL_SET = 0x042D
    const val TAP_LEVEL_SET_RESPONSE = 0x842D

    const val EVENT_NOTIFY = 0x0204
    const val EVENT_PROMPT_VOLUME = 0x08
    const val EVENT_PERSONAL_NOISE = 0x0B
    /** Device list push inside [EVENT_NOTIFY]: `[06][count] <entries>`. */
    const val EVENT_CONNECTED_DEVICES = 0x06

    const val FIRMWARE_QUERY = 0x0105
    const val FIRMWARE_RESPONSE = 0x8105

    const val GAME_SOUND_QUERY = 0x012B
    const val GAME_SOUND_RESPONSE = 0x812B
    const val GAME_SOUND_SET = 0x0423
    const val GAME_SOUND_SET_RESPONSE = 0x8423

    const val SOURCE_DEVICES_QUERY = 0x0112
    const val SOURCE_DEVICES_RESPONSE = 0x8112

    const val MULTI_CONNECT_OPERATE = 0x0429
    const val MULTI_CONNECT_RESPONSE = 0x8429

    const val PREFERRED_DEVICE_QUERY = 0x0132
    const val PREFERRED_DEVICE_RESPONSE = 0x8132

    const val HEAD_MOTION_QUERY = 0x0134
    const val HEAD_MOTION_RESPONSE = 0x8134
    const val HEAD_MOTION_SET = 0x0431
    const val HEAD_MOTION_SET_RESPONSE = 0x8431

    /** Host state report (HeyMelody uses this to tell the buds the auto-switch state). */
    const val HOST_STATE_SET = 0x0413
    const val HOST_STATE_RESPONSE = 0x8413

    /** Device→host requests used by the remote-camera and connection housekeeping flows. */
    const val TIME_REQUEST = 0x0500
    const val CAMERA_STATE_REQUEST = 0x0501
    const val CAMERA_SHUTTER_REQUEST = 0x0502
    const val FREE_MUSIC_REQUEST = 0x0402
    const val GAME_EQ_REQUEST = 0x050C
    const val APP_CAPABILITIES_REQUEST = 0x051C
    const val PHONE_SPATIAL_REQUEST = 0x051D
    const val CAMERA_STATE_SET = 0x040F

    /** Multi-connect operations (`0x0429 <op> <MAC>`). */
    const val MULTI_CONNECT_OP_CONNECT = 1
    const val MULTI_CONNECT_OP_DISCONNECT = 2
    const val MULTI_CONNECT_OP_REMOVE = 3
}

/** 通用开关特征 ID（0x010D 查询 / 0x0403 设置 / 0x0503 推送） */
object Tier1FeatureId {
    const val WEAR_DETECTION = 4
    const val VOCAL_ENHANCE = 9
    const val PERSONAL_NOISE = 12
    /** `clickTakePic`: earbud taps request a remote camera shutter. */
    const val CAMERA_SHUTTER = 13
    /** `deviceLostRemind`: tell the phone when the earbuds are left behind. */
    const val DEVICE_LOST_REMIND = 22
    /** `longPowerMode`: longer battery life at the cost of noise cancelling. */
    const val LONG_POWER = 23
    const val SMART_CALL = 21
    const val CONTROL_AUTO_VOLUME = 28
    const val ADAPTIVE_VOLUME = 48
    const val LONG_PRESS_VOLUME = 53
    /** `sleepDetection`. */
    const val SLEEP_DETECTION = 58
    /** `headMotion`: nod / shake call answering. */
    const val HEAD_MOTION = 59

    val ALL_KNOWN = setOf(
        GameModeFeature.LOW_LATENCY,
        GameModeFeature.DUAL_DEVICE_CONNECTION,
        GameModeFeature.HI_RES,
        GameModeFeature.FREE4_SPATIAL_SOUND,
        GameModeFeature.MAIN,
        WEAR_DETECTION,
        VOCAL_ENHANCE,
        PERSONAL_NOISE,
        CAMERA_SHUTTER,
        DEVICE_LOST_REMIND,
        LONG_POWER,
        SMART_CALL,
        CONTROL_AUTO_VOLUME,
        ADAPTIVE_VOLUME,
        LONG_PRESS_VOLUME,
        SLEEP_DETECTION,
        HEAD_MOTION,
    )
}

/** 欢律 KeyFunction bitmask 与协议功能号映射 */
object GestureFunctionCodec {
    /** A renamed first-generation headset still uses the old track selectors. */
    fun legacyTrackSelectors(productId: String?, name: String): Boolean =
        if (productId.isNullOrBlank()) {
            name.equals("OnePlus Buds", true) || name.equals("OnePlus Buds Z", true)
        } else productId.removePrefix("0x").uppercase() in setOf("060414", "060814", "068414", "068814")

    const val BIT_VOICE_ASSISTANT = 1
    const val BIT_LISTENING_MUSIC = 2
    const val BIT_PLAY_PAUSE = 4
    const val BIT_VOLUME_UP = 8
    const val BIT_VOLUME_DOWN = 16
    const val BIT_PREV_TRACK = 32
    const val BIT_NEXT_TRACK = 64
    const val BIT_NOISE_CONTROL = 128
    const val BIT_PLAY_FAVORITE = 256
    const val BIT_NONE = 512
    const val BIT_VOLUME_ADJUST = 1024
    const val BIT_TRACK_SWITCH = 2048
    const val BIT_DEVICE_SWITCH = 4096
    const val BIT_GAME_MODE = 8192
    const val BIT_FAVORITE_MUSIC = 32768
    const val BIT_ZEN_MODE = 65536
    const val BIT_AI_SUMMARY = 131072
    const val BIT_CALL_REJECT = 262144
    const val BIT_CALL_ANSWER_HANGUP = 524288
    const val BIT_AI_TRANSLATE = 1048576
    const val BIT_FACE_TRANSLATE = 2097152
    const val BIT_CAMERA_ASSIST = 8388608
    const val BIT_PLAY_PAUSE_GEMINI = 16777216
    const val BIT_TRIGGER_GEMINI = 33554432

    const val WIRE_NONE = 0
    const val WIRE_PLAY_PAUSE = 1
    const val WIRE_LISTENING_MUSIC = 2
    const val WIRE_VOICE_ASSISTANT = 3
    const val WIRE_PREV_TRACK = 5
    const val WIRE_NEXT_TRACK = 6
    const val WIRE_VOLUME_ADJUST = 7
    const val WIRE_NOISE_CONTROL = 8
    const val WIRE_PLAY_FAVORITE = 9
    const val WIRE_TRACK_SWITCH = 10
    const val WIRE_VOLUME_UP = 11
    const val WIRE_VOLUME_DOWN = 12
    const val WIRE_DEVICE_SWITCH = 13
    const val WIRE_GAME_MODE = 17
    const val WIRE_ZEN_MODE = 18
    const val WIRE_FAVORITE_MUSIC = 22
    const val WIRE_AI_SUMMARY = 25
    const val WIRE_AI_TRANSLATE = 26
    const val WIRE_FACE_TRANSLATE = 27
    const val WIRE_CALL_REJECT = 28
    const val WIRE_CALL_ANSWER_HANGUP = 29
    const val WIRE_CAMERA_ASSIST = 32
    const val WIRE_PLAY_PAUSE_GEMINI = 34
    const val WIRE_TRIGGER_GEMINI = 35

    /** 控件内单选列表的推荐展示顺序 */
    val ORDERED_BITS = listOf(
        BIT_PLAY_PAUSE,
        BIT_PLAY_PAUSE_GEMINI,
        BIT_PREV_TRACK,
        BIT_NEXT_TRACK,
        BIT_TRACK_SWITCH,
        BIT_VOLUME_UP,
        BIT_VOLUME_DOWN,
        BIT_VOLUME_ADJUST,
        BIT_NOISE_CONTROL,
        BIT_VOICE_ASSISTANT,
        BIT_TRIGGER_GEMINI,
        BIT_GAME_MODE,
        BIT_DEVICE_SWITCH,
        BIT_ZEN_MODE,
        BIT_LISTENING_MUSIC,
        BIT_PLAY_FAVORITE,
        BIT_FAVORITE_MUSIC,
        BIT_AI_SUMMARY,
        BIT_AI_TRANSLATE,
        BIT_FACE_TRANSLATE,
        BIT_CAMERA_ASSIST,
        BIT_CALL_ANSWER_HANGUP,
        BIT_CALL_REJECT,
        BIT_NONE,
    )

    fun extractSupportedBits(supportMask: Int): List<Int> {
        if (supportMask == 0) return emptyList()
        val ordered = ORDERED_BITS.filter { (supportMask and it) != 0 }
        val remaining = buildList {
            var bit = 1
            while (bit != 0) {
                if ((supportMask and bit) != 0 && bit !in ordered) {
                    add(bit)
                }
                bit = bit shl 1
            }
        }
        return ordered + remaining
    }

    fun bitmaskToWire(bitmask: Int, legacyOnePlusBuds: Boolean = false): Int = when (bitmask) {
        BIT_VOICE_ASSISTANT -> WIRE_VOICE_ASSISTANT
        BIT_LISTENING_MUSIC -> WIRE_LISTENING_MUSIC
        BIT_PLAY_PAUSE -> WIRE_PLAY_PAUSE
        BIT_VOLUME_UP -> WIRE_VOLUME_UP
        BIT_VOLUME_DOWN -> WIRE_VOLUME_DOWN
        BIT_PREV_TRACK -> if (legacyOnePlusBuds) 4 else WIRE_PREV_TRACK
        BIT_NEXT_TRACK -> if (legacyOnePlusBuds) 5 else WIRE_NEXT_TRACK
        BIT_NOISE_CONTROL -> WIRE_NOISE_CONTROL
        BIT_PLAY_FAVORITE -> WIRE_PLAY_FAVORITE
        BIT_NONE -> WIRE_NONE
        BIT_VOLUME_ADJUST -> WIRE_VOLUME_ADJUST
        BIT_TRACK_SWITCH -> WIRE_TRACK_SWITCH
        BIT_DEVICE_SWITCH -> WIRE_DEVICE_SWITCH
        BIT_GAME_MODE -> WIRE_GAME_MODE
        BIT_ZEN_MODE -> WIRE_ZEN_MODE
        BIT_FAVORITE_MUSIC -> WIRE_FAVORITE_MUSIC
        BIT_AI_SUMMARY -> WIRE_AI_SUMMARY
        BIT_AI_TRANSLATE -> WIRE_AI_TRANSLATE
        BIT_FACE_TRANSLATE -> WIRE_FACE_TRANSLATE
        BIT_CALL_REJECT -> WIRE_CALL_REJECT
        BIT_CALL_ANSWER_HANGUP -> WIRE_CALL_ANSWER_HANGUP
        BIT_CAMERA_ASSIST -> WIRE_CAMERA_ASSIST
        BIT_PLAY_PAUSE_GEMINI -> WIRE_PLAY_PAUSE_GEMINI
        BIT_TRIGGER_GEMINI -> WIRE_TRIGGER_GEMINI
        else -> WIRE_NONE
    }

    fun wireToBitmask(wireFunc: Int, legacyOnePlusBuds: Boolean = false): Int = when (wireFunc) {
        WIRE_NONE -> BIT_NONE
        WIRE_PLAY_PAUSE -> BIT_PLAY_PAUSE
        WIRE_LISTENING_MUSIC -> BIT_LISTENING_MUSIC
        WIRE_VOICE_ASSISTANT -> BIT_VOICE_ASSISTANT
        4 -> if (legacyOnePlusBuds) BIT_PREV_TRACK else BIT_VOICE_ASSISTANT
        WIRE_PREV_TRACK -> if (legacyOnePlusBuds) BIT_NEXT_TRACK else BIT_PREV_TRACK
        WIRE_NEXT_TRACK -> BIT_NEXT_TRACK
        WIRE_VOLUME_ADJUST -> BIT_VOLUME_ADJUST
        WIRE_NOISE_CONTROL -> BIT_NOISE_CONTROL
        WIRE_PLAY_FAVORITE -> BIT_PLAY_FAVORITE
        WIRE_TRACK_SWITCH -> BIT_TRACK_SWITCH
        WIRE_VOLUME_UP -> BIT_VOLUME_UP
        WIRE_VOLUME_DOWN -> BIT_VOLUME_DOWN
        WIRE_DEVICE_SWITCH -> BIT_DEVICE_SWITCH
        WIRE_GAME_MODE -> BIT_GAME_MODE
        WIRE_ZEN_MODE -> BIT_ZEN_MODE
        WIRE_FAVORITE_MUSIC -> BIT_FAVORITE_MUSIC
        WIRE_AI_SUMMARY -> BIT_AI_SUMMARY
        WIRE_AI_TRANSLATE -> BIT_AI_TRANSLATE
        WIRE_FACE_TRANSLATE -> BIT_FACE_TRANSLATE
        WIRE_CALL_REJECT -> BIT_CALL_REJECT
        WIRE_CALL_ANSWER_HANGUP -> BIT_CALL_ANSWER_HANGUP
        WIRE_CAMERA_ASSIST -> BIT_CAMERA_ASSIST
        WIRE_PLAY_PAUSE_GEMINI -> BIT_PLAY_PAUSE_GEMINI
        WIRE_TRIGGER_GEMINI -> BIT_TRIGGER_GEMINI
        else -> 0
    }
}

@Serializable
data class KeyFunctionEntry(
    val deviceType: Int,
    val deviceButton: Int,
    val buttonAction: Int,
    val function: Int,
)

@Serializable
data class AncCycleConfig(
    val type: Int,
    val mask: Int,
)

@Serializable
data class BassEngineState(
    val minValue: Int = -6,
    val maxValue: Int = 6,
    val currentValue: Int = 0,
    val known: Boolean = false,
)

@Serializable
data class TapLevelState(
    val value: Int = 1,
    val defaultValue: Int = 1,
    val known: Boolean = false,
)

/** One `component,versionType,version` triple from the firmware query (`0x8105`). */
@Serializable
data class FirmwareVersionEntry(
    val component: Int,
    val versionType: Int,
    val version: String,
)

/** `0x812B [status][selected][count][types…]`. */
@Serializable
data class GameSoundState(
    val selectedType: Int = 0,
    val types: List<Int> = emptyList(),
    val known: Boolean = false,
)

/** A source device known to the earbuds (event `06` / `0x8112`). */
@Serializable
data class SourceDevice(
    /** Display-order MAC (`AA:BB:CC:DD:EE:FF`). */
    val address: String,
    val name: String,
    val connected: Boolean,
    val currentHost: Boolean = false,
    val mainAudio: Boolean = false,
    val playing: Boolean = false,
    val deviceType: Int = 0,
    val rawState: Int = 0,
)

/** `0x8132 [status][02][00]` (automatic) or `[status][02][01] <MAC reversed>`. */
@Serializable
data class PreferredDeviceState(
    /** Display-order MAC, or null when the buds pick automatically. */
    val address: String? = null,
    val known: Boolean = false,
)

@Serializable
data class Tier1FeatureState(
    val keyFunctions: List<KeyFunctionEntry> = emptyList(),
    val ancCycleMasks: Map<Int, Int> = emptyMap(),
    val findDeviceRinging: Boolean = false,
    val findDeviceStarting: Boolean = false,
    val personalNoiseEnabled: Boolean = false,
    val personalNoiseKnown: Boolean = false,
    val personalNoiseExist: Boolean? = null,
    val personalNoiseMeasuring: Boolean = false,
    val personalNoiseResultCode: Int? = null,
    val personalNoiseErrorCode: Int? = null,
    val wearDetectionEnabled: Boolean? = null,
    // The current connection must advertise feature 0x001C (bitmap bit 45).
    val controlAutoVolumeDeclared: Boolean = false,
    val controlAutoVolumeEnabled: Boolean? = null,
    val adaptiveVolumeEnabled: Boolean? = null,
    val longPressVolumeEnabled: Boolean? = null,
    val vocalEnhanceEnabled: Boolean? = null,
    val smartCallEnabled: Boolean? = null,
    val bassEngine: BassEngineState = BassEngineState(),
    val linkAudio: LinkAudioState = LinkAudioState(),
    val linkFitDeclared: Boolean = false,
    val promptVolume: Int? = null,
    val tapLevel: TapLevelState = TapLevelState(),
    // --- advanced management -------------------------------------------------
    val firmwareEntries: List<FirmwareVersionEntry> = emptyList(),
    val gameSound: GameSoundState = GameSoundState(),
    val cameraShutterEnabled: Boolean? = null,
    /** Local switch: only when armed does the module inject the shutter key. */
    val cameraShutterArmed: Boolean = false,
    val deviceLostRemindEnabled: Boolean? = null,
    val longPowerEnabled: Boolean? = null,
    val sleepDetectionEnabled: Boolean? = null,
    val headMotionEnabled: Boolean? = null,
    /** 0 = nod answers / shake declines, 1 = the reverse. */
    val headMotionType: Int? = null,
    val sourceDevices: List<SourceDevice> = emptyList(),
    val sourceDevicesKnown: Boolean = false,
    val preferredDevice: PreferredDeviceState = PreferredDeviceState(),
    /** Local switch mirrored to the buds with `0x0413 08 00 <1|0>`. */
    val autoSwitchLinkEnabled: Boolean = false,
    /** null = no host preference, false = saved but not acknowledged on this connection. */
    val autoSwitchAcknowledged: Boolean? = null,
    val priorityUnavailable: Boolean = false,
    /** Whether the firmware accepts `0x0429` remote device operations. */
    val multiDeviceControlSupported: Boolean? = null,
    val multiDeviceLastError: Int? = null,
)

/** Firmware version for a component (1 left, 2 right, 3 case); prefers versionType 2. */
fun Tier1FeatureState.firmwareVersion(component: Int): String? {
    val matches = firmwareEntries.filter { it.component == component }
    return matches.firstOrNull { it.versionType == 2 }?.version
        ?: matches.firstOrNull()?.version
}

/** 个性化降噪校准阶段 / 结果码 */
object PersonalNoiseConst {
    const val ACTION_START = 1
    const val ACTION_APPLY_EXISTING = 2
    const val ACTION_CANCEL = 3

    const val RESULT_SUCCESS = 0
    const val RESULT_TOO_QUIET = 1
    const val RESULT_FIT_TIPS = 2
    const val RESULT_WINDY = 3
    const val RESULT_HEAD_MOTION = 4
    const val RESULT_CALL_OR_MEDIA = 5
    const val ERROR_MULTI_DEVICE_BUSY = 15
    const val ERROR_LOW_BATTERY = 16
}

object Tier1Protocol {
    private const val FEATURE_QUERY_SEQ = 0xF1
    private const val FEATURE_SET_SEQ_BASE = 0x80

    fun buildQueryKeyFunctions(control: ControlCapability = ControlCapability()): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.KEY_FUNCTION_QUERY, payload = RealmeLinkProfiles.keyQuery(control))

    fun buildSetKeyFunctions(entries: List<KeyFunctionEntry>): ByteArray {
        val safe = entries.take(60)
        val payload = ByteArray(1 + safe.size * 4)
        payload[0] = safe.size.toByte()
        safe.forEachIndexed { idx, e ->
            val offset = 1 + idx * 4
            payload[offset] = e.deviceType.toByte()
            payload[offset + 1] = e.deviceButton.toByte()
            payload[offset + 2] = e.buttonAction.toByte()
            payload[offset + 3] = e.function.toByte()
        }
        return OppoPackets.buildPacket(Tier1Cmd.KEY_FUNCTION_SET, payload = payload)
    }

    fun parseKeyFunctions(packet: ByteArray): List<KeyFunctionEntry>? {
        val cmd = commandOf(packet)
        if (cmd != Tier1Cmd.KEY_FUNCTION_RESPONSE && cmd != Tier1Cmd.KEY_FUNCTION_NOTIFY) return null
        val payload = payloadOf(packet) ?: return null
        val startOffset = when (cmd) {
            Tier1Cmd.KEY_FUNCTION_RESPONSE -> {
                if (payload.size < 2 || (payload[0].toInt() and 0xFF) != 0) return null
                1
            }
            Tier1Cmd.KEY_FUNCTION_NOTIFY -> {
                if (payload.size < 2) return null
                if ((payload[0].toInt() and 0xFF) == 0 && payload.size >= 6 &&
                    payload.size == 2 + (payload[1].toInt() and 0xFF) * 4
                ) {
                    1
                } else {
                    0
                }
            }
            else -> return null
        }
        val count = payload[startOffset].toInt() and 0xFF
        val dataStart = startOffset + 1
        if (count == 0) return emptyList()
        if (payload.size < dataStart + count * 4) return null
        return List(count) { i ->
            val o = dataStart + i * 4
            KeyFunctionEntry(
                deviceType = payload[o].toInt() and 0xFF,
                deviceButton = payload[o + 1].toInt() and 0xFF,
                buttonAction = payload[o + 2].toInt() and 0xFF,
                function = payload[o + 3].toInt() and 0xFF,
            )
        }
    }

    fun buildQueryAncCycle(type: Int): ByteArray =
        OppoPackets.buildPacket(
            Tier1Cmd.NOISE_CYCLE_QUERY,
            payload = byteArrayOf(0x02, type.toByte()),
        )

    fun buildSetAncCycle(type: Int, mask: Int): ByteArray {
        val byteLen = when {
            (mask and 0xFF000000.toInt()) != 0 -> 4
            (mask and 0x00FF0000) != 0 -> 3
            (mask and 0x0000FF00) != 0 -> 2
            else -> 1
        }
        val payload = ByteArray(2 + byteLen)
        payload[0] = 0x02
        payload[1] = type.toByte()
        for (i in 0 until byteLen) {
            payload[2 + i] = ((mask ushr (i * 8)) and 0xFF).toByte()
        }
        return OppoPackets.buildPacket(Tier1Cmd.NOISE_CYCLE_SET, payload = payload)
    }

    fun parseAncCycle(packet: ByteArray): AncCycleConfig? {
        val cmd = commandOf(packet)
        val payload = payloadOf(packet) ?: return null
        if (payload.size !in 4..7) return null
        when (cmd) {
            Tier1Cmd.NOISE_CYCLE_RESPONSE -> if (payload[0].toInt() != 0) return null
            Cmd.ANC_MODE_NOTIFY -> if (payload[0].toInt() != 3 || payload[1].toInt() != 2) return null
            else -> return null
        }
        val action = payload[1].toInt() and 0xFF
        if (action != 0x02 && action != 0x03) return null
        val type = payload[2].toInt() and 0xFF
        if (type != 1 && type != 3 && type != 4) return null
        val maskBytes = payload.size - 3
        var mask = 0
        for (i in 0 until maskBytes) {
            mask = mask or ((payload[3 + i].toInt() and 0xFF) shl (i * 8))
        }
        return AncCycleConfig(type = type, mask = mask)
    }

    fun buildFindDevice(ringing: Boolean): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.FIND_DEVICE_SET, payload = byteArrayOf(if (ringing) 0x01 else 0x00))

    fun parseFindDeviceAck(packet: ByteArray): Int? {
        if (commandOf(packet) != Tier1Cmd.FIND_DEVICE_RESPONSE) return null
        val payload = payloadOf(packet) ?: return null
        return if (payload.isEmpty()) 0 else (payload[0].toInt() and 0xFF)
    }

    fun buildPersonalNoiseExistQuery(): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.PERSONAL_NOISE_EXIST_QUERY)

    fun parsePersonalNoiseExist(packet: ByteArray): Boolean? {
        if (commandOf(packet) != Tier1Cmd.PERSONAL_NOISE_EXIST_RESPONSE) return null
        val payload = payloadOf(packet) ?: return null
        if (payload.size < 2 || (payload[0].toInt() and 0xFF) != 0) return null
        return (payload[1].toInt() and 0xFF) == 1
    }

    fun buildPersonalNoiseAction(action: Int): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.PERSONAL_NOISE_ACTION, payload = byteArrayOf(action.toByte()))

    fun parsePersonalNoiseActionAck(packet: ByteArray): Int? {
        if (commandOf(packet) != Tier1Cmd.PERSONAL_NOISE_ACTION_RESPONSE) return null
        val payload = payloadOf(packet) ?: return null
        if (payload.isEmpty()) return 0
        return when (val raw = payload[0].toInt() and 0xFF) {
            8, 9 -> PersonalNoiseConst.RESULT_CALL_OR_MEDIA
            else -> raw
        }
    }

    fun parsePersonalNoiseResultEvent(packet: ByteArray): Int? {
        if (commandOf(packet) != Tier1Cmd.EVENT_NOTIFY) return null
        val payload = payloadOf(packet) ?: return null
        if (payload.size < 2 || (payload[0].toInt() and 0xFF) != Tier1Cmd.EVENT_PERSONAL_NOISE) return null
        return payload[1].toInt() and 0xFF
    }

    fun buildBassEngineQuery(): ByteArray = OppoPackets.buildPacket(Tier1Cmd.BASS_ENGINE_QUERY)

    fun buildBassEngineSet(minValue: Int, maxValue: Int, currentValue: Int): ByteArray =
        OppoPackets.buildPacket(
            Tier1Cmd.BASS_ENGINE_SET,
            payload = byteArrayOf(
                minValue.coerceIn(-128, 127).toByte(),
                maxValue.coerceIn(-128, 127).toByte(),
                currentValue.coerceIn(-128, 127).toByte(),
            ),
        )

    fun parseBassEngine(packet: ByteArray): BassEngineState? {
        val cmd = commandOf(packet)
        val payload = payloadOf(packet) ?: return null
        val offset = when (cmd) {
            Tier1Cmd.BASS_ENGINE_RESPONSE -> {
                if (payload.size < 4 || (payload[0].toInt() and 0xFF) != 0) return null
                1
            }
            Tier1Cmd.BASS_ENGINE_NOTIFY -> {
                if (payload.size < 3) return null
                if (payload.size >= 4 && (payload[0].toInt() and 0xFF) == 0) 1 else 0
            }
            else -> return null
        }
        if (payload.size < offset + 3) return null
        val min = payload[offset].toInt()
        val max = payload[offset + 1].toInt()
        val current = payload[offset + 2].toInt()
        return BassEngineState(minValue = min, maxValue = max, currentValue = current, known = true)
    }

    fun parseBassEngineAck(packet: ByteArray): Int? {
        if (commandOf(packet) != Tier1Cmd.BASS_ENGINE_SET_RESPONSE) return null
        val payload = payloadOf(packet) ?: return null
        return if (payload.isEmpty()) 0 else (payload[0].toInt() and 0xFF)
    }

    fun buildPromptVolumeQuery(): ByteArray = OppoPackets.buildPacket(Tier1Cmd.PROMPT_VOLUME_QUERY)

    fun buildPromptVolumeSet(volume: Int): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.PROMPT_VOLUME_SET, payload = byteArrayOf(volume.coerceIn(0, 255).toByte()))

    fun parsePromptVolume(packet: ByteArray): Int? {
        val cmd = commandOf(packet)
        val payload = payloadOf(packet) ?: return null
        return when (cmd) {
            Tier1Cmd.PROMPT_VOLUME_RESPONSE, Tier1Cmd.PROMPT_VOLUME_SET_RESPONSE -> {
                if (payload.size < 2 || (payload[0].toInt() and 0xFF) != 0) null
                else (payload[1].toInt() and 0xFF)
            }
            Tier1Cmd.EVENT_NOTIFY -> {
                if (payload.size >= 2 && (payload[0].toInt() and 0xFF) == Tier1Cmd.EVENT_PROMPT_VOLUME) {
                    payload[1].toInt() and 0xFF
                } else null
            }
            else -> null
        }
    }

    fun buildTapLevelQuery(): ByteArray = OppoPackets.buildPacket(Tier1Cmd.TAP_LEVEL_QUERY)

    fun buildTapLevelSet(level: Int): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.TAP_LEVEL_SET, payload = byteArrayOf(level.coerceIn(1, 5).toByte()))

    fun parseTapLevel(packet: ByteArray): TapLevelState? {
        if (commandOf(packet) != Tier1Cmd.TAP_LEVEL_RESPONSE) return null
        val payload = payloadOf(packet) ?: return null
        if (payload.size < 3 || (payload[0].toInt() and 0xFF) != 0) return null
        return TapLevelState(
            value = (payload[1].toInt() and 0xFF).coerceAtLeast(1),
            defaultValue = (payload[2].toInt() and 0xFF).coerceAtLeast(1),
            known = true,
        )
    }

    fun buildSmartCallQuery(): ByteArray = OppoPackets.buildPacket(Tier1Cmd.SMART_CALL_QUERY)

    fun buildSmartCallSet(enabled: Boolean): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.SMART_CALL_SET, payload = byteArrayOf(if (enabled) 0x01 else 0x00))

    fun parseSmartCall(packet: ByteArray): Boolean? {
        if (commandOf(packet) != Tier1Cmd.SMART_CALL_RESPONSE) return null
        val payload = payloadOf(packet) ?: return null
        if (payload.size < 2 || (payload[0].toInt() and 0xFF) != 0) return null
        return (payload[1].toInt() and 0xFF) == 1
    }

    // ---------------------------------------------------------------------
    // Advanced management: firmware, game sound, dual-device, head motion
    // ---------------------------------------------------------------------

    fun buildFirmwareQuery(): ByteArray = OppoPackets.buildPacket(Tier1Cmd.FIRMWARE_QUERY)

    /** `0x8105 [status][count] "component,type,version,…"` (UTF-8 CSV triples). */
    fun parseFirmware(packet: ByteArray): List<FirmwareVersionEntry>? {
        if (commandOf(packet) != Tier1Cmd.FIRMWARE_RESPONSE) return null
        val payload = payloadOf(packet) ?: return null
        if (payload.size < 3 || (payload[0].toInt() and 0xFF) != 0) return null
        val count = payload[1].toInt() and 0xFF
        if (count == 0) return emptyList()
        val text = payload.copyOfRange(2, payload.size)
            .toString(Charsets.UTF_8)
            .trim('\u0000', ' ', '\r', '\n')
        if (text.isEmpty()) return null
        val parts = text.split(',').map { it.trim() }
        if (parts.size < 3) return null
        val entries = mutableListOf<FirmwareVersionEntry>()
        var index = 0
        while (index + 2 < parts.size) {
            val component = parts[index].toIntOrNull() ?: return null
            val versionType = parts[index + 1].toIntOrNull() ?: return null
            entries += FirmwareVersionEntry(component, versionType, parts[index + 2])
            index += 3
        }
        return entries.takeIf { it.isNotEmpty() }
    }

    fun buildGameSoundQuery(): ByteArray = OppoPackets.buildPacket(Tier1Cmd.GAME_SOUND_QUERY)

    fun buildSetGameSound(type: Int): ByteArray =
        OppoPackets.buildPacket(
            Tier1Cmd.GAME_SOUND_SET,
            payload = byteArrayOf(type.coerceIn(0, 255).toByte(), 0x01),
        )

    fun parseGameSound(packet: ByteArray): GameSoundState? {
        if (commandOf(packet) != Tier1Cmd.GAME_SOUND_RESPONSE) return null
        val payload = payloadOf(packet) ?: return null
        if (payload.size < 3 || (payload[0].toInt() and 0xFF) != 0) return null
        val selected = payload[1].toInt() and 0xFF
        val count = payload[2].toInt() and 0xFF
        if (payload.size < 3 + count) return null
        val types = (0 until count).map { payload[3 + it].toInt() and 0xFF }
        return GameSoundState(selectedType = selected, types = types, known = true)
    }

    fun buildSourceDevicesQuery(): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.SOURCE_DEVICES_QUERY)

    /** Device-list frames carry other devices' MACs/names; never dump them to logs. */
    fun isSourceDevicePacket(packet: ByteArray): Boolean =
        when (commandOf(packet)) {
            Tier1Cmd.SOURCE_DEVICES_RESPONSE,
            Tier1Cmd.MULTI_CONNECT_OPERATE,
            Tier1Cmd.PREFERRED_DEVICE_RESPONSE -> true
            Tier1Cmd.EVENT_NOTIFY -> (payloadOf(packet)?.getOrNull(0)?.toInt()?.and(0xFF)) ==
                Tier1Cmd.EVENT_CONNECTED_DEVICES
            else -> false
        }

    /**
     * Device list from the `0x8112` reply or the `0x0204 [06]` push.
     *
     * Entry layout: `<MAC 6 bytes reversed> <len> <state> <flags> <nameLen> <name…>`.
     * `len` covers state/flags/nameLen/name/extras, so the next entry starts at
     * `entryStart + 7 + len`.
     */
    fun parseSourceDevices(packet: ByteArray): List<SourceDevice>? {
        val cmd = commandOf(packet)
        val payload = payloadOf(packet) ?: return null
        val offset = when (cmd) {
            Tier1Cmd.SOURCE_DEVICES_RESPONSE -> {
                if (payload.size < 2 || (payload[0].toInt() and 0xFF) != 0) return null
                1
            }
            Tier1Cmd.EVENT_NOTIFY -> {
                if (payload.size < 2 || (payload[0].toInt() and 0xFF) != Tier1Cmd.EVENT_CONNECTED_DEVICES) {
                    return null
                }
                1
            }
            else -> return null
        }
        val count = payload[offset].toInt() and 0xFF
        var cursor = offset + 1
        val devices = ArrayList<SourceDevice>(count)
        repeat(count) {
            if (cursor + 10 > payload.size) return null
            val mac = payload.copyOfRange(cursor, cursor + 6).reversedArray()
            val entryLength = payload[cursor + 6].toInt() and 0xFF
            val state = payload[cursor + 7].toInt() and 0xFF
            val flags = payload[cursor + 8].toInt() and 0xFF
            val nameLength = payload[cursor + 9].toInt() and 0xFF
            val nameStart = cursor + 10
            if (entryLength < nameLength + 3 || nameStart + nameLength > payload.size) return null
            val name = payload.copyOfRange(nameStart, nameStart + nameLength)
                .toString(Charsets.UTF_8)
                .trim()
            cursor += 7 + entryLength
            if (mac.all { it == 0.toByte() }) return@repeat
            devices += SourceDevice(
                address = bytesToAddress(mac),
                name = name.ifBlank { bytesToAddress(mac) },
                connected = state != 0,
                currentHost = (flags and 0x01) != 0,
                mainAudio = (flags and 0x02) != 0,
                playing = (flags and 0x04) != 0,
                deviceType = (flags ushr 3) and 0x07,
                rawState = state,
            )
        }
        return devices
    }

    fun buildMultiConnect(operation: Int, displayAddress: String): ByteArray? {
        val mac = addressToBytes(displayAddress) ?: return null
        return OppoPackets.buildPacket(
            Tier1Cmd.MULTI_CONNECT_OPERATE,
            payload = byteArrayOf(operation.toByte()) + mac,
        )
    }

    /** `0x0429 04 00` = automatic, `0x0429 04 01 <MAC>` = pin a preferred device. */
    fun buildSetPreferredDevice(displayAddress: String?): ByteArray? {
        val mac = displayAddress?.let(::addressToBytes)
        if (displayAddress != null && mac == null) return null
        val payload = byteArrayOf(
            0x04,
            if (mac == null) 0x00 else 0x01,
        ) + (mac ?: ByteArray(0))
        return OppoPackets.buildPacket(Tier1Cmd.MULTI_CONNECT_OPERATE, payload = payload)
    }

    fun buildPreferredDeviceQuery(): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.PREFERRED_DEVICE_QUERY, payload = byteArrayOf(0x02))

    fun parsePreferredDevice(packet: ByteArray): PreferredDeviceState? {
        if (commandOf(packet) != Tier1Cmd.PREFERRED_DEVICE_RESPONSE) return null
        val payload = payloadOf(packet) ?: return null
        if (payload.size < 3 || (payload[0].toInt() and 0xFF) != 0) return null
        if ((payload[1].toInt() and 0xFF) != 0x02) return null
        val flag = payload[2].toInt() and 0xFF
        if (flag == 0) return PreferredDeviceState(address = null, known = true)
        if (payload.size < 9) return null
        return PreferredDeviceState(
            address = bytesToAddress(payload.copyOfRange(3, 9).reversedArray()),
            known = true,
        )
    }

    fun parseMultiConnectAck(packet: ByteArray): Int? {
        if (commandOf(packet) != Tier1Cmd.MULTI_CONNECT_RESPONSE) return null
        val payload = payloadOf(packet) ?: return null
        return if (payload.isEmpty()) 0 else (payload[0].toInt() and 0xFF)
    }

    fun buildHeadMotionQuery(): ByteArray = OppoPackets.buildPacket(Tier1Cmd.HEAD_MOTION_QUERY)

    fun buildSetHeadMotionType(type: Int): ByteArray =
        OppoPackets.buildPacket(
            Tier1Cmd.HEAD_MOTION_SET,
            payload = byteArrayOf(type.coerceIn(0, 1).toByte()),
        )

    fun parseHeadMotionType(packet: ByteArray): Int? {
        if (commandOf(packet) != Tier1Cmd.HEAD_MOTION_RESPONSE) return null
        val payload = payloadOf(packet) ?: return null
        if (payload.size < 2 || (payload[0].toInt() and 0xFF) != 0) return null
        return (payload[1].toInt() and 0xFF).takeIf { it in 0..1 }
    }

    /**
     * HeyMelody's `0x0413 08 00 <01|00>` follow-up after the dual-device switch.
     * The flag byte 0x08 selects the "auto switch" field; 01 enables it.
     */
    fun buildHostAutoSwitch(enabled: Boolean): ByteArray =
        OppoPackets.buildPacket(
            Tier1Cmd.HOST_STATE_SET,
            payload = byteArrayOf(0x08, 0x00, if (enabled) 0x01 else 0x00),
        )

    /** `0x0502` from the buds: camera shutter request (payload action, usually empty). */
    fun parseCameraShutterRequest(packet: ByteArray): Boolean =
        commandOf(packet) == Tier1Cmd.CAMERA_SHUTTER_REQUEST

    /** Sequence byte of a normalized 1-byte-length frame (the framer always emits this form). */
    fun seqOf(packet: ByteArray): Int {
        if (packet.size < 8 || packet[0] != 0xAA.toByte()) return 0xF0
        var lengthBytes = 0
        while (lengthBytes < 2) {
            val value = packet[1 + lengthBytes].toInt() and 0xFF
            lengthBytes++
            if (value and 0x80 == 0) break
        }
        val index = 3 + lengthBytes + 2
        return if (index < packet.size) packet[index].toInt() and 0xFF else 0xF0
    }

    fun buildReplyTime(seq: Int, epochSeconds: Long): ByteArray {
        val seconds = epochSeconds.toInt()
        return OppoPackets.buildPacket(
            Tier1Cmd.TIME_REQUEST or 0x8000,
            seq = seq,
            payload = byteArrayOf(
                0x00,
                seconds.toByte(),
                (seconds ushr 8).toByte(),
                (seconds ushr 16).toByte(),
                (seconds ushr 24).toByte(),
            ),
        )
    }

    fun buildReplyAppCapabilities(seq: Int): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.APP_CAPABILITIES_REQUEST or 0x8000, seq = seq, payload = byteArrayOf(0x00, 0x00, 0x00))

    fun buildReplyFreeMusic(seq: Int): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.FREE_MUSIC_REQUEST or 0x8000, seq = seq, payload = byteArrayOf(0x00))

    fun buildReplyGameEq(seq: Int): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.GAME_EQ_REQUEST or 0x8000, seq = seq, payload = byteArrayOf(0x00, 0x01, 0x00))

    fun buildReplyPhoneSpatial(seq: Int): ByteArray =
        OppoPackets.buildPacket(Tier1Cmd.PHONE_SPATIAL_REQUEST or 0x8000, seq = seq, payload = byteArrayOf(0x01))

    /** Zig-zag-free MAC helpers: display order is the reverse of the wire order. */
    fun addressToBytes(address: String): ByteArray? {
        val hex = address.filter { it.isLetterOrDigit() }
        if (hex.length != 12 || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
        return ByteArray(6) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    fun bytesToAddress(bytes: ByteArray): String =
        bytes.joinToString(":") { String.format(java.util.Locale.US, "%02X", it.toInt() and 0xFF) }

    fun buildFeatureQuery(featureIds: List<Int>): ByteArray {
        val ids = featureIds.distinct()
        val payload = ByteArray(1 + ids.size)
        payload[0] = ids.size.toByte()
        ids.forEachIndexed { idx, id -> payload[1 + idx] = id.toByte() }
        return OppoPackets.buildPacket(Cmd.QUERY_STATUS, seq = FEATURE_QUERY_SEQ, payload = payload)
    }

    fun buildFeatureSet(featureId: Int, enabled: Boolean): ByteArray =
        OppoPackets.buildPacket(
            cmd = Cmd.SET_GAME_MODE,
            seq = FEATURE_SET_SEQ_BASE or (featureId and 0x3F),
            payload = byteArrayOf(featureId.toByte(), if (enabled) 0x01 else 0x00),
        )

    fun featureIdFromSetSeq(packet: ByteArray): Int? {
        if (packet.size < 8 || packet[0] != 0xAA.toByte()) return null
        var lenBytes = 0
        while (lenBytes < 2 && 1 + lenBytes < packet.size) {
            val v = packet[1 + lenBytes].toInt() and 0xFF
            lenBytes++
            if ((v and 0x80) == 0) break
        }
        val seqIdx = 3 + lenBytes + 2
        if (seqIdx >= packet.size) return null
        val seq = packet[seqIdx].toInt() and 0xFF
        return if ((seq and 0xC0) == FEATURE_SET_SEQ_BASE) (seq and 0x3F) else null
    }

    /** 解析 0x810D / 0x0503 / 0x8503 / 0x8403 中的全部已知开关状态 */
    fun parseFeatureStatusMap(packet: ByteArray): Map<Int, Boolean>? {
        val cmd = commandOf(packet)
        val payload = payloadOf(packet) ?: return null
        return when (cmd) {
            Cmd.QUERY_STATUS_RESPONSE -> parseStatusPayloadPairs(payload)
            Cmd.FEATURE_SWITCH_NOTIFY, Cmd.FEATURE_SWITCH_NOTIFY_RESPONSE ->
                SwitchFeatureNotifyParser.parse(packet)?.takeIf { it.isNotEmpty() }
            Cmd.SET_GAME_MODE_RESPONSE -> {
                if (payload.isEmpty() || (payload[0].toInt() and 0xFF) != 0) return null
                val map = mutableMapOf<Int, Boolean>()
                var i = 1
                while (i + 1 < payload.size) {
                    val fid = payload[i].toInt() and 0xFF
                    val v = payload[i + 1].toInt() and 0xFF
                    if (fid in Tier1FeatureId.ALL_KNOWN && (v == 0 || v == 1)) {
                        map[fid] = (v == 1)
                        i += 2
                    } else {
                        i++
                    }
                }
                map.takeIf { it.isNotEmpty() }
            }
            else -> null
        }
    }

    private fun parseStatusPayloadPairs(payload: ByteArray): Map<Int, Boolean>? {
        if (payload.size < 2) return null
        val status = payload[0].toInt() and 0xFF
        val count = payload[1].toInt() and 0xFF
        if (status == 0 && count > 0 && payload.size >= 2 + count * 2) {
            val result = LinkedHashMap<Int, Boolean>(count)
            for (j in 0 until count) {
                val idx = 2 + j * 2
                val fid = payload[idx].toInt() and 0xFF
                val v = payload[idx + 1].toInt() and 0xFF
                if (v == 0 || v == 1) result[fid] = (v == 1)
            }
            if (result.isNotEmpty()) return result
        }
        if (status != 0) return null
        val fallback = LinkedHashMap<Int, Boolean>()
        for (i in 1 until payload.size - 1) {
            val fid = payload[i].toInt() and 0xFF
            val v = payload[i + 1].toInt() and 0xFF
            if (fid in Tier1FeatureId.ALL_KNOWN && (v == 0 || v == 1)) {
                fallback[fid] = (v == 1)
            }
        }
        return fallback.takeIf { it.isNotEmpty() }
    }
}

/**
 * 欢律（HeyMelody）按键操控线协议映射器。
 *
 * `device_models.json` 中的 `control` / `callControl` 动作码（如 Enco X3 的 `16/17/18/5/20` 与 `32/33/34`）
 * 是 UI 层配置枚举，实际走 `0x0401` 下发与 `0x8108` 读取时必须先映射为固件线协议三元组
 * `(deviceType, deviceButton, buttonAction)`。
 */
object Tier1GestureWireMapper {
    fun toProtocolDeviceButton(action: Int): Int = when {
        action == 21 || action == 24 -> 0
        action in 28..37 -> 6
        else -> 1
    }

    fun toProtocolButtonAction(action: Int): Int = when (action) {
        11 -> 4
        16 -> 1
        17 -> 2
        18 -> 3
        19 -> 4
        20 -> 4
        22 -> 6
        26 -> 2
        27 -> 4
        28 -> 1
        29 -> 2
        30 -> 3
        31 -> 6
        32 -> 1
        33 -> 2
        34 -> 3
        35 -> 6
        36 -> 2
        else -> action
    }

    fun toProtocolDeviceTypesForSend(
        uiDeviceType: Int,
        action: Int,
        showEar: Int,
        hasPerEar: Boolean,
    ): List<Int> = when {
        toProtocolDeviceButton(action) == 6 -> listOf(4)
        showEar == 1 && hasPerEar -> listOf(1, 2)
        else -> listOf(uiDeviceType)
    }

    /** Catalogue call actions 28–37 use the firmware call button and device type 4. */
    fun callKeyFunctions(
        capability: ControlActionCapability,
        uiDeviceType: Int,
        function: Int,
    ): List<KeyFunctionEntry> {
        val action = capability.action
        val protocolButton = toProtocolDeviceButton(action)
        val targets = when {
            protocolButton == 6 -> listOf(4)
            capability.showEar == 1 -> listOf(1, 2)
            else -> listOf(uiDeviceType)
        }
        val button = when {
            protocolButton == 6 -> protocolButton
            capability.button != 0 -> capability.button
            else -> protocolButton
        }
        return targets.map { KeyFunctionEntry(it, button, toProtocolButtonAction(action), function) }
    }

    fun findKeyFunctionEntry(
        entries: List<KeyFunctionEntry>,
        capability: ControlActionCapability,
        uiDeviceType: Int,
    ): KeyFunctionEntry? {
        if (capability.isCallControl) {
            val exact = callKeyFunctions(capability, uiDeviceType, 0).firstOrNull {
                it.deviceType == 4 || it.deviceType == uiDeviceType
            } ?: return null
            val candidates = entries.filter {
                it.deviceButton == exact.deviceButton && it.buttonAction == exact.buttonAction
            }
            return candidates.firstOrNull { it.deviceType == exact.deviceType }
                ?: candidates.firstOrNull {
                    it.deviceType == if (exact.deviceType == 4) uiDeviceType else 4
                }
        }
        if (capability.realmeTarget != null) {
            val target = capability.targets(uiDeviceType, true).single()
            return entries.firstOrNull {
                it.deviceType == target && it.deviceButton == 1 && it.buttonAction == capability.action
            }
        }
        val matches = entries.filter { matchesKeyFunctionEntry(it, uiDeviceType, capability.action) }
        return matches.firstOrNull { it.deviceType == uiDeviceType } ?: matches.firstOrNull()
    }

    fun matchesKeyFunctionEntry(
        entry: KeyFunctionEntry,
        uiDeviceType: Int,
        action: Int,
    ): Boolean {
        val protoButton = toProtocolDeviceButton(action)
        val protoAction = toProtocolButtonAction(action)
        val deviceMatches = if (protoButton == 6) {
            entry.deviceType == 4 || entry.deviceType == uiDeviceType
        } else {
            entry.deviceType == uiDeviceType || entry.deviceType == 4
        }
        return deviceMatches && entry.deviceButton == protoButton && entry.buttonAction == protoAction
    }
}
