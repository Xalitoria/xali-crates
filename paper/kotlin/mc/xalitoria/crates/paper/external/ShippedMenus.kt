package mc.xalitoria.crates.paper.external

import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** The menus XaliCrates keeps in its own folder for XaliMenu to read, apart from the server. */
object ShippedMenus {
    /** The names of the menus, each `xalicrates:<name>`: the namespace says whose they are, so no name repeats it. */
    val NAMES = listOf("crates", "multi", "preview", "keys", "history")

    /** What an earlier version called the menus (`crates-history` and so on), which no longer are the plugin's. */
    private val SUPERSEDED = listOf("crates-multi", "crates-preview", "crates-keys", "crates-history")

    /** Deletes what an earlier version wrote into [folder] under a name the menus no longer have, so that they are not read twice. Returns the names deleted. */
    fun removeSuperseded(folder: Path): List<String> = SUPERSEDED.filter { name ->
        java.nio.file.Files.deleteIfExists(folder.resolve("$name.conf"))
    }

    /**
     * Writes each of [menus] (a menu's name and the resource it comes from, read by [read]) as `<name>.conf` into [folder], where the file is
     * missing or differs: the folder is the plugin's, so an update of the plugin replaces what an earlier one wrote. Returns the names written.
     */
    fun write(folder: Path, menus: List<Pair<String, String>>, read: (String) -> String?): List<String> {
        folder.createDirectories()
        val written = ArrayList<String>()
        for ([name, resource] in menus) {
            val file = folder.resolve("$name.conf")
            val text = read(resource) ?: continue
            if (file.exists() && file.readText(Charsets.UTF_8) == text) continue
            file.writeText(text, Charsets.UTF_8)
            written.add(name)
        }
        return written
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
