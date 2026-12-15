package io.github.whojho.larpplayer.data.plugin

import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

class LuaPluginHostTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `loads a script, registers commands and runs on_load`() {
        val host = host(
            script = """
                function on_load()
                  log.info("loaded " .. plugin.name .. " " .. plugin.version)
                end

                command("hello", "Say hello", function()
                  toast("hi from lua")
                end)
            """.trimIndent(),
        )

        val commands = host.load()
        assertEquals(1, commands.size)
        assertEquals("hello", commands.single().id)
        assertEquals("Say hello", commands.single().label)

        await { environment.logs.any { it.second.contains("loaded Test 1.0") } }

        host.dispatchCommand("hello")
        await { environment.toasts.contains("hi from lua") }

        host.unload()
        assertTrue(!host.isLoaded)
    }

    @Test
    fun `passes song tables to hooks`() {
        val host = host(
            script = """
                function on_song_change(song)
                  toast(song.title .. " / " .. song.artist)
                end
            """.trimIndent(),
        )
        host.load()

        host.dispatch(
            "on_song_change",
            PluginSongSnapshot(
                id = "1",
                title = "Windowlicker",
                artist = "Aphex Twin",
                album = "Windowlicker",
                albumArtist = null,
                durationMs = 360_000,
                path = "/music/w.mp3",
                uri = "content://song/1",
                albumArtUri = null,
                trackNumber = 1,
                discNumber = null,
                year = 1999,
                genre = "Electronic",
                isFavorite = false,
                isCloud = false,
            )
        )

        await { environment.toasts.contains("Windowlicker / Aphex Twin") }
        host.unload()
    }

    @Test
    fun `storage round-trips JSON values when the permission is granted`() {
        val host = host(
            permissions = setOf(PluginPermission.STORAGE),
            script = """
                command("save", "Save", function()
                  storage.set("entry", { count = 42, name = "x" })
                end)

                command("read", "Read", function()
                  local entry = storage.get("entry")
                  toast(entry.name .. ":" .. tostring(entry.count))
                end)
            """.trimIndent(),
        )
        host.load()

        host.dispatchCommand("save")
        await { File(pluginDir(), "storage.json").isFile }

        host.dispatchCommand("read")
        await { environment.toasts.contains("x:42") }
        host.unload()
    }

    @Test
    fun `blocks APIs whose permission was not requested`() {
        val host = host(
            permissions = emptySet(),
            script = """
                command("play", "Play", function()
                  player.play_pause()
                end)
            """.trimIndent(),
        )
        host.load()

        host.dispatchCommand("play")
        await {
            environment.logs.any { (level, message) ->
                level == "error" && message.contains("did not request") && message.contains("player")
            }
        }
        assertEquals(0, environment.playPauseCount.get())
        host.unload()
    }

    @Test
    fun `runs player controls when the permission is granted`() {
        val host = host(
            permissions = setOf(PluginPermission.PLAYER),
            script = """
                command("play", "Play", function()
                  player.play_pause()
                end)
            """.trimIndent(),
        )
        host.load()

        host.dispatchCommand("play")
        await { environment.playPauseCount.get() > 0 }
        host.unload()
    }

    @Test
    fun `rejects syntax errors while loading`() {
        val host = host(script = "function on_load( this is not lua")
        assertThrows<LuaPluginHost.PluginLoadException> { host.load() }
    }

    @Test
    fun `rejects an entry point outside the plugin folder`() {
        val host = LuaPluginHost(
            PluginManifest(
                id = "dev.test",
                name = "Test",
                version = "1.0",
                description = "",
                author = "",
                entry = "missing.lua",
                permissions = emptySet(),
            ),
            pluginDir(),
            FakeEnvironment(),
        )
        assertThrows<LuaPluginHost.PluginLoadException> { host.load() }
    }

    private lateinit var environment: FakeEnvironment

    private fun pluginDir(): File = tempDir.toFile().apply { mkdirs() }

    private fun host(
        permissions: Set<PluginPermission> = emptySet(),
        script: String,
    ): LuaPluginHost {
        environment = FakeEnvironment()
        val dir = pluginDir()
        Files.writeString(dir.toPath().resolve("main.lua"), script)
        return LuaPluginHost(
            PluginManifest(
                id = "dev.test",
                name = "Test",
                version = "1.0",
                description = "",
                author = "",
                entry = "main.lua",
                permissions = permissions,
            ),
            dir,
            environment,
        )
    }

    private fun await(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (condition()) return
            Thread.sleep(20)
        }
        assertTrue(condition(), "Condition was not met within ${timeoutMs}ms")
    }

    private class FakeEnvironment : LuaPluginHost.Environment {
        val logs = CopyOnWriteArrayList<Pair<String, String>>()
        val toasts = CopyOnWriteArrayList<String>()
        val playPauseCount = AtomicInteger()

        override fun log(level: String, message: String) {
            logs += level to message
        }

        override fun toast(message: String) {
            toasts += message
        }

        override fun currentSong(): PluginSongSnapshot? = null

        override fun isPlaying(): Boolean = false

        override fun positionMs(): Long = 0L

        override fun durationMs(): Long = 0L

        override fun playPause() {
            playPauseCount.incrementAndGet()
        }

        override fun next() = Unit

        override fun previous() = Unit

        override fun seekTo(positionMs: Long) = Unit

        override fun http(request: PluginHttpRequest): PluginHttpResponse =
            PluginHttpResponse(false, 0, "", emptyMap(), "not available in tests")
    }
}
