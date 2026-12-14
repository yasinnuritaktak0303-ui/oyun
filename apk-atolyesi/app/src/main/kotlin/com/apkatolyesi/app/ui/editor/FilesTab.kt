package com.apkatolyesi.app.ui.editor

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.apkatolyesi.app.R
import com.apkatolyesi.app.data.WebFileInfo
import com.apkatolyesi.app.ui.common.ConfirmDialog
import com.apkatolyesi.app.ui.common.NoticeCard
import com.apkatolyesi.app.ui.common.NoticeKind
import com.apkatolyesi.app.ui.common.SectionCard
import com.apkatolyesi.app.ui.common.formatBytes
import com.apkatolyesi.core.offline.ExternalResource

private enum class PendingImport { HTML, ZIP }

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FilesTab(
    files: List<WebFileInfo>,
    offline: OfflineState,
    onImportHtml: (android.net.Uri) -> Unit,
    onImportZip: (android.net.Uri) -> Unit,
    onOpenFile: (String) -> Unit,
    onScan: () -> Unit,
    onBundle: () -> Unit,
) {
    var confirm by remember { mutableStateOf<PendingImport?>(null) }
    val htmlPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(onImportHtml) }
    val zipPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(onImportZip) }

    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val cardModifier = Modifier.widthIn(max = 720.dp)
        SectionCard(stringResource(R.string.files_import), cardModifier) {
            Text(stringResource(R.string.files_import_info), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { confirm = PendingImport.HTML }) {
                    Icon(painterResource(R.drawable.ic_file), contentDescription = null)
                    Text(stringResource(R.string.files_import_html), modifier = Modifier.padding(start = 8.dp))
                }
                Button(onClick = { confirm = PendingImport.ZIP }) {
                    Icon(painterResource(R.drawable.ic_folder), contentDescription = null)
                    Text(stringResource(R.string.files_import_zip), modifier = Modifier.padding(start = 8.dp))
                }
            }
        }

        SectionCard(stringResource(R.string.offline_title), cardModifier) {
            Text(stringResource(R.string.offline_info), style = MaterialTheme.typography.bodyMedium)
            when {
                offline.running -> {
                    Text(stringResource(R.string.offline_progress, offline.done, offline.total), style = MaterialTheme.typography.bodySmall)
                    LinearProgressIndicator(
                        progress = { if (offline.total == 0) 0f else offline.done.toFloat() / offline.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(offline.currentUrl, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                offline.found != null -> {
                    if (offline.found.isEmpty()) {
                        Text(stringResource(R.string.offline_none_found), style = MaterialTheme.typography.bodyMedium)
                    } else {
                        Text(stringResource(R.string.offline_found, offline.found.size), style = MaterialTheme.typography.labelLarge)
                        offline.found.forEach { ResourceLine(it) }
                        Button(onClick = onBundle) {
                            Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                            Text(stringResource(R.string.offline_download), modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
                else -> OutlinedButton(onClick = onScan, enabled = !offline.scanning) {
                    Text(stringResource(R.string.offline_scan))
                }
            }
            if (offline.finished) {
                if (offline.downloaded.isNotEmpty()) {
                    NoticeCard(stringResource(R.string.offline_downloaded, offline.downloaded.size), NoticeKind.INFO) {
                        offline.downloaded.forEach { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                    }
                }
                if (offline.failed.isNotEmpty()) {
                    NoticeCard(stringResource(R.string.offline_failed_list, offline.failed.size), NoticeKind.ERROR) {
                        offline.failed.forEach { (url, reason) ->
                            Text("$url\n→ $reason", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        }
                    }
                }
                if (offline.downloaded.isEmpty() && offline.failed.isEmpty()) {
                    Text(stringResource(R.string.offline_none_found), style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedButton(onClick = onScan) { Text(stringResource(R.string.offline_scan_again)) }
            }
        }

        SectionCard(stringResource(R.string.files_list, files.size, formatBytes(files.sumOf { it.size })), cardModifier) {
            files.forEach { file ->
                Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        file.path,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(formatBytes(file.size), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp))
                    if (isEditable(file.path)) {
                        androidx.compose.material3.TextButton(onClick = { onOpenFile(file.path) }) { Text(stringResource(R.string.action_edit)) }
                    }
                }
            }
        }
    }

    confirm?.let { pending ->
        ConfirmDialog(
            title = stringResource(R.string.files_replace_title),
            text = stringResource(R.string.files_replace_message),
            confirmText = stringResource(R.string.action_continue),
            onConfirm = {
                confirm = null
                when (pending) {
                    PendingImport.HTML -> htmlPicker.launch(arrayOf("text/html", "text/plain", "application/xhtml+xml", "application/octet-stream"))
                    PendingImport.ZIP -> zipPicker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
                }
            },
            onDismiss = { confirm = null },
        )
    }
}

@Composable
private fun ResourceLine(resource: ExternalResource) {
    val kind = when (resource.kind) {
        ExternalResource.Kind.SCRIPT -> "JS"
        ExternalResource.Kind.STYLESHEET -> "CSS"
        ExternalResource.Kind.OTHER_LINK -> "LINK"
    }
    Text("[$kind] ${resource.url}", style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, maxLines = 2, overflow = TextOverflow.Ellipsis)
}
