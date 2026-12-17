package io.github.whojho.larpplayer.presentation.components.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import io.github.whojho.larpplayer.presentation.viewmodel.BackgroundClipViewModel
import io.github.whojho.larpplayer.data.video.isPowerConstrained
import io.github.whojho.larpplayer.presentation.viewmodel.PlayerSheetState

/**
 * The same clip drawn behind the collapsed mini pill, at 480p. It only plays while the sheet is
 * collapsed and settled; while the sheet moves or the full player is open the controller keeps
 * the player paused and the full player's layer owns the surface.
 */
@Composable
internal fun BackgroundClipMini(
    songId: String,
    sheetState: PlayerSheetState,
    miniSettled: Boolean,
    isMusicPlaying: Boolean,
    onVisibleChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val viewModel: BackgroundClipViewModel = hiltViewModel()
    LaunchedEffect(songId) { viewModel.setSong(songId) }

    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val power by viewModel.power.collectAsStateWithLifecycle()
    val hasClip by viewModel.hasClip.collectAsStateWithLifecycle()
    val frame by viewModel.frame.collectAsStateWithLifecycle()
    val isForeground by rememberIsAppForeground()

    val current = settings
    val mode = resolveMiniClipPlaybackMode(
        MiniClipInputs(
            featureEnabled = current?.enabled == true,
            miniEnabled = current?.inMini == true,
            hasClip = hasClip,
            sheetState = sheetState,
            miniSettled = miniSettled,
            isMusicPlaying = isMusicPlaying,
            isAppForeground = isForeground,
            isScreenOn = power.isScreenInteractive,
            isPowerConstrained = isPowerConstrained(power, current?.pauseOnPowerSave ?: true)
        )
    )

    LaunchedEffect(songId, mode) { viewModel.request(ClipTarget.MINI, songId, mode) }
    DisposableEffect(songId) {
        onDispose { viewModel.request(ClipTarget.MINI, songId, ClipPlaybackMode.RELEASED) }
    }

    val showVideo = frame.isShowing(ClipTarget.MINI, songId)
    val latestOnVisible = rememberUpdatedState(onVisibleChange)
    LaunchedEffect(showVideo) { latestOnVisible.value(showVideo) }
    DisposableEffect(Unit) { onDispose { latestOnVisible.value(false) } }
    val videoAlpha = remember { Animatable(0f) }
    LaunchedEffect(showVideo) {
        videoAlpha.animateTo(if (showVideo) 1f else 0f, tween(if (showVideo) 400 else 150))
    }

    if (mode != ClipPlaybackMode.RELEASED) {
        Box(modifier = modifier.fillMaxSize().graphicsLayer { alpha = videoAlpha.value }) {
            ClipSurface(target = ClipTarget.MINI, videoSize = frame.videoSize, viewModel = viewModel)
            ClipScrim()
        }
    }
}

/**
 * Pill text and icons switch to light colours while the mini clip shows, animated like the
 * full player's. Returns [base] unchanged in spirit when the clip is off.
 */
@Composable
internal fun rememberClipAdaptedColorScheme(base: ColorScheme, clipVisible: Boolean): ColorScheme {
    val onPrimaryContainer by animateColorAsState(
        targetValue = if (clipVisible) Color.White else base.onPrimaryContainer,
        animationSpec = tween(420),
        label = "MiniClipOnPrimaryContainer"
    )
    val primary by animateColorAsState(
        targetValue = if (clipVisible) Color.White else base.primary,
        animationSpec = tween(420),
        label = "MiniClipPrimary"
    )
    val onPrimary by animateColorAsState(
        targetValue = if (clipVisible) Color.Black else base.onPrimary,
        animationSpec = tween(420),
        label = "MiniClipOnPrimary"
    )
    return base.copy(onPrimaryContainer = onPrimaryContainer, primary = primary, onPrimary = onPrimary)
}
