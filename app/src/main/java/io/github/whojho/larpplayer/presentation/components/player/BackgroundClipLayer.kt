package io.github.whojho.larpplayer.presentation.components.player

import android.graphics.Matrix
import android.view.TextureView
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.VideoSize
import io.github.whojho.larpplayer.data.video.isPowerConstrained
import io.github.whojho.larpplayer.presentation.viewmodel.BackgroundClipViewModel
import io.github.whojho.larpplayer.presentation.viewmodel.PlayerSheetState
import kotlinx.coroutines.delay

/**
 * Entry point used by FullPlayerContent. Emits nothing until the sheet has finished expanding
 * ([allowRealtimeUpdates]), so no ViewModel or player is created during the expand animation.
 * [onClipVisibleChange] reports whether a frame of the clip is on screen; FullPlayerContent uses
 * it to switch its text colours to light values.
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
    modifier: Modifier = Modifier,
    onClipVisibleChange: (Boolean) -> Unit = {}
) {
    val isExpanded = currentSheetState == PlayerSheetState.EXPANDED
    var settledSinceExpand by remember(isExpanded) { mutableStateOf(false) }
    LaunchedEffect(isExpanded, allowRealtimeUpdates) {
        if (isExpanded && allowRealtimeUpdates) settledSinceExpand = true
    }
    val layerActive = isExpanded && settledSinceExpand
    val latestOnVisible = rememberUpdatedState(onClipVisibleChange)
    // Collapsing removes the layer, but the host may stay composed (prewarm): clear the colours here.
    LaunchedEffect(layerActive) { if (!layerActive) latestOnVisible.value(false) }
    if (layerActive) {
        BackgroundClipLayer(
            songId = songId,
            sheetSettled = allowRealtimeUpdates,
            isPlayingProvider = isPlayingProvider,
            isOverlayOpen = isOverlayOpen,
            modifier = modifier,
            onClipVisibleChange = onClipVisibleChange
        )
    }
}

@Composable
private fun BackgroundClipLayer(
    songId: String,
    sheetSettled: Boolean,
    isPlayingProvider: () -> Boolean,
    isOverlayOpen: Boolean,
    modifier: Modifier,
    onClipVisibleChange: (Boolean) -> Unit
) {
    val viewModel: BackgroundClipViewModel = hiltViewModel()
    LaunchedEffect(songId) { viewModel.setSong(songId) }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val power by viewModel.power.collectAsStateWithLifecycle()
    val hasClip by viewModel.hasClip.collectAsStateWithLifecycle()
    val frame by viewModel.frame.collectAsStateWithLifecycle()
    val isForeground by rememberIsAppForeground()
    val isMusicPlaying by remember(isPlayingProvider) { derivedStateOf { isPlayingProvider() } }

    val current = settings
    val mode = resolveClipPlaybackMode(
        BackgroundClipInputs(
            featureEnabled = current?.enabled == true,
            hasClip = hasClip,
            sheetState = PlayerSheetState.EXPANDED,
            sheetSettled = sheetSettled,
            hasSettledSinceExpand = true,
            isMusicPlaying = isMusicPlaying,
            isAppForeground = isForeground,
            isOverlayOpen = isOverlayOpen,
            isPowerConstrained = isPowerConstrained(power, current?.pauseOnPowerSave ?: true)
        )
    )

    // The configured delay counts from the sheet having settled; only the first start waits.
    var startAllowed by remember { mutableStateOf(false) }
    val wantsClip = mode != ClipPlaybackMode.RELEASED
    val configuredDelayMs = current?.startDelayMs ?: 0L
    LaunchedEffect(wantsClip) {
        if (wantsClip && !startAllowed) {
            delay(clipStartDelayMs(isFirstStartSinceOpen = true, configuredDelayMs = configuredDelayMs))
            startAllowed = true
        }
    }
    val effectiveMode = if (startAllowed) mode else ClipPlaybackMode.RELEASED

    LaunchedEffect(songId, effectiveMode) {
        viewModel.request(ClipTarget.FULL, songId, effectiveMode)
    }
    DisposableEffect(songId) {
        onDispose { viewModel.request(ClipTarget.FULL, songId, ClipPlaybackMode.RELEASED) }
    }

    val showVideo = frame.isShowing(ClipTarget.FULL, songId)
    LaunchedEffect(showVideo) { onClipVisibleChange(showVideo) }
    val videoAlpha = remember { Animatable(0f) }
    LaunchedEffect(showVideo) {
        videoAlpha.animateTo(if (showVideo) 1f else 0f, tween(if (showVideo) 600 else 200))
    }

    if (effectiveMode != ClipPlaybackMode.RELEASED) {
        Box(
            modifier = modifier
                .fillMaxSize()
                // Read only inside the draw phase: the value changes every frame of the fade.
                .graphicsLayer { alpha = videoAlpha.value }
        ) {
            ClipSurface(target = ClipTarget.FULL, videoSize = frame.videoSize, viewModel = viewModel)
            ClipScrim()
        }
    }
}

@Composable
internal fun ClipScrim() {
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

/** TextureView owned by the controller for [target]; the player is bound to it while it lives. */
@Composable
internal fun ClipSurface(target: ClipTarget, videoSize: VideoSize, viewModel: BackgroundClipViewModel) {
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
                viewModel.attachView(target, view)
            }
        },
        update = { view -> applyCenterCrop(view, videoSize) },
        onRelease = { view -> viewModel.detachView(target, view) }
    )
}

/** TextureView stretches the video to its bounds; undo that and crop to fill, keeping the aspect. */
internal fun applyCenterCrop(view: TextureView, size: VideoSize) {
    val vw = view.width.toFloat()
    val vh = view.height.toFloat()
    if (vw <= 0f || vh <= 0f || size.width <= 0 || size.height <= 0) return
    val videoAspect = size.width * size.pixelWidthHeightRatio / size.height
    val viewAspect = vw / vh
    val scaleX = if (videoAspect > viewAspect) videoAspect / viewAspect else 1f
    val scaleY = if (videoAspect > viewAspect) 1f else viewAspect / videoAspect
    view.setTransform(Matrix().apply { setScale(scaleX, scaleY, vw / 2f, vh / 2f) })
}

@Composable
internal fun rememberIsAppForeground(): State<Boolean> {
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
