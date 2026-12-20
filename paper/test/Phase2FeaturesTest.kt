package mc.xalitoria.crates.paper

import com.xalitoria.util.config.DatabaseConfig
import com.xalitoria.util.time.Period
import com.xalitoria.util.time.PeriodClock
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.runBlocking
import mc.xalitoria.crates.paper.data.config.MainConfig
import mc.xalitoria.crates.paper.data.db.DatabaseManager
import mc.xalitoria.crates.paper.data.db.repository.HistoryRepository
import mc.xalitoria.crates.paper.data.db.repository.RewardWinsRepository
import mc.xalitoria.crates.paper.data.model.BonusChanceMode
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.OpeningConfig
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.service.RewardRoller
import mc.xalitoria.crates.paper.service.RollContext
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlin.random.Random

/** Unit tests for Phase 2 gameplay depth: max-wins caps, luck multipliers, multi-reward bonus rolls, and Period leaderboards. */
class Phase2FeaturesTest {
    @BeforeEach
    fun setup(@TempDir dir: Path) {
        val hikari = HikariConfig().apply {
            jdbcUrl = "jdbc:sqlite:${dir.resolve("phase2.db")}"
            driverClassName = "org.sqlite.JDBC"
            maximumPoolSize = 1
        }
        DatabaseManager.attach(HikariDataSource(hikari), DatabaseConfig(tablePrefix = "p2crates_"))
    }

    @AfterEach
    fun teardown() {
        DatabaseManager.close()
    }

    // ---- Per-player & global max-wins + bulk-open cap

    @Test
    fun `max wins and global max wins filter eligibility probabilities and batch opens`() {
        val crate = CrateConfig(
            rewards = mapOf(
                "rank"    to RewardConfig(weight = 50.0, maxWins = 1, displayItem = CrateItem("nether_star")),
                "limited" to RewardConfig(weight = 50.0, globalMaxWins = 2, displayItem = CrateItem("beacon")),
            ),
        )

        val fresh = RollContext()
        assertTrue(RewardRoller.hasAnyEligibleReward(crate, fresh))
        assertEquals(3, RewardRoller.maxBatchOpens(crate, fresh, requested = 10), "1 player win + 2 global wins = 3 max batch opens")
        assertEquals(50.0, RewardRoller.probabilityPercent(crate, "rank", fresh), 1e-6)

        val afterRank = RollContext(playerWins = mapOf("rank" to 1), globalWins = mapOf("rank" to 1))
        assertFalse(RewardRoller.isObtainable(crate, "rank", afterRank))
        assertTrue(RewardRoller.isObtainable(crate, "limited", afterRank))
        assertEquals(0.0, RewardRoller.probabilityPercent(crate, "rank", afterRank), 1e-6)
        assertEquals(100.0, RewardRoller.probabilityPercent(crate, "limited", afterRank), 1e-6)
        assertEquals("limited", RewardRoller.roll(crate, context = afterRank, random = Random(1))?.id)
        assertEquals(2, RewardRoller.maxBatchOpens(crate, afterRank, requested = 10))

        val exhausted = RollContext(playerWins = mapOf("rank" to 1), globalWins = mapOf("limited" to 2))
        assertFalse(RewardRoller.hasAnyEligibleReward(crate, exhausted))
        assertNull(RewardRoller.roll(crate, context = exhausted, random = Random(1)))
        assertEquals(0, RewardRoller.maxBatchOpens(crate, exhausted, requested = 10))
    }

    @Test
    fun `uncapped reward allows full requested batch opens`() {
        val crate = CrateConfig(
            rewards = mapOf(
                "once"   to RewardConfig(weight = 50.0, maxWins = 1, displayItem = CrateItem("diamond")),
                "filler" to RewardConfig(weight = 50.0, displayItem = CrateItem("coal")),
            ),
        )
        assertEquals(25, RewardRoller.maxBatchOpens(crate, RollContext(playerWins = mapOf("once" to 1)), requested = 25))
    }

    // ---- Permission luck multipliers

    @Test
    fun `luck multiplier honors priority rarity filter and adjusts probabilities`() {
        val rules = [
            MainConfig.LuckMultiplier(permission = "vip.1", multiplier = 1.5, priority = 1, rarities = ["rare", "mythic"]),
            MainConfig.LuckMultiplier(permission = "vip.2", multiplier = 3.0, priority = 5, rarities = ["mythic"]),
            MainConfig.LuckMultiplier(permission = "global.boost", multiplier = 2.0, priority = 2, rarities = []),
        ]
        val perms = setOf("vip.1", "vip.2", "global.boost")
        // Mythic: vip.2 (priority 5) beats global.boost (priority 2) and vip.1 (priority 1)
        assertEquals(3.0, RewardRoller.resolveMultiplier(rules, "mythic") { it in perms }, 1e-9)
        // Rare: global.boost (priority 2) beats vip.1 (priority 1)
        assertEquals(2.0, RewardRoller.resolveMultiplier(rules, "rare") { it in perms }, 1e-9)
        // Common: only global.boost applies (empty rarities)
        assertEquals(2.0, RewardRoller.resolveMultiplier(rules, "common") { it in perms }, 1e-9)
        // No matching permission -> 1.0
        assertEquals(1.0, RewardRoller.resolveMultiplier(rules, "mythic") { false }, 1e-9)

        val crate = CrateConfig(
            rewards = mapOf(
                "common" to RewardConfig(weight = 80.0, rarity = "common", displayItem = CrateItem("coal")),
                "mythic" to RewardConfig(weight = 20.0, rarity = "mythic", displayItem = CrateItem("nether_star")),
            ),
        )
        val luckCtx = RollContext(weightMultiplier = { r -> if (r.config.rarity == "mythic") 4.0 else 1.0 })
        // Effective weights: common=80, mythic=80 -> 50% / 50%
        assertEquals(50.0, RewardRoller.probabilityPercent(crate, "common", luckCtx), 1e-6)
        assertEquals(50.0, RewardRoller.probabilityPercent(crate, "mythic", luckCtx), 1e-6)
    }

    // ---- Multi-reward opens & bonus roll chances

    @Test
    fun `bonus chance modes evaluate overall chained and independent`() {
        // Constant 0.0 / 100.0 edge cases
        assertEquals(2, RewardRoller.countBonus([100.0, 100.0, 0.0], BonusChanceMode.INDEPENDENT, Random(1)))
        assertEquals(1, RewardRoller.countBonus([100.0, 0.0, 100.0], BonusChanceMode.CHAINED, Random(1)), "CHAINED stops at first miss")
        assertEquals(2, RewardRoller.countBonus([100.0, 0.0, 100.0], BonusChanceMode.OVERALL, Random(1)))

        val crate = CrateConfig(
            opening = OpeningConfig(
                rewardCount = 2,
                bonusChances = [100.0, 100.0],
                bonusMode = BonusChanceMode.CHAINED,
            ),
            rewards = mapOf(
                "main_only" to RewardConfig(weight = 100.0, bonusEligible = false, displayItem = CrateItem("diamond")),
                "bonus_ok"  to RewardConfig(weight = 1.0, bonusEligible = true, displayItem = CrateItem("emerald")),
                "always"    to RewardConfig(weight = 1.0, guaranteed = true, displayItem = CrateItem("apple")),
            ),
        )
        val won = RewardRoller.rollOpening(crate, random = Random(42))
        // 2 base + 2 bonus (must be bonus_ok because main_only has bonusEligible=false) + 1 guaranteed
        assertEquals(5, won.size)
        assertEquals(1, won.count { it.id == "always" })
        assertTrue(won.count { it.id == "bonus_ok" } >= 2, "both bonus rolls must choose bonusEligible reward")
    }

    // ---- RewardWinsRepository persistence & resets

    @Test
    fun `reward wins repository increments player and global and resets cleanly`() = runBlocking<Unit> {
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()

        RewardWinsRepository.increment(alice, "Starter", mapOf("rank" to 1, "diamond" to 2))
        RewardWinsRepository.increment(bob, "starter", mapOf("rank" to 1))

        assertEquals(1, RewardWinsRepository.ofPlayer(alice)["starter" to "rank"])
        assertEquals(2, RewardWinsRepository.ofPlayer(alice)["starter" to "diamond"])
        assertEquals(2, RewardWinsRepository.allGlobal()["starter" to "rank"])
        assertEquals(2, RewardWinsRepository.allGlobal()["starter" to "diamond"])

        // Resetting Alice's wins does not erase Bob or global counters.
        assertEquals(1, RewardWinsRepository.resetPlayer(alice, "starter", "rank"))
        assertEquals(null, RewardWinsRepository.ofPlayer(alice)["starter" to "rank"])
        assertEquals(2, RewardWinsRepository.ofPlayer(alice)["starter" to "diamond"])
        assertEquals(2, RewardWinsRepository.allGlobal()["starter" to "rank"])

        // Resetting all clears both player and global counters for that crate.
        assertTrue(RewardWinsRepository.resetAll("starter") >= 3)
        assertTrue(RewardWinsRepository.allGlobal().isEmpty())
    }

    // ---- Period-backed crate opening leaderboards

    @Test
    fun `history leaderboards rank openers per period and per-crate`() = runBlocking<Unit> {
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()
        val clock = PeriodClock(ZoneOffset.UTC)
        val now = Instant.parse("2026-12-06T12:00:00Z").toEpochMilli()
        val tenDaysAgo = now - 10L * 86_400_000L

        // Alice opened 3 times ten days ago (outside DAY/WEEK, inside MONTH/ALL) and 1 time today.
        repeat(3) { i -> HistoryRepository.record(alice, "Alice", "starter", ["coal"], openedAt = tenDaysAgo + i, virtual = false) }
        HistoryRepository.record(alice, "Alice", "legendary", ["sword"], openedAt = now - 1000L, virtual = false)
        // Bob opened 2 times today in starter.
        HistoryRepository.record(bob, "Bob", "starter", ["diamond"], openedAt = now - 2000L, virtual = true)
        HistoryRepository.record(bob, "Bob", "starter", ["emerald"], openedAt = now - 500L, virtual = true)

        val allTops = HistoryRepository.allTops(crateId = null, limit = 10, clock = clock, now = now)
        assertEquals(["Alice" to 4L, "Bob" to 2L], allTops.getValue(Period.ALL).map { it.playerName to it.opens })
        assertEquals(["Bob" to 2L, "Alice" to 1L], allTops.getValue(Period.DAY).map { it.playerName to it.opens })

        val starterDay = HistoryRepository.topOpeners("starter", clock.window(Period.DAY, now), limit = 10)
        assertEquals(["Bob" to 2L], starterDay.map { it.playerName to it.opens })
        assertEquals(3L, HistoryRepository.playerOpens(alice, "starter", clock.window(Period.ALL, now)))
        assertEquals(0L, HistoryRepository.playerOpens(alice, "starter", clock.window(Period.DAY, now)))
    }
}
