package io.github.whojho.larpplayer.data.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** Render state of a short, muted 720p segment cut from a song's background clip. */
enum class ClipRenderStatus {
    PENDING,
    RENDERING,
    READY,
    FAILED;

    companion object {
        fun parse(raw: String?): ClipRenderStatus =
            entries.firstOrNull { it.name == raw } ?: FAILED
    }
}

/**
 * Cache bookkeeping for the rendered segment of a [SongVideoEntity]. The file itself lives in
 * `cacheDir/clips/<songId>.mp4` and may vanish at any time (the OS clears caches), so a READY row
 * is only trusted after the file is checked. [sourceUri] and [segmentSeconds] record what the file
 * was rendered from, so a replaced clip or a changed segment length makes the row stale.
 */
@Entity(tableName = "song_video_cache")
data class SongVideoCacheEntity(
    @PrimaryKey @ColumnInfo(name = "songId") val songId: String,
    @ColumnInfo(name = "sourceUri") val sourceUri: String,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "segmentSeconds") val segmentSeconds: Int,
    @ColumnInfo(name = "sizeBytes") val sizeBytes: Long = 0L,
    @ColumnInfo(name = "updatedAt") val updatedAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "lastUsedAt") val lastUsedAt: Long = updatedAt
) {
    val renderStatus: ClipRenderStatus get() = ClipRenderStatus.parse(status)
}
