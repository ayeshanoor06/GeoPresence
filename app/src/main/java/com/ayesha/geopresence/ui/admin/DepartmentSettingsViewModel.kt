package com.ayesha.geopresence.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayesha.geopresence.data.model.Department
import com.ayesha.geopresence.data.repository.DepartmentRepository
import com.ayesha.geopresence.util.AppConstants
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface DepartmentSettingsUiState {
    data object Loading : DepartmentSettingsUiState
    data class Error(val message: String) : DepartmentSettingsUiState
    data class Ready(val department: Department) : DepartmentSettingsUiState
}

class DepartmentSettingsViewModel : ViewModel() {

    private val repository = DepartmentRepository()

    private val _uiState =
        MutableStateFlow<DepartmentSettingsUiState>(DepartmentSettingsUiState.Loading)
    val uiState: StateFlow<DepartmentSettingsUiState> = _uiState.asStateFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.value = DepartmentSettingsUiState.Loading
            repository.getDepartment(AppConstants.DEPARTMENT_ID)
                .onSuccess { _uiState.value = DepartmentSettingsUiState.Ready(it) }
                .onFailure {
                    _uiState.value = DepartmentSettingsUiState.Error(
                        it.localizedMessage ?: "Could not load department settings."
                    )
                }
        }
    }

    fun save(updated: Department) {
        if (_saving.value) return
        viewModelScope.launch {
            _saving.value = true
            val result = repository.saveSettings(updated.id, updated)
            _saving.value = false
            _message.value = result.fold(
                onSuccess = { saved ->
                    if (saved) "Geofence saved. Phones pick it up the next time the app opens."
                    else "Saved on this phone. It will sync when you’re online."
                },
                onFailure = { "Could not save: ${it.localizedMessage ?: "unknown error"}" }
            )
        }
    }

    fun messageShown() {
        _message.value = null
    }
}