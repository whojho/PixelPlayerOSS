package io.github.whojho.larpplayer.presentation.components.player

import io.github.whojho.larpplayer.presentation.viewmodel.PlayerSheetState

/** What the background clip's ExoPlayer should be doing right now. */
enum class ClipPlaybackMode {
    /** No player instance: collapsed, feature off, no clip, or the sheet never settled open. */
    RELEASED,

    /** Instance kept (prepared, first frame cached) but not rendering. */
    PAUSED,

    PLAYING
}

internal data class BackgroundClipInputs(
    val featureEnabled: Boolean,
    val hasClip: Boolean,
    val sheetState: PlayerSheetState,
    /** True once the sheet finished expanding and nothing (queue, drag) is occluding it. */
    val sheetSettled: Boolean,
    /** True once the sheet has been fully open at least once since it started expanding. */
    val hasSettledSinceExpand: Boolean,
    val isMusicPlaying: Boolean,
    val isAppForeground: Boolean,
    /** Lyrics sheet, song info or another full-height overlay is open over the player. */
    val isOverlayOpen: Boolean,
    /** Battery saver, or under 15% and not charging (see isPowerConstrained). */
    val isPowerConstrained: Boolean = false
)

/**
 * Pure decision for the clip layer. The player is only created after the sheet has settled open
 * ([BackgroundClipInputs.hasSettledSinceExpand]) and is released as soon as collapsing starts.
 * Anything that hides or interrupts the player only pauses the clip.
 */
internal fun resolveClipPlaybackMode(input: BackgroundClipInputs): ClipPlaybackMode {
    if (!input.featureEnabled || !input.hasClip) return ClipPlaybackMode.RELEASED
    if (input.sheetState != PlayerSheetState.EXPANDED) return ClipPlaybackMode.RELEASED
    if (!input.hasSettledSinceExpand) return ClipPlaybackMode.RELEASED

    val shouldRun = input.sheetSettled &&
        input.isMusicPlaying &&
        input.isAppForeground &&
        !input.isOverlayOpen &&
        !input.isPowerConstrained
    return if (shouldRun) ClipPlaybackMode.PLAYING else ClipPlaybackMode.PAUSED
}

/**
 * Delay before the clip starts. Only the first start after the player opened waits; later songs
 * in the same open player start at once.
 */
internal fun clipStartDelayMs(isFirstStartSinceOpen: Boolean, configuredDelayMs: Long): Long =
    if (isFirstStartSinceOpen) configuredDelayMs.coerceIn(0L, 5000L) else 0L

internal data class MiniClipInputs(
    val featureEnabled: Boolean,
    val miniEnabled: Boolean,
    val hasClip: Boolean,
    val sheetState: PlayerSheetState,
    /** Sheet is collapsed and its animation finished: the pill is fully visible. */
    val miniSettled: Boolean,
    val isMusicPlaying: Boolean,
    val isAppForeground: Boolean,
    val isScreenOn: Boolean,
    val isPowerConstrained: Boolean
)

/**
 * Same clip behind the mini player pill. While the sheet is expanded or moving the pill only
 * keeps the player alive (PAUSED, a stub is drawn); the full player's layer takes the surface.
 */
internal fun resolveMiniClipPlaybackMode(input: MiniClipInputs): ClipPlaybackMode {
    if (!input.featureEnabled || !input.miniEnabled || !input.hasClip) return ClipPlaybackMode.RELEASED
    val shouldRun = input.sheetState == PlayerSheetState.COLLAPSED &&
        input.miniSettled &&
        input.isMusicPlaying &&
        input.isAppForeground &&
        input.isScreenOn &&
        !input.isPowerConstrained
    return if (shouldRun) ClipPlaybackMode.PLAYING else ClipPlaybackMode.PAUSED
}
