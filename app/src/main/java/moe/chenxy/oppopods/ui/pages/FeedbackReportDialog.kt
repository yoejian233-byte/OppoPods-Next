package moe.chenxy.oppopods.ui.pages

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.chenxy.oppopods.BuildConfig
import moe.chenxy.oppopods.R
import moe.chenxy.oppopods.runtime.CompatibilityReport
import moe.chenxy.oppopods.runtime.FeedbackUpload
import moe.chenxy.oppopods.ui.components.AppearanceButton
import moe.chenxy.oppopods.ui.components.AppearanceDialog
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.io.IOException
import java.net.URI

@Composable
internal fun FeedbackReportDialog(
    show: Boolean,
    requestId: String,
    report: String,
    feedbackId: String?,
    onUploaded: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    var uploading by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var uploadError by remember { mutableStateOf<String?>(null) }
    var exportMessage by remember { mutableStateOf<String?>(null) }
    val origin = BuildConfig.FEEDBACK_ORIGIN
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) {
            exporting = false
        } else {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val stream = context.contentResolver.openOutputStream(uri)
                            ?: throw IOException("Report destination unavailable")
                        stream.use { it.write(report.toByteArray(Charsets.UTF_8)) }
                    }
                    exportMessage = resources.getString(R.string.feedback_exported)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    exportMessage = resources.getString(R.string.feedback_export_failed)
                } finally {
                    exporting = false
                }
            }
        }
    }

    AppearanceDialog(
        show = show,
        title = stringResource(R.string.feedback_preview_title),
        summary = if (feedbackId == null) stringResource(R.string.feedback_preview_summary)
            else stringResource(R.string.feedback_number, feedbackId),
        onDismissRequest = { if (!uploading && !exporting) onDismiss() },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(remember(report) { CompatibilityReport.preview(report) },
                Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState()),
                fontSize = MiuixTheme.textStyles.body2.fontSize)
            if (feedbackId == null) {
                if (origin.isBlank()) {
                    Text(stringResource(R.string.feedback_no_service))
                } else {
                    Text(stringResource(R.string.feedback_destination, URI(origin).host),
                        fontSize = MiuixTheme.textStyles.body2.fontSize)
                }
            }
            uploadError?.let { Text(it, color = MiuixTheme.colorScheme.error) }
            exportMessage?.let { Text(it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AppearanceButton(
                    text = stringResource(R.string.feedback_export),
                    enabled = !exporting && !uploading,
                    onClick = {
                        exporting = true
                        exportMessage = null
                        try {
                            export.launch("OppoPods-feedback.json")
                        } catch (_: Exception) {
                            exporting = false
                            exportMessage = resources.getString(R.string.feedback_picker_failed)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColors(),
                )
                if (feedbackId == null) {
                    AppearanceButton(
                        text = stringResource(if (uploading) R.string.feedback_uploading else R.string.feedback_upload),
                        enabled = origin.isNotBlank() && !uploading && !exporting,
                        onClick = {
                            uploading = true
                            uploadError = null
                            scope.launch {
                                val id = try {
                                    withContext(Dispatchers.IO) {
                                        FeedbackUpload.submit(URI("$origin/v1/reports").toURL(), requestId, report)
                                    }
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (rejected: FeedbackUpload.Rejected) {
                                    uploadError = when (rejected.status) {
                                        409 -> resources.getString(R.string.feedback_number_conflict)
                                        429 -> resources.getString(R.string.feedback_rate_limited)
                                        else -> resources.getString(R.string.feedback_http_failed, rejected.status)
                                    }
                                    null
                                } catch (_: Exception) {
                                    uploadError = resources.getString(R.string.feedback_no_receipt)
                                    null
                                } finally {
                                    uploading = false
                                }
                                if (id != null) onUploaded(id)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        colors = ButtonDefaults.textButtonColorsPrimary(),
                    )
                }
            }
        }
    }
}
