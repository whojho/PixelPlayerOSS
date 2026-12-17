package io.github.whojho.larpplayer.data.video

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.annotation.OptIn
import androidx.hilt.work.HiltWorker
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import io.github.whojho.larpplayer.data.database.ClipRenderStatus
import io.github.whojho.larpplayer.data.database.SongVideoCacheDao
import io.github.whojho.larpplayer.data.database.SongVideoDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Cuts a muted 720p H.264 segment out of a song's clip into `cacheDir/clips/<songId>.mp4`.
 * The re-encode starts with an IDR frame (1 s GOP), so the loop restarts on a key frame.
 * Any failure ends as FAILED: playback keeps using the original file.
 */
@HiltWorker
@OptIn(UnstableApi::class)
class ClipRenderWorker @AssistedInject constructor(
    @Assisted private val appContext: Context,
    @Assisted params: WorkerParameters,
    private val cacheDao: SongVideoCacheDao,
    private val videoDao: SongVideoDao,
    private val manager: ClipSegmentManager
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val songId = inputData.getString(KEY_SONG_ID) ?: return Result.failure()
        val sourceUri = inputData.getString(KEY_SOURCE_URI) ?: return Result.failure()
        val seconds = ClipCache.clampSeconds(inputData.getInt(KEY_SECONDS, ClipCache.DEFAULT_SEGMENT_SECONDS))
        val part = ClipCache.partFileFor(appContext.cacheDir, songId)
        val out = ClipCache.fileFor(appContext.cacheDir, songId)
        return try {
            if (videoDao.getForSong(songId)?.videoUri != sourceUri) return Result.success()
            part.parentFile?.mkdirs()
            part.delete()
            cacheDao.setStatus(songId, ClipRenderStatus.RENDERING.name, System.currentTimeMillis())

            val probe = probe(Uri.parse(sourceUri))
            val plan = ClipCache.planSegment(probe.durationMs, seconds)
            transcode(Uri.parse(sourceUri), plan, probe.height, part)

            // The clip may have been replaced or unbound while rendering.
            if (videoDao.getForSong(songId)?.videoUri != sourceUri) {
                part.delete()
                return Result.success()
            }
            if (part.length() <= 0L || !part.renameTo(out)) error("empty or unmovable output")
            val updated = cacheDao.markReady(songId, sourceUri, out.length(), System.currentTimeMillis())
            if (updated == 0) out.delete() else manager.evictToLimit(protectedSongId = songId)
            Result.success()
        } catch (e: CancellationException) {
            part.delete()
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Clip: render failed for %s, playing the original", songId)
            part.delete()
            out.delete()
            cacheDao.setStatus(songId, ClipRenderStatus.FAILED.name, System.currentTimeMillis())
            Result.success()
        }
    }

    private class Probe(val durationMs: Long, val height: Int)

    private suspend fun probe(uri: Uri): Probe = withContext(Dispatchers.IO) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(appContext, uri)
            val d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            Probe(d, if (rot == 90 || rot == 270) w else h)
        } finally {
            runCatching { r.release() }
        }
    }

    /** Transformer must be started from a looper thread, so start on Main and await the listener. */
    private suspend fun transcode(uri: Uri, plan: ClipCache.SegmentPlan, sourceHeight: Int, dest: File) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine<Unit> { cont ->
                val item = MediaItem.Builder().setUri(uri).apply {
                    if (!plan.wholeClip) {
                        setClippingConfiguration(
                            MediaItem.ClippingConfiguration.Builder()
                                .setStartPositionMs(plan.startMs)
                                .setEndPositionMs(plan.endMs)
                                .build()
                        )
                    }
                }.build()
                val effects = ArrayList<Effect>()
                if (sourceHeight > TARGET_HEIGHT) effects += Presentation.createForHeight(TARGET_HEIGHT)
                val edited = EditedMediaItem.Builder(item)
                    .setRemoveAudio(true)
                    .setEffects(Effects(emptyList(), effects))
                    .build()
                val encoder = DefaultEncoderFactory.Builder(appContext)
                    .setRequestedVideoEncoderSettings(
                        VideoEncoderSettings.Builder().setiFrameIntervalSeconds(1f).setBitrate(BITRATE).build()
                    )
                    .build()
                val transformer = Transformer.Builder(appContext)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setEncoderFactory(encoder)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            if (cont.isActive) cont.resume(Unit)
                        }

                        override fun onError(
                            composition: Composition,
                            exportResult: ExportResult,
                            exportException: ExportException
                        ) {
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    })
                    .build()
                cont.invokeOnCancellation { runCatching { transformer.cancel() } }
                transformer.start(edited, dest.absolutePath)
            }
        }
    }

    companion object {
        const val KEY_SONG_ID = "songId"
        const val KEY_SOURCE_URI = "sourceUri"
        const val KEY_SECONDS = "seconds"
        private const val TARGET_HEIGHT = 720
        private const val BITRATE = 3_000_000
    }
}
