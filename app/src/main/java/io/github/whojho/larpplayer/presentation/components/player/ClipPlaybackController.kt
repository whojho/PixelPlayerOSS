package io.github.whojho.larpplayer.presentation.components.player

import android.content.Context
import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.whojho.larpplayer.data.repository.SongVideoRepository
import io.github.whojho.larpplayer.data.video.ClipSegmentManager
import io.github.whojho.larpplayer.data.video.ClipSource
import io.github.whojho.larpplayer.data.video.ClipSourceResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

enum class ClipTarget { MINI, FULL }

data class ClipFrame(
    val songId: String? = null,
    val uri: Uri? = null,
    val activeTarget: ClipTarget? = null,
    val firstFrameRendered: Boolean = false,
    val videoSize: VideoSize = VideoSize.UNKNOWN,
    val failed: Boolean = false
) {
    fun isShowing(target: ClipTarget, songId: String) =
        this.songId == songId && activeTarget == target && uri != null && !failed && firstFrameRendered
}

/**
 * The one muted, focus-free ExoPlayer behind both the mini pill and the full player. FULL wins
 * over MINI; the player moves between their TextureViews, is created only when a layer asks for
 * it (never from an animation frame: layers only ask once settled) and is released when nobody does.
 * Every method must be called on the main thread.
 */
@Singleton
class ClipPlaybackController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val resolver: ClipSourceResolver,
    private val repository: SongVideoRepository,
    private val segments: ClipSegmentManager
) {
    private class Request(val songId: String, val mode: ClipPlaybackMode)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val requests = HashMap<ClipTarget, Request>()
    private val views = HashMap<ClipTarget, TextureView>()
    private val _frame = MutableStateFlow(ClipFrame())
    val frame: StateFlow<ClipFrame> = _frame

    private var player: ExoPlayer? = null
    private var loadJob: Job? = null
    private var loadedSongId: String? = null
    private var source: ClipSource? = null
    private var boundTarget: ClipTarget? = null
    private var boundView: TextureView? = null

    fun request(target: ClipTarget, songId: String, mode: ClipPlaybackMode) {
        if (mode == ClipPlaybackMode.RELEASED) requests.remove(target) else requests[target] = Request(songId, mode)
        reconcile()
    }

    fun attachView(target: ClipTarget, view: TextureView) {
        views[target] = view
        reconcile()
    }

    fun detachView(target: ClipTarget, view: TextureView) {
        if (views[target] === view) views.remove(target)
        if (boundView === view) {
            player?.clearVideoTextureView(view)
            boundView = null
            boundTarget = null
        }
        reconcile()
    }

    private fun reconcile() {
        val full = requests[ClipTarget.FULL]
        val mini = requests[ClipTarget.MINI]
        val target = if (full != null) ClipTarget.FULL else if (mini != null) ClipTarget.MINI else null
        val request = full ?: mini
        if (target == null || request == null) {
            release()
            return
        }
        val p = player ?: createPlayer().also { player = it }
        if (loadedSongId != request.songId) load(request.songId)
        if (boundTarget != target || boundView !== views[target]) bindSurface(p, target)
        p.playWhenReady = request.mode == ClipPlaybackMode.PLAYING
    }

    private fun bindSurface(p: ExoPlayer, target: ClipTarget) {
        boundView?.let { p.clearVideoTextureView(it) }
        val view = views[target]
        boundTarget = target
        boundView = view
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .apply { if (target == ClipTarget.MINI) setMaxVideoSize(854, 480) else setMaxVideoSize(1280, 720) }
            .build()
        // Hold the old frame state until the new surface reports its first frame.
        _frame.value = _frame.value.copy(activeTarget = if (view != null) target else null, firstFrameRendered = false)
        if (view != null) p.setVideoTextureView(view)
    }

    private fun load(songId: String) {
        loadJob?.cancel()
        loadedSongId = songId
        source = null
        _frame.value = ClipFrame(songId = songId, activeTarget = boundTarget)
        loadJob = scope.launch {
            // Re-resolves when the clip is replaced or removed; segment readiness alone doesn't re-emit,
            // so a freshly rendered segment is only picked up at the next start.
            repository.observeForSong(songId).map { it?.videoUri }.distinctUntilChanged().collect {
                applySource(resolver.resolve(songId))
            }
        }
    }

    private fun applySource(src: ClipSource) {
        val p = player ?: return
        if (loadedSongId != src.songId) return
        source = src
        _frame.value = _frame.value.copy(songId = src.songId, uri = src.uri, firstFrameRendered = false, failed = false)
        if (src.uri == null) {
            p.stop()
            p.clearMediaItems()
        } else {
            p.setMediaItem(MediaItem.fromUri(src.uri))
            p.prepare()
        }
    }

    private val listener = object : Player.Listener {
        override fun onRenderedFirstFrame() {
            _frame.value = _frame.value.copy(firstFrameRendered = true)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            _frame.value = _frame.value.copy(videoSize = videoSize)
        }

        override fun onPlayerError(error: PlaybackException) {
            val src = source ?: return
            val p = player ?: return
            val fallback = src.fallbackUri
            if (src.isRendered && fallback != null) {
                Timber.w(error, "Clip: rendered segment failed for %s, rolling back to the original", src.songId)
                scope.launch { segments.markFailed(src.songId) }
                applySource(ClipSource(src.songId, fallback))
            } else {
                Timber.w(error, "Clip: playback failed for %s, falling back to the cover", src.songId)
                _frame.value = _frame.value.copy(failed = true, firstFrameRendered = false)
                p.stop()
                p.clearMediaItems()
            }
        }
    }

    @OptIn(UnstableApi::class)
    private fun createPlayer(): ExoPlayer =
        ExoPlayer.Builder(context)
            .setLoadControl(
                DefaultLoadControl.Builder()
                    .setBufferDurationsMs(2_000, 2_500, 500, 1_000)
                    .setPrioritizeTimeOverSizeThresholds(true)
                    .build()
            )
            .setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ false)
            .setHandleAudioBecomingNoisy(false)
            .build()
            .apply {
                volume = 0f
                // Loop seam: key frame at the segment start (see ClipRenderWorker) and a TextureView,
                // which keeps showing the last frame across the seek, so no black frame or jump.
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = false
                trackSelectionParameters = trackSelectionParameters.buildUpon()
                    .setMaxVideoSize(1280, 720)
                    .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                    .build()
                addListener(listener)
            }

    private fun release() {
        loadJob?.cancel()
        loadJob = null
        player?.let {
            it.removeListener(listener)
            boundView?.let { v -> it.clearVideoTextureView(v) }
            it.release()
        }
        player = null
        boundView = null
        boundTarget = null
        loadedSongId = null
        source = null
        _frame.value = ClipFrame()
    }
}
