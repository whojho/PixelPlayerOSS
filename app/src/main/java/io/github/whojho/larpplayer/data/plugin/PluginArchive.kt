package io.github.whojho.larpplayer.data.plugin

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Extracts a plugin archive into a directory without ever writing outside it.
 *
 * Plugin zip files come from anywhere, so every entry name is normalised and its canonical
 * destination is checked against the target directory before a single byte is written. Size and
 * entry-count limits keep a malicious or broken archive from filling the device.
 */
object PluginArchive {

    const val MAX_ENTRIES = 512
    const val MAX_ENTRY_BYTES = 5L * 1024 * 1024
    const val MAX_TOTAL_BYTES = 20L * 1024 * 1024

    class UnsafeArchiveException(message: String) : Exception(message)

    fun extract(input: InputStream, targetDir: File): List<File> {
        if (!targetDir.isDirectory && !targetDir.mkdirs()) {
            throw UnsafeArchiveException("Could not create ${targetDir.name}")
        }
        val targetRoot = targetDir.canonicalFile
        val written = mutableListOf<File>()
        var entryCount = 0
        var totalBytes = 0L

        ZipInputStream(BufferedInputStream(input), Charsets.UTF_8).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                entryCount++
                if (entryCount > MAX_ENTRIES) {
                    throw UnsafeArchiveException("Archive has more than $MAX_ENTRIES entries")
                }

                val name = entry.name.replace('\\', '/').trimStart('/')
                if (name.isEmpty()) continue
                if (name.contains("..") || name.contains(':')) {
                    throw UnsafeArchiveException("Unsafe archive entry \"${entry.name}\"")
                }

                val destination = File(targetRoot, name).canonicalFile
                if (!destination.path.startsWith(targetRoot.path + File.separator)) {
                    throw UnsafeArchiveException("Unsafe archive entry \"${entry.name}\"")
                }

                if (entry.isDirectory) {
                    if (!destination.isDirectory && !destination.mkdirs()) {
                        throw UnsafeArchiveException("Could not create ${destination.name}")
                    }
                    continue
                }

                destination.parentFile?.let { parent ->
                    if (!parent.isDirectory && !parent.mkdirs()) {
                        throw UnsafeArchiveException("Could not create ${parent.name}")
                    }
                }

                var entryBytes = 0L
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = zip.read(buffer)
                        if (read < 0) break
                        entryBytes += read
                        totalBytes += read
                        if (entryBytes > MAX_ENTRY_BYTES) {
                            throw UnsafeArchiveException("Entry \"${entry.name}\" is larger than 5 MB")
                        }
                        if (totalBytes > MAX_TOTAL_BYTES) {
                            throw UnsafeArchiveException("Archive is larger than 20 MB")
                        }
                        output.write(buffer, 0, read)
                    }
                }
                written.add(destination)
            }
        }
        return written
    }

    /** Returns the folder that directly contains `plugin.json`, if the archive has exactly one. */
    fun findManifestRoot(extractedDir: File): File? {
        if (File(extractedDir, PluginManifest.FILE_NAME).isFile) return extractedDir
        val candidates = extractedDir.listFiles()
            ?.filter { it.isDirectory && File(it, PluginManifest.FILE_NAME).isFile }
            .orEmpty()
        return candidates.singleOrNull()
    }
}
