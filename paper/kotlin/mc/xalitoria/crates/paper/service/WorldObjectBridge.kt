package mc.xalitoria.crates.paper.service

import mc.xalitoria.crates.paper.data.db.repository.BlockPos
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/**
 * Isolated bridge for optional custom world objects (such as Nexo furniture and custom blocks) so core services,
 * listeners, and commands never load optional plugin classes unless those plugins are enabled.
 */
interface WorldObjectBridge {
    /**
     * Resolves a placed crate linked to the same custom object (for example a multi-barrier Nexo furniture) as
     * [location], calling [lookup] with the furniture's canonical base block first and falling back to its barrier
     * hitbox positions.
     */
    fun <T> findLinked(location: Location, lookup: (BlockPos) -> T?): T?

    /**
     * If [location] belongs to a multi-block furniture, returns the furniture's canonical base location; otherwise `null`.
     */
    fun canonicalLocation(location: Location): Location?

    /**
     * Returns the canonical block location of the furniture [player] is looking at within [maxDistance] blocks, or
     * `null` if [player] is not aiming at a furniture (or a closer solid non-furniture block is in front of it).
     */
    fun targetFurnitureLocation(player: Player, maxDistance: Double = 6.0): Location?

    /**
     * Whether [item] is a placeable custom furniture or custom block item, even when its underlying Bukkit material is
     * not a block (for example `PAPER` with a Nexo furniture mechanic).
     */
    fun isPlaceableItem(item: ItemStack): Boolean

    /**
     * Whether a custom furniture or custom block already occupies [location] (safe during chunk load before packet
     * hitbox maps finish registering).
     */
    fun isCustomObjectAt(location: Location): Boolean

    /**
     * Places the custom furniture or custom block identified by [materialSpec] (such as `nexo:lucky_crate`) at
     * [location]. Returns `true` when [materialSpec] matched a known custom object.
     */
    fun placeForMaterial(materialSpec: String, location: Location): Boolean

    /**
     * Removes any custom furniture or custom block occupying [location] without dropping loot. Returns `true` if removed.
     */
    fun removeAt(location: Location): Boolean
}

/**
 * Pure multi-block lookup helpers for resolving placed crates across furniture hitboxes without touching Bukkit or
 * optional plugin runtimes.
 */
object PlacedLookup {
    /**
     * Resolves a placed crate at [pos] in [placed]: checks [pos] directly first, then delegates to [resolveLinked]
     * when [pos] is not directly indexed.
     */
    fun <T> find(
        pos: BlockPos,
        placed: Map<BlockPos, T>,
        resolveLinked: ((BlockPos) -> T?) -> T? = { null },
    ): T? {
        if (placed.isEmpty()) return null
        placed[pos]?.let { return it }
        return resolveLinked { candidate -> placed[candidate] }
    }

    /**
     * Resolves a placed crate attached to a furniture whose canonical origin is [base] and whose barrier hitboxes
     * occupy [barriers]. Checks [base] first (O(1) fast path for anchored furniture crates) before scanning [barriers]
     * (so crates previously saved on any single barrier still resolve from every barrier).
     */
    fun <T> findInFurniture(
        base: BlockPos,
        barriers: Iterable<BlockPos>,
        lookup: (BlockPos) -> T?,
    ): T? {
        lookup(base)?.let { return it }
        for (barrier in barriers) {
            if (barrier == base) continue
            lookup(barrier)?.let { return it }
        }
        return null
    }

    /** Extracts `<id>` from a `nexo:<id>` item spec (case-insensitive prefix), or `null` otherwise. */
    fun nexoItemId(spec: String): String? {
        val trimmed = spec.trim()
        if (!trimmed.startsWith("nexo:", ignoreCase = true)) return null
        return trimmed.substringAfter(':').trim().takeIf { it.isNotEmpty() }
    }
}
