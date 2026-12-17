package io.github.whojho.larpplayer.data.video

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.whojho.larpplayer.data.database.ClipRenderStatus
import io.github.whojho.larpplayer.data.database.SongVideoCacheDao
import io.github.whojho.larpplayer.data.database.SongVideoCacheEntity
import io.github.whojho.larpplayer.data.preferences.UserPreferencesRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Owns rendered segments: queueing renders, validating cache hits, invalidating and LRU eviction. */
@Singleton
class ClipSegmentManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: SongVideoCacheDao,
    private val workManager: WorkManager,
    private val preferences: UserPreferencesRepository
) {
    fun observe(songId: String): Flow<SongVideoCacheEntity?> = dao.observe(songId)

    fun fileFor(songId: String): File = ClipCache.fileFor(context.cacheDir, songId)

    /**
     * Queues a render unless a usable or in-flight one exists for this source and segment length.
     * FAILED rows are not retried automatically (see [retry]).
     */
    suspend fun ensureRendered(songId: String, sourceUri: String) = withContext(Dispatchers.IO) {
        if (!preferences.backgroundClipUseRenderedSegmentsFlow.first()) return@withContext
        val seconds = preferences.backgroundClipSegmentSecondsFlow.first()
        val row = dao.get(songId)
        val matches = row != null && row.sourceUri == sourceUri && row.segmentSeconds == seconds
        if (matches) {
            when (row!!.renderStatus) {
                ClipRenderStatus.FAILED, ClipRenderStatus.PENDING, ClipRenderStatus.RENDERING -> return@withContext
                ClipRenderStatus.READY -> if (fileFor(songId).length() > 0L) return@withContext
            }
        }
        enqueue(songId, sourceUri, seconds, replace = row != null && !matches)
    }

    suspend fun retry(songId: String, sourceUri: String) = withContext(Dispatchers.IO) {
        val seconds = preferences.backgroundClipSegmentSecondsFlow.first()
        enqueue(songId, sourceUri, seconds, replace = true)
    }

    private suspend fun enqueue(songId: String, sourceUri: String, seconds: Int, replace: Boolean) {
        deleteFiles(songId)
        dao.upsert(SongVideoCacheEntity(songId, sourceUri, ClipRenderStatus.PENDING.name, seconds))
        val request = OneTimeWorkRequestBuilder<ClipRenderWorker>()
            .setInputData(
                workDataOf(
                    ClipRenderWorker.KEY_SONG_ID to songId,
                    ClipRenderWorker.KEY_SOURCE_URI to sourceUri,
                    ClipRenderWorker.KEY_SECONDS to seconds
                )
            )
            .setConstraints(Constraints.Builder().setRequiresStorageNotLow(true).setRequiresBatteryNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        workManager.enqueueUniqueWork(
            workName(songId),
            if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP,
            request
        )
    }

    /** The rendered file if it is READY, current, and still on disk; marks it used for LRU. */
    suspend fun readyFile(songId: String, sourceUri: String): File? = withContext(Dispatchers.IO) {
        val row = dao.get(songId) ?: return@withContext null
        if (row.renderStatus != ClipRenderStatus.READY || row.sourceUri != sourceUri) return@withContext null
        if (row.segmentSeconds != preferences.backgroundClipSegmentSecondsFlow.first()) return@withContext null
        val file = fileFor(songId)
        if (file.length() <= 0L) {
            Timber.w("Clip: rendered segment for %s vanished, dropping its row", songId)
            dao.delete(songId)
            return@withContext null
        }
        dao.touch(songId, System.currentTimeMillis())
        file
    }

    /** Playback of the rendered file failed: roll back to the original and stop using the file. */
    suspend fun markFailed(songId: String) = withContext(Dispatchers.IO) {
        deleteFiles(songId)
        dao.setStatus(songId, ClipRenderStatus.FAILED.name, System.currentTimeMillis())
    }

    /** Clip unbound or replaced: cancel any render and delete file and row. */
    suspend fun invalidate(songId: String) = withContext(Dispatchers.IO) {
        workManager.cancelUniqueWork(workName(songId))
        deleteFiles(songId)
        dao.delete(songId)
    }

    /** Relink after a rescan: the file is named by song id, so it moves with the row. */
    suspend fun move(oldSongId: String, newSongId: String) = withContext(Dispatchers.IO) {
        val row = dao.get(oldSongId) ?: return@withContext
        workManager.cancelUniqueWork(workName(oldSongId))
        val from = fileFor(oldSongId)
        val to = fileFor(newSongId)
        val moved = row.status == ClipRenderStatus.READY.name && from.exists() && from.renameTo(to)
        if (!moved) from.delete()
        deleteFile(ClipCache.partFileFor(context.cacheDir, oldSongId))
        dao.move(
            oldSongId,
            if (moved) row.copy(songId = newSongId)
            else row.copy(songId = newSongId, status = ClipRenderStatus.PENDING.name, sizeBytes = 0L)
        )
    }

    /** Drops least-recently-used segments over 200 MB and files no row points at. */
    suspend fun evictToLimit(protectedSongId: String? = null) = withContext(Dispatchers.IO) {
        val ready = dao.getReadyOldestFirst()
        val victims = ClipCache.planEviction(
            ready.map { ClipCache.Entry(it.songId, it.sizeBytes, it.lastUsedAt) },
            protectedIds = setOfNotNull(protectedSongId)
        )
        victims.forEach { id ->
            Timber.d("Clip: evicting rendered segment of %s", id)
            deleteFiles(id)
            dao.delete(id)
        }
        val known = dao.getAllOnce().map { ClipCache.fileFor(context.cacheDir, it.songId).name }.toSet()
        File(context.cacheDir, ClipCache.DIR_NAME).listFiles()?.forEach { f ->
            if (f.extension == "mp4" && f.name !in known) f.delete()
        }
    }

    private fun deleteFiles(songId: String) {
        deleteFile(fileFor(songId))
        deleteFile(ClipCache.partFileFor(context.cacheDir, songId))
    }

    private fun deleteFile(f: File) {
        if (f.exists() && !f.delete()) Timber.w("Clip: could not delete %s", f)
    }

    companion object {
        fun workName(songId: String) = "clip-render-$songId"
    }
}
