package com.apkatolyesi.app.ui.build

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.apkatolyesi.app.data.BuildManager
import com.apkatolyesi.app.data.BuildState
import com.apkatolyesi.app.data.BuildTarget
import com.apkatolyesi.app.data.ProjectRepository
import com.apkatolyesi.app.data.db.ProjectEntity
import com.apkatolyesi.app.ui.Routes
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class BuildViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    repository: ProjectRepository,
    private val manager: BuildManager,
) : ViewModel() {
    val projectId: Long = checkNotNull(savedStateHandle.get<Long>(Routes.ARG_ID))

    val project: StateFlow<ProjectEntity?> = repository.observeProject(projectId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val state: StateFlow<BuildState> = manager.state

    init {
        // Başka bir projenin bitmiş derleme durumu bu ekranda gösterilmesin.
        val current = manager.state.value
        if (!current.running && current.projectId != projectId) manager.reset()
    }

    fun start(target: BuildTarget) = manager.start(projectId, target)

    fun cancel() = manager.cancel()

    fun reset() = manager.reset()
}
