package moe.chenxy.oppopods.ui.pages

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.delay
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.bluetooth.*
import moe.chenxy.oppopods.config.A2dpPreference
import moe.chenxy.oppopods.config.A2dpPreferences
import moe.chenxy.oppopods.ui.components.*
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class AudioProtocolLink(val summary: String, val blocksDual: Boolean, val open: () -> Unit)

internal data class ProtocolRow(val option: ProtocolOption, val selected: Boolean, val reason: String?)
internal data class HiResControl(val checked: Boolean?, val enabled: Boolean, val spatialBlocked: Boolean, val change: (Boolean) -> Unit)
internal data class ProtocolControl(
    val summary: String,
    val rows: List<ProtocolRow>,
    val hiRes: HiResControl?,
    val busy: Boolean,
    val blocksDual: Boolean,
    val select: (ProtocolOption) -> Unit,
)

private data class Selection(val target: ProtocolOption, val sent: Set<ProtocolStep> = emptySet())

/** Owned by the device detail, so a return from the selector does not cancel a switch. */
@Composable
internal fun rememberProtocolControl(
    address: String,
    connected: Boolean,
    hiRes: Boolean?,
    hiResSupported: Boolean,
    spatialBlocked: Boolean,
    dual: Boolean,
    autoAdded: Boolean,
    service: XposedService?,
    updateLe: (Boolean) -> Unit,
    disableDual: () -> Unit,
    setHiRes: (Boolean) -> Unit,
): ProtocolControl = key(address) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences(A2dpPreferences.PREFS_NAME, Context.MODE_PRIVATE) }
    var pending by remember { mutableStateOf<Selection?>(null) }
    var hiResTarget by remember { mutableStateOf<Boolean?>(null) }
    var failed by remember { mutableStateOf(false) }
    val history = remember(context, address) {
        val store = context.getSharedPreferences("oppopods_classic_codecs", Context.MODE_PRIVATE)
        ClassicCodecHistory(
            address,
            read = { store.getString(it, null) },
            write = { key, value -> store.edit().putString(key, value).apply() },
        )
    }
    val status = rememberAudioStatus(address.takeIf { connected })
    val le = rememberQuickLeControl(address, status, autoAdded, dual, connected && service != null, updateLe)
    LaunchedEffect(status?.activeMediaTransport(), status?.codecs) {
        history.record(status)
    }
    LaunchedEffect(hiResTarget, hiRes) {
        if (hiResTarget == null) return@LaunchedEffect
        if (hiResTarget != hiRes) {
            delay(20_000)
            failed = true
        }
        hiResTarget = null
    }
    LaunchedEffect(pending?.target) {
        if (pending == null) return@LaunchedEffect
        delay(35_000)
        pending = null
        failed = true
    }
    val ready = connected && service != null
    LaunchedEffect(pending, status, le?.busy, le?.enabled, le?.failed, hiRes, ready, dual) {
        val selection = pending ?: return@LaunchedEffect
        if (!ready || status == null || le?.busy == true) return@LaunchedEffect
        val target = selection.target
        if (le?.failed == true && selection.sent.any { it == ProtocolStep.START_LE || it == ProtocolStep.STOP_LE }) {
            pending = null
            failed = true
            return@LaunchedEffect
        }
        val step = AudioProtocol.next(target, status, hiRes, dual)
        if (step == ProtocolStep.SAVE_CODEC && step in selection.sent &&
            status.requestedCodecId == target.id && status.state in setOf(A2dpLockState.FAILED, A2dpLockState.UNSUPPORTED)) {
            pending = null
            failed = true
            return@LaunchedEffect
        }
        if (step == ProtocolStep.WAIT || step in selection.sent) return@LaunchedEffect
        if (step == ProtocolStep.CONFIRMED) {
            pending = null
            return@LaunchedEffect
        }
        if (step == ProtocolStep.UNAVAILABLE ||
            ((step == ProtocolStep.START_LE || step == ProtocolStep.STOP_LE) && le?.enabled != true)) {
            pending = null
            failed = true
            return@LaunchedEffect
        }
        // An old status can be received repeatedly while the firmware restarts.
        pending = selection.copy(sent = selection.sent + step)
        when (step) {
            ProtocolStep.START_LE, ProtocolStep.STOP_LE -> le?.change(step == ProtocolStep.START_LE)
            ProtocolStep.DISABLE_DUAL -> disableDual()
            ProtocolStep.DISABLE_HIRES -> setHiRes(false)
            ProtocolStep.SAVE_CODEC -> {
                val saved = A2dpPreferences.load(prefs)[address]
                val preference = saved?.takeIf { it.codecId == target.id } ?: A2dpPreference(codecId = target.id)
                A2dpPreferences.update(context, prefs, service, address, preference)
            }
        }
    }

    val busy = pending != null || hiResTarget != null || le?.busy == true
    val route = status?.activeMediaTransport()
    val audio = status?.takeIf { route != null }?.activeAudio()
    val targetName = pending?.target?.name
    val codec = audio?.let { listOfNotNull(it.codec, it.rateLabel).joinToString(" · ") }
    val summary = when {
        pending?.sent?.contains(ProtocolStep.DISABLE_DUAL) == true && (dual || status?.dualBlockingLe == true) ->
            stringResource(R.string.protocol_disabling_dual)
        targetName != null -> stringResource(R.string.protocol_switching, targetName)
        le?.busy == true -> le.summary
        hiResTarget != null -> stringResource(R.string.protocol_checking)
        failed -> listOfNotNull(codec, stringResource(R.string.quick_le_failed)).joinToString(" · ")
        codec != null -> codec
        else -> stringResource(R.string.a2dp_unknown)
    }
    val rows = if (status == null) emptyList() else AudioProtocol.options(status, history.codecs).map { option ->
        val selected = AudioProtocol.matches(option, status)
        val reason = when {
            selected && !AudioProtocol.canSelect(option, status) -> null
            !ready -> stringResource(R.string.quick_le_inactive)
            option.kind == ProtocolKind.LE && hiRes == null -> stringResource(R.string.protocol_checking)
            option.kind == ProtocolKind.LE && route != MediaTransport.A2DP -> stringResource(R.string.quick_le_inactive)
            option.kind == ProtocolKind.LE && status.lowEnergy?.available != true -> stringResource(R.string.quick_le_inactive)
            option.kind == ProtocolKind.LE && dual -> null
            option.kind == ProtocolKind.LE || le?.checked == true ->
                if (le?.enabled == true || busy) null else le?.summary ?: stringResource(R.string.quick_le_inactive)
            route != MediaTransport.A2DP || !status.canApply -> stringResource(R.string.quick_le_inactive)
            hiRes == null -> stringResource(R.string.protocol_checking)
            else -> null
        }
        ProtocolRow(option, selected, reason)
    }
    val hiResControl = if (hiResSupported && AudioProtocol.usesLhdc(status)) {
        val enabled = ready && !busy && AudioProtocol.canSetHiRes(status, hiResSupported, hiRes, hiRes != true, spatialBlocked)
        HiResControl(hiRes, enabled, spatialBlocked) { enable ->
            if (enabled && hiResTarget == null && pending == null &&
                AudioProtocol.canSetHiRes(status, hiResSupported, hiRes, enable, spatialBlocked)) {
                failed = false
                hiResTarget = enable
                setHiRes(enable)
            }
        }
    } else null
    ProtocolControl(summary, rows, hiResControl, busy,
        QuickLeAudio.blocksDual(status, pending?.target?.kind == ProtocolKind.LE || le?.busy == true)) { option ->
        if (pending == null && hiResTarget == null && !busy && status != null &&
            rows.any { it.option == option && it.reason == null } && AudioProtocol.canSelect(option, status)) {
            failed = false
            pending = Selection(option)
        }
    }
}

@Composable
internal fun AudioProtocolPage(
    padding: PaddingValues,
    control: ProtocolControl,
    onAdvanced: () -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding)) {
        SmallTitle(control.summary)
        AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
            Column(Modifier.selectableGroup()) {
                if (control.rows.isEmpty()) {
                    BasicComponent(title = stringResource(R.string.bluetooth_audio_no_selectable_config))
                }
                control.rows.forEach { row ->
                    val enabled = !control.busy && row.reason == null
                    val color = if (row.selected) MiuixTheme.colorScheme.primary
                        else MiuixTheme.colorScheme.onSurface.copy(alpha = if (enabled) 0.42f else 0.18f)
                    BasicComponent(
                        modifier = Modifier.semantics { selected = row.selected },
                        title = row.option.name,
                        summary = row.reason,
                        role = Role.RadioButton,
                        enabled = enabled,
                        onClick = { if (enabled) control.select(row.option) },
                        endActions = {
                            Canvas(Modifier.size(22.dp)) {
                                drawCircle(color, radius = 10.dp.toPx(), style = Stroke(2.dp.toPx()))
                                if (row.selected) drawCircle(color, radius = 5.5.dp.toPx())
                            }
                        },
                    )
                }
            }
        }
        control.hiRes?.let { hiRes ->
            Spacer(Modifier.height(12.dp))
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                if (hiRes.checked == null) {
                    BasicComponent(title = "Hi-Res", summary = stringResource(R.string.protocol_checking))
                } else {
                    SwitchPreference(
                        title = "Hi-Res",
                        checked = hiRes.checked,
                        enabled = hiRes.enabled,
                        summary = if (hiRes.spatialBlocked && !hiRes.checked)
                            stringResource(R.string.hi_res_audio_mutex_summary) else null,
                        onCheckedChange = hiRes.change,
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
            EarphoneFeatureLink(R.string.protocol_advanced, enabled = !control.busy, onOpen = onAdvanced)
        }
    }
}
