import mc.xalitoria.crates.paper.gui.Clients
import mc.xalitoria.crates.paper.gui.GuiGuard
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryAction
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GuiGuardTest {
    private fun fakePlayer(): Player =
        Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, _, _ -> null } as Player

    @Test
    fun handledClicksAllowOnlyButtonPresses() {
        for (button in listOf(ClickType.LEFT, ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT, ClickType.MIDDLE)) {
            assertTrue(GuiGuard.isHandledClick(button), "$button should be handled")
        }
        for (other in ClickType.entries) {
            if (other !in GuiGuard.HANDLED_CLICKS) {
                assertFalse(GuiGuard.isHandledClick(other), "$other must not activate GUI actions")
            }
        }
    }

    @Test
    fun bottomPassThroughBlocksShiftAndDoubleClickEvenOnRewardsList() {
        assertTrue(GuiGuard.allowBottomPassThrough(allowPickup = true, ClickType.LEFT))
        assertTrue(GuiGuard.allowBottomPassThrough(allowPickup = true, ClickType.RIGHT))
        for (click in listOf(ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT, ClickType.DOUBLE_CLICK, ClickType.NUMBER_KEY, ClickType.SWAP_OFFHAND, ClickType.DROP, ClickType.CONTROL_DROP, ClickType.CREATIVE, ClickType.UNKNOWN)) {
            assertFalse(GuiGuard.allowBottomPassThrough(allowPickup = true, click), "$click must stay cancelled in bottom inventory")
        }
        assertFalse(GuiGuard.allowBottomPassThrough(allowPickup = false, ClickType.LEFT))
    }

    @Test
    fun bottomPassThroughRestrictsActionsToBottomOnlyAllowlist() {
        for (allowed in GuiGuard.BOTTOM_OFFERING_ACTIONS) {
            assertTrue(GuiGuard.allowBottomPassThrough(allowPickup = true, ClickType.LEFT, allowed), "$allowed should be allowed")
        }
        for (blocked in listOf(
            InventoryAction.MOVE_TO_OTHER_INVENTORY,
            InventoryAction.COLLECT_TO_CURSOR,
            InventoryAction.HOTBAR_SWAP,
            InventoryAction.CLONE_STACK,
            InventoryAction.DROP_ALL_CURSOR,
            InventoryAction.DROP_ONE_CURSOR,
            InventoryAction.DROP_ALL_SLOT,
            InventoryAction.DROP_ONE_SLOT,
            InventoryAction.UNKNOWN,
        )) {
            assertFalse(GuiGuard.allowBottomPassThrough(allowPickup = true, ClickType.LEFT, blocked), "$blocked must be blocked")
        }
    }

    @Test
    fun resyncCoversCreativePreHashedAndRiskyClickTypes() {
        assertTrue(GuiGuard.needsResync(ClickType.LEFT, creative = true))
        assertFalse(GuiGuard.needsResync(ClickType.LEFT, creative = false))
        assertFalse(GuiGuard.needsResync(ClickType.RIGHT, creative = false))
        for (plain in listOf(ClickType.LEFT, ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT)) {
            assertTrue(GuiGuard.needsResync(plain, creative = false, preHashedClient = true), "expected pre-1.21.5 resync for $plain")
        }
        for (risky in listOf(ClickType.NUMBER_KEY, ClickType.SWAP_OFFHAND, ClickType.DROP, ClickType.CONTROL_DROP, ClickType.DOUBLE_CLICK, ClickType.CREATIVE, ClickType.MIDDLE, ClickType.UNKNOWN)) {
            assertTrue(GuiGuard.needsResync(risky, creative = false), "expected resync for $risky")
        }
    }

    @Test
    fun clientProtocolBandsCover113Through263() {
        val prev = Clients.versionOf
        try {
            val player = fakePlayer()
            for (protocol in listOf(393, 404, 754)) {
                Clients.versionOf = { protocol }
                assertTrue(Clients.isLegacyInventoryClient(player), "protocol $protocol should be legacy")
                assertTrue(Clients.isPreHashedClickClient(player), "protocol $protocol should be pre-hashed")
            }
            for (protocol in listOf(755, 765, 767, 769)) {
                Clients.versionOf = { protocol }
                assertFalse(Clients.isLegacyInventoryClient(player), "protocol $protocol is 1.17+")
                assertTrue(Clients.isPreHashedClickClient(player), "protocol $protocol is pre-1.21.5")
            }
            for (protocol in listOf(770, 771, 775, 777)) {
                Clients.versionOf = { protocol }
                assertFalse(Clients.isLegacyInventoryClient(player))
                assertFalse(Clients.isPreHashedClickClient(player), "protocol $protocol uses HashedStack")
            }
            Clients.versionOf = { null }
            assertFalse(Clients.isLegacyInventoryClient(player))
            assertFalse(Clients.isPreHashedClickClient(player))
        } finally {
            Clients.versionOf = prev
        }
    }
}
