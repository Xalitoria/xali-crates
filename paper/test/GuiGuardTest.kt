import mc.xalitoria.crates.paper.gui.GuiGuard
import org.bukkit.event.inventory.ClickType
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GuiGuardTest {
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
    fun resyncCoversCreativeAndRiskyClickTypes() {
        assertTrue(GuiGuard.needsResync(ClickType.LEFT, creative = true))
        assertFalse(GuiGuard.needsResync(ClickType.LEFT, creative = false))
        assertFalse(GuiGuard.needsResync(ClickType.RIGHT, creative = false))
        for (risky in listOf(ClickType.NUMBER_KEY, ClickType.SWAP_OFFHAND, ClickType.DROP, ClickType.CONTROL_DROP, ClickType.DOUBLE_CLICK, ClickType.CREATIVE, ClickType.MIDDLE, ClickType.UNKNOWN)) {
            assertTrue(GuiGuard.needsResync(risky, creative = false), "expected resync for $risky")
        }
    }
}
