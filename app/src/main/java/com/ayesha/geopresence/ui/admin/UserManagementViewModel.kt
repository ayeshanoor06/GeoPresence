package com.ayesha.geopresence.ui.admin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ayesha.geopresence.data.model.AppUser
import com.ayesha.geopresence.data.model.UserRole
import com.ayesha.geopresence.data.model.UserStatus
import com.ayesha.geopresence.data.repository.AdminRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class UserManagementUiState(
    val loading: Boolean = true,
    val error: String? = null,
    val users: List<AppUser> = emptyList(),
    val knownSections: List<String> = emptyList()
)

class UserManagementViewModel : ViewModel() {

    private val repository = AdminRepository()

    private val _state = MutableStateFlow(UserManagementUiState())
    val state: StateFlow<UserManagementUiState> = _state.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _saving = MutableStateFlow(false)
    val saving: StateFlow<Boolean> = _saving.asStateFlow()

    private var job: Job? = null

    init {
        load()
    }

    fun load() {
        job?.cancel()
        _state.value = UserManagementUiState()
        job = viewModelScope.launch {
            combine(repository.observeUsers(), repository.observeClasses()) { users, classes ->
                val error = users.exceptionOrNull() ?: classes.exceptionOrNull()
                if (error != null) {
                    UserManagementUiState(
                        loading = false,
                        error = error.localizedMessage ?: "Could not load users."
                    )
                } else {
                    val list = users.getOrNull().orEmpty()
                        .filter { it.role != UserRole.ADMIN }
                        .sortedBy { it.name.lowercase() }

                    // Every section we know about: from students, teachers and classes
                    val sections = (list.mapNotNull { it.sectionKey } +
                            list.flatMap { it.assignedSectionKeys } +
                            classes.getOrNull().orEmpty().map { it.sectionKey })
                        .filter { it.isNotBlank() }
                        .distinct()
                        .sorted()

                    UserManagementUiState(loading = false, users = list, knownSections = sections)
                }
            }.collect { _state.value = it }
        }
    }

    /** Approve a pending teacher and set their sections in one save. */
    fun approve(user: AppUser, sections: List<String>) = updateUser(
        user,
        mapOf(
            "status" to UserStatus.ACTIVE.name,
            "assignedSectionKeys" to sections
        ),
        "${user.name} approved"
    )

    fun saveSections(user: AppUser, sections: List<String>) = updateUser(
        user,
        mapOf("assignedSectionKeys" to sections),
        "Sections saved for ${user.name}"
    )

    fun setDisabled(user: AppUser, disabled: Boolean) = updateUser(
        user,
        mapOf("status" to (if (disabled) UserStatus.DISABLED else UserStatus.ACTIVE).name),
        if (disabled) "${user.name} disabled" else "${user.name} enabled"
    )

    fun messageShown() {
        _message.value = null
    }

    private fun updateUser(user: AppUser, fields: Map<String, Any>, successText: String) {
        if (_saving.value) return
        viewModelScope.launch {
            _saving.value = true
            val result = repository.updateUser(user.uid, fields)
            _saving.value = false
            _message.value = result.fold(
                onSuccess = { saved -> successText + if (saved) "" else " (will sync when online)" },
                onFailure = { "Could not save: ${it.localizedMessage ?: "unknown error"}" }
            )
        }
    }
}