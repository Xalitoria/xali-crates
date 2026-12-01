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
    private val menus = listOf("crates" to "/menu/a.conf", "crates-keys" to "/menu/b.conf")

    @AfterTest
    fun clean() {
        root.toFile().deleteRecursively()
    }

    @Test
    fun theMenusAreWrittenIntoThePluginsOwnFolder() {
        assertEquals(listOf("crates", "crates-keys"), ShippedMenus.write(own, menus) { resources[it] })
        assertEquals("title = \"A\"\n", own.resolve("crates.conf").readText())
        assertEquals(emptyList(), shared.toFile().list()!!.toList(), "nothing goes into the server's menus folder")
    }

    @Test
    fun aMenuThatIsTheSameIsLeftAloneAndOneThatChangedIsWrittenAgain() {
        ShippedMenus.write(own, menus) { resources[it] }
        assertEquals(emptyList(), ShippedMenus.write(own, menus) { resources[it] })
        resources["/menu/b.conf"] = "title = \"B2\"\n"
        assertEquals(listOf("crates-keys"), ShippedMenus.write(own, menus) { resources[it] }, "an update of the plugin replaces what the earlier one wrote")
        assertEquals("title = \"B2\"\n", own.resolve("crates-keys.conf").readText())
    }

    @Test
    fun aMissingResourceIsSkipped() {
        assertEquals(listOf("crates"), ShippedMenus.write(own, menus) { if (it == "/menu/b.conf") null else resources[it] })
    }

    @Test
    fun aFileInTheServersFolderThatStandsInIsToldAndAnOldDefaultIsMarked() {
        shared.resolve("crates.conf").writeText("title = \"mine\"\nsize = 9\nmatrix { cells = [\"#\"] }\n")
        shared.resolve("crates-keys.conf").writeText("title = \"old\"\nlayout = [\"#########\"]\nlegend { \"#\" = border }\n")
        shared.resolve("unrelated.conf").writeText("title = \"x\"\n")
        assertEquals(
            listOf("crates" to false, "crates-keys" to true),
            ShippedMenus.shadowing(shared, listOf("crates", "crates-keys", "crates-history")),
        )
    }

    @Test
    fun nothingStandsInWhenTheServersFolderHasNoSuchFile() {
        assertEquals(emptyList(), ShippedMenus.shadowing(shared, listOf("crates")))
    }
}
