package mc.xalitoria.crates.paper.animation

import net.kyori.adventure.text.Component
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * Updates an already-open animation inventory's title in place without closing the screen or resetting the player's cursor.
 *
 * Uses Paper/Folia's `ClientboundOpenScreenPacket` with the active `containerId` and full Adventure `Component`
 * (preserving custom `<font:...>` / Nexo / ItemsAdder GUI glyphs, hex colors, and MiniMessage formatting), followed by
 * `sendAllDataToRemote()` so slots never flash empty. Falls back to `InventoryView.setTitle` with hex-preserving legacy
 * text if the packet bridge is unavailable.
 */
internal object InventoryTitles {
    private val LEGACY_HEX = LegacyComponentSerializer.builder()
        .character('§')
        .hexColors()
        .useUnusualXRepeatedCharacterHexFormat()
        .build()

    @Volatile
    private var bridgeInit = false

    @Volatile
    private var bridge: ComponentTitleBridge? = null

    /** Resolves which title template applies to a stage (null inherits; empty string intentionally clears). */
    fun resolveTemplate(
        stageTitle: String?,
        repeatTitleOverride: String?,
        animationTitle: String?,
        crateTitle: String,
    ): String = repeatTitleOverride ?: stageTitle ?: animationTitle ?: crateTitle

    /** Substitutes built-in crate and animation stage placeholders into a raw title template. */
    fun formatTitle(
        template: String,
        crateId: String,
        crateDisplay: String,
        playerName: String,
        stageNumber: Int? = null,
        totalStages: Int? = null,
    ): String {
        var result = template
            .replace("%crate%", crateDisplay)
            .replace("%cratename%", crateDisplay)
            .replace("%crate_id%", crateId)
            .replace("%player%", playerName)
            .replace("%name%", playerName)
        if (stageNumber != null) result = result.replace("%stage%", stageNumber.toString())
        if (totalStages != null) result = result.replace("%stages%", totalStages.toString())
        return result
    }

    /** Hex-preserving legacy `§` string used as fallback for `InventoryView.setTitle(String)`. */
    fun toLegacyTitle(title: Component): String = LEGACY_HEX.serialize(title)

    /**
     * Updates [player]'s currently open inventory title in place if [expectedInventory] is still their top inventory.
     * Never fires `InventoryCloseEvent` and never sends `ClientboundContainerClosePacket`, keeping the cursor in place.
     */
    @Suppress("DEPRECATION")
    fun updateTitle(player: Player, expectedInventory: Inventory, title: Component): Boolean {
        if (!player.isOnline || player.isDead) return false
        val view = player.openInventory
        if (view.topInventory !== expectedInventory) return false

        val b = getBridge(player)
        if (b != null && b.send(player, expectedInventory, title)) return true

        return runCatching {
            view.setTitle(toLegacyTitle(title))
            true
        }.getOrDefault(false)
    }

    private fun getBridge(player: Player): ComponentTitleBridge? {
        if (!bridgeInit) {
            synchronized(this) {
                if (!bridgeInit) {
                    bridge = ComponentTitleBridge.create(player)
                    bridgeInit = true
                }
            }
        }
        return bridge
    }

    private class ComponentTitleBridge(
        private val getHandle: Method,
        private val containerMenuField: Field,
        private val containerIdField: Field,
        private val sendAllDataToRemote: Method,
        private val connectionField: Field,
        private val sendPacket: Method,
        private val getNotchInventoryType: Method,
        private val asVanillaComponent: Method,
        private val openScreenCtor: Constructor<*>,
    ) {
        fun send(player: Player, topInventory: Inventory, title: Component): Boolean = runCatching {
            val serverPlayer = getHandle.invoke(player) ?: return false
            val menu = containerMenuField.get(serverPlayer) ?: return false
            val containerId = containerIdField.getInt(menu)
            if (containerId <= 0) return false
            val menuType = getNotchInventoryType.invoke(null, topInventory) ?: return false
            val vanillaTitle = asVanillaComponent.invoke(null, title) ?: return false
            val connection = connectionField.get(serverPlayer) ?: return false
            val packet = openScreenCtor.newInstance(containerId, menuType, vanillaTitle)
            sendPacket.invoke(connection, packet)
            sendAllDataToRemote.invoke(menu)
            true
        }.getOrDefault(false)

        companion object {
            fun create(samplePlayer: Player): ComponentTitleBridge? = runCatching {
                val playerClass = samplePlayer.javaClass
                val cbRoot = playerClass.packageName.substringBeforeLast('.', "")
                if (cbRoot.isEmpty()) return null

                val getHandle = playerClass.getMethod("getHandle")
                val serverPlayerClass = getHandle.returnType
                val containerMenuField = serverPlayerClass.getField("containerMenu")
                val menuClass = containerMenuField.type
                val containerIdField = menuClass.getField("containerId")
                val sendAllDataToRemote = menuClass.getMethod("sendAllDataToRemote")
                val connectionField = serverPlayerClass.getField("connection")
                val packetClass = Class.forName("net.minecraft.network.protocol.Packet")
                val sendPacket = connectionField.type.getMethod("send", packetClass)

                val craftContainerClass = Class.forName("$cbRoot.inventory.CraftContainer")
                val getNotchInventoryType = craftContainerClass.getMethod("getNotchInventoryType", Inventory::class.java)
                val menuTypeClass = Class.forName("net.minecraft.world.inventory.MenuType")

                val paperAdventureClass = Class.forName("io.papermc.paper.adventure.PaperAdventure")
                val asVanillaComponent = paperAdventureClass.getMethod("asVanilla", Component::class.java)
                val vanillaComponentClass = asVanillaComponent.returnType

                val openScreenPacketClass = Class.forName("net.minecraft.network.protocol.game.ClientboundOpenScreenPacket")
                val openScreenCtor = openScreenPacketClass.getConstructor(
                    Int::class.javaPrimitiveType,
                    menuTypeClass,
                    vanillaComponentClass,
                )

                ComponentTitleBridge(
                    getHandle = getHandle,
                    containerMenuField = containerMenuField,
                    containerIdField = containerIdField,
                    sendAllDataToRemote = sendAllDataToRemote,
                    connectionField = connectionField,
                    sendPacket = sendPacket,
                    getNotchInventoryType = getNotchInventoryType,
                    asVanillaComponent = asVanillaComponent,
                    openScreenCtor = openScreenCtor,
                )
            }.getOrNull()
        }
    }
}
