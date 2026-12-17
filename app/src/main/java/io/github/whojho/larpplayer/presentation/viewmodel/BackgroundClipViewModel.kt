package io.github.whojho.larpplayer.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import android.view.TextureView
import io.github.whojho.larpplayer.data.preferences.UserPreferencesRepository
import io.github.whojho.larpplayer.data.repository.SongVideoRepository
import io.github.whojho.larpplayer.data.video.ClipPowerMonitor
import io.github.whojho.larpplayer.data.video.ClipPowerState
import io.github.whojho.larpplayer.presentation.components.player.ClipPlaybackController
import io.github.whojho.larpplayer.presentation.components.player.ClipPlaybackMode
import io.github.whojho.larpplayer.presentation.components.player.ClipTarget
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/** Settings the clip layers read. Null until DataStore has answered, so nothing acts on a guess. */
data class ClipSettings(
    val enabled: Boolean,
    val startDelayMs: Long,
    val pauseOnPowerSave: Boolean,
    val inMini: Boolean
)

/**
 * Thin front for the singleton [ClipPlaybackController]. Layers ask for the clip of a target
 * (full player or mini pill); nothing here creates a player, so the ViewModel is cheap to recreate.
 */
@HiltViewModel
class BackgroundClipViewModel @Inject constructor(
    private val repository: SongVideoRepository,
    private val controller: ClipPlaybackController,
    powerMonitor: ClipPowerMonitor,
    userPreferencesRepository: UserPreferencesRepository
) : ViewModel() {

    private val songId = MutableStateFlow<String?>(null)

    val settings: StateFlow<ClipSettings?> = combine(
        userPreferencesRepository.backgroundClipsEnabledFlow,
        userPreferencesRepository.backgroundClipStartDelayMsFlow,
        userPreferencesRepository.backgroundClipPauseOnPowerSaveFlow,
        userPreferencesRepository.backgroundClipInMiniPlayerFlow
    ) { enabled, delayMs, pause, inMini -> ClipSettings(enabled, delayMs, pause, inMini) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val hasClip: StateFlow<Boolean> = songId
        .filterNotNull()
        .flatMapLatest { id -> repository.observeForSong(id).map { it != null } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val power: StateFlow<ClipPowerState> = powerMonitor.state

    val frame = controller.frame

    init {
        viewModelScope.launch {
            runCatching { repository.relinkOrphanedVideos() }
                .onFailure { Timber.w(it, "Clip: relink failed") }
        }
    }

    fun setSong(id: String) {
        songId.value = id
    }

    fun request(target: ClipTarget, songId: String, mode: ClipPlaybackMode) =
        controller.request(target, songId, mode)

    fun attachView(target: ClipTarget, view: TextureView) = controller.attachView(target, view)

    fun detachView(target: ClipTarget, view: TextureView) = controller.detachView(target, view)
}
