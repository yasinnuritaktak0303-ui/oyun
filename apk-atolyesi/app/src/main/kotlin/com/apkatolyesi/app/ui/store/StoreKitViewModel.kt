package com.apkatolyesi.app.ui.store

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkatolyesi.app.R
import com.apkatolyesi.app.data.ProjectRepository
import com.apkatolyesi.app.data.db.ProjectEntity
import com.apkatolyesi.app.ui.Routes
import com.apkatolyesi.app.ui.common.UiMessage
import com.apkatolyesi.app.util.FileExport
import com.apkatolyesi.app.util.MimeTypes
import com.apkatolyesi.app.util.StoreGraphics
import com.apkatolyesi.core.store.PrivacyPolicy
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
import javax.inject.Inject

/** Mağaza kontrol listesindeki maddeler; anahtarlar veritabanında saklanır. */
enum class ChecklistItem(val key: String) {
    DESCRIPTION("aciklama"),
    SCREENSHOTS("ekran_goruntuleri"),
    ICON("ikon"),
    FEATURE_GRAPHIC("one_cikan_gorsel"),
    PRIVACY_POLICY("gizlilik"),
    DATA_SAFETY("veri_guvenligi"),
    CONTENT_RATING("icerik_derecelendirme"),
    TARGET_AUDIENCE("hedef_kitle"),
    APP_ACCESS("uygulama_erisimi"),
    ADS("reklamlar"),
}

@HiltViewModel
class StoreKitViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repository: ProjectRepository,
) : ViewModel() {
    val projectId: Long = checkNotNull(savedStateHandle.get<Long>(Routes.ARG_ID))

    private val _project = MutableStateFlow<ProjectEntity?>(null)
    val project: StateFlow<ProjectEntity?> = _project.asStateFlow()

    private val _icon = MutableStateFlow<Bitmap?>(null)
    val icon: StateFlow<Bitmap?> = _icon.asStateFlow()

    private val _feature = MutableStateFlow<Bitmap?>(null)
    val feature: StateFlow<Bitmap?> = _feature.asStateFlow()

    private val _messages = MutableSharedFlow<UiMessage>(extraBufferCapacity = 4)
    val messages: SharedFlow<UiMessage> = _messages.asSharedFlow()

    init {
        viewModelScope.launch {
            repository.observeProject(projectId).collect { p ->
                val previous = _project.value
                _project.value = p
                if (p != null && (previous == null || previous.name != p.name || previous.iconColor != p.iconColor ||
                        previous.hasCustomIcon != p.hasCustomIcon || previous.updatedAt != p.updatedAt)
                ) {
                    renderGraphics(p)
                }
            }
        }
    }

    private suspend fun renderGraphics(p: ProjectEntity) = withContext(Dispatchers.Default) {
        val iconFile = repository.iconFile(p.id)
        _icon.value = StoreGraphics.appIcon(iconFile, p.hasCustomIcon, p.name, p.iconColor)
        _feature.value = StoreGraphics.featureGraphic(iconFile, p.hasCustomIcon, p.name, p.iconColor)
    }

    fun saveImage(bitmap: Bitmap, name: String) {
        viewModelScope.launch {
            try {
                val png = withContext(Dispatchers.Default) { StoreGraphics.png(bitmap) }
                val location = FileExport.saveImageToGallery(context, png, name)
                _messages.emit(UiMessage(R.string.saved_to, listOf(location)))
            } catch (e: Exception) {
                _messages.emit(UiMessage(R.string.save_failed, listOf(e.message ?: e.javaClass.simpleName)))
            }
        }
    }

    fun privacyPolicyHtml(): String? {
        val p = _project.value ?: return null
        return PrivacyPolicy.html(
            PrivacyPolicy.Info(
                appName = p.name,
                developerName = p.developerName.ifBlank { p.name },
                contactEmail = p.contactEmail,
                packageName = p.packageName,
                usesInternet = true,
            ),
        )
    }

    fun savePrivacyPolicy() {
        val html = privacyPolicyHtml() ?: return
        viewModelScope.launch {
            try {
                val location = FileExport.saveBytesToDownloads(context, html.toByteArray(Charsets.UTF_8), "gizlilik-politikasi.html", MimeTypes.HTML)
                _messages.emit(UiMessage(R.string.saved_to, listOf(location)))
            } catch (e: Exception) {
                _messages.emit(UiMessage(R.string.save_failed, listOf(e.message ?: e.javaClass.simpleName)))
            }
        }
    }

    /** Gizlilik politikasını projenin www klasörüne de ekler (ör. GitHub Pages ile yayınlamak için). */
    fun addPrivacyPolicyToProject() {
        val html = privacyPolicyHtml() ?: return
        viewModelScope.launch {
            repository.writeWebFile(projectId, "gizlilik.html", html.toByteArray(Charsets.UTF_8))
            _messages.emit(UiMessage(R.string.store_privacy_added))
        }
    }

    fun setChecked(item: ChecklistItem, checked: Boolean) {
        viewModelScope.launch {
            val p = repository.get(projectId) ?: return@launch
            val set = p.checkedItems().toMutableSet()
            if (checked) set += item.key else set -= item.key
            repository.update(p.copy(checklist = set.sorted().joinToString(",")))
        }
    }
}
