package com.apkatolyesi.app.ui.preview

import android.content.Context
import android.graphics.Bitmap
import android.webkit.ConsoleMessage
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkatolyesi.app.R
import com.apkatolyesi.app.data.ProjectRepository
import com.apkatolyesi.app.data.db.ProjectEntity
import com.apkatolyesi.app.ui.Routes
import com.apkatolyesi.app.ui.common.UiMessage
import com.apkatolyesi.app.util.FileExport
import com.apkatolyesi.app.util.StoreGraphics
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

data class ConsoleLine(val level: ConsoleMessage.MessageLevel, val message: String, val source: String, val line: Int)

@HiltViewModel
class PreviewViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repository: ProjectRepository,
) : ViewModel() {
    val projectId: Long = checkNotNull(savedStateHandle.get<Long>(Routes.ARG_ID))

    val project: StateFlow<ProjectEntity?> = repository.observeProject(projectId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val wwwDir: File get() = repository.wwwDir(projectId)

    private val _console = MutableStateFlow<List<ConsoleLine>>(emptyList())
    val console: StateFlow<List<ConsoleLine>> = _console.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    fun addConsole(message: ConsoleMessage) {
        val source = message.sourceId()?.substringAfterLast('/') ?: ""
        _console.update { lines ->
            val trimmed = if (lines.size >= 500) lines.drop(lines.size - 499) else lines
            trimmed + ConsoleLine(message.messageLevel(), message.message(), source, message.lineNumber())
        }
    }

    fun clearConsole() {
        _console.value = emptyList()
    }

    /** Ekran görüntüsünü proje klasörüne ve Galeri'ye kaydeder. */
    fun saveScreenshot(bitmap: Bitmap, toGallery: Boolean) {
        viewModelScope.launch {
            try {
                val name = "ekran-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date()) + ".png"
                val png = withContext(Dispatchers.Default) { StoreGraphics.png(bitmap) }
                withContext(Dispatchers.IO) { File(repository.screenshotsDir(projectId), name).writeBytes(png) }
                if (toGallery) {
                    FileExport.saveImageToGallery(context, png, name)
                    _messages.emit(UiMessage(R.string.preview_screenshot_saved))
                } else {
                    _messages.emit(UiMessage(R.string.preview_screenshot_saved_project))
                }
            } catch (e: Exception) {
                _messages.emit(UiMessage(R.string.preview_screenshot_failed))
            }
        }
    }

    fun screenshotFailed() {
        _messages.tryEmit(UiMessage(R.string.preview_screenshot_failed))
    }

    fun noBrowser() {
        _messages.tryEmit(UiMessage(R.string.preview_no_browser))
    }
}
