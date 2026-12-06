package mc.xalitoria.crates.paper.data.db.tables

import mc.xalitoria.crates.paper.data.db.DatabaseManager
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.dao.id.LongIdTable

/** Placed crates in worlds (static, dynamic, or lucky chests). */
object PlacedCrateTable : LongIdTable(DatabaseManager.tableName("placed")) {
    val world = varchar("world", 128)
    val x = integer("x")
    val y = integer("y")
    val z = integer("z")
    val crateId = varchar("crate_id", 64).index()
    val placedAt = long("placed_at")
    val expiresAt = long("expires_at").default(0L)

    init {
        uniqueIndex(world, x, y, z)
    }
}

/** Virtual keys and virtual crates held by a player per crate id. */
object VirtualBalanceTable : Table(DatabaseManager.tableName("virtual")) {
    val player = uuid("player")
    val crateId = varchar("crate_id", 64)
    val keys = integer("keys").default(0)
    val crates = integer("crates").default(0)

    override val primaryKey = PrimaryKey(player, crateId)
}

/** Active crate cooldowns (locationKey is empty string for per-crate cooldowns, or `world:x:y:z` for per-location). */
object CooldownTable : Table(DatabaseManager.tableName("cooldowns")) {
    val player = uuid("player")
    val crateId = varchar("crate_id", 64)
    val locationKey = varchar("location_key", 192).default("")
    val expiresAt = long("expires_at").index()

    override val primaryKey = PrimaryKey(player, crateId, locationKey)
}

/** Crate opening audit log / player history. */
object HistoryTable : LongIdTable(DatabaseManager.tableName("history")) {
    val player = uuid("player")
    val playerName = varchar("player_name", 32)
    val crateId = varchar("crate_id", 64).index()
    val rewards = text("rewards")
    val openedAt = long("opened_at").index()
    val virtual = bool("virtual").default(false)

    init {
        index(false, player, id)
    }
}

/** What has become of one physical key. Only an [ACTIVE] key can be used. */
enum class KeyState {
    ACTIVE,

    /** Used to open a crate. */
    OPENED,

    /** Put into virtual storage. */
    DEPOSITED,

    /** Removed by staff with `take`. */
    TAKEN,

    /** Turned into a virtual key because the item could not be handed over or back. */
    CONVERTED,

    /** Canceled by staff with `revoke`. */
    REVOKED,
}

/**
 * Every physical key ever made, one row per item. The row, not the item, says whether a key can still be used: an item is
 * only a copy of the serial, and the first use of a serial is the only one.
 */
object PhysicalKeyTable : Table(DatabaseManager.tableName("keys")) {
    val serial = uuid("serial")
    val crateId = varchar("crate_id", 64)
    val state = enumerationByName<KeyState>("state", 16)
    val issuedTo = uuid("issued_to")
    val issuedToName = varchar("issued_to_name", 32)
    val issuedBy = varchar("issued_by", 64)
    val issuedAt = long("issued_at")
    val usedBy = uuid("used_by").nullable()
    val usedByName = varchar("used_by_name", 32).nullable()
    val usedAt = long("used_at").default(0L)

    override val primaryKey = PrimaryKey(serial)

    init {
        index(false, issuedTo, issuedAt)
    }
}

/**
 * Rewards won during an opening whose player disconnected, died, or experienced a server restart before delivery.
 * Atomically claimed and delivered on the player's next join or respawn so no reward is ever dropped on the ground or lost.
 */
object PendingRewardTable : LongIdTable(DatabaseManager.tableName("pending_rewards")) {
    val player = uuid("player").index()
    val crateId = varchar("crate_id", 64)
    val rewardId = varchar("reward_id", 128)
    val createdAt = long("created_at")
}

/**
 * Per-player and global (`UUID(0, 0)`) reward win counters enforcing `max-wins` and `global-max-wins`.
 */
object RewardWinsTable : Table(DatabaseManager.tableName("reward_wins")) {
    val player = uuid("player")
    val crateId = varchar("crate_id", 64)
    val rewardId = varchar("reward_id", 128)
    val wins = integer("wins").default(0)

    override val primaryKey = PrimaryKey(player, crateId, rewardId)
}
