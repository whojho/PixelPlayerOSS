package io.github.whojho.larpplayer.presentation.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.whojho.larpplayer.data.preferences.UserPreferencesRepository
import io.github.whojho.larpplayer.data.repository.SongVideoRepository
import io.github.whojho.larpplayer.data.video.ClipFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/** The clip resolved for [songId]; [uri] is null when the song has none or its file is unreadable. */
data class ClipSource(val songId: String, val uri: Uri?)

data class ClipSettings(val enabled: Boolean, val startDelayMs: Long)

/**
 * Feeds the background clip layer. It is created only after the full player has settled open
 * (see BackgroundClipHost), so none of this work lands on the expand animation. All lookups and
 * file checks run on [Dispatchers.IO].
 */
@HiltViewModel
class BackgroundClipViewModel @Inject constructor(
    private val repository: SongVideoRepository,
    userPreferencesRepository: UserPreferencesRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val songId = MutableStateFlow<String?>(null)

    /** Null until DataStore has answered, so the layer never acts on a guessed default. */
    val settings: StateFlow<ClipSettings?> = combine(
        userPreferencesRepository.backgroundClipsEnabledFlow,
        userPreferencesRepository.backgroundClipStartDelayMsFlow
    ) { enabled, delayMs -> ClipSettings(enabled, delayMs) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val source: StateFlow<ClipSource?> = songId
        .filterNotNull()
        .flatMapLatest { id ->
            repository.observeForSong(id).map { entity ->
                ClipSource(id, entity?.let { resolveReadable(id, it.videoUri) })
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    init {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { repository.relinkOrphanedVideos() }
                .onFailure { Timber.w(it, "Clip: relink failed") }
        }
    }

    fun setSong(id: String) {
        songId.value = id
    }

    private fun resolveReadable(songId: String, rawUri: String): Uri? {
        val uri = Uri.parse(rawUri)
        if (ClipFiles.isReadable(context.contentResolver, uri)) return uri
        Timber.w("Clip: file for song %s is unavailable: %s", songId, rawUri)
        return null
    }
}
