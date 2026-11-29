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
}
