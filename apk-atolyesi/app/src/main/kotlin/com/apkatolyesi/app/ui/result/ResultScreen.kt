package com.apkatolyesi.app.ui.result

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkatolyesi.app.R
import com.apkatolyesi.app.ui.common.BackTopBar
import com.apkatolyesi.app.ui.common.ConfirmDialog
import com.apkatolyesi.app.ui.common.InfoRow
import com.apkatolyesi.app.ui.common.MessageEffect
import com.apkatolyesi.app.ui.common.NoticeCard
import com.apkatolyesi.app.ui.common.NoticeKind
import com.apkatolyesi.app.ui.common.SectionCard
import com.apkatolyesi.app.ui.common.formatBytes
import com.apkatolyesi.app.util.ApkInstaller
import com.apkatolyesi.app.util.FileExport
import java.io.File

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResultScreen(
    onBack: () -> Unit,
    onUploadToPlay: (Long) -> Unit,
    onBuildAgain: (Long) -> Unit,
    viewModel: ResultViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val project by viewModel.project.collectAsStateWithLifecycle()
    val apk by viewModel.apk.collectAsStateWithLifecycle()
    val aab by viewModel.aab.collectAsStateWithLifecycle()
    val loading by viewModel.loading.collectAsStateWithLifecycle()
    val installing by viewModel.installing.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var askInstallPermission by remember { mutableStateOf(false) }
    var waitingForPermission by remember { mutableStateOf(false) }
    var pendingSave by remember { mutableStateOf<File?>(null) }
    val shareTitle = stringResource(R.string.action_share)

    MessageEffect(viewModel.messages, snackbar)

    // Kullanıcı ayarlardan izin verip geri döndüğünde kurulumu otomatik başlat.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && waitingForPermission) {
                waitingForPermission = false
                if (ApkInstaller.canInstall(context)) viewModel.install()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val file = pendingSave
        pendingSave = null
        if (granted && file != null) viewModel.saveToDownloads(file) else viewModel.permissionDenied()
    }

    fun save(file: File) {
        if (FileExport.needsLegacyPermission() &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingSave = file
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else {
            viewModel.saveToDownloads(file)
        }
    }

    Scaffold(
        topBar = { BackTopBar(title = stringResource(R.string.result_title), onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (loading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val cardModifier = Modifier.widthIn(max = 720.dp)
            if (apk == null && aab == null) {
                NoticeCard(stringResource(R.string.result_none), NoticeKind.INFO, cardModifier)
                Button(onClick = { onBuildAgain(viewModel.projectId) }) { Text(stringResource(R.string.action_build)) }
            }
            apk?.let { info ->
                SectionCard(stringResource(R.string.artifact_apk), cardModifier) {
                    ArtifactDetails(info)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (ApkInstaller.canInstall(context)) viewModel.install() else askInstallPermission = true
                            },
                            enabled = !installing,
                        ) {
                            Icon(painterResource(R.drawable.ic_install), contentDescription = null)
                            Text(stringResource(if (installing) R.string.install_running else R.string.install_now), modifier = Modifier.padding(start = 8.dp))
                        }
                        OutlinedButton(onClick = { FileExport.share(context, info.file, shareTitle) }) {
                            Icon(Icons.Filled.Share, contentDescription = null)
                            Text(shareTitle, modifier = Modifier.padding(start = 8.dp))
                        }
                        OutlinedButton(onClick = { save(info.file) }) {
                            Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                            Text(stringResource(R.string.save_to_downloads), modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                    androidx.compose.material3.Text(
                        stringResource(R.string.result_apk_note),
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    )
                }
            }
            aab?.let { info ->
                SectionCard(stringResource(R.string.artifact_aab), cardModifier) {
                    NoticeCard(stringResource(R.string.result_aab_note), NoticeKind.INFO)
                    ArtifactDetails(info)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onUploadToPlay(viewModel.projectId) }) {
                            Icon(painterResource(R.drawable.ic_cloud_upload), contentDescription = null)
                            Text(stringResource(R.string.play_send), modifier = Modifier.padding(start = 8.dp))
                        }
                        OutlinedButton(onClick = { FileExport.share(context, info.file, shareTitle) }) {
                            Icon(Icons.Filled.Share, contentDescription = null)
                            Text(shareTitle, modifier = Modifier.padding(start = 8.dp))
                        }
                        OutlinedButton(onClick = { save(info.file) }) {
                            Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                            Text(stringResource(R.string.save_to_downloads), modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
            project?.let {
                Text(
                    stringResource(R.string.result_next_version_code, it.versionCode),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    modifier = cardModifier.fillMaxWidth(),
                )
            }
        }
    }

    if (askInstallPermission) {
        ConfirmDialog(
            title = stringResource(R.string.install_permission_title),
            text = stringResource(R.string.install_permission_message),
            confirmText = stringResource(R.string.install_permission_open),
            onConfirm = {
                askInstallPermission = false
                waitingForPermission = true
                ApkInstaller.openInstallPermissionSettings(context)
            },
            onDismiss = { askInstallPermission = false },
        )
    }
}

@Composable
private fun ArtifactDetails(info: ArtifactInfo) {
    InfoRow(stringResource(R.string.result_file), info.file.name, monospace = true)
    InfoRow(stringResource(R.string.result_size), formatBytes(info.sizeBytes))
    InfoRow(stringResource(R.string.result_sha256), info.sha256, monospace = true)
    InfoRow(
        stringResource(R.string.result_cert_sha256),
        info.certificateSha256 ?: stringResource(R.string.result_cert_unknown),
        monospace = true,
    )
    InfoRow(
        stringResource(R.string.result_signature),
        stringResource(if (info.signatureOk) R.string.result_signature_ok else R.string.result_signature_bad),
    )
}
