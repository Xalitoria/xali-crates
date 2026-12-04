package mc.xalitoria.crates.paper.gui

import org.bukkit.NamespacedKey
import org.bukkit.block.Container
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BlockStateMeta
import org.bukkit.inventory.meta.BundleMeta
import org.bukkit.persistence.PersistentDataType

/**
 * Pure click-filtering, resync and display-item-marking rules for XaliCrates' own programmatic inventories
 * (crate opening animations and the non-editable admin crate editor).
 */
object GuiGuard {
    /** Persistent-data marker stamped only onto GUI display items, never onto real rewards or physical keys. */
    val GUI_ITEM_MARK = NamespacedKey("xalicrates", "gui_item")

    private const val MAX_CONTAINER_DEPTH = 4

    /** Click types allowed to activate animation/editor buttons. */
    val HANDLED_CLICKS: Set<ClickType> = setOf(
        ClickType.LEFT,
        ClickType.RIGHT,
        ClickType.SHIFT_LEFT,
        ClickType.SHIFT_RIGHT,
        ClickType.MIDDLE,
    )

    /** Click types permitted in the player's own bottom inventory when picking up an item to drop onto an editor slot. */
    val OFFERING_CLICKS: Set<ClickType> = setOf(
        ClickType.LEFT,
        ClickType.RIGHT,
    )

    /**
     * Bottom-only `InventoryAction`s permitted when passing a click through to the player's own inventory on
     * `RewardsList`. Explicitly excludes cross-inventory moves (`MOVE_TO_OTHER_INVENTORY`, `COLLECT_TO_CURSOR`),
     * hotbar/offhand swaps, drops, creative clones, and `UNKNOWN`.
     */
    val BOTTOM_OFFERING_ACTIONS: Set<InventoryAction> = setOf(
        InventoryAction.NOTHING,
        InventoryAction.PICKUP_ALL,
        InventoryAction.PICKUP_HALF,
        InventoryAction.PICKUP_ONE,
        InventoryAction.PICKUP_SOME,
        InventoryAction.PLACE_ALL,
        InventoryAction.PLACE_ONE,
        InventoryAction.PLACE_SOME,
        InventoryAction.SWAP_WITH_CURSOR,
        InventoryAction.PICKUP_FROM_BUNDLE,
        InventoryAction.PICKUP_ALL_INTO_BUNDLE,
        InventoryAction.PICKUP_SOME_INTO_BUNDLE,
        InventoryAction.PLACE_FROM_BUNDLE,
        InventoryAction.PLACE_ALL_INTO_BUNDLE,
        InventoryAction.PLACE_SOME_INTO_BUNDLE,
    )

    /** Cancelled click types that should trigger a debounced next-tick `player.updateInventory()` resync. */
    val RESYNC_CLICKS: Set<ClickType> = setOf(
        ClickType.NUMBER_KEY,
        ClickType.SWAP_OFFHAND,
        ClickType.DROP,
        ClickType.CONTROL_DROP,
        ClickType.DOUBLE_CLICK,
        ClickType.CREATIVE,
        ClickType.MIDDLE,
        ClickType.UNKNOWN,
    )

    fun isHandledClick(click: ClickType): Boolean = click in HANDLED_CLICKS

    /**
     * Whether a bottom-inventory click may pass through so the player can pick up an item onto their cursor.
     * Blocks `SHIFT_LEFT`/`SHIFT_RIGHT` (A1), `DOUBLE_CLICK` (`COLLECT_TO_CURSOR`, A2), hotbar swaps and drops.
     */
    fun allowBottomPassThrough(allowPickup: Boolean, click: ClickType): Boolean =
        allowPickup && click in OFFERING_CLICKS

    /** Action-aware check for bottom-inventory pass-through on `RewardsList` (also blocks unexpected/cross-inventory actions). */
    fun allowBottomPassThrough(allowPickup: Boolean, click: ClickType, action: InventoryAction): Boolean =
        allowPickup && click in OFFERING_CLICKS && action in BOTTOM_OFFERING_ACTIONS

    fun needsResync(click: ClickType, creative: Boolean, preHashedClient: Boolean = false): Boolean =
        creative || preHashedClient || click in RESYNC_CLICKS

    /** Marks [stack] as a XaliCrates GUI display stack so leaked copies or creative clones are recognized and swept. */
    fun mark(stack: ItemStack): ItemStack {
        if (!stack.isEmpty) {
            stack.editMeta { it.persistentDataContainer.set(GUI_ITEM_MARK, PersistentDataType.BYTE, 1) }
        }
        return stack
    }

    /**
     * Whether [stack] is a marked XaliCrates GUI display stack, or is a bundle / container item (such as a shulker box)
     * holding one nested inside (up to [MAX_CONTAINER_DEPTH] levels).
     */
    fun isGuiItem(stack: ItemStack?, depth: Int = 0): Boolean {
        if (stack == null || stack.isEmpty || !stack.hasItemMeta()) return false
        val meta = stack.itemMeta ?: return false
        if (meta.persistentDataContainer.has(GUI_ITEM_MARK, PersistentDataType.BYTE)) return true
        if (depth >= MAX_CONTAINER_DEPTH) return false
        if (meta is BundleMeta) {
            if (meta.items.any { isGuiItem(it, depth + 1) }) return true
        }
        if (meta is BlockStateMeta && meta.hasBlockState()) {
            val state = runCatching { meta.blockState }.getOrNull()
            if (state is Container && state.inventory.contents.any { isGuiItem(it, depth + 1) }) return true
        }
        return false
    }

    /** Whether any stack involved in [event] (clicked slot, cursor, swapped hotbar slot, or off-hand) is a marked GUI item. */
    fun hasMarkedInClick(event: InventoryClickEvent): Boolean {
        if (isGuiItem(event.currentItem) || isGuiItem(event.cursor)) return true
        val player = event.whoClicked as? Player ?: return false
        val hotbar = event.hotbarButton
        if (hotbar in 0..8 && isGuiItem(player.inventory.getItem(hotbar))) return true
        if (event.click == ClickType.SWAP_OFFHAND && isGuiItem(player.inventory.itemInOffHand)) return true
        return false
    }

    /** Removes any stray marked GUI display stacks from [player]'s inventory, ender chest and cursor. */
    fun sweep(player: Player): Int {
        var removed = 0
        for (inventory in listOf(player.inventory, player.enderChest)) {
            for (slot in 0 until inventory.size) {
                if (isGuiItem(inventory.getItem(slot))) {
                    inventory.setItem(slot, null)
                    removed++
                }
            }
        }
        if (isGuiItem(player.itemOnCursor)) {
            player.setItemOnCursor(null)
            removed++
        }
        return removed
    }
}
