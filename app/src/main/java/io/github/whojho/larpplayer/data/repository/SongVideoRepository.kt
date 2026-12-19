package io.github.whojho.larpplayer.data.repository

import io.github.whojho.larpplayer.data.database.SongVideoEntity
import kotlinx.coroutines.flow.Flow

interface SongVideoRepository {
    suspend fun getForSong(songId: String): SongVideoEntity?
    suspend fun getAllOnce(): List<SongVideoEntity>
    fun observeForSong(songId: String): Flow<SongVideoEntity?>
    suspend fun bind(songId: String, title: String, artist: String, videoUri: String)
    suspend fun unbind(songId: String)

    /** True when a song other than [exceptSongId] still uses [videoUri] (keep its read permission). */
    suspend fun isUriUsedByOtherSong(videoUri: String, exceptSongId: String): Boolean

    /** Points clips whose song id vanished after a rescan at the song that now has their tags. */
    suspend fun relinkOrphanedVideos()
}
