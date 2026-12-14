package com.apkatolyesi.app.ui.keys

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkatolyesi.app.R
import com.apkatolyesi.app.data.KeyInfo
import com.apkatolyesi.app.data.KeyType
import com.apkatolyesi.app.ui.common.BackTopBar
import com.apkatolyesi.app.ui.common.ConfirmDialog
import com.apkatolyesi.app.ui.common.InfoRow
import com.apkatolyesi.app.ui.common.MessageEffect
import com.apkatolyesi.app.ui.common.NewPasswordDialog
import com.apkatolyesi.app.ui.common.NoticeCard
import com.apkatolyesi.app.ui.common.NoticeKind
import com.apkatolyesi.app.ui.common.PasswordField
import com.apkatolyesi.app.ui.common.ProgressDialog
import com.apkatolyesi.app.ui.common.SectionCard
import com.apkatolyesi.app.ui.common.TextInput
import java.text.DateFormat
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeysScreen(onBack: () -> Unit, viewModel: KeysViewModel = hiltViewModel()) {
    val infos by viewModel.infos.collectAsStateWithLifecycle()
    val backupConfirmed by viewModel.backupConfirmed.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val aliasRequest by viewModel.aliasRequest.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessageEffect(viewModel.messages, snackbar)

    // Dışa aktarma: önce şifre, sonra hedef dosya.
    var exportType by remember { mutableStateOf<KeyType?>(null) }
    var exportPassword by remember { mutableStateOf<CharArray?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-pkcs12")) { uri ->
        val type = exportType
        val password = exportPassword
        exportType = null
        exportPassword = null
        if (uri != null && type != null && password != null) viewModel.export(type, password, uri) else password?.fill(' ')
    }
    var askExportPassword by remember { mutableStateOf<KeyType?>(null) }

    var pemType by remember { mutableStateOf<KeyType?>(null) }
    val pemLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-pem-file")) { uri ->
        val type = pemType
        pemType = null
        if (uri != null && type != null) viewModel.exportPem(type, uri)
    }

    // İçe aktarma: önce uyarı, sonra dosya, sonra şifre.
    var importWarning by remember { mutableStateOf<KeyType?>(null) }
    var importType by remember { mutableStateOf<KeyType?>(null) }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) importType = null else importUri = uri
    }

    Scaffold(
        topBar = { BackTopBar(title = stringResource(R.string.keys_title), onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val cardModifier = Modifier.widthIn(max = 720.dp)
            NoticeCard(stringResource(R.string.key_backup_warning), NoticeKind.WARNING, cardModifier) {
                Row(
                    Modifier.fillMaxWidth().clickable { viewModel.setBackupConfirmed(!backupConfirmed) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = backupConfirmed, onCheckedChange = { viewModel.setBackupConfirmed(it) })
                    Text(stringResource(R.string.key_backup_confirm), style = MaterialTheme.typography.bodyMedium)
                }
            }
            KeyType.entries.forEach { type ->
                val info = infos[type]
                SectionCard(stringResource(if (type == KeyType.APK_SIGNING) R.string.key_apk_title else R.string.key_play_title), cardModifier) {
                    Text(
                        stringResource(if (type == KeyType.APK_SIGNING) R.string.key_apk_info else R.string.key_play_info),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (info != null) KeyDetails(info) else Text(stringResource(R.string.key_loading))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { askExportPassword = type }, enabled = info != null) { Text(stringResource(R.string.key_export)) }
                        OutlinedButton(onClick = { importWarning = type }) { Text(stringResource(R.string.key_import)) }
                        if (type == KeyType.PLAY_UPLOAD) {
                            OutlinedButton(onClick = {
                                pemType = type
                                pemLauncher.launch("upload_certificate.pem")
                            }, enabled = info != null) { Text(stringResource(R.string.key_export_pem)) }
                        }
                    }
                }
            }
            NoticeCard(stringResource(R.string.key_play_signing_info), NoticeKind.INFO, cardModifier)
        }
    }

    askExportPassword?.let { type ->
        NewPasswordDialog(
            title = stringResource(R.string.key_export),
            message = stringResource(R.string.key_export_password_message),
            onConfirm = { password ->
                askExportPassword = null
                exportType = type
                exportPassword = password
                exportLauncher.launch(if (type == KeyType.APK_SIGNING) "apk_imza_anahtari.p12" else "play_yukleme_anahtari.p12")
            },
            onDismiss = { askExportPassword = null },
        )
    }

    importWarning?.let { type ->
        ConfirmDialog(
            title = stringResource(R.string.key_import),
            text = stringResource(R.string.key_import_warning),
            confirmText = stringResource(R.string.action_continue),
            destructive = true,
            onConfirm = {
                importWarning = null
                importType = type
                importLauncher.launch(arrayOf("*/*"))
            },
            onDismiss = { importWarning = null },
        )
    }

    val type = importType
    val uri = importUri
    if (type != null && uri != null) {
        ImportPasswordDialog(
            onConfirm = { store, key ->
                importType = null
                importUri = null
                viewModel.import(type, uri, store, key, null)
            },
            onDismiss = { importType = null; importUri = null },
        )
    }

    aliasRequest?.let { request ->
        AliasDialog(
            aliases = request.aliases,
            onConfirm = { alias -> viewModel.import(request.type, request.uri, request.storePassword, request.keyPassword, alias) },
            onDismiss = viewModel::dismissAliasRequest,
        )
    }

    if (busy) ProgressDialog(stringResource(R.string.please_wait))
}

@Composable
private fun KeyDetails(info: KeyInfo) {
    InfoRow(stringResource(R.string.key_alias), info.alias, monospace = true)
    InfoRow(stringResource(R.string.key_subject), info.subject)
    InfoRow(stringResource(R.string.key_sha256), info.sha256, monospace = true)
    InfoRow(stringResource(R.string.key_sha1), info.sha1, monospace = true)
    InfoRow(
        stringResource(R.string.key_valid_until),
        DateFormat.getDateInstance(DateFormat.LONG, Locale.forLanguageTag("tr-TR")).format(info.validUntil),
    )
    InfoRow(stringResource(R.string.key_source), stringResource(if (info.imported) R.string.key_source_imported else R.string.key_source_generated))
}

@Composable
private fun ImportPasswordDialog(onConfirm: (String, String) -> Unit, onDismiss: () -> Unit) {
    var store by remember { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.key_import)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PasswordField(store, { store = it }, stringResource(R.string.key_store_password))
                PasswordField(key, { key = it }, stringResource(R.string.key_key_password), supportingText = stringResource(R.string.key_key_password_helper))
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(store, key) }) { Text(stringResource(R.string.action_continue)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun AliasDialog(aliases: List<String>, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var selected by remember { mutableStateOf(aliases.first()) }
    var manual by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.key_choose_alias)) },
        text = {
            Column {
                Text(stringResource(R.string.key_import_alias_required), style = MaterialTheme.typography.bodySmall)
                aliases.forEach { alias ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = selected == alias, onClick = { selected = alias }, role = Role.RadioButton)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected == alias, onClick = null)
                        Text(alias, modifier = Modifier.padding(start = 8.dp))
                    }
                }
                TextInput(value = manual, onValueChange = { manual = it }, label = stringResource(R.string.key_alias))
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(manual.ifBlank { selected }) }) { Text(stringResource(R.string.action_continue)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
