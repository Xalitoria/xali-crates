package mc.xalitoria.crates.paper.external

import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** The menus XaliCrates keeps in its own folder for XaliMenu to read, apart from the server. */
object ShippedMenus {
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

    /**
     * The files in XaliMenu's own menus folder, [xaliMenuMenus], that stand in for a menu of [names] this plugin ships, with whether the file is an old
     * default that XaliMenu cannot draw (it has the `layout` and `legend` that `matrix` replaced). An earlier version of XaliCrates wrote its menus
     * there, and a file of the server's own with the same name is meant to win, so these are told to the server and not deleted.
     */
    fun shadowing(xaliMenuMenus: Path, names: List<String>): List<Pair<String, Boolean>> = names.mapNotNull { name ->
        val file = xaliMenuMenus.resolve("$name.conf")
        if (!file.exists()) return@mapNotNull null
        val text = runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
        name to OLD_LAYOUT.containsMatchIn(text)
    }

    private val OLD_LAYOUT = Regex("(?m)^(layout|legend)\\b")
}
