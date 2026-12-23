package moe.chenxy.oppopods.ui.components

import android.content.Context
import android.media.AudioManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.pods.WearState
import moe.chenxy.oppopods.pods.WearStatus
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun isPhoneCallActive(context: Context): Boolean {
    val audio = context.getSystemService(AudioManager::class.java) ?: return false
    return audio.mode == AudioManager.MODE_IN_CALL || audio.mode == AudioManager.MODE_IN_COMMUNICATION
}

internal fun isAnyEarbudWearing(wearStatus: WearStatus): Boolean =
    wearStatus.left == WearState.WEARING || wearStatus.right == WearState.WEARING

@Composable
internal fun FindDeviceDialog(
    show: Boolean,
    ringing: Boolean,
    starting: Boolean = false,
    wearingBlocked: Boolean,
    inCallBlocked: Boolean,
    onSetRinging: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val canStop = ringing || starting
    AppearanceDialog(
        show = show,
        title = stringResource(R.string.find_device_title),
        summary = stringResource(R.string.find_device_dialog_hint),
        onDismissRequest = onDismiss,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!canStop && wearingBlocked) {
                Text(
                    text = stringResource(R.string.find_device_warning_in_ear),
                    color = MiuixTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            } else if (!canStop && inCallBlocked) {
                Text(
                    text = stringResource(R.string.find_device_warning_in_call),
                    color = MiuixTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
            }
            AppearanceButton(
                text = stringResource(if (canStop) R.string.find_device_action_stop else R.string.find_device_action_play),
                enabled = canStop || (!wearingBlocked && !inCallBlocked),
                onClick = { onSetRinging(!canStop) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
            AppearanceButton(
                text = stringResource(R.string.ear_control_cancel),
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColors(),
            )
        }
    }
}
