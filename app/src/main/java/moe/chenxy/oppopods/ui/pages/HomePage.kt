package moe.chenxy.oppopods.ui.pages

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.libxposed.service.XposedService
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.ui.components.AppearanceAction
import moe.chenxy.oppopods.ui.components.AppearanceCard
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun HomePage(
    xposedService: XposedService?,
    bluetoothServiceResponsive: Boolean,
    bluetoothEnabled: Boolean,
    bondedDeviceCount: Int,
    onBluetoothStatusClick: () -> Unit,
    onPairedBluetoothClick: () -> Unit,
    onOpenDiagnostics: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    bottomContentPadding: Dp = 16.dp,
) {
    val hasScopes = remember(xposedService) {
        runCatching { xposedService?.scope?.containsAll(requiredBluetoothScopes) == true }.getOrDefault(false)
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            modifier = Modifier.widthIn(max = 640.dp).fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = contentPadding.calculateTopPadding() + 8.dp,
                bottom = bottomContentPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            item {
                ModuleStatusCard(xposedService != null, hasScopes, bluetoothServiceResponsive)
            }
            item {
                SmallTitle(text = stringResource(R.string.home_bluetooth))
                AppearanceCard {
                    AppearanceAction(
                        title = stringResource(R.string.home_bluetooth_status),
                        summary = stringResource(if (bluetoothEnabled) R.string.home_bluetooth_on else R.string.home_bluetooth_off),
                        onClick = onBluetoothStatusClick,
                    )
                    AppearanceAction(
                        title = stringResource(R.string.home_paired_devices),
                        summary = pluralStringResource(R.plurals.home_paired_count, bondedDeviceCount, bondedDeviceCount),
                        onClick = onPairedBluetoothClick,
                    )
                }
            }
            item {
                AppearanceCard {
                    AppearanceAction(
                        title = stringResource(R.string.diagnostics_title),
                        summary = stringResource(R.string.diagnostics_home_summary),
                        onClick = onOpenDiagnostics,
                    )
                }
            }
        }
    }
}

private val requiredBluetoothScopes = setOf("com.android.bluetooth", "com.xiaomi.bluetooth")

@Composable
private fun ModuleStatusCard(frameworkConnected: Boolean, hasScopes: Boolean, responsive: Boolean) {
    val title = when {
        !frameworkConnected -> R.string.home_waiting_framework
        !hasScopes -> R.string.home_scope_disabled
        !responsive -> R.string.home_module_unresponsive
        else -> R.string.home_module_ready
    }
    val accent = when {
        !frameworkConnected || !hasScopes -> MiuixTheme.colorScheme.error
        !responsive -> Color(0xFFD28A20)
        else -> Color(0xFF28A46C)
    }
    AppearanceCard {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 19.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(42.dp).background(accent.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
                Box(Modifier.size(12.dp).background(accent, CircleShape))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(R.string.home_module_status), style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                Text(stringResource(title), style = MiuixTheme.textStyles.headline1, fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.onSurface)
            }
        }
    }
}
