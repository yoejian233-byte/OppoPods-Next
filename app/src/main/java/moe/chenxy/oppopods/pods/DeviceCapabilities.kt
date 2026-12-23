package moe.chenxy.oppopods.pods

import android.content.Context
import moe.chenxy.melody.core.session.RfcommMelodyTransport
import java.util.UUID

// Never open two sockets. If Link's serial service or 1107 fails, try the
// original OPO service on the next scheduled attempt.
internal fun DeviceCapabilities.rfcommService(lastFailed: UUID? = null): UUID {
    val legacy = RfcommMelodyTransport.UUID_OPO_PRIMARY
    val serial = RfcommMelodyTransport.UUID_SPP_STANDARD
    val fallback = RfcommMelodyTransport.UUID_OPO_SECONDARY
    val selected = when {
        legacy.toString().equals(rfcommUuid, true) -> legacy
        realmeLinkSupported && serial.toString().equals(rfcommUuid, true) -> serial
        else -> fallback
    }
    return if (selected == lastFailed) fallback else selected
}

data class DeviceCapabilities(
    val adaptiveSupported: Boolean,
    val spatialAudioSupported: Boolean,
    val spatialSoundSwitchSupported: Boolean,
    val ancImplementation: AncImplementation,
    /** 未匹配的旧耳机保留基础降噪、通透、关闭，不推测扩展档位。 */
    val ancSupported: Boolean = true,
    val dualDeviceSupported: Boolean = false,
    val customEqSupported: Boolean = false,
    val eqPresets: List<EqPresetInfo> = emptyList(),
    val customEqFrequencies: List<Int> = emptyList(),
    val customEqMaxPresets: Int = 0,
    val gameModeFeatureId: Int = GameModeFeature.LOW_LATENCY,
    val gameModeSupported: Boolean = false,
    val hiResSupported: Boolean = false,
    val hiResLossless: Boolean = false,
    val spatialHiResMutex: Boolean = false,
    val calibration: CalibrationCapability = CalibrationCapability(),
    val control: ControlCapability = ControlCapability(),
    val tier1: Tier1Capabilities = Tier1Capabilities(),
    val realmeLinkSupported: Boolean = false,
    val rfcommUuid: String? = null,
)

/** 单条耳机手势/按键动作能力定义（来源于官方配置或标准回退） */
@kotlinx.serialization.Serializable
data class ControlActionCapability(
    val action: Int,
    val ear: Int = 2,
    val button: Int = 0,
    val supportMask: Int = 0,
    val showEar: Int = 0,
    val minSelectCount: Int = 1,
    val defaultFunction: Int = 0,
    val isCallControl: Boolean = false,
    val isMusicControl: Boolean = false,
    /** null = ordinary mapping, 0 = selected ear, 1 = neckband, 4 = hold both. */
    val realmeTarget: Int? = null,
) {
    fun matchesRealmeTarget(device: Int): Boolean =
        if (realmeTarget == 0) device in 1..2 else realmeTarget == device

    fun targets(device: Int, perEar: Boolean): List<Int> =
        realmeTarget?.let { listOf(if (it == 0) device else it) }
            ?: Tier1GestureWireMapper.toProtocolDeviceTypesForSend(device, action, showEar, perEar)
}

/** 降噪模式项（记录官方 modeType 与 SPP protocolIndex） */
@kotlinx.serialization.Serializable
data class AncModeCapability(
    val modeType: Int,
    val protocolIndex: Int,
)

/** 耳机按键与手势控制能力 */
@kotlinx.serialization.Serializable
data class ControlCapability(
    val actions: List<ControlActionCapability> = emptyList(),
    val supportPinch: Boolean = false,
    val longPressTypeMask: Int = 0,
    val longPressVolumeSupported: Boolean = false,
    val tapLevelSettingSupported: Boolean = false,
    val ancCycleModes: List<AncModeCapability> = emptyList(),
    val noise: NoiseOptions = NoiseOptions(),
) {
    val supportsCycle: Boolean get() = ancCycleModes.size >= 2 &&
        actions.any { !it.isCallControl && it.action in setOf(4, 11, 20, 27) }
}

/** Model-specific noise options. Depth keys are module UI statuses, values are
 * the actual protocol bit positions, including old flat (non-nested) profiles. */
@kotlinx.serialization.Serializable
data class NoiseOptions(
    val depthBits: Map<Int, Int> = emptyMap(),
    val voicePassthrough: Boolean = false,
    val modeBits: Map<Int, Int> = emptyMap(),
) {
    val depths: List<Int> get() = (5..8).filter { it in depthBits }
    fun allows(mode: Int): Boolean = mode in modeBits || mode in depthBits
    fun wireBit(mode: Int): Int? = depthBits[mode] ?: modeBits[mode]
    fun payload(mode: Int): ByteArray? {
        val bit = wireBit(mode)?.takeIf { it in 0..15 } ?: return null
        val mask = 1 shl bit
        return if (bit < 8) byteArrayOf(1, 1, mask.toByte())
            else byteArrayOf(1, 1, 0, (mask ushr 8).toByte())
    }
    fun statusForBit(bit: Int): Int? = depthBits.entries.firstOrNull { it.value == bit }?.key
        ?: modeBits.entries.firstOrNull { it.value == bit }?.key

    companion object {
        fun fromModes(modes: List<AncModeCapability>, children: Map<Int, List<AncModeCapability>>): NoiseOptions {
            val main = modes.associate { it.modeType to it.protocolIndex }.filterValues { it in 0..15 }
            val depthTypes = mapOf(7 to 5, 3 to 6, 8 to 7, 4 to 8)
            val depths = (children[5].orEmpty().ifEmpty { modes }).mapNotNull { item ->
                val key = depthTypes[item.modeType] ?: return@mapNotNull null
                if (item.protocolIndex !in 0..15) return@mapNotNull null
                key to item.protocolIndex
            }.toMap()
            val voice = children[2].orEmpty().any { it.modeType == 6 && it.protocolIndex == 9 }
            val bits = buildMap {
                main[1]?.let { put(1, it) }
                (main[5] ?: depths[5] ?: depths[8] ?: depths.values.firstOrNull())?.let { put(2, it) }
                main[2]?.let { put(3, it) }
                (main[10] ?: main[6])?.let { put(4, it) }
            }
            return NoiseOptions(depths, voice, bits)
        }
    }
}

/** One `gameSoundList` entry: a sound-effect type and the games it applies to. */
@kotlinx.serialization.Serializable
data class GameSoundGroup(
    val type: Int,
    val packages: List<String> = emptyList(),
)

/** 第一梯队增强功能能力 */
@kotlinx.serialization.Serializable
data class Tier1Capabilities(
    val findDeviceSupported: Boolean = false,
    val personalNoiseSupported: Boolean = false,
    val personalNoiseMinFirmVersion: Int = 0,
    val multiDeviceMinVersions: Map<String, Int> = emptyMap(),
    val wearDetectionSupported: Boolean = false,
    val autoSwitchLinkSupported: Boolean = false,
    val bassEngineSupported: Boolean = false,
    val linkAudio: LinkAudio? = null,
    val promptVolumeSupported: Boolean = false,
    val promptVolumeMin: Int = 1,
    val promptVolumeMax: Int = 10,
    val promptVolumePercent: Boolean = false,
    val controlAutoVolumeSupported: Boolean = false,
    val adaptiveVolumeSupported: Boolean = false,
    val smartCallSupported: Boolean = false,
    val smartCallExplicitDisabled: Boolean = false,
    val aiClearCallSupported: Boolean = false,
    val strongNoiseReductionRealTimeSupported: Boolean = false,
    val vocalEnhanceSupported: Boolean = false,
    // --- advanced management ------------------------------------------------
    val firmwareInfoSupported: Boolean = true,
    /** `gameSoundList` types (0 = off, 3 = shooting/FPS on Enco X3). */
    val gameSoundGroups: List<GameSoundGroup> = emptyList(),
    val cameraShutterSupported: Boolean = false,
    /** `multiDevicesConnect` is on; the device list may be readable. */
    val multiDeviceListSupported: Boolean = false,
    /** The model declares `multiConnectFunctions` or a device-manager action. */
    val multiDeviceControlSupported: Boolean = false,
    val priorityDeviceSupported: Boolean = false,
    val unpairDeviceSupported: Boolean = false,
    val headMotionSupported: Boolean = false,
    val deviceLostRemindSupported: Boolean = false,
    val longPowerSupported: Boolean = false,
    val sleepDetectionSupported: Boolean = false,
    val zenModeSupported: Boolean = false,
    val spineHealthSupported: Boolean = false,
    val tutorialGuideSupported: Boolean = false,
) {
    val gameSoundTypes: List<Int> get() = gameSoundGroups.map { it.type }
}

@kotlinx.serialization.Serializable
data class EqPresetInfo(
    val id: Int,
    val name: String,
    val modeType: Int = -1,
    val summaryId: Int = 0,
    val tag: Int = 0,
    val minFirmware: Int = 0,
)

@kotlinx.serialization.Serializable
data class EqDevicePreset(
    val id: Int,
    val name: String,
    val selected: Boolean = false,
    val minValue: Int = -6,
    val maxValue: Int = 6,
    val frequencies: List<Int> = emptyList(),
    val gains: List<Int> = emptyList(),
)

object EqDefaults {
    const val MAX_NAME_BYTES = 255
    val FREQUENCIES = listOf(62, 250, 1000, 4000, 8000, 16000)
}

fun detectDeviceCapabilities(
    context: Context? = null,
    deviceName: String,
    productId: String? = null,
): DeviceCapabilities {
    val detected = context?.let {
        DeviceModelRegistry.byProductId(it, productId)
            ?: DeviceModelRegistry.byDeviceName(it, deviceName)
    }
    return capabilitiesOf(detected)
}

internal fun capabilitiesOf(detected: ModelCapabilities?): DeviceCapabilities =
    DeviceCapabilities(
        adaptiveSupported = detected?.adaptiveSupported == true,
        spatialAudioSupported = detected?.spatialAudioSupported == true,
        spatialSoundSwitchSupported = detected?.spatialSoundSwitchSupported == true,
        ancImplementation = if (detected?.legacyAnc == true) {
            AncImplementation.COMPATIBLE
        } else {
            AncImplementation.STANDARD
        },
        ancSupported = detected?.ancSupported ?: true,
        dualDeviceSupported = detected?.dualDeviceSupported == true,
        customEqSupported = detected?.customEqSupported == true,
        eqPresets = detected?.eqPresets.orEmpty(),
        customEqFrequencies = detected?.customEqFrequencies.orEmpty(),
        customEqMaxPresets = detected?.customEqMaxPresets ?: 0,
        gameModeFeatureId = detected?.gameModeFeatureId ?: GameModeFeature.LOW_LATENCY,
        gameModeSupported = detected?.gameModeSupported == true,
        hiResSupported = detected?.hiResSupported == true,
        hiResLossless = detected?.hiResLossless == true,
        spatialHiResMutex = detected?.spatialHiResMutex == true,
        calibration = detected?.calibration ?: CalibrationCapability(),
        control = detected?.control ?: ControlCapability(noise = NoiseOptions(modeBits = mapOf(1 to 0, 2 to 1, 3 to 2))),
        rfcommUuid = detected?.rfcommUuid,
        tier1 = detected?.tier1 ?: Tier1Capabilities(),
        realmeLinkSupported = detected?.realmeLinkSupported == true,
    )

/** Only the left and right components contribute to earbud firmware requirements. */
private fun Tier1FeatureState.earbudVersion() = (1..2)
    .mapNotNull { firmwareVersion(it)?.trim()?.toIntOrNull() }.minOrNull()

internal fun Tier1Capabilities.forFirmware(state: Tier1FeatureState): Tier1Capabilities {
    if (personalNoiseMinFirmVersion == 0 && multiDeviceMinVersions.values.none { it > 0 }) return this
    val version = state.earbudVersion()
    fun ready(min: Int) = min <= 0 || (version != null && version >= min)
    fun allows(key: String) = ready(multiDeviceMinVersions[key] ?: 0)
    val list = multiDeviceListSupported && allows("displayPairedDevice")
    val manage = list && multiDeviceControlSupported && allows("connectDisconnectDevice")
    return copy(
        personalNoiseSupported = personalNoiseSupported && ready(personalNoiseMinFirmVersion),
        multiDeviceListSupported = list,
        multiDeviceControlSupported = manage,
        priorityDeviceSupported = manage && priorityDeviceSupported && allows("setPriorityDevice"),
        unpairDeviceSupported = manage && unpairDeviceSupported && allows("unpairDevice"),
    )
}

internal fun DeviceCapabilities.forFirmware(state: Tier1FeatureState): DeviceCapabilities {
    val filtered = tier1.forFirmware(state)
    val presets = if (eqPresets.none { it.minFirmware > 0 }) eqPresets else {
        val version = state.earbudVersion() ?: 0
        eqPresets.filter { it.minFirmware <= version }
    }
    val fit = if (tier1.linkAudio == LinkAudio.ANC_NECK) {
        calibration.copy(fitDetection = state.linkFitDeclared)
    } else calibration
    return if (tier1 === filtered && presets === eqPresets && fit == calibration) this
        else copy(tier1 = filtered, eqPresets = presets, calibration = fit)
}

internal fun DeviceCapabilities.allowsSpatial(mode: Int) =
    mode in 0..2 && (spatialAudioSupported || (spatialSoundSwitchSupported && mode != 2))
