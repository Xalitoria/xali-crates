package mc.xalitoria.crates.paper.external

import com.nexomc.nexo.api.NexoItems
import dev.lone.itemsadder.api.CustomStack
import me.arcaniax.hdb.api.HeadDatabaseAPI
import org.bukkit.Bukkit
import org.bukkit.inventory.ItemStack

/**
 * Isolated optional hooks for Nexo, ItemsAdder, and HeadDatabase so those classes are never loaded unless the plugin is installed.
 */
object CustomItemHook {
    fun resolve(spec: String): ItemStack? {
        val lower = spec.lowercase()
        val pm = Bukkit.getPluginManager()
        return when {
            lower.startsWith("nexo:") ->
                if (pm.isPluginEnabled("Nexo")) runCatching { NexoBridge.item(spec.substringAfter(':')) }.getOrNull() else null
            lower.startsWith("itemsadder:") || lower.startsWith("ia:") ->
                if (pm.isPluginEnabled("ItemsAdder")) runCatching { ItemsAdderBridge.item(spec.substringAfter(':')) }.getOrNull() else null
            lower.startsWith("hdb:") || lower.startsWith("headdatabase:") ->
                if (pm.isPluginEnabled("HeadDatabase")) runCatching { HeadDatabaseBridge.item(spec.substringAfter(':')) }.getOrNull() else null
            else -> null
        }
    }

    fun identify(stack: ItemStack): String? {
        val pm = Bukkit.getPluginManager()
        if (pm.isPluginEnabled("Nexo")) runCatching { NexoBridge.idOf(stack) }.getOrNull()?.let { return "nexo:$it" }
        if (pm.isPluginEnabled("ItemsAdder")) runCatching { ItemsAdderBridge.idOf(stack) }.getOrNull()?.let { return "itemsadder:$it" }
        if (pm.isPluginEnabled("HeadDatabase")) runCatching { HeadDatabaseBridge.idOf(stack) }.getOrNull()?.let { return "hdb:$it" }
        return null
    }
}

private object NexoBridge {
    fun item(id: String): ItemStack? = NexoItems.itemFromId(id)?.build()
    fun idOf(stack: ItemStack): String? = NexoItems.idFromItem(stack)
}

private object ItemsAdderBridge {
    fun item(id: String): ItemStack? = CustomStack.getInstance(id)?.itemStack?.clone()
    fun idOf(stack: ItemStack): String? = CustomStack.byItemStack(stack)?.namespacedID
}

private object HeadDatabaseBridge {
    private val api by lazy { HeadDatabaseAPI() }
    fun item(id: String): ItemStack? = api.getItemHead(id)
    fun idOf(stack: ItemStack): String? = api.getItemID(stack)?.takeIf { it.isNotBlank() }
}
