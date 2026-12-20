package mc.xalitoria.crates.paper.listener

import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent
import com.xalitoria.util.paper.hasAnyPermission
import com.xalitoria.util.paper.runConsoleCommand
import com.xalitoria.util.paper.runTask
import com.xalitoria.util.paper.runTaskLater
import com.xalitoria.util.message.send
import io.papermc.paper.event.player.AsyncChatEvent
import kotlinx.coroutines.launch
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.api.ApiSnapshots
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.db.repository.PhysicalKeyRepository
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRecord
import mc.xalitoria.crates.paper.data.db.tables.KeyState
import mc.xalitoria.crates.paper.data.model.ObtainMethod
import mc.xalitoria.crates.paper.external.CratesExpansion
import mc.xalitoria.crates.paper.gui.Clients
import mc.xalitoria.crates.paper.gui.GuiGuard
import mc.xalitoria.crates.paper.service.PlayerPlaceholders
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import net.xalitoria.crates.BehaviorInteractContext
import net.xalitoria.crates.CrateInfo
import net.xalitoria.crates.CrateRemoveReason
import net.xalitoria.crates.PlacedCrateInfo
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.plugin.Plugin
import java.util.Collections
import java.util.logging.Level
import org.bukkit.block.BlockFace
import org.bukkit.block.Crafter
import org.bukkit.entity.FallingBlock
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockBurnEvent
import org.bukkit.event.block.BlockDispenseEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockFadeEvent
import org.bukkit.event.block.BlockFromToEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.enchantment.EnchantItemEvent
import org.bukkit.event.enchantment.PrepareItemEnchantEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityCombustEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.EntityPortalEvent
import org.bukkit.event.entity.EntityRemoveEvent
import org.bukkit.event.entity.EntityTargetEvent
import org.bukkit.event.entity.EntityTransformEvent
import org.bukkit.event.entity.ItemDespawnEvent
import org.bukkit.event.entity.ItemMergeEvent
import org.bukkit.event.entity.ItemSpawnEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.entity.PlayerLeashEntityEvent
import org.bukkit.event.inventory.BrewEvent
import org.bukkit.event.inventory.CraftItemEvent
import org.bukkit.event.inventory.FurnaceBurnEvent
import org.bukkit.event.inventory.FurnaceSmeltEvent
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.event.inventory.InventoryCreativeEvent
import org.bukkit.event.inventory.InventoryDragEvent
import org.bukkit.event.inventory.InventoryMoveItemEvent
import org.bukkit.event.inventory.InventoryPickupItemEvent
import org.bukkit.event.inventory.InventoryType
import org.bukkit.event.inventory.PrepareAnvilEvent
import org.bukkit.event.inventory.PrepareGrindstoneEvent
import org.bukkit.event.inventory.PrepareItemCraftEvent
import org.bukkit.event.inventory.PrepareSmithingEvent
import org.bukkit.event.inventory.SmithItemEvent
import org.bukkit.event.player.PlayerArmorStandManipulateEvent
import org.bukkit.event.player.PlayerDropItemEvent
import org.bukkit.event.player.PlayerInteractEntityEvent
import org.bukkit.event.player.PlayerInteractEvent
import org.bukkit.event.player.PlayerItemConsumeEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerRespawnEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.player.PlayerTakeLecternBookEvent
import org.bukkit.event.vehicle.VehicleEnterEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.event.world.EntitiesLoadEvent
import org.bukkit.event.world.StructureGrowEvent
import org.bukkit.inventory.BeaconInventory
import org.bukkit.inventory.CartographyInventory
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.LoomInventory
import org.bukkit.inventory.MerchantInventory
import org.bukkit.inventory.StonecutterInventory
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * All Folia-safe world, inventory, chat and connection listeners for XaliCrates.
 */
class CrateListeners(private val plugin: XaliCrates) : Listener {
    private val resyncPending = ConcurrentHashMap<UUID, Boolean>()
    private val interactGuard = ConcurrentHashMap.newKeySet<UUID>()
    private val keyCommandLastMs = ConcurrentHashMap<UUID, Long>()

    /** Guards placed-crate interactions against same-tick duplicate packets, releasing even on exception or retirement. */
    private inline fun guardedInteract(player: Player, block: () -> Unit) {
        val id = player.uniqueId
        if (!interactGuard.add(id)) return
        try {
            block()
        } finally {
            val scheduled = runCatching {
                player.scheduler.run(plugin, { interactGuard.remove(id) }, { interactGuard.remove(id) })
            }.getOrNull()
            if (scheduled == null) interactGuard.remove(id)
        }
    }

    internal fun scheduleResync(player: Player, sweep: Boolean = false) {
        val id = player.uniqueId
        var scheduled = false
        resyncPending.compute(id) { _, existing ->
            if (existing == null) {
                scheduled = true
                sweep
            } else {
                existing || sweep
            }
        }
        if (!scheduled) return
        player.runTaskLater(plugin, 1L) {
            val shouldSweep = resyncPending.remove(id) ?: false
            if (!player.isOnline) return@runTaskLater
            if (shouldSweep || player.gameMode == CREATIVE) GuiGuard.sweep(player)
            player.updateInventory()
        }
    }

    private fun dispatchBehaviorInteract(player: Player, placed: PlacedCrateRecord, rightClick: Boolean): Boolean {
        val crate = plugin.crates[placed.crateId] ?: return false
        if (crate.behaviors.isEmpty()) return false
        val loc = Bukkit.getWorld(placed.world)?.let { Location(it, placed.x.toDouble(), placed.y.toDouble(), placed.z.toDouble()) }
            ?: player.location
        val crateSnapshot: CrateInfo by lazy { ApiSnapshots.crateInfo(plugin, placed.crateId, crate, player, includeItems = false) }
        val placedSnapshot = ApiSnapshots.placedInfo(placed, loc)
        for (cfg in crate.behaviors) {
            val behavior = plugin.extensionRegistry.behavior(cfg.type) ?: continue
            val settingsMap = Collections.unmodifiableMap(LinkedHashMap(cfg.settings))
            val ctx = object : BehaviorInteractContext {
                override val plugin: Plugin get() = this@CrateListeners.plugin
                override val player: Player get() = player
                override val crateId: String get() = placed.crateId
                override val crate: CrateInfo get() = crateSnapshot
                override val placedCrate: PlacedCrateInfo get() = placedSnapshot
                override fun getLocation(): Location = loc.clone()
                override val isRightClick: Boolean get() = rightClick
                override val isSneaking: Boolean get() = player.isSneaking
                override val settings: Map<String, String> get() = settingsMap
                override fun formatText(text: String): String =
                    this@CrateListeners.plugin.effects.fillPlaceholders(player, placed.crateId, crate, [], text)
            }
            val handled = try {
                behavior.onInteract(ctx)
            } catch (e: Exception) {
                plugin.logger.log(Level.WARNING, "Crate behavior '${cfg.type}' threw in onInteract for '${placed.crateId}'", e)
                false
            }
            if (handled) return true
        }
        return false
    }

    /** Handles a right-click on a placed crate (block, entity, or custom furniture hitbox) with same-tick deduplication. */
    internal fun handlePlacedRightClick(player: Player, placed: PlacedCrateRecord) {
        guardedInteract(player) {
            if (dispatchBehaviorInteract(player, placed, rightClick = true)) return@guardedInteract
            plugin.openService.open(
                player = player,
                crateId = placed.crateId,
                placed = placed,
                force = false,
                skipAnimation = false,
                virtual = false,
                openAllShiftClick = player.isSneaking,
            )
        }
    }

    /** Handles a left-click on a placed crate (block, entity, or custom furniture hitbox) with same-tick deduplication. */
    internal fun handlePlacedLeftClick(player: Player, placed: PlacedCrateRecord) {
        guardedInteract(player) {
            if (dispatchBehaviorInteract(player, placed, rightClick = false)) return@guardedInteract
            val crate = plugin.crates[placed.crateId]
            if (crate != null && !crate.isMultiCrate) plugin.menuHook.openPreview(player, placed.crateId, placed)
        }
    }

    /** Handles breaking a placed crate (block or custom furniture), removing it only when an admin is sneaking. */
    internal fun handlePlacedBreak(player: Player, placed: PlacedCrateRecord) {
        if (!player.hasPermission(Permissions.ADMIN)) return
        if (!player.isSneaking) return player send plugin.messageConfig.data.crate.cannotBreakCrate
        if (plugin.placed.removeAt(placed.blockKey, clearBlock = true, player = player, reason = CrateRemoveReason.ADMIN_BREAK) != null) {
            val display = plugin.crates[placed.crateId]?.let { plugin.displayNameOf(placed.crateId, it) } ?: placed.crateId
            player send plugin.messageConfig.data.crate.removedSuccess(plugin.filler, display)
        }
    }

    /**
     * Checks whether [player] is allowed to place a physical crate item for [crateId] (enabled, creative rules,
     * static-crate permission), sending the matching denial message when refused.
     */
    internal fun canPlaceCrateFromItem(player: Player, crateId: String): Boolean {
        val crate = plugin.crates[crateId] ?: return true
        val msg = plugin.messageConfig.data
        if (!crate.enabled) {
            player send msg.crate.disabled
            return false
        }
        if (player.gameMode == GameMode.CREATIVE && !plugin.config.data.crates.placeCreative) {
            player send msg.crate.denyCreative
            return false
        }
        if (crate.obtain == ObtainMethod.STATIC && !player.hasAnyPermission(Permissions.ADMIN, Permissions.PLACE_BYPASS)) {
            player send msg.crate.deniedPlaceStatic
            return false
        }
        return true
    }

    /**
     * Pre-validates crate placement permissions, gamemode restrictions, and headroom without mutating plugin state.
     */
    internal fun canPlaceCrateAt(
        player: Player,
        crateId: String,
        location: Location,
        checkHeadroom: Boolean = true,
    ): Boolean {
        if (!canPlaceCrateFromItem(player, crateId)) return false
        if (checkHeadroom && !location.block.getRelative(BlockFace.UP).type.isAir) {
            player send plugin.messageConfig.data.crate.deniedPlace
            return false
        }
        return true
    }

    /**
     * Commits a previously validated crate placement to the placed-crate registry after the place event succeeds.
     */
    internal fun registerPlacedCrateFromItem(
        player: Player,
        crateId: String,
        location: Location,
    ): Boolean {
        val crate = plugin.crates[crateId] ?: return true
        val placed = plugin.placed.place(location, crateId, setBlock = false, player = player) ?: return false
        player send plugin.messageConfig.data.crate.placedSuccess(plugin.filler, plugin.displayNameOf(crateId, crate), "${placed.x}, ${placed.y}, ${placed.z}")
        if (crate.obtain == ObtainMethod.DYNAMIC && !crate.key.required) {
            player.runTaskLater(plugin, 1L) {
                plugin.openService.open(player, crateId, placed, force = false, skipAnimation = false, virtual = false)
            }
        }
        return true
    }

    /**
     * Validates and registers a physical crate item placed at [location]. Returns `true` when placement is allowed
     * (or when [crateId] is unknown), or `false` when the calling place event should be cancelled.
     */
    internal fun placeCrateFromItem(
        player: Player,
        crateId: String,
        location: Location,
        checkHeadroom: Boolean = true,
    ): Boolean = canPlaceCrateAt(player, crateId, location, checkHeadroom) && registerPlacedCrateFromItem(player, crateId, location)

    private fun hasCratesGuiOpen(player: Player): Boolean {
        val top = player.openInventory.topInventory
        return plugin.animations.isAnimationInventory(top) || plugin.editorGui.isEditorInventory(top)
    }

    @EventHandler
    fun onChunkLoad(event: ChunkLoadEvent) {
        val chunk = event.chunk
        val entities = chunk.entities
        plugin.animations.sweepOrphanedRollItems(entities)
        plugin.placed.sweepOrphanedDisplayEntities(entities)
        plugin.placed.onChunkLoad(chunk.world.name, chunk.x, chunk.z)
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        GuiGuard.sweep(player)
        val uuid = player.uniqueId
        plugin.scope.launch {
            try {
                plugin.keys.load(uuid)
                plugin.openService.loadPlayer(uuid)
                plugin.leaderboards.loadPlayer(uuid)
            } catch (_: Throwable) {}
            plugin.openService.deliverPending(player)
        }
    }

    @EventHandler
    fun onRespawn(event: PlayerRespawnEvent) {
        val player = event.player
        player.runTaskLater(plugin, 5L) {
            if (player.isOnline && !player.isDead) plugin.openService.deliverPending(player)
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        val player = event.player
        resyncPending.remove(player.uniqueId)
        interactGuard.remove(player.uniqueId)
        keyCommandLastMs.remove(player.uniqueId)
        plugin.animations.handleQuit(player)
        plugin.proximity.forget(player.uniqueId)
        plugin.editorGui.forget(player.uniqueId)
        plugin.keys.forget(player.uniqueId)
        plugin.openService.forgetPlayer(player.uniqueId)
        plugin.leaderboards.forgetPlayer(player.uniqueId)
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    fun onChat(event: AsyncChatEvent) {
        val player = event.player
        if (!plugin.editorGui.hasChatPrompt(player.uniqueId)) return
        event.isCancelled = true
        plugin.editorGui.handleChat(player, PlainTextComponentSerializer.plainText().serialize(event.message()))
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onInventoryClick(event: InventoryClickEvent) {
        val player = event.whoClicked as? Player
        if (player != null && (!player.isOnline || !player.isConnected || player.isDead)) {
            if (plugin.animations.isAnimationInventory(event.inventory) ||
                plugin.editorGui.isEditorInventory(event.inventory) ||
                GuiGuard.hasMarkedInClick(event)
            ) event.isCancelled = true
            return
        }
        val preHashed = player != null && Clients.isPreHashedClickClient(player)
        if (plugin.animations.isAnimationInventory(event.inventory)) {
            plugin.animations.handleClick(event)
            if (player != null && GuiGuard.needsResync(event.click, player.gameMode == GameMode.CREATIVE, preHashed))
                scheduleResync(player, sweep = player.gameMode == GameMode.CREATIVE)
            return
        }
        if (plugin.editorGui.isEditorInventory(event.inventory)) {
            plugin.editorGui.handleClick(event)
            if (event.isCancelled && player != null && GuiGuard.needsResync(event.click, player.gameMode == GameMode.CREATIVE, preHashed))
                scheduleResync(player, sweep = player.gameMode == GameMode.CREATIVE)
            return
        }
        // Outside our GUIs, never allow a leaked crate animation or editor display stack to be moved or swapped.
        if (GuiGuard.hasMarkedInClick(event)) {
            event.isCancelled = true
            player?.let { scheduleResync(it, sweep = true) }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onInventoryCreative(event: InventoryCreativeEvent) {
        val inGui = plugin.animations.isAnimationInventory(event.inventory) || plugin.editorGui.isEditorInventory(event.inventory)
        if (!inGui && !GuiGuard.hasMarkedInClick(event)) return
        event.isCancelled = true
        if (GuiGuard.isGuiItem(event.cursor)) event.cursor = ItemStack.empty()
        (event.whoClicked as? Player)?.let { scheduleResync(it, sweep = true) }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onInventoryClickMonitor(event: InventoryClickEvent) {
        if (event.isCancelled) return
        val anim = plugin.animations.isAnimationInventory(event.inventory)
        val editor = !anim && plugin.editorGui.isEditorInventory(event.inventory)
        if (!anim && !editor) return
        val player = event.whoClicked as? Player ?: return
        if (editor && event.clickedInventory === player.inventory &&
            GuiGuard.allowBottomPassThrough(plugin.editorGui.takesItems(event.inventory), event.click, event.action) &&
            !GuiGuard.hasMarkedInClick(event)
        ) return
        plugin.logger.warning("Another plugin un-cancelled a ${event.click} click in a XaliCrates GUI for ${player.name}; resyncing inventory.")
        scheduleResync(player, sweep = true)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onInventoryDrag(event: InventoryDragEvent) {
        if (plugin.animations.isAnimationInventory(event.inventory) || plugin.editorGui.isEditorInventory(event.inventory)) {
            event.isCancelled = true
            (event.whoClicked as? Player)?.let { scheduleResync(it, sweep = it.gameMode == GameMode.CREATIVE) }
        } else if (GuiGuard.isGuiItem(event.oldCursor) || GuiGuard.isGuiItem(event.cursor)) {
            event.isCancelled = true
            (event.whoClicked as? Player)?.let { scheduleResync(it, sweep = true) }
        } else if (event.view.topInventory is BeaconInventory &&
            (isProtectedCrateOrKey(event.oldCursor) || isProtectedCrateOrKey(event.cursor) || event.newItems.values.any(::isProtectedCrateOrKey))
        ) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onInventoryDragMonitor(event: InventoryDragEvent) {
        if (event.isCancelled) return
        if (!plugin.animations.isAnimationInventory(event.inventory) && !plugin.editorGui.isEditorInventory(event.inventory)) return
        val player = event.whoClicked as? Player ?: return
        plugin.logger.warning("Another plugin un-cancelled an inventory drag in a XaliCrates GUI for ${player.name}; resyncing inventory.")
        scheduleResync(player, sweep = true)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onRecipeBookClick(event: PlayerRecipeBookClickEvent) {
        if (!hasCratesGuiOpen(event.player)) return
        event.isCancelled = true
        scheduleResync(event.player)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onSwapHandItems(event: PlayerSwapHandItemsEvent) {
        val player = event.player
        val marked = GuiGuard.isGuiItem(event.mainHandItem) || GuiGuard.isGuiItem(event.offHandItem)
        if (!marked && !hasCratesGuiOpen(player)) return
        event.isCancelled = true
        scheduleResync(player, sweep = marked)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onDeath(event: PlayerDeathEvent) {
        val player = event.player
        event.drops.removeIf { GuiGuard.isGuiItem(it) }
        GuiGuard.sweep(player)
        if (hasCratesGuiOpen(player) || plugin.animations.isInAnimation(player.uniqueId)) {
            plugin.animations.handleDeath(player)
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onDeathMonitor(event: PlayerDeathEvent) {
        plugin.itemProtection.recordDeath(event.player)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onItemSpawn(event: ItemSpawnEvent) {
        plugin.itemProtection.onItemSpawn(event)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onEntitiesLoad(event: EntitiesLoadEvent) {
        val entities = event.entities
        plugin.itemProtection.onEntitiesLoaded(entities)
        if (entities.isNotEmpty()) {
            val array = entities.toTypedArray()
            plugin.animations.sweepOrphanedRollItems(array)
            plugin.placed.sweepOrphanedDisplayEntities(array)
        }
        val chunk = event.chunk
        plugin.placed.onChunkLoad(chunk.world.name, chunk.x, chunk.z)
    }

    @EventHandler(priority = EventPriority.MONITOR)
    fun onEntityRemove(event: EntityRemoveEvent) {
        plugin.itemProtection.onEntityRemove(event)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onItemDamage(event: EntityDamageEvent) {
        plugin.itemProtection.onEntityDamage(event)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onItemCombust(event: EntityCombustEvent) {
        plugin.itemProtection.onEntityCombust(event)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onItemDespawn(event: ItemDespawnEvent) {
        plugin.itemProtection.onItemDespawn(event)
    }

    private fun isProtectedCrateOrKey(stack: ItemStack?): Boolean =
        stack != null && !stack.isEmpty && (plugin.items.keyCrateIdOf(stack) != null || plugin.items.crateIdOf(stack) != null)

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareCraft(event: PrepareItemCraftEvent) {
        if (event.inventory.matrix.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) event.inventory.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onCraft(event: CraftItemEvent) {
        val player = event.whoClicked as? Player
        val hasGui = (player != null && hasCratesGuiOpen(player)) ||
            event.inventory.matrix.any { GuiGuard.isGuiItem(it) } ||
            GuiGuard.isGuiItem(event.currentItem)
        if (hasGui || event.inventory.matrix.any(::isProtectedCrateOrKey)) {
            event.isCancelled = true
            if (hasGui) player?.let { scheduleResync(it, sweep = true) }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onCrafterCraft(event: CrafterCraftEvent) {
        val crafter = event.block.state as? Crafter ?: return
        if (crafter.inventory.contents.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareAnvil(event: PrepareAnvilEvent) {
        if (event.inventory.contents.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) {
            event.result = null
            return
        }
        // Prevent anvil-renaming a plain item to forge a key when require-pdc-tag is disabled.
        if (isProtectedCrateOrKey(event.result)) event.result = null
    }

    /** Prevents disenchanting enchanted physical keys in a grindstone for infinite XP/Mending loops via deposit+claim. */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareGrindstone(event: PrepareGrindstoneEvent) {
        if (event.inventory.contents.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) event.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareSmithing(event: PrepareSmithingEvent) {
        if (event.inventory.contents.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) event.result = null
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onSmith(event: SmithItemEvent) {
        val player = event.whoClicked as? Player
        val hasGui = (player != null && hasCratesGuiOpen(player)) || event.inventory.contents.any { GuiGuard.isGuiItem(it) }
        if (hasGui || event.inventory.contents.any(::isProtectedCrateOrKey)) {
            event.isCancelled = true
            if (hasGui) player?.let { scheduleResync(it, sweep = true) }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareEnchant(event: PrepareItemEnchantEvent) {
        if (hasCratesGuiOpen(event.enchanter) || GuiGuard.isGuiItem(event.item) || isProtectedCrateOrKey(event.item)) {
            event.isCancelled = true
            if (GuiGuard.isGuiItem(event.item)) scheduleResync(event.enchanter, sweep = true)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onEnchant(event: EnchantItemEvent) {
        if (hasCratesGuiOpen(event.enchanter) || GuiGuard.isGuiItem(event.item) || isProtectedCrateOrKey(event.item)) {
            event.isCancelled = true
            if (GuiGuard.isGuiItem(event.item)) scheduleResync(event.enchanter, sweep = true)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onFurnaceSmelt(event: FurnaceSmeltEvent) {
        if (GuiGuard.isGuiItem(event.source) || isProtectedCrateOrKey(event.source)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onFurnaceBurn(event: FurnaceBurnEvent) {
        if (GuiGuard.isGuiItem(event.fuel) || isProtectedCrateOrKey(event.fuel)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBrew(event: BrewEvent) {
        if (event.contents.contents.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onDispense(event: BlockDispenseEvent) {
        if (GuiGuard.isGuiItem(event.item) || isProtectedCrateOrKey(event.item)) event.isCancelled = true
    }

    /** Stops physical keys and crates from being traded to villagers, paid to beacons, or processed in looms/stonecutters/cartography tables. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onWorkstationResultClick(event: InventoryClickEvent) {
        val top = event.view.topInventory
        if (top is BeaconInventory) {
            val hotbarItem = if (event.click == ClickType.NUMBER_KEY && event.hotbarButton in 0..8) event.whoClicked.inventory.getItem(event.hotbarButton) else null
            val offhandItem = if (event.click == ClickType.SWAP_OFFHAND) event.whoClicked.inventory.itemInOffHand else null
            if (isProtectedCrateOrKey(event.currentItem) ||
                isProtectedCrateOrKey(event.cursor) ||
                isProtectedCrateOrKey(hotbarItem) ||
                isProtectedCrateOrKey(offhandItem)
            ) event.isCancelled = true
            return
        }
        if (top !is MerchantInventory && top !is StonecutterInventory && top !is CartographyInventory && top !is LoomInventory) return
        if (event.slotType != InventoryType.SlotType.RESULT) return
        if (top.contents.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) event.isCancelled = true
    }

    /** Prevents eating/drinking edible physical keys or crates (e.g. golden apples, potions). */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onItemConsume(event: PlayerItemConsumeEvent) {
        if (GuiGuard.isGuiItem(event.item) || isProtectedCrateOrKey(event.item)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onTakeLecternBook(event: PlayerTakeLecternBookEvent) {
        if (hasCratesGuiOpen(event.player) || GuiGuard.isGuiItem(event.book)) {
            event.isCancelled = true
            scheduleResync(event.player, sweep = true)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onArmorStandManipulate(event: PlayerArmorStandManipulateEvent) {
        if (plugin.placed.byEntity(event.rightClicked) != null) {
            event.isCancelled = true
            return
        }
        if (GuiGuard.isGuiItem(event.playerItem) || GuiGuard.isGuiItem(event.armorStandItem) || hasCratesGuiOpen(event.player)) {
            event.isCancelled = true
            scheduleResync(event.player, sweep = true)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onDrop(event: PlayerDropItemEvent) {
        if (GuiGuard.isGuiItem(event.itemDrop.itemStack)) {
            event.itemDrop.remove()
            scheduleResync(event.player, sweep = true)
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPickup(event: EntityPickupItemEvent) {
        if (plugin.animations.isRollItem(event.item) || GuiGuard.isGuiItem(event.item.itemStack)) {
            event.isCancelled = true
            if (!plugin.animations.isFloatingItem(event.item.uniqueId)) event.item.remove()
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onInventoryPickupItem(event: InventoryPickupItemEvent) {
        if (plugin.animations.isRollItem(event.item) || GuiGuard.isGuiItem(event.item.itemStack)) {
            event.isCancelled = true
            if (!plugin.animations.isFloatingItem(event.item.uniqueId)) event.item.remove()
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onItemMerge(event: ItemMergeEvent) {
        if (plugin.animations.isRollItem(event.entity) ||
            plugin.animations.isRollItem(event.target) ||
            GuiGuard.isGuiItem(event.entity.itemStack) ||
            GuiGuard.isGuiItem(event.target.itemStack)
        ) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onInventoryMoveItem(event: InventoryMoveItemEvent) {
        if (GuiGuard.isGuiItem(event.item)) event.isCancelled = true
    }

    @EventHandler
    fun onInventoryClose(event: InventoryCloseEvent) {
        val player = event.player as? Player
        if (plugin.animations.isAnimationInventory(event.inventory)) {
            plugin.animations.handleClose(event)
            player?.let { scheduleResync(it, sweep = true) }
        } else if (plugin.editorGui.isEditorInventory(event.inventory)) {
            player?.let { scheduleResync(it, sweep = true) }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onInteract(event: PlayerInteractEvent) {
        val player = event.player
        val item = event.item
        if (GuiGuard.isGuiItem(item)) {
            event.isCancelled = true
            scheduleResync(player, sweep = true)
            return
        }
        if (event.hand == EquipmentSlot.OFF_HAND) {
            // Prevent placing, throwing, or consuming a physical crate key or crate from the off-hand.
            if ((event.action == Action.RIGHT_CLICK_BLOCK || event.action == Action.RIGHT_CLICK_AIR) && isProtectedCrateOrKey(item))
                event.isCancelled = true
            return
        }
        val action = event.action

        // Clicked a placed crate block (or furniture barrier)
        if (action == Action.RIGHT_CLICK_BLOCK || action == Action.LEFT_CLICK_BLOCK) {
            val placed = (event.clickedBlock ?: event.interactionPoint?.block)?.let { plugin.placed.at(it.location) }
            if (placed != null) {
                // Let sneaking admins break placed crates without opening the preview GUI.
                if (action == Action.LEFT_CLICK_BLOCK && player.isSneaking && player.hasPermission(Permissions.ADMIN)) return
                event.isCancelled = true
                if (action == Action.RIGHT_CLICK_BLOCK) handlePlacedRightClick(player, placed)
                else handlePlacedLeftClick(player, placed)
                return
            }
        }

        // Open physical crate in hand (right-click air), and prevent throwing/consuming non-block physical crate items
        if ((action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) && item != null) {
            val crateId = plugin.items.crateIdOf(item)
            if (crateId != null) {
                if (action == Action.RIGHT_CLICK_AIR && plugin.config.data.crates.openInHand &&
                    (!plugin.config.data.crates.sneakForOpenInHand || player.isSneaking)
                ) {
                    event.isCancelled = true
                    val crate = plugin.crates[crateId] ?: return
                    if (crate.isMultiCrate) {
                        plugin.menuHook.openCratesHub(player, crateId)
                    } else {
                        plugin.openService.open(
                            player = player,
                            crateId = crateId,
                            placed = null,
                            force = false,
                            skipAnimation = false,
                            virtual = false,
                            onConfirmedStart = { plugin.keys.consumePhysicalCrate(player, crateId) },
                        )
                    }
                    return
                }
                if (!item.type.isBlock && !(action == Action.RIGHT_CLICK_BLOCK && plugin.worldBridge?.isPlaceableItem(item) == true)) {
                    event.isCancelled = true
                    return
                }
            }
        }

        // Physical key click actions & left-click preview
        if (item != null) {
            val keyCrateId = plugin.items.keyCrateIdOf(item)
            if (keyCrateId != null) {
                val crate = plugin.crates[keyCrateId] ?: return
                if (!plugin.config.data.keys.allowLeftClickInteraction || action != Action.LEFT_CLICK_BLOCK) event.isCancelled = true
                if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
                    if (crate.key.leftClickPreview && !crate.isMultiCrate) plugin.menuHook.openPreview(player, keyCrateId)
                    runVerifiedKeyCommands(player, item, keyCrateId, if (player.isSneaking) crate.key.commands.shiftLeftClick else crate.key.commands.leftClick)
                } else if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) {
                    runVerifiedKeyCommands(player, item, keyCrateId, if (player.isSneaking) crate.key.commands.shiftRightClick else crate.key.commands.rightClick)
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onInteractEntity(event: PlayerInteractEntityEvent) {
        val held = if (event.hand == EquipmentSlot.OFF_HAND) event.player.inventory.itemInOffHand else event.player.inventory.itemInMainHand
        if (GuiGuard.isGuiItem(held)) {
            event.isCancelled = true
            scheduleResync(event.player, sweep = true)
            return
        }
        val placed = plugin.placed.byEntity(event.rightClicked)
        if (placed == null) {
            if (isProtectedCrateOrKey(held)) event.isCancelled = true
            return
        }
        event.isCancelled = true
        if (event.hand == EquipmentSlot.OFF_HAND) return
        handlePlacedRightClick(event.player, placed)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onEntityLeftClick(event: EntityDamageByEntityEvent) {
        val placed = plugin.placed.byDisplayEntity(event.entity) ?: return
        event.isCancelled = true
        val player = event.damager as? Player ?: return
        handlePlacedLeftClick(player, placed)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockPlace(event: BlockPlaceEvent) {
        val player = event.player
        if (GuiGuard.isGuiItem(event.itemInHand)) {
            event.isCancelled = true
            scheduleResync(player, sweep = true)
            return
        }
        if (plugin.items.keyCrateIdOf(event.itemInHand) != null) {
            event.isCancelled = true
            return
        }
        val crateId = plugin.items.crateIdOf(event.itemInHand)
        if (crateId != null && plugin.worldBridge?.handlesCustomPlace(event.itemInHand) == true) {
            // Custom block and furniture crate items are validated and registered by their hook's own place event.
            return
        }
        // Never allow placing any block (or dynamic crate) on top of an existing placed block/entity crate.
        if (plugin.placed.at(event.block.location) != null) {
            event.isCancelled = true
            return
        }
        if (crateId != null && !canPlaceCrateAt(player, crateId, event.block.location, checkHeadroom = true)) event.isCancelled = true
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockPlaceMonitor(event: BlockPlaceEvent) {
        val crateId = plugin.items.crateIdOf(event.itemInHand)
        if (crateId == null) {
            plugin.luckyChests.recordPlacedBlock(event.block)
            return
        }
        if (plugin.worldBridge?.handlesCustomPlace(event.itemInHand) == true) return
        if (plugin.placed.at(event.block.location) != null) return
        registerPlacedCrateFromItem(event.player, crateId, event.block.location)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockBreak(event: BlockBreakEvent) {
        val placed = plugin.placed.at(event.block.location) ?: return
        event.isCancelled = true
        handlePlacedBreak(event.player, placed)
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    fun onBlockBreakMonitor(event: BlockBreakEvent) {
        val block = event.block
        if (plugin.placed.at(block.location) != null) return
        plugin.luckyChests.handleBlockBreak(event.player, block)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) {
        if (plugin.placed.count() == 0) return
        val iter = event.blockList().iterator()
        while (iter.hasNext()) {
            val block = iter.next()
            val placed = plugin.placed.at(block.location) ?: continue
            val crate = plugin.crates[placed.crateId]
            if (crate != null && crate.obtain == ObtainMethod.DYNAMIC && plugin.config.data.crates.explosionsDestroyDynamic) {
                plugin.placed.removeAt(block.location, clearBlock = true)
            } else {
                iter.remove()
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockExplode(event: BlockExplodeEvent) {
        if (plugin.placed.count() == 0) return
        val iter = event.blockList().iterator()
        while (iter.hasNext()) {
            val block = iter.next()
            val placed = plugin.placed.at(block.location) ?: continue
            val crate = plugin.crates[placed.crateId]
            if (crate != null && crate.obtain == ObtainMethod.DYNAMIC && plugin.config.data.crates.explosionsDestroyDynamic) {
                plugin.placed.removeAt(block.location, clearBlock = true)
            } else {
                iter.remove()
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPistonExtend(event: BlockPistonExtendEvent) {
        if (plugin.placed.count() > 0 && event.blocks.any { plugin.placed.at(it.location) != null }) {
            event.isCancelled = true
            return
        }
        plugin.luckyChests.handlePistonMove(event.blocks, event.direction)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPistonRetract(event: BlockPistonRetractEvent) {
        if (plugin.placed.count() > 0 && event.blocks.any { plugin.placed.at(it.location) != null }) {
            event.isCancelled = true
            return
        }
        plugin.luckyChests.handlePistonMove(event.blocks, event.direction)
    }

    /** Protects placed crate blocks (especially player heads) from being washed away by liquids. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onLiquidFlow(event: BlockFromToEvent) {
        if (plugin.placed.count() > 0 && plugin.placed.at(event.toBlock.location) != null) event.isCancelled = true
    }

    /** Protects placed crate blocks from Endermen, Withers, and falling-block gravity conversions, and tracks falling-block landings against lucky-chest farming. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onEntityChangeBlock(event: EntityChangeBlockEvent) {
        if (plugin.placed.count() > 0 && plugin.placed.at(event.block.location) != null) {
            event.isCancelled = true
            return
        }
        if (event.entity is FallingBlock && event.to.isSolid) plugin.luckyChests.recordPlacedBlock(event.block)
    }

    /** Protects flammable placed crate blocks from fire destruction. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockBurn(event: BlockBurnEvent) {
        if (plugin.placed.count() > 0 && plugin.placed.at(event.block.location) != null) event.isCancelled = true
    }

    /** Protects ice/coral/snow placed crate blocks from melting or fading. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockFade(event: BlockFadeEvent) {
        if (plugin.placed.count() > 0 && plugin.placed.at(event.block.location) != null) event.isCancelled = true
    }

    /** Protects placed crate blocks from being overwritten by growing trees or giant mushrooms. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onStructureGrow(event: StructureGrowEvent) {
        if (plugin.placed.count() == 0) return
        event.blocks.removeIf { plugin.placed.at(it.location) != null }
    }

    /** Protects entity-display crates from being abducted by boats or minecarts. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onVehicleEnter(event: VehicleEnterEvent) {
        if (plugin.placed.byEntity(event.entered) != null) event.isCancelled = true
    }

    /** Protects entity-display crates from being leashed. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onLeashEntity(event: PlayerLeashEntityEvent) {
        if (plugin.placed.byEntity(event.entity) != null) event.isCancelled = true
    }

    /** Protects entity-display crates from lightning/zombification/cure transformations. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onEntityTransform(event: EntityTransformEvent) {
        if (plugin.placed.byEntity(event.entity) != null) event.isCancelled = true
    }

    /** Protects entity-display crates from being pushed through portals. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onEntityPortal(event: EntityPortalEvent) {
        if (plugin.placed.byEntity(event.entity) != null) event.isCancelled = true
    }

    /** Prevents hostile mobs from targeting entity-display crates (e.g. villagers). */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onEntityTarget(event: EntityTargetEvent) {
        val target = event.target ?: return
        if (plugin.placed.byEntity(target) != null) event.isCancelled = true
    }

    /**
     * Runs `key.commands` only when the held key is usable in the player's gamemode and—for serialized keys—still
     * `ACTIVE` in [PhysicalKeyRepository], so copied, used, revoked, or creative-cloned keys cannot trigger key commands.
     */
    private fun runVerifiedKeyCommands(player: Player, stack: ItemStack, crateId: String, commands: List<String>) {
        if (commands.isEmpty()) return
        if (!plugin.keys.mayUsePhysical(player)) return
        if (plugin.keys.usableKeyCrate(stack) != crateId) return
        val now = System.currentTimeMillis()
        val prev = keyCommandLastMs.put(player.uniqueId, now) ?: 0L
        if (now - prev < 500L) return
        val serial = plugin.items.keySerialOf(stack)
        if (serial == null) {
            runKeyCommands(player, commands)
            return
        }
        plugin.scope.launch {
            val rec = runCatching { PhysicalKeyRepository.find(serial) }.getOrNull()
            if (rec != null && rec.crateId == crateId && rec.state == KeyState.ACTIVE) {
                player.runTask(plugin) {
                    if (player.isOnline && !player.isDead) runKeyCommands(player, commands)
                }
            }
        }
    }

    private fun runKeyCommands(player: Player, commands: List<String>) {
        val papi = if (plugin.hasPlaceholders) CratesExpansion::parse else null
        for (raw in commands) {
            val base = raw.replace("%player%", player.name).replace("{player}", player.name)
            val expanded = PlayerPlaceholders.applyWithPapi(player, base, papi).filter { !it.isISOControl() }
            if (expanded.startsWith("player:", ignoreCase = true)) {
                val cmd = expanded.substringAfter(':').trim().removePrefix("/")
                player.runTask(plugin) { player.performCommand(cmd) }
            } else {
                plugin.runConsoleCommand(expanded.removePrefix("/"))
            }
        }
    }
}
