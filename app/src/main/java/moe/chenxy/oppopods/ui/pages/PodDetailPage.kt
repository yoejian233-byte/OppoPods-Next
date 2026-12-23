package moe.chenxy.oppopods.ui.pages

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import moe.chenxy.oppopods.pods.NoiseOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.artwork.ui.EarphoneHeroArtwork
import moe.chenxy.oppopods.ui.components.EarphoneFeatureLink
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.pods.BassEngineState
import moe.chenxy.oppopods.pods.NoiseControlMode
import moe.chenxy.oppopods.pods.WearStatus
import moe.chenxy.oppopods.ui.components.AncSwitch
import moe.chenxy.oppopods.ui.components.AppearanceItemMargin
import moe.chenxy.oppopods.ui.components.PodStatus
import moe.chenxy.oppopods.utils.miuiStrongToast.data.BatteryParams
import moe.chenxy.oppopods.ui.components.AppearanceCard
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import moe.chenxy.oppopods.ui.components.AppearanceDropdown
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.icon.basic.ArrowRight
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun PodDetailPage(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    bottomContentPadding: Dp = 16.dp,
    podName: String,
    connected: Boolean = true,
    batteryParams: BatteryParams,
    wearStatus: WearStatus = WearStatus(),
    ancSupported: Boolean = true,
    ancMode: NoiseControlMode,
    onAncModeChange: (NoiseControlMode) -> Unit,
    smartAncLevel: NoiseControlMode? = null,
    transparencyVocalEnhancement: Boolean = false,
    onTransparencyVocalEnhancementChange: (Boolean) -> Unit = {},
    gameMode: Boolean = false,
    gameModeSupported: Boolean = false,
    onGameModeChange: (Boolean) -> Unit = {},
    spatialAudioMode: Int = ConfigManager.SPATIAL_AUDIO_OFF,
    onSpatialAudioModeChange: (Int) -> Unit = {},
    dualDeviceConnection: Boolean = false,
    onDualDeviceConnectionChange: (Boolean) -> Unit = {},
    protocol: AudioProtocolLink? = null,
    spatialAudioSupported: Boolean = false,
    spatialSoundSupported: Boolean = false,
    noiseOptions: NoiseOptions = NoiseOptions(),
    equalizerVisible: Boolean = false,
    dualDeviceSupported: Boolean = false,
    deviceListSupported: Boolean = false,
    earControlSupported: Boolean = false,
    personalNoiseSupported: Boolean = false,
    findDeviceSupported: Boolean = false,
    findDeviceRinging: Boolean = false,
    bassEngineSupported: Boolean = false,
    bassEngineState: BassEngineState = BassEngineState(),
    sppYielded: Boolean = false,
    onSppYieldChange: (Boolean) -> Unit = {},
    onOpenHeyMelody: () -> Unit = {},
    linkSound: (@Composable (Boolean) -> Unit)? = null,
    onOpenRealmeLink: (() -> Unit)? = null,
    onOpenEqualizer: () -> Unit = {},
    onOpenMoreFeatures: () -> Unit,
    onOpenDualDevices: () -> Unit = {},
    onOpenEarControl: () -> Unit = {},
    onOpenPersonalNoise: () -> Unit = {},
    onFindDeviceClick: () -> Unit = {},
    onBassEngineChange: (Int, Int, Int) -> Unit = { _, _, _ -> },
    boxImagePath: String? = null,
    modelFile: File? = null,
    artworkActive: Boolean = true,
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    if (isLandscape) {
        Row(
            modifier = modifier
                .fillMaxSize()
                .padding(contentPadding)
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                EarphoneHeroArtwork(
                    boxImagePath = boxImagePath,
                    modelFile = modelFile,
                    description = podName,
                    isActive = artworkActive,
                    showStaticWhileLoading = false,
                    modifier = Modifier
                        .fillMaxWidth(0.82f)
                        .widthIn(max = 360.dp),
                )
                Text(
                    text = podName,
                    modifier = Modifier.padding(top = 12.dp),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
                contentPadding = PaddingValues(top = 12.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                podControlItems(
                    connected = connected,
                    batteryParams = batteryParams,
                    wearStatus = wearStatus,
                    ancSupported = ancSupported,
                    ancMode = ancMode,
                    onAncModeChange = onAncModeChange,
                    smartAncLevel = smartAncLevel,
                    transparencyVocalEnhancement = transparencyVocalEnhancement,
                    onTransparencyVocalEnhancementChange = onTransparencyVocalEnhancementChange,
                    gameMode = gameMode,
                    gameModeSupported = gameModeSupported,
                    onGameModeChange = onGameModeChange,
                    spatialAudioMode = spatialAudioMode,
                    onSpatialAudioModeChange = onSpatialAudioModeChange,
                    dualDeviceConnection = dualDeviceConnection,
                    onDualDeviceConnectionChange = onDualDeviceConnectionChange,
                    protocol = protocol,
                    spatialAudioSupported = spatialAudioSupported,
                    spatialSoundSupported = spatialSoundSupported,
                    noiseOptions = noiseOptions,
                    equalizerVisible = equalizerVisible,
                    dualDeviceSupported = dualDeviceSupported,
                    deviceListSupported = deviceListSupported,
                    earControlSupported = earControlSupported,
                    personalNoiseSupported = personalNoiseSupported,
                    findDeviceSupported = findDeviceSupported,
                    findDeviceRinging = findDeviceRinging,
                    bassEngineSupported = bassEngineSupported,
                    bassEngineState = bassEngineState,
                    sppYielded = sppYielded,
                    onSppYieldChange = onSppYieldChange,
                    onOpenHeyMelody = onOpenHeyMelody,
                    linkSound = linkSound,
                    onOpenRealmeLink = onOpenRealmeLink,
                    onOpenEqualizer = onOpenEqualizer,
                    onOpenMoreFeatures = onOpenMoreFeatures,
                    onOpenDualDevices = onOpenDualDevices,
                    onOpenEarControl = onOpenEarControl,
                    onOpenPersonalNoise = onOpenPersonalNoise,
                    onFindDeviceClick = onFindDeviceClick,
                    onBassEngineChange = onBassEngineChange,
                    bottomContentPadding = bottomContentPadding
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        item {
            EarphoneHeroArtwork(
                boxImagePath = boxImagePath,
                modelFile = modelFile,
                description = podName,
                isActive = artworkActive,
                showStaticWhileLoading = false,
                modifier = Modifier
                    .fillMaxWidth(0.7f)
                    .padding(vertical = 16.dp),
            )
        }

        podControlItems(
            connected = connected,
            batteryParams = batteryParams,
            wearStatus = wearStatus,
            ancSupported = ancSupported,
            ancMode = ancMode,
            onAncModeChange = onAncModeChange,
            smartAncLevel = smartAncLevel,
            transparencyVocalEnhancement = transparencyVocalEnhancement,
            onTransparencyVocalEnhancementChange = onTransparencyVocalEnhancementChange,
            gameMode = gameMode,
            gameModeSupported = gameModeSupported,
            onGameModeChange = onGameModeChange,
            spatialAudioMode = spatialAudioMode,
            onSpatialAudioModeChange = onSpatialAudioModeChange,
            dualDeviceConnection = dualDeviceConnection,
            onDualDeviceConnectionChange = onDualDeviceConnectionChange,
            protocol = protocol,
            spatialAudioSupported = spatialAudioSupported,
            spatialSoundSupported = spatialSoundSupported,
            noiseOptions = noiseOptions,
            equalizerVisible = equalizerVisible,
            dualDeviceSupported = dualDeviceSupported,
            deviceListSupported = deviceListSupported,
            earControlSupported = earControlSupported,
            personalNoiseSupported = personalNoiseSupported,
            findDeviceSupported = findDeviceSupported,
            findDeviceRinging = findDeviceRinging,
            bassEngineSupported = bassEngineSupported,
            bassEngineState = bassEngineState,
            sppYielded = sppYielded,
            onSppYieldChange = onSppYieldChange,
            onOpenHeyMelody = onOpenHeyMelody,
            linkSound = linkSound,
            onOpenRealmeLink = onOpenRealmeLink,
            onOpenEqualizer = onOpenEqualizer,
            onOpenMoreFeatures = onOpenMoreFeatures,
            onOpenDualDevices = onOpenDualDevices,
            onOpenEarControl = onOpenEarControl,
            onOpenPersonalNoise = onOpenPersonalNoise,
            onFindDeviceClick = onFindDeviceClick,
            onBassEngineChange = onBassEngineChange,
            bottomContentPadding = bottomContentPadding
        )
    }
}

private fun LazyListScope.podControlItems(
    connected: Boolean,
    batteryParams: BatteryParams,
    wearStatus: WearStatus,
    ancSupported: Boolean = true,
    ancMode: NoiseControlMode,
    onAncModeChange: (NoiseControlMode) -> Unit,
    smartAncLevel: NoiseControlMode?,
    transparencyVocalEnhancement: Boolean,
    onTransparencyVocalEnhancementChange: (Boolean) -> Unit,
    gameMode: Boolean,
    gameModeSupported: Boolean,
    onGameModeChange: (Boolean) -> Unit,
    spatialAudioMode: Int,
    onSpatialAudioModeChange: (Int) -> Unit,
    dualDeviceConnection: Boolean,
    onDualDeviceConnectionChange: (Boolean) -> Unit,
    protocol: AudioProtocolLink?,
    spatialAudioSupported: Boolean,
    spatialSoundSupported: Boolean,
    noiseOptions: NoiseOptions,
    equalizerVisible: Boolean,
    dualDeviceSupported: Boolean,
    deviceListSupported: Boolean,
    earControlSupported: Boolean,
    personalNoiseSupported: Boolean,
    findDeviceSupported: Boolean,
    findDeviceRinging: Boolean,
    bassEngineSupported: Boolean,
    bassEngineState: BassEngineState,
    sppYielded: Boolean,
    onSppYieldChange: (Boolean) -> Unit,
    onOpenHeyMelody: () -> Unit,
    linkSound: (@Composable (Boolean) -> Unit)?,
    onOpenRealmeLink: (() -> Unit)?,
    onOpenEqualizer: () -> Unit,
    onOpenMoreFeatures: () -> Unit,
    onOpenDualDevices: () -> Unit,
    onOpenEarControl: () -> Unit,
    onOpenPersonalNoise: () -> Unit,
    onFindDeviceClick: () -> Unit,
    onBassEngineChange: (Int, Int, Int) -> Unit,
    bottomContentPadding: Dp
) {
    val spatialAudioValues = listOf(
        ConfigManager.SPATIAL_AUDIO_OFF,
        ConfigManager.SPATIAL_AUDIO_FIXED,
        ConfigManager.SPATIAL_AUDIO_HEAD_TRACKING,
    )
    val controlsEnabled = connected && !sppYielded

    item {
        AppearanceCard(
            modifier = Modifier.padding(horizontal = 12.dp)
        ) {
            if (connected) {
                PodStatus(
                    batteryParams = batteryParams,
                    wearStatus = wearStatus,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 16.dp),
                )
            } else {
                Text(
                    text = stringResource(R.string.earphone_disconnected),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                )
            }
        }
    }

    if (ancSupported) {
        item {
            AppearanceCard(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp).alpha(if (controlsEnabled) 1f else 0.55f)
            ) {
                AncSwitch(
                    enabled = controlsEnabled,
                    ancStatus = ancMode,
                    onAncModeChange = onAncModeChange,
                    smartAncLevel = smartAncLevel,
                    noiseOptions = noiseOptions,
                    transparencyVocalEnhancement = transparencyVocalEnhancement,
                    onTransparencyVocalEnhancementChange = onTransparencyVocalEnhancementChange
                )
            }
        }
    }

    val hasFeatureCard = protocol != null || gameModeSupported ||
        spatialAudioSupported ||
        spatialSoundSupported ||
        equalizerVisible ||
        bassEngineSupported ||
        dualDeviceSupported
    if (hasFeatureCard) {
        item {
            AppearanceCard(
                modifier = Modifier.padding(
                    start = 12.dp,
                    end = 12.dp,
                    top = if (ancSupported) 0.dp else 12.dp,
                )
            ) {
            if (gameModeSupported) {
                SwitchPreference(
                    title = stringResource(R.string.game_mode),
                    summary = stringResource(R.string.game_mode_summary),
                    enabled = controlsEnabled,
                    checked = gameMode,
                    onCheckedChange = onGameModeChange
                )
            }
            if (protocol != null) {
                BasicComponent(
                    title = stringResource(R.string.audio_protocol),
                    summary = protocol.summary,
                    enabled = controlsEnabled,
                    onClick = protocol.open,
                    endActions = { Icon(MiuixIcons.Basic.ArrowRight, contentDescription = null) },
                )
            }
            if (spatialAudioSupported) {
                val spatialAudioOptions = listOf(
                    stringResource(R.string.off),
                    stringResource(R.string.spatial_audio_fixed),
                    stringResource(R.string.spatial_audio_head_tracking),
                )
                AppearanceDropdown(
                    title = stringResource(R.string.spatial_audio),
                    summary = stringResource(R.string.spatial_audio_summary),
                    enabled = controlsEnabled,
                    items = spatialAudioOptions,
                    selectedIndex = spatialAudioValues.indexOf(spatialAudioMode).coerceAtLeast(0),
                    onSelectedIndexChange = { onSpatialAudioModeChange(spatialAudioValues[it]) }
                )
            }
            if (spatialSoundSupported) {
                SwitchPreference(
                    enabled = controlsEnabled,
                    title = stringResource(R.string.spatial_sound),
                    summary = stringResource(if (spatialAudioMode != ConfigManager.SPATIAL_AUDIO_OFF) R.string.enabled else R.string.off),
                    checked = spatialAudioMode != ConfigManager.SPATIAL_AUDIO_OFF,
                    onCheckedChange = {
                        onSpatialAudioModeChange(if (it) ConfigManager.SPATIAL_AUDIO_FIXED else ConfigManager.SPATIAL_AUDIO_OFF)
                    }
                )
            }
            if (equalizerVisible) {
                BasicComponent(
                    enabled = controlsEnabled,
                    title = stringResource(R.string.eq_preset_title),
                    summary = stringResource(R.string.eq_preset_summary),
                    onClick = onOpenEqualizer,
                    endActions = {
                        Icon(
                            imageVector = MiuixIcons.Basic.ArrowRight,
                            contentDescription = null,
                        )
                    },
                )
            }
            linkSound?.invoke(controlsEnabled)
            if (bassEngineSupported) {
                val minBass = bassEngineState.minValue
                val maxBass = bassEngineState.maxValue.coerceAtLeast(minBass + 1)
                val curBass = bassEngineState.currentValue.coerceIn(minBass, maxBass)
                val formatted = if (curBass > 0) "+$curBass" else "$curBass"
                SliderPreference(
                    title = stringResource(R.string.bass_engine_title),
                    summary = stringResource(R.string.bass_engine_summary, formatted),
                    value = curBass.toFloat(),
                    valueText = formatted,
                    valueRange = minBass.toFloat()..maxBass.toFloat(),
                    steps = (maxBass - minBass - 1).coerceAtLeast(0),
                    enabled = controlsEnabled,
                    insideMargin = AppearanceItemMargin,
                    onValueChange = { value ->
                        val next = value.roundToInt().coerceIn(minBass, maxBass)
                        if (next != curBass) onBassEngineChange(minBass, maxBass, next)
                    },
                )
            }
            if (dualDeviceSupported) {
                DualDevicePreference(
                    dualDeviceConnection, controlsEnabled, protocol?.blocksDual == true, onDualDeviceConnectionChange,
                )
            }
            if (deviceListSupported) {
                BasicComponent(
                    enabled = controlsEnabled,
                    title = stringResource(R.string.dual_devices_title),
                    summary = stringResource(R.string.dual_devices_summary),
                    onClick = onOpenDualDevices,
                    endActions = {
                        Icon(
                            imageVector = MiuixIcons.Basic.ArrowRight,
                            contentDescription = null,
                        )
                    },
                )
            }
        }
    }
    }
    if (earControlSupported || personalNoiseSupported || findDeviceSupported) {
        item {
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                if (earControlSupported) {
                    EarphoneFeatureLink(
                        title = R.string.ear_control_title,
                        summary = R.string.ear_control_summary,
                        enabled = controlsEnabled,
                        onOpen = onOpenEarControl,
                    )
                }
                if (personalNoiseSupported) {
                    EarphoneFeatureLink(
                        title = R.string.personal_noise_title,
                        summary = R.string.personal_noise_summary,
                        enabled = controlsEnabled,
                        onOpen = onOpenPersonalNoise,
                    )
                }
                if (findDeviceSupported) {
                    BasicComponent(
                        enabled = controlsEnabled,
                        title = stringResource(R.string.find_device_title),
                        summary = stringResource(
                            if (findDeviceRinging) R.string.find_device_summary_ringing else R.string.find_device_summary_idle,
                        ),
                        onClick = onFindDeviceClick,
                        endActions = {
                            Icon(
                                imageVector = MiuixIcons.Basic.ArrowRight,
                                contentDescription = null,
                            )
                        },
                    )
                }
            }
        }
    }
    item {
        val topPadding = if (earControlSupported || personalNoiseSupported || findDeviceSupported) 0.dp else 12.dp
        AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp, vertical = topPadding)) {
            EarphoneFeatureLink(
                R.string.earphone_more_features,
                enabled = connected && !sppYielded,
                onOpen = onOpenMoreFeatures,
            )
            SwitchPreference(
                title = stringResource(if (onOpenRealmeLink != null) R.string.external_yield_title else R.string.heytap_spp_yield_title),
                summary = stringResource(
                    when {
                        onOpenRealmeLink != null -> R.string.external_yield_summary
                        sppYielded -> R.string.heytap_spp_yield_summary_on
                        else -> R.string.heytap_spp_yield_summary_off
                    },
                ),
                checked = sppYielded,
                enabled = connected,
                onCheckedChange = onSppYieldChange,
            )
            if (onOpenRealmeLink != null) {
                BasicComponent(
                    title = stringResource(R.string.realme_link_title),
                    summary = stringResource(R.string.realme_link_summary),
                    enabled = connected,
                    onClick = onOpenRealmeLink,
                    endActions = {
                        Icon(imageVector = MiuixIcons.Basic.ArrowRight, contentDescription = null)
                    },
                )
            }
            BasicComponent(
                title = stringResource(R.string.open_heytap_with_yield_title),
                summary = stringResource(R.string.open_heytap_with_yield_summary),
                enabled = connected,
                onClick = onOpenHeyMelody,
                endActions = {
                    Icon(
                        imageVector = MiuixIcons.Basic.ArrowRight,
                        contentDescription = null,
                    )
                },
            )
        }
    }
    item {
        androidx.compose.foundation.layout.Spacer(modifier = Modifier.height(bottomContentPadding))
    }
}
