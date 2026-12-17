package io.github.whojho.larpplayer.data.video

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class ClipCacheTest {

    @Test
    fun seconds_are_clamped_to_five_to_thirty() {
        assertEquals(5, ClipCache.clampSeconds(1))
        assertEquals(12, ClipCache.clampSeconds(12))
        assertEquals(30, ClipCache.clampSeconds(99))
    }

    @Test
    fun segment_starts_ten_percent_in_and_has_the_requested_length() {
        val plan = ClipCache.planSegment(durationMs = 100_000L, segmentSeconds = 12)
        assertEquals(10_000L, plan.startMs)
        assertEquals(22_000L, plan.endMs)
        assertFalse(plan.wholeClip)
    }

    @Test
    fun segment_is_shifted_back_so_it_never_runs_past_the_end() {
        val plan = ClipCache.planSegment(durationMs = 13_000L, segmentSeconds = 12)
        assertEquals(1_000L, plan.startMs)
        assertEquals(13_000L, plan.endMs)
    }

    @Test
    fun clip_shorter_than_the_segment_is_used_whole() {
        val plan = ClipCache.planSegment(durationMs = 4_000L, segmentSeconds = 12)
        assertTrue(plan.wholeClip)
        assertEquals(0L, plan.startMs)
        assertEquals(4_000L, plan.endMs)
    }

    @Test
    fun unknown_duration_is_treated_as_whole_clip() {
        val plan = ClipCache.planSegment(durationMs = 0L, segmentSeconds = 12)
        assertTrue(plan.wholeClip)
    }

    @Test
    fun eviction_removes_least_recently_used_until_under_the_limit() {
        val entries = listOf(
            ClipCache.Entry("new", 100L, lastUsedAt = 30),
            ClipCache.Entry("old", 100L, lastUsedAt = 10),
            ClipCache.Entry("mid", 100L, lastUsedAt = 20)
        )
        assertEquals(listOf("old"), ClipCache.planEviction(entries, maxBytes = 250L))
        assertEquals(listOf("old", "mid"), ClipCache.planEviction(entries, maxBytes = 100L))
    }

    @Test
    fun eviction_never_picks_a_protected_song() {
        val entries = listOf(
            ClipCache.Entry("playing", 100L, lastUsedAt = 1),
            ClipCache.Entry("other", 100L, lastUsedAt = 2)
        )
        assertEquals(listOf("other"), ClipCache.planEviction(entries, maxBytes = 100L, protectedIds = setOf("playing")))
    }

    @Test
    fun nothing_is_evicted_under_the_limit() {
        assertTrue(ClipCache.planEviction(listOf(ClipCache.Entry("a", 10L, 1)), maxBytes = 100L).isEmpty())
    }

    @Test
    fun file_names_stay_inside_the_clips_folder_and_escape_unsafe_characters() {
        val file = ClipCache.fileFor(File("/cache"), "../x/y z")
        assertEquals(File("/cache/clips"), file.parentFile)
        assertFalse(file.name.contains('/'))
        assertTrue(file.name.endsWith(".mp4"))
        assertEquals("abc-123_", ClipCache.safeName("abc-123_"))
    }
}
