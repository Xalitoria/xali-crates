package mc.xalitoria.crates.paper.listener

import com.destroystokyo.paper.event.player.PlayerRecipeBookClickEvent
import com.xalitoria.util.bukkit.runConsoleCommand
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.bukkit.runTaskLater
import com.xalitoria.util.message.send
import io.papermc.paper.event.player.AsyncChatEvent
import kotlinx.coroutines.launch
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.model.ObtainMethod
import mc.xalitoria.crates.paper.gui.Clients
import mc.xalitoria.crates.paper.gui.GuiGuard
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.block.BlockFace
import org.bukkit.block.Crafter
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.EventPriority
import org.bukkit.event.Listener
import org.bukkit.event.block.Action
import org.bukkit.event.block.BlockBreakEvent
import org.bukkit.event.block.BlockBurnEvent
import org.bukkit.event.block.BlockDispenseEvent
import org.bukkit.event.block.BlockExplodeEvent
import org.bukkit.event.block.BlockFromToEvent
import org.bukkit.event.block.BlockPistonExtendEvent
import org.bukkit.event.block.BlockPistonRetractEvent
import org.bukkit.event.block.BlockPlaceEvent
import org.bukkit.event.block.CrafterCraftEvent
import org.bukkit.event.enchantment.EnchantItemEvent
import org.bukkit.event.enchantment.PrepareItemEnchantEvent
import org.bukkit.event.entity.EntityChangeBlockEvent
import org.bukkit.event.entity.EntityDamageByEntityEvent
import org.bukkit.event.entity.EntityExplodeEvent
import org.bukkit.event.entity.EntityPickupItemEvent
import org.bukkit.event.entity.ItemMergeEvent
import org.bukkit.event.entity.PlayerDeathEvent
import org.bukkit.event.inventory.BrewEvent
import org.bukkit.event.inventory.CraftItemEvent
import org.bukkit.event.inventory.FurnaceBurnEvent
import org.bukkit.event.inventory.FurnaceSmeltEvent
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
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerSwapHandItemsEvent
import org.bukkit.event.player.PlayerTakeLecternBookEvent
import org.bukkit.event.world.ChunkLoadEvent
import org.bukkit.inventory.CartographyInventory
import org.bukkit.inventory.EquipmentSlot
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.MerchantInventory
import org.bukkit.inventory.StonecutterInventory
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * All Folia-safe world, inventory, chat and connection listeners for XaliCrates.
 */
class CrateListeners(private val plugin: XaliCrates) : Listener {
    private val resyncPending = ConcurrentHashMap<UUID, Boolean>()

    private fun scheduleResync(player: Player, sweep: Boolean = false) {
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
            if (shouldSweep || player.gameMode == GameMode.CREATIVE) GuiGuard.sweep(player)
            player.updateInventory()
        }
    }

    private fun hasCratesGuiOpen(player: Player): Boolean {
        val top = player.openInventory.topInventory
        return plugin.animations.isAnimationInventory(top) || plugin.editorGui.isEditorInventory(top)
    }

    @EventHandler
    fun onChunkLoad(event: ChunkLoadEvent) {
        val chunk = event.chunk
        plugin.placed.onChunkLoad(chunk.world.name, chunk.x, chunk.z)
    }

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        GuiGuard.sweep(player)
        val uuid = player.uniqueId
        plugin.scope.launch {
            runCatching {
                plugin.keys.load(uuid)
                plugin.openService.loadPlayer(uuid)
            }
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        val player = event.player
        resyncPending.remove(player.uniqueId)
        plugin.animations.handleQuit(player)
        plugin.proximity.forget(player.uniqueId)
        plugin.editorGui.forget(player.uniqueId)
        plugin.keys.forget(player.uniqueId)
        plugin.openService.forgetPlayer(player.uniqueId)
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    fun onChat(event: AsyncChatEvent) {
        val player = event.player
        if (!plugin.editorGui.hasChatPrompt(player.uniqueId)) return
        event.isCancelled = true
        val plain = PlainTextComponentSerializer.plainText().serialize(event.message())
        plugin.editorGui.handleChat(player, plain)
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onInventoryClick(event: InventoryClickEvent) {
        val player = event.whoClicked as? Player
        if (player != null && (!player.isOnline || player.isDead)) {
            if (plugin.animations.isAnimationInventory(event.inventory) ||
                plugin.editorGui.isEditorInventory(event.inventory) ||
                GuiGuard.hasMarkedInClick(event)
            ) {
                event.isCancelled = true
            }
            return
        }
        val preHashed = player != null && Clients.isPreHashedClickClient(player)
        if (plugin.animations.isAnimationInventory(event.inventory)) {
            plugin.animations.handleClick(event)
            if (player != null && GuiGuard.needsResync(event.click, player.gameMode == GameMode.CREATIVE, preHashed)) {
                scheduleResync(player, sweep = player.gameMode == GameMode.CREATIVE)
            }
            return
        }
        if (plugin.editorGui.isEditorInventory(event.inventory)) {
            plugin.editorGui.handleClick(event)
            if (event.isCancelled && player != null && GuiGuard.needsResync(event.click, player.gameMode == GameMode.CREATIVE, preHashed)) {
                scheduleResync(player, sweep = player.gameMode == GameMode.CREATIVE)
            }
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
        val marked = GuiGuard.hasMarkedInClick(event)
        if (!inGui && !marked) return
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
            GuiGuard.allowBottomPassThrough(plugin.editorGui.isRewardsListInventory(event.inventory), event.click, event.action) &&
            !GuiGuard.hasMarkedInClick(event)
        ) {
            return
        }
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

    private fun isProtectedCrateOrKey(stack: ItemStack?): Boolean =
        stack != null && !stack.isEmpty && (plugin.items.keyCrateIdOf(stack) != null || plugin.items.crateIdOf(stack) != null)

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareCraft(event: PrepareItemCraftEvent) {
        if (event.inventory.matrix.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) {
            event.inventory.result = null
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onCraft(event: CraftItemEvent) {
        val player = event.whoClicked as? Player
        val hasGui = (player != null && hasCratesGuiOpen(player)) ||
            event.inventory.matrix.any { GuiGuard.isGuiItem(it) } ||
            GuiGuard.isGuiItem(event.currentItem)
        val hasKeyOrCrate = event.inventory.matrix.any(::isProtectedCrateOrKey)
        if (hasGui || hasKeyOrCrate) {
            event.isCancelled = true
            if (hasGui) player?.let { scheduleResync(it, sweep = true) }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onCrafterCraft(event: CrafterCraftEvent) {
        val crafter = event.block.state as? Crafter ?: return
        if (crafter.inventory.contents.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareAnvil(event: PrepareAnvilEvent) {
        if (event.inventory.contents.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) {
            event.result = null
            return
        }
        // Prevent anvil-renaming a plain item to forge a key when require-pdc-tag is disabled.
        val result = event.result
        if (result != null && isProtectedCrateOrKey(result)) {
            event.result = null
        }
    }

    /** Prevents disenchanting enchanted physical keys in a grindstone for infinite XP/Mending loops via deposit+claim. */
    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareGrindstone(event: PrepareGrindstoneEvent) {
        if (event.inventory.contents.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) {
            event.result = null
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onPrepareSmithing(event: PrepareSmithingEvent) {
        if (event.inventory.contents.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) {
            event.result = null
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onSmith(event: SmithItemEvent) {
        val player = event.whoClicked as? Player
        val hasGui = (player != null && hasCratesGuiOpen(player)) ||
            event.inventory.contents.any { GuiGuard.isGuiItem(it) }
        val hasKeyOrCrate = event.inventory.contents.any(::isProtectedCrateOrKey)
        if (hasGui || hasKeyOrCrate) {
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

    /** Stops physical keys and crates from being traded to villagers or processed in stonecutters/cartography tables. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onWorkstationResultClick(event: InventoryClickEvent) {
        val top = event.view.topInventory
        if (top !is MerchantInventory && top !is StonecutterInventory && top !is CartographyInventory) return
        if (event.slotType != InventoryType.SlotType.RESULT) return
        if (top.contents.any { GuiGuard.isGuiItem(it) || isProtectedCrateOrKey(it) }) {
            event.isCancelled = true
        }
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
        if (plugin.animations.isFloatingItem(event.item.uniqueId) || GuiGuard.isGuiItem(event.item.itemStack)) {
            event.isCancelled = true
            if (!plugin.animations.isFloatingItem(event.item.uniqueId)) event.item.remove()
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onInventoryPickupItem(event: InventoryPickupItemEvent) {
        if (plugin.animations.isFloatingItem(event.item.uniqueId) || GuiGuard.isGuiItem(event.item.itemStack)) {
            event.isCancelled = true
            if (!plugin.animations.isFloatingItem(event.item.uniqueId)) event.item.remove()
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onItemMerge(event: ItemMergeEvent) {
        val srcFloating = plugin.animations.isFloatingItem(event.entity.uniqueId)
        val dstFloating = plugin.animations.isFloatingItem(event.target.uniqueId)
        if (srcFloating || dstFloating || GuiGuard.isGuiItem(event.entity.itemStack) || GuiGuard.isGuiItem(event.target.itemStack)) {
            event.isCancelled = true
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    fun onInventoryMoveItem(event: InventoryMoveItemEvent) {
        if (GuiGuard.isGuiItem(event.item)) {
            event.isCancelled = true
        }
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
            if ((event.action == Action.RIGHT_CLICK_BLOCK || event.action == Action.RIGHT_CLICK_AIR) && isProtectedCrateOrKey(item)) {
                event.isCancelled = true
            }
            return
        }
        val action = event.action

        // Clicked a placed crate block
        if ((action == Action.RIGHT_CLICK_BLOCK || action == Action.LEFT_CLICK_BLOCK) && event.clickedBlock != null) {
            val block = event.clickedBlock!!
            val placed = plugin.placed.at(block.location)
            if (placed != null) {
                event.isCancelled = true
                if (action == Action.RIGHT_CLICK_BLOCK) {
                    plugin.openService.open(
                        player = player,
                        crateId = placed.crateId,
                        placed = placed,
                        force = false,
                        skipAnimation = false,
                        virtual = false,
                        openAllShiftClick = player.isSneaking,
                    )
                } else {
                    val crate = plugin.crates[placed.crateId]
                    if (crate != null && !crate.isMultiCrate) {
                        plugin.menuHook.openPreview(player, placed.crateId)
                    }
                }
                return
            }
        }

        // Open physical crate in hand (right-click air)
        if (action == Action.RIGHT_CLICK_AIR && item != null && plugin.config.data.crates.openInHand) {
            if (!plugin.config.data.crates.sneakForOpenInHand || player.isSneaking) {
                val crateId = plugin.items.crateIdOf(item)
                if (crateId != null) {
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
            }
        }

        // Physical key click actions & left-click preview
        if (item != null) {
            val keyCrateId = plugin.items.keyCrateIdOf(item)
            if (keyCrateId != null) {
                val crate = plugin.crates[keyCrateId] ?: return
                if (!plugin.config.data.keys.allowLeftClickInteraction || action != Action.LEFT_CLICK_BLOCK) {
                    event.isCancelled = true
                }
                if (action == Action.LEFT_CLICK_AIR || action == Action.LEFT_CLICK_BLOCK) {
                    if (crate.key.leftClickPreview && !crate.isMultiCrate) {
                        plugin.menuHook.openPreview(player, keyCrateId)
                    }
                    val cmds = if (player.isSneaking) crate.key.commands.shiftLeftClick else crate.key.commands.leftClick
                    runKeyCommands(player, cmds)
                } else if (action == Action.RIGHT_CLICK_AIR || action == Action.RIGHT_CLICK_BLOCK) {
                    val cmds = if (player.isSneaking) crate.key.commands.shiftRightClick else crate.key.commands.rightClick
                    runKeyCommands(player, cmds)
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
        if (event.hand == EquipmentSlot.OFF_HAND) return
        event.isCancelled = true
        plugin.openService.open(
            player = event.player,
            crateId = placed.crateId,
            placed = placed,
            force = false,
            skipAnimation = false,
            virtual = false,
            openAllShiftClick = event.player.isSneaking,
        )
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onEntityLeftClick(event: EntityDamageByEntityEvent) {
        val placed = plugin.placed.byEntity(event.entity) ?: return
        event.isCancelled = true
        val player = event.damager as? Player ?: return
        val crate = plugin.crates[placed.crateId] ?: return
        if (!crate.isMultiCrate) plugin.menuHook.openPreview(player, placed.crateId)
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
        // Never allow placing any block (or dynamic crate) on top of an existing placed block/entity crate.
        if (plugin.placed.at(event.block.location) != null) {
            event.isCancelled = true
            return
        }
        val crateId = plugin.items.crateIdOf(event.itemInHand)
        if (crateId == null) {
            plugin.luckyChests.recordPlacedBlock(event.block)
            return
        }
        val crate = plugin.crates[crateId] ?: return
        val msg = plugin.messageConfig.data
        if (!crate.enabled) {
            event.isCancelled = true
            player send msg.crate.disabled
            return
        }
        if (!event.block.getRelative(BlockFace.UP).type.isAir) {
            event.isCancelled = true
            player send msg.crate.deniedPlace
            return
        }
        if (player.gameMode == GameMode.CREATIVE && !plugin.config.data.crates.placeCreative) {
            event.isCancelled = true
            player send msg.crate.denyCreative
            return
        }
        if (crate.obtain == ObtainMethod.STATIC &&
            !player.hasPermission(Permissions.ADMIN) &&
            !player.hasPermission(Permissions.PLACE_BYPASS)
        ) {
            event.isCancelled = true
            player send msg.crate.deniedPlaceStatic
            return
        }
        val placed = plugin.placed.place(event.block.location, crateId, setBlock = false) ?: return
        player send msg.crate.placedSuccess(plugin.filler, plugin.displayNameOf(crateId, crate), "${event.block.x}, ${event.block.y}, ${event.block.z}")
        if (crate.obtain == ObtainMethod.DYNAMIC && !crate.key.required) {
            player.runTaskLater(plugin, 1L) {
                plugin.openService.open(player, crateId, placed, force = false, skipAnimation = false, virtual = false)
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockBreak(event: BlockBreakEvent) {
        val block = event.block
        val placed = plugin.placed.at(block.location)
        if (placed != null) {
            event.isCancelled = true
            return
        }
        if (plugin.luckyChests.handleBlockBreak(event.player, block)) {
            event.isCancelled = true
            event.isDropItems = false
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onEntityExplode(event: EntityExplodeEvent) {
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
        if (event.blocks.any { plugin.placed.at(it.location) != null }) {
            event.isCancelled = true
            return
        }
        plugin.luckyChests.handlePistonMove(event.blocks, event.direction)
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onPistonRetract(event: BlockPistonRetractEvent) {
        if (event.blocks.any { plugin.placed.at(it.location) != null }) {
            event.isCancelled = true
            return
        }
        plugin.luckyChests.handlePistonMove(event.blocks, event.direction)
    }

    /** Protects placed crate blocks (especially player heads) from being washed away by liquids. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onLiquidFlow(event: BlockFromToEvent) {
        if (plugin.placed.at(event.toBlock.location) != null) event.isCancelled = true
    }

    /** Protects placed crate blocks from Endermen, Withers, and falling-block gravity conversions. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onEntityChangeBlock(event: EntityChangeBlockEvent) {
        if (plugin.placed.at(event.block.location) != null) event.isCancelled = true
    }

    /** Protects flammable placed crate blocks from fire destruction. */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    fun onBlockBurn(event: BlockBurnEvent) {
        if (plugin.placed.at(event.block.location) != null) event.isCancelled = true
    }

    private fun runKeyCommands(player: Player, commands: List<String>) {
        for (raw in commands) {
            val expanded = raw.replace("%player%", player.name).replace("{player}", player.name)
            if (expanded.startsWith("player:", ignoreCase = true)) {
                val cmd = expanded.substringAfter(':').trim().removePrefix("/")
                player.runTask(plugin) { player.performCommand(cmd) }
            } else {
                plugin.runConsoleCommand(expanded.removePrefix("/"))
            }
        }
    }
}
