package io.github.whojho.larpplayer.presentation.components.player

import android.content.Context
import android.graphics.Matrix
import android.net.Uri
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.C
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import io.github.whojho.larpplayer.presentation.viewmodel.BackgroundClipViewModel
import io.github.whojho.larpplayer.presentation.viewmodel.PlayerSheetState
import kotlinx.coroutines.delay
import timber.log.Timber

/**
 * Entry point used by FullPlayerContent. Emits nothing until the sheet has finished expanding
 * ([allowRealtimeUpdates] is the existing "fully open, nothing occluding" flag), so the clip's
 * ViewModel and ExoPlayer never exist during the expand animation or in the prewarm layer, which
 * passes allowRealtimeUpdates = false. Collapsing starts by flipping [currentSheetState], which
 * removes the layer and releases the player.
 *
 * Must be placed BEFORE the Scaffold in a Box so it sits behind the player content.
 */
@Composable
internal fun BackgroundClipHost(
    songId: String,
    currentSheetState: PlayerSheetState,
    allowRealtimeUpdates: Boolean,
    isPlayingProvider: () -> Boolean,
    isOverlayOpen: Boolean,
    modifier: Modifier = Modifier
) {
    val isExpanded = currentSheetState == PlayerSheetState.EXPANDED
    var settledSinceExpand by remember(isExpanded) { mutableStateOf(false) }
    LaunchedEffect(isExpanded, allowRealtimeUpdates) {
        if (isExpanded && allowRealtimeUpdates) settledSinceExpand = true
    }
    if (isExpanded && settledSinceExpand) {
        BackgroundClipLayer(
            songId = songId,
            sheetSettled = allowRealtimeUpdates,
            isPlayingProvider = isPlayingProvider,
            isOverlayOpen = isOverlayOpen,
            modifier = modifier
        )
    }
}

@Composable
private fun BackgroundClipLayer(
    songId: String,
    sheetSettled: Boolean,
    isPlayingProvider: () -> Boolean,
    isOverlayOpen: Boolean,
    modifier: Modifier
) {
    val context = LocalContext.current
    val viewModel: BackgroundClipViewModel = hiltViewModel()
    LaunchedEffect(songId) { viewModel.setSong(songId) }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val source by viewModel.source.collectAsStateWithLifecycle()
    // A result for the previous song must never drive the new one: stop it the moment the id changes.
    val clipUri: Uri? = source?.takeIf { it.songId == songId }?.uri
    val isForeground by rememberIsAppForeground()
    val isMusicPlaying by remember(isPlayingProvider) { derivedStateOf { isPlayingProvider() } }

    val mode = resolveClipPlaybackMode(
        BackgroundClipInputs(
            featureEnabled = settings?.enabled == true,
            hasClip = clipUri != null,
            sheetState = PlayerSheetState.EXPANDED,
            sheetSettled = sheetSettled,
            hasSettledSinceExpand = true,
            isMusicPlaying = isMusicPlaying,
            isAppForeground = isForeground,
            isOverlayOpen = isOverlayOpen
        )
    )

    // The configured delay counts from the sheet having settled, and only the first start waits.
    var startAllowed by remember { mutableStateOf(false) }
    val wantsClip = mode != ClipPlaybackMode.RELEASED
    val configuredDelayMs = settings?.startDelayMs ?: 0L
    LaunchedEffect(wantsClip) {
        if (wantsClip && !startAllowed) {
            delay(clipStartDelayMs(isFirstStartSinceOpen = true, configuredDelayMs = configuredDelayMs))
            startAllowed = true
        }
    }

    val shouldHavePlayer = startAllowed && wantsClip
    var player by remember { mutableStateOf<ExoPlayer?>(null) }
    DisposableEffect(shouldHavePlayer) {
        if (!shouldHavePlayer) return@DisposableEffect onDispose { }
        val created = createClipPlayer(context)
        player = created
        onDispose {
            player = null
            created.release()
        }
    }

    var firstFrameRendered by remember { mutableStateOf(false) }
    var failedUri by remember { mutableStateOf<Uri?>(null) }
    var videoSize by remember { mutableStateOf(VideoSize.UNKNOWN) }

    DisposableEffect(player) {
        val p = player ?: return@DisposableEffect onDispose { }
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                firstFrameRendered = true
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                videoSize = size
            }

            override fun onPlayerError(error: PlaybackException) {
                Timber.w(error, "Clip: playback failed, falling back to the cover")
                failedUri = p.currentMediaItem?.localConfiguration?.uri
                firstFrameRendered = false
            }
        }
        p.addListener(listener)
        onDispose { p.removeListener(listener) }
    }

    LaunchedEffect(player, clipUri, failedUri) {
        val p = player ?: return@LaunchedEffect
        firstFrameRendered = false
        if (clipUri == null || clipUri == failedUri) {
            p.stop()
            p.clearMediaItems()
        } else {
            p.setMediaItem(MediaItem.fromUri(clipUri))
            p.prepare()
        }
    }

    LaunchedEffect(player, mode) {
        player?.playWhenReady = mode == ClipPlaybackMode.PLAYING
    }

    val videoVisible = player != null && firstFrameRendered && clipUri != null && clipUri != failedUri
    val videoAlpha = remember { Animatable(0f) }
    LaunchedEffect(videoVisible) {
        videoAlpha.animateTo(if (videoVisible) 1f else 0f, tween(if (videoVisible) 600 else 200))
    }

    val activePlayer = player
    if (activePlayer != null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .graphicsLayer { alpha = videoAlpha.value }
        ) {
            key(activePlayer) {
                ClipTextureSurface(player = activePlayer, videoSize = videoSize)
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                Color.Black.copy(alpha = 0.45f),
                                Color.Black.copy(alpha = 0.20f),
                                Color.Black.copy(alpha = 0.65f)
                            )
                        )
                    )
            )
        }
    }
}

@Composable
private fun ClipTextureSurface(player: ExoPlayer, videoSize: VideoSize) {
    val latestSize = rememberUpdatedState(videoSize)
    AndroidView(
        modifier = Modifier
            .fillMaxSize()
            .clipToBounds(),
        factory = { ctx ->
            TextureView(ctx).also { view ->
                view.isOpaque = false
                view.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                    applyCenterCrop(v as TextureView, latestSize.value)
                }
                player.setVideoTextureView(view)
            }
        },
        update = { view -> applyCenterCrop(view, videoSize) },
        onRelease = { view -> player.clearVideoTextureView(view) }
    )
}

/** TextureView stretches the video to its bounds; undo that and crop to fill, keeping the aspect. */
private fun applyCenterCrop(view: TextureView, size: VideoSize) {
    val vw = view.width.toFloat()
    val vh = view.height.toFloat()
    if (vw <= 0f || vh <= 0f || size.width <= 0 || size.height <= 0) return
    val videoAspect = size.width * size.pixelWidthHeightRatio / size.height
    val viewAspect = vw / vh
    val scaleX = if (videoAspect > viewAspect) videoAspect / viewAspect else 1f
    val scaleY = if (videoAspect > viewAspect) 1f else viewAspect / videoAspect
    view.setTransform(Matrix().apply { setScale(scaleX, scaleY, vw / 2f, vh / 2f) })
}

/** A muted, focus-free, 720p-capped, short-buffer player that never touches the main player or session. */
@OptIn(UnstableApi::class)
private fun createClipPlayer(context: Context): ExoPlayer =
    ExoPlayer.Builder(context.applicationContext)
        .setLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(
                    /* minBufferMs = */ 2_000,
                    /* maxBufferMs = */ 2_500,
                    /* bufferForPlaybackMs = */ 500,
                    /* bufferForPlaybackAfterRebufferMs = */ 1_000
                )
                .setPrioritizeTimeOverSizeThresholds(true)
                .build()
        )
        .setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ false)
        .setHandleAudioBecomingNoisy(false)
        .build()
        .apply {
            volume = 0f
            repeatMode = Player.REPEAT_MODE_ONE
            playWhenReady = false
            trackSelectionParameters = trackSelectionParameters.buildUpon()
                .setMaxVideoSize(1280, 720)
                .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                .build()
        }

@Composable
private fun rememberIsAppForeground(): State<Boolean> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state = remember(lifecycle) {
        mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, _ ->
            state.value = lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return state
}
