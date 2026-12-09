package mc.xalitoria.crates.paper

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import com.xalitoria.util.config.DatabaseConfig
import com.xalitoria.util.message.SafeFiller
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mc.xalitoria.crates.paper.data.config.MainConfig
import mc.xalitoria.crates.paper.data.config.MessageConfig
import mc.xalitoria.crates.paper.data.db.DatabaseManager
import mc.xalitoria.crates.paper.data.db.repository.KeyRejection
import mc.xalitoria.crates.paper.data.db.repository.KeyUser
import mc.xalitoria.crates.paper.data.db.repository.PhysicalKeyRepository
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository
import mc.xalitoria.crates.paper.data.db.tables.KeyState
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.ItemProtectionConfig
import mc.xalitoria.crates.paper.data.model.ItemProtectionOverride
import mc.xalitoria.crates.paper.service.CarriedEntry
import mc.xalitoria.crates.paper.service.ItemProtectionRules
import mc.xalitoria.crates.paper.service.ProtectedItemKind
import mc.xalitoria.crates.paper.service.RecentDeath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.Locale
import java.util.UUID

class ItemProtectionTest {
    private val yaml = Yaml(configuration = YamlConfiguration(strictMode = false, encodeDefaults = true))
    private val filler = SafeFiller(Locale.US)

    @Test
    fun `per-crate overrides inherit null fields and override explicit booleans`() {
        val defaults = ItemProtectionConfig(invulnerable = true, noDespawn = false, voidRescue = true)
        val override = ItemProtectionOverride(invulnerable = null, noDespawn = true, voidRescue = false)

        val resolved = override.resolve(defaults)
        assertTrue(resolved.invulnerable)
        assertTrue(resolved.noDespawn)
        assertFalse(resolved.voidRescue)
        assertTrue(resolved.anyEnabled)

        assertFalse(ItemProtectionConfig.NONE.anyEnabled)
        assertEquals(defaults, ItemProtectionOverride().resolve(defaults))
    }

    @Test
    fun `effectiveProtection unions safeguards across container entries`() {
        val entries = [
            CarriedEntry(
                kind = ProtectedItemKind.KEY,
                crateId = "vote",
                amount = 1,
                serial = UUID.randomUUID(),
                protection = ItemProtectionConfig(invulnerable = true, noDespawn = false, voidRescue = false),
            ),
            CarriedEntry(
                kind = ProtectedItemKind.CRATE,
                crateId = "mythic",
                amount = 2,
                serial = null,
                protection = ItemProtectionConfig(invulnerable = false, noDespawn = true, voidRescue = true),
            ),
        ]

        val combined = ItemProtectionRules.effectiveProtection(entries)
        assertEquals(ItemProtectionConfig(invulnerable = true, noDespawn = true, voidRescue = true), combined)
        assertEquals(ItemProtectionConfig.NONE, ItemProtectionRules.effectiveProtection([]))
    }

    @Test
    fun `shouldCancelDamage blocks hazards when invulnerable while permitting void and kill`() {
        val prot = ItemProtectionConfig(invulnerable = true)
        assertTrue(ItemProtectionRules.shouldCancelDamage(prot, isVoid = false, isKill = false))
        assertFalse(ItemProtectionRules.shouldCancelDamage(prot, isVoid = true, isKill = false))
        assertFalse(ItemProtectionRules.shouldCancelDamage(prot, isVoid = false, isKill = true))
        assertFalse(ItemProtectionRules.shouldCancelDamage(ItemProtectionConfig(invulnerable = false, noDespawn = true, voidRescue = true), isVoid = false, isKill = false))
    }

    @Test
    fun `findLandingY selects lowest safe floor and avoids nether roof, lava, and tight gaps`() {
        // Nether-like column: solid bedrock floor at 0..4, lava at 5, solid netherrack floor at 30 with air at 31..32, solid bedrock roof at 127.
        val netherSolid = setOf(0, 1, 2, 3, 4, 30, 127)
        val netherHazard = setOf(5)
        assertEquals(
            31,
            ItemProtectionRules.findLandingY(
                minY = 0,
                maxY = 128,
                isSolid = { it in netherSolid },
                isHazardous = { it in netherHazard },
            ),
        )

        // 1-block gap at y=11 (floor 10, solid ceiling 12..20) is skipped in favor of open platform at y=20.
        val gapSolid = setOf(10) + (12..20).toSet()
        assertEquals(
            21,
            ItemProtectionRules.findLandingY(
                minY = 0,
                maxY = 64,
                isSolid = { it in gapSolid },
                isHazardous = { false },
            ),
        )

        // Empty End void column has no landing spot.
        assertNull(
            ItemProtectionRules.findLandingY(
                minY = 0,
                maxY = 256,
                isSolid = { false },
                isHazardous = { false },
            ),
        )
    }

    @Test
    fun `matchRecentDeath picks closest non-expired death in the same world within radius`() {
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()
        val old = UUID.randomUUID()
        val otherWorld = UUID.randomUUID()
        val now = 10_000L
        val deaths = [
            RecentDeath(alice, "world_the_end", 10.0, -5.0, 20.0, now - 200L),
            RecentDeath(bob, "world_the_end", 11.0, -5.0, 20.0, now - 100L),
            RecentDeath(old, "world_the_end", 11.1, -5.0, 20.0, now - 5_000L),
            RecentDeath(otherWorld, "world", 11.1, -5.0, 20.0, now - 50L),
        ]

        assertEquals(bob, ItemProtectionRules.matchRecentDeath(deaths, "world_the_end", 11.2, -5.0, 20.0, now))
        assertEquals(alice, ItemProtectionRules.matchRecentDeath(deaths, "world_the_end", 9.5, -5.0, 20.0, now))
        assertNull(ItemProtectionRules.matchRecentDeath(deaths, "world_the_end", 50.0, -5.0, 20.0, now))
        assertNull(ItemProtectionRules.matchRecentDeath(deaths, "world_nether", 11.0, -5.0, 20.0, now))
    }

    @Test
    fun `describe summarizes protection flags cleanly`() {
        assertEquals("off", ItemProtectionRules.describe(ItemProtectionConfig.NONE))
        assertEquals("invulnerable", ItemProtectionRules.describe(ItemProtectionConfig(invulnerable = true)))
        assertEquals(
            "invulnerable, no-despawn, void-rescue",
            ItemProtectionRules.describe(ItemProtectionConfig(invulnerable = true, noDespawn = true, voidRescue = true)),
        )
    }

    @Test
    fun `config and crate YAML round-trip protection defaults and overrides`() {
        val defaultMain = yaml.decodeFromString(MainConfig.serializer(), "debug: false\n")
        assertEquals(ItemProtectionConfig.NONE, defaultMain.keys.protection)
        assertEquals(ItemProtectionConfig.NONE, defaultMain.crates.protection)

        val customMain = yaml.decodeFromString(
            MainConfig.serializer(),
            """
            keys:
              protection:
                invulnerable: true
                no-despawn: true
                void-rescue: false
            crates:
              protection:
                invulnerable: true
                no-despawn: false
                void-rescue: true
            """.trimIndent(),
        )
        assertEquals(ItemProtectionConfig(invulnerable = true, noDespawn = true, voidRescue = false), customMain.keys.protection)
        assertEquals(ItemProtectionConfig(invulnerable = true, noDespawn = false, voidRescue = true), customMain.crates.protection)

        val customCrate = yaml.decodeFromString(
            CrateConfig.serializer(),
            """
            crate-protection:
              invulnerable: true
              void-rescue: true
            key:
              protection:
                invulnerable: false
                no-despawn: true
            """.trimIndent(),
        )
        assertEquals(ItemProtectionOverride(invulnerable = true, noDespawn = null, voidRescue = true), customCrate.crateProtection)
        assertEquals(ItemProtectionOverride(invulnerable = false, noDespawn = true, voidRescue = null), customCrate.key.protection)
        assertEquals(
            ItemProtectionConfig(invulnerable = false, noDespawn = true, voidRescue = false),
            customCrate.key.protection.resolve(customMain.keys.protection),
        )
        assertEquals(
            ItemProtectionConfig(invulnerable = true, noDespawn = false, voidRescue = true),
            customCrate.crateProtection.resolve(customMain.crates.protection),
        )
    }

    @Test
    fun `void rescue messages format counts, plurals, and crate names`() {
        val msg = MessageConfig()
        val oneKey = msg.keys.voidRescued(filler, 1, "&dStarter")
        val manyKeys = msg.keys.voidRescued(filler, 3, "&dStarter")
        val oneCrate = msg.crate.voidRescued(filler, 1, "&bMythic")
        val manyCrates = msg.crate.voidRescued(filler, 2, "&bMythic")

        assertTrue("1x" in oneKey && " key " in oneKey && "&dStarter" in oneKey, oneKey)
        assertTrue("3x" in manyKeys && " keys " in manyKeys, manyKeys)
        assertTrue("1x" in oneCrate && " crate " in oneCrate && "&bMythic" in oneCrate, oneCrate)
        assertTrue("2x" in manyCrates && " crates " in manyCrates, manyCrates)
    }

    @Test
    fun `rescueToVirtual atomically converts an active key once and falls back to issuer`(@TempDir dir: Path) = runBlocking<Unit> {
        val hikari = HikariConfig().apply {
            jdbcUrl = "jdbc:sqlite:${dir.resolve("rescue.db")}"
            driverClassName = "org.sqlite.JDBC"
            maximumPoolSize = 1
        }
        DatabaseManager.attach(HikariDataSource(hikari), DatabaseConfig(tablePrefix = "testprot_"))
        try {
            val steve = KeyUser(UUID.randomUUID(), "Steve")
            val alex = KeyUser(UUID.randomUUID(), "Alex")
            val [heldByAlex, unowned, revoked, used] = PhysicalKeyRepository.issue("starter", steve, "test", 4)
            assertTrue(PhysicalKeyRepository.revoke(revoked, "Admin"))
            PhysicalKeyRepository.spend([used], "starter", steve)

            // Concurrent rescues of a key Alex dropped: exactly one succeeds and credits Alex (not Steve).
            val race = (1..20).map { async(Dispatchers.Default) { PhysicalKeyRepository.rescueToVirtual(heldByAlex, "starter", alex.id) } }.awaitAll()
            assertEquals(1, race.count { it == alex.id })
            assertEquals(19, race.count { it == null })
            assertEquals(1, VirtualBalanceRepository.get(alex.id, "starter").keys)
            assertEquals(0, VirtualBalanceRepository.get(steve.id, "starter").keys)
            assertEquals(KeyState.CONVERTED, PhysicalKeyRepository.find(heldByAlex)!!.state)

            // A copy of the rescued key cannot be spent afterwards.
            val copyAttempt = PhysicalKeyRepository.spend([heldByAlex], "starter", steve)
            assertTrue(copyAttempt.spent.isEmpty())
            assertEquals(KeyRejection.USED, copyAttempt.rejected.single().reason)

            // Unowned key (holder == null) falls back to original issuer recipient (Steve).
            assertEquals(steve.id, PhysicalKeyRepository.rescueToVirtual(unowned, "starter", null))
            assertEquals(1, VirtualBalanceRepository.get(steve.id, "starter").keys)

            // Forged, wrong-crate, revoked, and already-used serials credit nothing.
            assertNull(PhysicalKeyRepository.rescueToVirtual(UUID.randomUUID(), "starter", alex.id))
            assertNull(PhysicalKeyRepository.rescueToVirtual(revoked, "starter", alex.id))
            assertNull(PhysicalKeyRepository.rescueToVirtual(used, "starter", alex.id))
            val wrongCrate = PhysicalKeyRepository.issue("legendary", steve, "test", 1).single()
            assertNull(PhysicalKeyRepository.rescueToVirtual(wrongCrate, "starter", alex.id))
            assertEquals(KeyState.ACTIVE, PhysicalKeyRepository.find(wrongCrate)!!.state)
            assertEquals(1, VirtualBalanceRepository.get(alex.id, "starter").keys)
        } finally {
            DatabaseManager.close()
        }
    }
}
