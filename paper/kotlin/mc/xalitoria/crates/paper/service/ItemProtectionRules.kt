package mc.xalitoria.crates.paper.service

import mc.xalitoria.crates.paper.data.model.ItemProtectionConfig
import java.util.UUID

/** Whether a carried protected item is a physical key or a physical crate item. */
enum class ProtectedItemKind {
    KEY,
    CRATE,
}

/** One physical key or crate item found directly on a dropped stack or inside a shulker box / bundle. */
data class CarriedEntry(
    val kind: ProtectedItemKind,
    val crateId: String,
    val amount: Int,
    val serial: UUID?,
    val protection: ItemProtectionConfig,
)

/** Snapshot of a player death used to attribute death-dropped items (which carry no thrower) on Folia. */
data class RecentDeath(
    val playerId: UUID,
    val world: String,
    val x: Double,
    val y: Double,
    val z: Double,
    val atMs: Long,
)

/**
 * Pure, server-free rules for physical key and crate ground-item protection (damage filtering, multi-item container
 * policy merging, void landing-spot search, and death-drop attribution).
 */
object ItemProtectionRules {
    /** How often tracked items with `void-rescue` are checked for falling below the world's minimum height. */
    const val VOID_CHECK_TICKS = 5L

    /** Maximum container nesting inspected for shulker boxes and bundles carrying keys or crates. */
    const val MAX_CONTAINER_DEPTH = 2

    /** Maximum squared distance from a player's death position to attribute a thrower-less death drop. */
    const val DEATH_DROP_RADIUS_SQUARED = 4.0 * 4.0

    /** How long a recorded death remains eligible to attribute newly spawned death drops. */
    const val DEATH_ATTRIBUTION_MS = 1_000L

    /** How long rescued entity/serial ids are remembered to guard against duplicate void-rescue events. */
    const val RESCUE_MEMORY_MS = 60_000L

    /** Combines protection policies across all carried keys/crates (e.g. inside a shulker box or bundle). */
    fun effectiveProtection(entries: List<CarriedEntry>): ItemProtectionConfig {
        var combined = ItemProtectionConfig.NONE
        for (entry in entries) combined += entry.protection
        return combined
    }

    /**
     * Whether damage to a dropped item should be cancelled.
     * `VOID` is handled by void rescue, and `KILL` (`/kill`) lets staff intentionally clear items.
     */
    fun shouldCancelDamage(protection: ItemProtectionConfig, isVoid: Boolean, isKill: Boolean): Boolean =
        protection.invulnerable && !isVoid && !isKill

    /**
     * Finds the lowest safe landing Y coordinate in a column `[minY, maxY)`: a solid floor at `y` with two non-solid,
     * non-hazardous spaces above it (`y + 1` and `y + 2`). Searching upward from `minY` avoids landing on the Nether's
     * bedrock roof. Returns `y + 1` (the resting Y), or `null` when the column has no safe floor (e.g. the End void).
     */
    fun findLandingY(
        minY: Int,
        maxY: Int,
        isSolid: (Int) -> Boolean,
        isHazardous: (Int) -> Boolean,
    ): Int? {
        for (y in minY until maxY - 2) {
            if (!isSolid(y)) continue
            val above = y + 1
            val head = y + 2
            if (!isSolid(above) && !isSolid(head) && !isHazardous(above) && !isHazardous(head)) {
                return above
            }
        }
        return null
    }

    /**
     * Finds the closest non-expired player death in [world] within [DEATH_DROP_RADIUS_SQUARED] of `([x], [y], [z])`.
     */
    fun matchRecentDeath(
        deaths: Collection<RecentDeath>,
        world: String,
        x: Double,
        y: Double,
        z: Double,
        nowMs: Long,
    ): UUID? {
        var bestId: UUID? = null
        var bestDistSq = DEATH_DROP_RADIUS_SQUARED
        for (death in deaths) {
            if (nowMs - death.atMs > DEATH_ATTRIBUTION_MS) continue
            if (death.world != world) continue
            val dx = death.x - x
            val dy = death.y - y
            val dz = death.z - z
            val distSq = dx * dx + dy * dy + dz * dz
            if (distSq <= bestDistSq) {
                bestDistSq = distSq
                bestId = death.playerId
            }
        }
        return bestId
    }

    /** Short human-readable summary of an [ItemProtectionConfig] for `/xalicrates info` and the in-game editor. */
    fun describe(protection: ItemProtectionConfig): String {
        if (!protection.anyEnabled) return "off"
        val parts = mutableListOf<String>()
        if (protection.invulnerable) parts.add("invulnerable")
        if (protection.noDespawn) parts.add("no-despawn")
        if (protection.voidRescue) parts.add("void-rescue")
        return parts.joinToString(", ")
    }
}
