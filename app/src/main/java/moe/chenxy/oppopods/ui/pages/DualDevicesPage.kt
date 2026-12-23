package moe.chenxy.oppopods.ui.pages

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.bluetooth.QuickLeAudio
import moe.chenxy.oppopods.pods.PreferredDeviceState
import moe.chenxy.oppopods.pods.SourceDevice
import moe.chenxy.oppopods.pods.Tier1Capabilities
import moe.chenxy.oppopods.ui.isDualDeviceControlEnabled
import moe.chenxy.oppopods.ui.components.AppearanceButton
import moe.chenxy.oppopods.ui.components.AppearanceCard
import moe.chenxy.oppopods.ui.components.AppearanceDialog
import moe.chenxy.oppopods.ui.components.AppearanceDropdown
import moe.chenxy.oppopods.ui.components.AppearanceItemMargin
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun DualDevicePreference(
    checked: Boolean,
    controlsEnabled: Boolean,
    blockedByLe: Boolean,
    change: (Boolean) -> Unit,
) {
    SwitchPreference(
        title = stringResource(R.string.dual_device_connection),
        summary = stringResource(when {
            checked -> R.string.enabled
            blockedByLe -> R.string.dual_device_le_conflict
            else -> R.string.off
        }),
        checked = checked,
        enabled = controlsEnabled && QuickLeAudio.canToggleDual(checked, blockedByLe),
        onCheckedChange = change,
    )
}

/**
 * Second-tier dual-device management: the list comes from `0x0112` / push `0x0204 [06]`,
 * switching uses `0x0429`, and the preferred device uses `0x0429 04 …` / `0x0132 02`.
 */
@Composable
internal fun DualDevicesPage(
    contentPadding: PaddingValues,
    connected: Boolean,
    devices: List<SourceDevice>,
    devicesKnown: Boolean,
    multiDeviceControlSupported: Boolean?,
    lastError: Int?,
    preferredDevice: PreferredDeviceState,
    autoSwitchLink: Boolean,
    autoSwitchAcknowledged: Boolean?,
    priorityUnavailable: Boolean,
    dualDeviceConnection: Boolean,
    blockedByLe: Boolean,
    dualDeviceSupported: Boolean,
    tier1Capabilities: Tier1Capabilities = Tier1Capabilities(),
    onToggleDualDevice: (Boolean) -> Unit,
    onToggleAutoSwitchLink: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onConnectDevice: (String) -> Unit,
    onDisconnectDevice: (String) -> Unit,
    onForgetDevice: (String) -> Unit,
    onSetPreferredDevice: (String?) -> Unit,
) {
    var pendingForget by remember { mutableStateOf<SourceDevice?>(null) }
    val controlsEnabled = connected
    val effectiveMultiDeviceControlSupported = if (tier1Capabilities.multiDeviceControlSupported) {
        multiDeviceControlSupported
    } else {
        false
    }
    val managementEnabled = isDualDeviceControlEnabled(
        connected = controlsEnabled,
        tier1Capabilities = tier1Capabilities,
        runtimeControlSupported = multiDeviceControlSupported,
    )
    val showPreferredDropdown = tier1Capabilities.priorityDeviceSupported && !priorityUnavailable &&
        effectiveMultiDeviceControlSupported != false && devices.isNotEmpty()
    val hasTopControls = dualDeviceSupported ||
        tier1Capabilities.autoSwitchLinkSupported ||
        showPreferredDropdown

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding),
    ) {
        if (hasTopControls) {
            SmallTitle(text = stringResource(R.string.dual_devices_page_title))
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                if (dualDeviceSupported) {
                    DualDevicePreference(dualDeviceConnection, controlsEnabled, blockedByLe, onToggleDualDevice)
                }
                if (tier1Capabilities.autoSwitchLinkSupported) {
                    SwitchPreference(
                        title = stringResource(R.string.auto_switch_link_title),
                        summary = stringResource(
                            when (autoSwitchAcknowledged) {
                                null -> R.string.auto_switch_link_unset
                                false -> R.string.auto_switch_link_unconfirmed
                                true -> R.string.auto_switch_link_summary
                            },
                        ),
                        checked = autoSwitchLink,
                        enabled = controlsEnabled,
                        onCheckedChange = onToggleAutoSwitchLink,
                    )
                }
                if (showPreferredDropdown) {
                    val preferredCandidates = devices.filterNot { it.address.equals(preferredDevice.address, ignoreCase = true) } +
                        devices.filter { it.address.equals(preferredDevice.address, ignoreCase = true) }
                    val names = buildList {
                        add(stringResource(R.string.dual_device_preferred_auto))
                        preferredCandidates.forEach { add(it.name.ifBlank { it.address }) }
                    }
                    val selected = preferredCandidates.indexOfFirst {
                        it.address.equals(preferredDevice.address, ignoreCase = true)
                    }
                    AppearanceDropdown(
                        title = stringResource(R.string.dual_device_preferred_title),
                        summary = if (!preferredDevice.known) stringResource(R.string.dual_device_preferred_unknown)
                        else preferredDevice.address?.let { address ->
                            val name = devices.firstOrNull {
                                it.address.equals(address, ignoreCase = true)
                            }?.name?.ifBlank { address } ?: address
                            stringResource(R.string.dual_device_preferred_summary, name)
                        } ?: stringResource(R.string.dual_device_preferred_auto),
                        items = names,
                        selectedIndex = when {
                            !preferredDevice.known -> -1
                            selected >= 0 -> selected + 1
                            preferredDevice.address == null -> 0
                            else -> -1
                        },
                        insideMargin = AppearanceItemMargin,
                        enabled = managementEnabled,
                        onSelectedIndexChange = { index ->
                            if (index == 0) onSetPreferredDevice(null)
                            else preferredCandidates.getOrNull(index - 1)?.let { onSetPreferredDevice(it.address) }
                        },
                    )
                }
            }
        }

        SmallTitle(text = stringResource(R.string.dual_devices_title))
        if (!devicesKnown || devices.isEmpty()) {
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp)) {
                Text(
                    text = stringResource(
                        if (devicesKnown) R.string.dual_devices_empty else R.string.dual_devices_loading,
                    ),
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                )
                AppearanceButton(
                    text = stringResource(R.string.dual_devices_refresh),
                    onClick = onRefresh,
                    enabled = controlsEnabled,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        } else {
            devices.forEach { device ->
                AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = device.name.ifBlank { device.address },
                            style = MiuixTheme.textStyles.headline1,
                        )
                        Text(
                            text = buildString {
                                append(
                                    stringResource(
                                        if (device.connected) R.string.dual_device_state_connected
                                        else R.string.dual_device_state_disconnected,
                                    ),
                                )
                                append(" · ")
                                append(device.address)
                            },
                            style = MiuixTheme.textStyles.body2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                        val badges = buildList {
                            if (device.currentHost) add(stringResource(R.string.dual_device_badge_this))
                            if (device.mainAudio) add(stringResource(R.string.dual_device_badge_audio))
                            if (device.playing) add(stringResource(R.string.dual_device_badge_playing))
                            if (device.address.equals(preferredDevice.address, ignoreCase = true)) {
                                add(stringResource(R.string.dual_device_badge_preferred))
                            }
                        }
                        if (badges.isNotEmpty()) {
                            Text(
                                text = badges.joinToString(" · "),
                                style = MiuixTheme.textStyles.body2,
                                color = MiuixTheme.colorScheme.primary,
                            )
                        }
                        if (!device.currentHost && effectiveMultiDeviceControlSupported != false) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (device.connected) {
                                    AppearanceButton(
                                        text = stringResource(R.string.dual_device_disconnect),
                                        onClick = { onDisconnectDevice(device.address) },
                                        enabled = managementEnabled,
                                        colors = ButtonDefaults.textButtonColors(),
                                        modifier = Modifier.weight(1f),
                                    )
                                } else {
                                    AppearanceButton(
                                        text = stringResource(R.string.dual_device_connect),
                                        onClick = { onConnectDevice(device.address) },
                                        enabled = managementEnabled && !blockedByLe,
                                        colors = ButtonDefaults.textButtonColorsPrimary(),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (managementEnabled && tier1Capabilities.priorityDeviceSupported && !priorityUnavailable) {
                                    AppearanceButton(
                                        text = stringResource(R.string.dual_device_set_preferred),
                                        onClick = { onSetPreferredDevice(device.address) },
                                        enabled = device.connected,
                                        colors = ButtonDefaults.textButtonColors(),
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                            }
                            if (!device.connected && tier1Capabilities.unpairDeviceSupported) {
                                AppearanceButton(
                                    text = stringResource(R.string.dual_device_forget),
                                    onClick = { pendingForget = device },
                                    enabled = managementEnabled,
                                    colors = ButtonDefaults.textButtonColors(),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                AppearanceButton(
                    text = stringResource(R.string.dual_devices_refresh),
                    onClick = onRefresh,
                    enabled = controlsEnabled,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }

        if (effectiveMultiDeviceControlSupported == false) {
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text(
                    text = stringResource(R.string.dual_device_control_unsupported),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        if (lastError != null) {
            AppearanceCard(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                Text(
                    text = stringResource(R.string.dual_device_error, lastError),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.error,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
        Text(
            text = stringResource(R.string.dual_device_hint),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
        )
        if (tier1Capabilities.autoSwitchLinkSupported) Text(
            text = stringResource(R.string.auto_switch_link_hint),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 0.dp),
        )
    }

    val forgetTarget = pendingForget?.let { requested ->
        devices.firstOrNull { it.address.equals(requested.address, ignoreCase = true) && !it.connected && !it.currentHost }
    }
    val canForget = forgetTarget != null && managementEnabled && tier1Capabilities.unpairDeviceSupported
    LaunchedEffect(canForget, pendingForget) {
        if (!canForget) pendingForget = null
    }
    if (canForget && forgetTarget != null) {
        AppearanceDialog(
            show = true,
            title = stringResource(R.string.dual_device_forget),
            summary = forgetTarget.name.ifBlank { forgetTarget.address },
            onDismissRequest = { pendingForget = null },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                AppearanceButton(
                    text = stringResource(R.string.dual_device_forget),
                    onClick = {
                        onForgetDevice(forgetTarget.address)
                        pendingForget = null
                    },
                    colors = ButtonDefaults.textButtonColors(),
                    modifier = Modifier.fillMaxWidth(),
                )
                AppearanceButton(
                    text = stringResource(R.string.cancel),
                    onClick = { pendingForget = null },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
