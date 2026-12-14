package com.apkatolyesi.app.ui.result

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkatolyesi.app.R
import com.apkatolyesi.app.data.ProjectRepository
import com.apkatolyesi.app.data.db.ProjectEntity
import com.apkatolyesi.app.ui.Routes
import com.apkatolyesi.app.ui.common.UiMessage
import com.apkatolyesi.app.util.ApkInstaller
import com.apkatolyesi.app.util.FileExport
import com.apkatolyesi.app.util.InstallEvent
import com.apkatolyesi.app.util.InstallEvents
import com.apkatolyesi.core.sign.ApkSigning
import com.apkatolyesi.core.sign.JarSigning
import com.apkatolyesi.core.util.Digests
import com.apkatolyesi.core.zip.ZipReader
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

/** Üretilen dosyanın özeti. */
data class ArtifactInfo(
    val file: File,
    val sizeBytes: Long,
    val sha256: String,
    val certificateSha256: String?,
    val signatureOk: Boolean,
)

@HiltViewModel
class ResultViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repository: ProjectRepository,
) : ViewModel() {
    val projectId: Long = checkNotNull(savedStateHandle.get<Long>(Routes.ARG_ID))

    private val _project = MutableStateFlow<ProjectEntity?>(null)
    val project: StateFlow<ProjectEntity?> = _project.asStateFlow()

    private val _apk = MutableStateFlow<ArtifactInfo?>(null)
    val apk: StateFlow<ArtifactInfo?> = _apk.asStateFlow()

    private val _aab = MutableStateFlow<ArtifactInfo?>(null)
    val aab: StateFlow<ArtifactInfo?> = _aab.asStateFlow()

    private val _loading = MutableStateFlow(true)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    private val _installing = MutableStateFlow(false)
    val installing: StateFlow<Boolean> = _installing.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    init {
        viewModelScope.launch { load() }
        viewModelScope.launch {
            InstallEvents.events.collect { event ->
                _installing.value = false
                when (event) {
                    InstallEvent.Success -> _messages.emit(UiMessage(R.string.install_success))
                    InstallEvent.Aborted -> _messages.emit(UiMessage(R.string.install_aborted))
                    is InstallEvent.Failure -> _messages.emit(UiMessage(R.string.install_failed, listOf(event.message ?: event.status.toString())))
                }
            }
        }
    }

    private suspend fun load() {
        _loading.value = true
        val p = repository.get(projectId)
        _project.value = p
        withContext(Dispatchers.IO) {
            _apk.value = p?.lastApkPath?.let(::File)?.takeIf { it.isFile }?.let { file ->
                val verification = runCatching { ApkSigning.verify(file) }.getOrNull()
                ArtifactInfo(
                    file = file,
                    sizeBytes = file.length(),
                    sha256 = Digests.fingerprint(Digests.sha256(file)),
                    certificateSha256 = verification?.certificateSha256?.firstOrNull()?.let(Digests::fingerprint),
                    signatureOk = verification?.verified == true,
                )
            }
            _aab.value = p?.lastAabPath?.let(::File)?.takeIf { it.isFile }?.let { file ->
                val certificate = runCatching { ZipReader(file).use { JarSigning.verify(it).certificate } }.getOrNull()
                ArtifactInfo(
                    file = file,
                    sizeBytes = file.length(),
                    sha256 = Digests.fingerprint(Digests.sha256(file)),
                    certificateSha256 = certificate?.let { Digests.fingerprint(Digests.sha256(it.encoded)) },
                    signatureOk = certificate != null,
                )
            }
        }
        _loading.value = false
    }

    fun install() {
        val info = _apk.value ?: return
        val pkg = _project.value?.packageName ?: return
        _installing.value = true
        viewModelScope.launch {
            try {
                ApkInstaller.install(context, info.file, pkg)
            } catch (e: Exception) {
                _installing.value = false
                _messages.emit(UiMessage(R.string.install_failed, listOf(e.message ?: e.javaClass.simpleName)))
            }
        }
    }

    fun saveToDownloads(file: File) {
        viewModelScope.launch {
            try {
                val location = FileExport.saveToDownloads(context, file)
                _messages.emit(UiMessage(R.string.saved_to, listOf(location)))
            } catch (e: Exception) {
                _messages.emit(UiMessage(R.string.save_failed, listOf(e.message ?: e.javaClass.simpleName)))
            }
        }
    }

    fun permissionDenied() {
        _messages.tryEmit(UiMessage(R.string.storage_permission_denied))
    }
}
