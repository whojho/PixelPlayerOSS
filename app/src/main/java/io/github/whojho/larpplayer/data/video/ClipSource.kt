package io.github.whojho.larpplayer.data.video

import android.net.Uri

/**
 * The clip resolved for [songId]. [uri] is null when the song has no playable clip. When the
 * rendered segment is used, [fallbackUri] is the original file to roll back to on a playback error.
 */
data class ClipSource(
    val songId: String,
    val uri: Uri?,
    val fallbackUri: Uri? = null,
    val isRendered: Boolean = false
)
