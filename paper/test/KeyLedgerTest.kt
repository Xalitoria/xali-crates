package mc.xalitoria.crates.paper

import com.xalitoria.util.config.DatabaseConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mc.xalitoria.crates.paper.data.db.DatabaseManager
import mc.xalitoria.crates.paper.data.db.repository.CooldownRepository
import mc.xalitoria.crates.paper.data.db.repository.KeyRejection
import mc.xalitoria.crates.paper.data.db.repository.KeyUser
import mc.xalitoria.crates.paper.data.db.repository.PhysicalKeyRepository
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository
import mc.xalitoria.crates.paper.data.db.tables.KeyState
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.util.UUID

/** The rules that make a physical key one-time, whatever happens to its item. */
class KeyLedgerTest {
    private val steve = KeyUser(UUID.randomUUID(), "Steve")
    private val alex = KeyUser(UUID.randomUUID(), "Alex")

    @BeforeEach
    fun setup(@TempDir dir: Path) {
        val hikari = HikariConfig().apply {
            jdbcUrl = "jdbc:sqlite:${dir.resolve("keys.db")}"
            driverClassName = "org.sqlite.JDBC"
            maximumPoolSize = 1
        }
        DatabaseManager.attach(HikariDataSource(hikari), DatabaseConfig(tablePrefix = "testcrates_"))
    }

    @AfterEach
    fun teardown() {
        DatabaseManager.close()
    }

    private suspend fun virtual(user: KeyUser) = VirtualBalanceRepository.get(user.id, "starter").keys

    @Test
    fun aSerialIsUsedOnceWhoeverHoldsTheCopy() = runBlocking<Unit> {
        val serial = PhysicalKeyRepository.issue("starter", steve, "test", 1).single()

        val tries = (1..20).map { async(Dispatchers.Default) { PhysicalKeyRepository.spend([serial], "starter", if (it % 2 == 0) steve else alex) } }.awaitAll()

        assertEquals(1, tries.count { it.spent == listOf(serial) })
        assertTrue(tries.filter { it.spent.isEmpty() }.all { it.rejected.single().reason == KeyRejection.USED })
    }

    @Test
    fun twoCopiesInOneBatchAreOneKey() = runBlocking<Unit> {
        val [first, second] = PhysicalKeyRepository.issue("starter", steve, "test", 2)

        val result = PhysicalKeyRepository.spend([first, first, second], "starter", steve)

        assertEquals([first, second], result.spent)
        assertEquals(KeyRejection.USED, result.rejected.single().reason)
    }

    @Test
    fun forgedEditedAndRevokedKeysAreRefused() = runBlocking<Unit> {
        val [edited, revoked] = PhysicalKeyRepository.issue("starter", steve, "test", 2)
        assertTrue(PhysicalKeyRepository.revoke(revoked, "Admin"))
        assertFalse(PhysicalKeyRepository.revoke(revoked, "Admin"))

        val result = PhysicalKeyRepository.spend([UUID.randomUUID(), revoked], "starter", steve)
        val wrong = PhysicalKeyRepository.spend([edited], "legendary", steve)

        assertEquals([KeyRejection.UNKNOWN, KeyRejection.REVOKED], result.rejected.map { it.reason })
        assertEquals(KeyRejection.WRONG_CRATE, wrong.rejected.single().reason)
        assertEquals(KeyState.ACTIVE, PhysicalKeyRepository.find(edited)!!.state, "a refused edit does not use the real key")
    }

    @Test
    fun onlyWhoUsedAKeyCanGetItBack() = runBlocking<Unit> {
        val serial = PhysicalKeyRepository.issue("starter", steve, "test", 1).single()
        PhysicalKeyRepository.spend([serial], "starter", steve)

        assertEquals(0, PhysicalKeyRepository.restore([serial], alex.id))
        assertEquals(1, PhysicalKeyRepository.restore([serial], steve.id))
        assertEquals([serial], PhysicalKeyRepository.spend([serial], "starter", alex).spent)
    }

    @Test
    fun depositingMovesTheGoodKeysAndNothingElse() = runBlocking<Unit> {
        val [good, used] = PhysicalKeyRepository.issue("starter", steve, "test", 2)
        PhysicalKeyRepository.spend([used], "starter", steve)

        val result = PhysicalKeyRepository.deposit([good, used, good], "starter", steve, untracked = 2)

        assertEquals([good], result.spent)
        assertEquals(3, virtual(steve))
        assertEquals(0, PhysicalKeyRepository.restore([good], steve.id), "a deposited key must not come back as an item too")
    }

    @Test
    fun claimingTurnsOnlyHeldVirtualKeysIntoSerials() = runBlocking<Unit> {
        VirtualBalanceRepository.giveKeys(steve.id, "starter", 3)

        val serials = PhysicalKeyRepository.claim(steve, "starter", 10)

        assertEquals(3, serials.toSet().size)
        assertEquals(0, virtual(steve))
        assertEquals(emptyList<UUID>(), PhysicalKeyRepository.claim(steve, "starter", 1))
        assertTrue(serials.all { PhysicalKeyRepository.find(it)!!.state == KeyState.ACTIVE })
    }

    @Test
    fun aKeyBecomesAVirtualKeyAtMostOnce() = runBlocking<Unit> {
        val [unplaced, spent, elsewhere] = PhysicalKeyRepository.issue("starter", steve, "test", 3)
        PhysicalKeyRepository.spend([spent], "starter", steve)
        PhysicalKeyRepository.spend([elsewhere], "starter", alex)

        assertEquals(2, PhysicalKeyRepository.convertToVirtual(steve.id, "starter", [unplaced, spent, elsewhere]))
        assertEquals(0, PhysicalKeyRepository.convertToVirtual(steve.id, "starter", [unplaced, spent, elsewhere]))
        assertEquals(2, virtual(steve))
        assertEquals(KeyRejection.USED, PhysicalKeyRepository.spend([unplaced], "starter", steve).rejected.single().reason)
    }

    @Test
    fun clearingCooldownsOfOneCrateOrAll() = runBlocking<Unit> {
        val later = System.currentTimeMillis() + 60_000
        CooldownRepository.set(steve.id, "starter", "", later)
        CooldownRepository.set(steve.id, "starter", "world:1:2:3", later)
        CooldownRepository.set(steve.id, "legendary", "", later)
        CooldownRepository.set(alex.id, "starter", "", later)

        assertEquals(2, CooldownRepository.clear(steve.id, "starter"))
        assertEquals(1, CooldownRepository.clear(steve.id))
        assertEquals(1, CooldownRepository.activeOf(alex.id).size)
    }

    @Test
    fun issuingGivesTheRestAsVirtualKeys() = runBlocking<Unit> {
        val serials = PhysicalKeyRepository.issue("starter", steve, "test", 2, virtual = 5)

        assertEquals(2, serials.size)
        assertEquals(5, virtual(steve))
        assertEquals(2, PhysicalKeyRepository.issuedTo(steve.id).size)
        assertEquals(serials.first(), PhysicalKeyRepository.findByPrefix(serials.first().toString().take(8)).single().serial)
        assertEquals(emptyList<Any>(), PhysicalKeyRepository.findByPrefix("nothex"))
    }
}
