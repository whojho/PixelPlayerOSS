package io.github.whojho.larpplayer.presentation.viewmodel

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.whojho.larpplayer.data.plugin.PluginManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface PluginsEvent {
    data class Installed(val pluginName: String) : PluginsEvent
    data class Deleted(val pluginName: String) : PluginsEvent
    data class Failed(val message: String) : PluginsEvent
}

@HiltViewModel
class PluginsViewModel @Inject constructor(
    private val pluginManager: PluginManager,
) : ViewModel() {

    val state = pluginManager.state

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    private val _event = MutableStateFlow<PluginsEvent?>(null)
    val event: StateFlow<PluginsEvent?> = _event.asStateFlow()

    fun installFromZip(uri: Uri) {
        viewModelScope.launch {
            _busy.value = true
            pluginManager.installFromZip(uri)
                .onSuccess { manifest -> _event.value = PluginsEvent.Installed(manifest.name) }
                .onFailure { error -> _event.value = PluginsEvent.Failed(describe(error)) }
            _busy.value = false
        }
    }

    fun installSample() {
        viewModelScope.launch {
            _busy.value = true
            pluginManager.installSample()
                .onSuccess { manifest -> _event.value = PluginsEvent.Installed(manifest.name) }
                .onFailure { error -> _event.value = PluginsEvent.Failed(describe(error)) }
            _busy.value = false
        }
    }

    fun setEnabled(pluginId: String, enabled: Boolean) {
        viewModelScope.launch { pluginManager.setEnabled(pluginId, enabled) }
    }

    fun delete(pluginId: String) {
        viewModelScope.launch {
            val name = state.value.plugins.firstOrNull { it.id == pluginId }?.manifest?.name
            pluginManager.delete(pluginId)
                .onSuccess { _event.value = PluginsEvent.Deleted(name ?: pluginId) }
                .onFailure { error -> _event.value = PluginsEvent.Failed(describe(error)) }
        }
    }

    fun runCommand(pluginId: String, commandId: String) {
        pluginManager.runCommand(pluginId, commandId)
    }

    fun clearLogs(pluginId: String) {
        pluginManager.clearLogs(pluginId)
    }

    fun consumeEvent() {
        _event.value = null
    }

    private fun describe(error: Throwable): String =
        error.message?.trim().takeUnless { it.isNullOrEmpty() }
            ?: error::class.java.simpleName
}
