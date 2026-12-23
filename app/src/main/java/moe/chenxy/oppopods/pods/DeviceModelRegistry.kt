package moe.chenxy.oppopods.pods

import android.content.Context
import moe.chenxy.melody.core.catalog.WhitelistAncMode
import moe.chenxy.melody.core.catalog.WhitelistCatalog
import moe.chenxy.melody.core.catalog.WhitelistControlEntry
import moe.chenxy.melody.core.catalog.WhitelistDeviceConfig
import moe.chenxy.melody.core.catalog.WhitelistFunction
import moe.chenxy.oppopods.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** 官方配色目录条目（由 official_color_catalog.json 解析）。 */
internal data class ColorCatalogEntry(
    val productId: String,
    val defaultColor: Int,
    val availableColors: List<Int>,
    val fetch14Colors: List<Int>,
)

/** Loads the bundled official model table and resolves models without substring matching. */
object DeviceModelRegistry {
    private const val ASSET_NAME = "device_models.json"
    private const val COLOR_CATALOG_ASSET_NAME = "official_color_catalog.json"
    private const val EQ_MODE_NAMES_ASSET_NAME = "eq_mode_names.json"
    private const val EQ_MODE_NAMES_EN_ASSET_NAME = "eq_mode_names.en.json"

    // 保留部分机型人工指定的默认配色覆盖
    private val COLOR_OVERRIDES = mapOf(
        "067410" to 3,
        "06C010" to 3,
        "06E010" to 3,
    )

    @Volatile
    private var entries: List<JSONObject> = emptyList()

    @Volatile
    private var byId: Map<String, JSONObject> = emptyMap()

    @Volatile
    private var sppNames: Set<String> = emptySet()

    internal fun isListedEarphone(context: Context?, name: String?): Boolean {
        if (name.isNullOrBlank()) return false
        if (entries.isEmpty() && context != null) ensureLoaded(context)
        return normalize(name) in sppNames
    }

    internal fun indexedNames(models: Collection<JSONObject>): Set<String> = buildSet {
        for (entry in models) {
            if (!entry.optBoolean("supportSpp", false)) continue
            normalize(entry.optString("name")).takeIf { it.isNotEmpty() }?.let { add(it) }
            val aliases = entry.optJSONArray("children") ?: continue
            for (index in 0 until aliases.length()) {
                val alias = aliases.optJSONObject(index)?.optString("name") ?: continue
                normalize(alias).takeIf { it.isNotEmpty() }?.let { add(it) }
            }
        }
    }

    @Volatile
    private var eqModeNames: Map<Int, String> = emptyMap()

    @Volatile
    private var whitelistCatalog: WhitelistCatalog? = null

    @Volatile
    private var colorCatalog: Map<String, ColorCatalogEntry> = emptyMap()

    // Data is read through the installed package context, not the resident module's class loader.
    @Synchronized
    internal fun invalidateCatalogs() {
        entries = emptyList()
        byId = emptyMap()
        sppNames = emptySet()
        eqModeNames = emptyMap()
        whitelistCatalog = null
        colorCatalog = emptyMap()
    }

    @Synchronized
    fun ensureLoaded(context: Context) {
        val ownContext = if (context.packageName == BuildConfig.APPLICATION_ID) {
            context
        } else {
            runCatching {
                context.createPackageContext(
                    BuildConfig.APPLICATION_ID,
                    Context.CONTEXT_IGNORE_SECURITY,
                )
            }.getOrDefault(context)
        }
        if (colorCatalog.isEmpty()) {
            loadColorCatalogFromContext(ownContext, context)
        }
        if (entries.isNotEmpty() || whitelistCatalog != null) return
        eqModeNames = loadEqModeNames(ownContext)
        val list = runCatching {
            val text = ownContext.assets.open(ASSET_NAME).use {
                it.readBytes().toString(Charsets.UTF_8)
            }
            val array = JSONObject(text).optJSONArray("whiteList") ?: JSONArray()
            (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        }.getOrDefault(emptyList())
        sppNames = indexedNames(list)
        byId = buildMap {
            for (entry in list) {
                val id = entry.optString("id").uppercase().takeIf { it.isNotBlank() } ?: continue
                val existing = get(id)
                if (existing != null && existing.has("function") && !entry.has("function")) continue
                put(id, entry)
            }
        }
        // 集成 :melody-core 官方白名单目录作为权威补充/合并源
        whitelistCatalog = runCatching { WhitelistCatalog.fromContext(ownContext) }.getOrNull()
            ?: runCatching { WhitelistCatalog.fromContext(context) }.getOrNull()
        entries = list
    }

    /** 刷新白名单目录缓存（例如云端白名单更新后调用）。 */
    @Synchronized
    fun refreshWhitelistCatalog(context: Context) {
        val ownContext = if (context.packageName == BuildConfig.APPLICATION_ID) {
            context
        } else {
            runCatching {
                context.createPackageContext(
                    BuildConfig.APPLICATION_ID,
                    Context.CONTEXT_IGNORE_SECURITY,
                )
            }.getOrDefault(context)
        }
        whitelistCatalog = runCatching { WhitelistCatalog.fromContext(ownContext) }.getOrNull()
            ?: runCatching { WhitelistCatalog.fromContext(context) }.getOrNull()
    }

    /** 返回当前已加载的官方白名单目录（若尚未加载则先尝试加载）。 */
    fun whitelistCatalog(context: Context): WhitelistCatalog? {
        ensureLoaded(context)
        return whitelistCatalog
    }

    fun byProductId(context: Context, productId: String?): ModelCapabilities? {
        ensureLoaded(context)
        val id = productId?.trim()
            ?.removePrefix("0x")
            ?.removePrefix("0X")
            ?.uppercase()
            ?.takeIf { it.isNotBlank() } ?: return null
        val localCaps = byId[id]?.let(::parse)
        val catalogCaps = whitelistCatalog?.findByProductId(id)?.let {
            parseWhitelistConfig(it, eqModeNames)
        }
        return mergeCapabilities(localCaps, catalogCaps)
    }

    fun byDeviceName(context: Context, deviceName: String?): ModelCapabilities? {
        ensureLoaded(context)
        val localCaps = findByName(entries, deviceName)?.let(::parse)
        val catalogConfig = findWhitelistByName(whitelistCatalog, deviceName)
        val catalogCaps = catalogConfig?.let { parseWhitelistConfig(it, eqModeNames) }
        return mergeCapabilities(localCaps, catalogCaps)
    }

    private fun findWhitelistByName(catalog: WhitelistCatalog?, deviceName: String?): WhitelistDeviceConfig? {
        if (catalog == null) return null
        catalog.findByName(deviceName)?.let { return it }
        val target = normalize(deviceName.orEmpty())
        if (target.isEmpty()) return null
        var aliasMatch: WhitelistDeviceConfig? = null
        for (item in catalog.devices) {
            if (normalize(item.name) == target) return item
            if (aliasMatch == null && item.children.any { normalize(it.name) == target }) {
                aliasMatch = item
            }
        }
        return aliasMatch
    }

    /** 将 :melody-core 的 [WhitelistDeviceConfig] 转换为 [ModelCapabilities]。 */
    internal fun parseWhitelistConfig(
        config: WhitelistDeviceConfig,
        eqNames: Map<Int, String> = eqModeNames,
    ): ModelCapabilities {
        val fn = config.function
        val spatialTypes = fn.spatialTypes.distinct()
        val ancModes = fn.noiseReductionMode
        val hasGameSound = fn.gameSoundList.any { it.type != 0 }
        val control = parseWhitelistControl(fn)
        val hasChildrenAnc = ancModes.any { it.childrenMode.isNotEmpty() }
        val legacyAnc = !hasChildrenAnc && ancModes.any { it.modeType == 5 && it.protocolIndex == 0 }
        val adaptiveSupported = ancModes.any { it.modeType == 6 || it.modeType == 10 }
        val gameModeSupported = when {
            fn.gameMode >= 1 -> true
            fn.gameModeList.isNotEmpty() -> true
            hasGameSound -> true
            else -> config.supportSpp && control.actions.any {
                (it.supportMask and GestureFunctionCodec.BIT_GAME_MODE) != 0
            }
        }
        return ModelCapabilities(
            modelId = config.id,
            rfcommUuid = config.uuid.takeIf { config.supportSpp && it.isNotBlank() },
            modelName = config.name,
            adaptiveSupported = adaptiveSupported,
            spatialAudioSupported = spatialTypes.contains(SpatialAudioMode.HEAD_TRACKING),
            spatialSoundSwitchSupported = spatialTypes.isNotEmpty() &&
                !spatialTypes.contains(SpatialAudioMode.HEAD_TRACKING),
            legacyAnc = legacyAnc,
            dualDeviceSupported = fn.multiDevicesConnect >= 1 || fn.multiConnectFunctions.isNotEmpty(),
            customEqSupported = fn.customEqualizer >= 1,
            eqPresets = parseWhitelistEqPresets(fn, eqNames),
            customEqFrequencies = fn.customEqFrequency.filter { it > 0 },
            customEqMaxPresets = fn.customEqMax.coerceAtLeast(0),
            gameModeFeatureId = if (hasGameSound) GameModeFeature.MAIN else GameModeFeature.LOW_LATENCY,
            gameModeSupported = gameModeSupported,
            calibration = CalibrationCapability(
                fitDetection = fn.fitDetection >= 1,
                hearingEnhancement = fn.hearingEnhancement >= 1 || fn.hearingEnhancementNew >= 1,
                earScan = fn.earScan >= 1,
            ),
            hiResSupported = fn.highToneQuality >= 1 || fn.highAudio >= 1,
            hiResLossless = fn.highToneQuality == 2,
            spatialHiResMutex = fn.spatialHiResMutex >= 1,
            control = control,
            tier1 = parseWhitelistTier1(fn),
            ancSupported = config.supportsNoiseControl,
            defaultColor = if (config.defaultColor > 0) config.defaultColor else defaultColorForModel(config.id),
        )
    }

    private fun parseWhitelistControl(fn: WhitelistFunction): ControlCapability {
        val mainControls = fn.control.takeIf { it.isNotEmpty() }
            ?: fn.controlList
                .filter { it.control.isNotEmpty() }
                .maxByOrNull { it.version }
                ?.control
                .orEmpty()
        val actions = buildList {
            appendWhitelistControlActions(this, mainControls, isCall = false, isMusic = false)
            appendWhitelistControlActions(this, fn.callControl, isCall = true, isMusic = false)
            appendWhitelistControlActions(this, fn.musicControl, isCall = false, isMusic = true)
        }
        val cycleModes = buildList {
            val seen = HashSet<Int>()
            for (mode: WhitelistAncMode in fn.noiseReductionMode) {
                if (mode.modeType >= 0 && mode.protocolIndex >= 0 && seen.add(mode.protocolIndex)) {
                    add(AncModeCapability(modeType = mode.modeType, protocolIndex = mode.protocolIndex))
                }
            }
        }
        return ControlCapability(
            actions = actions,
            supportPinch = fn.supportPinch >= 1,
            longPressTypeMask = fn.longPressType.coerceAtLeast(0),
            longPressVolumeSupported = fn.longPressVolume >= 1,
            tapLevelSettingSupported = fn.tapLevelSetting >= 1,
            ancCycleModes = cycleModes,
            noise = NoiseOptions.fromModes(cycleModes, fn.noiseReductionMode.associate { parent ->
                parent.modeType to parent.childrenMode.map { AncModeCapability(it.modeType, it.protocolIndex) }
            }),
        )
    }

    private fun appendWhitelistControlActions(
        target: MutableList<ControlActionCapability>,
        entries: List<WhitelistControlEntry>,
        isCall: Boolean,
        isMusic: Boolean,
    ) {
        for (entry in entries) {
            if (entry.action <= 0) continue
            target.add(
                ControlActionCapability(
                    action = entry.action,
                    ear = entry.ear,
                    button = entry.button,
                    supportMask = entry.support,
                    showEar = entry.showEar,
                    minSelectCount = entry.minSelectCount.coerceAtLeast(1),
                    defaultFunction = entry.defaultFunction,
                    isCallControl = isCall,
                    isMusicControl = isMusic,
                ),
            )
        }
    }

    private fun parseWhitelistEqPresets(
        fn: WhitelistFunction,
        eqNames: Map<Int, String>,
    ): List<EqPresetInfo> {
        val result = LinkedHashMap<Int, EqPresetInfo>()
        listOf(fn.equalizerMode, fn.equalizerModeCompat, fn.equalizerModeByVersion).forEach { list ->
            for (mode in list) {
                val id = mode.protocolIndex
                if (id < 0 || result.containsKey(id)) continue
                result[id] = EqPresetInfo(
                    id = id,
                    name = eqNames[mode.modeType] ?: "M$id",
                    modeType = mode.modeType,
                    summaryId = mode.summaryId,
                    tag = mode.tag,
                    minFirmware = mode.minFirmVersion,
                )
            }
        }
        return result.values.sortedBy { it.id }
    }

    private fun parseWhitelistTier1(fn: WhitelistFunction): Tier1Capabilities {
        val minPrompt = fn.promptVolumeRange?.min?.takeIf { it >= 1 } ?: 1
        val maxPrompt = fn.promptVolumeRange?.max?.takeIf { it >= minPrompt } ?: 10
        val gameSoundGroups = fn.gameSoundList.map {
            GameSoundGroup(
                type = it.type,
                packages = it.packageNameList.filter { pkg -> pkg.isNotBlank() },
            )
        }
        return Tier1Capabilities(
            findDeviceSupported = fn.findDevice >= 1 || fn.heyFindDevice >= 1,
            personalNoiseSupported = fn.personalNoise >= 1 || (fn.personalNoiseCompat?.personalNoise ?: 0) >= 1,
            personalNoiseMinFirmVersion = (fn.personalNoiseCompat?.minFirmVersion ?: 0).coerceAtLeast(0),
            multiDeviceMinVersions = fn.multiConnectFunctions.associate { it.functionType to it.minFirmVersion },
            wearDetectionSupported = fn.wearDetection >= 1,
            bassEngineSupported = fn.bassEngineSupport >= 1,
            promptVolumeSupported = fn.promptVolume >= 1,
            promptVolumeMin = minPrompt,
            promptVolumeMax = maxPrompt,
            promptVolumePercent = fn.promptVolumePercent >= 1,
            controlAutoVolumeSupported = fn.controlAutoVolumeSupport >= 1,
            smartCallSupported = fn.smartCall >= 1,
            aiClearCallSupported = fn.aiClearCall >= 1,
            strongNoiseReductionRealTimeSupported = fn.strongNoiseReductionRealTime >= 1,
            vocalEnhanceSupported = fn.vocalEnhance >= 1,
            gameSoundGroups = gameSoundGroups,
            multiDeviceListSupported = fn.multiDevicesConnect >= 1 || fn.multiConnectFunctions.isNotEmpty(),
            multiDeviceControlSupported = fn.multiConnectFunctions.any { it.functionType == "connectDisconnectDevice" },
            priorityDeviceSupported = fn.multiConnectFunctions.any { it.functionType == "setPriorityDevice" },
            unpairDeviceSupported = fn.multiConnectFunctions.any { it.functionType == "unpairDevice" },
            headMotionSupported = fn.headMotion >= 1,
            deviceLostRemindSupported = fn.deviceLostRemind >= 1,
            longPowerSupported = fn.longPowerMode >= 1,
            sleepDetectionSupported = fn.sleepDetection >= 1,
            zenModeSupported = fn.zenMode >= 1,
            spineHealthSupported = fn.spineHealth >= 1,
            tutorialGuideSupported = fn.tutorialGuide >= 1,
        )
    }

    /** 合并本地 device_models.json 与 :melody-core 官方白名单能力（官方白名单优先，补充本地扩展字段）。 */
    internal fun mergeCapabilities(
        local: ModelCapabilities?,
        official: ModelCapabilities?,
    ): ModelCapabilities? {
        if (local == null) return official
        if (official == null) return local
        val mergedControl = ControlCapability(
            actions = official.control.actions.ifEmpty { local.control.actions },
            supportPinch = official.control.supportPinch || local.control.supportPinch,
            longPressTypeMask = if (official.control.longPressTypeMask != 0) official.control.longPressTypeMask else local.control.longPressTypeMask,
            longPressVolumeSupported = official.control.longPressVolumeSupported || local.control.longPressVolumeSupported,
            tapLevelSettingSupported = official.control.tapLevelSettingSupported || local.control.tapLevelSettingSupported,
            ancCycleModes = if (official.ancSupported && local.ancSupported) official.control.ancCycleModes else emptyList(),
            noise = if (official.ancSupported && local.ancSupported) official.control.noise else NoiseOptions(),
        )
        val mergedTier1 = official.tier1.copy(
            autoSwitchLinkSupported = official.tier1.autoSwitchLinkSupported || local.tier1.autoSwitchLinkSupported,
            adaptiveVolumeSupported = official.tier1.adaptiveVolumeSupported || local.tier1.adaptiveVolumeSupported,
            cameraShutterSupported = official.tier1.cameraShutterSupported || local.tier1.cameraShutterSupported,
            smartCallExplicitDisabled = official.tier1.smartCallExplicitDisabled || local.tier1.smartCallExplicitDisabled,
            gameSoundGroups = official.tier1.gameSoundGroups.ifEmpty { local.tier1.gameSoundGroups },
        )
        return official.copy(
            modelName = official.modelName.ifBlank { local.modelName },
            realmeLinkSupported = local.realmeLinkSupported,
            rfcommUuid = official.rfcommUuid ?: local.rfcommUuid,
            adaptiveSupported = mergedControl.noise.allows(4),
            spatialAudioSupported = official.spatialAudioSupported || local.spatialAudioSupported,
            spatialSoundSwitchSupported = !official.spatialAudioSupported && !local.spatialAudioSupported &&
                (official.spatialSoundSwitchSupported || local.spatialSoundSwitchSupported),
            ancSupported = official.ancSupported && local.ancSupported,
            dualDeviceSupported = official.dualDeviceSupported || local.dualDeviceSupported,
            customEqSupported = official.customEqSupported || local.customEqSupported,
            eqPresets = official.eqPresets.ifEmpty { local.eqPresets },
            customEqFrequencies = official.customEqFrequencies.ifEmpty { local.customEqFrequencies },
            customEqMaxPresets = maxOf(official.customEqMaxPresets, local.customEqMaxPresets),
            gameModeSupported = official.gameModeSupported || local.gameModeSupported,
            calibration = CalibrationCapability(
                fitDetection = official.calibration.fitDetection || local.calibration.fitDetection,
                hearingEnhancement = official.calibration.hearingEnhancement || local.calibration.hearingEnhancement,
                earScan = official.calibration.earScan || local.calibration.earScan,
            ),
            hiResSupported = official.hiResSupported || local.hiResSupported,
            hiResLossless = official.hiResLossless || local.hiResLossless,
            spatialHiResMutex = official.spatialHiResMutex || local.spatialHiResMutex,
            control = mergedControl,
            tier1 = mergedTier1,
            defaultColor = if (official.defaultColor > 1) official.defaultColor else local.defaultColor,
        )
    }

    internal fun findByName(entries: List<JSONObject>, deviceName: String?): JSONObject? {
        val target = normalize(deviceName.orEmpty())
        if (target.isEmpty()) return null
        var primaryMatch: JSONObject? = null
        var aliasMatch: JSONObject? = null
        for (entry in entries) {
            if (normalize(entry.optString("name")) == target) {
                if (entry.has("function")) return entry
                if (primaryMatch == null) primaryMatch = entry
            } else if (aliasMatch?.has("function") != true && hasAlias(entry, target)) {
                if (aliasMatch == null || entry.has("function")) aliasMatch = entry
            }
        }
        return primaryMatch ?: aliasMatch
    }

    private fun hasAlias(entry: JSONObject, target: String): Boolean {
        val aliases = entry.optJSONArray("children") ?: return false
        return (0 until aliases.length()).any { index ->
            val alias = aliases.optJSONObject(index)?.optString("name").orEmpty()
            normalize(alias) == target
        }
    }

    internal fun parse(entry: JSONObject): ModelCapabilities {
        val modelId = entry.optString("id")
        val function = entry.optJSONObject("function")
        val supportSpp = entry.optBoolean("supportSpp", false)
        val spatialTypes = function?.optJSONArray("spatialTypes")?.let { array ->
            (0 until array.length()).map { array.optInt(it) }.distinct()
        }.orEmpty()
        val ancModes = function?.optJSONArray("noiseReductionMode")
        val gameSoundList = function?.optJSONArray("gameSoundList")
        val hasGameSound = gameSoundList != null && (0 until gameSoundList.length()).any {
            (gameSoundList.optJSONObject(it)?.optInt("type") ?: 0) != 0
        }
        val control = parseControlCapability(function, ancModes)
        return ModelCapabilities(
            modelId = modelId,
            rfcommUuid = entry.optString("uuid").takeIf { supportSpp && it.isNotBlank() },
            modelName = entry.optString("name"),
            // HeyMelody delegates this item to realme Link. It does not grant local controls.
            realmeLinkSupported = supportSpp && entry.optString("brand").equals("realme", true) &&
                flagOn(function, "rlmMoreFunction"),
            adaptiveSupported = hasTopLevelAncMode(ancModes, 6, 10),
            spatialAudioSupported = spatialTypes.contains(SpatialAudioMode.HEAD_TRACKING),
            spatialSoundSwitchSupported = spatialTypes.isNotEmpty() &&
                !spatialTypes.contains(SpatialAudioMode.HEAD_TRACKING),
            legacyAnc = isLegacyAnc(ancModes),
            ancSupported = (ancModes?.length() ?: 0) > 0,
            dualDeviceSupported = flagOn(function, "multiDevicesConnect") ||
                (function?.optJSONArray("multiConnectFunctions")?.length() ?: 0) > 0,
            customEqSupported = flagOn(function, "customEqualizer"),
            calibration = CalibrationCapability(
                fitDetection = flagOn(function, "fitDetection"),
                hearingEnhancement = flagOn(function, "hearingEnhancement") ||
                    flagOn(function, "hearingEnhancementNew"),
                earScan = flagOn(function, "earScan"),
            ),
            eqPresets = parseEqPresets(function),
            customEqFrequencies = function?.optJSONArray("customEqFrequency")?.let { array ->
                (0 until array.length()).mapNotNull { array.optInt(it, 0).takeIf { value -> value > 0 } }
            }.orEmpty(),
            customEqMaxPresets = function?.optInt("customEqMax", 0)?.coerceAtLeast(0) ?: 0,
            gameModeFeatureId = if (hasGameSound) GameModeFeature.MAIN else GameModeFeature.LOW_LATENCY,
            gameModeSupported = gameModeSupported(function, supportSpp, control, hasGameSound),
            // highToneQuality: 1 = Hi-Res, 2 = Hi-Res lossless (V2); highAudio is the older flag.
            hiResSupported = flagOn(function, "highToneQuality") || flagOn(function, "highAudio"),
            hiResLossless = (function?.optInt("highToneQuality", 0) ?: 0) == 2,
            spatialHiResMutex = flagOn(function, "spatialHiResMutex"),
            control = control,
            tier1 = parseTier1Capabilities(function),
            defaultColor = entry.optInt("defaultColor", defaultColorForModel(modelId)),
        ).let(RealmeLinkProfiles::apply)
    }

    private fun parseControlCapability(function: JSONObject?, ancModes: JSONArray?): ControlCapability {
        if (function == null) return ControlCapability()
        val actions = mutableListOf<ControlActionCapability>()
        val mainControls = function.optJSONArray("control")?.takeIf { it.length() > 0 }
            ?: run {
                val list = function.optJSONArray("controlList")
                var bestVersion = Int.MIN_VALUE
                var bestArray: JSONArray? = null
                if (list != null) {
                    for (i in 0 until list.length()) {
                        val obj = list.optJSONObject(i) ?: continue
                        val ver = obj.optInt("version", 0)
                        val arr = obj.optJSONArray("control")
                        if (arr != null && arr.length() > 0 && ver >= bestVersion) {
                            bestVersion = ver
                            bestArray = arr
                        }
                    }
                }
                bestArray
            }
        appendControlActions(actions, mainControls, isCall = false, isMusic = false)
        appendControlActions(actions, function.optJSONArray("callControl"), isCall = true, isMusic = false)
        appendControlActions(actions, function.optJSONArray("musicControl"), isCall = false, isMusic = true)

        val cycleModes = buildList {
            if (ancModes != null) {
                val seen = HashSet<Int>()
                for (i in 0 until ancModes.length()) {
                    val obj = ancModes.optJSONObject(i) ?: continue
                    val modeType = obj.optInt("modeType", -1)
                    val protocolIndex = obj.optInt("protocolIndex", -1)
                    if (modeType >= 0 && protocolIndex >= 0 && seen.add(protocolIndex)) {
                        add(AncModeCapability(modeType = modeType, protocolIndex = protocolIndex))
                    }
                }
            }
        }
        return ControlCapability(
            actions = actions,
            supportPinch = flagOn(function, "supportPinch"),
            longPressTypeMask = function.optInt("longPressType", 0).coerceAtLeast(0),
            longPressVolumeSupported = flagOn(function, "longPressVolume"),
            tapLevelSettingSupported = flagOn(function, "tapLevelSetting"),
            ancCycleModes = cycleModes,
            noise = NoiseOptions.fromModes(cycleModes, buildMap {
                for (i in 0 until (ancModes?.length() ?: 0)) {
                    val parent = ancModes?.optJSONObject(i) ?: continue
                    val children = parent.optJSONArray("childrenMode") ?: continue
                    put(parent.optInt("modeType"), (0 until children.length()).mapNotNull { j ->
                        val child = children.optJSONObject(j) ?: return@mapNotNull null
                        AncModeCapability(child.optInt("modeType", -1), child.optInt("protocolIndex", -1))
                    })
                }
            }),
        )
    }

    private fun appendControlActions(
        target: MutableList<ControlActionCapability>,
        array: JSONArray?,
        isCall: Boolean,
        isMusic: Boolean,
    ) {
        if (array == null) return
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val action = obj.optInt("action", 0)
            if (action <= 0) continue
            target.add(
                ControlActionCapability(
                    action = action,
                    ear = obj.optInt("ear", 2),
                    button = obj.optInt("button", 0),
                    supportMask = obj.optInt("support", 0),
                    showEar = obj.optInt("showEar", 0),
                    minSelectCount = obj.optInt("minSelectCount", 1).coerceAtLeast(1),
                    defaultFunction = obj.optInt("defaultFunction", 0),
                    isCallControl = isCall,
                    isMusicControl = isMusic,
                ),
            )
        }
    }

    private fun parseTier1Capabilities(function: JSONObject?): Tier1Capabilities {
        if (function == null) return Tier1Capabilities()
        val personalNoiseCompat = function.optJSONObject("personalNoiseCompat")
        val promptRange = function.optJSONObject("promptVolumeRange")
        val minPrompt = promptRange?.optInt("min", 1)?.takeIf { it >= 1 } ?: 1
        val maxPrompt = promptRange?.optInt("max", 10)?.takeIf { it >= minPrompt } ?: 10
        val operations = function.optJSONArray("multiConnectFunctions")?.let { array ->
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.optString("functionType") }
        }.orEmpty()
        val hasSmartCall = function.has("smartCall")
        val smartCallVal = if (hasSmartCall) function.optInt("smartCall", 0) else 0
        return Tier1Capabilities(
            findDeviceSupported = flagOn(function, "findDevice") || flagOn(function, "heyFindDevice"),
            personalNoiseSupported = flagOn(function, "personalNoise") || flagOn(personalNoiseCompat, "personalNoise"),
            personalNoiseMinFirmVersion = personalNoiseCompat?.optInt("minFirmVersion", 0)?.coerceAtLeast(0) ?: 0,
            multiDeviceMinVersions = function.optJSONArray("multiConnectFunctions")?.let { array ->
                (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    item.optString("functionType") to item.optInt("minFirmVersion", 0)
                }.toMap()
            }.orEmpty(),
            wearDetectionSupported = flagOn(function, "wearDetection"),
            autoSwitchLinkSupported = flagOn(function, "autoSwitchLink"),
            bassEngineSupported = flagOn(function, "bassEngineSupport"),
            promptVolumeSupported = flagOn(function, "promptVolume"),
            promptVolumeMin = minPrompt,
            promptVolumeMax = maxPrompt,
            promptVolumePercent = flagOn(function, "promptVolumePercent"),
            controlAutoVolumeSupported = flagOn(function, "controlAutoVolumeSupport"),
            adaptiveVolumeSupported = flagOn(function, "adaptiveVolume"),
            smartCallSupported = smartCallVal >= 1,
            smartCallExplicitDisabled = hasSmartCall && smartCallVal == 0,
            aiClearCallSupported = flagOn(function, "aiClearCall"),
            strongNoiseReductionRealTimeSupported = flagOn(function, "strongNoiseReductionRealTime"),
            vocalEnhanceSupported = flagOn(function, "vocalEnhance"),
            gameSoundGroups = parseGameSoundGroups(function),
            cameraShutterSupported = flagOn(function, "clickTakePic") || flagOn(function, "clickTakePicNew"),
            multiDeviceListSupported = flagOn(function, "multiDevicesConnect") ||
                (function?.optJSONArray("multiConnectFunctions")?.length() ?: 0) > 0,
            multiDeviceControlSupported = "connectDisconnectDevice" in operations,
            priorityDeviceSupported = "setPriorityDevice" in operations,
            unpairDeviceSupported = "unpairDevice" in operations,
            headMotionSupported = flagOn(function, "headMotion"),
            deviceLostRemindSupported = flagOn(function, "deviceLostRemind"),
            longPowerSupported = flagOn(function, "longPowerMode"),
            sleepDetectionSupported = flagOn(function, "sleepDetection"),
            zenModeSupported = flagOn(function, "zenMode"),
            spineHealthSupported = flagOn(function, "spineHealth"),
            tutorialGuideSupported = flagOn(function, "tutorialGuide"),
        )
    }

    private fun parseGameSoundGroups(function: JSONObject?): List<GameSoundGroup> {
        val list = function?.optJSONArray("gameSoundList") ?: return emptyList()
        val groups = mutableListOf<GameSoundGroup>()
        for (i in 0 until list.length()) {
            val obj = list.optJSONObject(i) ?: continue
            val type = obj.optInt("type", Int.MIN_VALUE)
            if (type == Int.MIN_VALUE) continue
            val packages = obj.optJSONArray("packageNameList")?.let { array ->
                (0 until array.length()).mapNotNull { array.optString(it).takeIf { name -> name.isNotBlank() } }
            }.orEmpty()
            groups += GameSoundGroup(type = type, packages = packages)
        }
        return groups
    }

    private fun parseEqPresets(function: JSONObject?): List<EqPresetInfo> {
        if (function == null) return emptyList()
        val result = LinkedHashMap<Int, EqPresetInfo>()
        listOf("equalizerMode", "equalizerModeCompat", "equalizerModeByVersion").forEach { key ->
            val modes = function.optJSONArray(key) ?: return@forEach
            for (index in 0 until modes.length()) {
                val mode = modes.optJSONObject(index) ?: continue
                val id = mode.optInt("protocolIndex", -1)
                if (id < 0 || result.containsKey(id)) continue
                val modeType = mode.optInt("modeType", -1)
                result[id] = EqPresetInfo(
                    id = id,
                    name = eqModeNames[modeType] ?: "M$id",
                    modeType = modeType,
                    summaryId = mode.optInt("summaryId"),
                    tag = mode.optInt("tag"),
                    minFirmware = mode.optInt("minFirmVersion"),
                )
            }
        }
        return result.values.sortedBy { it.id }
    }

    private fun loadEqModeNames(context: Context): Map<Int, String> {
        val language = context.resources.configuration.locales[0].language.lowercase()
        val preferred = if (language == "zh") EQ_MODE_NAMES_ASSET_NAME else EQ_MODE_NAMES_EN_ASSET_NAME
        for (assetName in listOf(preferred, EQ_MODE_NAMES_ASSET_NAME).distinct()) {
            val mapping = runCatching {
                val text = context.assets.open(assetName).use { it.readBytes().toString(Charsets.UTF_8) }
                JSONObject(text).optJSONObject("mapping")
            }.getOrNull() ?: continue
            return buildMap {
                for (key in mapping.keys()) {
                    key.toIntOrNull()?.let { id ->
                        mapping.optString(key).takeIf { it.isNotBlank() }?.let { put(id, it) }
                    }
                }
            }
        }
        return emptyMap()
    }

    private fun flagOn(function: JSONObject?, key: String): Boolean {
        val value = function?.opt(key) ?: return false
        return when (value) {
            is Number -> value.toInt() >= 1
            is Boolean -> value
            else -> false
        }
    }

    /** 从 Android assets 加载官方全机型配色目录。 */
    private fun loadColorCatalogFromContext(ownContext: Context, fallbackContext: Context) {
        val text = runCatching {
            ownContext.assets.open(COLOR_CATALOG_ASSET_NAME).use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull() ?: runCatching {
            fallbackContext.assets.open(COLOR_CATALOG_ASSET_NAME).use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull()
        if (!text.isNullOrBlank()) {
            loadColorCatalogFromJson(text)
        }
    }

    /** 支持 JVM 单元测试通过 ClassLoader 或相对 assets 路径加载配色目录。 */
    @Synchronized
    internal fun ensureColorCatalogLoaded(context: Context? = null) {
        if (colorCatalog.isNotEmpty()) return
        if (context != null) {
            ensureLoaded(context)
            if (colorCatalog.isNotEmpty()) return
        }
        val fromClassLoader = runCatching {
            DeviceModelRegistry::class.java.classLoader
                ?.getResourceAsStream(COLOR_CATALOG_ASSET_NAME)
                ?.use { it.readBytes().toString(Charsets.UTF_8) }
        }.getOrNull()
        if (!fromClassLoader.isNullOrBlank()) {
            loadColorCatalogFromJson(fromClassLoader)
            if (colorCatalog.isNotEmpty()) return
        }
        val candidates = listOf(
            File("src/main/assets/$COLOR_CATALOG_ASSET_NAME"),
            File("app/src/main/assets/$COLOR_CATALOG_ASSET_NAME"),
        )
        for (file in candidates) {
            if (file.isFile) {
                val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                if (!text.isNullOrBlank()) {
                    loadColorCatalogFromJson(text)
                    if (colorCatalog.isNotEmpty()) return
                }
            }
        }
    }

    /** 解析并注入官方配色目录 JSON（亦可用于单元测试显式注入）。 */
    @Synchronized
    internal fun loadColorCatalogFromJson(jsonText: String) {
        val parsed = runCatching {
            val array = JSONObject(jsonText).optJSONArray("models") ?: JSONArray()
            buildMap<String, ColorCatalogEntry> {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = normalizeProductId(obj.optString("productId")) ?: continue
                    val defaultColor = obj.optInt("defaultColor", -1).takeIf { it in 0..15 } ?: 1
                    val availableColors = parseColorList(obj.optJSONArray("availableColors"))
                    val fetch14Colors = parseColorList(obj.optJSONArray("fetch14Colors"))
                    put(
                        id,
                        ColorCatalogEntry(
                            productId = id,
                            defaultColor = defaultColor,
                            availableColors = availableColors,
                            fetch14Colors = fetch14Colors,
                        ),
                    )
                }
            }
        }.getOrNull() ?: return
        colorCatalog = parsed
    }

    private fun parseColorList(array: JSONArray?): List<Int> {
        if (array == null) return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val value = array.optInt(i, -1)
                if (value in 0..15 && value !in this) add(value)
            }
        }
    }

    private fun normalizeProductId(productId: String?): String? =
        productId?.trim()
            ?.removePrefix("0x")
            ?.removePrefix("0X")
            ?.uppercase()
            ?.takeIf { it.isNotBlank() }

    /** 返回当前已加载的官方配色目录条目数。 */
    internal fun colorCatalogEntries(context: Context? = null): Map<String, ColorCatalogEntry> {
        ensureColorCatalogLoaded(context)
        return colorCatalog
    }

    /** 返回指定产品 ID 的预设默认配色编号（保留 067410/06C010/06E010 -> 3 覆盖，其余用官服目录有效配色） */
    @JvmOverloads
    internal fun defaultColorForModel(productId: String, context: Context? = null): Int {
        ensureColorCatalogLoaded(context)
        val id = normalizeProductId(productId) ?: return 1
        COLOR_OVERRIDES[id]?.let { return it }
        colorCatalog[id]?.defaultColor?.takeIf { it in 0..15 }?.let { return it }
        return 1
    }

    /** 返回指定产品 ID 在官服探测到的可用 control 图片配色编号列表。 */
    @JvmOverloads
    internal fun availableColorsForModel(productId: String, context: Context? = null): List<Int> {
        ensureColorCatalogLoaded(context)
        val id = normalizeProductId(productId) ?: return emptyList()
        return colorCatalog[id]?.availableColors.orEmpty()
    }

    /** 返回指定产品 ID 在官服探测到的有效 fetch14（3D 模型 / WebP）配色编号列表。 */
    @JvmOverloads
    internal fun fetch14ColorsForModel(productId: String, context: Context? = null): List<Int> {
        ensureColorCatalogLoaded(context)
        val id = normalizeProductId(productId) ?: return emptyList()
        return colorCatalog[id]?.fetch14Colors.orEmpty()
    }

    private fun gameModeSupported(
        function: JSONObject?,
        supportSpp: Boolean,
        control: ControlCapability,
        hasGameSound: Boolean,
    ): Boolean {
        if (function == null) return false
        if (function.has("gameMode")) return flagOn(function, "gameMode")
        if (function.has("gameModeList")) {
            return (function.optJSONArray("gameModeList")?.length() ?: 0) > 0
        }
        if (hasGameSound) return true
        // 未显式声明 gameMode 时，仅支持 SPP 且按键能力包含游戏模式 bit 才判定支持
        return supportSpp && control.actions.any {
            (it.supportMask and GestureFunctionCodec.BIT_GAME_MODE) != 0
        }
    }

    private fun hasTopLevelAncMode(modes: JSONArray?, vararg modeTypes: Int): Boolean {
        if (modes == null) return false
        return (0 until modes.length()).any { index ->
            val modeType = modes.optJSONObject(index)?.optInt("modeType", -1) ?: -1
            modeType in modeTypes
        }
    }

    private fun isLegacyAnc(modes: JSONArray?): Boolean {
        if (modes == null || modes.length() == 0) return false
        val hasChildren = (0 until modes.length()).any {
            modes.optJSONObject(it)?.optJSONArray("childrenMode") != null
        }
        return !hasChildren && (0 until modes.length()).any { index ->
            val mode = modes.optJSONObject(index) ?: return@any false
            mode.optInt("modeType", -1) == 5 && mode.optInt("protocolIndex", -1) == 0
        }
    }

    private fun normalize(name: String): String =
        name.lowercase().filter { it.isLetterOrDigit() }
}

data class ModelCapabilities(
    val modelId: String,
    val modelName: String,
    val adaptiveSupported: Boolean,
    val spatialAudioSupported: Boolean,
    val spatialSoundSwitchSupported: Boolean,
    val legacyAnc: Boolean,
    val dualDeviceSupported: Boolean,
    val customEqSupported: Boolean,
    val eqPresets: List<EqPresetInfo>,
    val customEqFrequencies: List<Int>,
    val customEqMaxPresets: Int,
    val gameModeFeatureId: Int,
    val gameModeSupported: Boolean,
    val calibration: CalibrationCapability = CalibrationCapability(),
    val hiResSupported: Boolean = false,
    val hiResLossless: Boolean = false,
    val spatialHiResMutex: Boolean = false,
    val control: ControlCapability = ControlCapability(),
    val tier1: Tier1Capabilities = Tier1Capabilities(),
    /** 是否支持主动降噪/通透切换 */
    val ancSupported: Boolean = true,
    /** 模型预设默认配色编号 */
    val defaultColor: Int = 1,
    val realmeLinkSupported: Boolean = false,
    val rfcommUuid: String? = null,
)
