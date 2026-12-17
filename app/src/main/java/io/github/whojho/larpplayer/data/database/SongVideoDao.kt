package io.github.whojho.larpplayer.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface SongVideoDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(video: SongVideoEntity)

    @Query("SELECT * FROM song_video WHERE songId = :songId")
    suspend fun getForSong(songId: String): SongVideoEntity?

    @Query("SELECT * FROM song_video WHERE songId = :songId")
    fun observeForSong(songId: String): Flow<SongVideoEntity?>

    @Query("SELECT * FROM song_video")
    suspend fun getAllOnce(): List<SongVideoEntity>

    @Query("SELECT COUNT(*) FROM song_video WHERE videoUri = :videoUri AND songId != :exceptSongId")
    suspend fun countOtherUsersOfUri(videoUri: String, exceptSongId: String): Int

    @Query("DELETE FROM song_video WHERE songId = :songId")
    suspend fun delete(songId: String)

    /** Moves a clip to a new song id in one step (relink after a rescan). */
    @Transaction
    suspend fun move(oldSongId: String, moved: SongVideoEntity) {
        delete(oldSongId)
        upsert(moved)
    }
}
