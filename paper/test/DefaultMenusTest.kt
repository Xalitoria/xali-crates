package mc.xalitoria.crates.paper

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DefaultMenusTest {
    private fun menu(name: String): String =
        requireNotNull(javaClass.getResourceAsStream("/menu/$name.conf")) { "$name.conf is not a resource" }.use { String(it.readAllBytes()) }

    private fun args(text: String): String? = Regex("(?m)^args\\s*=\\s*(\\[.*])").find(text)?.groupValues?.get(1)

    @Test
    fun cratesMenuOpensWithoutArguments() {
        // /crates calls XaliMenu with no arguments, and XaliMenu refuses a menu whose declared args are missing.
        val text = menu("crates")
        assertTrue(args(text) == null, "crates.conf declares args, so /crates prints its usage line")
        assertFalse("{multi}" in text, "crates.conf uses an argument it never receives")
    }

    @Test
    fun multiCrateMenuTakesTheMultiCrateId() {
        val text = menu("crates-multi")
        assertTrue(args(text) == "[\"multi\"]")
        assertTrue("{multi}" in text)
    }

    @Test
    fun previewMenuTakesTheCrate() {
        assertTrue(args(menu("crates-preview")) == "[\"crate\"]")
    }

    @Test
    fun menusDrawTheirBorderWithAMatrix() {
        // XaliMenu 0.4 replaced the menu-level `layout` and `legend` with `matrix { cells, map }`; it ignores the old keys, so a border drawn with them has no slot.
        for (name in listOf("crates", "crates-history", "crates-keys", "crates-multi", "crates-preview")) {
            val text = menu(name)
            assertFalse(Regex("(?m)^(layout|legend)\\b").containsMatchIn(text), "$name.conf has a menu-level layout or legend")
            assertTrue(Regex("(?m)^matrix\\s*\\{").containsMatchIn(text), "$name.conf has no matrix")
        }
    }
}
