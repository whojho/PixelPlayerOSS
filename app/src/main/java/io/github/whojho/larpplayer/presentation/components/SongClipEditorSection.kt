package io.github.whojho.larpplayer.presentation.components

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.whojho.larpplayer.R
import io.github.whojho.larpplayer.data.database.ClipRenderStatus
import io.github.whojho.larpplayer.data.model.Song
import io.github.whojho.larpplayer.presentation.viewmodel.SongClipEditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Attach clip" block of the song editor. Attaching and removing apply immediately (they are not
 * part of the tag save): the clip lives in its own table, not in the song's tags.
 */
@Composable
fun SongClipEditorSection(
    song: Song,
    modifier: Modifier = Modifier,
    viewModel: SongClipEditorViewModel = hiltViewModel()
) {
    LaunchedEffect(song.id) { viewModel.setSong(song.id) }
    val state by viewModel.state.collectAsStateWithLifecycle()

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.attach(song, uri)
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.edit_song_clip_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.tertiary
            )

            if (state.isBound) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    ClipThumbnail(uriString = state.uriString, isAvailable = state.isAvailable)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = state.fileName.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        state.renderStatus?.let { status ->
                            Text(
                                text = stringResource(
                                    when (status) {
                                        ClipRenderStatus.PENDING -> R.string.edit_song_clip_status_pending
                                        ClipRenderStatus.RENDERING -> R.string.edit_song_clip_status_rendering
                                        ClipRenderStatus.READY -> R.string.edit_song_clip_status_ready
                                        ClipRenderStatus.FAILED -> R.string.edit_song_clip_status_failed
                                    }
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!state.isAvailable) {
                            Text(
                                text = stringResource(R.string.edit_song_clip_unavailable),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    modifier = Modifier.weight(1f),
                    onClick = { picker.launch(arrayOf("video/*")) }
                ) {
                    Text(
                        text = stringResource(
                            if (state.isBound) R.string.edit_song_clip_replace else R.string.edit_song_clip_attach
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (state.isBound) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = { viewModel.remove(song) }
                    ) {
                        Text(
                            text = stringResource(R.string.edit_song_clip_remove),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClipThumbnail(uriString: String?, isAvailable: Boolean) {
    val context = LocalContext.current
    val frame by produceState<Bitmap?>(initialValue = null, uriString, isAvailable) {
        value = if (uriString == null || !isAvailable) null else withContext(Dispatchers.IO) {
            loadFirstFrame(context, Uri.parse(uriString))
        }
    }
    Box(
        modifier = Modifier
            .size(56.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
    ) {
        frame?.let {
            Image(
                bitmap = it.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        }
    }
}

private fun loadFirstFrame(context: android.content.Context, uri: Uri): Bitmap? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(context, uri)
        val frame = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
        val scale = 160f / maxOf(frame.width, frame.height)
        if (scale >= 1f) frame
        else Bitmap.createScaledBitmap(frame, (frame.width * scale).toInt().coerceAtLeast(1), (frame.height * scale).toInt().coerceAtLeast(1), true)
    } catch (e: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}
