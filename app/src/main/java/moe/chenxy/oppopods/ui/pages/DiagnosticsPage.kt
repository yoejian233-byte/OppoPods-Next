package moe.chenxy.oppopods.ui.pages

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.libxposed.service.XposedService
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.ui.components.AppearanceAction
import moe.chenxy.oppopods.ui.components.AppearanceCard
import moe.chenxy.oppopods.ui.components.AppearancePage
import moe.chenxy.oppopods.ui.dialogs.RestartScope
import moe.chenxy.oppopods.ui.dialogs.RestartScopeDialog
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun DiagnosticsPage(
    service: XposedService?,
    bluetoothResponsive: Boolean,
    latestFeedbackId: String?,
    onFeedbackUploaded: (String) -> Unit,
    onOpenRfcommDebug: () -> Unit,
    showRestartScopeDialog: Boolean,
    restartingScopes: Boolean,
    onShowRestartScopeDialog: () -> Unit,
    onDismissRestartScopeDialog: () -> Unit,
    onRestartScopes: (List<String>) -> Unit,
    onBack: () -> Unit,
) {
    val appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
    AppearancePage(
        title = stringResource(R.string.diagnostics_title),
        onBack = onBack,
        overlay = {
            RestartScopeDialog(
                show = showRestartScopeDialog,
                scopes = restartScopeOptions,
                onDismissRequest = { if (!restartingScopes) onDismissRestartScopeDialog() },
                onConfirm = onRestartScopes,
            )
        },
    ) {
        item {
            SmallTitle(text = stringResource(R.string.diagnostics_compatibility))
            CompatibilityCard(service, bluetoothResponsive, appVersion, latestFeedbackId, onFeedbackUploaded)
        }
        item {
            SmallTitle(text = stringResource(R.string.diagnostics_versions))
            AppearanceCard {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    val unknown = stringResource(R.string.diagnostics_unknown)
                    VersionRow(stringResource(R.string.diagnostics_app_version), appVersion)
                    VersionRow(stringResource(R.string.diagnostics_system_version), Build.DISPLAY.ifBlank { unknown })
                    VersionRow(stringResource(R.string.diagnostics_android_version), "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                    VersionRow(stringResource(R.string.diagnostics_framework_version), lsposedVersion(service).ifBlank { unknown })
                    VersionRow(stringResource(R.string.diagnostics_device_model),
                        listOf(Build.MANUFACTURER, Build.MODEL).filter { it.isNotBlank() }.joinToString(" ").ifBlank { unknown })
                }
            }
        }
        item {
            SmallTitle(text = stringResource(R.string.diagnostics_tools))
            AppearanceCard {
                AppearanceAction(title = stringResource(R.string.diagnostics_rfcomm), onClick = onOpenRfcommDebug)
                AppearanceAction(
                    title = stringResource(R.string.restart_scope_title),
                    enabled = !restartingScopes,
                    onClick = onShowRestartScopeDialog,
                )
            }
        }
    }
}

@Composable
private fun VersionRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(0.40f), style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurface)
        Text(value, Modifier.weight(0.60f), style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
    }
}

internal fun lsposedVersion(service: XposedService?): String = runCatching {
    service?.let { "${it.frameworkName} ${it.frameworkVersion} (${it.frameworkVersionCode}), API ${it.apiVersion}" }.orEmpty()
}.getOrDefault("")

private val restartScopeOptions = listOf(
    RestartScope("com.android.bluetooth", "Bluetooth"),
    RestartScope("com.milink.service", "MiLink Service"),
    RestartScope("com.xiaomi.bluetooth", "Mi Bluetooth"),
    RestartScope("com.android.settings", "Settings"),
)
