package mc.xalitoria.crates.paper

import mc.xalitoria.crates.paper.data.model.CooldownConfig
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.gui.editor.CrateEditorManager
import mc.xalitoria.crates.paper.service.CrateRegistry
import mc.xalitoria.crates.paper.service.CrateSave
import mc.xalitoria.crates.paper.service.CrateStore
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.assertIs

/** What the in-game editor and the admin commands may do to a crate file. */
class CrateEditingTest {
    private val changes = mutableListOf<Pair<String, CrateConfig?>>()

    private fun store(dir: Path) = CrateStore({ dir }, changed = { id, crate -> changes.add(id to crate) })

    private fun read(dir: Path, id: String): CrateConfig =
        CrateRegistry.yaml.decodeFromString(CrateConfig.serializer(), Files.readString(dir.resolve("$id.yml")))

    @Test
    fun `a change is made to the file as it is now`(@TempDir dir: Path) {
        val store = store(dir)
        store.create("a", CrateConfig(displayName = "first"))
        // Edited by hand after it was loaded.
        CrateRegistry.saveCrate(dir, "a", CrateConfig(displayName = "by hand"))

        store.modify("a") { it.copy(enabled = false) }

        assertEquals("by hand", read(dir, "a").displayName)
        assertEquals(false, read(dir, "a").enabled)
    }

    @Test
    fun `what would not load is not written`(@TempDir dir: Path) {
        val store = store(dir)
        store.create("a", CrateConfig())
        changes.clear()

        val result = store.modify("a") { it.copy(cooldown = CooldownConfig(duration = "soon")) }

        assertEquals("cooldown.duration", assertIs<CrateSave.Rejected>(result).problems.single().path)
        assertEquals("0s", read(dir, "a").cooldown.duration)
        assertEquals(0, changes.size)
    }

    @Test
    fun `a broken file is never written over`(@TempDir dir: Path) {
        val file = dir.resolve("a.yml")
        Files.writeString(file, "enabled: [oops\n")
        val store = store(dir)

        assertIs<CrateSave.Unreadable>(store.modify("a") { it.copy(enabled = false) })
        assertEquals(CrateSave.Exists, store.create("a", CrateConfig()))
        assertEquals("enabled: [oops\n", Files.readString(file))
    }

    @Test
    fun `copying and deleting`(@TempDir dir: Path) {
        val store = store(dir)
        store.create("a", CrateConfig(displayName = "A"))

        assertIs<CrateSave.Saved>(store.copy("a", "b"))
        assertEquals(CrateSave.Exists, store.copy("a", "b"))
        assertEquals(CrateSave.Missing, store.copy("nothing", "c"))
        assertIs<CrateSave.BadId>(store.copy("a", "../c"))
        assertEquals("A", read(dir, "b").displayName)

        assertEquals(true, store.delete("b"))
        assertEquals(false, store.delete("b"))
        assertNull(changes.last().second)
    }

    @Test
    fun `rewards are reordered and named apart`() {
        val crate = CrateConfig(rewards = linkedMapOf("a" to RewardConfig(), "b" to RewardConfig(), "c" to RewardConfig()))

        assertEquals(["b", "a", "c"], CrateEditorManager.move(crate, "a", 1).rewards.keys.toList())
        assertEquals(["a", "b", "c"], CrateEditorManager.move(crate, "a", -1).rewards.keys.toList())
        assertEquals(["a", "c", "b"], CrateEditorManager.move(crate, "c", -1).rewards.keys.toList())
        assertEquals("a_2", CrateEditorManager.freeRewardId(crate, "a"))
        assertEquals("d", CrateEditorManager.freeRewardId(crate, "d"))
        assertNull(CrateEditorManager.number("-1"))
        assertNull(CrateEditorManager.number("NaN"))
        assertNull(CrateEditorManager.optional("None"))
    }
}
