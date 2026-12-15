package io.github.whojho.larpplayer.data.plugin

import com.google.gson.JsonParser

/**
 * Capabilities a plugin can ask for in its `plugin.json`.
 *
 * Everything not listed here is unavailable to the script: sandboxed Lua has no access to the
 * filesystem, the network or playback controls unless the user installs a plugin that requests
 * the matching permission.
 */
enum class PluginPermission(val key: String) {
    HTTP("http"),
    STORAGE("storage"),
    PLAYER("player");

    companion object {
        fun fromKey(key: String): PluginPermission? = entries.firstOrNull { it.key == key }
    }
}

/**
 * Parsed `plugin.json` of an installed plugin.
 *
 * Parsing is intentionally strict: a typo in a permission name would otherwise silently leave
 * the plugin without access, and a crafted `id`/`entry` could point outside the plugin folder.
 */
data class PluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val author: String,
    val entry: String,
    val permissions: Set<PluginPermission>,
    val minApi: Int = CURRENT_API,
) {
    companion object {
        const val FILE_NAME = "plugin.json"
        const val CURRENT_API = 1

        private const val MAX_ID_LENGTH = 64
        private val ID_PATTERN = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{1,${MAX_ID_LENGTH - 1}}$")
        private val ENTRY_PATTERN = Regex("^[A-Za-z0-9_][A-Za-z0-9_./-]{0,127}$")

        fun parse(json: String): Result<PluginManifest> = runCatching {
            val root = JsonParser.parseString(json)
            require(root.isJsonObject) { "$FILE_NAME must contain a JSON object" }
            val obj = root.asJsonObject

            val id = obj.requiredString("id")
            require(ID_PATTERN.matches(id)) {
                "Invalid plugin id \"$id\": use 2-${MAX_ID_LENGTH} letters, digits, dots, dashes or underscores"
            }

            val name = obj.requiredString("name")
            val version = obj.requiredString("version")
            val entry = obj.optionalString("entry")?.takeIf { it.isNotBlank() } ?: "main.lua"
            require(ENTRY_PATTERN.matches(entry) && entry.endsWith(".lua") && !entry.contains("..")) {
                "Invalid entry point \"$entry\": expected a relative .lua path inside the plugin"
            }

            val minApi = obj.get("minApi")?.takeIf { !it.isJsonNull }?.asInt ?: CURRENT_API
            require(minApi <= CURRENT_API) {
                "Plugin requires API $minApi, but this build only supports API $CURRENT_API"
            }

            val permissions = buildSet {
                val array = obj.get("permissions") ?: return@buildSet
                require(array.isJsonArray) { "\"permissions\" must be an array of strings" }
                array.asJsonArray.forEach { element ->
                    val key = element.asString
                    add(PluginPermission.fromKey(key) ?: error("Unknown permission \"$key\""))
                }
            }

            PluginManifest(
                id = id,
                name = name,
                version = version,
                description = obj.optionalString("description").orEmpty(),
                author = obj.optionalString("author").orEmpty(),
                entry = entry,
                permissions = permissions,
                minApi = minApi,
            )
        }

        private fun com.google.gson.JsonObject.requiredString(key: String): String {
            val value = get(key)?.takeIf { !it.isJsonNull }?.asString?.trim()
            require(!value.isNullOrEmpty()) { "Missing required field \"$key\"" }
            return value
        }

        private fun com.google.gson.JsonObject.optionalString(key: String): String? =
            get(key)?.takeIf { !it.isJsonNull }?.asString
    }
}
