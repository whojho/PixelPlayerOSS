package io.github.whojho.larpplayer.data.plugin

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.abs
import kotlin.math.floor
import org.luaj.vm2.Globals
import org.luaj.vm2.LuaError
import org.luaj.vm2.LuaTable
import org.luaj.vm2.LuaValue
import org.luaj.vm2.Varargs
import org.luaj.vm2.compiler.LuaC
import org.luaj.vm2.lib.BaseLib
import org.luaj.vm2.lib.Bit32Lib
import org.luaj.vm2.lib.CoroutineLib
import org.luaj.vm2.lib.DebugLib
import org.luaj.vm2.lib.MathLib
import org.luaj.vm2.lib.PackageLib
import org.luaj.vm2.lib.StringLib
import org.luaj.vm2.lib.TableLib
import org.luaj.vm2.lib.VarArgFunction

/**
 * Runs one plugin's Lua script inside a deliberately small sandbox.
 *
 * There is no `io`, no `package` (so no native libraries), no `dofile` access and no Java
 * bridge. A script only sees the API installed below, and the network/storage/playback-control
 * parts of that API exist only when the matching permission was declared. Every call runs on a private
 * single-thread executor, so a slow HTTP request never blocks playback or the UI, while a
 * LuaJ instruction hook aborts scripts that run away.
 */
class LuaPluginHost(
    val manifest: PluginManifest,
    pluginDir: File,
    private val environment: Environment,
) {

    interface Environment {
        fun log(level: String, message: String)
        fun toast(message: String)
        fun currentSong(): PluginSongSnapshot?
        fun isPlaying(): Boolean
        fun positionMs(): Long
        fun durationMs(): Long
        fun playPause()
        fun next()
        fun previous()
        fun seekTo(positionMs: Long)
        fun http(request: PluginHttpRequest): PluginHttpResponse
    }

    class PluginLoadException(message: String, cause: Throwable? = null) : Exception(message, cause)

    private val pluginRoot: File = pluginDir.canonicalFile
    private val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "plugin-${manifest.id}").apply { isDaemon = true }
    }

    private val commandLock = Any()
    private val commands = LinkedHashMap<String, PluginCommand>()
    private val commandHandlers = HashMap<String, LuaValue>()

    private val moduleLock = Any()
    private val modules = HashMap<String, LuaValue>()

    private val storageLock = Any()
    private val storageFile = File(pluginRoot, "storage.json")
    private var storage = JsonObject()

    @Volatile
    private var globals: Globals? = null

    @Volatile
    private var closed = false

    val isLoaded: Boolean get() = globals != null

    /** Canonical folder the plugin was loaded from, used to notice a reinstall. */
    val directory: File get() = pluginRoot

    fun commandsSnapshot(): List<PluginCommand> =
        synchronized(commandLock) { commands.values.toList() }

    fun load(): List<PluginCommand> {
        val future = executor.submit(Callable { loadOnThread() })
        return try {
            future.get(LOAD_TIMEOUT_SECONDS.toLong(), TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            throw PluginLoadException("Loading the plugin timed out")
        } catch (e: ExecutionException) {
            val cause = e.cause ?: e
            throw if (cause is PluginLoadException) {
                cause
            } else {
                PluginLoadException(cause.message ?: "Could not load the plugin", cause)
            }
        }
    }

    fun unload() {
        if (closed) return
        closed = true
        val future = runCatching {
            executor.submit(
                Callable {
                    val current = globals ?: return@Callable
                    runCatching {
                        val unloadHook = current.get("on_unload")
                        if (unloadHook.isfunction()) {
                            withDeadline(current, UNLOAD_TIMEOUT_SECONDS) { unloadHook.call() }
                        }
                    }.onFailure {
                        environment.log("warn", "on_unload failed: ${describe(it)}")
                    }
                    globals = null
                }
            )
        }.getOrNull()
        runCatching { future?.get(UNLOAD_TIMEOUT_SECONDS.toLong(), TimeUnit.SECONDS) }
        executor.shutdownNow()
    }

    fun dispatch(hook: String, song: PluginSongSnapshot? = null) {
        if (closed) return
        runCatching {
            executor.execute { runHookSafely(hook, song) }
        }.onFailure {
            environment.log("warn", "Could not schedule \"$hook\": ${describe(it)}")
        }
    }

    fun dispatchCommand(commandId: String) {
        if (closed) return
        runCatching {
            executor.execute { runCommandSafely(commandId) }
        }.onFailure {
            environment.log("warn", "Could not run \"$commandId\": ${describe(it)}")
        }
    }

    private fun loadOnThread(): List<PluginCommand> {
        val scriptFile = File(pluginRoot, manifest.entry).canonicalFile
        if (!scriptFile.path.startsWith(pluginRoot.path + File.separator)) {
            throw PluginLoadException("Entry point \"${manifest.entry}\" points outside the plugin folder")
        }
        if (!scriptFile.isFile) {
            throw PluginLoadException("Entry point \"${manifest.entry}\" is missing")
        }
        if (scriptFile.length() > MAX_SCRIPT_BYTES) {
            throw PluginLoadException("Entry point is larger than 1 MB")
        }

        val g = createGlobals()
        try {
            withDeadline(g, LOAD_TIMEOUT_SECONDS) {
                g.load(scriptFile.readText(), "@${manifest.entry}").call()
            }
        } catch (t: Throwable) {
            throw PluginLoadException("Error in ${manifest.entry}: ${describe(t)}", t)
        }

        val loadHook = g.get("on_load")
        if (loadHook.isfunction()) {
            try {
                withDeadline(g, LOAD_TIMEOUT_SECONDS) { loadHook.call() }
            } catch (t: Throwable) {
                throw PluginLoadException("on_load failed: ${describe(t)}", t)
            }
        }

        globals = g
        return commandsSnapshot()
    }

    private fun runHookSafely(hook: String, song: PluginSongSnapshot?) {
        val g = globals ?: return
        try {
            val function = g.get(hook)
            if (!function.isfunction()) return
            val argument = song?.let { songTable(it) } ?: LuaValue.NIL
            withDeadline(g, EVENT_TIMEOUT_SECONDS) { function.call(argument) }
        } catch (t: Throwable) {
            environment.log("error", "$hook failed: ${describe(t)}")
        }
    }

    private fun runCommandSafely(commandId: String) {
        val g = globals ?: return
        try {
            val handler = synchronized(commandLock) { commandHandlers[commandId] }
            if (handler == null) {
                val fallback = g.get("on_command")
                if (fallback.isfunction()) {
                    withDeadline(g, EVENT_TIMEOUT_SECONDS) {
                        fallback.call(LuaValue.valueOf(commandId))
                    }
                } else {
                    environment.log("warn", "Unknown command \"$commandId\"")
                }
                return
            }
            withDeadline(g, EVENT_TIMEOUT_SECONDS) { handler.call() }
        } catch (t: Throwable) {
            environment.log("error", "Command \"$commandId\" failed: ${describe(t)}")
        }
    }

    private fun createGlobals(): Globals {
        val g = Globals()
        g.load(BaseLib())
        // PackageLib is required by Bit32Lib/StringLib during setup; the `package` table itself is
        // removed right after so scripts cannot load native libraries or read files through it.
        g.load(PackageLib())
        g.load(Bit32Lib())
        g.load(TableLib())
        g.load(StringLib())
        g.load(CoroutineLib())
        g.load(MathLib())
        g.load(DebugLib())
        LuaC.install(g)
        g.set("package", LuaValue.NIL)
        // BaseLib would otherwise expose filesystem-ish loaders; plugins use `require` instead.
        g.set("dofile", LuaValue.NIL)
        g.set("loadfile", LuaValue.NIL)

        g.STDOUT = PrintStream(LineLogStream("info"), true, StandardCharsets.UTF_8.name())
        g.STDERR = PrintStream(LineLogStream("warn"), true, StandardCharsets.UTF_8.name())

        installWatchdog(g)
        // The hook keeps running without the table, and dropping `debug` stops a script from
        // switching its own watchdog off.
        g.set("debug", LuaValue.NIL)
        installBaseApi(g)
        installJsonApi(g)
        installStorageApi(g)
        installHttpApi(g)
        installPlayerApi(g)
        installCommandApi(g)
        installRequire(g)
        return g
    }

    private fun installWatchdog(g: Globals) {
        try {
            g.load(
                """
                debug.sethook(function()
                  local deadline = _G.${DEADLINE_GLOBAL}
                  if deadline and deadline > 0 and os.clock() > deadline then
                    error("plugin script exceeded its time limit", 0)
                  end
                end, "", 20000)
                """.trimIndent(),
                "@bootstrap.lua",
            ).call()
        } catch (t: Throwable) {
            environment.log("warn", "Could not install the script watchdog: ${describe(t)}")
        }
    }

    private fun installBaseApi(g: Globals) {
        g.set("print", luaFn { args ->
            record("info", joinArgs(args))
            LuaValue.NONE
        })

        g.set("toast", luaFn { args ->
            environment.toast(joinArgs(args))
            LuaValue.NONE
        })

        val logTable = LuaTable()
        for (level in listOf("debug", "info", "warn", "error")) {
            logTable.set(level, luaFn { args ->
                record(level, joinArgs(args))
                LuaValue.NONE
            })
        }
        g.set("log", logTable)

        val pluginTable = LuaTable()
        pluginTable.set("id", manifest.id)
        pluginTable.set("name", manifest.name)
        pluginTable.set("version", manifest.version)
        pluginTable.set("api", PluginManifest.CURRENT_API)
        pluginTable.set("data_dir", pluginRoot.absolutePath)
        g.set("plugin", pluginTable)

        g.set("os", buildOsTable())
    }

    private fun buildOsTable(): LuaTable {
        val os = LuaTable()
        os.set("time", luaFn { LuaValue.valueOf((System.currentTimeMillis() / 1000L).toDouble()) })
        os.set("clock", luaFn { LuaValue.valueOf(System.nanoTime() / 1e9) })
        os.set("difftime", luaFn { args ->
            LuaValue.valueOf(args.arg(1).checkdouble() - args.arg(2).checkdouble())
        })
        os.set("date", luaFn { args ->
            val format = args.optjstring(1, "%Y-%m-%d %H:%M:%S")
            val seconds = if (args.narg() >= 2 && args.arg(2).isnumber()) {
                args.arg(2).checklong()
            } else {
                System.currentTimeMillis() / 1000L
            }
            val date = Date(seconds * 1000L)
            if (format == "*t") {
                val calendar = Calendar.getInstance().apply { time = date }
                LuaTable().apply {
                    set("year", calendar.get(Calendar.YEAR))
                    set("month", calendar.get(Calendar.MONTH) + 1)
                    set("day", calendar.get(Calendar.DAY_OF_MONTH))
                    set("hour", calendar.get(Calendar.HOUR_OF_DAY))
                    set("min", calendar.get(Calendar.MINUTE))
                    set("sec", calendar.get(Calendar.SECOND))
                    set("wday", calendar.get(Calendar.DAY_OF_WEEK))
                    set("yday", calendar.get(Calendar.DAY_OF_YEAR))
                    set("isdst", LuaValue.valueOf(calendar.get(Calendar.DST_OFFSET) != 0))
                }
            } else {
                LuaValue.valueOf(
                    SimpleDateFormat(toJavaDatePattern(format), Locale.US).format(date)
                )
            }
        })
        return os
    }

    private fun installJsonApi(g: Globals) {
        val json = LuaTable()
        json.set("encode", luaFn { args -> LuaValue.valueOf(toJson(args.arg(1)).toString()) })
        json.set("decode", luaFn { args ->
            val text = args.arg(1).checkjstring()
            fromJson(JsonParser.parseString(text))
        })
        g.set("json", json)
    }

    private fun installStorageApi(g: Globals) {
        storage = readStorage()
        val table = LuaTable()
        table.set("get", luaFn { args ->
            requirePermission(PluginPermission.STORAGE, "storage")
            val key = args.arg(1).checkjstring()
            val value = synchronized(storageLock) { storage.get(key) }
            if (value != null && !value.isJsonNull) {
                fromJson(value)
            } else if (args.narg() >= 2) {
                args.arg(2)
            } else {
                LuaValue.NIL
            }
        })
        table.set("set", luaFn { args ->
            requirePermission(PluginPermission.STORAGE, "storage")
            val key = args.arg(1).checkjstring()
            if (key.length > 128) throw LuaError("storage key is too long")
            synchronized(storageLock) {
                storage.add(key, toJson(args.arg(2)))
                writeStorage()
            }
            LuaValue.NONE
        })
        table.set("remove", luaFn { args ->
            requirePermission(PluginPermission.STORAGE, "storage")
            val key = args.arg(1).checkjstring()
            synchronized(storageLock) {
                storage.remove(key)
                writeStorage()
            }
            LuaValue.NONE
        })
        table.set("keys", luaFn {
            requirePermission(PluginPermission.STORAGE, "storage")
            val keys = synchronized(storageLock) { storage.keySet().toList() }
            LuaValue.listOf(keys.map { LuaValue.valueOf(it) }.toTypedArray())
        })
        g.set("storage", table)
    }

    private fun installHttpApi(g: Globals) {
        val table = LuaTable()
        table.set("request", luaFn { args ->
            requirePermission(PluginPermission.HTTP, "http")
            httpRequest(args.arg(1).checktable())
        })
        table.set("get", luaFn { args ->
            requirePermission(PluginPermission.HTTP, "http")
            val response = environment.http(
                PluginHttpRequest(
                    url = args.arg(1).checkjstring(),
                    method = "GET",
                    headers = readHeaderTable(args.arg(2)),
                    body = null,
                )
            )
            responseAsValues(response)
        })
        table.set("post", luaFn { args ->
            requirePermission(PluginPermission.HTTP, "http")
            val response = environment.http(
                PluginHttpRequest(
                    url = args.arg(1).checkjstring(),
                    method = "POST",
                    headers = readHeaderTable(args.arg(3)),
                    body = args.arg(2).takeIf { !it.isnil() }?.tojstring(),
                )
            )
            responseAsValues(response)
        })
        g.set("http", table)
    }

    private fun installPlayerApi(g: Globals) {
        val player = LuaTable()
        player.set("current", luaFn {
            environment.currentSong()?.let(::songTable) ?: LuaValue.NIL
        })
        player.set("is_playing", luaFn { LuaValue.valueOf(environment.isPlaying()) })
        player.set("position_ms", luaFn { LuaValue.valueOf(environment.positionMs().toDouble()) })
        player.set("duration_ms", luaFn { LuaValue.valueOf(environment.durationMs().toDouble()) })
        player.set("play_pause", luaFn {
            requirePermission(PluginPermission.PLAYER, "player")
            environment.playPause()
            LuaValue.NONE
        })
        player.set("next", luaFn {
            requirePermission(PluginPermission.PLAYER, "player")
            environment.next()
            LuaValue.NONE
        })
        player.set("previous", luaFn {
            requirePermission(PluginPermission.PLAYER, "player")
            environment.previous()
            LuaValue.NONE
        })
        player.set("seek_to", luaFn { args ->
            requirePermission(PluginPermission.PLAYER, "player")
            environment.seekTo(args.arg(1).checklong().coerceAtLeast(0L))
            LuaValue.NONE
        })
        g.set("player", player)
    }

    private fun installCommandApi(g: Globals) {
        g.set("command", luaFn { args ->
            val id = args.arg(1).checkjstring()
            if (!COMMAND_ID_PATTERN.matches(id)) {
                throw LuaError("Invalid command id \"$id\": use 1-32 letters, digits or underscores")
            }
            val label = args.optjstring(2, id).trim().ifEmpty { id }.take(64)
            val handler = args.arg(3)
            if (!handler.isfunction()) {
                throw LuaError("command(\"$id\", ...) needs a function as its third argument")
            }
            synchronized(commandLock) {
                if (commands.size >= MAX_COMMANDS && !commands.containsKey(id)) {
                    throw LuaError("A plugin can register at most $MAX_COMMANDS commands")
                }
                commands[id] = PluginCommand(id, label)
                commandHandlers[id] = handler
            }
            LuaValue.NONE
        })
    }

    private fun installRequire(g: Globals) {
        g.set("require", luaFn { args ->
            val name = args.arg(1).checkjstring()
            if (!MODULE_NAME_PATTERN.matches(name) || name.contains("..") || name.startsWith("/")) {
                throw LuaError("Invalid module name \"$name\"")
            }
            synchronized(moduleLock) { modules[name] }?.let { return@luaFn it }

            val moduleFile = File(pluginRoot, "$name.lua").canonicalFile
            if (!moduleFile.path.startsWith(pluginRoot.path + File.separator)) {
                throw LuaError("Module \"$name\" points outside the plugin folder")
            }
            if (!moduleFile.isFile) throw LuaError("Module \"$name\" not found")
            if (moduleFile.length() > MAX_SCRIPT_BYTES) throw LuaError("Module \"$name\" is too large")

            val loaded = g.load(moduleFile.readText(), "@$name.lua").call()
            val value = if (loaded.isnil()) LuaValue.TRUE else loaded
            synchronized(moduleLock) { modules[name] = value }
            value
        })
    }

    private fun httpRequest(options: LuaTable): LuaValue {
        val urlValue = options.get("url")
        if (urlValue.isnil()) throw LuaError("http.request needs a \"url\"")
        val method = options.get("method").optjstring("GET").uppercase(Locale.US)
        if (method !in ALLOWED_METHODS) {
            throw LuaError("Unsupported HTTP method \"$method\"")
        }
        val body = options.get("body").takeIf { !it.isnil() }?.tojstring()
        if (body != null && (method == "GET" || method == "HEAD")) {
            throw LuaError("$method requests cannot have a body")
        }
        val response = environment.http(
            PluginHttpRequest(
                url = urlValue.checkjstring(),
                method = method,
                headers = readHeaderTable(options.get("headers")),
                body = body,
            )
        )
        return LuaTable().apply {
            set("ok", LuaValue.valueOf(response.ok))
            set("status", response.status)
            set("body", response.body)
            set("headers", stringMapTable(response.headers))
            response.error?.let { set("error", it) }
        }
    }

    private fun responseAsValues(response: PluginHttpResponse): Varargs =
        if (response.ok) {
            LuaValue.valueOf(response.body)
        } else {
            LuaValue.varargsOf(
                LuaValue.NIL,
                LuaValue.valueOf(response.error ?: "HTTP ${response.status}"),
            )
        }

    private fun readHeaderTable(value: LuaValue): Map<String, String> {
        if (value.isnil()) return emptyMap()
        if (!value.istable()) throw LuaError("\"headers\" must be a table")
        val table = value.checktable()
        val headers = LinkedHashMap<String, String>()
        table.keys().forEach { key ->
            if (headers.size >= 32) throw LuaError("Too many HTTP headers")
            headers[key.tojstring()] = table.get(key).tojstring()
        }
        return headers
    }

    private fun stringMapTable(values: Map<String, String>): LuaTable = LuaTable().apply {
        values.forEach { (key, value) -> set(key, value) }
    }

    private fun songTable(song: PluginSongSnapshot): LuaTable = LuaTable().apply {
        set("id", song.id)
        set("title", song.title)
        set("artist", song.artist)
        set("album", song.album)
        set("album_artist", song.albumArtist?.let { LuaValue.valueOf(it) } ?: LuaValue.NIL)
        set("duration_ms", LuaValue.valueOf(song.durationMs.toDouble()))
        set("path", song.path)
        set("uri", song.uri)
        set("album_art_uri", song.albumArtUri?.let { LuaValue.valueOf(it) } ?: LuaValue.NIL)
        set("track_number", song.trackNumber)
        set("disc_number", song.discNumber?.let { LuaValue.valueOf(it) } ?: LuaValue.NIL)
        set("year", song.year)
        set("genre", song.genre?.let { LuaValue.valueOf(it) } ?: LuaValue.NIL)
        set("is_favorite", LuaValue.valueOf(song.isFavorite))
        set("is_cloud", LuaValue.valueOf(song.isCloud))
    }

    private fun requirePermission(permission: PluginPermission, api: String) {
        if (permission !in manifest.permissions) {
            throw LuaError(
                "This plugin did not request the \"${permission.key}\" permission, so $api is unavailable"
            )
        }
    }

    private fun readStorage(): JsonObject {
        if (!storageFile.isFile) return JsonObject()
        return runCatching {
            JsonParser.parseString(storageFile.readText()).asJsonObject
        }.getOrElse {
            environment.log("warn", "Could not read storage.json: ${describe(it)}")
            JsonObject()
        }
    }

    private fun writeStorage() {
        runCatching {
            storageFile.writeText(storage.toString())
        }.onFailure {
            environment.log("error", "Could not save storage.json: ${describe(it)}")
        }
    }

    private fun toJson(value: LuaValue): JsonElement = when {
        value.isnil() -> JsonNull.INSTANCE
        value.isboolean() -> JsonPrimitive(value.toboolean())
        value.isnumber() -> {
            val number = value.todouble()
            if (number.isFinite() && number == floor(number) && abs(number) <= MAX_SAFE_JSON_INT) {
                JsonPrimitive(number.toLong())
            } else {
                JsonPrimitive(number)
            }
        }
        value.isstring() -> JsonPrimitive(value.tojstring())
        value.istable() -> {
            val table = value.checktable()
            if (isJsonArray(table)) {
                JsonArray().apply {
                    for (index in 1..table.length()) add(toJson(table.get(index)))
                }
            } else {
                JsonObject().apply {
                    table.keys().forEach { key -> add(key.tojstring(), toJson(table.get(key))) }
                }
            }
        }
        else -> JsonNull.INSTANCE
    }

    private fun isJsonArray(table: LuaTable): Boolean {
        val length = table.length()
        if (length == 0) return false
        val keys = table.keys()
        if (keys.size != length) return false
        return keys.all { key -> key.isnumber() && key.toint() in 1..length }
    }

    private fun fromJson(element: JsonElement): LuaValue = when {
        element.isJsonNull -> LuaValue.NIL
        element.isJsonArray -> {
            val table = LuaTable()
            element.asJsonArray.forEachIndexed { index, child -> table.set(index + 1, fromJson(child)) }
            table
        }
        element.isJsonObject -> {
            val table = LuaTable()
            element.asJsonObject.entrySet().forEach { (key, child) -> table.set(key, fromJson(child)) }
            table
        }
        element.isJsonPrimitive -> {
            val primitive = element.asJsonPrimitive
            when {
                primitive.isBoolean -> LuaValue.valueOf(primitive.asBoolean)
                primitive.isString -> LuaValue.valueOf(primitive.asString)
                else -> LuaValue.valueOf(primitive.asDouble)
            }
        }
        else -> LuaValue.NIL
    }

    private fun record(level: String, message: String) {
        environment.log(level, message.take(MAX_LOG_MESSAGE_LENGTH))
    }

    private fun joinArgs(args: Varargs): String {
        val builder = StringBuilder()
        for (index in 1..args.narg()) {
            if (index > 1) builder.append('\t')
            builder.append(args.arg(index).tojstring())
        }
        return builder.toString()
    }

    private fun withDeadline(g: Globals, seconds: Double, block: () -> Unit) {
        g.set(DEADLINE_GLOBAL, LuaValue.valueOf(System.nanoTime() / 1e9 + seconds))
        try {
            block()
        } finally {
            g.set(DEADLINE_GLOBAL, LuaValue.valueOf(0.0))
        }
    }

    private fun luaFn(block: (Varargs) -> Varargs): LuaValue =
        object : VarArgFunction() {
            override fun invoke(args: Varargs): Varargs = try {
                block(args)
            } catch (e: LuaError) {
                throw e
            } catch (t: Throwable) {
                throw LuaError(t.message ?: t.toString())
            }
        }

    private fun describe(t: Throwable): String {
        val message = t.message?.trim().orEmpty()
        return message.ifEmpty { t::class.java.simpleName }
    }

    private fun toJavaDatePattern(format: String): String {
        val output = StringBuilder()
        val literal = StringBuilder()
        fun flushLiteral() {
            if (literal.isEmpty()) return
            output.append('\'').append(literal.toString().replace("'", "''")).append('\'')
            literal.setLength(0)
        }
        var index = 0
        while (index < format.length) {
            val character = format[index]
            if (character == '%' && index + 1 < format.length) {
                flushLiteral()
                val token = format[index + 1]
                val mapped = DATE_TOKENS[token]
                if (mapped != null) {
                    output.append(mapped)
                } else {
                    literal.append(token)
                }
                index += 2
            } else {
                literal.append(character)
                index++
            }
        }
        flushLiteral()
        return output.toString()
    }

    private inner class LineLogStream(private val level: String) : OutputStream() {
        private val line = ByteArrayOutputStream()

        override fun write(byte: Int) {
            when (byte) {
                '\n'.code -> flushLine()
                '\r'.code -> Unit
                else -> {
                    if (line.size() < MAX_LOG_LINE_BYTES) line.write(byte)
                }
            }
        }

        override fun flush() {
            if (line.size() > 0) flushLine()
        }

        private fun flushLine() {
            if (line.size() == 0) return
            record(level, line.toString(StandardCharsets.UTF_8.name()))
            line.reset()
        }
    }

    companion object {
        const val LOAD_TIMEOUT_SECONDS = 20.0
        const val EVENT_TIMEOUT_SECONDS = 10.0
        const val UNLOAD_TIMEOUT_SECONDS = 5.0
        const val MAX_SCRIPT_BYTES = 1024L * 1024
        const val MAX_COMMANDS = 25
        private const val DEADLINE_GLOBAL = "__larpplayer_deadline"
        private const val MAX_LOG_MESSAGE_LENGTH = 4000
        private const val MAX_LOG_LINE_BYTES = 8000
        private const val MAX_SAFE_JSON_INT = 9_007_199_254_740_991.0
        private val COMMAND_ID_PATTERN = Regex("^[A-Za-z0-9_]{1,32}$")
        private val MODULE_NAME_PATTERN = Regex("^[A-Za-z0-9_./-]{1,120}$")
        private val ALLOWED_METHODS = setOf("GET", "HEAD", "POST", "PUT", "PATCH", "DELETE")
        private val DATE_TOKENS = mapOf(
            'Y' to "yyyy",
            'y' to "yy",
            'm' to "MM",
            'd' to "dd",
            'e' to "d",
            'H' to "HH",
            'I' to "hh",
            'M' to "mm",
            'S' to "ss",
            'p' to "a",
            'A' to "EEEE",
            'a' to "EEE",
            'B' to "MMMM",
            'b' to "MMM",
            'j' to "DDD",
            'c' to "EEE MMM d HH:mm:ss yyyy",
        )
    }
}
