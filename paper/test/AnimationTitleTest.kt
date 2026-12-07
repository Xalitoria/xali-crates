import com.xalitoria.util.message.toComponent
import mc.xalitoria.crates.paper.animation.InventoryTitles
import mc.xalitoria.crates.paper.data.model.AnimationConfig
import mc.xalitoria.crates.paper.data.model.AnimationStage
import mc.xalitoria.crates.paper.service.CrateRegistry
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextColor
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryView
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnimationTitleTest {
    @Test
    fun resolveTemplateFollowsStageRepeatAnimationCratePrecedence() {
        assertEquals(
            "repeat",
            InventoryTitles.resolveTemplate(
                stageTitle = "stage",
                repeatTitleOverride = "repeat",
                animationTitle = "anim",
                crateTitle = "crate",
            ),
        )
        assertEquals(
            "stage",
            InventoryTitles.resolveTemplate(
                stageTitle = "stage",
                repeatTitleOverride = null,
                animationTitle = "anim",
                crateTitle = "crate",
            ),
        )
        assertEquals(
            "anim",
            InventoryTitles.resolveTemplate(
                stageTitle = null,
                repeatTitleOverride = null,
                animationTitle = "anim",
                crateTitle = "crate",
            ),
        )
        assertEquals(
            "crate",
            InventoryTitles.resolveTemplate(
                stageTitle = null,
                repeatTitleOverride = null,
                animationTitle = null,
                crateTitle = "crate",
            ),
        )
        // Explicit empty string clears the title rather than inheriting
        assertEquals(
            "",
            InventoryTitles.resolveTemplate(
                stageTitle = "",
                repeatTitleOverride = null,
                animationTitle = "anim",
                crateTitle = "crate",
            ),
        )
    }

    @Test
    fun formatTitleReplacesCratePlayerAndStagePlaceholders() {
        val formatted = InventoryTitles.formatTitle(
            template = "&d%crate% &8(%crate_id%) &7- %player% &f[%stage%/%stages%]",
            crateId = "mythic",
            crateDisplay = "&5Mythic Crate",
            playerName = "Steve",
            stageNumber = 3,
            totalStages = 12,
        )
        assertEquals("&d&5Mythic Crate &8(mythic) &7- Steve &f[3/12]", formatted)
    }

    @Test
    fun toLegacyTitlePreservesHexColors() {
        val comp = Component.text("Spin", TextColor.color(0xAA00FF))
        val legacy = InventoryTitles.toLegacyTitle(comp)
        assertTrue(legacy.contains("§x§a§a§0§0§f§f"), "Expected hex sequence in $legacy")
        assertTrue(legacy.endsWith("Spin"))
    }

    @Test
    fun updateTitleUpdatesMatchingOpenViewInPlaceWithoutClosingOrReopening() {
        val animInv = fakeInventory()
        val otherInv = fakeInventory()
        val appliedTitles = mutableListOf<String>()
        var closedOrReopened = false

        fun makePlayer(online: Boolean, dead: Boolean, topInv: Inventory): Player {
            val view = Proxy.newProxyInstance(
                InventoryView::class.java.classLoader,
                arrayOf(InventoryView::class.java),
            ) { _, method, args ->
                when (method.name) {
                    "getTopInventory" -> topInv
                    "setTitle" -> {
                        appliedTitles.add(args[0] as String)
                        null
                    }
                    else -> null
                }
            } as InventoryView
            return Proxy.newProxyInstance(
                Player::class.java.classLoader,
                arrayOf(Player::class.java),
            ) { _, method, _ ->
                when (method.name) {
                    "isOnline" -> online
                    "isDead" -> dead
                    "getOpenInventory" -> view
                    "closeInventory", "openInventory" -> {
                        closedOrReopened = true
                        null
                    }
                    else -> null
                }
            } as Player
        }

        val matching = makePlayer(online = true, dead = false, topInv = animInv)
        assertTrue(InventoryTitles.updateTitle(matching, animInv, "&aFrame 2".toComponent()))
        assertEquals(1, appliedTitles.size)
        assertTrue(appliedTitles[0].contains("Frame 2"))
        assertFalse(closedOrReopened, "Title update must never close or reopen the inventory")

        // Mismatched inventory, offline, and dead players must be ignored safely
        assertFalse(InventoryTitles.updateTitle(makePlayer(online = true, dead = false, topInv = otherInv), animInv, "&cNope".toComponent()))
        assertFalse(InventoryTitles.updateTitle(makePlayer(online = false, dead = false, topInv = animInv), animInv, "&cNope".toComponent()))
        assertFalse(InventoryTitles.updateTitle(makePlayer(online = true, dead = true, topInv = animInv), animInv, "&cNope".toComponent()))
        assertEquals(1, appliedTitles.size)
        assertFalse(closedOrReopened)
    }

    @Test
    fun animationConfigAndStageYamlRoundTripInventoryTitle() {
        val anim = AnimationConfig(
            inventoryTitle = "&dOpening %crate%",
            stages = [
                AnimationStage(
                    inventoryTitle = "&eSpinning %stage%/%stages%",
                    grid = ["F,F,F,F,R,F,F,F,F"],
                ),
                AnimationStage(
                    grid = ["F,F,F,F,R1,F,F,F,F"],
                ),
            ],
        )
        val yaml = CrateRegistry.yaml.encodeToString(AnimationConfig.serializer(), anim)
        val parsed = CrateRegistry.yaml.decodeFromString(AnimationConfig.serializer(), yaml)
        assertEquals("&dOpening %crate%", parsed.inventoryTitle)
        assertEquals("&eSpinning %stage%/%stages%", parsed.stages[0].inventoryTitle)
        assertNull(parsed.stages[1].inventoryTitle)
    }

    private fun fakeInventory(): Inventory =
        Proxy.newProxyInstance(
            Inventory::class.java.classLoader,
            arrayOf(Inventory::class.java),
        ) { proxy, method, args ->
            when (method.name) {
                "equals" -> proxy === args[0]
                "hashCode" -> System.identityHashCode(proxy)
                else -> null
            }
        } as Inventory
}
