package io.github.whojho.larpplayer.data.plugin

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class InstalledPlugin(
    val directory: File,
    val manifest: PluginManifest?,
    val error: String?,
) {
    val directoryName: String get() = directory.name
}

/**
 * Owns the on-device plugin folder (`filesDir/plugins`): importing archives, listing what is
 * installed and deleting it. Loading and running scripts is [PluginManager]'s job.
 */
@Singleton
class PluginInstaller @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {

    val pluginsDirectory: File
        get() = File(context.filesDir, "plugins")

    fun listInstalled(): List<InstalledPlugin> {
        val directories = pluginsDirectory.listFiles()?.filter { it.isDirectory }.orEmpty()
        return directories.map { directory ->
            val manifestFile = File(directory, PluginManifest.FILE_NAME)
            if (!manifestFile.isFile) {
                InstalledPlugin(directory, null, "Missing ${PluginManifest.FILE_NAME}")
            } else {
                PluginManifest.parse(manifestFile.readText())
                    .fold(
                        onSuccess = { InstalledPlugin(directory, it, null) },
                        onFailure = { InstalledPlugin(directory, null, it.message ?: "Invalid manifest") },
                    )
            }
        }.sortedWith(compareBy({ it.manifest?.name?.lowercase() ?: it.directoryName.lowercase() }))
    }

    suspend fun installFromZip(uri: Uri): Result<PluginManifest> = withContext(Dispatchers.IO) {
        val stagingDir = File(context.cacheDir, "plugin-import-${UUID.randomUUID()}")
        val archive = File(context.cacheDir, "plugin-import-${UUID.randomUUID()}.zip")
        try {
            val copied = context.contentResolver.openInputStream(uri)?.use { input ->
                archive.outputStream().use { output -> copyLimited(input, output, MAX_ARCHIVE_BYTES) }
            }
            if (copied == null) {
                return@withContext Result.failure(IOException("Could not open the selected file"))
            }

            PluginArchive.extract(archive.inputStream(), stagingDir)
            val root = PluginArchive.findManifestRoot(stagingDir)
                ?: return@withContext Result.failure(
                    IOException("The archive does not contain a ${PluginManifest.FILE_NAME}")
                )

            val manifest = PluginManifest.parse(
                File(root, PluginManifest.FILE_NAME).readText()
            ).getOrElse { return@withContext Result.failure(it) }

            val entry = File(root, manifest.entry)
            if (!entry.isFile) {
                return@withContext Result.failure(
                    IOException("The archive is missing its entry point \"${manifest.entry}\"")
                )
            }

            pluginsDirectory.mkdirs()
            val target = File(pluginsDirectory, manifest.id)
            if (target.exists() && !target.deleteRecursively()) {
                return@withContext Result.failure(IOException("Could not replace the existing plugin"))
            }
            if (!root.renameTo(target)) {
                root.copyRecursively(target, overwrite = true)
            }
            Result.success(manifest)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            stagingDir.deleteRecursively()
            archive.delete()
        }
    }

    suspend fun installSample(): Result<PluginManifest> = withContext(Dispatchers.IO) {
        runCatching {
            val target = File(pluginsDirectory, SamplePlugin.DIRECTORY_NAME)
            // Clicking "Add sample" again should just enable the copy that is already there,
            // but an incomplete or broken copy is rewritten so the button always recovers it.
            val existing = File(target, PluginManifest.FILE_NAME)
            if (existing.isFile) {
                PluginManifest.parse(existing.readText())
                    .getOrNull()
                    ?.takeIf { it.id == SamplePlugin.DIRECTORY_NAME && File(target, it.entry).isFile }
                    ?.let { return@runCatching it }
            }
            target.mkdirs()
            if (!target.isDirectory) {
                throw IOException("Could not create the plugin folder")
            }
            File(target, PluginManifest.FILE_NAME).writeText(SamplePlugin.MANIFEST_JSON)
            File(target, SamplePlugin.ENTRY).writeText(SamplePlugin.LUA_SOURCE)
            PluginManifest.parse(SamplePlugin.MANIFEST_JSON).getOrThrow()
        }
    }

    suspend fun delete(pluginId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val directory = pluginsDirectory.listFiles()
                ?.filter { it.isDirectory }
                ?.firstOrNull { directory ->
                    directory.name == pluginId || readManifestId(directory) == pluginId
                }
                ?: throw IOException("Plugin not found")
            if (!directory.deleteRecursively()) {
                throw IOException("Could not delete the plugin folder")
            }
        }
    }

    private fun readManifestId(directory: File): String? {
        val file = File(directory, PluginManifest.FILE_NAME)
        if (!file.isFile) return null
        return PluginManifest.parse(file.readText()).getOrNull()?.id
    }

    private fun copyLimited(input: InputStream, output: java.io.OutputStream, limit: Long): Long {
        var total = 0L
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > limit) throw IOException("The archive is larger than 20 MB")
            output.write(buffer, 0, read)
        }
        return total
    }

    companion object {
        const val MAX_ARCHIVE_BYTES = 20L * 1024 * 1024
    }
}
