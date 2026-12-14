package com.apkatolyesi.app.ui.build

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.apkatolyesi.app.data.BuildFailure
import com.apkatolyesi.app.data.BuildPrecheckError
import com.apkatolyesi.app.data.BuildState
import com.apkatolyesi.app.data.BuildTarget
import com.apkatolyesi.app.data.StepState
import com.apkatolyesi.app.data.StepStatus
import com.apkatolyesi.app.ui.common.BackTopBar
import com.apkatolyesi.app.ui.common.Messages
import com.apkatolyesi.app.ui.common.NoticeCard
import com.apkatolyesi.app.ui.common.NoticeKind
import com.apkatolyesi.app.ui.common.SectionCard
import com.apkatolyesi.app.ui.common.isWideScreen
import com.apkatolyesi.core.build.BuildErrorKind

@Composable
fun BuildScreen(
    onBack: () -> Unit,
    onShowResult: (Long) -> Unit,
    onOpenKeys: () -> Unit,
    viewModel: BuildViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val project by viewModel.project.collectAsStateWithLifecycle()
    var target by rememberSaveable { mutableStateOf(BuildTarget.APK) }
    val ownState = state.projectId == viewModel.projectId
    val active = ownState && (state.running || state.finished)
    val otherRunning = state.running && !ownState

    Scaffold(
        topBar = { BackTopBar(title = stringResource(R.string.build_title, project?.name ?: ""), onBack = onBack) },
    ) { padding ->
        if (!active) {
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val cardModifier = Modifier.widthIn(max = 720.dp)
                SectionCard(stringResource(R.string.build_choose_target), cardModifier) {
                    TargetOption(BuildTarget.APK, target, R.string.build_target_apk, R.string.build_target_apk_info) { target = it }
                    TargetOption(BuildTarget.AAB, target, R.string.build_target_aab, R.string.build_target_aab_info) { target = it }
                    TargetOption(BuildTarget.BOTH, target, R.string.build_target_both, R.string.build_target_both_info) { target = it }
                }
                project?.let {
                    NoticeCard(stringResource(R.string.build_version_info, it.versionName, it.versionCode), NoticeKind.INFO, cardModifier)
                }
                if (otherRunning) {
                    NoticeCard(stringResource(R.string.build_other_running), NoticeKind.WARNING, cardModifier)
                }
                Button(
                    onClick = { viewModel.start(target) },
                    enabled = !state.running && project != null,
                    modifier = Modifier.fillMaxWidth().widthIn(max = 720.dp),
                ) { Text(stringResource(R.string.build_start)) }
            }
        } else {
            BuildProgressContent(
                state = state,
                modifier = Modifier.fillMaxSize().padding(padding),
                onCancel = viewModel::cancel,
                onShowResult = { onShowResult(viewModel.projectId) },
                onRetry = { viewModel.reset() },
                onOpenKeys = onOpenKeys,
            )
        }
    }
}

@Composable
private fun TargetOption(value: BuildTarget, selected: BuildTarget, title: Int, info: Int, onSelect: (BuildTarget) -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = value == selected, onClick = { onSelect(value) }, role = Role.RadioButton)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        RadioButton(selected = value == selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(info), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun BuildProgressContent(
    state: BuildState,
    modifier: Modifier,
    onCancel: () -> Unit,
    onShowResult: () -> Unit,
    onRetry: () -> Unit,
    onOpenKeys: () -> Unit,
) {
    val wide = isWideScreen()
    val header: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
            Text("%${(state.progress * 100).toInt()}", style = MaterialTheme.typography.labelLarge)
            when {
                state.running -> OutlinedButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
                state.failure != null -> FailureCard(state.failure, onRetry, onOpenKeys)
                else -> {
                    NoticeCard(stringResource(R.string.build_success), NoticeKind.INFO)
                    Button(onClick = onShowResult, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.build_show_result)) }
                }
            }
        }
    }
    if (wide) {
        Row(modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(0.45f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                header()
                StepList(state.steps)
            }
            LogPanel(state.log, Modifier.weight(0.55f).fillMaxHeight())
        }
    } else {
        Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(0.6f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                header()
                StepList(state.steps)
            }
            LogPanel(state.log, Modifier.weight(0.4f).fillMaxWidth())
        }
    }
}

@Composable
private fun StepList(steps: List<StepState>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            var lastArtifact: com.apkatolyesi.app.data.Artifact? = null
            steps.forEach { step ->
                if (step.artifact != lastArtifact) {
                    lastArtifact = step.artifact
                    Text(stringResource(Messages.artifact(step.artifact)), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when (step.status) {
                        StepStatus.PENDING -> Spacer(Modifier.size(20.dp))
                        StepStatus.RUNNING -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        StepStatus.DONE -> Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        StepStatus.FAILED -> Icon(Icons.Filled.Close, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(
                        stringResource(Messages.buildStep(step.step)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (step.status == StepStatus.PENDING) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun FailureCard(failure: BuildFailure, onRetry: () -> Unit, onOpenKeys: () -> Unit) {
    val stepText = failure.step?.let { stringResource(Messages.buildStep(it)) }
    val reason = when {
        failure.precheck is BuildPrecheckError.InvalidPackage ->
            stringResource(R.string.precheck_invalid_package) + " " + stringResource(Messages.packageError(failure.precheck.error))
        failure.precheck != null -> stringResource(Messages.precheck(failure.precheck))
        failure.kind != null -> stringResource(Messages.buildError(failure.kind))
        else -> stringResource(R.string.build_error_unknown)
    }
    val title = when {
        failure.artifact != null && stepText != null ->
            stringResource(R.string.build_failed_at, stringResource(Messages.artifact(failure.artifact)), stepText)
        else -> stringResource(R.string.build_failed)
    }
    NoticeCard(title, NoticeKind.ERROR) {
        Text(reason, style = MaterialTheme.typography.bodyMedium)
        if (failure.detail.isNotBlank()) {
            SelectionContainer {
                Text(stringResource(R.string.build_error_detail, failure.detail), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onRetry) { Text(stringResource(R.string.action_try_again)) }
            if (failure.kind == BuildErrorKind.SIGNING_FAILED) {
                OutlinedButton(onClick = onOpenKeys) { Text(stringResource(R.string.keys_open)) }
            }
        }
    }
}

@Composable
private fun LogPanel(log: List<String>, modifier: Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(log.size) { if (log.isNotEmpty()) listState.scrollToItem(log.lastIndex) }
    Card(modifier) {
        Column(Modifier.padding(8.dp)) {
            Text(stringResource(R.string.build_log), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(4.dp))
            Spacer(Modifier.height(4.dp))
            SelectionContainer {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    items(log) { line ->
                        Text(line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
