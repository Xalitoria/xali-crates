package mc.xalitoria.crates.paper

import com.xalitoria.util.config.DatabaseConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mc.xalitoria.crates.paper.data.db.DatabaseManager
import mc.xalitoria.crates.paper.data.db.repository.CooldownRepository
import mc.xalitoria.crates.paper.data.db.repository.HistoryRepository
import mc.xalitoria.crates.paper.data.db.repository.PendingRewardRepository
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRepository
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID

class CratesDatabaseTest {
    @BeforeEach
    fun setup(@TempDir dir: Path) {
        val hikari = HikariConfig().apply {
            jdbcUrl = "jdbc:sqlite:${dir.resolve("test.db")}"
            driverClassName = "org.sqlite.JDBC"
            maximumPoolSize = 1
        }
        DatabaseManager.attach(HikariDataSource(hikari), DatabaseConfig(tablePrefix = "testcrates_"))
    }

    @AfterEach
    fun teardown() {
        DatabaseManager.close()
    }

    @Test
    fun `placed crate CRUD`() = runBlocking<Unit> {
        val saved = PlacedCrateRepository.put("world", 10, 64, -20, "starter", placedAt = 1000L, expiresAt = 0L)
        assertEquals("starter", saved.crateId)
        assertEquals(1, PlacedCrateRepository.all().size)

        // Updating same coordinates overwrites crateId
        PlacedCrateRepository.put("world", 10, 64, -20, "master", placedAt = 2000L, expiresAt = 0L)
        assertEquals("master", PlacedCrateRepository.all().single().crateId)

        assertTrue(PlacedCrateRepository.deleteAt("world", 10, 64, -20))
        assertTrue(PlacedCrateRepository.all().isEmpty())
    }

    @Test
    fun `virtual balances guarded consumption and transfer`() = runBlocking<Unit> {
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()

        assertEquals(5, VirtualBalanceRepository.giveKeys(alice, "starter", 5))
        assertEquals(5, VirtualBalanceRepository.get(alice, "starter").keys)

        assertFalse(VirtualBalanceRepository.transferKeys(alice, bob, "starter", 10))
        assertTrue(VirtualBalanceRepository.transferKeys(alice, bob, "starter", 2))
        assertEquals(3, VirtualBalanceRepository.get(alice, "starter").keys)
        assertEquals(2, VirtualBalanceRepository.get(bob, "starter").keys)

        // Concurrent guarded consumption of 3 keys across 8 racers: exactly 3 succeed
        val successes = (1..8).map {
            async { VirtualBalanceRepository.consumeKeys(alice, "starter", 1) }
        }.awaitAll().count { it }
        assertEquals(3, successes)
        assertEquals(0, VirtualBalanceRepository.get(alice, "starter").keys)
    }

    @Test
    fun `virtual balances prevent int overflow on give and transfer`() = runBlocking<Unit> {
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()

        assertEquals(Int.MAX_VALUE - 5, VirtualBalanceRepository.giveKeys(bob, "starter", Int.MAX_VALUE - 5))
        assertEquals(Int.MAX_VALUE, VirtualBalanceRepository.giveKeys(bob, "starter", 100))
        assertEquals(Int.MAX_VALUE, VirtualBalanceRepository.giveCrates(bob, "starter", Int.MAX_VALUE))
        assertEquals(Int.MAX_VALUE, VirtualBalanceRepository.giveCrates(bob, "starter", 50))

        // Transferring to a recipient at Int.MAX_VALUE must fail cleanly and leave sender's balance intact.
        VirtualBalanceRepository.giveKeys(alice, "starter", 10)
        assertFalse(VirtualBalanceRepository.transferKeys(alice, bob, "starter", 5))
        assertEquals(10, VirtualBalanceRepository.get(alice, "starter").keys)
        assertEquals(Int.MAX_VALUE, VirtualBalanceRepository.get(bob, "starter").keys)
    }

    @Test
    fun `cooldowns and history pruning`() = runBlocking<Unit> {
        val player = UUID.randomUUID()
        val future = System.currentTimeMillis() + 60_000L
        val past = System.currentTimeMillis() - 60_000L

        CooldownRepository.set(player, "starter", "", future)
        CooldownRepository.set(player, "expired", "", past)
        val active = CooldownRepository.activeOf(player)
        assertEquals(1, active.size)
        assertEquals(future, active["starter" to ""])

        repeat(5) { idx ->
            HistoryRepository.record(player, "Steve", "starter", ["r$idx"], openedAt = 1000L + idx, virtual = true, maxPerPlayer = 3)
        }
        val recent = HistoryRepository.recent(player, 10)
        assertEquals(3, recent.size)
        assertEquals(listOf("r4"), recent.first().rewards)
    }

    @Test
    fun `pending rewards queue take all atomically and requeue`() = runBlocking<Unit> {
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()

        assertEquals(2, PendingRewardRepository.queue(alice, "Starter", ["diamond", "bonus_apple"], now = 1000L))
        assertEquals(1, PendingRewardRepository.queue(bob, "legendary", ["sword"], now = 2000L))
        assertEquals(2, PendingRewardRepository.count(alice))

        // Concurrent claims (e.g. rapid join + respawn) must deliver each reward at most once.
        val claimed = (1..8).map {
            async { PendingRewardRepository.takeAll(alice) }
        }.awaitAll().flatten()

        assertEquals(2, claimed.size)
        assertEquals(["starter" to "diamond", "starter" to "bonus_apple"], claimed.map { it.crateId to it.rewardId })
        assertEquals(0, PendingRewardRepository.count(alice))
        assertEquals(1, PendingRewardRepository.count(bob))

        // Re-queuing pairs preserves order and crate ids.
        assertEquals(2, PendingRewardRepository.queuePairs(alice, claimed.map { it.crateId to it.rewardId }))
        assertEquals(["diamond", "bonus_apple"], PendingRewardRepository.takeAll(alice).map { it.rewardId })
    }

    @Test
    fun `history latest by crate returns most recent per-crate`() = runBlocking<Unit> {
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()

        HistoryRepository.record(alice, "Alice", "starter", ["coal"], openedAt = 1000L, virtual = false)
        HistoryRepository.record(bob, "Bob", "starter", ["diamond", "bonus"], openedAt = 2000L, virtual = true)
        HistoryRepository.record(alice, "Alice", "legendary", ["netherite"], openedAt = 1500L, virtual = false)

        val latest = HistoryRepository.latestByCrate(["starter", "legendary", "never_opened"])
        assertEquals(setOf("starter", "legendary"), latest.keys)
        assertEquals("Bob", latest.getValue("starter").playerName)
        assertEquals(["diamond", "bonus"], latest.getValue("starter").rewards)
        assertEquals("Alice", latest.getValue("legendary").playerName)
    }
}
