package io.github.whojho.larpplayer.data.plugin

/** Built-in example plugin written to `filesDir/plugins` by the "Add sample plugin" action. */
object SamplePlugin {

    const val DIRECTORY_NAME = "dev.larpplayer.sample.hello"
    const val ENTRY = "main.lua"

    val MANIFEST_JSON = """
        {
          "id": "dev.larpplayer.sample.hello",
          "name": "Hello Lua",
          "version": "1.0.0",
          "description": "A tiny sample plugin: reacts to song changes, remembers your last song and adds three commands to the Plugins screen.",
          "author": "LarpPlayer",
          "entry": "main.lua",
          "permissions": ["storage"],
          "minApi": 1
        }
    """.trimIndent()

    val LUA_SOURCE = """
        -- Hello Lua: a minimal LarpPlayer plugin.
        -- Everything here runs inside the app process with the permissions listed in plugin.json.

        function on_load()
          log.info("Hello Lua loaded")
          local greeting = storage.get("greeting", "none yet")
          log.info("Saved greeting: " .. tostring(greeting))
        end

        function on_song_change(song)
          storage.set("last_song", song.title .. " — " .. song.artist)
          log.info("Now playing: " .. song.title .. " — " .. song.artist)
        end

        command("song_info", "Song info", function()
          local song = player.current()
          if not song then
            toast("Nothing is playing")
            return
          end
          toast(song.title .. " — " .. song.artist .. " (" .. song.album .. ")")
        end)

        command("last_song", "Last song", function()
          toast("Last song: " .. tostring(storage.get("last_song", "none yet")))
        end)

        command("greeting", "Save greeting", function()
          storage.set("greeting", "Hello from Lua at " .. os.date("%Y-%m-%d %H:%M:%S"))
          toast("Greeting saved")
        end)
    """.trimIndent()
}
