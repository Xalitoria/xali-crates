package mc.xalitoria.crates.paper

import mc.xalitoria.crates.paper.external.ShippedMenus
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DefaultMenusTest {
    private fun menu(name: String): String =
        requireNotNull(javaClass.getResourceAsStream("/menu/$name.conf")) { "$name.conf is not a resource" }.use { String(it.readAllBytes()) }

    private fun args(text: String): String? = Regex("(?m)^args\\s*=\\s*(\\[.*])").find(text)?.groupValues?.get(1)

    @Test
    fun `crates menu opens without arguments`() {
        // /crates calls XaliMenu with no arguments, and XaliMenu refuses a menu whose declared args are missing.
        val text = menu("crates")
        assertTrue(args(text) == null, "crates.conf declares args, so /crates prints its usage line")
        assertFalse("{multi}" in text, "crates.conf uses an argument it never receives")
    }

    @Test
    fun `multi-crate menu takes the multi-crate id`() {
        val text = menu("multi")
        assertTrue(args(text) == "[\"multi\"]")
        assertTrue("{multi}" in text)
    }

    @Test
    fun `preview menu takes the crate`() {
        assertTrue(args(menu("preview")) == "[\"crate\"]")
    }

    @Test
    fun `menus draw their border with a matrix`() {
        // XaliMenu 0.4 replaced the menu-level `layout` and `legend` with `matrix { cells, map }`; it ignores the old keys, so a border drawn with them has no slot.
        for (name in ShippedMenus.NAMES) {
            val text = menu(name)
            assertFalse(Regex("(?m)^(layout|legend)\\b").containsMatchIn(text), "$name.conf has a menu-level layout or legend")
            assertTrue(Regex("(?m)^matrix\\s*\\{").containsMatchIn(text), "$name.conf has no matrix")
        }
    }

    @Test
    fun `the menus only open menus that exist`() {
        // They open each other by id, and `xalicrates:keys` is a menu only if keys.conf is shipped.
        for (name in ShippedMenus.NAMES)
            for (target in Regex("menu = \"xalicrates:([a-z-]+)\"").findAll(menu(name)).map { it.groupValues[1] })
                assertTrue(target in ShippedMenus.NAMES, "$name.conf opens xalicrates:$target, which is not shipped")
    }
}
