package io.github.whojho.larpplayer.presentation.components.player

import io.github.whojho.larpplayer.presentation.viewmodel.PlayerSheetState

/** What the background clip's ExoPlayer should be doing right now. */
internal enum class ClipPlaybackMode {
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
    val isOverlayOpen: Boolean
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
        !input.isOverlayOpen
    return if (shouldRun) ClipPlaybackMode.PLAYING else ClipPlaybackMode.PAUSED
}

/**
 * Delay before the clip starts. Only the first start after the player opened waits; later songs
 * in the same open player start at once.
 */
internal fun clipStartDelayMs(isFirstStartSinceOpen: Boolean, configuredDelayMs: Long): Long =
    if (isFirstStartSinceOpen) configuredDelayMs.coerceIn(0L, 5000L) else 0L
