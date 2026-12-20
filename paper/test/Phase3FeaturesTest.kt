package mc.xalitoria.crates.paper

import com.xalitoria.util.config.DatabaseConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mc.xalitoria.crates.paper.data.db.DatabaseManager
import mc.xalitoria.crates.paper.data.db.repository.PendingRewardRepository
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRepository
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository
import mc.xalitoria.crates.paper.data.model.ConfigProblem
import mc.xalitoria.crates.paper.data.model.CrateActionConfig
import mc.xalitoria.crates.paper.data.model.CrateActionType
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.KeyConfig
import mc.xalitoria.crates.paper.data.model.ObtainMethod
import mc.xalitoria.crates.paper.data.model.OpenEffectsConfig
import mc.xalitoria.crates.paper.data.model.OpeningConfig
import mc.xalitoria.crates.paper.data.model.RerollConfig
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.data.model.Validation
import mc.xalitoria.crates.paper.editor.EditorGuard
import mc.xalitoria.crates.paper.migrate.CrazyCratesMigrator
import mc.xalitoria.crates.paper.migrate.ExcellentCratesMigrator
import mc.xalitoria.crates.paper.service.CrateRegistry
import mc.xalitoria.crates.paper.service.ItemFactory
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.UUID

class Phase3FeaturesTest {
    @Test
    fun `reroll cost scaling exponential and linear`() {
        val exp = RerollConfig(enabled = true, maxRerolls = 4, cost = 100.0, costScale = 2.0, costStep = 0.0)
        assertEquals(100.0, exp.costForAttempt(0), 1e-6)
        assertEquals(200.0, exp.costForAttempt(1), 1e-6)
        assertEquals(400.0, exp.costForAttempt(2), 1e-6)
        assertEquals(800.0, exp.costForAttempt(3), 1e-6)

        val linear = RerollConfig(enabled = true, maxRerolls = 3, cost = 50.0, costScale = 1.0, costStep = 25.0)
        assertEquals(50.0, linear.costForAttempt(0), 1e-6)
        assertEquals(75.0, linear.costForAttempt(1), 1e-6)
        assertEquals(100.0, linear.costForAttempt(2), 1e-6)

        val combined = RerollConfig(enabled = true, maxRerolls = 3, cost = 100.0, costScale = 1.5, costStep = 50.0)
        assertEquals(100.0, combined.costForAttempt(0), 1e-6)
        assertEquals(200.0, combined.costForAttempt(1), 1e-6)
        assertEquals(325.0, combined.costForAttempt(2), 1e-6)

        val free = RerollConfig(enabled = true, maxRerolls = 2, cost = 0.0, costScale = 2.0)
        assertEquals(0.0, free.costForAttempt(0), 1e-6)
        assertEquals(0.0, free.costForAttempt(1), 1e-6)
    }

    @Test
    fun `validation recognizes new animations reroll and accepted keys`() {
        for (anim in ["slot-machine", "match", "choose"]) {
            assertTrue(anim in Validation.BUILTIN_ANIMATIONS, "$anim should be built-in")
            val crate = CrateConfig(
                opening = OpeningConfig(animation = anim),
                reroll = RerollConfig(enabled = true, maxRerolls = 3, cost = 50.0, costScale = 1.5),
                key = KeyConfig(required = true, acceptedKeys = ["master"]),
                rewards = mapOf("a" to RewardConfig(weight = 10.0, commands = ["say hi"])),
            )
            val problems = Validation.validateCrate("legendary", crate, knownCrates = setOf("legendary", "master"))
            assertTrue(problems.none { it.severity == ConfigProblem.Severity.ERROR }, "Unexpected errors for $anim: $problems")
            assertTrue(problems.isEmpty(), "Unexpected warnings for $anim: $problems")
        }

        val bad = CrateConfig(
            reroll = RerollConfig(enabled = true, maxRerolls = 0, cost = -10.0, costScale = -1.0, costStep = -5.0),
            key = KeyConfig(required = true, acceptedKeys = ["legendary", "missing_key"]),
            rewards = mapOf("a" to RewardConfig(weight = 10.0, commands = ["say hi"])),
        )
        val problems = Validation.validateCrate("legendary", bad, knownCrates = setOf("legendary", "master"))
        assertTrue(problems.any { it.path == "reroll.max-rerolls" && it.severity == ConfigProblem.Severity.ERROR })
        assertTrue(problems.any { it.path == "reroll.cost" && it.severity == ConfigProblem.Severity.ERROR })
        assertTrue(problems.any { it.path == "reroll.cost-scale" && it.severity == ConfigProblem.Severity.ERROR })
        assertTrue(problems.any { it.path == "reroll.cost-step" && it.severity == ConfigProblem.Severity.ERROR })
        assertTrue(problems.any { it.path == "key.accepted-keys[0]" && it.severity == ConfigProblem.Severity.WARNING })
        assertTrue(problems.any { it.path == "key.accepted-keys[1]" && it.severity == ConfigProblem.Severity.WARNING })
    }

    @Test
    fun `CrazyCrates migrator imports crates locations and virtual keys`(@TempDir dir: Path) = runBlocking<Unit> {
        val source = dir.resolve("CrazyCrates")
        val target = dir.resolve("XaliCrates")
        Files.createDirectories(source.resolve("crates"))
        Files.writeString(
            source.resolve("crates/Casino.yml"),
            """
            Crate:
              CrateType: Casino
              CrateName: '&6&lCasino Crate'
              Item: CHEST
              Hologram:
                Toggle: true
                Height: 1.8
                Message:
                  - '&6Casino'
                  - '&7Right-click to spin!'
              PhysicalKey:
                Name: '&eCasino Key'
                Item: TRIPWIRE_HOOK
                Glowing: true
                Lore:
                  - '&7Use at spawn'
              Prizes:
                '1':
                  DisplayName: '&bDiamond Sword'
                  DisplayItem: DIAMOND_SWORD
                  DisplayAmount: 1
                  Weight: 25
                  Max-Pulls: 2
                  Glowing: true
                  Items:
                    - 'Item:DIAMOND_SWORD, Amount:1, Name:&bBlade, sharpness:5, unbreakable:true'
                  BlackListed-Permissions:
                    - 'kit.blade'
                  Alternative-Prize:
                    Toggle: true
                    Commands:
                      - 'eco give %Player% 500'
                '2':
                  DisplayName: '&aCash'
                  DisplayItem: EMERALD
                  Weight: 75
                  Commands:
                    - 'eco give %player% 100'
            """.trimIndent(),
        )
        Files.writeString(
            source.resolve("crates/GoCrate.yml"),
            """
            Crate:
              CrateType: CrateOnTheGo
              CrateName: '&aOnTheGo'
              Item: ENDER_CHEST
              Prizes:
                gold:
                  DisplayName: '&6Gold'
                  DisplayItem: GOLD_INGOT
                  Chance: 50
                  Commands:
                    - 'give %player% gold_ingot 5'
            """.trimIndent(),
        )
        Files.writeString(
            source.resolve("locations.yml"),
            """
            Locations:
              '1':
                Crate: Casino
                World: world
                X: 12
                Y: 64
                Z: -8
            """.trimIndent(),
        )
        val playerUuid = UUID.randomUUID()
        Files.writeString(
            source.resolve("data.yml"),
            """
            Players:
              $playerUuid:
                Name: Steve
                Casino: 4
            """.trimIndent(),
        )

        val hikari = HikariConfig().apply {
            jdbcUrl = "jdbc:sqlite:${dir.resolve("ccmig.db")}"
            driverClassName = "org.sqlite.JDBC"
            maximumPoolSize = 1
        }
        DatabaseManager.attach(HikariDataSource(hikari), DatabaseConfig(tablePrefix = "ccmig_"))
        try {
            val report = CrazyCratesMigrator.migrate(source, target, dryRun = false, overwrite = true, skipData = false)
            assertEquals(2, report.cratesMigrated)
            assertEquals(1, report.placedCratesMigrated)
            assertEquals(1, report.playersMigrated)

            val loaded = CrateRegistry.loadAll(target)
            val casino = loaded.crates["casino"]
            assertNotNull(casino)
            assertEquals("slot-machine", casino!!.opening.animation)
            assertEquals(ObtainMethod.STATIC, casino.obtain)
            assertEquals("&6&lCasino Crate", casino.displayName)
            assertEquals(2, casino.rewards["1"]!!.maxWins)
            assertEquals("1_fallback", casino.rewards["1"]!!.fallback?.reward)
            assertEquals("kit.blade", casino.rewards["1"]!!.fallback?.permission)
            assertTrue(casino.rewards["1_fallback"]!!.fallbackOnly)
            assertEquals(5, casino.rewards["1"]!!.items.first().enchantments["sharpness"])
            assertTrue(casino.rewards["1"]!!.items.first().unbreakable)

            val gocrate = loaded.crates["gocrate"]
            assertNotNull(gocrate)
            assertEquals(ObtainMethod.DYNAMIC, gocrate!!.obtain)
            assertEquals("instant", gocrate.opening.animation)

            val placed = PlacedCrateRepository.all()
            assertEquals(1, placed.size)
            assertEquals("casino", placed.first().crateId)
            assertEquals(12, placed.first().x)

            val bal = VirtualBalanceRepository.of(playerUuid)
            assertEquals(4, bal["casino"]?.keys)
        } finally {
            DatabaseManager.close()
        }
    }

    @Test
    fun `ExcellentCrates migrator imports keys shared keys tiers and locations`(@TempDir dir: Path) = runBlocking<Unit> {
        val source = dir.resolve("ExcellentCrates")
        val target = dir.resolve("XaliCrates")
        Files.createDirectories(source.resolve("crates"))
        Files.createDirectories(source.resolve("keys"))

        Files.writeString(
            source.resolve("keys/master.yml"),
            """
            Name: '&6Master Key'
            Virtual: false
            Item:
              Material: NETHER_STAR
              Name: '&6&lMaster Key'
              Glowing: true
            """.trimIndent(),
        )
        Files.writeString(
            source.resolve("keys/mythic.yml"),
            """
            Name: '&dMythic Key'
            Virtual: false
            Item:
              Material: TRIPWIRE_HOOK
              Name: '&dMythic Key'
              Glowing: true
            """.trimIndent(),
        )
        Files.writeString(
            source.resolve("rarities.yml"),
            """
            Rarities:
              epic:
                Name: '&5&lEPIC'
            """.trimIndent(),
        )
        Files.writeString(
            source.resolve("crates/mythic.yml"),
            """
            Name: '&d&lMythic Crate'
            Permission_Required: true
            Open_Cooldown: 120
            Open_Cost:
              vault: 250.0
            Animation:
              ID: csgo
            Key:
              Required: true
              Ids:
                - mythic
                - master
            Block:
              Locations:
                - '10,65,-20,0,0,world'
              Hologram:
                Enabled: true
                Y_Offset: 0.5
                Text:
                  - '&dMythic Crate'
              Effect:
                Model: HELIX
                Particle:
                  Name: FLAME
            Rewards:
              List:
                sword:
                  Name: '&5Epic Sword'
                  Weight: 15.0
                  Rarity: epic
                  Broadcast: true
                  Preview:
                    Material: NETHERITE_SWORD
                    Name: '&5Epic Sword'
                    Enchants:
                      sharpness: 5
                  Commands:
                    - 'give %player_name% netherite_sword 1'
                  Limits:
                    Player:
                      Amount: 1
                    Global:
                      Amount: 10
            """.trimIndent(),
        )

        val hikari = HikariConfig().apply {
            jdbcUrl = "jdbc:sqlite:${dir.resolve("ecmig.db")}"
            driverClassName = "org.sqlite.JDBC"
            maximumPoolSize = 1
        }
        DatabaseManager.attach(HikariDataSource(hikari), DatabaseConfig(tablePrefix = "ecmig_"))
        try {
            val report = ExcellentCratesMigrator.migrate(source, target, dryRun = false, overwrite = true, skipData = false)
            // mythic crate + master shared key-holder crate
            assertEquals(2, report.cratesMigrated)
            assertEquals(1, report.placedCratesMigrated)

            val loaded = CrateRegistry.loadAll(target)
            val mythic = loaded.crates["mythic"]
            assertNotNull(mythic)
            assertEquals("xalicrates.open.mythic", mythic!!.permission)
            assertEquals("120s", mythic.cooldown.duration)
            assertEquals(250.0, mythic.cost.amount, 1e-6)
            assertEquals(["master"], mythic.key.acceptedKeys)
            assertEquals("epic", mythic.rewards["sword"]!!.rarity)
            assertEquals(1, mythic.rewards["sword"]!!.maxWins)
            assertEquals(10, mythic.rewards["sword"]!!.globalMaxWins)
            assertEquals(["give %player% netherite_sword 1"], mythic.rewards["sword"]!!.commands)
            assertEquals("&5&lEPIC", mythic.tiers["epic"]?.displayName)

            val master = loaded.crates["master"]
            assertNotNull(master)
            assertFalse(master!!.enabled)
            assertEquals("nether_star", master.key.item.material)

            val placed = PlacedCrateRepository.all()
            assertEquals(1, placed.size)
            assertEquals("mythic", placed.first().crateId)
            assertEquals("world", placed.first().world)
            assertEquals(10, placed.first().x)
        } finally {
            DatabaseManager.close()
        }
    }

    @Test
    fun `exploit hardening covers decode limit editor audit and concurrent pending take all`(@TempDir dir: Path) = runBlocking<Unit> {
        // 1. Oversized item.data Base64 blob (> 64 KiB) is rejected before deserialization.
        val oversized = Base64.getEncoder().encodeToString(ByteArray(70_000) { 0x41 })
        assertNull(ItemFactory.decodeItem(oversized))

        // 2. EditorGuard.privilegedCommands flags console commands and opaque item.data blobs for admin review.
        val crate = CrateConfig(
            crateItem = CrateItem(material = "chest", data = "AAAA"),
            effects = OpenEffectsConfig(actions = [CrateActionConfig(CrateActionType.COMMAND, "eco give %player% 100")]),
            rewards = mapOf(
                "r1" to RewardConfig(
                    displayItem = CrateItem(material = "diamond", data = "BBBB"),
                    items = [CrateItem(material = "emerald", data = "CCCC")],
                ),
            ),
        )
        val flagged = EditorGuard.privilegedCommands(crate)
        assertTrue(flagged.any { "crate-item.data" in it }, "Expected crate-item.data to be flagged: $flagged")
        assertTrue(flagged.any { "open-effect" in it && "eco give %player% 100" in it }, "Expected COMMAND to be flagged: $flagged")
        assertTrue(flagged.any { "reward/r1.display-item.data" in it }, "Expected display-item.data to be flagged: $flagged")
        assertTrue(flagged.any { "reward/r1.items[0].data" in it }, "Expected items[0].data to be flagged: $flagged")

        // 3. Concurrent PendingRewardRepository.takeAll never double-delivers any pending row.
        val hikari = HikariConfig().apply {
            jdbcUrl = "jdbc:sqlite:${dir.resolve("pending_race.db")}"
            driverClassName = "org.sqlite.JDBC"
            maximumPoolSize = 1
        }
        DatabaseManager.attach(HikariDataSource(hikari), DatabaseConfig(tablePrefix = "prace_"))
        try {
            val player = UUID.randomUUID()
            PendingRewardRepository.queue(player, "starter", List(20) { "r$it" })
            val results = (1..8).map {
                async(Dispatchers.IO) { PendingRewardRepository.takeAll(player) }
            }.awaitAll()
            val allTaken = results.flatten()
            assertEquals(20, allTaken.size, "Every pending reward must be claimed exactly once")
            assertEquals(20, allTaken.map { it.id }.toSet().size, "No pending reward id may be claimed twice")
            assertEquals(0, PendingRewardRepository.count(player))
        } finally {
            DatabaseManager.close()
        }
    }
}
