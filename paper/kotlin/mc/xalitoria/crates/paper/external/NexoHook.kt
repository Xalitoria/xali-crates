package mc.xalitoria.crates.paper.external

import com.nexomc.nexo.api.NexoBlocks
import com.nexomc.nexo.api.NexoFurniture
import com.nexomc.nexo.api.events.custom_block.NexoBlockBreakEvent
import com.nexomc.nexo.api.events.custom_block.NexoBlockDamageEvent
import com.nexomc.nexo.api.events.custom_block.NexoBlockInteractEvent
import com.nexomc.nexo.api.events.custom_block.NexoBlockPlaceEvent
import com.nexomc.nexo.api.events.furniture.NexoFurnitureBreakEvent
import com.nexomc.nexo.api.events.furniture.NexoFurnitureDamageEvent
import com.nexomc.nexo.api.events.furniture.NexoFurnitureInteractEvent
import com.nexomc.nexo.api.events.furniture.NexoFurniturePlaceEvent
import com.nexomc.nexo.mechanics.furniture.FurnitureMechanic
import com.nexomc.nexo.mechanics.furniture.IFurniturePacketManager
import com.nexomc.nexo.utils.drops.Drop
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.db.repository.BlockPos
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRecord
import mc.xalitoria.crates.paper.gui.GuiGuard
import mc.xalitoria.crates.paper.service.PlacedLookup
import mc.xalitoria.crates.paper.service.WorldObjectBridge
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.block.BlockFace
import org.bukkit.entity.Entity
import org.bukkit.entity.ItemDisplay
import org.bukkit.entity.Player
import org.bukkit.event.Event
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack

/**
 * Isolated optional hook for Nexo furniture and custom blocks. Only constructed when the `Nexo` plugin is enabled.
 *
 * Resolves every barrier and interaction hitbox of a multi-block Nexo furniture back to its placed crate record,
 * anchors newly placed furniture crates at the furniture's base entity, intercepts furniture clicks before Nexo's
 * barrier listener can place blocks or trigger furniture mechanics, and protects furniture crates from breaking.
 */
class NexoHook(private val plugin: XaliCrates) : WorldObjectBridge, Listener {

    // ---- WorldObjectBridge

    override fun <T> findLinked(location: Location, lookup: (BlockPos) -> T?): T? {
        if (location.world == null) return null
        val base = runCatching { NexoFurniture.baseEntity(location) }.getOrNull() ?: return null
        if (base.isDead) return null
        return findForBase(base, mechanic = null, lookup = lookup)
    }

    override fun <T> findLinkedEntity(entity: Entity, lookup: (BlockPos) -> T?): T? {
        if (entity.isDead) return null
        val base = when {
            entity is ItemDisplay && runCatching { NexoFurniture.isFurniture(entity) }.getOrDefault(false) -> entity
            else -> runCatching { NexoFurniture.baseEntity(entity.entityId, entity.world) }.getOrNull()
        } ?: return null
        if (base.isDead) return null
        return findForBase(base, mechanic = null, lookup = lookup)
    }

    override fun canonicalLocation(location: Location): Location? {
        if (location.world == null) return null
        val base = runCatching { NexoFurniture.baseEntity(location) }.getOrNull() ?: return null
        if (base.isDead) return null
        return base.location
    }

    override fun targetFurnitureLocation(player: Player, maxDistance: Double): Location? {
        val eye = player.eyeLocation
        val world = eye.world ?: return null
        val targetBlock = runCatching { player.getTargetBlockExact(maxDistance.toInt().coerceAtLeast(1)) }.getOrNull()
        if (targetBlock != null) {
            runCatching { NexoFurniture.baseEntity(targetBlock) }.getOrNull()?.let { base ->
                if (!base.isDead) return base.location
            }
        }
        val blockDist = if (targetBlock != null) {
            val hit = runCatching { player.rayTraceBlocks(maxDistance) }.getOrNull()?.hitPosition
            if (hit != null) hit.distance(eye.toVector()).coerceAtMost(maxDistance)
            else eye.distance(targetBlock.location.toCenterLocation()).coerceAtMost(maxDistance)
        } else {
            maxDistance
        }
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
                val base = runCatching { NexoFurniture.baseEntity(probe) }.getOrNull()
                if (base != null && !base.isDead) return base.location
            }
            dist += 0.25
        }
        // Interaction, shulker, and ghast hitboxes have no barrier blocks; delegate to Nexo's entity hitbox raycast.
        val found = runCatching { NexoFurniture.findTargetFurniture(player) }.getOrNull()
        if (found != null && !found.isDead && found.world == world &&
            (targetBlock == null || eye.distance(found.location) <= blockDist + 1.5)
        ) return found.location
        return null
    }

    override fun isPlaceableItem(item: ItemStack): Boolean =
        runCatching { NexoFurniture.isFurniture(item) || NexoBlocks.isCustomBlock(item) }.getOrDefault(false)

    override fun isCustomObjectAt(location: Location): Boolean {
        val world = location.world ?: return false
        return runCatching {
            if (findBaseEntity(location, world) != null) return@runCatching true
            if (NexoFurniture.isFurniture(location)) return@runCatching true
            NexoBlocks.isCustomBlock(location.block)
        }.getOrDefault(false)
    }

    override fun placeForMaterial(materialSpec: String, location: Location, allowFurniture: Boolean): Boolean {
        val nexoId = PlacedLookup.nexoItemId(materialSpec) ?: return false
        return runCatching {
            when {
                NexoFurniture.isFurniture(nexoId) -> {
                    if (!allowFurniture) return@runCatching false
                    NexoFurniture.place(nexoId, location, 0f, BlockFace.UP) != null
                }
                NexoBlocks.isCustomBlock(nexoId) -> {
                    NexoBlocks.place(nexoId, location)
                    true
                }
                else -> false
            }
        }.getOrDefault(false)
    }

    override fun removeAt(location: Location): Boolean {
        val world = location.world ?: return false
        return runCatching {
            findBaseEntity(location, world)?.let { return@runCatching NexoFurniture.remove(it, null, Drop.emptyDrop()) }
            if (NexoBlocks.isCustomBlock(location.block)) return@runCatching NexoBlocks.remove(location, null, Drop.emptyDrop())
            false
        }.getOrDefault(false)
    }

    // ---- Furniture listeners

    /**
     * Runs at `NORMAL` (before Nexo's `FurniturePacketListener` at `HIGH`) so clicking any barrier of a placed
     * furniture crate opens the crate or preview without Nexo placing held blocks (such as tripwire-hook keys),
     * triggering furniture mechanics, or breaking creative/zero-hardness furniture.
     */
    @EventHandler(priority = EventPriority.NORMAL)
    fun onBarrierInteract(event: PlayerInteractEvent) {
        val action = event.action
        if (action != Action.RIGHT_CLICK_BLOCK && action != Action.LEFT_CLICK_BLOCK) return
        val clicked = event.clickedBlock ?: event.interactionPoint?.block ?: return
        val base = runCatching { NexoFurniture.baseEntity(clicked) }.getOrNull() ?: return
        if (base.isDead) return
        val placed = findPlacedForBase(base) ?: return

        val player = event.player
        if (event.hand == EquipmentSlot.OFF_HAND) {
            event.isCancelled = true
            return
        }
        // Allow Nexo's break pipeline to fire so a sneaking admin can break and remove the crate.
        if (action == Action.LEFT_CLICK_BLOCK && player.isSneaking && player.hasPermission(Permissions.ADMIN)) return
        event.isCancelled = true
        if (action == Action.RIGHT_CLICK_BLOCK) plugin.listeners.handlePlacedRightClick(player, placed)
        else plugin.listeners.handlePlacedLeftClick(player, placed)
    }

    /**
     * Handles right-clicks on non-barrier Nexo hitboxes (`interactions`, `shulkers`, `ghasts`) and blocks furniture
     * actions (seats, beds, storage, rotation, click actions) before Nexo's `HIGHEST` handler.
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onFurnitureInteract(event: NexoFurnitureInteractEvent) {
        val placed = findPlacedForBase(event.baseEntity, event.mechanic) ?: return
        event.isCancelled = true
        event.useFurniture = Event.Result.DENY
        event.useItemInHand = Event.Result.DENY
        if (event.hand != EquipmentSlot.HAND) return
        plugin.listeners.handlePlacedRightClick(event.player, placed)
    }

    /**
     * Cancels survival mining / punching damage on placed furniture crates (and opens reward preview when punching
     * non-barrier hitboxes) unless an admin is sneaking to remove the crate.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onFurnitureDamage(event: NexoFurnitureDamageEvent) {
        val placed = findPlacedForBase(event.baseEntity, event.mechanic) ?: return
        val player = event.player
        if (player.isSneaking && player.hasPermission(Permissions.ADMIN)) return
        event.isCancelled = true
        plugin.listeners.handlePlacedLeftClick(player, placed)
    }

    /**
     * Protects placed furniture crates from breaking and lets sneaking admins remove both the crate record and the
     * furniture cleanly without dropping duplicate furniture loot.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onFurnitureBreak(event: NexoFurnitureBreakEvent) {
        val placed = findPlacedForBase(event.baseEntity, event.mechanic) ?: return
        event.isCancelled = true
        event.drop = Drop.emptyDrop()
        plugin.listeners.handlePlacedBreak(event.player, placed)
    }

    /**
     * Registers placed physical crate items whose `crate-item.material` is a Nexo furniture, blocks placing physical
     * keys or GUI items as furniture, and prevents any furniture hitbox from overlapping an existing placed crate.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onFurniturePlace(event: NexoFurniturePlaceEvent) {
        val player = event.player
        val item = event.itemInHand
        if (GuiGuard.isGuiItem(item)) {
            event.isCancelled = true
            plugin.listeners.scheduleResync(player, sweep = true)
            return
        }
        if (plugin.items.keyCrateIdOf(item) != null || findPlacedForBase(event.baseEntity, event.mechanic) != null) {
            event.isCancelled = true
            return
        }
        val crateId = plugin.items.crateIdOf(item) ?: return
        if (!plugin.listeners.canPlaceCrateAt(player, crateId, event.baseEntity.location, checkHeadroom = false)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onFurniturePlaceMonitor(event: NexoFurniturePlaceEvent) {
        val crateId = plugin.items.crateIdOf(event.itemInHand) ?: return
        if (findPlacedForBase(event.baseEntity, event.mechanic) != null) return
        plugin.listeners.registerPlacedCrateFromItem(event.player, crateId, event.baseEntity.location)
    }

    // ---- Custom block listeners

    /** Cancels Nexo custom block click mechanics on placed crates and routes clicks to crate open/preview. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    fun onBlockInteract(event: NexoBlockInteractEvent) {
        val placed = plugin.placed.at(event.block.location) ?: return
        val player = event.player
        if (event.hand == EquipmentSlot.OFF_HAND) {
            event.isCancelled = true
            return
        }
        if (event.action == Action.LEFT_CLICK_BLOCK && player.isSneaking && player.hasPermission(Permissions.ADMIN)) return
        event.isCancelled = true
        when (event.action) {
            Action.RIGHT_CLICK_BLOCK -> plugin.listeners.handlePlacedRightClick(player, placed)
            Action.LEFT_CLICK_BLOCK -> plugin.listeners.handlePlacedLeftClick(player, placed)
            else -> {}
        }
    }

    /** Cancels survival mining damage on placed Nexo custom block crates unless a sneaking admin is removing them. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockDamage(event: NexoBlockDamageEvent) {
        val placed = plugin.placed.at(event.block.location) ?: return
        val player = event.player
        if (player.isSneaking && player.hasPermission(Permissions.ADMIN)) return
        event.isCancelled = true
        plugin.listeners.handlePlacedLeftClick(player, placed)
    }

    /** Protects placed Nexo custom block crates from breaking and lets sneaking admins remove them without loot drops. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockBreak(event: NexoBlockBreakEvent) {
        val placed = plugin.placed.at(event.block.location) ?: return
        event.isCancelled = true
        event.drop = Drop.emptyDrop()
        plugin.listeners.handlePlacedBreak(event.player, placed)
    }

    /** Pre-validates physical crate items whose material is a Nexo custom block and blocks key/GUI/overlap placement. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockPlace(event: NexoBlockPlaceEvent) {
        val player = event.player
        val item = event.itemInHand
        if (GuiGuard.isGuiItem(item)) {
            event.isCancelled = true
            plugin.listeners.scheduleResync(player, sweep = true)
            return
        }
        if (plugin.items.keyCrateIdOf(item) != null || plugin.placed.at(event.block.location) != null) {
            event.isCancelled = true
            return
        }
        val crateId = plugin.items.crateIdOf(item) ?: return
        if (!plugin.listeners.canPlaceCrateAt(player, crateId, event.block.location, checkHeadroom = true)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockPlaceMonitor(event: NexoBlockPlaceEvent) {
        val crateId = plugin.items.crateIdOf(event.itemInHand) ?: return
        if (plugin.placed.at(event.block.location) != null) return
        plugin.listeners.registerPlacedCrateFromItem(event.player, crateId, event.block.location)
    }

    // ---- Helpers

    private fun findPlacedForBase(base: ItemDisplay, mechanic: FurnitureMechanic? = null): PlacedCrateRecord? =
        findForBase(base, mechanic) { pos -> plugin.placed.atBlockPos(pos) }

    private fun <T> findForBase(base: ItemDisplay, mechanic: FurnitureMechanic?, lookup: (BlockPos) -> T?): T? {
        val baseLoc = base.location
        val worldName = baseLoc.world?.name ?: return null
        val basePos = BlockPos(worldName, baseLoc.blockX, baseLoc.blockY, baseLoc.blockZ)
        // Fast path: anchored furniture crates hit on basePos without computing or allocating barrier lists.
        lookup(basePos)?.let { return it }
        val positions = runCatching { IFurniturePacketManager.Companion.barrierHitboxLocationMap[base] }.getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?.map { BlockPos(worldName, it.blockX, it.blockY, it.blockZ) }
            ?: (mechanic ?: runCatching { NexoFurniture.furnitureMechanic(base) }.getOrNull())
                ?.let { runCatching { it.hitbox.barrierLocations(baseLoc, baseLoc.yaw) }.getOrNull() }
                ?.map { BlockPos(worldName, it.blockX, it.blockY, it.blockZ) }
            ?: return null
        if (positions.isEmpty()) return null
        return PlacedLookup.findInFurniture(basePos, positions, lookup)
    }

    private fun findBaseEntity(location: Location, world: World): ItemDisplay? {
        runCatching { NexoFurniture.baseEntity(location) }.getOrNull()?.let { if (!it.isDead) return it }
        val bx = location.blockX
        val by = location.blockY
        val bz = location.blockZ
        val center = Location(world, bx + 0.5, by + 0.5, bz + 0.5)
        // Use a 0.55 radius so floor-placed ItemDisplays at (bx + 0.5, by + 0.0, bz + 0.5) are strictly inside
        // Minecraft's AABB intersection check (which uses strict inequality and misses exact 0.5 boundary entities).
        return world.getNearbyEntitiesByType(ItemDisplay::class.java, center, 0.55).firstOrNull { candidate ->
            !candidate.isDead &&
                candidate.location.let { it.blockX == bx && it.blockY == by && it.blockZ == bz } &&
                (runCatching { NexoFurniture.isFurniture(candidate) }.getOrDefault(false) ||
                    // Fallback before NexoItemsLoadedEvent finishes registering mechanics: persisted Nexo furniture
                    // entities always carry Nexo's furniture PDC key on the ItemDisplay itself.
                    runCatching {
                        val pdc = candidate.persistentDataContainer
                        pdc.has(FurnitureMechanic.FURNITURE_KEY) || pdc.has(FurnitureMechanic.INVALID_FURNITURE_KEY)
                    }.getOrDefault(false))
        }
    }
}
