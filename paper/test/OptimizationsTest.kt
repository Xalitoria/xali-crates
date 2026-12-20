package mc.xalitoria.crates.paper

import com.xalitoria.util.config.DatabaseConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.runBlocking
import mc.xalitoria.crates.paper.data.db.DatabaseManager
import mc.xalitoria.crates.paper.data.db.repository.CooldownRepository
import mc.xalitoria.crates.paper.data.db.repository.HistoryRepository
import mc.xalitoria.crates.paper.data.db.repository.KeyRejection
import mc.xalitoria.crates.paper.data.db.repository.KeyUser
import mc.xalitoria.crates.paper.data.db.repository.PhysicalKeyRepository
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository
import mc.xalitoria.crates.paper.data.db.tables.KeyState
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.RepeatConfig
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.editor.EditorApi
import mc.xalitoria.crates.paper.hologram.DataField
import mc.xalitoria.crates.paper.hologram.HologramProvider
import mc.xalitoria.crates.paper.hologram.HologramStyles
import mc.xalitoria.crates.paper.hologram.PacketHologram
import mc.xalitoria.crates.paper.hologram.PacketSender
import mc.xalitoria.crates.paper.service.NamedReward
import mc.xalitoria.crates.paper.service.RewardRoller
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.lang.reflect.Proxy
import java.nio.file.Path
import java.util.UUID
import kotlin.math.abs
import kotlin.random.Random

/** Regression tests for caching, batching, and hot-path optimizations in XaliCrates. */
class OptimizationsTest {
    private val steve = KeyUser(UUID.randomUUID(), "Steve")
    private val alex = KeyUser(UUID.randomUUID(), "Alex")

    @BeforeEach
    fun setup(@TempDir dir: Path) {
        val hikari = HikariConfig().apply {
            jdbcUrl = "jdbc:sqlite:${dir.resolve("opt.db")}"
            driverClassName = "org.sqlite.JDBC"
            maximumPoolSize = 1
        }
        DatabaseManager.attach(HikariDataSource(hikari), DatabaseConfig(tablePrefix = "optcrates_"))
    }

    @AfterEach
    fun teardown() {
        DatabaseManager.close()
    }

    // ---- RewardRoller CompiledPool & binary search

    @Test
    fun `compiled pool binary search matches configured probabilities`() {
        val crate = CrateConfig(
            rewards = mapOf(
                "common"   to RewardConfig(weight = 70.0, displayItem = CrateItem("coal")),
                "uncommon" to RewardConfig(weight = 25.0, displayItem = CrateItem("iron_ingot")),
                "rare"     to RewardConfig(weight = 4.5, displayItem = CrateItem("diamond")),
                "mythic"   to RewardConfig(weight = 0.5, displayItem = CrateItem("nether_star")),

                "bonus"    to RewardConfig(weight = 50.0, guaranteed = true, displayItem = CrateItem("apple")),
                "fallback" to RewardConfig(weight = 50.0, fallbackOnly = true, displayItem = CrateItem("stick")),
                "zero"     to RewardConfig(weight = 0.0, displayItem = CrateItem("dirt")),
            ),
        )
        assertEquals(100.0, RewardRoller.totalWeight(crate), 1e-9)
        assertEquals(["common", "uncommon", "rare", "mythic"], RewardRoller.rollable(crate).map { it.id })
        assertEquals(["bonus"], RewardRoller.guaranteed(crate).map { it.id })
        assertEquals(0.5, RewardRoller.probabilityPercent(crate, "mythic"), 1e-9)
        assertEquals(100.0, RewardRoller.probabilityPercent(crate, "bonus"), 1e-9)
        assertEquals(0.0, RewardRoller.probabilityPercent(crate, "fallback"), 1e-9)
        assertEquals(0.0, RewardRoller.probabilityPercent(crate, "zero"), 1e-9)
        assertEquals(0.0, RewardRoller.probabilityPercent(crate, "missing"), 1e-9)

        val rng = Random(123456)
        val counts = HashMap<String, Int>()
        val trials = 40_000
        repeat(trials) {
            val picked = RewardRoller.roll(crate, random = rng)!!
            counts[picked.id] = (counts[picked.id] ?: 0) + 1
        }
        assertEquals(null, counts["bonus"])
        assertEquals(null, counts["fallback"])
        assertEquals(null, counts["zero"])
        for ([id, expectedPct] in mapOf(
            "common"   to 70.0,
            "uncommon" to 25.0,
            "rare"     to 4.5,
            "mythic"   to 0.5,
        )) {
            val actualPct = (counts[id] ?: 0) * 100.0 / trials
            assertTrue(abs(actualPct - expectedPct) < 0.8, "$id expected ~$expectedPct% got $actualPct%")
        }
    }

    @Test
    fun `compiled pool handles empty exhausted repeat and edited crate configs`() {
        val empty = CrateConfig(rewards = emptyMap())
        assertNull(RewardRoller.roll(empty))
        assertEquals(0.0, RewardRoller.totalWeight(empty))

        val one = CrateConfig(rewards = mapOf(
            "only" to RewardConfig(weight = 10.0, displayItem = CrateItem("diamond"), repeat = RepeatConfig(chance = 0.0, max = 0)),
        ))
        // When every candidate is filtered out by repeat rules, roll falls back to unfiltered pick.
        val prev = [NamedReward("only", one.rewards.getValue("only"))]
        assertEquals("only", RewardRoller.roll(one, previous = prev, random = Random(1))?.id)

        // An edited copy of a crate gets its own compiled weights and probabilities.
        val edited = one.copy(rewards = one.rewards + ("second" to RewardConfig(weight = 30.0, displayItem = CrateItem("emerald"))))
        assertEquals(100.0, RewardRoller.probabilityPercent(one, "only"), 1e-9)
        assertEquals(25.0, RewardRoller.probabilityPercent(edited, "only"), 1e-9)
        assertEquals(75.0, RewardRoller.probabilityPercent(edited, "second"), 1e-9)
    }

    // ---- PhysicalKeyRepository batch & chunked operations

    @Test
    fun `batch spend handles same timestamp already used key without misclassifying`() = runBlocking<Unit> {
        val [usedEarlier, stillActive] = PhysicalKeyRepository.issue("starter", steve, "test", 2, now = 1000L)
        val sameNow = 5000L

        val first = PhysicalKeyRepository.spend([usedEarlier], "starter", steve, KeyState.OPENED, now = sameNow)
        assertEquals([usedEarlier], first.spent)

        // Spending [usedEarlier, stillActive] at the exact same millisecond as the earlier open must reject usedEarlier and spend stillActive.
        val second = PhysicalKeyRepository.spend([usedEarlier, stillActive], "starter", steve, KeyState.OPENED, now = sameNow)
        assertEquals([stillActive], second.spent)
        assertEquals([usedEarlier], second.rejected.map { it.serial })
        assertEquals([KeyRejection.USED], second.rejected.map { it.reason })
        assertEquals(KeyState.OPENED, PhysicalKeyRepository.find(stillActive)!!.state)
    }

    @Test
    fun `batch spend preserves order and rejection reasons across mixed keys`() = runBlocking<Unit> {
        val [active1, active2, alreadyUsed, revoked] = PhysicalKeyRepository.issue("starter", steve, "test", 4)
        val [otherCrate] = PhysicalKeyRepository.issue("legendary", steve, "test", 1)
        val forged = UUID.randomUUID()

        PhysicalKeyRepository.spend([alreadyUsed], "starter", alex)
        assertTrue(PhysicalKeyRepository.revoke(revoked, "Admin"))

        val batch = [forged, active1, otherCrate, revoked, alreadyUsed, active2]
        val result = PhysicalKeyRepository.spend(batch, "starter", steve)

        assertEquals([active1, active2], result.spent)
        assertEquals([forged, otherCrate, revoked, alreadyUsed], result.rejected.map { it.serial })
        assertEquals(
            [KeyRejection.UNKNOWN, KeyRejection.WRONG_CRATE, KeyRejection.REVOKED, KeyRejection.USED],
            result.rejected.map { it.reason },
        )
        assertEquals(KeyState.ACTIVE, PhysicalKeyRepository.find(otherCrate)!!.state)
    }

    @Test
    fun `batch spend restore and convert chunk cleanly beyond 500 serials`() = runBlocking<Unit> {
        val serials = PhysicalKeyRepository.issue("starter", steve, "test", 620)
        assertEquals(620, serials.size)

        val spent = PhysicalKeyRepository.spend(serials, "starter", steve)
        assertEquals(620, spent.spent.size)
        assertTrue(spent.rejected.isEmpty())

        assertEquals(620, PhysicalKeyRepository.restore(serials, steve.id))
        assertEquals(KeyState.ACTIVE, PhysicalKeyRepository.find(serials.first())!!.state)
        assertEquals(KeyState.ACTIVE, PhysicalKeyRepository.find(serials.last())!!.state)

        // Convert 550 back to virtual across two chunks (500 + 50); second attempt converts 0.
        val slice = serials.take(550)
        assertEquals(550, PhysicalKeyRepository.convertToVirtual(steve.id, "starter", slice))
        assertEquals(0, PhysicalKeyRepository.convertToVirtual(steve.id, "starter", slice))
        assertEquals(550, VirtualBalanceRepository.get(steve.id, "starter").keys)

        // Remaining 70 are still ACTIVE and deposit cleanly alongside 3 untracked keys.
        val rest = serials.drop(550)
        val deposited = PhysicalKeyRepository.deposit(rest, "starter", steve, untracked = 3)
        assertEquals(70, deposited.spent.size)
        assertEquals(623, VirtualBalanceRepository.get(steve.id, "starter").keys)
    }

    // ---- History pruning & cooldown purge

    @Test
    fun `history pruning selects only ids and isolates per-player`() = runBlocking<Unit> {
        repeat(12) { i ->
            HistoryRepository.record(steve.id, "Steve", "starter", ["s$i"], openedAt = 1000L + i, virtual = false, maxPerPlayer = 4)
        }
        repeat(3) { i ->
            HistoryRepository.record(alex.id, "Alex", "starter", ["a$i"], openedAt = 2000L + i, virtual = true, maxPerPlayer = 4)
        }
        val steveRecent = HistoryRepository.recent(steve.id, 20)
        val alexRecent = HistoryRepository.recent(alex.id, 20)
        assertEquals(4, steveRecent.size)
        assertEquals(["s11", "s10", "s9", "s8"], steveRecent.map { it.rewards.single() })
        assertEquals(3, alexRecent.size)
    }

    @Test
    fun `cooldown purge expired deletes only stale rows`() = runBlocking<Unit> {
        val now = 100_000L
        CooldownRepository.set(steve.id, "starter", "", now - 1L)
        CooldownRepository.set(steve.id, "starter", "world:1:2:3", now)
        CooldownRepository.set(steve.id, "legendary", "", now + 50_000L)
        CooldownRepository.set(alex.id, "starter", "", now - 5_000L)

        assertEquals(3, CooldownRepository.purgeExpired(now))
        assertEquals(1, CooldownRepository.activeOf(steve.id, now).size)
        assertTrue(CooldownRepository.activeOf(alex.id, now).isEmpty())
    }

    // ---- PacketHologram batch updateAll & empty-viewer fast path

    private val fakeWorld: World = Proxy.newProxyInstance(World::class.java.classLoader, [World::class.java]) { proxy, method, args ->
        when (method.name) {
            "hashCode" -> 1
            "equals" -> proxy === args?.get(0)
            "toString" -> "world"
            else -> null
        }
    } as World

    private fun fakePlayer(name: String, x: Double): Player {
        val id = UUID.nameUUIDFromBytes(name.toByteArray())
        return Proxy.newProxyInstance(Player::class.java.classLoader, [Player::class.java]) { proxy, method, args ->
            when (method.name) {
                "getName" -> name
                "getUniqueId" -> id
                "isOnline" -> true
                "getLocation" -> Location(fakeWorld, x, 64.0, 0.0)
                "hashCode" -> id.hashCode()
                "equals" -> proxy === args?.get(0)
                "toString" -> name
                else -> null
            }
        } as Player
    }

    @Test
    fun `packet hologram lines uses update all once and skips when empty`() {
        var updateAllCalls = 0
        var lastBatchSize = 0
        var singleUpdateCalls = 0
        val spawnedFields = ArrayList<List<DataField>>()

        val sender = object : PacketSender {
            override val provider = HologramProvider.PACKETEVENTS
            override fun spawn(viewer: Player, entityId: Int, uuid: UUID, at: Location, fields: List<DataField>) {
                spawnedFields.add(fields)
            }
            override fun update(viewer: Player, entityId: Int, fields: List<DataField>) {
                singleUpdateCalls++
            }
            override fun updateAll(viewers: Collection<Player>, entityId: Int, fields: List<DataField>) {
                updateAllCalls++
                lastBatchSize = viewers.size
            }
            override fun destroy(viewer: Player, entityId: Int) = Unit
        }

        val holo = PacketHologram(
            sender = sender,
            entityId = 99,
            uuid = UUID.randomUUID(),
            at = Location(fakeWorld, 0.0, 64.0, 0.0),
            range = 16.0,
            style = HologramStyles.default(32f),
            text = Component.text("initial"),
            nearby = { _, _ -> [] },
            onRemove = {},
        )

        // No viewers yet: lines() must not invoke updateAll or update.
        holo.lines([Component.text("nobody watching")])
        assertEquals(0, updateAllCalls)
        assertEquals(0, singleUpdateCalls)

        // Two players enter range in the same refresh: both share the same computed full fields list.
        val p1 = fakePlayer("Alice", 2.0)
        val p2 = fakePlayer("Bob", 4.0)
        holo.update([p1, p2])
        assertEquals(2, spawnedFields.size)
        assertTrue(spawnedFields[0] === spawnedFields[1], "new viewers in one refresh reuse computed DisplayData.full")

        // Updating lines sends one batched updateAll call covering both viewers.
        holo.lines([Component.text("updated")])
        assertEquals(1, updateAllCalls)
        assertEquals(2, lastBatchSize)
        assertEquals(0, singleUpdateCalls)
    }

    // ---- EditorApi precompiled BYTE_RANGE parser

    @Test
    fun `editor API byte range handles valid bounded open and invalid headers`() {
        assertEquals(0L..99L, EditorApi.byteRange("bytes=0-99", 500))
        assertEquals(100L..499L, EditorApi.byteRange("bytes=100-", 500))
        assertEquals(0L..499L, EditorApi.byteRange("bytes=0-99999", 500))
        assertNull(EditorApi.byteRange("bytes=500-500", 500))
        assertNull(EditorApi.byteRange("bytes=50-10", 500))
        assertNull(EditorApi.byteRange("items=0-10", 500))
        assertNull(EditorApi.byteRange("bytes=abc-def", 500))
    }
}
