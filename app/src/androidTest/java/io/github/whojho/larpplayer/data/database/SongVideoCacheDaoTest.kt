package io.github.whojho.larpplayer.data.database

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SongVideoCacheDaoTest {
    private lateinit var db: LarpPlayerDatabase
    private lateinit var dao: SongVideoCacheDao

    private fun row(songId: String, status: ClipRenderStatus = ClipRenderStatus.PENDING, size: Long = 0L, used: Long = 1L) =
        SongVideoCacheEntity(songId, "content://clip/$songId", status.name, 12, sizeBytes = size, updatedAt = 1, lastUsedAt = used)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, LarpPlayerDatabase::class.java).build()
        dao = db.songVideoCacheDao()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun markReadyOnlyAppliesToTheSameSource() = runBlocking {
        dao.upsert(row("1"))
        assertThat(dao.markReady("1", "content://other", 500L, now = 5)).isEqualTo(0)
        assertThat(dao.markReady("1", "content://clip/1", 500L, now = 5)).isEqualTo(1)
        val ready = dao.get("1")!!
        assertThat(ready.renderStatus).isEqualTo(ClipRenderStatus.READY)
        assertThat(ready.sizeBytes).isEqualTo(500L)
    }

    @Test
    fun readyRowsAreListedOldestUseFirstAndSummed() = runBlocking {
        dao.upsert(row("new", ClipRenderStatus.READY, size = 300L, used = 20L))
        dao.upsert(row("old", ClipRenderStatus.READY, size = 100L, used = 10L))
        dao.upsert(row("busy", ClipRenderStatus.RENDERING, size = 999L))
        assertThat(dao.getReadyOldestFirst().map { it.songId }).containsExactly("old", "new").inOrder()
        assertThat(dao.totalReadyBytes()).isEqualTo(400L)
    }

    @Test
    fun setStatusAndTouchUpdateTheRow() = runBlocking {
        dao.upsert(row("1", ClipRenderStatus.READY, size = 10L, used = 1L))
        dao.setStatus("1", ClipRenderStatus.FAILED.name, now = 7)
        dao.touch("1", now = 9)
        val updated = dao.get("1")!!
        assertThat(updated.renderStatus).isEqualTo(ClipRenderStatus.FAILED)
        assertThat(updated.lastUsedAt).isEqualTo(9L)
    }

    @Test
    fun moveChangesTheSongIdAndKeepsTheRow() = runBlocking {
        dao.upsert(row("1", ClipRenderStatus.READY, size = 10L))
        dao.move("1", row("9", ClipRenderStatus.READY, size = 10L))
        assertThat(dao.get("1")).isNull()
        assertThat(dao.get("9")?.sizeBytes).isEqualTo(10L)
    }

    @Test
    fun unknownStatusStringFallsBackToFailed() {
        assertThat(ClipRenderStatus.parse("WHATEVER")).isEqualTo(ClipRenderStatus.FAILED)
    }
}
