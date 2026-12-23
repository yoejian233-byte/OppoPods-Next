package moe.chenxy.oppopods.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.pods.ControlActionCapability
import moe.chenxy.oppopods.pods.ControlCapability
import moe.chenxy.oppopods.pods.GestureFunctionCodec
import moe.chenxy.oppopods.pods.LinkAudio
import moe.chenxy.oppopods.pods.KeyFunctionEntry
import moe.chenxy.oppopods.pods.Tier1FeatureState
import moe.chenxy.oppopods.pods.Tier1GestureWireMapper
import moe.chenxy.oppopods.ui.components.AppearanceCard
import moe.chenxy.oppopods.ui.components.AppearanceDetailScaffold
import moe.chenxy.oppopods.ui.components.AppearanceDropdown
import moe.chenxy.oppopods.ui.components.AppearanceItemMargin
import moe.chenxy.oppopods.ui.components.AppearanceTabs
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import kotlin.math.roundToInt

@Composable
internal fun EarControlPage(
    contentPadding: PaddingValues,
    connected: Boolean,
    legacyOnePlusBuds: Boolean,
    capability: ControlCapability,
    state: Tier1FeatureState,
    onSetKeyFunctions: (List<KeyFunctionEntry>) -> Unit,
    onSetAncCycle: (type: Int, mask: Int) -> Unit,
    onSetLongPressVolume: (Boolean) -> Unit,
    onSetTapLevel: (Int) -> Unit,
    onBack: () -> Unit,
) {
    val generalPerEar = remember(capability) {
        capability.actions.filter { !it.isCallControl && it.showEar == 0 }
    }
    val generalUnified = remember(capability) {
        capability.actions.filter { !it.isCallControl && it.showEar == 1 }
    }
    val callActions = remember(capability) {
        capability.actions.filter { it.isCallControl }
    }
    val hasPerEar = generalPerEar.isNotEmpty() || callActions.any { it.showEar == 0 }
    var selectedEarTab by remember { mutableIntStateOf(0) } // 0 = Left(1), 1 = Right(2)

    val ancCycleAction = remember(capability) {
        capability.actions.firstOrNull { !it.isCallControl && it.action in setOf(11, 20, 27) }
    }
    val ancCycleModes = capability.ancCycleModes

    AppearanceDetailScaffold(
        title = stringResource(R.string.ear_control_title),
        onBack = onBack,
        scrollBehavior = MiuixScrollBehavior(),
    ) { innerPadding ->
        if (!connected) {
            CalibrationUnavailable(innerPadding)
            return@AppearanceDetailScaffold
        }
        val activeEarDeviceType = if (selectedEarTab == 0) 1 else 2

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(bottom = contentPadding.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (hasPerEar) {
                AppearanceTabs(
                    tabs = listOf(
                        stringResource(R.string.ear_control_left),
                        stringResource(R.string.ear_control_right),
                    ),
                    selectedIndex = selectedEarTab,
                    onSelect = { selectedEarTab = it },
                    inTopBar = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }

            // 常规手势
            val displayedGeneral = buildList {
                if (hasPerEar) addAll(generalPerEar.map { it to activeEarDeviceType })
                addAll(generalUnified.map { it to 1 })
            }.filter { (act, _) ->
                effectiveSupportMask(act, capability.longPressTypeMask) != 0
            }

            if (displayedGeneral.isNotEmpty()) {
                SmallTitle(text = stringResource(R.string.ear_control_general_group))
                AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                    displayedGeneral.forEach { (actionCap, deviceType) ->
                        val mask = effectiveSupportMask(actionCap, capability.longPressTypeMask)
                        GestureActionDropdownRow(
                            actionCap = actionCap,
                            supportMask = mask,
                            deviceType = deviceType,
                            currentKeyFunctions = state.keyFunctions,
                            legacyOnePlusBuds = legacyOnePlusBuds,
                            onSelectWireFunction = { wireFunc ->
                                val protoButton = moe.chenxy.oppopods.pods.Tier1GestureWireMapper.toProtocolDeviceButton(actionCap.action)
                                val protoAction = moe.chenxy.oppopods.pods.Tier1GestureWireMapper.toProtocolButtonAction(actionCap.action)
                                val targets = actionCap.targets(deviceType, hasPerEar)
                                onSetKeyFunctions(
                                    targets.map { devType ->
                                        KeyFunctionEntry(
                                            deviceType = devType,
                                            deviceButton = protoButton,
                                            buttonAction = protoAction,
                                            function = wireFunc,
                                        )
                                    },
                                )
                            },
                        )
                    }
                }
            }

            // 长按降噪切换循环模式
            val linkCycle = capability.actions.any { it.realmeTarget != null }
            if (capability.supportsCycle &&
                (!linkCycle || LinkAudio.validCycle(1, state.ancCycleMasks[1] ?: 0))) {
                val cycleType = if (capability.longPressTypeMask != 0) {
                    if (selectedEarTab == 0) 3 else 4
                } else {
                    1
                }
                val defaultMask = ancCycleModes.fold(0) { acc, m -> acc or (1 shl m.protocolIndex) }
                val activeMask = state.ancCycleMasks[cycleType]
                    ?: state.ancCycleMasks[1]
                    ?: defaultMask
                val minCount = if (linkCycle) 2 else (ancCycleAction?.minSelectCount ?: 1).coerceAtLeast(1)
                val selectedModesCount = ancCycleModes.count { (activeMask and (1 shl it.protocolIndex)) != 0 }

                SmallTitle(text = stringResource(R.string.ear_control_anc_cycle_title))
                AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                    ancCycleModes.forEach { mode ->
                        val bit = 1 shl mode.protocolIndex
                        val checked = (activeMask and bit) != 0
                        SwitchPreference(
                            title = ancCycleModeLabel(mode.modeType),
                            summary = if (checked && selectedModesCount <= minCount) {
                                stringResource(R.string.ear_control_anc_cycle_min, minCount)
                            } else {
                                null
                            },
                            checked = checked,
                            enabled = !checked || selectedModesCount > minCount,
                            onCheckedChange = { enable ->
                                val nextMask = if (enable) activeMask or bit else activeMask and bit.inv()
                                if (ancCycleModes.count { (nextMask and (1 shl it.protocolIndex)) != 0 } >= minCount) {
                                    onSetAncCycle(cycleType, nextMask)
                                }
                            },
                        )
                    }
                }
            }

            // 来电手势
            val displayedCall = callActions.filter { it.supportMask != 0 }
            if (displayedCall.isNotEmpty()) {
                SmallTitle(text = stringResource(R.string.ear_control_call_group))
                AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                    displayedCall.forEach { actionCap ->
                        val devType = if (actionCap.showEar == 0) activeEarDeviceType else 1
                        GestureActionDropdownRow(
                            actionCap = actionCap,
                            supportMask = actionCap.supportMask,
                            deviceType = devType,
                            currentKeyFunctions = state.keyFunctions,
                            legacyOnePlusBuds = legacyOnePlusBuds,
                            onSelectWireFunction = { wireFunc ->
                                onSetKeyFunctions(Tier1GestureWireMapper.callKeyFunctions(actionCap, devType, wireFunc))
                            },
                        )
                    }
                }
            }

            // 扩展触控开关/灵敏度
            if (capability.longPressVolumeSupported || capability.tapLevelSettingSupported) {
                SmallTitle(text = stringResource(R.string.ear_control_extra_group))
                AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                    if (capability.longPressVolumeSupported) {
                        SwitchPreference(
                            title = stringResource(R.string.ear_control_long_press_volume),
                            summary = stringResource(R.string.ear_control_long_press_volume_summary),
                            checked = state.longPressVolumeEnabled == true,
                            onCheckedChange = onSetLongPressVolume,
                        )
                    }
                    if (capability.tapLevelSettingSupported) {
                        val tapVal = state.tapLevel.value.coerceIn(1, 5)
                        val tapDef = state.tapLevel.defaultValue.coerceIn(1, 5)
                        SliderPreference(
                            title = stringResource(R.string.ear_control_tap_sensitivity),
                            summary = stringResource(R.string.ear_control_tap_sensitivity_level, tapVal, tapDef),
                            value = tapVal.toFloat(),
                            valueText = "$tapVal",
                            valueRange = 1f..5f,
                            steps = 3,
                            insideMargin = AppearanceItemMargin,
                            onValueChange = { onSetTapLevel(it.roundToInt().coerceIn(1, 5)) },
                        )
                    }
                }
            }
        }
    }
}

private fun effectiveSupportMask(actionCap: ControlActionCapability, longPressTypeMask: Int): Int {
    if (actionCap.supportMask != 0) return actionCap.supportMask
    return if (actionCap.action in setOf(4, 11, 27)) longPressTypeMask else 0
}

@Composable
private fun GestureActionDropdownRow(
    actionCap: ControlActionCapability,
    supportMask: Int,
    deviceType: Int,
    currentKeyFunctions: List<KeyFunctionEntry>,
    legacyOnePlusBuds: Boolean,
    onSelectWireFunction: (Int) -> Unit,
) {
    val supportedBits = remember(supportMask) { GestureFunctionCodec.extractSupportedBits(supportMask) }
    if (supportedBits.isEmpty()) return

    val entry = Tier1GestureWireMapper.findKeyFunctionEntry(currentKeyFunctions, actionCap, deviceType)
    val currentBit = entry?.let { GestureFunctionCodec.wireToBitmask(it.function, legacyOnePlusBuds) }
        ?.takeIf { it in supportedBits }
        ?: actionCap.defaultFunction.takeIf { it in supportedBits }
        ?: supportedBits.first()

    val labels = supportedBits.map { functionBitLabel(it) }
    val selectedIdx = supportedBits.indexOf(currentBit).coerceAtLeast(0)

    AppearanceDropdown(
        title = gestureActionLabel(actionCap),
        summary = labels.getOrNull(selectedIdx) ?: stringResource(R.string.ear_control_unassigned),
        items = labels,
        selectedIndex = selectedIdx,
        onSelectedIndexChange = { idx ->
            val bit = supportedBits[idx]
            onSelectWireFunction(GestureFunctionCodec.bitmaskToWire(bit, legacyOnePlusBuds))
        },
    )
}

@Composable
private fun gestureActionLabel(cap: ControlActionCapability): String = when {
    cap.realmeTarget == 4 -> stringResource(R.string.ear_action_hold_both)
    cap.action == 1 && cap.button == 2 -> stringResource(R.string.ear_action_vol_up_press)
    cap.action == 1 && cap.button == 3 -> stringResource(R.string.ear_action_vol_down_press)
    cap.action == 2 && cap.button == 5 -> stringResource(R.string.ear_action_mid_double)
    cap.action == 4 && cap.button == 2 -> stringResource(R.string.ear_action_vol_up_hold)
    cap.action == 4 && cap.button == 3 -> stringResource(R.string.ear_action_vol_down_hold)
    cap.action in setOf(25, 37) || (cap.action == 4 && cap.button == 5) -> stringResource(R.string.ear_action_mid_hold)
    cap.action == 36 -> stringResource(R.string.ear_action_mid_tap)
    cap.action in setOf(1, 28) -> stringResource(R.string.ear_action_single_tap)
    cap.action in setOf(2, 29) -> stringResource(R.string.ear_action_double_tap)
    cap.action in setOf(3, 30) -> stringResource(R.string.ear_action_triple_tap)
    cap.action in setOf(4, 11, 27) -> stringResource(R.string.ear_action_long_press)
    cap.action == 5 -> stringResource(R.string.ear_action_slide)
    cap.action in setOf(6, 31) -> stringResource(R.string.ear_action_extra_long_press)
    cap.action == 7 -> stringResource(R.string.ear_action_slide_up)
    cap.action == 8 -> stringResource(R.string.ear_action_slide_down)
    cap.action in setOf(16, 32) -> stringResource(R.string.ear_action_pinch_single)
    cap.action in setOf(17, 33) -> stringResource(R.string.ear_action_pinch_double)
    cap.action in setOf(18, 34) -> stringResource(R.string.ear_action_pinch_triple)
    cap.action in setOf(19, 20) -> stringResource(R.string.ear_action_pinch_hold)
    cap.action in setOf(22, 35) -> stringResource(R.string.ear_action_pinch_extra_long)
    else -> stringResource(R.string.ear_action_long_press)
}

@Composable
private fun functionBitLabel(bit: Int): String = when (bit) {
    GestureFunctionCodec.BIT_NONE -> stringResource(R.string.ear_func_none)
    GestureFunctionCodec.BIT_PLAY_PAUSE -> stringResource(R.string.ear_func_play_pause)
    GestureFunctionCodec.BIT_LISTENING_MUSIC -> stringResource(R.string.ear_func_listening_music)
    GestureFunctionCodec.BIT_VOICE_ASSISTANT -> stringResource(R.string.ear_func_voice_assistant)
    GestureFunctionCodec.BIT_PREV_TRACK -> stringResource(R.string.ear_func_prev_track)
    GestureFunctionCodec.BIT_NEXT_TRACK -> stringResource(R.string.ear_func_next_track)
    GestureFunctionCodec.BIT_VOLUME_ADJUST -> stringResource(R.string.ear_func_volume_adjust)
    GestureFunctionCodec.BIT_NOISE_CONTROL -> stringResource(R.string.ear_func_noise_control)
    GestureFunctionCodec.BIT_PLAY_FAVORITE -> stringResource(R.string.ear_func_play_favorite)
    GestureFunctionCodec.BIT_TRACK_SWITCH -> stringResource(R.string.ear_func_track_switch)
    GestureFunctionCodec.BIT_VOLUME_UP -> stringResource(R.string.ear_func_volume_up)
    GestureFunctionCodec.BIT_VOLUME_DOWN -> stringResource(R.string.ear_func_volume_down)
    GestureFunctionCodec.BIT_DEVICE_SWITCH -> stringResource(R.string.ear_func_device_switch)
    GestureFunctionCodec.BIT_GAME_MODE -> stringResource(R.string.ear_func_game_mode)
    GestureFunctionCodec.BIT_ZEN_MODE -> stringResource(R.string.ear_func_zen_mode)
    GestureFunctionCodec.BIT_FAVORITE_MUSIC -> stringResource(R.string.ear_func_favorite_music)
    GestureFunctionCodec.BIT_AI_SUMMARY -> stringResource(R.string.ear_func_ai_summary)
    GestureFunctionCodec.BIT_AI_TRANSLATE -> stringResource(R.string.ear_func_ai_translate)
    GestureFunctionCodec.BIT_FACE_TRANSLATE -> stringResource(R.string.ear_func_face_translate)
    GestureFunctionCodec.BIT_CALL_REJECT -> stringResource(R.string.ear_func_call_reject)
    GestureFunctionCodec.BIT_CALL_ANSWER_HANGUP -> stringResource(R.string.ear_func_call_answer_hangup)
    GestureFunctionCodec.BIT_CAMERA_ASSIST -> stringResource(R.string.ear_func_camera_assist)
    GestureFunctionCodec.BIT_PLAY_PAUSE_GEMINI -> stringResource(R.string.ear_func_play_pause_gemini)
    GestureFunctionCodec.BIT_TRIGGER_GEMINI -> stringResource(R.string.ear_func_trigger_gemini)
    else -> stringResource(R.string.ear_func_none)
}

@Composable
private fun ancCycleModeLabel(modeType: Int): String = when (modeType) {
    1 -> stringResource(R.string.anc_cycle_off)
    2 -> stringResource(R.string.anc_cycle_transparency)
    5 -> stringResource(R.string.anc_cycle_anc)
    6, 10 -> stringResource(R.string.adaptive_title)
    3 -> stringResource(R.string.anc_cycle_light)
    8 -> stringResource(R.string.anc_cycle_medium)
    4 -> stringResource(R.string.anc_cycle_deep)
    7 -> stringResource(R.string.anc_cycle_smart)
    else -> stringResource(R.string.anc_cycle_anc)
}
