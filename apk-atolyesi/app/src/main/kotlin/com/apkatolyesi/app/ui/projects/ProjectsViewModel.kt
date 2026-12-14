package com.apkatolyesi.app.ui.projects

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkatolyesi.app.data.ProjectRepository
import com.apkatolyesi.app.data.SettingsRepository
import com.apkatolyesi.app.data.db.ProjectEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltViewModel
class ProjectsViewModel @Inject constructor(
    private val repository: ProjectRepository,
    private val settings: SettingsRepository,
) : ViewModel() {

    /** null: henüz yükleniyor. */
    val projects: StateFlow<List<ProjectEntity>?> = repository.observeProjects()
        .map<List<ProjectEntity>, List<ProjectEntity>?> { it }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val keyBackupConfirmed: StateFlow<Boolean> = settings.keyBackupConfirmed
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    private val _opened = MutableSharedFlow<Long>(extraBufferCapacity = 1)
    val opened: SharedFlow<Long> = _opened.asSharedFlow()

    fun iconFile(id: Long): File = repository.iconFile(id)

    fun create(name: String) {
        viewModelScope.launch {
            val owner = settings.defaultDeveloper.first()
            val id = repository.create(name.trim(), owner)
            _opened.emit(id)
        }
    }

    fun duplicate(id: Long, suffix: String) {
        viewModelScope.launch { repository.duplicate(id, suffix) }
    }

    fun delete(id: Long) {
        viewModelScope.launch { repository.delete(id) }
    }
}
