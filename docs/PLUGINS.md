# Lua Plugins

LarpPlayer can load small Lua plugins from the app's private storage. Plugins run in-process in a sandboxed LuaJ runtime and only get the capabilities they explicitly request in `plugin.json`.

## Where to manage plugins

In the app:

1. Open **Settings**.
2. Open **Developer Options**.
3. Open **Plugins**.

Available actions:

- **Install from ZIP** — imports a plugin archive selected via SAF.
- **Add sample** — installs/repairs the built-in `Hello Lua` sample plugin.
- Enable/disable a plugin with the switch.
- Run plugin commands.
- View/clear plugin logs.
- Delete a plugin (removes its folder and stored data).

Enabled plugin IDs are stored in app preferences. `PluginManager` starts enabled plugins during app startup.

## Plugin location

Installed plugins live under the app's private files directory:

```text
filesDir/plugins/<plugin-id>/
```

Typical layout:

```text
filesDir/plugins/dev.example.hello/
  plugin.json
  main.lua
  storage.json        # created by the storage API when used
```

On a debug build you can inspect this with `adb`:

```powershell
adb shell run-as io.github.whojho.larpplayer.debug ls files/plugins
adb shell run-as io.github.whojho.larpplayer.debug cat files/plugins/dev.example.hello/storage.json
```

Use `io.github.whojho.larpplayer` for a release build.

## Plugin archive format

An installable ZIP must contain `plugin.json` either:

- at the archive root, or
- inside a single top-level folder.

Examples:

```text
plugin.json
main.lua
```

```text
my-plugin/
  plugin.json
  main.lua
  lib/utils.lua
```

Archive/import limits:

- max 512 entries
- max 5 MB per extracted entry
- max 20 MB total extracted/archive size

The installer rejects unsafe paths (`..`, absolute/escaped paths, zip-slip targets).

## Manifest (`plugin.json`)

Example:

```json
{
  "id": "dev.example.hello",
  "name": "Hello Lua",
  "version": "1.0.0",
  "description": "Small example plugin.",
  "author": "whojho",
  "entry": "main.lua",
  "permissions": ["storage", "player"],
  "minApi": 1
}
```

Fields:

| Field | Required | Notes |
| --- | --- | --- |
| `id` | yes | 2-64 chars, pattern `^[A-Za-z0-9][A-Za-z0-9._-]{1,63}$` |
| `name` | yes | Display name |
| `version` | yes | Display version string |
| `description` | no | Shown in UI |
| `author` | no | Shown in UI |
| `entry` | no | Relative `.lua` file, default `main.lua` |
| `permissions` | no | Array of permission keys |
| `minApi` | no | Must be `<= 1` (current plugin API) |

Unknown permission names are rejected during manifest parsing.

## Permissions

| Permission | Grants |
| --- | --- |
| `storage` | `storage.get/set/remove/keys` for the plugin's `storage.json` |
| `http` | `http.request/get/post` for `http://` and `https://` URLs |
| `player` | Playback controls: `player.play_pause()`, `player.next()`, `player.previous()`, `player.seek_to(ms)` |

Reading current playback state (`player.current()`, `is_playing()`, `position_ms()`, `duration_ms()`) is available without the `player` permission. Calling a protected API without the matching permission raises a Lua error.

## Lua runtime and sandbox

The host is implemented with LuaJ (`luaj-jse`) and runs each plugin on its own single-thread executor.

Available Lua standard libraries/tables are limited to a small sandbox:

- base-like functions exposed by LuaJ base lib, except file loaders
- `table`, `string`, `math`, `bit32`, `coroutine`
- custom `os` table (`time`, `clock`, `difftime`, `date`)

Not available:

- `debug` table (removed after watchdog setup)
- `package` table
- `dofile`, `loadfile`
- `io` / native OS access
- `luajava` / Java interop
- direct filesystem access outside plugin APIs

`require("name")` loads only `name.lua` from the plugin root. Module names must match `^[A-Za-z0-9_./-]{1,120}$` and cannot escape the plugin folder.

Execution limits:

- script/module file size: 1 MB
- load timeout: 20 seconds
- hook/command timeout: 10 seconds
- unload timeout: 5 seconds
- watchdog checks execution every 20,000 VM instructions
- max 25 registered commands
- command id pattern: `^[A-Za-z0-9_]{1,32}$`

## Lifecycle hooks

Define global functions in your entry script:

```lua
function on_load()
  log.info("loaded")
end

function on_unload()
  log.info("unloaded")
end

function on_song_change(song)
  log.info("song: " .. song.title)
end

function on_play()
  log.info("playing")
end

function on_pause()
  log.info("paused")
end
```

Hook behavior:

- `on_load()` runs after the script is loaded.
- `on_unload()` runs when the plugin is disabled/unloaded.
- `on_song_change(song)` runs when the current song changes.
- `on_play()` / `on_pause()` run when playback state changes.
- `on_command(command_id)` is used as a fallback when a registered command handler is missing.

When a plugin becomes active, the host also dispatches current state (`on_song_change` for the current song and `on_play` if playback is already active).

## Plugin API

### Globals

```lua
print("hello", 42)

log.debug("debug")
log.info("info")
log.warn("warn")
log.error("error")

toast("Hello from plugin")
```

`plugin` table:

```lua
plugin.id
plugin.name
plugin.version
plugin.api      -- 1
plugin.data_dir -- absolute plugin folder path
```

### Commands

Register UI commands shown on the Plugins screen:

```lua
command("refresh", "Refresh", function()
  toast("refresh")
end)
```

Rules:

- max 25 commands per plugin
- id: 1-32 chars, letters/digits/underscore
- label is trimmed and limited to 64 chars

### JSON

```lua
local text = json.encode({ hello = "world", n = 1 })
local value = json.decode(text)
```

### Storage (`storage` permission)

```lua
storage.set("greeting", "hello")
local greeting = storage.get("greeting", "default")
local keys = storage.keys() -- Lua array table
storage.remove("greeting")
```

Notes:

- data is stored in `storage.json` in the plugin folder
- key length limit: 128 chars
- values are JSON-encoded

### HTTP (`http` permission)

Simple helpers:

```lua
local body, err = http.get("https://example.com")
local body, err = http.post("https://example.com/api", "{\"ok\":true}", {
  ["Content-Type"] = "application/json"
})
```

Full request:

```lua
local res = http.request({
  url = "https://example.com/api",
  method = "POST", -- GET, HEAD, POST, PUT, PATCH, DELETE
  headers = {
    ["Content-Type"] = "application/json"
  },
  body = json.encode({ hello = "world" })
})

if res.ok then
  log.info(res.status .. " " .. res.body)
else
  log.error(res.error or ("HTTP " .. tostring(res.status)))
end
```

HTTP behavior/limits:

- only `http` and `https` URLs
- response body is read up to 1 MB
- call timeout is 30 seconds
- request headers are passed to OkHttp; max 32 headers in table form

### Player

Read current state:

```lua
local song = player.current()
local playing = player.is_playing()
local position = player.position_ms()
local duration = player.duration_ms()
```

Controls (require `player` permission):

```lua
player.play_pause()
player.next()
player.previous()
player.seek_to(30000)
```

`song` table fields:

```lua
song.id
song.title
song.artist
song.album
song.album_artist   -- or nil
song.duration_ms
song.path
song.uri
song.album_art_uri  -- or nil
song.track_number
song.disc_number    -- or nil
song.year
song.genre          -- or nil
song.is_favorite
song.is_cloud
```

## Sample plugin

The built-in sample is installed as `dev.larpplayer.sample.hello` and demonstrates:

- `on_load`
- `on_song_change`
- `storage.get/set`
- `player.current()`
- `command(...)`
- `toast(...)`

Source: `app/src/main/java/io/github/whojho/larpplayer/data/plugin/SamplePlugin.kt`.

## Testing

Run plugin unit tests:

```powershell
.\gradlew.bat :app:testDebugUnitTest --tests "io.github.whojho.larpplayer.data.plugin.*"
```

If the project path contains non-ASCII characters on Windows, run from an ASCII worktree or pass:

```powershell
.\gradlew.bat -Pandroid.overridePathCheck=true :app:testDebugUnitTest --tests "io.github.whojho.larpplayer.data.plugin.*"
```

Build debug APK:

```powershell
.\gradlew.bat :app:assembleDebug
```

## Troubleshooting

- **Plugin does not load**: open the plugin card log; manifest/entry errors are reported there.
- **HTTP/storage/player call fails**: check the `permissions` array in `plugin.json`.
- **ZIP install fails**: verify `plugin.json` exists at root or in one top-level folder and archive is within size limits.
- **Command does nothing**: command handlers run on the plugin thread; check logs for runtime errors.
- **Changed code but plugin behaves old**: reinstall the ZIP/sample or disable/enable the plugin; reinstall unloads the old script.
