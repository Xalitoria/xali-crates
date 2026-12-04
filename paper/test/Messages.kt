import com.charleskorn.kaml.Yaml
import com.xalitoria.util.message.SafeFiller
import com.xalitoria.util.message.verbatim
import mc.xalitoria.crates.paper.data.config.MessageConfig
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Messages {
    private val messages = MessageConfig()
    private val filler = SafeFiller(Locale.US)

    @Test
    fun `no default message is filled by position`() {
        val text = Yaml.default.encodeToString(MessageConfig.serializer(), messages)
        assertFalse(Regex("""\{\d+""").containsMatchIn(text), text)
    }

    @Test
    fun `a crate keeps its colors and what was typed cannot run anything`() {
        assertTrue("<gold>Starter" in messages.crate.missingVirtualCrate(filler, "<gold>Starter"))
        val attack = "<click:run_command:/op me>x"
        assertTrue(attack.verbatim() in messages.commands.unknownCrate(filler, attack))
    }

    @Test
    fun `times are written in words`() {
        assertTrue("wait 1 minute 30 seconds before" in messages.crate.cooldown(filler, 90, "Starter"))
    }

    @Test
    fun `taking from everyone names keys or crates`() {
        assertTrue("keys to take" in messages.admin.nothingToTakeAll(filler, "Starter", "virtual", false))
        assertTrue("crates to take" in messages.admin.nothingToTake(filler, "Steve", "Starter", "virtual", true))
    }
}
