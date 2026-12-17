package io.github.whojho.larpplayer.data.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface SongVideoCacheDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: SongVideoCacheEntity)

    @Query("SELECT * FROM song_video_cache WHERE songId = :songId")
    suspend fun get(songId: String): SongVideoCacheEntity?

    @Query("SELECT * FROM song_video_cache WHERE songId = :songId")
    fun observe(songId: String): Flow<SongVideoCacheEntity?>

    @Query("SELECT * FROM song_video_cache")
    suspend fun getAllOnce(): List<SongVideoCacheEntity>

    @Query("SELECT * FROM song_video_cache WHERE status = 'READY' ORDER BY lastUsedAt ASC")
    suspend fun getReadyOldestFirst(): List<SongVideoCacheEntity>

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) FROM song_video_cache WHERE status = 'READY'")
    suspend fun totalReadyBytes(): Long

    @Query("UPDATE song_video_cache SET status = :status, updatedAt = :now WHERE songId = :songId")
    suspend fun setStatus(songId: String, status: String, now: Long)

    @Query(
        "UPDATE song_video_cache SET status = 'READY', sizeBytes = :sizeBytes, updatedAt = :now, " +
            "lastUsedAt = :now WHERE songId = :songId AND sourceUri = :sourceUri"
    )
    suspend fun markReady(songId: String, sourceUri: String, sizeBytes: Long, now: Long): Int

    @Query("UPDATE song_video_cache SET lastUsedAt = :now WHERE songId = :songId")
    suspend fun touch(songId: String, now: Long)

    @Query("DELETE FROM song_video_cache WHERE songId = :songId")
    suspend fun delete(songId: String)

    @Query("DELETE FROM song_video_cache")
    suspend fun deleteAll()

    /** Moves cache bookkeeping to a new song id (relink after a rescan). */
    @Transaction
    suspend fun move(oldSongId: String, moved: SongVideoCacheEntity) {
        delete(oldSongId)
        upsert(moved)
    }
}
