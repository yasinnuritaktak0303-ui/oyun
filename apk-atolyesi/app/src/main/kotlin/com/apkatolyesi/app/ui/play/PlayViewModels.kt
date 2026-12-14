package com.apkatolyesi.app.ui.play

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkatolyesi.app.R
import com.apkatolyesi.app.data.PlayRepository
import com.apkatolyesi.app.data.ProjectRepository
import com.apkatolyesi.app.data.db.ProjectEntity
import com.apkatolyesi.app.ui.Routes
import com.apkatolyesi.app.ui.common.UiMessage
import com.apkatolyesi.core.play.PlayApiException
import com.apkatolyesi.core.play.PlayErrorKind
import com.apkatolyesi.core.play.PlayProgressListener
import com.apkatolyesi.core.play.PlayStep
import com.apkatolyesi.core.play.PlayTrack
import com.apkatolyesi.core.play.PlayUploadResult
import com.apkatolyesi.core.play.ReleaseStatus
import com.apkatolyesi.core.play.ServiceAccount
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import javax.inject.Inject

@HiltViewModel
class PlaySettingsViewModel @Inject constructor(private val play: PlayRepository) : ViewModel() {
    val accountEmail: StateFlow<String?> = play.accountEmail

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    init {
        viewModelScope.launch { play.refresh() }
    }

    fun import(uri: Uri) {
        viewModelScope.launch {
            try {
                val email = play.importServiceAccount(uri)
                _messages.emit(UiMessage(R.string.play_account_imported, listOf(email)))
            } catch (e: ServiceAccount.InvalidServiceAccount) {
                _messages.emit(UiMessage(R.string.play_account_invalid, listOf(e.message ?: "")))
            } catch (e: IOException) {
                _messages.emit(UiMessage(R.string.import_error_read))
            } catch (e: Exception) {
                _messages.emit(UiMessage(R.string.play_account_invalid, listOf(e.message ?: e.javaClass.simpleName)))
            }
        }
    }

    fun remove() {
        viewModelScope.launch { play.removeServiceAccount() }
    }
}

data class PlayUploadState(
    val running: Boolean = false,
    val step: PlayStep? = null,
    val uploadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val log: List<String> = emptyList(),
    val result: PlayUploadResult? = null,
    val errorKind: PlayErrorKind? = null,
    val errorDetail: String? = null,
    val errorStep: PlayStep? = null,
)

@HiltViewModel
class PlayUploadViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val projects: ProjectRepository,
    private val play: PlayRepository,
) : ViewModel() {
    val projectId: Long = checkNotNull(savedStateHandle.get<Long>(Routes.ARG_ID))

    private val _project = MutableStateFlow<ProjectEntity?>(null)
    val project: StateFlow<ProjectEntity?> = _project.asStateFlow()

    val accountEmail: StateFlow<String?> = play.accountEmail

    private val _state = MutableStateFlow(PlayUploadState())
    val state: StateFlow<PlayUploadState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            play.refresh()
            projects.observeProject(projectId).collect { _project.value = it }
        }
    }

    fun aabFile(): File? = _project.value?.lastAabPath?.let(::File)?.takeIf { it.isFile }

    fun upload(track: PlayTrack, status: ReleaseStatus, notes: String) {
        val project = _project.value ?: return
        val aab = aabFile() ?: return
        if (_state.value.running) return
        _state.value = PlayUploadState(running = true)
        viewModelScope.launch {
            try {
                val result = play.upload(project.packageName, aab, track, status, notes.trim(), object : PlayProgressListener {
                    override fun onStep(step: PlayStep) {
                        _state.update { it.copy(step = step) }
                    }

                    override fun onUploadProgress(sent: Long, total: Long) {
                        _state.update { it.copy(uploadedBytes = sent, totalBytes = total) }
                    }

                    override fun onLog(message: String) {
                        _state.update { it.copy(log = (it.log + message).takeLast(300)) }
                    }
                })
                _state.update { it.copy(running = false, result = result) }
            } catch (e: PlayApiException) {
                _state.update {
                    it.copy(running = false, errorKind = e.kind, errorDetail = "HTTP ${e.httpCode}: ${e.apiMessage}", errorStep = e.step)
                }
            } catch (e: IOException) {
                _state.update { it.copy(running = false, errorKind = PlayErrorKind.NETWORK, errorDetail = e.message) }
            } catch (e: Exception) {
                _state.update { it.copy(running = false, errorKind = PlayErrorKind.UNKNOWN, errorDetail = e.message ?: e.javaClass.simpleName) }
            }
        }
    }

    fun clearResult() {
        if (!_state.value.running) _state.value = PlayUploadState()
    }
}
