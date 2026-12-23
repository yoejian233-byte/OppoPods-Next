package moe.chenxy.oppopods.ui.pages

import android.app.Application
import android.app.BroadcastOptions
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.hook.COMPAT_QUERY
import moe.chenxy.oppopods.runtime.CompatibilityReport
import moe.chenxy.oppopods.runtime.FeedbackDiagnostic
import moe.chenxy.oppopods.runtime.FeedbackFaults
import moe.chenxy.oppopods.runtime.HostContract
import moe.chenxy.oppopods.runtime.forHost
import moe.chenxy.oppopods.runtime.UpgradeJob
import moe.chenxy.oppopods.hook.HyperCompatibility
import moe.chenxy.oppopods.ui.components.AppearanceButton
import moe.chenxy.oppopods.ui.components.AppearanceCard
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.util.UUID

private val components = linkedMapOf(
    "com.android.bluetooth" to "系统蓝牙", "com.xiaomi.bluetooth" to "小米蓝牙",
    "com.milink.service" to "融合设备中心", "com.android.settings" to "系统设置",
)

private fun queryHost(context: Context, pkg: String, callback: (String, JsonObject, List<FeedbackDiagnostic>) -> Unit) {
    val receiver = object : ResultReceiver(Handler(Looper.getMainLooper())) {
        override fun onReceiveResult(resultCode: Int, data: Bundle?) {
            val process = data?.getString("process") ?: return
            if (resultCode != 0 || !HostContract.matchesProcess(pkg, process)) return
            val (label, kind) = when (process) {
                pkg -> "主进程" to "main"
                "$pkg:ui" -> "界面进程" to "ui"
                else -> "其他进程" to "other"
            }
            val revision = data.getString(HostContract.REV)
            val loaded = data.getString(HostContract.VERSION)
            val target = HostContract.revisions[pkg]
            val state = when {
                revision == null -> "旧版，未报告代码版本"
                revision == target -> "已加载 $loaded，兼容当前版本"
                else -> "已加载 $loaded，等待重载"
            }
            val hooks = data.getString("hooks").orEmpty().take(4096)
            val code = data.getInt(HostContract.CODE, -1).toLong()
            val diagnostics = FeedbackFaults.decode(data.getString(FeedbackFaults.RECEIPT))
                .filter { it.kind == "hook_error" || it.kind == "control_error" }
                .map { FeedbackDiagnostic(pkg, kind, it) }
            callback("$label\n$state\n$hooks", CompatibilityReport.receipt(kind, loaded, code, revision, target, hooks), diagnostics)
        }
    }
    val query = Intent(COMPAT_QUERY).setPackage(pkg).putExtra("reply", receiver.forHost())
        .addFlags(Intent.FLAG_RECEIVER_REGISTERED_ONLY or Intent.FLAG_RECEIVER_FOREGROUND)
    context.sendBroadcast(query, null, BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle())
}

@Composable
internal fun CompatibilityCard(
    service: XposedService?,
    responsive: Boolean,
    appVersion: String,
    latestFeedbackId: String?,
    onFeedbackUploaded: (String) -> Unit,
) {
    val context = LocalContext.current
    val major = HyperCompatibility.currentMajor
    var upgradeStatus by remember { mutableStateOf<String?>(null) }
    DisposableEffect(context) {
        val close = UpgradeJob.onStatus(context) { upgradeStatus = it }
        onDispose { close() }
    }
    var request by remember { mutableIntStateOf(0) }
    var scanning by remember { mutableStateOf(false) }
    var report by rememberSaveable { mutableStateOf("") }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    var feedbackReport by rememberSaveable { mutableStateOf("") }
    var feedbackRequestId by rememberSaveable { mutableStateOf("") }
    var preview by rememberSaveable { mutableStateOf(false) }
    var previewAfterScan by remember { mutableStateOf(false) }
    val submittedId = latestFeedbackId?.takeIf { it.removePrefix("OP-").equals(feedbackRequestId, ignoreCase = true) }
    val shareTitle = stringResource(R.string.diagnostics_share)
    LaunchedEffect(request) {
        if (request == 0) return@LaunchedEffect
        scanning = true
        report = ""
        feedbackReport = ""
        showDetails = false
        val scope = runCatching { service?.scope?.toSet() }.getOrNull()
        val versions = withContext(Dispatchers.IO) {
            components.keys.associateWith { pkg ->
                runCatching {
                    context.packageManager.getPackageInfo(pkg, 0)
                }.getOrNull()
            }
        }
        val replies = mutableMapOf<String, MutableSet<String>>()
        val receipts = mutableMapOf<String, MutableSet<JsonObject>>()
        val hostEvents = linkedSetOf<FeedbackDiagnostic>()
        val failed = mutableSetOf<String>()
        if (major != null) {
            components.keys.forEach { pkg ->
                runCatching {
                    queryHost(context, pkg) { details, receipt, diagnostics ->
                        replies.getOrPut(pkg) { sortedSetOf() }.add(details)
                        val hostReceipts = receipts.getOrPut(pkg) { linkedSetOf() }
                        if (hostReceipts.size < 4) {
                            hostReceipts.add(receipt)
                            hostEvents.addAll(diagnostics)
                        }
                    }
                }.onFailure {
                    failed.add(pkg)
                    FeedbackFaults.record("app_error", "compatibility_query", it)
                }
            }
            delay(1800)
        }
        report = buildString {
            appendLine("OppoPods $appVersion · " + lsposedVersion(service).ifBlank { "框架未连接" })
            upgradeStatus?.let { appendLine(it) }
            appendLine(Build.MANUFACTURER + " " + Build.MODEL + " · API " + Build.VERSION.SDK_INT)
            appendLine(Build.VERSION.INCREMENTAL)
            appendLine(if (responsive) "蓝牙服务已响应" else "暂未收到蓝牙服务响应")
            components.forEach { (pkg, title) ->
                val state = when {
                    scope == null -> "作用域未知"
                    pkg in scope -> "已勾选"
                    else -> "未勾选"
                }
                val version = versions[pkg]?.let { "${it.versionName.orEmpty()} (${it.longVersionCode})" }
                appendLine("\n$title · $state · " + (version ?: "未找到或不可见"))
                appendLine(when {
                    major == null -> "未在支持范围内，未请求"
                    pkg in failed -> "请求失败"
                    else -> replies[pkg]?.joinToString("\n") ?: "未收到回执"
                })
            }
        }.trimEnd()
        val appEvents = withContext(Dispatchers.IO) {
            FeedbackFaults.appEvents(context.applicationContext as Application)
        }
        feedbackReport = CompatibilityReport.encode(
            appVersion = BuildConfig.VERSION_NAME,
            appVersionCode = BuildConfig.VERSION_CODE.toLong(),
            manufacturer = Build.MANUFACTURER,
            model = Build.MODEL,
            rom = Build.VERSION.INCREMENTAL,
            androidSdk = Build.VERSION.SDK_INT,
            hyperOsMajor = major,
            frameworkVersion = runCatching { service?.frameworkVersion }.getOrNull(),
            frameworkApi = runCatching { service?.apiVersion }.getOrNull(),
            bluetoothResponsive = responsive,
            components = components.keys.map { pkg ->
                val hostReceipts = receipts[pkg].orEmpty()
                val state = when {
                    major == null -> "unsupported"
                    pkg in failed -> "send_failed"
                    hostReceipts.isEmpty() -> "no_reply"
                    else -> "replied"
                }
                CompatibilityReport.component(pkg, versions[pkg]?.versionName, versions[pkg]?.longVersionCode,
                    scope?.contains(pkg), state, hostReceipts)
            },
            diagnostics = appEvents + hostEvents,
        )
        feedbackRequestId = UUID.randomUUID().toString().replace("-", "")
        scanning = false
        if (previewAfterScan) {
            previewAfterScan = false
            preview = true
        }
    }
    AppearanceCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = if (major != null) stringResource(R.string.diagnostics_supported, major)
                    else stringResource(R.string.diagnostics_unsupported),
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            upgradeStatus?.let {
                Text(it, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            }
            latestFeedbackId?.let { id ->
                Text(stringResource(R.string.diagnostics_latest_feedback, id), color = MiuixTheme.colorScheme.onSurface)
                AppearanceButton(
                    text = stringResource(R.string.feedback_copy_number),
                    onClick = {
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("OppoPods", id))
                    },
                    colors = ButtonDefaults.textButtonColors(),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val checkAction = when {
                    scanning -> R.string.diagnostics_checking
                    feedbackReport.isEmpty() -> R.string.diagnostics_check
                    else -> R.string.diagnostics_check_again
                }
                AppearanceButton(
                    text = stringResource(checkAction),
                    enabled = !scanning,
                    onClick = { request++ },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors(),
                )
                AppearanceButton(
                    text = stringResource(R.string.feedback_preview),
                    enabled = !scanning,
                    onClick = {
                        if (feedbackReport.isEmpty()) {
                            previewAfterScan = true
                            request++
                        } else {
                            preview = true
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
            if (report.isNotEmpty() && !scanning) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppearanceButton(
                        text = stringResource(if (showDetails) R.string.diagnostics_hide_details else R.string.diagnostics_show_details),
                        onClick = { showDetails = !showDetails },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColors(),
                    )
                    AppearanceButton(
                        text = shareTitle,
                        onClick = {
                            val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                            context.startActivity(Intent.createChooser(share, shareTitle))
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColors(),
                    )
                }
                if (showDetails) {
                    Text(report, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurface)
                    Text(stringResource(R.string.diagnostics_receipt_note), style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
        }
    }
    if (feedbackReport.isNotEmpty()) {
        key(feedbackRequestId) {
            FeedbackReportDialog(
                show = preview,
                requestId = feedbackRequestId,
                report = feedbackReport,
                feedbackId = submittedId,
                onUploaded = { id ->
                    onFeedbackUploaded(id)
                    preview = false
                },
                onDismiss = { preview = false },
            )
        }
    }
}
