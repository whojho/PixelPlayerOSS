package io.github.whojho.larpplayer.data.video

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.whojho.larpplayer.data.preferences.UserPreferencesRepository
import io.github.whojho.larpplayer.data.repository.SongVideoRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Picks what to play for a song at the moment a clip starts: the rendered segment when READY,
 * otherwise the original (queueing a render lazily). A segment that becomes READY later is
 * picked up at the next start, never swapped in mid-playback.
 */
@Singleton
class ClipSourceResolver @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: SongVideoRepository,
    private val manager: ClipSegmentManager,
    private val preferences: UserPreferencesRepository
) {
    suspend fun resolve(songId: String): ClipSource = withContext(Dispatchers.IO) {
        val binding = repository.getForSong(songId) ?: return@withContext ClipSource(songId, null)
        val original = Uri.parse(binding.videoUri)
        val originalOk = ClipFiles.isReadable(context.contentResolver, original)
        if (preferences.backgroundClipUseRenderedSegmentsFlow.first()) {
            runCatching {
                manager.readyFile(songId, binding.videoUri)?.let { file ->
                    return@withContext ClipSource(songId, Uri.fromFile(file), original.takeIf { originalOk }, true)
                }
                if (originalOk) manager.ensureRendered(songId, binding.videoUri)
            }.onFailure { Timber.w(it, "Clip: segment lookup failed for %s", songId) }
        }
        if (originalOk) ClipSource(songId, original)
        else {
            Timber.w("Clip: file for song %s is unavailable: %s", songId, binding.videoUri)
            ClipSource(songId, null)
        }
    }
}
