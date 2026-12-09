package mc.xalitoria.crates.paper.external

import dev.lone.itemsadder.api.CustomBlock
import dev.lone.itemsadder.api.CustomFurniture
import dev.lone.itemsadder.api.CustomStack
import dev.lone.itemsadder.api.Events.CustomBlockBreakEvent
import dev.lone.itemsadder.api.Events.CustomBlockInteractEvent
import dev.lone.itemsadder.api.Events.CustomBlockPlaceEvent
import dev.lone.itemsadder.api.Events.FurnitureBreakEvent
import dev.lone.itemsadder.api.Events.FurnitureInteractEvent
import dev.lone.itemsadder.api.Events.FurniturePlaceEvent
import dev.lone.itemsadder.api.Events.FurniturePlaceSuccessEvent
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.db.repository.BlockPos
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRecord
import mc.xalitoria.crates.paper.gui.GuiGuard
import mc.xalitoria.crates.paper.service.PlacedLookup
import mc.xalitoria.crates.paper.service.WorldObjectBridge
import org.bukkit.Location
import org.bukkit.entity.ArmorStand
import org.bukkit.entity.Entity
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Isolated optional hook for ItemsAdder furniture and custom blocks. Only constructed when the `ItemsAdder` plugin
 * is enabled.
 *
 * Resolves every solid barrier hitbox and entity hitbox (`ArmorStand`, `ItemFrame`, `ItemDisplay`, `Interaction`) of
 * an ItemsAdder furniture back to its placed crate record, anchors newly placed furniture crates at the furniture's
 * base entity, intercepts furniture and custom block clicks before ItemsAdder mechanics run, and protects crates from
 * breaking or dropping duplicate loot.
 */
class ItemsAdderHook(private val plugin: XaliCrates) : WorldObjectBridge, Listener {
    private data class PendingFurniturePlace(val crateId: String, val namespacedId: String?, val createdAt: Long)

    private val pendingPlaces = ConcurrentHashMap<UUID, PendingFurniturePlace>()

    // ---- WorldObjectBridge

    override fun <T> findLinked(location: Location, lookup: (BlockPos) -> T?): T? {
        val furniture = furnitureAt(location) ?: return null
        val base = baseEntityOf(furniture) ?: return null
        return findForBase(base, lookup)
    }

    override fun <T> findLinkedEntity(entity: Entity, lookup: (BlockPos) -> T?): T? {
        if (entity.isDead) return null
        val furniture = runCatching { CustomFurniture.byAlreadySpawned(entity) }.getOrNull() ?: return null
        val base = baseEntityOf(furniture) ?: entity
        if (base.isDead) return null
        return findForBase(base, lookup)
    }

    override fun canonicalLocation(location: Location): Location? {
        val furniture = furnitureAt(location) ?: return null
        return baseEntityOf(furniture)?.location
    }

    override fun targetFurnitureLocation(player: Player, maxDistance: Double): Location? {
        val eye = player.eyeLocation
        val world = eye.world ?: return null
        val targetBlock = runCatching { player.getTargetBlockExact(maxDistance.toInt().coerceAtLeast(1)) }.getOrNull()
        if (targetBlock != null) {
            runCatching { CustomFurniture.byAlreadySpawned(targetBlock) }.getOrNull()?.let { furniture ->
                baseEntityOf(furniture)?.let { return it.location }
            }
        }
        val blockDist = if (targetBlock != null) {
            val hit = runCatching { player.rayTraceBlocks(maxDistance) }.getOrNull()?.hitPosition
            if (hit != null) hit.distance(eye.toVector()).coerceAtMost(maxDistance)
            else eye.distance(targetBlock.location.toCenterLocation()).coerceAtMost(maxDistance)
        } else {
            maxDistance
        }
        val entityHit = runCatching {
            world.rayTraceEntities(eye, eye.direction, blockDist, 0.35) { candidate ->
                !candidate.isDead && candidate !== player && CustomFurniture.byAlreadySpawned(candidate) != null
            }?.hitEntity
        }.getOrNull()
        if (entityHit != null) {
            val furniture = runCatching { CustomFurniture.byAlreadySpawned(entityHit) }.getOrNull()
            return baseEntityOf(furniture)?.location ?: entityHit.location
        }
        // Fallback ray-step for zero-bounding-box furniture entities (e.g. ItemDisplay without barrier/interaction).
        val dir = eye.direction
        val probe = eye.clone()
        var lastX = Int.MIN_VALUE
        var lastY = Int.MIN_VALUE
        var lastZ = Int.MIN_VALUE
        var dist = 0.25
        while (dist <= blockDist) {
            probe.x = eye.x + dir.x * dist
            probe.y = eye.y + dir.y * dist
            probe.z = eye.z + dir.z * dist
            val bx = probe.blockX
            val by = probe.blockY
            val bz = probe.blockZ
            if (bx != lastX || by != lastY || bz != lastZ) {
                lastX = bx
                lastY = by
                lastZ = bz
                furnitureAt(probe)?.let { furniture ->
                    baseEntityOf(furniture)?.let { return it.location }
                }
            }
            dist += 0.25
        }
        return null
    }

    override fun isPlaceableItem(item: ItemStack): Boolean = runCatching {
        if (CustomBlock.byItemStack(item) != null) return@runCatching true
        val stack = CustomStack.byItemStack(item) ?: return@runCatching false
        stack.isBlock || isFurnitureStack(stack)
    }.getOrDefault(false)

    override fun isCustomObjectAt(location: Location): Boolean {
        if (location.world == null) return false
        return runCatching {
            if (furnitureAt(location) != null) return@runCatching true
            CustomBlock.byAlreadyPlaced(location.block) != null
        }.getOrDefault(false)
    }

    override fun placeForMaterial(materialSpec: String, location: Location, allowFurniture: Boolean): Boolean {
        val iaId = PlacedLookup.itemsAdderItemId(materialSpec) ?: return false
        return runCatching {
            if (CustomBlock.isInRegistry(iaId)) {
                CustomBlock.place(iaId, location) != null
            } else {
                if (!allowFurniture) return@runCatching false
                val stack = CustomStack.getInstance(iaId) ?: return@runCatching false
                if (!isFurnitureStack(stack)) return@runCatching false
                CustomFurniture.spawn(iaId, location.block) != null
            }
        }.getOrDefault(false)
    }

    override fun removeAt(location: Location): Boolean {
        if (location.world == null) return false
        return runCatching {
            val furniture = furnitureAt(location)
            if (furniture != null) {
                furniture.remove(false)
                return@runCatching true
            }
            val block = CustomBlock.byAlreadyPlaced(location.block)
            if (block != null) {
                return@runCatching block.remove()
            }
            false
        }.getOrDefault(false)
    }

    // ---- Furniture listeners

    /**
     * Runs at `NORMAL` so clicking any solid barrier block of an ItemsAdder furniture crate opens the crate or preview
     * without placing held blocks (such as tripwire-hook keys), triggering furniture mechanics, or creative-breaking.
     */
    @EventHandler(priority = EventPriority.NORMAL)
    fun onBarrierInteract(event: PlayerInteractEvent) {
        val action = event.action
        if (action != Action.RIGHT_CLICK_BLOCK && action != Action.LEFT_CLICK_BLOCK) return
        val clicked = event.clickedBlock ?: event.interactionPoint?.block ?: return
        val furniture = runCatching { CustomFurniture.byAlreadySpawned(clicked) }.getOrNull() ?: return
        val base = baseEntityOf(furniture) ?: return
        val placed = findPlacedForBase(base) ?: return

        val player = event.player
        if (event.hand == EquipmentSlot.OFF_HAND) {
            event.isCancelled = true
            return
        }
        if (action == Action.LEFT_CLICK_BLOCK && player.isSneaking && player.hasPermission(Permissions.ADMIN)) {
            // Allow ItemsAdder's break pipeline to fire FurnitureBreakEvent so a sneaking admin can remove the crate.
            return
        }
        event.isCancelled = true
        if (action == Action.RIGHT_CLICK_BLOCK) {
            plugin.listeners.handlePlacedRightClick(player, placed)
        } else {
            plugin.listeners.handlePlacedLeftClick(player, placed)
        }
    }

    /** Handles right-clicks on both solid and non-solid ItemsAdder furniture crates and cancels furniture actions. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onFurnitureInteract(event: FurnitureInteractEvent) {
        val placed = findPlacedForFurniture(event.furniture, event.bukkitEntity) ?: return
        event.isCancelled = true
        plugin.listeners.handlePlacedRightClick(event.player, placed)
    }

    /** Protects placed ItemsAdder furniture crates from breaking and lets sneaking admins remove them cleanly. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onFurnitureBreak(event: FurnitureBreakEvent) {
        val placed = findPlacedForFurniture(event.furniture, event.bukkitEntity) ?: return
        event.isCancelled = true
        plugin.listeners.handlePlacedBreak(event.player, placed)
    }

    /**
     * Protects ItemsAdder furniture crate entities from explosions, projectiles, mobs, and non-admin punching (opening
     * reward preview on player left-click), while letting sneaking admins break the furniture via [FurnitureBreakEvent].
     */
    @EventHandler(priority = EventPriority.NORMAL, ignoreCancelled = true)
    fun onFurnitureEntityDamage(event: EntityDamageEvent) {
        if (plugin.placed.count() == 0) return
        val entity = event.entity
        if (entity is Player || (entity is LivingEntity && entity !is ArmorStand)) return
        val furniture = runCatching { CustomFurniture.byAlreadySpawned(entity) }.getOrNull() ?: return
        val placed = findPlacedForFurniture(furniture, entity) ?: return
        if (event is EntityDamageByEntityEvent) {
            val player = event.damager as? Player
            if (player != null && player.isSneaking && player.hasPermission(Permissions.ADMIN)) return
            event.isCancelled = true
            if (player != null) plugin.listeners.handlePlacedLeftClick(player, placed)
        } else {
            event.isCancelled = true
        }
    }

    /**
     * Pre-validates physical crate placement before ItemsAdder consumes the item or spawns the furniture, and blocks
     * placing GUI items or physical keys as furniture.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onFurniturePlace(event: FurniturePlaceEvent) {
        val player = event.player
        val item = findMatchingHandItem(player, event.namespacedID) ?: return
        if (GuiGuard.isGuiItem(item)) {
            event.isCancelled = true
            plugin.listeners.scheduleResync(player, sweep = true)
            return
        }
        if (plugin.items.keyCrateIdOf(item) != null) {
            event.isCancelled = true
            return
        }
        val crateId = plugin.items.crateIdOf(item) ?: return
        if (!plugin.listeners.canPlaceCrateFromItem(player, crateId)) {
            event.isCancelled = true
            return
        }
        pendingPlaces[player.uniqueId] = PendingFurniturePlace(crateId, event.namespacedID, System.currentTimeMillis())
    }

    /**
     * Registers placed physical crate items anchored at the newly spawned ItemsAdder furniture's base entity, and
     * removes any newly spawned furniture whose hitbox overlaps an already placed crate.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onFurniturePlaceSuccess(event: FurniturePlaceSuccessEvent) {
        val player = event.player
        val pending = takePendingPlace(player.uniqueId, event.namespacedID)
        val crateId = pending?.crateId
            ?: findMatchingHandItem(player, event.namespacedID)?.let { plugin.items.crateIdOf(it) }
        val base = baseEntityOf(event.furniture) ?: event.bukkitEntity
        if (findPlacedForFurniture(event.furniture, base) != null) {
            runCatching {
                val furniture = event.furniture
                if (furniture != null) furniture.remove(false) else CustomFurniture.remove(base, false)
            }
            return
        }
        if (crateId == null) return
        if (!plugin.listeners.placeCrateFromItem(player, crateId, base.location, checkHeadroom = false)) {
            runCatching {
                val furniture = event.furniture
                if (furniture != null) furniture.remove(false) else CustomFurniture.remove(base, false)
            }
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        pendingPlaces.remove(event.player.uniqueId)
    }

    // ---- Custom block listeners

    /** Cancels ItemsAdder custom block actions on placed crates and routes clicks to crate open/preview. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onCustomBlockInteract(event: CustomBlockInteractEvent) {
        val placed = plugin.placed.at(event.blockClicked.location) ?: return
        val player = event.player
        if (event.hand == EquipmentSlot.OFF_HAND) {
            event.isCancelled = true
            return
        }
        if (event.action == Action.LEFT_CLICK_BLOCK && player.isSneaking && player.hasPermission(Permissions.ADMIN)) {
            return
        }
        event.isCancelled = true
        if (event.action == Action.RIGHT_CLICK_BLOCK) {
            plugin.listeners.handlePlacedRightClick(player, placed)
        } else if (event.action == Action.LEFT_CLICK_BLOCK) {
            plugin.listeners.handlePlacedLeftClick(player, placed)
        }
    }

    /** Protects placed ItemsAdder custom block crates from breaking and lets sneaking admins remove them cleanly. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onCustomBlockBreak(event: CustomBlockBreakEvent) {
        val placed = plugin.placed.at(event.block.location) ?: return
        event.isCancelled = true
        plugin.listeners.handlePlacedBreak(event.player, placed)
    }

    /** Registers physical crate items whose material is an ItemsAdder custom block and blocks key/GUI/overlap placement. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onCustomBlockPlace(event: CustomBlockPlaceEvent) {
        val player = event.player
        val item = event.itemInHand
        if (GuiGuard.isGuiItem(item)) {
            event.isCancelled = true
            plugin.listeners.scheduleResync(player, sweep = true)
            return
        }
        if (plugin.items.keyCrateIdOf(item) != null) {
            event.isCancelled = true
            return
        }
        if (plugin.placed.at(event.block.location) != null) {
            event.isCancelled = true
            return
        }
        val crateId = plugin.items.crateIdOf(item) ?: return
        if (!plugin.listeners.placeCrateFromItem(player, crateId, event.block.location, checkHeadroom = true)) {
            event.isCancelled = true
        }
    }

    // ---- Helpers

    private fun baseEntityOf(furniture: CustomFurniture?): Entity? =
        furniture?.let { runCatching { it.entity }.getOrNull()?.takeIf { e -> !e.isDead } }

    private fun furnitureAt(location: Location): CustomFurniture? {
        val world = location.world ?: return null
        runCatching { CustomFurniture.byAlreadySpawned(location.block) }.getOrNull()?.let { return it }
        val bx = location.blockX
        val by = location.blockY
        val bz = location.blockZ
        val center = Location(world, bx + 0.5, by + 0.5, bz + 0.5)
        return runCatching {
            world.getNearbyEntities(center, 0.6, 0.75, 0.6).firstNotNullOfOrNull { entity ->
                if (entity.isDead || entity is Player) return@firstNotNullOfOrNull null
                val el = entity.location
                if (el.blockX != bx || el.blockY != by || el.blockZ != bz) return@firstNotNullOfOrNull null
                CustomFurniture.byAlreadySpawned(entity)
            }
        }.getOrNull()
    }

    private fun isFurnitureStack(stack: CustomStack): Boolean {
        if (stack is CustomFurniture) return true
        val cfg = runCatching { stack.config }.getOrNull() ?: return false
        val id = runCatching { stack.id }.getOrNull()?.takeIf { it.isNotBlank() } ?: return false
        return cfg.isSet("items.$id.behaviours.furniture")
    }

    private fun findPlacedForFurniture(furniture: CustomFurniture?, entity: Entity?): PlacedCrateRecord? {
        val base = baseEntityOf(furniture) ?: entity?.takeIf { !it.isDead } ?: return null
        return findPlacedForBase(base)
    }

    private fun findPlacedForBase(base: Entity): PlacedCrateRecord? =
        findForBase(base) { pos -> plugin.placed.atBlockPos(pos) }

    private fun <T> findForBase(base: Entity, lookup: (BlockPos) -> T?): T? {
        val baseLoc = base.location
        val world = baseLoc.world ?: return null
        val basePos = BlockPos(world.name, baseLoc.blockX, baseLoc.blockY, baseLoc.blockZ)
        lookup(basePos)?.let { return it }
        val nearby = plugin.placed.nearbyPositions(world.name, basePos.x, basePos.y, basePos.z)
        if (nearby.isEmpty()) return null
        val baseId = base.uniqueId
        return PlacedLookup.findInNearbyFurniture(basePos, nearby, lookup) { candidate ->
            val block = world.getBlockAt(candidate.x, candidate.y, candidate.z)
            val hit = runCatching { CustomFurniture.byAlreadySpawned(block) }.getOrNull() ?: return@findInNearbyFurniture false
            runCatching { hit.entity?.uniqueId == baseId }.getOrDefault(false)
        }
    }

    private fun findMatchingHandItem(player: Player, namespacedId: String?): ItemStack? {
        val main = player.inventory.itemInMainHand
        val off = player.inventory.itemInOffHand
        if (!namespacedId.isNullOrBlank()) {
            if (!main.type.isAir && matchesNamespacedId(main, namespacedId)) return main
            if (!off.type.isAir && matchesNamespacedId(off, namespacedId)) return off
        }
        return when {
            !main.type.isAir && runCatching { CustomStack.byItemStack(main) != null }.getOrDefault(false) -> main
            !off.type.isAir && runCatching { CustomStack.byItemStack(off) != null }.getOrDefault(false) -> off
            else -> null
        }
    }

    private fun matchesNamespacedId(item: ItemStack, namespacedId: String): Boolean = runCatching {
        CustomStack.byItemStack(item)?.namespacedID.equals(namespacedId, ignoreCase = true)
    }.getOrDefault(false)

    private fun takePendingPlace(uuid: UUID, namespacedId: String?): PendingFurniturePlace? {
        val pending = pendingPlaces.remove(uuid) ?: return null
        if (System.currentTimeMillis() - pending.createdAt > PENDING_PLACE_TTL_MS) return null
        if (pending.namespacedId != null && namespacedId != null &&
            !pending.namespacedId.equals(namespacedId, ignoreCase = true)
        ) {
            return null
        }
        return pending
    }

    private companion object {
        const val PENDING_PLACE_TTL_MS = 2_000L
    }
}
