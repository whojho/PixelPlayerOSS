package io.github.whojho.larpplayer.data.plugin

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PluginManifestTest {

    @Test
    fun `parses a complete manifest`() {
        val manifest = PluginManifest.parse(
            """
            {
              "id": "com.example.scrobbler",
              "name": "Scrobbler",
              "version": "1.2.3",
              "description": "Sends plays somewhere",
              "author": "Someone",
              "entry": "scripts/main.lua",
              "permissions": ["http", "storage", "player"],
              "minApi": 1
            }
            """.trimIndent()
        ).getOrThrow()

        assertEquals("com.example.scrobbler", manifest.id)
        assertEquals("Scrobbler", manifest.name)
        assertEquals("1.2.3", manifest.version)
        assertEquals("Sends plays somewhere", manifest.description)
        assertEquals("Someone", manifest.author)
        assertEquals("scripts/main.lua", manifest.entry)
        assertEquals(
            setOf(PluginPermission.HTTP, PluginPermission.STORAGE, PluginPermission.PLAYER),
            manifest.permissions,
        )
    }

    @Test
    fun `applies defaults for optional fields`() {
        val manifest = PluginManifest.parse(
            """{"id":"hello.world","name":"Hello","version":"1.0"}"""
        ).getOrThrow()

        assertEquals("main.lua", manifest.entry)
        assertEquals(emptySet<PluginPermission>(), manifest.permissions)
        assertEquals("", manifest.description)
        assertEquals("", manifest.author)
        assertEquals(PluginManifest.CURRENT_API, manifest.minApi)
    }

    @Test
    fun `accepts the built-in sample manifest`() {
        val manifest = PluginManifest.parse(SamplePlugin.MANIFEST_JSON).getOrThrow()
        assertEquals(SamplePlugin.DIRECTORY_NAME, manifest.id)
        assertEquals(SamplePlugin.ENTRY, manifest.entry)
    }

    @Test
    fun `rejects unknown permissions`() {
        val result = PluginManifest.parse(
            """{"id":"hello.world","name":"Hello","version":"1.0","permissions":["network"]}"""
        )
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("Unknown permission"))
    }

    @Test
    fun `rejects ids and entries that could escape the plugin folder`() {
        listOf(
            """{"id":"../evil","name":"x","version":"1"}""",
            """{"id":"a","name":"x","version":"1"}""",
            """{"id":"ok.id","name":"x","version":"1","entry":"../evil.lua"}""",
            """{"id":"ok.id","name":"x","version":"1","entry":"script.txt"}""",
            """{"id":"ok.id","name":"x","version":"1","entry":"/abs.lua"}""",
        ).forEach { json ->
            assertTrue(PluginManifest.parse(json).isFailure, "should reject $json")
        }
    }

    @Test
    fun `rejects missing fields and newer APIs`() {
        assertTrue(PluginManifest.parse("{}").isFailure)
        assertTrue(PluginManifest.parse("[]").isFailure)
        assertTrue(
            PluginManifest.parse(
                """{"id":"ok.id","name":"x","version":"1","minApi":99}"""
            ).isFailure
        )
    }
}
