package io.github.whojho.larpplayer.data.plugin

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

class PluginArchiveTest {

    @TempDir
    lateinit var tempDir: Path

    @Test
    fun `extracts a flat archive and finds the manifest`() {
        val target = File(tempDir.toFile(), "plugin")
        val files = PluginArchive.extract(
            zipOf(
                "plugin.json" to "{}",
                "main.lua" to "print('hi')",
                "lib/helper.lua" to "return {}",
            ),
            target,
        )

        assertEquals(3, files.size)
        assertEquals("print('hi')", File(target, "main.lua").readText())
        assertEquals(target, PluginArchive.findManifestRoot(target))
    }

    @Test
    fun `finds a manifest inside a single top-level folder`() {
        val target = File(tempDir.toFile(), "plugin")
        PluginArchive.extract(
            zipOf(
                "MyPlugin/plugin.json" to "{}",
                "MyPlugin/main.lua" to "print('hi')",
            ),
            target,
        )

        val root = PluginArchive.findManifestRoot(target)
        assertNotNull(root)
        assertEquals(File(target, "MyPlugin"), root)
    }

    @Test
    fun `rejects entries that escape the target folder`() {
        val target = File(tempDir.toFile(), "plugin")
        assertThrows<PluginArchive.UnsafeArchiveException> {
            PluginArchive.extract(zipOf("../evil.txt" to "bad"), target)
        }
        assertTrue(!File(tempDir.toFile(), "evil.txt").exists())
    }

    @Test
    fun `rejects more than one top-level manifest folder`() {
        val target = File(tempDir.toFile(), "plugin")
        PluginArchive.extract(
            zipOf(
                "one/plugin.json" to "{}",
                "two/plugin.json" to "{}",
            ),
            target,
        )
        assertNull(PluginArchive.findManifestRoot(target))
    }

    private fun zipOf(vararg entries: Pair<String, String>): InputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }
}
