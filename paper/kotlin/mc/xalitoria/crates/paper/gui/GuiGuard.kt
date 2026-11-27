package mc.xalitoria.crates.paper.gui

import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType

/**
 * Pure click-filtering, resync and display-item-marking rules for XaliCrates' own programmatic inventories
 * (crate opening animations and the non-editable admin crate editor).
 */
object GuiGuard {
    /** Persistent-data marker stamped only onto GUI display items, never onto real rewards or physical keys. */
    val GUI_ITEM_MARK = NamespacedKey("xalicrates", "gui_item")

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

    fun needsResync(click: ClickType, creative: Boolean): Boolean =
        creative || click in RESYNC_CLICKS

    /** Marks [stack] as a XaliCrates GUI display stack so leaked copies or creative clones are recognized and swept. */
    fun mark(stack: ItemStack): ItemStack {
        if (!stack.isEmpty) {
            stack.editMeta { it.persistentDataContainer.set(GUI_ITEM_MARK, PersistentDataType.BYTE, 1) }
        }
        return stack
    }

    fun isGuiItem(stack: ItemStack?): Boolean =
        stack != null && !stack.isEmpty && stack.hasItemMeta() && stack.itemMeta.persistentDataContainer.has(GUI_ITEM_MARK, PersistentDataType.BYTE)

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
