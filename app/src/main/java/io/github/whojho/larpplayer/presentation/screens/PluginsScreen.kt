package io.github.whojho.larpplayer.presentation.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import io.github.whojho.larpplayer.R
import io.github.whojho.larpplayer.data.plugin.PluginInfo
import io.github.whojho.larpplayer.data.plugin.PluginLogEntry
import io.github.whojho.larpplayer.data.plugin.PluginStatus
import io.github.whojho.larpplayer.presentation.viewmodel.PlayerViewModel
import io.github.whojho.larpplayer.presentation.viewmodel.PluginsEvent
import io.github.whojho.larpplayer.presentation.viewmodel.PluginsViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PluginsScreen(
    navController: NavController,
    @Suppress("UNUSED_PARAMETER") playerViewModel: PlayerViewModel,
    viewModel: PluginsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.state.collectAsStateWithLifecycle()
    val busy by viewModel.busy.collectAsStateWithLifecycle()
    val event by viewModel.event.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val installedTemplate = stringResource(R.string.plugins_installed)
    val deletedTemplate = stringResource(R.string.plugins_deleted)
    val failedTemplate = stringResource(R.string.plugins_failed)

    var pendingDelete by remember { mutableStateOf<PluginInfo?>(null) }
    var pendingBrokenDelete by remember { mutableStateOf<String?>(null) }

    val zipPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) viewModel.installFromZip(uri)
    }

    LaunchedEffect(event) {
        val current = event ?: return@LaunchedEffect
        val message = when (current) {
            is PluginsEvent.Installed -> installedTemplate.format(current.pluginName)
            is PluginsEvent.Deleted -> deletedTemplate.format(current.pluginName)
            is PluginsEvent.Failed -> failedTemplate.format(current.message)
        }
        viewModel.consumeEvent()
        snackbarHostState.showSnackbar(message)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.plugins_title)) },
                navigationIcon = {
                    IconButton(onClick = { navController.navigateUp() }) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            stringResource(R.string.auth_cd_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Text(
                    text = stringResource(R.string.plugins_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            zipPicker.launch(
                                arrayOf(
                                    "application/zip",
                                    "application/x-zip-compressed",
                                    "application/octet-stream",
                                )
                            )
                        },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.plugins_install_zip), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(
                        onClick = { viewModel.installSample() },
                        enabled = !busy,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.plugins_add_sample), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            if (uiState.isEmpty) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 48.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(
                                text = stringResource(R.string.plugins_empty_title),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.plugins_empty_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if (uiState.plugins.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.plugins_section_installed),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(uiState.plugins, key = { it.id }) { plugin ->
                    PluginCard(
                        plugin = plugin,
                        logs = uiState.logs[plugin.id].orEmpty(),
                        onEnabledChange = { viewModel.setEnabled(plugin.id, it) },
                        onCommand = { commandId -> viewModel.runCommand(plugin.id, commandId) },
                        onClearLogs = { viewModel.clearLogs(plugin.id) },
                        onDelete = { pendingDelete = plugin },
                    )
                }
            }

            if (uiState.brokenPlugins.isNotEmpty()) {
                item {
                    Text(
                        text = stringResource(R.string.plugins_section_broken),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                item {
                    Text(
                        text = stringResource(R.string.plugins_broken_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(uiState.brokenPlugins, key = { "broken-${it.directoryName}" }) { broken ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.padding(start = 16.dp, end = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(vertical = 12.dp)) {
                                Text(
                                    text = broken.directoryName,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = broken.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            IconButton(onClick = { pendingBrokenDelete = broken.directoryName }) {
                                Icon(
                                    Icons.Rounded.Delete,
                                    stringResource(R.string.plugins_delete),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDelete?.let { plugin ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.plugins_delete_title)) },
            text = { Text(stringResource(R.string.plugins_delete_message, plugin.manifest.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.delete(plugin.id)
                        pendingDelete = null
                    }
                ) {
                    Text(stringResource(R.string.plugins_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.plugins_cancel))
                }
            },
        )
    }

    pendingBrokenDelete?.let { directoryName ->
        AlertDialog(
            onDismissRequest = { pendingBrokenDelete = null },
            title = { Text(stringResource(R.string.plugins_delete_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.plugins_delete_broken_message,
                        directoryName,
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.delete(directoryName)
                        pendingBrokenDelete = null
                    }
                ) {
                    Text(stringResource(R.string.plugins_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingBrokenDelete = null }) {
                    Text(stringResource(R.string.plugins_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginCard(
    plugin: PluginInfo,
    logs: List<PluginLogEntry>,
    onEnabledChange: (Boolean) -> Unit,
    onCommand: (String) -> Unit,
    onClearLogs: () -> Unit,
    onDelete: () -> Unit,
) {
    val manifest = plugin.manifest
    val statusText = when (plugin.status) {
        PluginStatus.RUNNING -> stringResource(R.string.plugins_status_running)
        PluginStatus.STOPPED -> stringResource(R.string.plugins_status_stopped)
        PluginStatus.ERROR -> stringResource(R.string.plugins_status_error)
    }
    val statusColor = when (plugin.status) {
        PluginStatus.RUNNING -> MaterialTheme.colorScheme.primary
        PluginStatus.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant
        PluginStatus.ERROR -> MaterialTheme.colorScheme.error
    }
    val timeFormat = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = manifest.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    val versionText = stringResource(R.string.plugins_version, manifest.version)
                    val authorText = if (manifest.author.isNotBlank()) {
                        stringResource(R.string.plugins_author, manifest.author)
                    } else {
                        null
                    }
                    val details = if (authorText != null) "$versionText · $authorText" else versionText
                    Text(
                        text = details,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = plugin.enabled,
                    onCheckedChange = onEnabledChange,
                )
            }

            if (manifest.description.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = manifest.description,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            Spacer(Modifier.height(8.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelMedium,
                color = statusColor,
            )

            if (manifest.permissions.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.plugins_permissions_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    manifest.permissions.forEach { permission ->
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                text = permission.key,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            plugin.lastError?.let { error ->
                Spacer(Modifier.height(8.dp))
                Text(
                    text = error,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            if (plugin.commands.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Text(
                    text = stringResource(R.string.plugins_commands_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    plugin.commands.forEach { command ->
                        OutlinedButton(
                            onClick = { onCommand(command.id) },
                            enabled = plugin.status == PluginStatus.RUNNING,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(command.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }

            if (logs.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.plugins_logs_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onClearLogs) {
                        Text(stringResource(R.string.plugins_clear_logs))
                    }
                }
                logs.takeLast(MAX_VISIBLE_LOG_LINES).forEach { entry ->
                    Text(
                        text = "${timeFormat.format(Date(entry.timestampMs))}  ${entry.message}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = logColor(entry.level),
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                TextButton(onClick = onDelete) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 6.dp),
                    )
                    Text(stringResource(R.string.plugins_delete))
                }
            }
        }
    }
}

@Composable
private fun logColor(level: String): Color = when (level) {
    "error" -> MaterialTheme.colorScheme.error
    "warn" -> MaterialTheme.colorScheme.tertiary
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private const val MAX_VISIBLE_LOG_LINES = 6
