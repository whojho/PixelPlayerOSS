package io.github.whojho.larpplayer.data.repository

import io.github.whojho.larpplayer.data.backup.module.BackupSongMetadata
import io.github.whojho.larpplayer.data.backup.module.BackupSongResolver
import io.github.whojho.larpplayer.data.database.SongVideoDao
import io.github.whojho.larpplayer.data.database.SongVideoEntity
import io.github.whojho.larpplayer.data.video.ClipSegmentManager
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SongVideoRepositoryImpl @Inject constructor(
    private val dao: SongVideoDao,
    private val songResolver: BackupSongResolver,
    private val segments: ClipSegmentManager
) : SongVideoRepository {

    override suspend fun getForSong(songId: String): SongVideoEntity? = dao.getForSong(songId)

    override suspend fun getAllOnce(): List<SongVideoEntity> = dao.getAllOnce()

    override fun observeForSong(songId: String): Flow<SongVideoEntity?> = dao.observeForSong(songId)

    override suspend fun bind(songId: String, title: String, artist: String, videoUri: String) {
        val previous = dao.getForSong(songId)?.videoUri
        dao.upsert(SongVideoEntity(songId = songId, videoUri = videoUri, title = title, artist = artist))
        // Replacing drops the old segment right away; the new one renders now.
        if (previous != null && previous != videoUri) segments.invalidate(songId)
        runCatching { segments.ensureRendered(songId, videoUri) }
    }

    override suspend fun unbind(songId: String) {
        dao.delete(songId)
        segments.invalidate(songId)
    }

    override suspend fun isUriUsedByOtherSong(videoUri: String, exceptSongId: String): Boolean =
        dao.countOtherUsersOfUri(videoUri, exceptSongId) > 0

    /**
     * Mirrors [AudioBookmarkRepositoryImpl.relinkOrphanedBookmarks]: a clip whose song id is gone
     * moves to the library song with its stored title and artist. No confident match (or the new
     * song already has a clip of its own) leaves the clip alone.
     */
    override suspend fun relinkOrphanedVideos() {
        val videos = dao.getAllOnce()
        if (videos.isEmpty()) return
        val presentIds = songResolver.songsFor(videos.map { it.songId }).keys
        val orphans = videos.filter { it.songId !in presentIds && it.title.isNotBlank() }
        if (orphans.isEmpty()) return

        val library = songResolver.library()
        val taken = videos.map { it.songId }.toMutableSet()
        for (orphan in orphans) {
            val meta = BackupSongMetadata(orphan.title, orphan.artist, album = "", duration = 0L)
            val newId = library.resolve(orphan.songId, meta) ?: run {
                val titled = library.songIdsTitled(orphan.title)
                if (titled.isEmpty()) null
                else songResolver.songsFor(titled).values
                    .filter { songResolver.sameTag(it.displayArtist, orphan.artist) }
                    .singleOrNull()?.id
            } ?: continue
            if (newId == orphan.songId || newId in taken) continue
            dao.move(orphan.songId, orphan.copy(songId = newId))
            runCatching { segments.move(orphan.songId, newId) }
            taken += newId
        }
    }
}
