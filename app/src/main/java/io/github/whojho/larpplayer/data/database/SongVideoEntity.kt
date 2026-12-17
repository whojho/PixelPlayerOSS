package io.github.whojho.larpplayer.data.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A background clip the user attached to a song. Kept apart from [SongEntity] so a library rescan
 * can't wipe it. [title] and [artist] are stored so the clip can follow its song to a new id after
 * a rescan, the same way audio bookmarks do.
 */
@Entity(tableName = "song_video")
data class SongVideoEntity(
    @PrimaryKey @ColumnInfo(name = "songId") val songId: String,
    @ColumnInfo(name = "videoUri") val videoUri: String,
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "artist") val artist: String,
    @ColumnInfo(name = "createdAt") val createdAt: Long = System.currentTimeMillis()
)
