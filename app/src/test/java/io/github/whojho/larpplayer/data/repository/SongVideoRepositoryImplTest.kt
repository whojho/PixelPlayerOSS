package io.github.whojho.larpplayer.data.repository

import io.github.whojho.larpplayer.data.backup.module.BackupSongResolver
import io.github.whojho.larpplayer.data.database.MusicDao
import io.github.whojho.larpplayer.data.database.SongEntity
import io.github.whojho.larpplayer.data.database.SongSummary
import io.github.whojho.larpplayer.data.database.SongVideoDao
import io.github.whojho.larpplayer.data.database.SongVideoEntity
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class SongVideoRepositoryImplTest {
    private val musicDao = mockk<MusicDao>()
    private val dao = mockk<SongVideoDao>(relaxed = true)
    private val repository = SongVideoRepositoryImpl(dao, BackupSongResolver(musicDao))

    private fun song(id: Long, title: String, artist: String = "Artist") = SongEntity(
        id = id, title = title, artistName = artist, artistId = 1, albumName = "Album", albumId = 1,
        contentUriString = "jellyfin://$id", albumArtUriString = "art://$id", duration = 200_000, genre = null,
        filePath = "", parentDirectoryPath = "", artistsJson = null
    )

    private fun libraryOf(vararg songs: SongEntity) {
        val byId = songs.associateBy { it.id }
        coEvery { musicDao.getSongsByIdsListSimple(any()) } answers {
            firstArg<List<Long>>().mapNotNull { byId[it] }
        }
        coEvery { musicDao.getAllLocalSongSummaries() } returns songs.map {
            SongSummary(it.id, it.title, it.artistName, it.albumName, it.duration)
        }
    }

    private fun clip(songId: String, title: String, artist: String = "Artist") =
        SongVideoEntity(songId, "content://clip/$songId", title, artist, createdAt = 1)

    @Test
    fun `bind stores the clip with the song tags`() = runTest {
        val saved = slot<SongVideoEntity>()
        coEvery { dao.upsert(capture(saved)) } just Runs

        repository.bind("5", "Title", "Artist", "content://clip/5")

        assertEquals("5", saved.captured.songId)
        assertEquals("content://clip/5", saved.captured.videoUri)
        assertEquals("Title", saved.captured.title)
        assertEquals("Artist", saved.captured.artist)
    }

    @Test
    fun `relink moves an orphaned clip to the song with its title and artist`() = runTest {
        libraryOf(song(20, "Title"))
        coEvery { dao.getAllOnce() } returns listOf(clip("10", "Title"))
        val moved = slot<SongVideoEntity>()
        coEvery { dao.move("10", capture(moved)) } just Runs

        repository.relinkOrphanedVideos()

        assertEquals("20", moved.captured.songId)
        assertEquals("content://clip/10", moved.captured.videoUri)
    }

    @Test
    fun `relink leaves a clip whose song still exists`() = runTest {
        libraryOf(song(10, "Title"))
        coEvery { dao.getAllOnce() } returns listOf(clip("10", "Title"))

        repository.relinkOrphanedVideos()

        coVerify(exactly = 0) { dao.move(any(), any()) }
    }

    @Test
    fun `relink skips an ambiguous match`() = runTest {
        libraryOf(song(20, "Title"), song(21, "Title"))
        coEvery { dao.getAllOnce() } returns listOf(clip("10", "Title"))

        repository.relinkOrphanedVideos()

        coVerify(exactly = 0) { dao.move(any(), any()) }
    }

    @Test
    fun `relink never overwrites a clip the target song already has`() = runTest {
        libraryOf(song(20, "Title"))
        coEvery { dao.getAllOnce() } returns listOf(clip("10", "Title"), clip("20", "Title"))

        repository.relinkOrphanedVideos()

        coVerify(exactly = 0) { dao.move(any(), any()) }
    }
}
