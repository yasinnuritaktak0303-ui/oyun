package com.apkatolyesi.app.ui.editor

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.apkatolyesi.app.R
import com.apkatolyesi.app.ui.common.ActionIcon
import com.apkatolyesi.app.ui.common.BackTopBar
import com.apkatolyesi.app.ui.common.MessageEffect
import com.apkatolyesi.app.ui.common.ProgressDialog
import com.apkatolyesi.app.ui.common.UiMessage
import com.apkatolyesi.app.ui.common.isWideScreen
import kotlinx.coroutines.flow.MutableSharedFlow
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.merge

private enum class EditorTab(@StringRes val title: Int, @DrawableRes val icon: Int) {
    CODE(R.string.tab_code, R.drawable.ic_code),
    SETTINGS(R.string.tab_settings, R.drawable.ic_settings),
    ICON(R.string.tab_icon, R.drawable.ic_image),
    FILES(R.string.tab_files, R.drawable.ic_folder),
}

@Composable
fun EditorScreen(
    onBack: () -> Unit,
    onPreview: (Long) -> Unit,
    onBuild: (Long) -> Unit,
    onStoreKit: (Long) -> Unit,
    onResults: (Long) -> Unit,
    viewModel: EditorViewModel = hiltViewModel(),
) {
    val project by viewModel.project.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()
    val files by viewModel.files.collectAsStateWithLifecycle()
    val document by viewModel.document.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val offline by viewModel.offline.collectAsStateWithLifecycle()
    val packageInUse by viewModel.packageInUse.collectAsStateWithLifecycle()

    var tab by rememberSaveable { mutableStateOf(EditorTab.CODE) }
    var showFind by rememberSaveable { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val controller = remember { CodeEditorController() }
    val snackbar = remember { SnackbarHostState() }
    val localMessages = remember { MutableSharedFlow<UiMessage>(extraBufferCapacity = 4) }
    val scope = rememberCoroutineScope()
    val wide = isWideScreen()

    MessageEffect(remember { merge(viewModel.messages, localMessages) }, snackbar)

    fun saveNow(notify: Boolean) {
        val path = controller.path ?: return
        val text = controller.text() ?: return
        controller.dirty = false
        viewModel.saveCode(path, text, notify)
    }

    fun beforeLeave(action: () -> Unit) {
        if (tab == EditorTab.CODE && controller.dirty) saveNow(false)
        action()
    }

    Scaffold(
        topBar = {
            BackTopBar(
                title = project?.name ?: "",
                onBack = { beforeLeave(onBack) },
                actions = {
                    if (tab == EditorTab.CODE) {
                        ActionIcon(R.drawable.ic_undo, stringResource(R.string.action_undo), enabled = controller.canUndo) { controller.undo() }
                        ActionIcon(R.drawable.ic_redo, stringResource(R.string.action_redo), enabled = controller.canRedo) { controller.redo() }
                        IconButton(onClick = { showFind = !showFind }) {
                            Icon(Icons.Filled.Search, contentDescription = stringResource(R.string.find_title))
                        }
                        ActionIcon(R.drawable.ic_save, stringResource(R.string.action_save)) { saveNow(true) }
                    }
                    IconButton(onClick = { beforeLeave { onPreview(viewModel.projectId) } }) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = stringResource(R.string.preview_title))
                    }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.action_more))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.action_build)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_build), contentDescription = null) },
                            onClick = { menuOpen = false; beforeLeave { onBuild(viewModel.projectId) } },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.result_title)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_download), contentDescription = null) },
                            enabled = project?.lastApkPath != null || project?.lastAabPath != null,
                            onClick = { menuOpen = false; beforeLeave { onResults(viewModel.projectId) } },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.store_title)) },
                            leadingIcon = { Icon(painterResource(R.drawable.ic_store), contentDescription = null) },
                            onClick = { menuOpen = false; beforeLeave { onStoreKit(viewModel.projectId) } },
                        )
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val current = project
        if (current == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val selectTab: (EditorTab) -> Unit = { next ->
            if (tab == EditorTab.CODE && next != EditorTab.CODE && controller.dirty) saveNow(false)
            tab = next
        }
        val content: @Composable () -> Unit = {
            when (tab) {
                EditorTab.CODE -> CodeTab(
                    document = document,
                    files = files,
                    controller = controller,
                    showFind = showFind,
                    onCloseFind = { showFind = false },
                    onOpenFile = viewModel::openFile,
                    onSave = { path, text -> viewModel.saveCode(path, text) },
                )
                EditorTab.SETTINGS -> SettingsTab(
                    project = current,
                    form = form,
                    packageInUse = packageInUse,
                    onFormChange = viewModel::updateForm,
                    onSuggestPackage = viewModel::suggestPackage,
                    onOrientation = viewModel::setOrientation,
                    onFullscreen = viewModel::setFullscreen,
                    onKeepScreenOn = viewModel::setKeepScreenOn,
                    onBackBehavior = viewModel::setBackBehavior,
                    onStatusBarColor = viewModel::setStatusBarColor,
                )
                EditorTab.ICON -> IconTab(
                    project = current,
                    iconFile = viewModel.iconFile(),
                    onIconCropped = viewModel::setIcon,
                    onRemoveIcon = viewModel::removeIcon,
                    onColor = viewModel::setIconColor,
                    onError = { scope.launch { localMessages.emit(UiMessage(R.string.icon_load_failed)) } },
                )
                EditorTab.FILES -> FilesTab(
                    files = files,
                    offline = offline,
                    onImportHtml = viewModel::importHtml,
                    onImportZip = viewModel::importZip,
                    onOpenFile = { path -> viewModel.openFile(path); tab = EditorTab.CODE },
                    onScan = viewModel::scanExternal,
                    onBundle = viewModel::bundleOffline,
                )
            }
        }
        if (wide) {
            Row(Modifier.fillMaxSize().padding(padding)) {
                NavigationRail {
                    EditorTab.entries.forEach { item ->
                        NavigationRailItem(
                            selected = tab == item,
                            onClick = { selectTab(item) },
                            icon = { Icon(painterResource(item.icon), contentDescription = null) },
                            label = { Text(stringResource(item.title)) },
                        )
                    }
                }
                Box(Modifier.weight(1f).fillMaxSize()) { content() }
            }
        } else {
            Column(Modifier.fillMaxSize().padding(padding)) {
                PrimaryTabRow(selectedTabIndex = tab.ordinal) {
                    EditorTab.entries.forEach { item ->
                        Tab(
                            selected = tab == item,
                            onClick = { selectTab(item) },
                            text = { Text(stringResource(item.title)) },
                        )
                    }
                }
                Box(Modifier.weight(1f).fillMaxSize()) { content() }
            }
        }
    }

    busy?.let { message ->
        ProgressDialog(message.resolve(androidx.compose.ui.platform.LocalContext.current))
    }
}
