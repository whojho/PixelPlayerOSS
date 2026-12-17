package io.github.whojho.larpplayer.data.video

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import timber.log.Timber

/** Helpers for the document uris behind background clips. All calls touch I/O: use off the main thread. */
object ClipFiles {
    /** Keeps read access to [uri] across restarts; false if the provider refused. */
    fun takePersistableRead(resolver: ContentResolver, uri: Uri): Boolean =
        try {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        } catch (e: Exception) {
            Timber.w(e, "Clip: could not persist read permission for %s", uri)
            false
        }

    fun releasePersistableRead(resolver: ContentResolver, uri: Uri) {
        try {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: Exception) {
            Timber.d(e, "Clip: nothing to release for %s", uri)
        }
    }

    /** True when the file can still be opened for reading (moved, deleted or revoked files fail). */
    fun isReadable(resolver: ContentResolver, uri: Uri): Boolean =
        try {
            resolver.openFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (e: Exception) {
            false
        }

    fun displayName(resolver: ContentResolver, uri: Uri): String? =
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (e: Exception) {
            null
        } ?: uri.lastPathSegment
}
