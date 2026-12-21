package com.example.piliplus.feature.tools

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class ToolLogsUiState(
    val entries: List<ToolLogEntry> = emptyList(),
    val query: String = "",
) {
    val filteredEntries: List<ToolLogEntry> get() = entries.filter {
        query.isBlank() || it.message.contains(query, true) || it.component.contains(query, true)
    }
}

/** Initializes the shared log repository once per tool navigation entry. */
internal class ToolLogsViewModel private constructor(
    context: Context,
    private val savedStateHandle: SavedStateHandle,
) : ViewModel() {
    private val mutableState = MutableStateFlow(ToolLogsUiState(query = savedStateHandle.get<String>(QUERY).orEmpty()))
    val state: StateFlow<ToolLogsUiState> = mutableState.asStateFlow()

    init {
        viewModelScope.launch {
            ToolLog.initialize(context.applicationContext)
            ToolLog.entries.collect { entries -> mutableState.update { it.copy(entries = entries) } }
        }
    }

    fun setQuery(query: String) {
        savedStateHandle[QUERY] = query
        mutableState.update { it.copy(query = query) }
    }
    fun clear() = ToolLog.clear()
    fun exportText(): String = ToolLog.exportText()

    companion object {
        private const val QUERY = "tool_logs_query"

        fun factory(context: Context): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                require(modelClass.isAssignableFrom(ToolLogsViewModel::class.java))
                return ToolLogsViewModel(context.applicationContext, extras.createSavedStateHandle()) as T
            }
        }
    }
}
