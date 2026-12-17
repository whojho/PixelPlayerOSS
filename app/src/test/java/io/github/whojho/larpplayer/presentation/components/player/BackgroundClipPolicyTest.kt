package io.github.whojho.larpplayer.presentation.components.player

import io.github.whojho.larpplayer.presentation.viewmodel.PlayerSheetState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BackgroundClipPolicyTest {
    private val running = BackgroundClipInputs(
        featureEnabled = true,
        hasClip = true,
        sheetState = PlayerSheetState.EXPANDED,
        sheetSettled = true,
        hasSettledSinceExpand = true,
        isMusicPlaying = true,
        isAppForeground = true,
        isOverlayOpen = false
    )

    @Test
    fun `plays when open, settled, music playing and foreground`() {
        assertEquals(ClipPlaybackMode.PLAYING, resolveClipPlaybackMode(running))
    }

    @Test
    fun `released when the feature is off or there is no clip`() {
        assertEquals(ClipPlaybackMode.RELEASED, resolveClipPlaybackMode(running.copy(featureEnabled = false)))
        assertEquals(ClipPlaybackMode.RELEASED, resolveClipPlaybackMode(running.copy(hasClip = false)))
    }

    @Test
    fun `released as soon as the sheet is collapsed`() {
        val collapsed = running.copy(sheetState = PlayerSheetState.COLLAPSED, sheetSettled = false)
        assertEquals(ClipPlaybackMode.RELEASED, resolveClipPlaybackMode(collapsed))
    }

    @Test
    fun `never created while the sheet is still expanding`() {
        val expanding = running.copy(sheetSettled = false, hasSettledSinceExpand = false)
        assertEquals(ClipPlaybackMode.RELEASED, resolveClipPlaybackMode(expanding))
    }

    @Test
    fun `paused when music is paused`() {
        assertEquals(ClipPlaybackMode.PAUSED, resolveClipPlaybackMode(running.copy(isMusicPlaying = false)))
    }

    @Test
    fun `paused when the app is in the background or the screen is off`() {
        assertEquals(ClipPlaybackMode.PAUSED, resolveClipPlaybackMode(running.copy(isAppForeground = false)))
    }

    @Test
    fun `paused while an overlay is open`() {
        assertEquals(ClipPlaybackMode.PAUSED, resolveClipPlaybackMode(running.copy(isOverlayOpen = true)))
    }

    @Test
    fun `paused, not released, while the queue occludes a settled player`() {
        assertEquals(ClipPlaybackMode.PAUSED, resolveClipPlaybackMode(running.copy(sheetSettled = false)))
    }

    @Test
    fun `resumes when the interruption ends`() {
        val paused = running.copy(isOverlayOpen = true)
        assertEquals(ClipPlaybackMode.PAUSED, resolveClipPlaybackMode(paused))
        assertEquals(ClipPlaybackMode.PLAYING, resolveClipPlaybackMode(paused.copy(isOverlayOpen = false)))
    }

    @Test
    fun `only the first start after opening waits for the configured delay`() {
        assertEquals(1500L, clipStartDelayMs(isFirstStartSinceOpen = true, configuredDelayMs = 1500L))
        assertEquals(0L, clipStartDelayMs(isFirstStartSinceOpen = false, configuredDelayMs = 1500L))
    }

    @Test
    fun `delay is clamped to the 0 to 5 second range`() {
        assertEquals(5000L, clipStartDelayMs(true, 9000L))
        assertEquals(0L, clipStartDelayMs(true, -10L))
    }
}
