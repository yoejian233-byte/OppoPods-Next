package moe.chenxy.oppopods.ui.components

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.bluetooth.*
import moe.chenxy.oppopods.config.ConfigManager

internal data class QuickLeControl(
    val checked: Boolean,
    val enabled: Boolean,
    val summary: String,
    val busy: Boolean,
    val failed: Boolean,
    val change: (Boolean) -> Unit,
)

@Composable
internal fun rememberQuickLeControl(
    address: String,
    status: A2dpStatus?,
    autoAdded: Boolean,
    dualEnabled: Boolean,
    serviceReady: Boolean,
    select: (Boolean) -> Unit,
): QuickLeControl? {
    val context = LocalContext.current
    val state = status?.lowEnergy
    var pending by remember(address) { mutableStateOf<AudioParameterCommand?>(null) }
    var submitted by remember(address) { mutableStateOf(false) }
    var requiredRevision by remember(address) { mutableLongStateOf(0L) }
    var accepted by remember(address) { mutableStateOf(false) }
    var failed by remember(address) { mutableStateOf(false) }
    val currentSelect by rememberUpdatedState(select)

    fun refresh() {
        context.sendBroadcast(Intent(ACTION_QUERY_A2DP_STATUS).apply {
            setPackage("com.android.bluetooth")
            putExtra(EXTRA_A2DP_ADDRESS, address)
        })
    }

    DisposableEffect(context, address) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getStringExtra(EXTRA_A2DP_ADDRESS) != address) return
                val raw = intent.getStringExtra(EXTRA_AUDIO_PARAMETER_COMMAND) ?: return
                val reply = runCatching { Json.decodeFromString<AudioParameterReply>(raw) }.getOrNull() ?: return
                if (reply.id != pending?.id) return
                accepted = reply.result == AudioParameterResult.SUBMITTED
                if (!accepted) {
                    failed = true
                    pending = null
                }
                refresh()
            }
        }
        context.registerReceiver(receiver, IntentFilter(ACTION_AUDIO_PARAMETER_RESULT),
            "android.permission.BLUETOOTH_PRIVILEGED", null, Context.RECEIVER_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }

    // Wait for the Bluetooth process to observe the per-device opt-in, not a fixed sleep.
    LaunchedEffect(pending?.id, state?.managed, state?.configRevision) {
        val cmd = pending ?: return@LaunchedEffect
        if (submitted || !QuickLeAudio.confirmed(state, requiredRevision)) return@LaunchedEffect
        submitted = true
        context.sendBroadcast(Intent(ACTION_CHANGE_AUDIO_PARAMETERS).apply {
            setPackage("com.android.bluetooth")
            putExtra(EXTRA_A2DP_ADDRESS, address)
            putExtra(EXTRA_AUDIO_PARAMETER_COMMAND, Json.encodeToString(cmd))
        }, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
    }
    LaunchedEffect(pending?.id, submitted) {
        val cmd = pending ?: return@LaunchedEffect
        val limit = if (submitted) QuickLeAudio.TIMEOUT_MS + 4500 else 5000L
        val start = SystemClock.elapsedRealtime()
        var retries = 0
        while (SystemClock.elapsedRealtime() - start < limit) {
            delay(if (submitted) 800 else 350)
            // A dropped config delivery can be retried. Never replay the actual switch.
            if (!submitted && retries < 2 && SystemClock.elapsedRealtime() - start >= (retries + 1) * 1500L) {
                ConfigManager.syncLeAudio(context)
                retries++
            }
            refresh()
        }
        if (pending?.id == cmd.id) {
            if (!submitted && cmd.lowEnergy == true && address in ConfigManager.current().leAudio.quickAdded) {
                currentSelect(false)
            }
            failed = true
            pending = null
        }
    }
    LaunchedEffect(state, pending?.id, accepted, autoAdded) {
        if (state == null || state.switchingTo != null) return@LaunchedEffect
        val request = pending
        if (request != null && accepted && state.enabled == request.lowEnergy && !state.failed) {
            pending = null
        }
        if (QuickLeAudio.shouldRemoveQuickEntry(autoAdded, state, pending != null)) currentSelect(false)
    }
    if (state == null) return null
    val target = state.switchingTo ?: pending?.lowEnergy
    val audio = status.activeAudio()
    val blocked = !state.enabled && (dualEnabled || status.dualBlockingLe)
    val summary = when {
        target == true -> stringResource(R.string.quick_le_starting)
        target == false -> stringResource(R.string.quick_le_stopping)
        blocked && dualEnabled -> stringResource(R.string.quick_le_dual_conflict)
        blocked -> stringResource(R.string.quick_le_dual_checking)
        failed || state.failed -> stringResource(R.string.quick_le_failed)
        !serviceReady || !state.available -> stringResource(R.string.quick_le_inactive)
        state.enabled && status.leAudio?.active != true -> stringResource(R.string.quick_le_waiting)
        audio != null -> stringResource(R.string.quick_le_codec, listOfNotNull(audio.codec, audio.rateLabel).joinToString(" · "))
        else -> stringResource(R.string.quick_le_hint)
    }
    return QuickLeControl(state.enabled, serviceReady && state.available && target == null && !blocked,
        summary, target != null, failed || state.failed) { enable ->
        if (!blocked && pending == null && enable != state.enabled) {
            failed = false
            accepted = false
            submitted = false
            pending = AudioParameterCommand(SystemClock.elapsedRealtimeNanos(), lowEnergy = enable)
            val local = ConfigManager.current().leAudio
            if (!state.managed || !local.enabled || address !in local.deviceAddresses) currentSelect(true)
            requiredRevision = ConfigManager.current().leAudio.revision
            refresh()
        }
    }
}
