import mc.xalitoria.crates.paper.external.ShippedMenus
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ShippedMenusTest {
    private val root: Path = Files.createTempDirectory("shipped-menus")
    private val own = root.resolve("XaliCrates/menus")
    private val shared = root.resolve("XaliMenu/menus").also { it.createDirectories() }
    private val resources = mutableMapOf("/menu/a.conf" to "title = \"A\"\n", "/menu/b.conf" to "title = \"B\"\n")
    private val menus = listOf("crates" to "/menu/a.conf", "keys" to "/menu/b.conf")

    @AfterTest
    fun clean() {
        root.toFile().deleteRecursively()
    }

    @Test
    fun theMenusAreWrittenIntoThePluginsOwnFolder() {
        assertEquals(listOf("crates", "keys"), ShippedMenus.write(own, menus) { resources[it] })
        assertEquals("title = \"A\"\n", own.resolve("crates.conf").readText())
        assertEquals(emptyList(), shared.toFile().list()!!.toList(), "nothing goes into the server's menus folder")
    }

    @Test
    fun aMenuThatIsTheSameIsLeftAloneAndOneThatChangedIsWrittenAgain() {
        ShippedMenus.write(own, menus) { resources[it] }
        assertEquals(emptyList(), ShippedMenus.write(own, menus) { resources[it] })
        resources["/menu/b.conf"] = "title = \"B2\"\n"
        assertEquals(listOf("keys"), ShippedMenus.write(own, menus) { resources[it] }, "an update of the plugin replaces what the earlier one wrote")
        assertEquals("title = \"B2\"\n", own.resolve("keys.conf").readText())
    }

    @Test
    fun aMissingResourceIsSkipped() {
        assertEquals(listOf("crates"), ShippedMenus.write(own, menus) { if (it == "/menu/b.conf") null else resources[it] })
    }

    @Test
    fun theMenusHaveNoNameThatRepeatsTheNamespace() {
        assertEquals(listOf("crates", "multi", "preview", "keys", "history"), ShippedMenus.NAMES)
    }

    @Test
    fun whatAnEarlierVersionWroteIntoTheServersFolderIsToldAndAnOldDefaultIsMarked() {
        shared.resolve("crates.conf").writeText("title = \"mine\"\nsize = 9\nmatrix { cells = [\"#\"] }\n")
        shared.resolve("crates-keys.conf").writeText("title = \"old\"\nlayout = [\"#########\"]\nlegend { \"#\" = border }\n")
        shared.resolve("unrelated.conf").writeText("title = \"x\"\n")
        assertEquals(
            listOf(ShippedMenus.Leftover("crates", "crates", false), ShippedMenus.Leftover("crates-keys", "keys", true)),
            ShippedMenus.leftovers(shared),
        )
    }

    @Test
    fun nothingIsToldWhenTheServersFolderHasNoSuchFile() {
        assertEquals(emptyList(), ShippedMenus.leftovers(shared))
    }

    @Test
    fun theFilesAnEarlierNamingLeftInThePluginsFolderAreDeleted() {
        own.createDirectories()
        for (name in listOf("crates-multi", "crates-history", "crates", "mine")) own.resolve("$name.conf").writeText("x")
        assertEquals(listOf("crates-multi", "crates-history"), ShippedMenus.removeSuperseded(own))
        assertEquals(setOf("crates.conf", "mine.conf"), own.toFile().list()!!.toSet(), "the menus of the plugin and the folder's other files stay")
    }

    @Test
    fun aConfigThatNamesAMenuTheOldWayStillFindsIt() {
        assertEquals("history", ShippedMenus.current("crates-history"))
        assertEquals("history", ShippedMenus.current("xalicrates:history"))
        assertEquals("history", ShippedMenus.current("history"))
        assertEquals("crates", ShippedMenus.current("crates"))
        assertEquals("multi", ShippedMenus.current("crates-multi"))
        assertEquals("my-history", ShippedMenus.current("my-history"), "a menu of the server's own is not renamed")
    }
}
