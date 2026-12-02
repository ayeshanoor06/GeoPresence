package com.ayesha.geopresence.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayesha.geopresence.data.model.MockGpsLog
import com.ayesha.geopresence.data.repository.AdminRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface MockLogUiState {
    data object Loading : MockLogUiState
    data class Error(val message: String) : MockLogUiState
    data class Ready(val logs: List<MockGpsLog>) : MockLogUiState
}

class MockGpsLogViewModel : ViewModel() {

    private val repository = AdminRepository()

    private val _uiState = MutableStateFlow<MockLogUiState>(MockLogUiState.Loading)
    val uiState: StateFlow<MockLogUiState> = _uiState.asStateFlow()

    private var job: Job? = null

    init {
        load()
    }

    fun load() {
        job?.cancel()
        _uiState.value = MockLogUiState.Loading
        job = viewModelScope.launch {
            repository.observeMockLogs().collect { result ->
                val logs = result.getOrNull()
                _uiState.value = if (logs != null) {
                    MockLogUiState.Ready(logs)
                } else {
                    MockLogUiState.Error(
                        result.exceptionOrNull()?.localizedMessage
                            ?: "Could not load the log."
                    )
                }
            }
        }
    }
}