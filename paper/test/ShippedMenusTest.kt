import mc.xalitoria.crates.paper.data.config.MainConfig
import mc.xalitoria.crates.paper.external.ShippedMenus
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShippedMenusTest {
    private val root: Path = Files.createTempDirectory("shipped-menus")
    private val own = root.resolve("XaliCrates/menus")
    private val shared = root.resolve("XaliMenu/menus").also { it.createDirectories() }
    private val resources = mutableMapOf("/menu/a.conf" to "title = \"A\"\n", "/menu/b.conf" to "title = \"B\"\n")
    private val menus = ["crates" to "/menu/a.conf", "keys" to "/menu/b.conf"]

    @AfterTest
    fun clean() {
        root.toFile().deleteRecursively()
    }

    @Test
    fun `the menus are written into the plugin's own folder`() {
        assertEquals(listOf("crates", "keys"), ShippedMenus.write(own, menus) { resources[it] })
        assertEquals("title = \"A\"\n", own.resolve("crates.conf").readText())
        assertEquals(emptyList(), shared.toFile().list()!!.toList(), "nothing goes into the server's menus folder")
    }

    @Test
    fun `a menu that is there is left alone until it is reset`() {
        ShippedMenus.write(own, menus) { resources[it] }
        own.resolve("keys.conf").writeText("title = \"mine\"\n")
        resources["/menu/b.conf"] = "title = \"B2\"\n"
        assertEquals(emptyList(), ShippedMenus.write(own, menus) { resources[it] }, "neither an edit nor an update of the plugin replaces a file that is there")
        assertEquals("title = \"mine\"\n", own.resolve("keys.conf").readText())
        assertEquals(listOf("keys"), ShippedMenus.write(own, menus, replace = true) { resources[it] })
        assertEquals("title = \"B2\"\n", own.resolve("keys.conf").readText())
        assertEquals("title = \"mine\"\n", own.resolve("keys.conf.bak").readText(), "what was there is kept")
        assertEquals(setOf("crates.conf", "keys.conf", "keys.conf.bak"), own.toFile().list()!!.toSet())
    }

    @Test
    fun `a missing resource is skipped`() {
        assertEquals(listOf("crates"), ShippedMenus.write(own, menus) { if (it == "/menu/b.conf") null else resources[it] })
    }

    @Test
    fun `a reset that cannot write leaves the old file where it was`() {
        ShippedMenus.write(own, ["a" to "a.conf"]) { "title = \"A\"\n" }
        own.resolve("a.conf").writeText("title = \"mine\"\n")
        // Nothing can be written where a folder is.
        own.resolve("a.conf.tmp").createDirectories()
        assertTrue(runCatching { ShippedMenus.write(own, ["a" to "a.conf"], replace = true) { "title = \"A\"\n" } }.isFailure)
        assertEquals("title = \"mine\"\n", own.resolve("a.conf").readText())
        assertFalse(Files.exists(own.resolve("a.conf.bak")))
    }

    @Test
    fun `the menus have no name that repeats the namespace`() {
        assertEquals(listOf("crates", "multi", "preview", "keys", "history"), ShippedMenus.NAMES)
    }

    @Test
    fun `what an earlier version wrote into the server's folder is told and an old default is marked`() {
        shared.resolve("crates.conf").writeText("title = \"mine\"\nsize = 9\nmatrix { cells = [\"#\"] }\n")
        shared.resolve("crates-keys.conf").writeText("title = \"old\"\nlayout = [\"#########\"]\nlegend { \"#\" = border }\n")
        shared.resolve("unrelated.conf").writeText("title = \"x\"\n")
        assertEquals(
            listOf(ShippedMenus.Leftover("crates", "crates", false), ShippedMenus.Leftover("crates-keys", "keys", true)),
            ShippedMenus.leftovers(shared),
        )
    }

    @Test
    fun `nothing is told when the server's folder has no such file`() {
        assertEquals(emptyList(), ShippedMenus.leftovers(shared))
    }

    @Test
    fun `a config that names a menu the old way still finds it`() {
        assertEquals("history", ShippedMenus.current("crates-history"))
        assertEquals("history", ShippedMenus.current("xalicrates:history"))
        assertEquals("history", ShippedMenus.current("history"))
        assertEquals("crates", ShippedMenus.current("crates"))
        assertEquals("multi", ShippedMenus.current("crates-multi"))
        assertEquals("my-history", ShippedMenus.current("my-history"), "a menu of the server's own is not renamed")
    }

    @Test
    fun `main config menu defaults use namespaced ids`() {
        val defaults = MainConfig.MenusSettings()
        assertEquals("xalicrates:crates", defaults.crates)
        assertEquals("xalicrates:multi", defaults.multi)
        assertEquals("xalicrates:preview", defaults.preview)
        assertEquals("xalicrates:keys", defaults.keys)
        assertEquals("xalicrates:history", defaults.history)
    }
}
