package moe.chenxy.melody.core.catalog

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 欢律官方耳机白名单完整文档模型（对应 `heymelody_app_whitelist.json`）。
 */
@Serializable
data class WhitelistDocument(
    val versionCode: Long = 0L,
    val mail: String = "",
    val compatCaseNumSite: String = "",
    val txMusicCollectUrl: String = "",
    val compatAppMarket: Map<String, String> = emptyMap(),
    val heyTranslationLanguage: Map<String, List<String>> = emptyMap(),
    val whiteList: List<WhitelistDeviceConfig> = emptyList(),
    val compatWhiteList: List<WhitelistDeviceConfig> = emptyList(),
) {
    /** 合并 `whiteList` 与 `compatWhiteList` 的全部设备配置（优先 `whiteList`）。 */
    fun allDevices(): List<WhitelistDeviceConfig> =
        if (whiteList.isEmpty()) compatWhiteList else whiteList + compatWhiteList
}

/**
 * 单个耳机型号的白名单配置条目。
 */
@Serializable
data class WhitelistDeviceConfig(
    val id: String,
    val name: String = "",
    val children: List<WhitelistDeviceAlias> = emptyList(),
    val brand: String = "",
    val type: String = "",
    val supportSpp: Boolean = true,
    val uuid: String = "",
    val defaultColor: Int = 0,
    val rssi: WhitelistRssiConfig? = null,
    val minVersion: Long = 0L,
    val podsVersion: Long = 0L,
    val opsPodsVersion: Long = 0L,
    val heyMelodyVersion: Long = 0L,
    val function: WhitelistFunction = WhitelistFunction(),
) {
    /** 是否支持降噪/通透模式（开放式耳夹如 Enco Clip2 无 `noiseReductionMode`）。 */
    val supportsNoiseControl: Boolean
        get() = function.noiseReductionMode.isNotEmpty()

    /** 返回主名称与全部 `children` 别名的去重列表。 */
    fun allNames(): List<String> = buildList {
        if (name.isNotBlank()) add(name)
        children.forEach { alias ->
            if (alias.name.isNotBlank() && alias.name !in this) {
                add(alias.name)
            }
        }
    }
}

@Serializable
data class WhitelistDeviceAlias(
    val name: String = "",
)

@Serializable
data class WhitelistRssiConfig(
    val firstRssi: Int = 0,
    val secondRssi: Int = 0,
    val leftOffset: Int = 0,
    val rightOffset: Int = 0,
    val flattenOffset: Int = 0,
)

/**
 * 耳机功能能力矩阵配置（完整映射官方白名单 `function` 节点）。
 */
@Serializable
data class WhitelistFunction(
    val aiClearCall: Int = 0,
    val autoFirmwareUpdate: Int = 0,
    val bassEngineSupport: Int = 0,
    val batteryInfo: Int = 0,
    val callControl: List<WhitelistControlEntry> = emptyList(),
    val carouselDress: Int = 0,
    val cleanGuide: Int = 0,
    val collectLogs: Int = 0,
    val control: List<WhitelistControlEntry> = emptyList(),
    val controlAutoVolumeSupport: Int = 0,
    val controlGuideSupport: Int = 0,
    val controlList: List<WhitelistControlListGroup> = emptyList(),
    val customDress: Int = 0,
    val customEqFrequency: List<Int> = emptyList(),
    val customEqMax: Int = 0,
    val customEqUiVersion: Int = 0,
    val customEqualizer: Int = 0,
    val deviceLostRemind: Int = 0,
    val dialogTags: List<Int> = emptyList(),
    val dolbyMark: Int = 0,
    val earScan: Int = 0,
    val earphoneIdentity: Int = 0,
    val equalizer: Int = 0,
    val equalizerMode: List<WhitelistEqMode> = emptyList(),
    val equalizerModeByVersion: List<WhitelistEqMode> = emptyList(),
    val equalizerModeCompat: List<WhitelistEqMode> = emptyList(),
    val fastDiscovery: Int = 0,
    val feedback: Int = 0,
    val findDevice: Int = 0,
    val firmwareCheckCommandId: Int = 0,
    val firmwareDiscovery: Int = 0,
    val firmwareFileCheckFlags: Int = 0,
    val firmwareTrack: Int = 0,
    val fitDetection: Int = 0,
    val functionIntroductionGuide: Int = 0,
    val gameMode: Int = 0,
    val gameModeList: List<WhitelistGameModeItem> = emptyList(),
    val gameSoundList: List<WhitelistGameSoundGroup> = emptyList(),
    val gameSoundMutexes: List<Int> = emptyList(),
    val gmnVoiceAssist: Int = 0,
    val headMotion: Int = 0,
    val headSetSoundRecord: Int = 0,
    val headsetFeedback: Int = 0,
    val hearingEnhancement: Int = 0,
    val hearingEnhancementNew: Int = 0,
    val hearingJudgeDb: Int = 0,
    val heyFindDevice: Int = 0,
    val heyTranslate: Int = 0,
    val heyTranslateUuid: String = "",
    val hideFromUIList: Int = 0,
    val highAudio: Int = 0,
    val highToneQuality: Int = 0,
    val holdInBoxPairing: Int = 0,
    val inBoxStatus: Int = 0,
    val incomingCallControl: Int = 0,
    val introductionGuideList: List<Int> = emptyList(),
    val longPowerMode: Int = 0,
    val longPressType: Int = 0,
    val longPressVolume: Int = 0,
    val minOtaBattery: Int = 0,
    val multiConnectFunctions: List<WhitelistMultiConnectFunction> = emptyList(),
    val multiDevicesConnect: Int = 0,
    val musicControl: List<WhitelistControlEntry> = emptyList(),
    val mutexFunctions: List<String> = emptyList(),
    val newFunctionGuide: Int = 0,
    val noiseReductionMode: List<WhitelistAncMode> = emptyList(),
    val noiseReductionUIVersion: Int = 0,
    val openBoxPairing: Int = 0,
    val opsReduction: Int = 0,
    val pairingInBoxCount: Int = 0,
    val pairingModeTip: Int = 0,
    val personalNoise: Int = 0,
    val personalNoiseCompat: WhitelistPersonalNoiseCompat? = null,
    val promptVolume: Int = 0,
    val promptVolumePercent: Int = 0,
    val promptVolumeRange: WhitelistPromptVolumeRange? = null,
    val related: Int = 0,
    val sendHostCapabilities: Int = 0,
    val shareCustomEq: Int = 0,
    val sleepDetection: Int = 0,
    val smartCall: Int = 0,
    val spatialDescriptionType: Int = 0,
    val spatialHiResMutex: Int = 0,
    val spatialTypes: List<Int> = emptyList(),
    val speechPerception: Int = 0,
    val spineHealth: Int = 0,
    val strongNoiseReductionRealTime: Int = 0,
    val support3DModel: Int = 0,
    val supportPinch: Int = 0,
    val swiftPair: Int = 0,
    val tapLevelSetting: Int = 0,
    val tutorialGuide: Int = 0,
    val upgradeMtu: Int = 0,
    val utcTimeZone: Int = 0,
    val vocalEnhance: Int = 0,
    val voiceCommand: Int = 0,
    val voiceCommandItems: List<Int> = emptyList(),
    val wearDetection: Int = 0,
    val wearingVideoTutorial: Int = 0,
    val whiteNoise: Int = 0,
    val zenMode: Int = 0,
)

@Serializable
data class WhitelistControlEntry(
    val action: Int = 0,
    val button: Int = 0,
    val ear: Int = 2,
    val showEar: Int = 0,
    val support: Int = 0,
    val defaultFunction: Int = 0,
    val minSelectCount: Int = 1,
    val entryStrModify: List<WhitelistControlEntryStrModify> = emptyList(),
)

@Serializable
data class WhitelistControlEntryStrModify(
    val targetFunction: Int = 0,
    val categoryVersion: Int = 0,
    val summaryVersion: Int = 0,
    val titleVersion: Int = 0,
)

@Serializable
data class WhitelistControlListGroup(
    val version: Int = 0,
    val control: List<WhitelistControlEntry> = emptyList(),
)

@Serializable
data class WhitelistEqMode(
    val protocolIndex: Int = 0,
    val modeType: Int = 0,
    val summaryId: Int = 0,
    val tag: Int = 0,
    val order: Int = 0,
    val minFirmVersion: Int = 0,
    val minAppVersion: Long = 0L,
)

@Serializable
data class WhitelistAncMode(
    val protocolIndex: Int = 0,
    val modeType: Int = 0,
    val decideByEarDevice: Boolean = false,
    val intellectNoiseReductionSummary: Int = 0,
    val weakNoiseReductionSummary: Int = 0,
    val childrenMode: List<WhitelistAncMode> = emptyList(),
)

@Serializable
data class WhitelistMultiConnectFunction(
    val functionType: String = "",
    val minFirmVersion: Int = 0,
)

@Serializable
data class WhitelistGameSoundGroup(
    val type: Int = 0,
    val packageName: String = "",
    val packageNameList: List<String> = emptyList(),
)

@Serializable
data class WhitelistGameModeItem(
    val gameMode: Int = 0,
    val version: Int = 0,
)

@Serializable
data class WhitelistPromptVolumeRange(
    val min: Int = 1,
    val max: Int = 10,
)

@Serializable
data class WhitelistPersonalNoiseCompat(
    val minFirmVersion: Int = 0,
    val personalNoise: Int = 0,
)
