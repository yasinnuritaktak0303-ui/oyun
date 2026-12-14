package com.apkatolyesi.app.ui.play

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkatolyesi.app.R
import com.apkatolyesi.app.ui.common.BackTopBar
import com.apkatolyesi.app.ui.common.ConfirmDialog
import com.apkatolyesi.app.ui.common.InfoRow
import com.apkatolyesi.app.ui.common.Messages
import com.apkatolyesi.app.ui.common.MessageEffect
import com.apkatolyesi.app.ui.common.NoticeCard
import com.apkatolyesi.app.ui.common.NoticeKind
import com.apkatolyesi.app.ui.common.SectionCard
import com.apkatolyesi.app.ui.common.TextInput
import com.apkatolyesi.app.ui.common.formatBytes
import com.apkatolyesi.core.play.PlayErrorKind
import com.apkatolyesi.core.play.PlayTrack
import com.apkatolyesi.core.play.ReleaseStatus

@Composable
fun PlaySettingsScreen(onBack: () -> Unit, onHelp: () -> Unit, viewModel: PlaySettingsViewModel = hiltViewModel()) {
    val email by viewModel.accountEmail.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var confirmRemove by remember { mutableStateOf(false) }
    MessageEffect(viewModel.messages, snackbar)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::import) }

    Scaffold(
        topBar = { BackTopBar(title = stringResource(R.string.play_settings_title), onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val cardModifier = Modifier.widthIn(max = 720.dp)
            SectionCard(stringResource(R.string.play_account_title), cardModifier) {
                Text(stringResource(R.string.play_account_info), style = MaterialTheme.typography.bodyMedium)
                val current = email
                if (current != null) {
                    InfoRow(stringResource(R.string.play_account_email), current, monospace = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) {
                            Text(stringResource(R.string.play_account_replace))
                        }
                        TextButton(onClick = { confirmRemove = true }) { Text(stringResource(R.string.action_delete)) }
                    }
                } else {
                    Text(stringResource(R.string.play_account_none), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { picker.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) {
                        Text(stringResource(R.string.play_account_import))
                    }
                }
            }
            NoticeCard(stringResource(R.string.play_account_security), NoticeKind.INFO, cardModifier)
            OutlinedButton(onClick = onHelp) { Text(stringResource(R.string.play_help_title)) }
        }
    }
    if (confirmRemove) {
        ConfirmDialog(
            title = stringResource(R.string.play_account_title),
            text = stringResource(R.string.play_account_remove_confirm),
            confirmText = stringResource(R.string.action_delete),
            destructive = true,
            onConfirm = { confirmRemove = false; viewModel.remove() },
            onDismiss = { confirmRemove = false },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayUploadScreen(
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHelp: () -> Unit,
    onBuild: (Long) -> Unit,
    viewModel: PlayUploadViewModel = hiltViewModel(),
) {
    val project by viewModel.project.collectAsStateWithLifecycle()
    val email by viewModel.accountEmail.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    var track by rememberSaveable { mutableStateOf(PlayTrack.INTERNAL) }
    var status by rememberSaveable { mutableStateOf(ReleaseStatus.DRAFT) }
    var notes by rememberSaveable { mutableStateOf("") }
    var confirmProduction by remember { mutableStateOf(false) }

    Scaffold(topBar = { BackTopBar(title = stringResource(R.string.play_upload_title), onBack = onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val cardModifier = Modifier.widthIn(max = 720.dp)
            NoticeCard(stringResource(R.string.play_first_upload_warning), NoticeKind.WARNING, cardModifier) {
                TextButton(onClick = onOpenHelp) { Text(stringResource(R.string.play_help_title)) }
            }
            val p = project
            val aab = remember(p?.lastAabPath) { viewModel.aabFile() }
            if (email == null) {
                NoticeCard(stringResource(R.string.play_account_none), NoticeKind.ERROR, cardModifier) {
                    Button(onClick = onOpenSettings) { Text(stringResource(R.string.play_account_import)) }
                }
            }
            if (p != null && aab == null) {
                NoticeCard(stringResource(R.string.play_no_aab), NoticeKind.ERROR, cardModifier) {
                    Button(onClick = { onBuild(p.id) }) { Text(stringResource(R.string.action_build)) }
                }
            }
            if (p != null && aab != null) {
                SectionCard(stringResource(R.string.play_bundle), cardModifier) {
                    InfoRow(stringResource(R.string.settings_package), p.packageName, monospace = true)
                    InfoRow(stringResource(R.string.result_file), aab.name, monospace = true)
                    InfoRow(stringResource(R.string.result_size), formatBytes(aab.length()))
                    p.lastBuiltVersionCode?.let { InfoRow(stringResource(R.string.settings_version_code), it.toString()) }
                }
            }
            SectionCard(stringResource(R.string.play_track), cardModifier) {
                listOf(
                    PlayTrack.INTERNAL to R.string.play_track_internal,
                    PlayTrack.CLOSED to R.string.play_track_closed,
                    PlayTrack.PRODUCTION to R.string.play_track_production,
                ).forEach { (value, label) ->
                    Choice(selected = track == value, text = stringResource(label)) { track = value }
                }
            }
            SectionCard(stringResource(R.string.play_status), cardModifier) {
                Choice(selected = status == ReleaseStatus.DRAFT, text = stringResource(R.string.play_status_draft)) { status = ReleaseStatus.DRAFT }
                Choice(selected = status == ReleaseStatus.COMPLETED, text = stringResource(R.string.play_status_completed)) {
                    status = ReleaseStatus.COMPLETED
                }
            }
            SectionCard(stringResource(R.string.play_release_notes), cardModifier) {
                TextInput(
                    value = notes,
                    onValueChange = { notes = it.take(500) },
                    label = stringResource(R.string.play_release_notes_label),
                    helper = stringResource(R.string.play_release_notes_helper, notes.length),
                    singleLine = false,
                    minLines = 3,
                )
            }

            if (state.running) {
                SectionCard(stringResource(R.string.play_uploading), cardModifier) {
                    state.step?.let { Text(stringResource(Messages.playStep(it))) }
                    if (state.totalBytes > 0) {
                        LinearProgressIndicator(
                            progress = { (state.uploadedBytes.toFloat() / state.totalBytes).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text("${formatBytes(state.uploadedBytes)} / ${formatBytes(state.totalBytes)}", style = MaterialTheme.typography.bodySmall)
                    } else {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                }
            }
            state.result?.let { result ->
                NoticeCard(
                    stringResource(
                        if (result.status == ReleaseStatus.DRAFT) R.string.play_success_draft else R.string.play_success_completed,
                        result.versionCode,
                    ),
                    NoticeKind.INFO,
                    cardModifier,
                )
            }
            state.errorKind?.let { kind ->
                NoticeCard(stringResource(Messages.playError(kind)), NoticeKind.ERROR, cardModifier) {
                    state.errorStep?.let { Text(stringResource(R.string.play_error_step, stringResource(Messages.playStep(it))), style = MaterialTheme.typography.bodySmall) }
                    state.errorDetail?.let {
                        SelectionContainer { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                    }
                    if (kind == PlayErrorKind.DRAFT_APP_ONLY_DRAFT_RELEASES) {
                        TextButton(onClick = { status = ReleaseStatus.DRAFT; viewModel.clearResult() }) {
                            Text(stringResource(R.string.play_switch_to_draft))
                        }
                    }
                    TextButton(onClick = onOpenHelp) { Text(stringResource(R.string.play_help_title)) }
                }
            }
            if (state.log.isNotEmpty()) {
                SectionCard(stringResource(R.string.build_log), cardModifier) {
                    SelectionContainer {
                        Text(state.log.joinToString("\n"), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            Button(
                onClick = { if (track == PlayTrack.PRODUCTION && status == ReleaseStatus.COMPLETED) confirmProduction = true else viewModel.upload(track, status, notes) },
                enabled = !state.running && email != null && aab != null,
                modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp),
            ) { Text(stringResource(R.string.play_upload_start)) }
        }
    }
    if (confirmProduction) {
        ConfirmDialog(
            title = stringResource(R.string.play_track_production),
            text = stringResource(R.string.play_production_confirm),
            confirmText = stringResource(R.string.play_upload_start),
            onConfirm = { confirmProduction = false; viewModel.upload(track, status, notes) },
            onDismiss = { confirmProduction = false },
        )
    }
}

@Composable
private fun Choice(selected: Boolean, text: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, onClick = onClick, role = Role.RadioButton).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(text, modifier = Modifier.padding(start = 12.dp))
    }
}

/** Google Play'e gönderim için adım adım yardım. */
@Composable
fun PlayHelpScreen(onBack: () -> Unit) {
    val steps = listOf(
        R.string.play_help_1, R.string.play_help_2, R.string.play_help_3, R.string.play_help_4,
        R.string.play_help_5, R.string.play_help_6, R.string.play_help_7, R.string.play_help_8,
    )
    Scaffold(topBar = { BackTopBar(title = stringResource(R.string.play_help_title), onBack = onBack) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val cardModifier = Modifier.widthIn(max = 720.dp)
            NoticeCard(stringResource(R.string.play_help_intro), NoticeKind.INFO, cardModifier)
            steps.forEachIndexed { index, res ->
                SectionCard(stringResource(R.string.play_help_step, index + 1), cardModifier) {
                    SelectionContainer { Text(stringResource(res), style = MaterialTheme.typography.bodyMedium) }
                }
            }
            NoticeCard(stringResource(R.string.play_help_errors), NoticeKind.WARNING, cardModifier)
        }
    }
}
