package com.apkatolyesi.app.ui.editor

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.apkatolyesi.app.R
import com.apkatolyesi.app.data.WebFileInfo

/** Ekranın üst çubuğundan da erişilebilen düzenleyici denetleyicisi. */
class CodeEditorController {
    var view: CodeEditText? = null
    var path: String? = null
    var dirty by mutableStateOf(false)
    var canUndo by mutableStateOf(false)
    var canRedo by mutableStateOf(false)

    fun text(): String? = view?.currentText()

    fun undo() = view?.undo()

    fun redo() = view?.redo()

    fun refreshHistory() {
        canUndo = view?.canUndo == true
        canRedo = view?.canRedo == true
    }
}

private val EDITABLE_EXTENSIONS = setOf("html", "htm", "css", "js", "mjs", "json", "txt", "svg", "xml", "md", "csv", "webmanifest")

fun isEditable(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in EDITABLE_EXTENSIONS

@Composable
fun CodeTab(
    document: EditorDocument?,
    files: List<WebFileInfo>,
    controller: CodeEditorController,
    showFind: Boolean,
    onCloseFind: () -> Unit,
    onOpenFile: (String) -> Unit,
    onSave: (path: String, text: String) -> Unit,
) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val currentOnSave by rememberUpdatedState(onSave)

    fun saveIfDirty() {
        val path = controller.path ?: return
        val text = controller.text() ?: return
        if (controller.dirty) {
            controller.dirty = false
            currentOnSave(path, text)
        }
    }

    // Uygulama arka plana geçerken ya da ekran kapanırken kaydet.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) saveIfDirty() }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            saveIfDirty()
        }
    }

    Column(Modifier.fillMaxSize().imePadding()) {
        FileSelector(
            current = document?.path ?: "index.html",
            files = files.filter { isEditable(it.path) },
            dirty = controller.dirty,
            onSelect = { path ->
                if (path != document?.path) {
                    saveIfDirty()
                    onOpenFile(path)
                }
            },
        )
        if (showFind) {
            FindReplaceBar(controller = controller, onClose = onCloseFind)
        }
        HorizontalDivider()
        val editorKey = document?.revision ?: -1
        AndroidView(
            factory = {
                CodeEditText(context, dark).apply {
                    controller.view = this
                    onContentChanged = { controller.dirty = true }
                    onHistoryChanged = { controller.refreshHistory() }
                }
            },
            modifier = Modifier.fillMaxSize(),
        )
        LaunchedEffect(editorKey) {
            val doc = document ?: return@LaunchedEffect
            val view = controller.view ?: return@LaunchedEffect
            controller.path = doc.path
            view.setDocument(doc.text, CodeLanguage.forPath(doc.path))
            controller.dirty = false
            controller.refreshHistory()
        }
    }
}

@Composable
private fun FileSelector(current: String, files: List<WebFileInfo>, dirty: Boolean, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
        TextButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_file), contentDescription = null)
            Text(
                (if (dirty) "● " else "") + current,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.padding(start = 8.dp),
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = stringResource(R.string.editor_choose_file))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            files.forEach { file ->
                DropdownMenuItem(
                    text = { Text(file.path, fontFamily = FontFamily.Monospace) },
                    onClick = { open = false; onSelect(file.path) },
                )
            }
        }
    }
}

@Composable
private fun FindReplaceBar(controller: CodeEditorController, onClose: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var replacement by rememberSaveable { mutableStateOf("") }
    var ignoreCase by rememberSaveable { mutableStateOf(true) }
    var status by remember { mutableStateOf("") }
    var replacedCount by remember { mutableIntStateOf(-1) }
    val notFound = stringResource(R.string.find_not_found)
    val replacedText = if (replacedCount >= 0) stringResource(R.string.find_replaced_count, replacedCount) else ""

    Surface(tonalElevation = 2.dp) {
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; status = ""; replacedCount = -1 },
                    placeholder = { Text(stringResource(R.string.find_hint)) },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        status = if (controller.view?.findNext(query, ignoreCase) == true) "" else notFound
                    }),
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { status = if (controller.view?.findPrevious(query, ignoreCase) == true) "" else notFound }) {
                    Icon(Icons.Filled.KeyboardArrowUp, contentDescription = stringResource(R.string.find_previous))
                }
                IconButton(onClick = { status = if (controller.view?.findNext(query, ignoreCase) == true) "" else notFound }) {
                    Icon(Icons.Filled.KeyboardArrowDown, contentDescription = stringResource(R.string.find_next))
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.action_close))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = replacement,
                    onValueChange = { replacement = it },
                    placeholder = { Text(stringResource(R.string.replace_hint)) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    status = if (controller.view?.replaceCurrent(query, replacement, ignoreCase) == true) "" else notFound
                }) { Text(stringResource(R.string.replace_one)) }
                TextButton(onClick = {
                    replacedCount = controller.view?.replaceAll(query, replacement, ignoreCase) ?: 0
                }) { Text(stringResource(R.string.replace_all)) }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = !ignoreCase, onCheckedChange = { ignoreCase = !it })
                Text(stringResource(R.string.find_match_case), style = MaterialTheme.typography.bodySmall)
                val info = status.ifEmpty { replacedText }
                if (info.isNotEmpty()) {
                    Text(info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 16.dp))
                }
            }
        }
    }
}
