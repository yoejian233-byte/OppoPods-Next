package moe.chenxy.oppopods.ui.pages

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.pods.DeviceCapabilities
import moe.chenxy.oppopods.artwork.ui.AutoArtworkDownloadPreference
import moe.chenxy.oppopods.config.ConfigManager
import moe.chenxy.oppopods.ui.components.AppearanceCard
import moe.chenxy.oppopods.ui.components.AppearanceDropdown
import moe.chenxy.oppopods.ui.components.AppearanceMultiDropdown
import moe.chenxy.oppopods.ui.components.AppearancePage
import moe.chenxy.oppopods.ui.components.AppearanceTextField
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun SuperIslandSettingsPage(
    islandMode: MutableState<Int>,
    onIslandModeChange: (Int) -> Unit,
    islandShowTimings: MutableState<Set<Int>>,
    onIslandShowTimingsChange: (Set<Int>) -> Unit,
    onBack: () -> Unit,
) {
    val islandModeValues = listOf(ConfigManager.ISLAND_MODE_NONE, ConfigManager.ISLAND_MODE_OFFICIAL, ConfigManager.ISLAND_MODE_MODULE)
    val islandModeOptions = listOf(
        stringResource(R.string.island_mode_none),
        stringResource(R.string.island_mode_official),
        stringResource(R.string.island_mode_module),
    )
    val islandShowTimingOptions = listOf(
        ConfigManager.ISLAND_SHOW_TIMING_CONNECTED to stringResource(R.string.island_show_timing_connected),
        ConfigManager.ISLAND_SHOW_TIMING_WEARING to stringResource(R.string.island_show_timing_wearing),
        ConfigManager.ISLAND_SHOW_TIMING_REMOVED to stringResource(R.string.island_show_timing_removed),
        ConfigManager.ISLAND_SHOW_TIMING_IN_CASE to stringResource(R.string.island_show_timing_in_case),
    )
    val islandShowTimingItems = islandShowTimingOptions.map { (value, text) ->
        DropdownItem(
            text = text,
            selected = value in islandShowTimings.value,
            onClick = {
                val selected = islandShowTimings.value
                onIslandShowTimingsChange(
                    if (value in selected) selected - value else selected + value
                )
            },
        )
    }

    AppearancePage(title = stringResource(R.string.island_mode), onBack = onBack) {
        item {
            AppearanceCard {
                AppearanceDropdown(
                    title = stringResource(R.string.island_mode),
                    summary = stringResource(R.string.island_mode_summary),
                    items = islandModeOptions,
                    selectedIndex = islandModeValues.indexOf(islandMode.value).coerceAtLeast(0),
                    onSelectedIndexChange = { onIslandModeChange(islandModeValues[it]) }
                )
                if (islandMode.value == ConfigManager.ISLAND_MODE_MODULE) {
                    AppearanceMultiDropdown(
                        title = stringResource(R.string.island_show_timing),
                        summary = stringResource(R.string.island_show_timing_summary),
                        items = islandShowTimingItems,
                    )
                }
            }
        }
    }
}

@Composable
internal fun DeviceInterconnectionSettingsPage(
    device: DeviceCapabilities?,
    milinkCardFeatures: MutableState<Set<Int>>,
    onMilinkCardFeaturesChange: (Set<Int>) -> Unit,
    fakeDeviceId: MutableState<String>,
    onFakeDeviceIdChange: (String) -> Unit,
    onBack: () -> Unit,
) {
    val milinkCardFeatureOptions = buildList {
        if (device == null || device.gameModeSupported) {
            add(ConfigManager.MILINK_CARD_GAME_MODE to stringResource(R.string.game_mode))
        }
        if (device == null || device.spatialAudioSupported || device.spatialSoundSwitchSupported) {
            val title = if (device?.spatialSoundSwitchSupported == true) R.string.spatial_sound else R.string.spatial_audio
            add(ConfigManager.MILINK_CARD_SPATIAL_AUDIO to stringResource(title))
        }
    }
    val milinkCardFeatureItems = milinkCardFeatureOptions.map { (value, text) ->
        DropdownItem(
            text = text,
            selected = value in milinkCardFeatures.value,
            onClick = {
                val selected = milinkCardFeatures.value
                onMilinkCardFeaturesChange(if (value in selected) selected - value else selected + value)
            },
        )
    }

    AppearancePage(title = stringResource(R.string.settings_device_interconnection), onBack = onBack) {
        item {
            AppearanceCard {
                if (milinkCardFeatureItems.isNotEmpty()) AppearanceMultiDropdown(
                    title = stringResource(R.string.milink_card_features),
                    summary = stringResource(R.string.milink_card_features_summary),
                    items = milinkCardFeatureItems,
                )
                BasicComponent(
                    title = stringResource(R.string.settings_spoofing_parameters),
                    summary = stringResource(R.string.fake_device_id_summary),
                )
                AppearanceTextField(
                    value = fakeDeviceId.value,
                    onValueChange = { onFakeDeviceIdChange(it.trim()) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                )
            }
        }
    }
}

@Composable
internal fun BehaviorSettingsPage(
    device: DeviceCapabilities?,
    autoSwitchAudioOutput: Boolean,
    onAutoSwitchAudioOutputChange: (Boolean) -> Unit,
    autoGameMode: MutableState<Boolean>,
    onAutoGameModeChange: (Boolean) -> Unit,
    forceHeadsetIcon: MutableState<Boolean>,
    onForceHeadsetIconChange: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    AppearancePage(title = stringResource(R.string.settings_behavior), onBack = onBack) {
        item {
            AppearanceCard {
                if (device == null || device.gameModeSupported) SwitchPreference(
                    title = stringResource(R.string.auto_game_mode),
                    checked = autoGameMode.value,
                    onCheckedChange = onAutoGameModeChange,
                )
                SwitchPreference(
                    title = stringResource(R.string.auto_switch_audio_output),
                    summary = stringResource(R.string.auto_switch_audio_output_summary),
                    checked = autoSwitchAudioOutput,
                    onCheckedChange = onAutoSwitchAudioOutputChange,
                )
                SwitchPreference(
                    title = stringResource(R.string.force_headset_icon),
                    summary = stringResource(R.string.force_headset_icon_summary),
                    checked = forceHeadsetIcon.value,
                    onCheckedChange = onForceHeadsetIconChange,
                )
                AutoArtworkDownloadPreference()
            }
        }
    }
}

@Composable
internal fun MiscellaneousSettingsPage(
    desktopIconHidden: MutableState<Boolean>,
    onDesktopIconHiddenChange: (Boolean) -> Unit,
    logLevel: MutableState<Int>,
    onLogLevelChange: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val logLevelValues = listOf(ConfigManager.LOG_LEVEL_OFF, ConfigManager.LOG_LEVEL_BASIC, ConfigManager.LOG_LEVEL_DEBUG)
    val logLevelOptions = listOf(
        stringResource(R.string.log_level_off),
        stringResource(R.string.log_level_basic),
        stringResource(R.string.log_level_debug),
    )

    AppearancePage(title = stringResource(R.string.settings_miscellaneous), onBack = onBack) {
        item {
            AppearanceCard {
                AppearanceDropdown(
                    title = stringResource(R.string.log_level),
                    summary = stringResource(R.string.log_level_summary),
                    items = logLevelOptions,
                    selectedIndex = logLevelValues.indexOf(logLevel.value).coerceAtLeast(0),
                    onSelectedIndexChange = { onLogLevelChange(logLevelValues[it]) }
                )
                SwitchPreference(
                    title = stringResource(R.string.hide_desktop_icon),
                    summary = stringResource(R.string.hide_desktop_icon_summary),
                    checked = desktopIconHidden.value,
                    onCheckedChange = { onDesktopIconHiddenChange(it) }
                )
            }
        }
    }
}
