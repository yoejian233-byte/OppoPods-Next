package moe.chenxy.melody.core.session

import moe.chenxy.melody.core.protocol.BatteryEntry
import moe.chenxy.melody.core.protocol.MultiConnectEntry
import moe.chenxy.melody.core.protocol.OpoFeatureId
import moe.chenxy.melody.core.protocol.OpoV1Framer
import moe.chenxy.melody.core.protocol.PriorityDeviceResult
import moe.chenxy.melody.core.protocol.ProtocolBitmap
import moe.chenxy.melody.core.protocol.WearEntry

/** 固件版本条目（来自 `0x8105`）。 */
data class FirmwareVersionEntry(
    val component: Int,
    val versionType: Int,
    val version: String,
)

/**
 * 按 MAC 严格隔离的单设备不可变状态快照。
 */
data class MelodyDeviceState(
    val address: String,
    val deviceName: String = "",
    val productId: String? = null,
    val colorId: Int? = null,
    val mtu: Int = OpoV1Framer.DEFAULT_MTU,
    val connected: Boolean = false,
    val supportedCommands: Set<Int> = ProtocolBitmap.BASE_ALWAYS_SUPPORTED,
    val featureSwitches: Map<Int, Boolean> = emptyMap(),
    val highAudioCodec: Int? = null,
    val supportedCodecMask: Int? = null,
    val multiConnectDevices: List<MultiConnectEntry> = emptyList(),
    val priorityDevice: PriorityDeviceResult? = null,
    val firmwareVersions: List<FirmwareVersionEntry> = emptyList(),
    val batteryEntries: List<BatteryEntry> = emptyList(),
    val wearEntries: List<WearEntry> = emptyList(),
    val lastUpdatedAt: Long = System.currentTimeMillis(),
) {
    /** Hi-Res 开关当前状态（来自 `0x010D` / `0x0503` feature `0x18`）。 */
    val hiResEnabled: Boolean?
        get() = featureSwitches[OpoFeatureId.HI_RES]

    /** 低延迟开关当前状态（feature `0x06`）。 */
    val lowLatencyEnabled: Boolean?
        get() = featureSwitches[OpoFeatureId.LOW_LATENCY]

    /** 双设备连接开关当前状态（feature `0x11`）。 */
    val dualDeviceEnabled: Boolean?
        get() = featureSwitches[OpoFeatureId.DUAL_DEVICE_CONNECTION]

    /** 空间音效基础开关状态（feature `0x1B`）。 */
    val spatialSoundSwitchEnabled: Boolean?
        get() = featureSwitches[OpoFeatureId.SPATIAL_SOUND_SWITCH]
}
