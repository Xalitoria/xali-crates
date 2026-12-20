package mc.xalitoria.crates.paper.data.db.repository

import mc.xalitoria.crates.paper.data.db.DatabaseManager.dbTransaction
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository.addKeys
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository.removeKeys
import mc.xalitoria.crates.paper.data.db.tables.KeyState
import mc.xalitoria.crates.paper.data.db.tables.PhysicalKeyTable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.JdbcTransaction
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.uuid.toJavaUuid
import kotlin.uuid.toKotlinUuid

/** The player a key is made for or used by. */
data class KeyUser(val id: UUID, val name: String)

/** One row of the key ledger. */
data class KeyRecord(
    val serial: UUID,
    val crateId: String,
    val state: KeyState,
    val issuedTo: UUID,
    val issuedToName: String,
    val issuedBy: String,
    val issuedAt: Long,
    val usedBy: UUID?,
    val usedByName: String?,
    val usedAt: Long,
)

/** Why a key item could not be used. */
enum class KeyRejection {
    /** No key with this serial was ever made. */
    UNKNOWN,

    /** The serial is a key of another crate than the item says. */
    WRONG_CRATE,

    /** The serial was used before: the item is a copy. */
    USED,

    /** Staff canceled this key. */
    REVOKED,
}

/** One physical key serial rejected during a spend attempt, with its [reason] and optional DB [record]. */
data class RejectedKey(val serial: UUID, val reason: KeyRejection, val record: KeyRecord?)

/** Partitioned outcome of [PhysicalKeyRepository.spend], separating [spent] serials from [rejected] ones. */
data class SpendResult(val spent: List<UUID>, val rejected: List<RejectedKey>)

/**
 * The ledger of physical keys. Using a key is one conditional `UPDATE` of an [KeyState.ACTIVE] row, so of every copy of an
 * item, on this server or another that shares the database, exactly one is let through. Whatever moves keys between items
 * and virtual balances does both in one transaction.
 */
object PhysicalKeyRepository {
    private fun ResultRow.toRecord() = KeyRecord(
        serial = this[PhysicalKeyTable.serial].toJavaUuid(),
        crateId = this[PhysicalKeyTable.crateId],
        state = this[PhysicalKeyTable.state],
        issuedTo = this[PhysicalKeyTable.issuedTo].toJavaUuid(),
        issuedToName = this[PhysicalKeyTable.issuedToName],
        issuedBy = this[PhysicalKeyTable.issuedBy],
        issuedAt = this[PhysicalKeyTable.issuedAt],
        usedBy = this[PhysicalKeyTable.usedBy]?.toJavaUuid(),
        usedByName = this[PhysicalKeyTable.usedByName],
        usedAt = this[PhysicalKeyTable.usedAt],
    )

    private fun JdbcTransaction.insert(crateId: String, owner: KeyUser, issuedBy: String, amount: Int, now: Long): List<UUID> {
        val serials = List(amount) { UUID.randomUUID() }
        PhysicalKeyTable.batchInsert(serials, shouldReturnGeneratedValues = false) { serial ->
            this[PhysicalKeyTable.serial] = serial.toKotlinUuid()
            this[PhysicalKeyTable.crateId] = crateId
            this[PhysicalKeyTable.state] = KeyState.ACTIVE
            this[PhysicalKeyTable.issuedTo] = owner.id.toKotlinUuid()
            this[PhysicalKeyTable.issuedToName] = owner.name.take(32)
            this[PhysicalKeyTable.issuedBy] = issuedBy.take(64)
            this[PhysicalKeyTable.issuedAt] = now
        }
        return serials
    }

    private fun JdbcTransaction.read(serial: UUID): KeyRecord? =
        PhysicalKeyTable.selectAll().where { PhysicalKeyTable.serial eq serial.toKotlinUuid() }.singleOrNull()?.toRecord()

    private const val CHUNK_SIZE = 500

    private fun JdbcTransaction.use(serials: List<UUID>, crateId: String, by: KeyUser, state: KeyState, now: Long): SpendResult {
        require(state != KeyState.ACTIVE) { "a key is not used by making it active" }
        if (serials.isEmpty()) return SpendResult([], [])
        val spent = mutableListOf<UUID>()
        val rejected = mutableListOf<RejectedKey>()
        val byUuid = by.id.toKotlinUuid()
        val byName = by.name.take(32)
        if (serials.size > 1 && serials.toSet().size == serials.size) {
            // Fast batch path for distinct serials (the common case for batch opens and deposits).
            for (chunk in serials.chunked(CHUNK_SIZE)) {
                val kotlinIds = chunk.map { it.toKotlinUuid() }
                val before = PhysicalKeyTable.selectAll()
                    .where { PhysicalKeyTable.serial inList kotlinIds }
                    .associate { row ->
                        val rec = row.toRecord()
                        rec.serial to rec
                    }
                val activeSerials = ArrayList<UUID>(chunk.size)
                val preRejected = HashMap<UUID, RejectedKey>()
                for (serial in chunk) {
                    val record = before[serial]
                    if (record != null && record.crateId == crateId && record.state == KeyState.ACTIVE) {
                        activeSerials.add(serial)
                    } else {
                        val reason = when {
                            record == null -> KeyRejection.UNKNOWN
                            record.crateId != crateId -> KeyRejection.WRONG_CRATE
                            record.state == KeyState.REVOKED -> KeyRejection.REVOKED
                            else -> KeyRejection.USED
                        }
                        preRejected[serial] = RejectedKey(serial, reason, record)
                    }
                }
                val activeKotlinIds = activeSerials.map { it.toKotlinUuid() }
                val updated = if (activeKotlinIds.isEmpty()) 0 else PhysicalKeyTable.update({
                    (PhysicalKeyTable.serial inList activeKotlinIds) and
                        (PhysicalKeyTable.crateId eq crateId) and
                        (PhysicalKeyTable.state eq KeyState.ACTIVE)
                }) {
                    it[PhysicalKeyTable.state] = state
                    it[usedBy] = byUuid
                    it[usedByName] = byName
                    it[usedAt] = now
                }
                if (updated == activeSerials.size) {
                    for (serial in chunk) {
                        val rej = preRejected[serial]
                        if (rej != null) rejected.add(rej) else spent.add(serial)
                    }
                    continue
                }
                // A concurrent transaction raced on one of activeSerials between SELECT and UPDATE.
                val after = PhysicalKeyTable.selectAll()
                    .where { PhysicalKeyTable.serial inList activeKotlinIds }
                    .associate { row ->
                        val rec = row.toRecord()
                        rec.serial to rec
                    }
                var remainingSpent = updated
                for (serial in chunk) {
                    val pre = preRejected[serial]
                    if (pre != null) {
                        rejected.add(pre)
                        continue
                    }
                    val record = after[serial]
                    if (remainingSpent > 0 && record != null && record.crateId == crateId &&
                        record.state == state && record.usedBy == by.id && record.usedAt == now
                    ) {
                        spent.add(serial)
                        remainingSpent--
                    } else {
                        val reason = when {
                            record == null -> KeyRejection.UNKNOWN
                            record.crateId != crateId -> KeyRejection.WRONG_CRATE
                            record.state == KeyState.REVOKED -> KeyRejection.REVOKED
                            else -> KeyRejection.USED
                        }
                        rejected.add(RejectedKey(serial, reason, record))
                    }
                }
            }
            return SpendResult(spent, rejected)
        }
        for (serial in serials) {
            val updated = PhysicalKeyTable.update({
                (PhysicalKeyTable.serial eq serial.toKotlinUuid()) and
                    (PhysicalKeyTable.crateId eq crateId) and
                    (PhysicalKeyTable.state eq KeyState.ACTIVE)
            }) {
                it[PhysicalKeyTable.state] = state
                it[usedBy] = byUuid
                it[usedByName] = byName
                it[usedAt] = now
            }
            if (updated == 1) {
                spent.add(serial)
                continue
            }
            val record = read(serial)
            val reason = when {
                record == null -> KeyRejection.UNKNOWN
                record.crateId != crateId -> KeyRejection.WRONG_CRATE
                record.state == KeyState.REVOKED -> KeyRejection.REVOKED
                else -> KeyRejection.USED
            }
            rejected.add(RejectedKey(serial, reason, record))
        }
        return SpendResult(spent, rejected)
    }

    /** Records [amount] new keys and, in the same transaction, gives [virtual] keys that no item is made for. */
    suspend fun issue(
        crateId: String,
        owner: KeyUser,
        issuedBy: String,
        amount: Int,
        virtual: Int = 0,
        now: Long = System.currentTimeMillis(),
    ): List<UUID> {
        require(amount >= 0 && virtual >= 0) { "amounts must not be negative" }
        return dbTransaction {
            if (virtual > 0) addKeys(owner.id, crateId, virtual)
            if (amount > 0) insert(crateId, owner, issuedBy, amount, now) else []
        }
    }

    /** Takes up to [want] virtual keys from [owner] and records that many physical ones in their place. */
    suspend fun claim(owner: KeyUser, crateId: String, want: Int, now: Long = System.currentTimeMillis()): List<UUID> {
        require(want >= 1) { "want must be >= 1" }
        return dbTransaction {
            val taken = removeKeys(owner.id, crateId, want)
            if (taken > 0) insert(crateId, owner, "claim", taken, now) else []
        }
    }

    /** Uses up each of [serials] that is still an active key of [crateId], and says why the others were refused. */
    suspend fun spend(
        serials: List<UUID>,
        crateId: String,
        by: KeyUser,
        state: KeyState = KeyState.OPENED,
        now: Long = System.currentTimeMillis(),
    ): SpendResult = dbTransaction { use(serials, crateId, by, state, now) }

    /** Moves physical keys into virtual storage: the good serials and [untracked] keys without one become virtual keys. */
    suspend fun deposit(serials: List<UUID>, crateId: String, by: KeyUser, untracked: Int = 0, now: Long = System.currentTimeMillis()): SpendResult =
        dbTransaction {
            val result = use(serials, crateId, by, KeyState.DEPOSITED, now)
            val credit = result.spent.size + untracked
            if (credit > 0) addKeys(by.id, crateId, credit)
            result
        }

    /** Sentinel passed as `expectedUsedAt` when only `ACTIVE` keys may be converted to virtual storage (never `OPENED`/`TAKEN`). */
    const val ACTIVE_ONLY: Long = 0L

    private val lastTimestamp = AtomicLong(0L)

    /** Monotonically increasing timestamp used to scope per-operation `spend()` + rollback pairs against concurrent spends. */
    fun nextTimestamp(): Long = lastTimestamp.updateAndGet { prev -> maxOf(System.currentTimeMillis(), prev + 1L) }

    /** Makes keys that [by] opened a crate with, or had taken, usable again: for a use that came to nothing. */
    suspend fun restore(serials: List<UUID>, by: UUID, expectedUsedAt: Long? = null): Int {
        if (serials.isEmpty() || expectedUsedAt == ACTIVE_ONLY) return 0
        return dbTransaction {
            val byUuid = by.toKotlinUuid()
            var total = 0
            for (chunk in serials.chunked(CHUNK_SIZE)) {
                total += PhysicalKeyTable.update({
                    val base = (PhysicalKeyTable.serial inList chunk.map { it.toKotlinUuid() }) and
                        (PhysicalKeyTable.usedBy eq byUuid) and
                        (PhysicalKeyTable.state inList [KeyState.OPENED, KeyState.TAKEN])
                    if (expectedUsedAt != null) base and (PhysicalKeyTable.usedAt eq expectedUsedAt) else base
                }) {
                    it[state] = KeyState.ACTIVE
                    it[usedBy] = null
                    it[usedByName] = null
                    it[usedAt] = 0L
                }
            }
            total
        }
    }

    /**
     * Turns keys whose items [player] no longer has, because they could not be handed over or back, into virtual keys. A
     * serial counts once: one that is already converted, or was used by someone else, gives nothing.
     */
    suspend fun convertToVirtual(
        player: UUID,
        crateId: String,
        serials: List<UUID>,
        untracked: Int = 0,
        expectedUsedAt: Long? = null,
    ): Int = dbTransaction {
        var converted = untracked
        val playerUuid = player.toKotlinUuid()
        for (chunk in serials.distinct().chunked(CHUNK_SIZE)) {
            converted += PhysicalKeyTable.update({
                val serialsMatch = (PhysicalKeyTable.serial inList chunk.map { it.toKotlinUuid() }) and
                    (PhysicalKeyTable.crateId eq crateId)
                val stateMatch = when (expectedUsedAt) {
                    ACTIVE_ONLY -> PhysicalKeyTable.state eq KeyState.ACTIVE
                    null -> (PhysicalKeyTable.state eq KeyState.ACTIVE) or
                        ((PhysicalKeyTable.state inList [KeyState.OPENED, KeyState.TAKEN]) and (PhysicalKeyTable.usedBy eq playerUuid))
                    else -> (PhysicalKeyTable.state eq KeyState.ACTIVE) or
                        (
                            (PhysicalKeyTable.state inList [KeyState.OPENED, KeyState.TAKEN]) and
                                (PhysicalKeyTable.usedBy eq playerUuid) and
                                (PhysicalKeyTable.usedAt eq expectedUsedAt)
                        )
                }
                serialsMatch and stateMatch
            }) {
                it[state] = KeyState.CONVERTED
            }
        }
        if (converted > 0) addKeys(player, crateId, converted)
        converted
    }

    /**
     * Atomically rescues an active physical key that fell into the void by converting its serial to a virtual key for
     * [holder] (whoever threw or died with it), falling back to the original issuer recipient when [holder] is null.
     *
     * @return the player UUID credited with the virtual key, or null if the serial is unknown, for another crate, or no longer active
     */
    suspend fun rescueToVirtual(serial: UUID, crateId: String, holder: UUID?, now: Long = System.currentTimeMillis()): UUID? = dbTransaction {
        val record = read(serial) ?: return@dbTransaction null
        if (record.crateId != crateId || record.state != KeyState.ACTIVE) return@dbTransaction null
        val recipient = holder ?: record.issuedTo
        val updated = PhysicalKeyTable.update({
            (PhysicalKeyTable.serial eq serial.toKotlinUuid()) and
                (PhysicalKeyTable.crateId eq crateId) and
                (PhysicalKeyTable.state eq KeyState.ACTIVE)
        }) {
            it[state] = KeyState.CONVERTED
            it[usedBy] = recipient.toKotlinUuid()
            it[usedByName] = "void-rescue"
            it[usedAt] = now
        }
        if (updated == 1) {
            addKeys(recipient, crateId, 1)
            recipient
        } else {
            null
        }
    }

    /** @return false when there is no such key or it can no longer be used anyway */
    suspend fun revoke(serial: UUID, by: String, now: Long = System.currentTimeMillis()): Boolean = dbTransaction {
        PhysicalKeyTable.update({ (PhysicalKeyTable.serial eq serial.toKotlinUuid()) and (PhysicalKeyTable.state eq KeyState.ACTIVE) }) {
            it[state] = KeyState.REVOKED
            it[usedByName] = by.take(32)
            it[usedAt] = now
        } == 1
    }

    suspend fun find(serial: UUID): KeyRecord? = dbTransaction { read(serial) }

    /**
     * Keys whose serial starts with [prefix] (hex digits and dashes), for looking one up by the short id on its item. The
     * search is a range over the serial's bytes, which every database compares the same way.
     */
    suspend fun findByPrefix(prefix: String, limit: Int = 5): List<KeyRecord> {
        val hex = prefix.lowercase().replace("-", "")
        if (hex.isEmpty() || hex.length > 32 || hex.any { it !in "0123456789abcdef" }) return []
        fun bound(fill: Char) = hex.padEnd(32, fill).let { UUID.fromString("${it.take(8)}-${it.substring(8, 12)}-${it.substring(12, 16)}-${it.substring(16, 20)}-${it.substring(20)}") }
        return dbTransaction {
            PhysicalKeyTable.selectAll()
                .where { (PhysicalKeyTable.serial greaterEq bound('0').toKotlinUuid()) and (PhysicalKeyTable.serial lessEq bound('f').toKotlinUuid()) }
                .limit(limit)
                .map { it.toRecord() }
        }
    }

    /** The newest keys made for [player]. */
    suspend fun issuedTo(player: UUID, limit: Int = 20): List<KeyRecord> = dbTransaction {
        PhysicalKeyTable.selectAll()
            .where { PhysicalKeyTable.issuedTo eq player.toKotlinUuid() }
            .orderBy(PhysicalKeyTable.issuedAt, SortOrder.DESC)
            .limit(limit.coerceIn(1, 100))
            .map { it.toRecord() }
    }
}
