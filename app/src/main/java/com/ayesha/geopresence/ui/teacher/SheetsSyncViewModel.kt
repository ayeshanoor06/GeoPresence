package com.ayesha.geopresence.ui.teacher

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.ayesha.geopresence.data.model.ClassInfo
import com.ayesha.geopresence.sheets.SheetsClient
import com.ayesha.geopresence.sheets.SheetsConfig
import com.ayesha.geopresence.sheets.SheetsConfigStore
import com.ayesha.geopresence.sheets.SheetsQueueStore
import com.ayesha.geopresence.sheets.SheetsReply
import com.ayesha.geopresence.sheets.SheetsSync
import com.ayesha.geopresence.sheets.SyncItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SheetsSyncUiState(
    val url: String = "",
    val token: String = "",
    val configured: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false,
    val items: List<SyncItem> = emptyList()
)

class SheetsSyncViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application
    private val configStore = SheetsConfigStore(application)

    private val _state = MutableStateFlow(SheetsSyncUiState())
    val state: StateFlow<SheetsSyncUiState> = _state.asStateFlow()

    private var uid: String? = null
    private var watchJob: Job? = null

    fun bind(teacherUid: String) {
        if (uid == teacherUid) return
        uid = teacherUid
        watchJob?.cancel()
        _state.value = SheetsSyncUiState()
        watchJob = viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { configStore.get(teacherUid) }
            if (saved != null) {
                _state.update { it.copy(url = saved.url, token = saved.token, configured = true) }
            }
            SheetsQueueStore.get(app).observe(teacherUid)
                .collect { items -> _state.update { it.copy(items = items) } }
        }
    }

    fun setUrl(value: String) = _state.update { it.copy(url = value.trim(), message = null) }

    fun setToken(value: String) = _state.update { it.copy(token = value.trim(), message = null) }

    fun save() {
        val teacherUid = uid ?: return
        val config = checkedInput() ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            val result = withContext(Dispatchers.IO) { configStore.save(teacherUid, config) }
            result.onSuccess { SheetsSync.retryFailed(app, teacherUid) }   // also starts waiting rows
            _state.update {
                it.copy(
                    busy = false,
                    configured = it.configured || result.isSuccess,
                    message = if (result.isSuccess) "Saved on this phone."
                    else "Could not save: ${result.exceptionOrNull()?.localizedMessage}",
                    isError = result.isFailure
                )
            }
        }
    }

    /** Checks what is typed in the boxes right now, saved or not. It writes nothing to the sheet. */
    fun testConnection() {
        val config = checkedInput() ?: return
        viewModelScope.launch {
            _state.update { it.copy(busy = true, message = null) }
            val reply = SheetsClient.ping(config)
            _state.update {
                when (reply) {
                    is SheetsReply.Ok -> it.copy(
                        busy = false, isError = false,
                        message = "Connected to \"${reply.sheetName}\"."
                    )
                    is SheetsReply.Failed -> it.copy(
                        busy = false, isError = true, message = reply.message
                    )
                }
            }
        }
    }

    fun retryFailed() {
        uid?.let { SheetsSync.retryFailed(app, it) }
    }

    fun sendDates(info: ClassInfo, dates: List<String>) {
        uid?.let { SheetsSync.sendDates(app, it, info, dates) }
    }

    private fun checkedInput(): SheetsConfig? {
        val current = _state.value
        if (current.busy) return null
        val problem = when {
            current.url.isBlank() || current.token.isBlank() -> "Enter the Web app URL and the secret token."
            else -> SheetsClient.urlProblem(current.url)
        }
        if (problem != null) {
            _state.update { it.copy(message = problem, isError = true) }
            return null
        }
        return SheetsConfig(current.url, current.token)
    }
}