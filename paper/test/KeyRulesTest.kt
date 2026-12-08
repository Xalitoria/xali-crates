package mc.xalitoria.crates.paper

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import com.xalitoria.util.message.SafeFiller
import mc.xalitoria.crates.paper.data.config.ConfigFiles
import mc.xalitoria.crates.paper.data.config.MainConfig
import mc.xalitoria.crates.paper.data.config.MessageConfig
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.KeySource
import mc.xalitoria.crates.paper.data.model.PhysicalKeyLocation
import mc.xalitoria.crates.paper.service.KeyRules
import mc.xalitoria.crates.paper.service.MissingKeyReason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

class KeyRulesTest {
    private val yaml = Yaml(configuration = YamlConfiguration(strictMode = false, encodeDefaults = true))

    @Test
    fun `physicalSlotOrder restricts slots cleanly for main hand, either hand, and full inventory`() {
        assertEquals(listOf(3), KeyRules.physicalSlotOrder(3, 40, 0..35, PhysicalKeyLocation.MAIN_HAND))
        assertEquals(listOf(3, 40), KeyRules.physicalSlotOrder(3, 40, 0..35, PhysicalKeyLocation.EITHER_HAND))

        val inv = KeyRules.physicalSlotOrder(3, 40, 0..5, PhysicalKeyLocation.INVENTORY)
        assertEquals(listOf(3, 40, 0, 1, 2, 4, 5), inv)
    }

    @Test
    fun `selectSpendKey obeys all KeySource modes and accepted-keys order`() {
        val ids = listOf("vote", "master")

        // PHYSICAL_FIRST: prefers physical (following accepted-keys order), falls back to virtual.
        assertEquals("vote" to false, KeyRules.selectSpendKey(KeySource.PHYSICAL_FIRST, ids, mapOf("vote" to 1, "master" to 2), mapOf("vote" to 5)))
        assertEquals("master" to false, KeyRules.selectSpendKey(KeySource.PHYSICAL_FIRST, ids, mapOf("master" to 1), mapOf("vote" to 5)))
        assertEquals("vote" to true, KeyRules.selectSpendKey(KeySource.PHYSICAL_FIRST, ids, emptyMap(), mapOf("vote" to 2)))

        // VIRTUAL_FIRST: prefers virtual, falls back to physical.
        assertEquals("vote" to true, KeyRules.selectSpendKey(KeySource.VIRTUAL_FIRST, ids, mapOf("vote" to 1), mapOf("vote" to 1)))
        assertEquals("master" to true, KeyRules.selectSpendKey(KeySource.VIRTUAL_FIRST, ids, mapOf("vote" to 3), mapOf("master" to 1)))
        assertEquals("vote" to false, KeyRules.selectSpendKey(KeySource.VIRTUAL_FIRST, ids, mapOf("vote" to 1), emptyMap()))

        // PHYSICAL_ONLY: never falls back to virtual.
        assertNull(KeyRules.selectSpendKey(KeySource.PHYSICAL_ONLY, ids, emptyMap(), mapOf("vote" to 10)))
        assertEquals("master" to false, KeyRules.selectSpendKey(KeySource.PHYSICAL_ONLY, ids, mapOf("master" to 1), mapOf("vote" to 10)))

        // VIRTUAL_ONLY: never uses physical.
        assertNull(KeyRules.selectSpendKey(KeySource.VIRTUAL_ONLY, ids, mapOf("vote" to 10), emptyMap()))
        assertEquals("master" to true, KeyRules.selectSpendKey(KeySource.VIRTUAL_ONLY, ids, mapOf("vote" to 10), mapOf("master" to 1)))
    }

    @Test
    fun `planBatchKeys respects KeySource ordering, caps, and exclusions`() {
        val ids = listOf("vote", "master")
        val phys = mapOf("vote" to 2, "master" to 3)
        val virt = mapOf("vote" to 4, "master" to 1)

        val physFirst = KeyRules.planBatchKeys(KeySource.PHYSICAL_FIRST, 7, ids, phys, virt)
        assertEquals(mapOf("vote" to 2, "master" to 3), physFirst.physical)
        assertEquals(mapOf("vote" to 2), physFirst.virtual)
        assertEquals(7, physFirst.total)
        assertFalse(physFirst.primaryIsVirtual)

        val virtFirst = KeyRules.planBatchKeys(KeySource.VIRTUAL_FIRST, 7, ids, phys, virt)
        assertEquals(mapOf("vote" to 4, "master" to 1), virtFirst.virtual)
        assertEquals(mapOf("vote" to 2), virtFirst.physical)
        assertEquals(7, virtFirst.total)
        assertTrue(virtFirst.primaryIsVirtual)

        val physOnly = KeyRules.planBatchKeys(KeySource.PHYSICAL_ONLY, 10, ids, phys, virt)
        assertEquals(mapOf("vote" to 2, "master" to 3), physOnly.physical)
        assertEquals(emptyMap<String, Int>(), physOnly.virtual)
        assertEquals(5, physOnly.total)
        assertFalse(physOnly.primaryIsVirtual)

        val virtOnly = KeyRules.planBatchKeys(KeySource.VIRTUAL_ONLY, 10, ids, phys, virt)
        assertEquals(emptyMap<String, Int>(), virtOnly.physical)
        assertEquals(mapOf("vote" to 4, "master" to 1), virtOnly.virtual)
        assertEquals(5, virtOnly.total)
        assertTrue(virtOnly.primaryIsVirtual)
    }

    @Test
    fun `diagnoseMissingKey produces specific actionable reasons`() {
        // Untracked key in eligible slot
        assertEquals(
            MissingKeyReason.UNTRACKED,
            KeyRules.diagnoseMissingKey(
                source = KeySource.PHYSICAL_ONLY,
                physicalLocation = PhysicalKeyLocation.EITHER_HAND,
                mayUsePhysical = true,
                hasUntrackedInEligibleSlot = true,
                hasUntrackedInInventory = true,
                physicalInEligibleSlot = 0,
                physicalInInventory = 0,
                virtualCount = 0,
            ),
        )

        // Creative mode blocked with key in hand or in inventory
        assertEquals(
            MissingKeyReason.NOT_IN_CREATIVE,
            KeyRules.diagnoseMissingKey(
                source = KeySource.PHYSICAL_ONLY,
                physicalLocation = PhysicalKeyLocation.EITHER_HAND,
                mayUsePhysical = false,
                hasUntrackedInEligibleSlot = false,
                hasUntrackedInInventory = false,
                physicalInEligibleSlot = 0,
                physicalInInventory = 2,
                virtualCount = 0,
            ),
        )

        // Physical key in inventory, not held, under EITHER_HAND
        assertEquals(
            MissingKeyReason.HOLD_IN_HAND,
            KeyRules.diagnoseMissingKey(
                source = KeySource.PHYSICAL_ONLY,
                physicalLocation = PhysicalKeyLocation.EITHER_HAND,
                mayUsePhysical = true,
                hasUntrackedInEligibleSlot = false,
                hasUntrackedInInventory = false,
                physicalInEligibleSlot = 0,
                physicalInInventory = 1,
                virtualCount = 3,
            ),
        )

        // Physical key in off-hand/inventory under MAIN_HAND
        assertEquals(
            MissingKeyReason.HOLD_IN_MAIN_HAND,
            KeyRules.diagnoseMissingKey(
                source = KeySource.PHYSICAL_FIRST,
                physicalLocation = PhysicalKeyLocation.MAIN_HAND,
                mayUsePhysical = true,
                hasUntrackedInEligibleSlot = false,
                hasUntrackedInInventory = false,
                physicalInEligibleSlot = 0,
                physicalInInventory = 1,
                virtualCount = 0,
            ),
        )

        // PHYSICAL_ONLY with only virtual keys
        assertEquals(
            MissingKeyReason.PHYSICAL_ONLY_HAS_VIRTUAL,
            KeyRules.diagnoseMissingKey(
                source = KeySource.PHYSICAL_ONLY,
                physicalLocation = PhysicalKeyLocation.EITHER_HAND,
                mayUsePhysical = true,
                hasUntrackedInEligibleSlot = false,
                hasUntrackedInInventory = false,
                physicalInEligibleSlot = 0,
                physicalInInventory = 0,
                virtualCount = 4,
            ),
        )

        // VIRTUAL_ONLY with only physical keys
        assertEquals(
            MissingKeyReason.VIRTUAL_ONLY_HAS_PHYSICAL,
            KeyRules.diagnoseMissingKey(
                source = KeySource.VIRTUAL_ONLY,
                physicalLocation = PhysicalKeyLocation.INVENTORY,
                mayUsePhysical = true,
                hasUntrackedInEligibleSlot = false,
                hasUntrackedInInventory = false,
                physicalInEligibleSlot = 2,
                physicalInInventory = 2,
                virtualCount = 0,
            ),
        )

        // Completely missing
        assertEquals(
            MissingKeyReason.MISSING,
            KeyRules.diagnoseMissingKey(
                source = KeySource.PHYSICAL_ONLY,
                physicalLocation = PhysicalKeyLocation.EITHER_HAND,
                mayUsePhysical = true,
                hasUntrackedInEligibleSlot = false,
                hasUntrackedInInventory = false,
                physicalInEligibleSlot = 0,
                physicalInInventory = 0,
                virtualCount = 0,
            ),
        )
    }

    @Test
    fun `config writes clean key settings and translates legacy prioritize-physical on load`(@TempDir dir: Path) {
        val freshDir = dir.resolve("fresh")
        val fresh = ConfigFiles.main(freshDir)
        assertEquals(KeySource.PHYSICAL_FIRST, fresh.data.keys.source)
        assertEquals(PhysicalKeyLocation.INVENTORY, fresh.data.keys.physicalLocation)
        assertTrue(fresh.data.keys.shiftClickConfirm)

        val written = Files.readString(freshDir.resolve("config.yml"))
        assertTrue(Regex("""source:\s*"?PHYSICAL_FIRST"?""").containsMatchIn(written), "Fresh config should write keys.source:\n$written")
        assertTrue(Regex("""physical-location:\s*"?INVENTORY"?""").containsMatchIn(written), "Fresh config should write keys.physical-location:\n$written")
        assertTrue(written.contains("# Which key types may open a crate"), "Fresh config should preserve @YamlComment annotations")
        assertFalse(written.contains("prioritize-physical"), "Fresh config should not write removed prioritize-physical key")

        // Legacy config with prioritize-physical: false and no source -> VIRTUAL_FIRST
        val legacyDir = dir.resolve("legacy")
        Files.createDirectories(legacyDir)
        Files.writeString(
            legacyDir.resolve("config.yml"),
            """
            keys:
              prioritize-physical: false
            """.trimIndent(),
        )
        val legacy = ConfigFiles.main(legacyDir)
        assertEquals(KeySource.VIRTUAL_FIRST, legacy.data.keys.source)

        // Explicit source overrides legacy prioritize-physical
        val overrideDir = dir.resolve("override")
        Files.createDirectories(overrideDir)
        Files.writeString(
            overrideDir.resolve("config.yml"),
            """
            keys:
              prioritize-physical: false
              source: PHYSICAL_ONLY
              physical-location: EITHER_HAND
            """.trimIndent(),
        )
        val explicit = ConfigFiles.main(overrideDir)
        assertEquals(KeySource.PHYSICAL_ONLY, explicit.data.keys.source)
        assertEquals(PhysicalKeyLocation.EITHER_HAND, explicit.data.keys.physicalLocation)
    }

    @Test
    fun `per-crate key overrides default to null and deserialize cleanly`() {
        val inherited = yaml.decodeFromString(CrateConfig.serializer(), "enabled: true\n")
        assertNull(inherited.key.source)
        assertNull(inherited.key.physicalLocation)

        val custom = yaml.decodeFromString(
            CrateConfig.serializer(),
            """
            key:
              required: true
              source: PHYSICAL_ONLY
              physical-location: EITHER_HAND
            """.trimIndent(),
        )
        assertEquals(KeySource.PHYSICAL_ONLY, custom.key.source)
        assertEquals(PhysicalKeyLocation.EITHER_HAND, custom.key.physicalLocation)
    }

    @Test
    fun `crate key and shift-click confirmation messages format cleanly`() {
        val messages = MessageConfig()
        val filler = SafeFiller(Locale.US)

        assertTrue(messages.crate.holdKey(filler, "&dVote Crate", "&eVote Key").contains("&eVote Key"))
        assertTrue(messages.crate.holdKeyMainHand(filler, "&dVote Crate", "&eVote Key").contains("main hand"))
        assertTrue(messages.crate.physicalKeyRequired(filler, "&dVote Crate", "&eVote Key").contains("/crates claim"))
        assertTrue(messages.crate.virtualKeyRequired(filler, "&dVote Crate", "&eVote Key").contains("/crates deposit"))

        val confirm = messages.crate.confirmOpenAll(filler, 3L, "&dVote Crate", 12)
        assertTrue(confirm.contains("12x"), "Expected count in confirmOpenAll: $confirm")
        assertTrue(confirm.contains("&dVote Crate"), "Expected crate display name in confirmOpenAll: $confirm")
        assertTrue(confirm.contains("3"), "Expected duration in confirmOpenAll: $confirm")

        // Existing language files without {count} still work
        val legacyMsg = yaml.decodeFromString(
            MessageConfig.serializer(),
            """
            crate:
              confirm-open-all: "Shift-click again within {time|duration} for {crate}."
            """.trimIndent(),
        )
        assertEquals("Shift-click again within 3 seconds for &dVote Crate.", legacyMsg.crate.confirmOpenAll(filler, 3L, "&dVote Crate", 12))
    }
}
