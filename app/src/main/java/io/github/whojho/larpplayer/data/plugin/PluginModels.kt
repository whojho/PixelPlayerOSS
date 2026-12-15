package io.github.whojho.larpplayer.data.plugin

import io.github.whojho.larpplayer.data.model.Song

/** A button a plugin publishes to the Plugins screen. */
data class PluginCommand(
    val id: String,
    val label: String,
)

enum class PluginStatus {
    RUNNING,
    STOPPED,
    ERROR,
}

data class PluginInfo(
    val manifest: PluginManifest,
    val directoryName: String,
    val enabled: Boolean,
    val status: PluginStatus,
    val commands: List<PluginCommand> = emptyList(),
    val lastError: String? = null,
) {
    val id: String get() = manifest.id
}

/** A directory under `filesDir/plugins` whose manifest could not be read. */
data class BrokenPluginInfo(
    val directoryName: String,
    val error: String,
)

data class PluginLogEntry(
    val timestampMs: Long,
    val level: String,
    val message: String,
)

/** Immutable snapshot handed to Lua; scripts never see Android objects. */
data class PluginSongSnapshot(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String?,
    val durationMs: Long,
    val path: String,
    val uri: String,
    val albumArtUri: String?,
    val trackNumber: Int,
    val discNumber: Int?,
    val year: Int,
    val genre: String?,
    val isFavorite: Boolean,
    val isCloud: Boolean,
) {
    companion object {
        fun from(song: Song): PluginSongSnapshot = PluginSongSnapshot(
            id = song.id,
            title = song.title,
            artist = song.displayArtist,
            album = song.album,
            albumArtist = song.albumArtist,
            durationMs = song.duration,
            path = song.path,
            uri = song.contentUriString,
            albumArtUri = song.albumArtUriString,
            trackNumber = song.trackNumber,
            discNumber = song.discNumber,
            year = song.year,
            genre = song.genre,
            isFavorite = song.isFavorite,
            isCloud = song.navidromeId != null || song.jellyfinId != null,
        )
    }
}

data class PluginHttpRequest(
    val url: String,
    val method: String,
    val headers: Map<String, String>,
    val body: String?,
)

data class PluginHttpResponse(
    val ok: Boolean,
    val status: Int,
    val body: String,
    val headers: Map<String, String>,
    val error: String? = null,
)
