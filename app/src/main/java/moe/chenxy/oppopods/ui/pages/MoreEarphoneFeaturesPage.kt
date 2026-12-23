package moe.chenxy.oppopods.ui.pages

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.artwork.EarphonePref
import moe.chenxy.oppopods.artwork.ui.ArtworkPicker
import moe.chenxy.oppopods.artwork.ui.EarphoneArtworkCard
import moe.chenxy.oppopods.pods.CalibrationCapability
import moe.chenxy.oppopods.pods.DeviceControlPolicy
import moe.chenxy.oppopods.pods.Tier1Capabilities
import moe.chenxy.oppopods.pods.Tier1FeatureId
import moe.chenxy.oppopods.pods.LinkAudio
import moe.chenxy.oppopods.pods.Tier1FeatureState
import moe.chenxy.oppopods.pods.firmwareVersion
import moe.chenxy.oppopods.ui.components.AppearanceButton
import moe.chenxy.oppopods.ui.components.AppearanceCard
import moe.chenxy.oppopods.ui.components.AppearanceDialog
import moe.chenxy.oppopods.ui.components.AppearanceDropdown
import moe.chenxy.oppopods.ui.components.AppearanceItemMargin
import moe.chenxy.oppopods.ui.components.AppearanceTextField
import moe.chenxy.oppopods.ui.components.EarphoneFeatureLink
import moe.chenxy.oppopods.utils.CameraShutter
import moe.chenxy.oppopods.utils.sendPodControl
import moe.chenxy.oppopods.utils.miuiStrongToast.data.OppoPodsAction
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

private fun Context.sendPodAction(address: String, action: String, fill: Intent.() -> Unit) {
    if (address.isBlank()) return
    Intent(action).apply {
        putExtra(moe.chenxy.oppopods.bluetooth.EXTRA_ADDRESS, address)
        fill()
        addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        sendPodControl(this)
    }
}

@Composable
internal fun MoreEarphoneFeaturesPage(
    contentPadding: PaddingValues,
    capability: CalibrationCapability,
    tier1Capabilities: Tier1Capabilities,
    tier1State: Tier1FeatureState,
    autoSwitchAudioOutput: Boolean,
    address: String,
    name: String,
    productId: String?,
    color: Int?,
    artworkPicker: ArtworkPicker,
    earphone: EarphonePref?,
    onSetFeatureSwitch: (Int, Boolean) -> Unit,
    onSetSmartCall: (Boolean) -> Unit,
    onSetPromptVolume: (Int) -> Unit,
    onAutoSwitchAudioOutputChange: (Boolean) -> Unit,
    onOpenFitTest: () -> Unit,
    onOpenHearing: () -> Unit,
    onOpenDualDevices: () -> Unit = {},
    onOpenHeyMelody: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showAliasDialog by remember { mutableStateOf(false) }
    var showGameAppsDialog by remember { mutableStateOf(false) }
    var aliasDraft by remember(name) { mutableStateOf(name) }
    val connected = address.isNotBlank()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding),
    ) {
        // 手机侧音频输出切换策略独立于耳机端 0x0413 无缝流转能力，始终对所有机型开放
        SmallTitle(text = stringResource(R.string.tier1_smart_section))
        AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
            for (id in listOf(LinkAudio.AUTO_ANSWER, LinkAudio.FIND_PHONE)) {
                if (tier1Capabilities.linkAudio?.switches?.contains(id) != true) continue
                val checked = tier1State.linkAudio.switches[id] ?: continue
                val answer = id == LinkAudio.AUTO_ANSWER
                SwitchPreference(
                    title = stringResource(if (answer) R.string.link_answer else R.string.link_find_phone),
                    summary = stringResource(if (answer) R.string.link_answer_summary else R.string.link_find_phone_summary),
                    checked = checked, enabled = connected, onCheckedChange = { onSetFeatureSwitch(id, it) },
                )
            }
            if (tier1Capabilities.wearDetectionSupported) {
                SwitchPreference(
                    title = stringResource(R.string.wear_detection_title),
                    summary = stringResource(R.string.wear_detection_summary),
                    checked = tier1State.wearDetectionEnabled == true,
                    onCheckedChange = { onSetFeatureSwitch(Tier1FeatureId.WEAR_DETECTION, it) },
                )
            }
            SwitchPreference(
                title = stringResource(R.string.auto_switch_audio_title),
                summary = stringResource(R.string.auto_switch_audio_summary),
                checked = autoSwitchAudioOutput,
                onCheckedChange = onAutoSwitchAudioOutputChange,
            )
            if (tier1Capabilities.promptVolumeSupported) {
                val minVol = tier1Capabilities.promptVolumeMin.coerceAtLeast(1)
                val maxVol = tier1Capabilities.promptVolumeMax.coerceAtLeast(minVol + 1)
                val curVol = (tier1State.promptVolume ?: ((minVol + maxVol) / 2)).coerceIn(minVol, maxVol)
                val displayText = if (tier1Capabilities.promptVolumePercent) {
                    "${curVol * 10}%"
                } else {
                    "$curVol"
                }
                SliderPreference(
                    title = stringResource(R.string.prompt_volume_title),
                    summary = stringResource(R.string.prompt_volume_summary, displayText),
                    value = curVol.toFloat(),
                    valueText = displayText,
                    valueRange = minVol.toFloat()..maxVol.toFloat(),
                    steps = (maxVol - minVol - 1).coerceAtLeast(0),
                    insideMargin = AppearanceItemMargin,
                    onValueChange = { v ->
                        val next = v.roundToInt().coerceIn(minVol, maxVol)
                        if (next != curVol) onSetPromptVolume(next)
                    },
                )
            }
            if (connected && DeviceControlPolicy.smartVolumeAvailable(tier1Capabilities, tier1State)) {
                SwitchPreference(
                    title = stringResource(R.string.control_auto_volume_title),
                    summary = stringResource(R.string.control_auto_volume_summary),
                    checked = tier1State.controlAutoVolumeEnabled == true,
                    onCheckedChange = { onSetFeatureSwitch(Tier1FeatureId.CONTROL_AUTO_VOLUME, it) },
                )
            }
            if (tier1Capabilities.adaptiveVolumeSupported) {
                SwitchPreference(
                    title = stringResource(R.string.adaptive_volume_title),
                    summary = stringResource(R.string.adaptive_volume_summary),
                    checked = tier1State.adaptiveVolumeEnabled == true,
                    onCheckedChange = { onSetFeatureSwitch(Tier1FeatureId.ADAPTIVE_VOLUME, it) },
                )
            }
            if (tier1Capabilities.smartCallSupported) {
                SwitchPreference(
                    title = stringResource(R.string.smart_call_title),
                    summary = stringResource(R.string.smart_call_summary),
                    checked = tier1State.smartCallEnabled == true,
                    onCheckedChange = onSetSmartCall,
                )
            }
            if (tier1Capabilities.vocalEnhanceSupported) {
                SwitchPreference(
                    title = stringResource(R.string.vocal_enhance_title),
                    summary = stringResource(R.string.vocal_enhance_summary),
                    checked = tier1State.vocalEnhanceEnabled == true,
                    onCheckedChange = { onSetFeatureSwitch(Tier1FeatureId.VOCAL_ENHANCE, it) },
                )
            }
            if (tier1Capabilities.strongNoiseReductionRealTimeSupported) {
                BasicComponent(
                    title = stringResource(R.string.strong_nc_realtime_title),
                    summary = stringResource(R.string.strong_nc_realtime_summary),
                    insideMargin = AppearanceItemMargin,
                )
            }
            if (tier1Capabilities.aiClearCallSupported) {
                BasicComponent(
                    title = stringResource(R.string.ai_clear_call_title),
                    summary = stringResource(R.string.ai_clear_call_summary),
                    insideMargin = AppearanceItemMargin,
                )
            }
        }
        val hasManagement = tier1Capabilities.multiDeviceListSupported ||
            tier1Capabilities.cameraShutterSupported ||
            tier1Capabilities.gameSoundTypes.isNotEmpty()
        if (hasManagement) {
            SmallTitle(text = stringResource(R.string.advanced_management_section))
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                if (tier1Capabilities.multiDeviceListSupported) {
                    EarphoneFeatureLink(
                        R.string.dual_devices_title,
                        R.string.dual_devices_summary,
                        enabled = connected,
                        onOpen = onOpenDualDevices,
                    )
                }
                if (tier1Capabilities.cameraShutterSupported) {
                    SwitchPreference(
                        title = stringResource(R.string.camera_shutter_title),
                        summary = stringResource(R.string.camera_shutter_summary),
                        checked = tier1State.cameraShutterArmed,
                        enabled = connected,
                        onCheckedChange = { enabled ->
                            context.sendPodAction(address, OppoPodsAction.ACTION_TIER1_CAMERA_SHUTTER_SET) {
                                putExtra(OppoPodsAction.EXTRA_FEATURE_ENABLED, enabled)
                            }
                        },
                    )
                    Text(
                        text = stringResource(R.string.camera_shutter_note),
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
                    )
                    AppearanceButton(
                        text = stringResource(R.string.camera_shutter_test),
                        onClick = {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { CameraShutter.capture(context) }
                                if (!ok) {
                                    Toast.makeText(
                                        context,
                                        R.string.camera_shutter_note,
                                        Toast.LENGTH_LONG,
                                    ).show()
                                }
                            }
                        },
                        enabled = connected,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
                        colors = ButtonDefaults.textButtonColors(),
                    )
                }
                val soundTypes = tier1Capabilities.gameSoundTypes
                if (soundTypes.isNotEmpty()) {
                    val labels = soundTypes.map { type ->
                        when (type) {
                            0 -> stringResource(R.string.game_sound_off)
                            3 -> stringResource(R.string.game_sound_fps)
                            else -> stringResource(R.string.game_sound_other, type)
                        }
                    }
                    val selectedType = tier1State.gameSound.selectedType
                    val selectedIndex = soundTypes.indexOf(selectedType).coerceAtLeast(0)
                    AppearanceDropdown(
                        title = stringResource(R.string.game_sound_title),
                        summary = stringResource(R.string.game_sound_summary),
                        items = labels,
                        selectedIndex = selectedIndex,
                        insideMargin = AppearanceItemMargin,
                        enabled = connected,
                        onSelectedIndexChange = { index ->
                            soundTypes.getOrNull(index)?.let { type ->
                                context.sendPodAction(address, OppoPodsAction.ACTION_TIER1_GAME_SOUND_SET) {
                                    putExtra(OppoPodsAction.EXTRA_GAME_SOUND_TYPE, type)
                                }
                            }
                        },
                    )
                    val packageCount = tier1Capabilities.gameSoundGroups.sumOf { it.packages.size }
                    if (packageCount > 0) {
                        BasicComponent(
                            title = stringResource(R.string.game_sound_apps_title),
                            summary = stringResource(R.string.game_sound_apps_summary, packageCount),
                            insideMargin = AppearanceItemMargin,
                            onClick = { showGameAppsDialog = true },
                        )
                    }
                }
            }
        }

        if (tier1Capabilities.firmwareInfoSupported) {
            SmallTitle(text = stringResource(R.string.firmware_section))
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                val left = tier1State.firmwareVersion(1)
                val right = tier1State.firmwareVersion(2)
                val case = tier1State.firmwareVersion(3)
                val unknown = stringResource(R.string.firmware_unknown)
                BasicComponent(
                    title = stringResource(R.string.firmware_title),
                    summary = buildString {
                        append(stringResource(R.string.firmware_left)).append(": ").append(left ?: unknown)
                        append("  ·  ")
                        append(stringResource(R.string.firmware_right)).append(": ").append(right ?: unknown)
                        append("  ·  ")
                        append(stringResource(R.string.firmware_case)).append(": ").append(case ?: unknown)
                    },
                    insideMargin = AppearanceItemMargin,
                )
                EarphoneFeatureLink(
                    R.string.firmware_refresh,
                    enabled = connected,
                    onOpen = {
                        context.sendPodAction(address, OppoPodsAction.ACTION_TIER1_FIRMWARE_QUERY) {}
                    },
                )
                EarphoneFeatureLink(
                    R.string.firmware_upgrade_title,
                    R.string.firmware_upgrade_summary,
                    enabled = connected,
                    onOpen = onOpenHeyMelody,
                )
                Text(
                    text = stringResource(R.string.firmware_upgrade_note),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp),
                )
            }
        }

        val hasExtras = tier1Capabilities.headMotionSupported ||
            tier1Capabilities.deviceLostRemindSupported ||
            tier1Capabilities.longPowerSupported ||
            tier1Capabilities.sleepDetectionSupported ||
            tier1Capabilities.tutorialGuideSupported
        if (hasExtras || connected) {
            SmallTitle(text = stringResource(R.string.advanced_extras_section))
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                if (tier1Capabilities.headMotionSupported) {
                    SwitchPreference(
                        title = stringResource(R.string.head_motion_title),
                        summary = stringResource(R.string.head_motion_summary),
                        checked = tier1State.headMotionEnabled == true,
                        enabled = connected,
                        onCheckedChange = { onSetFeatureSwitch(Tier1FeatureId.HEAD_MOTION, it) },
                    )
                    val motionLabels = listOf(
                        stringResource(R.string.head_motion_nod_answer),
                        stringResource(R.string.head_motion_shake_answer),
                    )
                    AppearanceDropdown(
                        title = stringResource(R.string.head_motion_title),
                        summary = motionLabels.getOrElse(tier1State.headMotionType ?: 0) { motionLabels[0] },
                        items = motionLabels,
                        selectedIndex = (tier1State.headMotionType ?: 0).coerceIn(0, 1),
                        insideMargin = AppearanceItemMargin,
                        enabled = connected && tier1State.headMotionEnabled == true,
                        onSelectedIndexChange = { index ->
                            context.sendPodAction(address, OppoPodsAction.ACTION_TIER1_HEAD_MOTION_SET) {
                                putExtra(OppoPodsAction.EXTRA_HEAD_MOTION_TYPE, index)
                            }
                        },
                    )
                }
                if (tier1Capabilities.deviceLostRemindSupported) {
                    SwitchPreference(
                        title = stringResource(R.string.device_lost_title),
                        summary = stringResource(R.string.device_lost_summary),
                        checked = tier1State.deviceLostRemindEnabled == true,
                        enabled = connected,
                        onCheckedChange = { onSetFeatureSwitch(Tier1FeatureId.DEVICE_LOST_REMIND, it) },
                    )
                }
                if (tier1Capabilities.longPowerSupported) {
                    SwitchPreference(
                        title = stringResource(R.string.long_power_title),
                        summary = stringResource(R.string.long_power_summary),
                        checked = tier1State.longPowerEnabled == true,
                        enabled = connected,
                        onCheckedChange = { onSetFeatureSwitch(Tier1FeatureId.LONG_POWER, it) },
                    )
                }
                if (tier1Capabilities.sleepDetectionSupported) {
                    SwitchPreference(
                        title = stringResource(R.string.sleep_detection_title),
                        summary = stringResource(R.string.sleep_detection_summary),
                        checked = tier1State.sleepDetectionEnabled == true,
                        enabled = connected,
                        onCheckedChange = { onSetFeatureSwitch(Tier1FeatureId.SLEEP_DETECTION, it) },
                    )
                }
                BasicComponent(
                    title = stringResource(R.string.alias_title),
                    summary = if (name.isBlank()) stringResource(R.string.alias_summary) else name,
                    enabled = connected,
                    onClick = { aliasDraft = name; showAliasDialog = true },
                    insideMargin = AppearanceItemMargin,
                )
                if (tier1Capabilities.tutorialGuideSupported) {
                    EarphoneFeatureLink(
                        R.string.tutorial_title,
                        R.string.tutorial_summary,
                        enabled = connected,
                        onOpen = onOpenHeyMelody,
                    )
                }
            }
        }
        if (capability.canCalibrate) {
            SmallTitle(text = stringResource(R.string.earphone_hearing_tools))
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                if (capability.fitDetection) {
                    EarphoneFeatureLink(R.string.fit_detection_title, R.string.fit_detection_summary, onOpen = onOpenFitTest)
                }
                if (capability.hearingEnhancement) {
                    EarphoneFeatureLink(R.string.hearing_title, R.string.hearing_summary, onOpen = onOpenHearing)
                }
            }
        }
        SmallTitle(text = stringResource(R.string.earphone_artwork_group))
        EarphoneArtworkCard(address, name, productId, color, earphone, artworkPicker)
    }

    val gameAppPackages = remember(tier1Capabilities.gameSoundGroups) {
        tier1Capabilities.gameSoundGroups
            .flatMap { it.packages }
            .distinct()
            .map { pkg ->
                val label = runCatching {
                    val info = context.packageManager.getApplicationInfo(pkg, 0)
                    context.packageManager.getApplicationLabel(info).toString()
                }.getOrDefault(pkg)
                label to pkg
            }
    }
    AppearanceDialog(
        show = showGameAppsDialog,
        title = stringResource(R.string.game_sound_apps_title),
        onDismissRequest = { showGameAppsDialog = false },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 360.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            gameAppPackages.forEach { (label, pkg) ->
                Column {
                    Text(text = label, style = MiuixTheme.textStyles.body1)
                    Text(
                        text = pkg,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
        }
    }

    AppearanceDialog(
        show = showAliasDialog,
        title = stringResource(R.string.alias_dialog_title),
        onDismissRequest = { showAliasDialog = false },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AppearanceTextField(
                value = aliasDraft,
                onValueChange = { if (it.length <= 64) aliasDraft = it },
                label = stringResource(R.string.alias_hint),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            AppearanceButton(
                text = stringResource(R.string.confirm),
                enabled = aliasDraft.isNotBlank(),
                onClick = {
                    context.sendPodAction(address, OppoPodsAction.ACTION_PODS_ALIAS_SET) {
                        putExtra(OppoPodsAction.EXTRA_ALIAS, aliasDraft.trim())
                    }
                    showAliasDialog = false
                },
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier.fillMaxWidth(),
            )
            AppearanceButton(
                text = stringResource(R.string.cancel),
                onClick = { showAliasDialog = false },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
