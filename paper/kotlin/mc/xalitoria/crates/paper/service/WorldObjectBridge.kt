package mc.xalitoria.crates.paper.service

import mc.xalitoria.crates.paper.data.db.repository.BlockPos
import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack

/**
 * Isolated bridge for optional custom world objects (such as Nexo and ItemsAdder furniture and custom blocks) so core
 * services, listeners, and commands never load optional plugin classes unless those plugins are enabled.
 */
interface WorldObjectBridge {
    /**
     * Resolves a placed crate linked to the same custom object (for example a multi-barrier Nexo or ItemsAdder
     * furniture) as [location], calling [lookup] with the furniture's canonical base block first and falling back to
     * its hitbox positions.
     */
    fun <T> findLinked(location: Location, lookup: (BlockPos) -> T?): T?

    /**
     * Resolves a placed crate linked to a custom furniture entity (for example an ItemsAdder `ArmorStand`/`ItemFrame`/
     * `ItemDisplay` or a Nexo `ItemDisplay`/hitbox entity).
     */
    fun <T> findLinkedEntity(entity: Entity, lookup: (BlockPos) -> T?): T? = null

    /**
     * If [location] belongs to a custom furniture, returns the furniture's canonical base location; otherwise `null`.
     */
    fun canonicalLocation(location: Location): Location?

    /**
     * Returns the canonical block location of the furniture [player] is looking at within [maxDistance] blocks, or
     * `null` if [player] is not aiming at a furniture (or a closer solid non-furniture block is in front of it).
     */
    fun targetFurnitureLocation(player: Player, maxDistance: Double = 6.0): Location?

    /**
     * Whether [item] is a placeable custom furniture or custom block item, even when its underlying Bukkit material is
     * not a block (for example `PAPER` with a Nexo or ItemsAdder furniture/block behaviour).
     */
    fun isPlaceableItem(item: ItemStack): Boolean

    /**
     * Whether this bridge handles placing [item] via its own custom block/furniture place event so vanilla
     * `BlockPlaceEvent` does not double-register or cancel the placement.
     */
    fun handlesCustomPlace(item: ItemStack): Boolean = isPlaceableItem(item)

    /**
     * Whether a custom furniture or custom block already occupies [location] (safe during chunk load before packet
     * hitbox maps finish registering).
     */
    fun isCustomObjectAt(location: Location): Boolean

    /**
     * Places the custom furniture or custom block identified by [materialSpec] (such as `nexo:lucky_crate` or
     * `itemsadder:my_ns:lucky_crate`) at [location]. When [allowFurniture] is `false` (such as during
     * `keep-block-consistent` restart/chunk-load reconciliation), entity-backed custom furniture is never respawned so
     * persisted world furniture is neither duplicated nor stripped of its rotation; only idempotent custom blocks may be
     * restored. Returns `true` when [materialSpec] matched a known custom object.
     */
    fun placeForMaterial(materialSpec: String, location: Location, allowFurniture: Boolean = true): Boolean

    /**
     * Removes any custom furniture or custom block occupying [location] without dropping loot. Returns `true` if removed.
     */
    fun removeAt(location: Location): Boolean
}

/**
 * Composes multiple enabled [WorldObjectBridge] implementations (for example when both Nexo and ItemsAdder are
 * installed on the same server) so every hook participates cleanly.
 */
class CompositeWorldObjectBridge(private val bridges: List<WorldObjectBridge>) : WorldObjectBridge {
    override fun <T> findLinked(location: Location, lookup: (BlockPos) -> T?): T? {
        for (bridge in bridges) {
            bridge.findLinked(location, lookup)?.let { return it }
        }
        return null
    }

    override fun <T> findLinkedEntity(entity: Entity, lookup: (BlockPos) -> T?): T? {
        for (bridge in bridges) {
            bridge.findLinkedEntity(entity, lookup)?.let { return it }
        }
        return null
    }

    override fun canonicalLocation(location: Location): Location? {
        for (bridge in bridges) {
            bridge.canonicalLocation(location)?.let { return it }
        }
        return null
    }

    override fun targetFurnitureLocation(player: Player, maxDistance: Double): Location? {
        val eye = player.eyeLocation
        var best: Location? = null
        var bestDistSq = Double.MAX_VALUE
        for (bridge in bridges) {
            val found = bridge.targetFurnitureLocation(player, maxDistance) ?: continue
            if (found.world != eye.world) {
                if (best == null) best = found
                continue
            }
            val distSq = found.distanceSquared(eye)
            if (distSq < bestDistSq) {
                bestDistSq = distSq
                best = found
            }
        }
        return best
    }

    override fun isPlaceableItem(item: ItemStack): Boolean = bridges.any { it.isPlaceableItem(item) }

    override fun handlesCustomPlace(item: ItemStack): Boolean = bridges.any { it.handlesCustomPlace(item) }

    override fun isCustomObjectAt(location: Location): Boolean = bridges.any { it.isCustomObjectAt(location) }

    override fun placeForMaterial(materialSpec: String, location: Location, allowFurniture: Boolean): Boolean =
        bridges.any { it.placeForMaterial(materialSpec, location, allowFurniture) }

    override fun removeAt(location: Location): Boolean = bridges.any { it.removeAt(location) }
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

    /**
     * Resolves a placed crate attached to a furniture anchored at [base] when the plugin does not expose a full
     * barrier-coordinate list: checks [base] first (O(1) fast path), then inspects only [nearbyPlaced] crate positions
     * in the same world and accepts the first whose [belongsToFurniture] predicate confirms membership in that furniture.
     */
    fun <T> findInNearbyFurniture(
        base: BlockPos,
        nearbyPlaced: Iterable<BlockPos>,
        lookup: (BlockPos) -> T?,
        belongsToFurniture: (BlockPos) -> Boolean,
    ): T? {
        lookup(base)?.let { return it }
        for (candidate in nearbyPlaced) {
            if (candidate == base || candidate.world != base.world) continue
            val value = lookup(candidate) ?: continue
            if (belongsToFurniture(candidate)) return value
        }
        return null
    }

    /** Extracts `<id>` from a `nexo:<id>` item spec (case-insensitive prefix), or `null` otherwise. */
    fun nexoItemId(spec: String): String? {
        val trimmed = spec.trim()
        if (!trimmed.startsWith("nexo:", ignoreCase = true)) return null
        return trimmed.substringAfter(':').trim().takeIf { it.isNotEmpty() }
    }

    /** Extracts `<namespace>:<id>` from an `itemsadder:<ns>:<id>` or `ia:<ns>:<id>` item spec, or `null` otherwise. */
    fun itemsAdderItemId(spec: String): String? {
        val trimmed = spec.trim()
        val lower = trimmed.lowercase()
        if (!lower.startsWith("itemsadder:") && !lower.startsWith("ia:")) return null
        return trimmed.substringAfter(':').trim().takeIf { it.isNotEmpty() }
    }

    /** Whether [spec] refers to a custom-plugin object (`nexo:`, `itemsadder:`, `ia:`). */
    fun isCustomObjectSpec(spec: String): Boolean = nexoItemId(spec) != null || itemsAdderItemId(spec) != null

    /** Outcome of reconciling a `BLOCK`-display crate at its world location. */
    enum class BlockDisplayAction { KEEP, PLACE_CUSTOM, PLACE_VANILLA }

    /**
     * Pure decision rule for `PlacedCrateService.applyWorldDisplay` (`CrateDisplayKind.BLOCK`):
     * - Keeps any custom object already present (including vanilla-material crates anchored to custom furniture).
     * - Routes `nexo:` / `itemsadder:` / `ia:` specs to the custom bridge when available and never falls back to a
     *   vanilla `CHEST` if the custom object plugin is unavailable or declines furniture respawning.
     * - Keeps existing player heads for head specs (`hdb:`, `head:`, `texture:`).
     */
    fun decideBlockDisplay(
        materialSpec: String,
        hasCustomObject: Boolean,
        hasBridge: Boolean,
        isExistingHead: Boolean,
    ): BlockDisplayAction = when {
        hasCustomObject -> BlockDisplayAction.KEEP
        isCustomObjectSpec(materialSpec) -> if (hasBridge) BlockDisplayAction.PLACE_CUSTOM else BlockDisplayAction.KEEP
        isHeadSpec(materialSpec) && isExistingHead -> BlockDisplayAction.KEEP
        else -> BlockDisplayAction.PLACE_VANILLA
    }

    /** Whether [spec] refers to a custom player head (`hdb:`, `headdatabase:`, `head:`, `texture:`). */
    fun isHeadSpec(spec: String): Boolean {
        val lower = spec.trim().lowercase()
        return lower.startsWith("hdb:") ||
            lower.startsWith("headdatabase:") ||
            lower.startsWith("head:") ||
            lower.startsWith("texture:")
    }
}
