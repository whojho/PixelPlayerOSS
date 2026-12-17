package io.github.whojho.larpplayer.presentation.viewmodel

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.whojho.larpplayer.data.database.ClipRenderStatus
import io.github.whojho.larpplayer.data.model.Song
import io.github.whojho.larpplayer.data.video.ClipSegmentManager
import kotlinx.coroutines.flow.combine
import io.github.whojho.larpplayer.data.repository.SongVideoRepository
import io.github.whojho.larpplayer.data.video.ClipFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/** What the song editor shows about the clip attached to the song being edited. */
data class SongClipEditorState(
    val isBound: Boolean = false,
    val uriString: String? = null,
    val fileName: String? = null,
    /** False when the file was moved, deleted or its access was revoked. */
    val isAvailable: Boolean = true,
    /** Render state of the short loop; null when no segment row exists yet. */
    val renderStatus: ClipRenderStatus? = null
)

@HiltViewModel
class SongClipEditorViewModel @Inject constructor(
    private val repository: SongVideoRepository,
    private val segments: ClipSegmentManager,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val songId = MutableStateFlow<String?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<SongClipEditorState> = songId
        .filterNotNull()
        .flatMapLatest { id ->
            combine(repository.observeForSong(id), segments.observe(id)) { entity, cache ->
                if (entity == null) {
                    SongClipEditorState()
                } else {
                    val uri = Uri.parse(entity.videoUri)
                    SongClipEditorState(
                        isBound = true,
                        uriString = entity.videoUri,
                        fileName = ClipFiles.displayName(context.contentResolver, uri),
                        isAvailable = ClipFiles.isReadable(context.contentResolver, uri),
                        renderStatus = cache?.takeIf { it.sourceUri == entity.videoUri }?.renderStatus
                    )
                }
            }
        }
        .flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SongClipEditorState())

    fun setSong(id: String) {
        songId.value = id
    }

    fun attach(song: Song, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val previous = repository.getForSong(song.id)?.videoUri
            ClipFiles.takePersistableRead(context.contentResolver, uri)
            repository.bind(song.id, song.title, song.displayArtist, uri.toString())
            if (previous != null && previous != uri.toString()) releaseIfUnused(previous, song.id)
        }
    }

    fun remove(song: Song) {
        viewModelScope.launch(Dispatchers.IO) {
            val previous = repository.getForSong(song.id)?.videoUri
            repository.unbind(song.id)
            if (previous != null) releaseIfUnused(previous, song.id)
        }
    }

    private suspend fun releaseIfUnused(rawUri: String, songId: String) {
        if (repository.isUriUsedByOtherSong(rawUri, songId)) return
        runCatching { ClipFiles.releasePersistableRead(context.contentResolver, Uri.parse(rawUri)) }
            .onFailure { Timber.d(it, "Clip: release failed") }
    }
}
