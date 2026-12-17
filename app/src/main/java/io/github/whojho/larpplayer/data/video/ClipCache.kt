package io.github.whojho.larpplayer.data.video

import java.io.File

/** Pure rules of the rendered-segment cache; no Android types so they are plain unit-testable. */
object ClipCache {
    const val MAX_BYTES = 200L * 1024 * 1024
    const val MIN_SEGMENT_SECONDS = 5
    const val MAX_SEGMENT_SECONDS = 30
    const val DEFAULT_SEGMENT_SECONDS = 12
    const val DIR_NAME = "clips"

    fun clampSeconds(seconds: Int): Int = seconds.coerceIn(MIN_SEGMENT_SECONDS, MAX_SEGMENT_SECONDS)

    /** `<cacheDir>/clips/<songId>.mp4`; characters unsafe in a file name become `%XX`. */
    fun fileFor(cacheDir: File, songId: String): File =
        File(File(cacheDir, DIR_NAME), safeName(songId) + ".mp4")

    fun partFileFor(cacheDir: File, songId: String): File =
        File(File(cacheDir, DIR_NAME), safeName(songId) + ".part")

    fun safeName(songId: String): String = buildString {
        for (b in songId.toByteArray(Charsets.UTF_8)) {
            val c = (b.toInt() and 0xFF).toChar()
            if (c.isLetterOrDigit() && c.code < 128 || c == '-' || c == '_') append(c)
            else append('%').append("%02X".format(b.toInt() and 0xFF))
        }
    }.ifEmpty { "_" }

    /** Start and length of the cut: from 10% into the clip, shifted back so it never overruns. */
    data class SegmentPlan(val startMs: Long, val endMs: Long, val wholeClip: Boolean)

    fun planSegment(durationMs: Long, segmentSeconds: Int): SegmentPlan {
        val lengthMs = clampSeconds(segmentSeconds) * 1000L
        if (durationMs <= 0L || durationMs <= lengthMs) {
            return SegmentPlan(0L, if (durationMs > 0) durationMs else lengthMs, wholeClip = durationMs > 0)
        }
        val start = (durationMs / 10).coerceAtMost(durationMs - lengthMs)
        return SegmentPlan(start, start + lengthMs, wholeClip = false)
    }

    data class Entry(val songId: String, val sizeBytes: Long, val lastUsedAt: Long)

    /** Oldest-used first until the total fits [maxBytes]; [protectedIds] are never chosen. */
    fun planEviction(entries: List<Entry>, maxBytes: Long = MAX_BYTES, protectedIds: Set<String> = emptySet()): List<String> {
        var total = entries.sumOf { it.sizeBytes }
        if (total <= maxBytes) return emptyList()
        val victims = ArrayList<String>()
        for (e in entries.filter { it.songId !in protectedIds }.sortedBy { it.lastUsedAt }) {
            if (total <= maxBytes) break
            victims += e.songId
            total -= e.sizeBytes
        }
        return victims
    }
}
