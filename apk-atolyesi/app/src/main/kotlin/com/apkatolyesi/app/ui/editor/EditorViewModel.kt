package com.apkatolyesi.app.ui.editor

import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkatolyesi.app.R
import com.apkatolyesi.app.data.ImportException
import com.apkatolyesi.app.data.ProjectRepository
import com.apkatolyesi.app.data.SettingsRepository
import com.apkatolyesi.app.data.WebFileInfo
import com.apkatolyesi.app.data.db.ProjectEntity
import com.apkatolyesi.app.ui.Routes
import com.apkatolyesi.app.ui.common.Messages
import com.apkatolyesi.app.ui.common.UiMessage
import com.apkatolyesi.core.model.BackBehavior
import com.apkatolyesi.core.model.Orientation
import com.apkatolyesi.core.model.PackageNameError
import com.apkatolyesi.core.model.PackageNames
import com.apkatolyesi.core.model.ShellConfig
import com.apkatolyesi.core.model.VersionRules
import com.apkatolyesi.core.offline.ExternalResource
import com.apkatolyesi.core.offline.OfflineBundler
import com.apkatolyesi.core.offline.OkHttpDownloader
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import javax.inject.Inject

/** Düzenleyicide açık olan dosya. [revision] her yeniden yüklemede artar. */
data class EditorDocument(val path: String, val text: String, val revision: Int)

/** Ayarlar sekmesindeki metin alanlarının anlık değerleri. */
data class SettingsForm(
    val name: String = "",
    val packageName: String = "",
    val versionName: String = "",
    val versionCode: String = "",
    val statusBarColor: String = "#000000",
    val developerName: String = "",
    val contactEmail: String = "",
) {
    val packageError: PackageNameError? get() = PackageNames.validate(packageName.trim())
    val versionCodeValid: Boolean get() = versionCode.toIntOrNull()?.let { it in 1..VersionRules.MAX_VERSION_CODE } == true
    val colorValid: Boolean get() = ShellConfig.COLOR_REGEX.matches(statusBarColor.trim())
    val versionNameValid: Boolean get() = versionName.isNotBlank() && versionName.length <= 50
}

data class OfflineState(
    val scanning: Boolean = false,
    val found: List<ExternalResource>? = null,
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val currentUrl: String = "",
    val downloaded: List<String> = emptyList(),
    val failed: List<Pair<String, String>> = emptyList(),
    val finished: Boolean = false,
)

@HiltViewModel
class EditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: ProjectRepository,
    private val settings: SettingsRepository,
    private val httpClient: OkHttpClient,
) : ViewModel() {

    val projectId: Long = checkNotNull(savedStateHandle.get<Long>(Routes.ARG_ID))

    private val _project = MutableStateFlow<ProjectEntity?>(null)
    val project: StateFlow<ProjectEntity?> = _project.asStateFlow()

    private val _form = MutableStateFlow(SettingsForm())
    val form: StateFlow<SettingsForm> = _form.asStateFlow()

    private val _packageInUse = MutableStateFlow(false)
    val packageInUse: StateFlow<Boolean> = _packageInUse.asStateFlow()

    private val _files = MutableStateFlow<List<WebFileInfo>>(emptyList())
    val files: StateFlow<List<WebFileInfo>> = _files.asStateFlow()

    private val _document = MutableStateFlow<EditorDocument?>(null)
    val document: StateFlow<EditorDocument?> = _document.asStateFlow()

    private val _busy = MutableStateFlow<UiMessage?>(null)
    val busy: StateFlow<UiMessage?> = _busy.asStateFlow()

    private val _offline = MutableStateFlow(OfflineState())
    val offline: StateFlow<OfflineState> = _offline.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 8)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    private var formSaveJob: Job? = null
    private var revision = 0

    init {
        viewModelScope.launch {
            repository.observeProject(projectId).collect { entity ->
                val first = _project.value == null
                _project.value = entity
                if (first && entity != null) _form.value = entity.toForm()
                // Derleme sürüm kodunu artırdığında form da güncellenmeli.
                if (!first && entity != null && entity.versionCode.toString() != _form.value.versionCode && formSaveJob?.isActive != true) {
                    _form.update { it.copy(versionCode = entity.versionCode.toString()) }
                }
            }
        }
        refreshFiles()
        openFile("index.html")
    }

    private fun ProjectEntity.toForm() = SettingsForm(
        name = name,
        packageName = packageName,
        versionName = versionName,
        versionCode = versionCode.toString(),
        statusBarColor = statusBarColor,
        developerName = developerName,
        contactEmail = contactEmail,
    )

    fun iconFile(): File = repository.iconFile(projectId)

    // ---- Dosyalar ----

    fun refreshFiles() {
        viewModelScope.launch { _files.value = repository.listWebFiles(projectId) }
    }

    fun openFile(path: String) {
        viewModelScope.launch {
            val text = try {
                withContext(Dispatchers.IO) {
                    val file = File(repository.wwwDir(projectId), path)
                    if (file.isFile) file.readText() else if (path == "index.html") repository.readIndexHtml(projectId) else ""
                }
            } catch (e: IOException) {
                _messages.emit(UiMessage(R.string.editor_open_failed, listOf(path)))
                return@launch
            }
            revision++
            _document.value = EditorDocument(path, text, revision)
        }
    }

    /** Düzenleyicideki metni diske yazar. */
    fun saveCode(path: String, text: String, notify: Boolean = false) {
        // Düzenleyici yeniden oluşturulursa son metni göstermesi için belgeyi de güncelle.
        _document.update { if (it?.path == path) it.copy(text = text) else it }
        viewModelScope.launch {
            try {
                if (path == "index.html") repository.writeIndexHtml(projectId, text)
                else repository.writeWebFile(projectId, path, text.toByteArray(Charsets.UTF_8))
                if (notify) _messages.emit(UiMessage(R.string.editor_saved))
                refreshFiles()
            } catch (e: IOException) {
                _messages.emit(UiMessage(R.string.editor_save_failed))
            }
        }
    }

    fun importHtml(uri: Uri) = runImport { repository.importHtml(projectId, uri) }

    fun importZip(uri: Uri) = runImport { repository.importZip(projectId, uri) }

    private fun runImport(block: suspend () -> Unit) {
        viewModelScope.launch {
            _busy.value = UiMessage(R.string.import_running)
            try {
                block()
                _messages.emit(UiMessage(R.string.import_done))
                _offline.value = OfflineState()
                refreshFiles()
                openFile("index.html")
            } catch (e: ImportException) {
                _messages.emit(UiMessage(Messages.importError(e.reason)))
            } catch (e: Exception) {
                _messages.emit(UiMessage(R.string.import_error_read))
            } finally {
                _busy.value = null
            }
        }
    }

    // ---- Ayarlar ----

    fun updateForm(transform: (SettingsForm) -> SettingsForm) {
        _form.update(transform)
        val value = _form.value
        formSaveJob?.cancel()
        formSaveJob = viewModelScope.launch {
            delay(400)
            _packageInUse.value = repository.isPackageUsedByAnother(value.packageName.trim(), projectId)
            persist { p ->
                p.copy(
                    name = value.name.trim().ifEmpty { p.name },
                    packageName = value.packageName.trim(),
                    versionName = value.versionName.trim().ifEmpty { p.versionName },
                    versionCode = value.versionCode.toIntOrNull()?.takeIf { it in 1..VersionRules.MAX_VERSION_CODE } ?: p.versionCode,
                    statusBarColor = value.statusBarColor.trim().takeIf { ShellConfig.COLOR_REGEX.matches(it) } ?: p.statusBarColor,
                    developerName = value.developerName.trim(),
                    contactEmail = value.contactEmail.trim(),
                )
            }
        }
    }

    fun suggestPackage() {
        viewModelScope.launch {
            val owner = _form.value.developerName.ifBlank { settings.defaultDeveloper.first() }.ifBlank { "benim" }
            val suggestion = PackageNames.suggest(_form.value.name.ifBlank { _project.value?.name ?: "" }, owner)
            updateForm { it.copy(packageName = suggestion) }
        }
    }

    fun setOrientation(value: Orientation) = persist { it.copy(orientation = value.jsonValue) }

    fun setFullscreen(value: Boolean) = persist { it.copy(fullscreen = value) }

    fun setKeepScreenOn(value: Boolean) = persist { it.copy(keepScreenOn = value) }

    fun setBackBehavior(value: BackBehavior) = persist { it.copy(backBehavior = value.jsonValue) }

    fun setStatusBarColor(value: String) = updateForm { it.copy(statusBarColor = value) }

    private fun persist(transform: (ProjectEntity) -> ProjectEntity) {
        viewModelScope.launch {
            val current = repository.get(projectId) ?: return@launch
            val updated = transform(current)
            if (updated != current) repository.update(updated)
        }
    }

    // ---- İkon ----

    fun setIcon(bitmap: Bitmap) {
        viewModelScope.launch {
            repository.saveIcon(projectId, bitmap)
            _messages.emit(UiMessage(R.string.icon_saved))
        }
    }

    fun removeIcon() {
        viewModelScope.launch { repository.removeIcon(projectId) }
    }

    fun setIconColor(color: Int) = persist { it.copy(iconColor = color) }

    // ---- Çevrimdışı paketleme ----

    fun scanExternal() {
        viewModelScope.launch {
            _offline.value = OfflineState(scanning = true)
            val html = repository.readIndexHtml(projectId)
            val found = withContext(Dispatchers.Default) { OfflineBundler.findExternalResources(html) }
            _offline.value = OfflineState(found = found)
        }
    }

    fun bundleOffline() {
        if (_offline.value.running) return
        viewModelScope.launch {
            _offline.update { it.copy(running = true, finished = false, done = 0, total = it.found?.size ?: 0) }
            try {
                val html = repository.readIndexHtml(projectId)
                val result = withContext(Dispatchers.IO) {
                    OfflineBundler.bundle(html, OkHttpDownloader(httpClient)) { done, total, url ->
                        _offline.update { it.copy(done = done, total = total, currentUrl = url) }
                    }
                }
                for ((path, bytes) in result.files) repository.writeWebFile(projectId, path, bytes)
                if (result.downloaded.isNotEmpty()) repository.writeIndexHtml(projectId, result.html)
                _offline.update {
                    it.copy(running = false, finished = true, downloaded = result.downloaded, failed = result.failed, found = null)
                }
                refreshFiles()
                if (_document.value?.path == "index.html") openFile("index.html")
            } catch (e: Exception) {
                _offline.update { it.copy(running = false, finished = true) }
                _messages.emit(UiMessage(R.string.offline_failed, listOf(e.message ?: e.javaClass.simpleName)))
            }
        }
    }
}
