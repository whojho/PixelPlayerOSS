package io.github.whojho.larpplayer.data.plugin

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import io.github.whojho.larpplayer.data.preferences.UserPreferencesRepository
import io.github.whojho.larpplayer.presentation.viewmodel.PlaybackStateHolder
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import okio.BufferedSource
import timber.log.Timber

data class PluginsUiState(
    val plugins: List<PluginInfo> = emptyList(),
    val brokenPlugins: List<BrokenPluginInfo> = emptyList(),
    val logs: Map<String, List<PluginLogEntry>> = emptyMap(),
) {
    val isEmpty: Boolean get() = plugins.isEmpty() && brokenPlugins.isEmpty()
}

/**
 * Keeps the enabled plugins from `filesDir/plugins` running and feeds them playback events.
 *
 * Installed plugins stay on disk until deleted; whether one runs is a user preference. Enabling
 * a plugin loads its script, disabling it runs `on_unload` and stops the script's thread. Only
 * plugins that are both installed and enabled ever get a [LuaPluginHost].
 */
@Singleton
class PluginManager @Inject constructor(
    private val installer: PluginInstaller,
    private val userPreferencesRepository: UserPreferencesRepository,
    private val playbackStateHolder: dagger.Lazy<PlaybackStateHolder>,
    private val okHttpClient: OkHttpClient,
    @param:ApplicationContext private val context: Context,
) {

    private val hosts = ConcurrentHashMap<String, LuaPluginHost>()
    private val installed = ConcurrentHashMap<String, InstalledPlugin>()
    private val errors = ConcurrentHashMap<String, String>()

    @Volatile
    private var broken: List<BrokenPluginInfo> = emptyList()

    @Volatile
    private var enabledIds: Set<String> = emptySet()

    @Volatile
    private var started = false

    private val logsLock = Any()
    private val logs = LinkedHashMap<String, MutableList<PluginLogEntry>>()

    private val _state = MutableStateFlow(PluginsUiState())
    val state: StateFlow<PluginsUiState> = _state.asStateFlow()

    private val reconcileMutex = Mutex()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val httpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .callTimeout(HTTP_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
    }
    private var playbackJob: Job? = null
    private var scope: CoroutineScope? = null

    fun start(coroutineScope: CoroutineScope) {
        if (started) return
        started = true
        scope = coroutineScope
        coroutineScope.launch {
            userPreferencesRepository.pluginEnabledIdsFlow.collect { ids -> reconcile(ids) }
        }
    }

    fun refresh() {
        scope?.launch { reconcile(enabledIds) }
    }

    suspend fun setEnabled(pluginId: String, enabled: Boolean) {
        enabledIds = if (enabled) enabledIds + pluginId else enabledIds - pluginId
        userPreferencesRepository.setPluginEnabled(pluginId, enabled)
    }

    suspend fun installFromZip(uri: Uri): Result<PluginManifest> {
        val result = installer.installFromZip(uri)
        result.onSuccess { manifest ->
            // A reinstall must not keep the old script in memory.
            hosts.remove(manifest.id)?.unload()
            errors.remove(manifest.id)
            enabledIds = enabledIds + manifest.id
            userPreferencesRepository.setPluginEnabled(manifest.id, true)
            refresh()
        }
        return result
    }

    suspend fun installSample(): Result<PluginManifest> {
        val result = installer.installSample()
        result.onSuccess { manifest ->
            // The sample files may have been rewritten, so drop any old script.
            hosts.remove(manifest.id)?.unload()
            errors.remove(manifest.id)
            enabledIds = enabledIds + manifest.id
            userPreferencesRepository.setPluginEnabled(manifest.id, true)
            refresh()
        }
        return result
    }

    suspend fun delete(pluginId: String): Result<Unit> {
        hosts.remove(pluginId)?.unload()
        val result = installer.delete(pluginId)
        result.onSuccess {
            enabledIds = enabledIds - pluginId
            userPreferencesRepository.setPluginEnabled(pluginId, false)
            errors.remove(pluginId)
            refresh()
        }
        return result
    }

    fun runCommand(pluginId: String, commandId: String) {
        hosts[pluginId]?.dispatchCommand(commandId)
    }

    fun clearLogs(pluginId: String) {
        synchronized(logsLock) { logs.remove(pluginId) }
        emitState()
    }

    private suspend fun reconcile(ids: Set<String>) = reconcileMutex.withLock {
        enabledIds = ids
        val installedPlugins = withContext(Dispatchers.IO) {
            runCatching { installer.listInstalled() }
        }.getOrElse { error ->
            Timber.tag(TAG).e(error, "Could not list installed plugins")
            return@withLock
        }

        val nextInstalled = LinkedHashMap<String, InstalledPlugin>()
        val nextBroken = mutableListOf<BrokenPluginInfo>()
        for (plugin in installedPlugins) {
            val manifest = plugin.manifest
            when {
                manifest == null -> nextBroken += BrokenPluginInfo(
                    plugin.directoryName,
                    plugin.error ?: "Invalid plugin manifest",
                )
                nextInstalled.containsKey(manifest.id) -> nextBroken += BrokenPluginInfo(
                    plugin.directoryName,
                    "Duplicate plugin id \"${manifest.id}\"",
                )
                else -> nextInstalled[manifest.id] = plugin
            }
        }

        // Stop disabled, deleted and reinstalled plugins.
        for (id in hosts.keys.toList()) {
            val host = hosts[id] ?: continue
            val plugin = nextInstalled[id]
            val changed = plugin == null ||
                host.directory != plugin.directory.canonicalFile ||
                host.manifest != plugin.manifest
            if (id !in ids || changed) {
                hosts.remove(id)?.unload()
            }
        }

        // Start newly enabled plugins.
        for ((id, plugin) in nextInstalled) {
            if (id !in ids || hosts.containsKey(id)) continue
            val manifest = plugin.manifest ?: continue
            val host = LuaPluginHost(manifest, plugin.directory, environmentFor(id))
            runCatching { host.load() }
                .onSuccess {
                    hosts[id] = host
                    errors.remove(id)
                    record(id, "info", "Loaded ${manifest.name} ${manifest.version}")
                    dispatchInitialEvents(host)
                }
                .onFailure { error ->
                    val message = describe(error)
                    errors[id] = message
                    record(id, "error", "Failed to load: $message")
                    host.unload()
                }
        }

        installed.clear()
        installed.putAll(nextInstalled)
        broken = nextBroken
        emitState()
        ensurePlaybackObservation()
    }

    private fun dispatchInitialEvents(host: LuaPluginHost) {
        val holder = playbackStateHolder.get()
        val state = holder.stablePlayerState.value
        state.currentSong?.let { song ->
            host.dispatch("on_song_change", PluginSongSnapshot.from(song))
        }
        if (state.isPlaying) {
            host.dispatch("on_play")
        }
    }

    private fun ensurePlaybackObservation() {
        val coroutineScope = scope ?: return
        if (hosts.isEmpty()) {
            playbackJob?.cancel()
            playbackJob = null
            return
        }
        if (playbackJob?.isActive == true) return

        playbackJob = coroutineScope.launch {
            val holder = playbackStateHolder.get()
            val initial = holder.stablePlayerState.value
            var lastSongId: String? = initial.currentSong?.id
            var lastPlaying = initial.isPlaying
            holder.stablePlayerState.collect { state ->
                val song = state.currentSong
                val songId = song?.id
                if (songId != lastSongId) {
                    lastSongId = songId
                    if (song != null) {
                        dispatchToAll("on_song_change", PluginSongSnapshot.from(song))
                    }
                }
                if (state.isPlaying != lastPlaying) {
                    lastPlaying = state.isPlaying
                    dispatchToAll(if (lastPlaying) "on_play" else "on_pause", null)
                }
            }
        }
    }

    private fun dispatchToAll(hook: String, song: PluginSongSnapshot?) {
        for (host in hosts.values) {
            host.dispatch(hook, song)
        }
    }

    private fun environmentFor(pluginId: String) = object : LuaPluginHost.Environment {

        override fun log(level: String, message: String) = record(pluginId, level, message)

        override fun toast(message: String) {
            mainHandler.post {
                Toast.makeText(context, message.take(MAX_TOAST_LENGTH), Toast.LENGTH_SHORT).show()
            }
        }

        override fun currentSong(): PluginSongSnapshot? =
            playbackStateHolder.get().stablePlayerState.value.currentSong
                ?.let(PluginSongSnapshot::from)

        override fun isPlaying(): Boolean =
            playbackStateHolder.get().stablePlayerState.value.isPlaying

        override fun positionMs(): Long =
            playbackStateHolder.get().currentPosition.value

        override fun durationMs(): Long =
            playbackStateHolder.get().stablePlayerState.value.totalDuration

        override fun playPause() = runOnMain { playbackStateHolder.get().playPause() }

        override fun next() = runOnMain { playbackStateHolder.get().nextSong() }

        override fun previous() = runOnMain { playbackStateHolder.get().previousSong() }

        override fun seekTo(positionMs: Long) =
            runOnMain { playbackStateHolder.get().seekTo(positionMs) }

        override fun http(request: PluginHttpRequest): PluginHttpResponse =
            performHttpRequest(request)
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }

    private fun performHttpRequest(request: PluginHttpRequest): PluginHttpResponse {
        val url = request.url.trim().toHttpUrlOrNull()
            ?: return PluginHttpResponse(false, 0, "", emptyMap(), "Invalid URL")
        if (url.scheme != "http" && url.scheme != "https") {
            return PluginHttpResponse(false, 0, "", emptyMap(), "Only http and https URLs are allowed")
        }

        val builder = Request.Builder().url(url)
        request.headers.forEach { (name, value) ->
            runCatching { builder.addHeader(name, value) }
        }

        val contentType = request.headers.entries
            .firstOrNull { it.key.equals("Content-Type", true) }
            ?.value
        val mediaType = contentType?.toMediaTypeOrNull()
            ?: "text/plain; charset=utf-8".toMediaTypeOrNull()
        val body = request.body.orEmpty().toRequestBody(mediaType)

        when (request.method) {
            "GET" -> builder.get()
            "HEAD" -> builder.head()
            "DELETE" -> builder.delete()
            else -> builder.method(request.method, body)
        }

        return try {
            httpClient.newCall(builder.build()).execute().use { response ->
                PluginHttpResponse(
                    ok = response.isSuccessful,
                    status = response.code,
                    body = response.body.source().let(::readLimitedBody),
                    headers = response.headers.toMultimap()
                        .mapValues { (_, values) -> values.firstOrNull().orEmpty() },
                )
            }
        } catch (t: Throwable) {
            PluginHttpResponse(false, 0, "", emptyMap(), describe(t))
        }
    }

    private fun readLimitedBody(source: BufferedSource): String {
        val buffer = Buffer()
        var total = 0L
        while (total < MAX_RESPONSE_BYTES) {
            val read = source.read(buffer, 8192L)
            if (read == -1L) break
            total += read
        }
        return buffer.readUtf8()
    }

    private fun record(pluginId: String, level: String, message: String) {
        val entry = PluginLogEntry(
            timestampMs = System.currentTimeMillis(),
            level = level,
            message = message.take(MAX_LOG_MESSAGE_LENGTH),
        )
        synchronized(logsLock) {
            val entries = logs.getOrPut(pluginId) { mutableListOf() }
            entries += entry
            if (entries.size > MAX_LOG_ENTRIES) {
                entries.removeAt(0)
            }
        }
        when (level) {
            "error" -> Timber.tag(TAG).e("[%s] %s", pluginId, entry.message)
            "warn" -> Timber.tag(TAG).w("[%s] %s", pluginId, entry.message)
            "debug" -> Timber.tag(TAG).d("[%s] %s", pluginId, entry.message)
            else -> Timber.tag(TAG).i("[%s] %s", pluginId, entry.message)
        }
        emitState()
    }

    private fun emitState() {
        val currentEnabled = enabledIds
        val pluginInfos = installed.values.mapNotNull { plugin ->
            val manifest = plugin.manifest ?: return@mapNotNull null
            val host = hosts[manifest.id]
            PluginInfo(
                manifest = manifest,
                directoryName = plugin.directoryName,
                enabled = manifest.id in currentEnabled,
                status = when {
                    host != null && host.isLoaded -> PluginStatus.RUNNING
                    manifest.id in currentEnabled -> PluginStatus.ERROR
                    else -> PluginStatus.STOPPED
                },
                commands = host?.commandsSnapshot().orEmpty(),
                lastError = errors[manifest.id],
            )
        }.sortedBy { it.manifest.name.lowercase() }

        val logsSnapshot = synchronized(logsLock) {
            logs.mapValues { (_, entries) -> entries.toList() }
        }
        _state.value = PluginsUiState(
            plugins = pluginInfos,
            brokenPlugins = broken,
            logs = logsSnapshot,
        )
    }

    private fun describe(t: Throwable?): String {
        if (t == null) return "Unknown error"
        val message = t.message?.trim().orEmpty()
        return message.ifEmpty { t::class.java.simpleName }
    }

    companion object {
        private const val TAG = "PluginManager"
        private const val HTTP_CALL_TIMEOUT_SECONDS = 30L
        private const val MAX_RESPONSE_BYTES = 1024L * 1024
        private const val MAX_LOG_ENTRIES = 200
        private const val MAX_LOG_MESSAGE_LENGTH = 4000
        private const val MAX_TOAST_LENGTH = 300
    }
}
