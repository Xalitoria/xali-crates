package mc.xalitoria.crates.paper.data.db.repository

import com.xalitoria.util.time.Period
import com.xalitoria.util.time.PeriodClock
import com.xalitoria.util.time.Window
import kotlinx.serialization.json.Json
import mc.xalitoria.crates.paper.data.db.DatabaseManager.dbTransaction
import mc.xalitoria.crates.paper.data.db.tables.CooldownTable
import mc.xalitoria.crates.paper.data.db.tables.HistoryTable
import mc.xalitoria.crates.paper.data.db.tables.PendingRewardTable
import mc.xalitoria.crates.paper.data.db.tables.PlacedCrateTable
import mc.xalitoria.crates.paper.data.db.tables.RewardWinsTable
import mc.xalitoria.crates.paper.data.db.tables.VirtualBalanceTable
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.count
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.max
import org.jetbrains.exposed.v1.core.minus
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.plus
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertAndGetId
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.util.UUID
import kotlin.uuid.toJavaUuid
import kotlin.uuid.toKotlinUuid

/** Stored world location and expiry record for a placed crate block. */
data class PlacedCrateRecord(
    val id: Long,
    val world: String,
    val x: Int,
    val y: Int,
    val z: Int,
    val crateId: String,
    val placedAt: Long,
    val expiresAt: Long,
) {
    val blockKey: BlockPos get() = BlockPos(world, x, y, z)
}

/** World-qualified integer block coordinates used as a lookup key for placed crates. */
data class BlockPos(val world: String, val x: Int, val y: Int, val z: Int) {
    fun asKey(): String = "$world:$x:$y:$z"
}

/** A player's virtual [keys] and virtual [crates] counts for one crate id. */
data class VirtualBalance(val keys: Int = 0, val crates: Int = 0) {
    companion object {
        val ZERO = VirtualBalance()
    }
}

/** One persisted crate-opening history entry. */
data class HistoryRecord(
    val id: Long,
    val player: UUID,
    val playerName: String,
    val crateId: String,
    val rewards: List<String>,
    val openedAt: Long,
    val virtual: Boolean,
)

/** Database operations for placed crate block records. */
object PlacedCrateRepository {
    private fun ResultRow.toRecord() = PlacedCrateRecord(
        id = this[PlacedCrateTable.id].value,
        world = this[PlacedCrateTable.world],
        x = this[PlacedCrateTable.x],
        y = this[PlacedCrateTable.y],
        z = this[PlacedCrateTable.z],
        crateId = this[PlacedCrateTable.crateId],
        placedAt = this[PlacedCrateTable.placedAt],
        expiresAt = this[PlacedCrateTable.expiresAt],
    )

    suspend fun all(): List<PlacedCrateRecord> = dbTransaction {
        PlacedCrateTable.selectAll().map { it.toRecord() }
    }

    suspend fun put(world: String, x: Int, y: Int, z: Int, crateId: String, placedAt: Long, expiresAt: Long = 0L): PlacedCrateRecord = dbTransaction {
        val existing = PlacedCrateTable.selectAll().where {
            (PlacedCrateTable.world eq world) and (PlacedCrateTable.x eq x) and (PlacedCrateTable.y eq y) and (PlacedCrateTable.z eq z)
        }.singleOrNull()
        if (existing != null) {
            val id = existing[PlacedCrateTable.id].value
            PlacedCrateTable.update({ PlacedCrateTable.id eq id }) {
                it[PlacedCrateTable.crateId] = crateId
                it[PlacedCrateTable.placedAt] = placedAt
                it[PlacedCrateTable.expiresAt] = expiresAt
            }
            PlacedCrateRecord(id, world, x, y, z, crateId, placedAt, expiresAt)
        } else {
            val id = PlacedCrateTable.insertAndGetId {
                it[PlacedCrateTable.world] = world
                it[PlacedCrateTable.x] = x
                it[PlacedCrateTable.y] = y
                it[PlacedCrateTable.z] = z
                it[PlacedCrateTable.crateId] = crateId
                it[PlacedCrateTable.placedAt] = placedAt
                it[PlacedCrateTable.expiresAt] = expiresAt
            }.value
            PlacedCrateRecord(id, world, x, y, z, crateId, placedAt, expiresAt)
        }
    }

    suspend fun deleteAt(world: String, x: Int, y: Int, z: Int): Boolean = dbTransaction {
        PlacedCrateTable.deleteWhere {
            (PlacedCrateTable.world eq world) and (PlacedCrateTable.x eq x) and (PlacedCrateTable.y eq y) and (PlacedCrateTable.z eq z)
        } > 0
    }

    suspend fun deleteByCrate(crateId: String): Int = dbTransaction {
        PlacedCrateTable.deleteWhere { PlacedCrateTable.crateId eq crateId }
    }

    suspend fun renameCrate(oldId: String, newId: String): Int = dbTransaction {
        PlacedCrateTable.update({ PlacedCrateTable.crateId eq oldId }) {
            it[PlacedCrateTable.crateId] = newId
        }
    }
}

/**
 * Guarded atomic updates for virtual keys & crates (never read-modify-write, safe under concurrent servers & InnoDB).
 */
/** Database operations for atomic player virtual key and crate balances. */
object VirtualBalanceRepository {
    private fun ResultRow.toBalance() = VirtualBalance(this[VirtualBalanceTable.keys], this[VirtualBalanceTable.crates])

    private fun JdbcTransaction.read(player: UUID, crateId: String): VirtualBalance? =
        VirtualBalanceTable.selectAll()
            .where { (VirtualBalanceTable.player eq player.toKotlinUuid()) and (VirtualBalanceTable.crateId eq crateId) }
            .singleOrNull()?.toBalance()

    private fun JdbcTransaction.ensure(player: UUID, crateId: String) {
        if (read(player, crateId) != null) return
        VirtualBalanceTable.insertIgnore {
            it[VirtualBalanceTable.player] = player.toKotlinUuid()
            it[VirtualBalanceTable.crateId] = crateId
        }
    }

    suspend fun of(player: UUID): Map<String, VirtualBalance> = dbTransaction {
        VirtualBalanceTable.selectAll()
            .where { VirtualBalanceTable.player eq player.toKotlinUuid() }
            .associate { it[VirtualBalanceTable.crateId] to it.toBalance() }
    }

    suspend fun get(player: UUID, crateId: String): VirtualBalance = dbTransaction {
        read(player, crateId) ?: VirtualBalance.ZERO
    }

    suspend fun giveKeys(player: UUID, crateId: String, amount: Int): Int {
        require(amount >= 1) { "amount must be >= 1" }
        return dbTransaction { addKeys(player, crateId, amount) }
    }

    /** [giveKeys] as a step of a larger transaction. */
    internal fun JdbcTransaction.addKeys(player: UUID, crateId: String, amount: Int): Int {
        val id = player.toKotlinUuid()
        ensure(player, crateId)
        val updated = VirtualBalanceTable.update({
            (VirtualBalanceTable.player eq id) and (VirtualBalanceTable.crateId eq crateId) and (VirtualBalanceTable.keys lessEq Int.MAX_VALUE - amount)
        }) {
            it[keys] = keys + amount
        }
        if (updated == 0) {
            VirtualBalanceTable.update({ (VirtualBalanceTable.player eq id) and (VirtualBalanceTable.crateId eq crateId) }) {
                it[keys] = Int.MAX_VALUE
            }
        }
        return read(player, crateId)!!.keys
    }

    /** Atomically consumes [amount] keys if available; returns true if deducted. */
    suspend fun consumeKeys(player: UUID, crateId: String, amount: Int = 1): Boolean {
        require(amount >= 1) { "amount must be >= 1" }
        return dbTransaction {
            VirtualBalanceTable.update({
                (VirtualBalanceTable.player eq player.toKotlinUuid()) and
                    (VirtualBalanceTable.crateId eq crateId) and
                    (VirtualBalanceTable.keys greaterEq amount)
            }) {
                it[keys] = keys - amount
            } > 0
        }
    }

    /** Takes up to [amount] keys from [player]; returns how many were actually taken. */
    suspend fun takeKeys(player: UUID, crateId: String, amount: Int): Int {
        require(amount >= 1) { "amount must be >= 1" }
        return dbTransaction { removeKeys(player, crateId, amount) }
    }

    /** [takeKeys] as a step of a larger transaction. */
    internal fun JdbcTransaction.removeKeys(player: UUID, crateId: String, amount: Int): Int {
        val id = player.toKotlinUuid()
        val updated = VirtualBalanceTable.update({
            (VirtualBalanceTable.player eq id) and (VirtualBalanceTable.crateId eq crateId) and (VirtualBalanceTable.keys greaterEq amount)
        }) {
            it[keys] = keys - amount
        }
        if (updated > 0) return amount
        val held = read(player, crateId)?.keys ?: 0
        return if (held > 0 && VirtualBalanceTable.update({
                (VirtualBalanceTable.player eq id) and (VirtualBalanceTable.crateId eq crateId) and (VirtualBalanceTable.keys eq held)
            }) { it[keys] = 0 } > 0
        ) held else 0
    }

    /** Transfers [amount] keys from [from] to [to] in one transaction (touching rows in UUID order to prevent InnoDB deadlocks). */
    suspend fun transferKeys(from: UUID, to: UUID, crateId: String, amount: Int): Boolean {
        require(amount >= 1) { "amount must be >= 1" }
        if (from == to) return false
        return dbTransaction {
            val first = if (from < to) from else to
            val second = if (from < to) to else from
            ensure(first, crateId)
            ensure(second, crateId)
            val deducted = VirtualBalanceTable.update({
                (VirtualBalanceTable.player eq from.toKotlinUuid()) and
                    (VirtualBalanceTable.crateId eq crateId) and
                    (VirtualBalanceTable.keys greaterEq amount)
            }) {
                it[keys] = keys - amount
            }
            if (deducted == 0) return@dbTransaction false
            val credited = VirtualBalanceTable.update({
                (VirtualBalanceTable.player eq to.toKotlinUuid()) and
                    (VirtualBalanceTable.crateId eq crateId) and
                    (VirtualBalanceTable.keys lessEq Int.MAX_VALUE - amount)
            }) {
                it[keys] = keys + amount
            }
            if (credited == 0) {
                // Recipient would overflow Int.MAX_VALUE; roll back deduction in the same transaction.
                VirtualBalanceTable.update({
                    (VirtualBalanceTable.player eq from.toKotlinUuid()) and (VirtualBalanceTable.crateId eq crateId)
                }) {
                    it[keys] = keys + amount
                }
                return@dbTransaction false
            }
            true
        }
    }

    suspend fun giveCrates(player: UUID, crateId: String, amount: Int): Int {
        require(amount >= 1) { "amount must be >= 1" }
        return dbTransaction {
            val id = player.toKotlinUuid()
            ensure(player, crateId)
            val updated = VirtualBalanceTable.update({
                (VirtualBalanceTable.player eq id) and (VirtualBalanceTable.crateId eq crateId) and (VirtualBalanceTable.crates lessEq Int.MAX_VALUE - amount)
            }) {
                it[crates] = crates + amount
            }
            if (updated == 0) {
                VirtualBalanceTable.update({ (VirtualBalanceTable.player eq id) and (VirtualBalanceTable.crateId eq crateId) }) {
                    it[crates] = Int.MAX_VALUE
                }
            }
            read(player, crateId)!!.crates
        }
    }

    suspend fun consumeCrates(player: UUID, crateId: String, amount: Int = 1): Boolean {
        require(amount >= 1) { "amount must be >= 1" }
        return dbTransaction {
            VirtualBalanceTable.update({
                (VirtualBalanceTable.player eq player.toKotlinUuid()) and
                    (VirtualBalanceTable.crateId eq crateId) and
                    (VirtualBalanceTable.crates greaterEq amount)
            }) {
                it[crates] = crates - amount
            } > 0
        }
    }

    suspend fun takeCrates(player: UUID, crateId: String, amount: Int): Int {
        require(amount >= 1) { "amount must be >= 1" }
        return dbTransaction {
            val id = player.toKotlinUuid()
            val updated = VirtualBalanceTable.update({
                (VirtualBalanceTable.player eq id) and (VirtualBalanceTable.crateId eq crateId) and (VirtualBalanceTable.crates greaterEq amount)
            }) {
                it[crates] = crates - amount
            }
            if (updated > 0) return@dbTransaction amount
            val held = read(player, crateId)?.crates ?: 0
            if (held > 0 && VirtualBalanceTable.update({
                    (VirtualBalanceTable.player eq id) and (VirtualBalanceTable.crateId eq crateId) and (VirtualBalanceTable.crates eq held)
                }) { it[crates] = 0 } > 0) held else 0
        }
    }
}

/** Database operations for per-player crate and reward cooldown timestamps. */
object CooldownRepository {
    suspend fun activeOf(player: UUID, now: Long = System.currentTimeMillis()): Map<Pair<String, String>, Long> = dbTransaction {
        CooldownTable.selectAll()
            .where { (CooldownTable.player eq player.toKotlinUuid()) and (CooldownTable.expiresAt greater now) }
            .associate { (it[CooldownTable.crateId] to it[CooldownTable.locationKey]) to it[CooldownTable.expiresAt] }
    }

    suspend fun set(player: UUID, crateId: String, locationKey: String, expiresAt: Long) {
        dbTransaction {
            val id = player.toKotlinUuid()
            val updated = CooldownTable.update({
                (CooldownTable.player eq id) and (CooldownTable.crateId eq crateId) and (CooldownTable.locationKey eq locationKey)
            }) {
                it[CooldownTable.expiresAt] = expiresAt
            }
            if (updated == 0) {
                CooldownTable.insertIgnore {
                    it[CooldownTable.player] = id
                    it[CooldownTable.crateId] = crateId
                    it[CooldownTable.locationKey] = locationKey
                    it[CooldownTable.expiresAt] = expiresAt
                }
            }
        }
    }

    /** Clears [player]'s cooldowns of [crateId], or of every crate when null; returns how many there were. */
    suspend fun clear(player: UUID, crateId: String? = null): Int = dbTransaction {
        val id = player.toKotlinUuid()
        CooldownTable.deleteWhere {
            if (crateId == null) CooldownTable.player eq id else (CooldownTable.player eq id) and (CooldownTable.crateId eq crateId)
        }
    }

    suspend fun purgeExpired(now: Long = System.currentTimeMillis()): Int = dbTransaction {
        CooldownTable.deleteWhere { CooldownTable.expiresAt lessEq now }
    }
}

/** Database operations for recording and querying crate-opening history. */
object HistoryRepository {
    private val json = Json { ignoreUnknownKeys = true }

    private fun ResultRow.toRecord() = HistoryRecord(
        id = this[HistoryTable.id].value,
        player = this[HistoryTable.player].toJavaUuid(),
        playerName = this[HistoryTable.playerName],
        crateId = this[HistoryTable.crateId],
        rewards = runCatching { json.decodeFromString<List<String>>(this[HistoryTable.rewards]) }.getOrElse { [] },
        openedAt = this[HistoryTable.openedAt],
        virtual = this[HistoryTable.virtual],
    )

    suspend fun record(
        player: UUID,
        playerName: String,
        crateId: String,
        rewards: List<String>,
        openedAt: Long,
        virtual: Boolean,
        maxPerPlayer: Int = 500,
    ): Long = dbTransaction {
        val id = HistoryTable.insertAndGetId {
            it[HistoryTable.player] = player.toKotlinUuid()
            it[HistoryTable.playerName] = playerName.take(32)
            it[HistoryTable.crateId] = crateId
            it[HistoryTable.rewards] = json.encodeToString(rewards)
            it[HistoryTable.openedAt] = openedAt
            it[HistoryTable.virtual] = virtual
        }.value
        if (maxPerPlayer > 0) {
            val cutoff = HistoryTable.select(HistoryTable.id)
                .where { HistoryTable.player eq player.toKotlinUuid() }
                .orderBy(HistoryTable.id, SortOrder.DESC)
                .limit(1)
                .offset(maxPerPlayer.toLong())
                .singleOrNull()?.get(HistoryTable.id)?.value
            if (cutoff != null) {
                HistoryTable.deleteWhere { (HistoryTable.player eq player.toKotlinUuid()) and (HistoryTable.id lessEq cutoff) }
            }
        }
        id
    }

    suspend fun recent(player: UUID, limit: Int = 20): List<HistoryRecord> = dbTransaction {
        HistoryTable.selectAll()
            .where { HistoryTable.player eq player.toKotlinUuid() }
            .orderBy(HistoryTable.id, SortOrder.DESC)
            .limit(limit.coerceIn(1, 200))
            .map { it.toRecord() }
    }

    /** Returns the most recent history entry per crate id, for warming up last-winner placeholders on startup. */
    suspend fun latestByCrate(crateIds: Collection<String>): Map<String, HistoryRecord> = dbTransaction {
        if (crateIds.isEmpty()) return@dbTransaction emptyMap()
        val result = LinkedHashMap<String, HistoryRecord>(crateIds.size)
        for (crateId in crateIds) {
            val clean = crateId.lowercase()
            val row = HistoryTable.selectAll()
                .where { HistoryTable.crateId eq clean }
                .orderBy(HistoryTable.id, SortOrder.DESC)
                .limit(1)
                .singleOrNull()
            if (row != null) result[clean] = row.toRecord()
        }
        result
    }

    /** One place on a crate opening leaderboard. */
    data class TopOpener(val player: UUID, val playerName: String, val opens: Long)

    private fun windowCondition(crateId: String?, window: Window): Op<Boolean> {
        var cond: Op<Boolean> = Op.TRUE
        if (crateId != null) cond = cond and (HistoryTable.crateId eq crateId.lowercase())
        if (window.from > Long.MIN_VALUE) cond = cond and (HistoryTable.openedAt greaterEq window.from)
        if (window.until < Long.MAX_VALUE) cond = cond and (HistoryTable.openedAt less window.until)
        return cond
    }

    /** Top openers for [crateId] (or all crates when null) inside [window], ordered by opens descending. */
    suspend fun topOpeners(crateId: String?, window: Window, limit: Int): List<TopOpener> = dbTransaction {
        val opensExpr = HistoryTable.id.count()
        val nameExpr = HistoryTable.playerName.max()
        val cond = windowCondition(crateId, window)
        HistoryTable.select(HistoryTable.player, nameExpr, opensExpr)
            .where { cond }
            .groupBy(HistoryTable.player)
            .orderBy(opensExpr to SortOrder.DESC, nameExpr to SortOrder.ASC)
            .limit(limit.coerceIn(1, 200))
            .map { row ->
                TopOpener(
                    player = row[HistoryTable.player].toJavaUuid(),
                    playerName = row[nameExpr] ?: "Unknown",
                    opens = row[opensExpr],
                )
            }
    }

    /** Top openers for every [Period] on [clock] at [now]. */
    suspend fun allTops(
        crateId: String?,
        limit: Int,
        clock: PeriodClock,
        now: Long = System.currentTimeMillis(),
    ): Map<Period, List<TopOpener>> = dbTransaction {
        val opensExpr = HistoryTable.id.count()
        val nameExpr = HistoryTable.playerName.max()
        val cap = limit.coerceIn(1, 200)
        Period.entries.associateWith { period ->
            val cond = windowCondition(crateId, clock.window(period, now))
            HistoryTable.select(HistoryTable.player, nameExpr, opensExpr)
                .where { cond }
                .groupBy(HistoryTable.player)
                .orderBy(opensExpr to SortOrder.DESC, nameExpr to SortOrder.ASC)
                .limit(cap)
                .map { row ->
                    TopOpener(
                        player = row[HistoryTable.player].toJavaUuid(),
                        playerName = row[nameExpr] ?: "Unknown",
                        opens = row[opensExpr],
                    )
                }
        }
    }

    /** Total opens by [player] for [crateId] (or all crates when null) within [window]. */
    suspend fun playerOpens(player: UUID, crateId: String?, window: Window): Long = dbTransaction {
        val cond = (HistoryTable.player eq player.toKotlinUuid()) and windowCondition(crateId, window)
        HistoryTable.select(HistoryTable.id).where { cond }.count()
    }
}

/** Database operations for per-player and global reward win limits (`max-wins` / `global-max-wins`). */
object RewardWinsRepository {
    /** Sentinel UUID storing server-wide win totals in [RewardWinsTable]. */
    val GLOBAL_PLAYER: UUID = UUID(0L, 0L)

    suspend fun ofPlayer(player: UUID): Map<Pair<String, String>, Int> = dbTransaction {
        RewardWinsTable.selectAll()
            .where { RewardWinsTable.player eq player.toKotlinUuid() }
            .associate { (it[RewardWinsTable.crateId] to it[RewardWinsTable.rewardId]) to it[RewardWinsTable.wins] }
    }

    suspend fun allGlobal(): Map<Pair<String, String>, Int> = ofPlayer(GLOBAL_PLAYER)

    private fun JdbcTransaction.addWins(player: UUID, crateId: String, rewardId: String, delta: Int) {
        if (delta <= 0) return
        val id = player.toKotlinUuid()
        // Try atomic UPDATE first to avoid InnoDB insertIgnore S->X gap-lock deadlocks on existing rows.
        val updated = RewardWinsTable.update({
            (RewardWinsTable.player eq id) and
                (RewardWinsTable.crateId eq crateId) and
                (RewardWinsTable.rewardId eq rewardId) and
                (RewardWinsTable.wins lessEq Int.MAX_VALUE - delta)
        }) {
            it[wins] = wins + delta
        }
        if (updated > 0) return

        val inserted = RewardWinsTable.insertIgnore {
            it[RewardWinsTable.player] = id
            it[RewardWinsTable.crateId] = crateId
            it[RewardWinsTable.rewardId] = rewardId
            it[wins] = delta
        }.insertedCount
        if (inserted > 0) return

        val retried = RewardWinsTable.update({
            (RewardWinsTable.player eq id) and
                (RewardWinsTable.crateId eq crateId) and
                (RewardWinsTable.rewardId eq rewardId) and
                (RewardWinsTable.wins lessEq Int.MAX_VALUE - delta)
        }) {
            it[wins] = wins + delta
        }
        if (retried == 0) {
            RewardWinsTable.update({
                (RewardWinsTable.player eq id) and
                    (RewardWinsTable.crateId eq crateId) and
                    (RewardWinsTable.rewardId eq rewardId)
            }) {
                it[wins] = Int.MAX_VALUE
            }
        }
    }

    /** Atomically increments both [player]'s win counters and the server-wide [GLOBAL_PLAYER] counters for [rewardCounts]. */
    suspend fun increment(player: UUID, crateId: String, rewardCounts: Map<String, Int>) {
        if (rewardCounts.isEmpty()) return
        val cleanCrate = crateId.lowercase()
        dbTransaction {
            for ([rewardId, delta] in rewardCounts) {
                if (delta <= 0) continue
                addWins(player, cleanCrate, rewardId, delta)
                addWins(GLOBAL_PLAYER, cleanCrate, rewardId, delta)
            }
        }
    }

    /** Clears per-player win counters for [player] (does not alter global server-wide caps). */
    suspend fun resetPlayer(player: UUID, crateId: String? = null, rewardId: String? = null): Int = dbTransaction {
        var cond: Op<Boolean> = RewardWinsTable.player eq player.toKotlinUuid()
        if (crateId != null) cond = cond and (RewardWinsTable.crateId eq crateId.lowercase())
        if (rewardId != null) cond = cond and (RewardWinsTable.rewardId eq rewardId)
        RewardWinsTable.deleteWhere { cond }
    }

    /** Clears all player and global win counters matching optional [crateId] and [rewardId]. */
    suspend fun resetAll(crateId: String? = null, rewardId: String? = null): Int = dbTransaction {
        var cond: Op<Boolean> = Op.TRUE
        if (crateId != null) cond = cond and (RewardWinsTable.crateId eq crateId.lowercase())
        if (rewardId != null) cond = cond and (RewardWinsTable.rewardId eq rewardId)
        RewardWinsTable.deleteWhere { cond }
    }

    /** Clears only non-global player rows (useful if resetting player caps while preserving global counts). */
    suspend fun resetAllPlayersOnly(crateId: String? = null, rewardId: String? = null): Int = dbTransaction {
        var cond: Op<Boolean> = RewardWinsTable.player neq GLOBAL_PLAYER.toKotlinUuid()
        if (crateId != null) cond = cond and (RewardWinsTable.crateId eq crateId.lowercase())
        if (rewardId != null) cond = cond and (RewardWinsTable.rewardId eq rewardId)
        RewardWinsTable.deleteWhere { cond }
    }
}

/** One persisted reward waiting to be delivered when a player joins or respawns. */
data class PendingRewardRecord(
    val id: Long,
    val player: UUID,
    val crateId: String,
    val rewardId: String,
    val createdAt: Long,
)

/** Database operations for disconnect/death/shutdown-safe pending crate rewards. */
object PendingRewardRepository {
    private fun ResultRow.toRecord() = PendingRewardRecord(
        id = this[PendingRewardTable.id].value,
        player = this[PendingRewardTable.player].toJavaUuid(),
        crateId = this[PendingRewardTable.crateId],
        rewardId = this[PendingRewardTable.rewardId],
        createdAt = this[PendingRewardTable.createdAt],
    )

    /** Persists [rewardIds] won from [crateId] for [player] to be delivered on next join or respawn. */
    suspend fun queue(
        player: UUID,
        crateId: String,
        rewardIds: List<String>,
        now: Long = System.currentTimeMillis(),
    ): Int {
        if (rewardIds.isEmpty()) return 0
        val playerUuid = player.toKotlinUuid()
        val cleanCrate = crateId.lowercase()
        return dbTransaction {
            PendingRewardTable.batchInsert(rewardIds, shouldReturnGeneratedValues = false) { rewardId ->
                this[PendingRewardTable.player] = playerUuid
                this[PendingRewardTable.crateId] = cleanCrate
                this[PendingRewardTable.rewardId] = rewardId.take(128)
                this[PendingRewardTable.createdAt] = now
            }.size
        }
    }

    /** Re-queues already constructed `(crateId, rewardId)` pairs (e.g. if the player disconnected again before delivery). */
    suspend fun queuePairs(
        player: UUID,
        entries: List<Pair<String, String>>,
        now: Long = System.currentTimeMillis(),
    ): Int {
        if (entries.isEmpty()) return 0
        val playerUuid = player.toKotlinUuid()
        return dbTransaction {
            PendingRewardTable.batchInsert(entries, shouldReturnGeneratedValues = false) { [crateId, rewardId] ->
                this[PendingRewardTable.player] = playerUuid
                this[PendingRewardTable.crateId] = crateId.lowercase()
                this[PendingRewardTable.rewardId] = rewardId.take(128)
                this[PendingRewardTable.createdAt] = now
            }.size
        }
    }

    /**
     * Atomically reads and removes all pending rewards for [player].
     * Each row is deleted individually by primary key and included only when `DELETE` affected 1 row, so concurrent
     * joins across servers sharing a MariaDB/MySQL database cannot double-deliver the same row.
     */
    suspend fun takeAll(player: UUID): List<PendingRewardRecord> = dbTransaction {
        val playerUuid = player.toKotlinUuid()
        val rows = PendingRewardTable.selectAll()
            .where { PendingRewardTable.player eq playerUuid }
            .orderBy(PendingRewardTable.id, SortOrder.ASC)
            .map { it.toRecord() }
        if (rows.isEmpty()) return@dbTransaction emptyList()
        rows.filter { row ->
            PendingRewardTable.deleteWhere { PendingRewardTable.id eq row.id } == 1
        }
    }

    suspend fun count(player: UUID): Int = dbTransaction {
        PendingRewardTable.selectAll()
            .where { PendingRewardTable.player eq player.toKotlinUuid() }
            .count()
            .toInt()
    }
}
