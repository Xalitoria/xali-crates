package mc.xalitoria.crates.paper.external

import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.moveTo
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** The menus XaliCrates keeps in its own folder for XaliMenu to read, apart from the server. */
object ShippedMenus {
    /** The names of the menus, each `xalicrates:<name>`: the namespace says whose they are, so no name repeats it. */
    val NAMES = listOf("crates", "multi", "preview", "keys", "history")

    /** Renames `<name>.conf` in [folder] to `<name>.conf.bak`, replacing an earlier backup; false if there is no such file. XaliMenu does not read a `.bak`. */
    @Synchronized
    fun backUp(folder: Path, name: String): Boolean {
        val file = folder.resolve("$name.conf")
        if (!file.exists()) return false
        file.moveTo(folder.resolve("$name.conf.bak"), overwrite = true)
        return true
    }

    /**
     * Writes each of [menus] (a menu's name and the resource it comes from, read by [read]) as `<name>.conf` into [folder] where there is no such
     * file. A file that is there is the admin's and is left as it is, unless [replace] (the admin asked for a reset): then it is written again where
     * it differs. A file that is replaced
     * is kept beside the new one, see [backUp]. One call at a time, so that two resets can't make the shipped menu the backup.
     * Returns the names written.
     */
    @Synchronized
    fun write(folder: Path, menus: List<Pair<String, String>>, replace: Boolean = false, read: (String) -> String?): List<String> {
        folder.createDirectories()
        val written = ArrayList<String>()
        for ([name, resource] in menus) {
            val file = folder.resolve("$name.conf")
            if (file.exists() && !replace) continue
            val text = read(resource) ?: continue
            if (file.exists() && file.readText(Charsets.UTF_8) == text) continue
            put(folder, name, text)
            written.add(name)
        }
        return written
    }

    /** Writes [text] as `<name>.conf`, setting aside a file that is there. It is written in full first, so that a write that fails leaves the old file where it was. */
    private fun put(folder: Path, name: String, text: String) {
        val staged = folder.resolve("$name.conf.tmp")
        try {
            staged.writeText(text, Charsets.UTF_8)
            backUp(folder, name)
            staged.moveTo(folder.resolve("$name.conf"), overwrite = true)
        } finally {
            staged.deleteIfExists()
        }
    }

    /** The menu a file an earlier version wrote into XaliMenu's own folder (`crates-history.conf`) was, by the name it has now (`history`). */
    private val EARLIER = mapOf("crates" to "crates", "crates-multi" to "multi", "crates-preview" to "preview", "crates-keys" to "keys", "crates-history" to "history")

    /**
     * The name of the shipped menu that [name] stands for in a config: `xalicrates:history` and `history` are `history`, and `crates-history`, the name
     * an earlier version wrote into the config as its default, is too, so a config that is already written keeps working.
     */
    fun current(name: String): String = name.removePrefix("xalicrates:").let { EARLIER[it] ?: it }

    /** A file in XaliMenu's own folder that an earlier version wrote: its [file] name, the menu it was ([menu]), and whether it is an [oldDefault] XaliMenu cannot draw. */
    data class Leftover(val file: String, val menu: String, val oldDefault: Boolean)

    /**
     * The files in XaliMenu's own menus folder, [xaliMenuMenus], that an earlier version of XaliCrates wrote there under the names `crates`,
     * `crates-multi`, `crates-preview`, `crates-keys` and `crates-history`, with whether each is an old default that XaliMenu cannot draw (it has the
     * `layout` and `legend` that `matrix` replaced). The menus are now the plugin's own, so these are not used; they are the server's (it may have
     * changed them), so they are told and not deleted.
     */
    fun leftovers(xaliMenuMenus: Path): List<Leftover> = EARLIER.mapNotNull { [file, menu] ->
        val path = xaliMenuMenus.resolve("$file.conf")
        if (!path.exists()) return@mapNotNull null
        val text = runCatching { path.readText(Charsets.UTF_8) }.getOrDefault("")
        Leftover(file, menu, OLD_LAYOUT.containsMatchIn(text))
    }

    private val OLD_LAYOUT = Regex("(?m)^(layout|legend)\\b")
}
