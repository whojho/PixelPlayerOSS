package io.github.whojho.larpplayer.data.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SongVideoDaoTest {
    private lateinit var db: LarpPlayerDatabase
    private lateinit var dao: SongVideoDao

    private fun clip(songId: String, uri: String = "content://clip/$songId") =
        SongVideoEntity(songId, uri, "Title", "Artist", createdAt = 1)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LarpPlayerDatabase::class.java).build()
        dao = db.songVideoDao()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun upsertThenReadBack() = runBlocking {
        dao.upsert(clip("1"))
        assertThat(dao.getForSong("1")?.videoUri).isEqualTo("content://clip/1")
        assertThat(dao.getForSong("2")).isNull()
    }

    @Test
    fun upsertReplacesTheClipOfTheSameSong() = runBlocking {
        dao.upsert(clip("1", "content://a"))
        dao.upsert(clip("1", "content://b"))
        assertThat(dao.getAllOnce()).hasSize(1)
        assertThat(dao.observeForSong("1").first()?.videoUri).isEqualTo("content://b")
    }

    @Test
    fun deleteRemovesOnlyThatSong() = runBlocking {
        dao.upsert(clip("1"))
        dao.upsert(clip("2"))
        dao.delete("1")
        assertThat(dao.getAllOnce().map { it.songId }).containsExactly("2")
    }

    @Test
    fun moveChangesTheSongId() = runBlocking {
        dao.upsert(clip("1"))
        dao.move("1", clip("9", "content://clip/1"))
        assertThat(dao.getForSong("1")).isNull()
        assertThat(dao.getForSong("9")?.videoUri).isEqualTo("content://clip/1")
    }
}
