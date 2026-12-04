package mc.xalitoria.crates.paper.gui

import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.lang.reflect.Method
import java.util.UUID

/**
 * Detects pre-1.21.5 Java clients joining through ViaVersion / ViaBackwards (back to Minecraft 1.13, protocol 393)
 * without requiring a compile-time ViaVersion dependency.
 */
internal object Clients {
    /** Oldest supported ViaBackwards protocol (Minecraft 1.13). */
    const val MIN_SUPPORTED_PROTOCOL = 393

    /** Minecraft 1.17: first protocol carrying `stateId` and `changedSlots` in inventory click packets. */
    const val LEGACY_CLICK_PROTOCOL = 755

    /** Minecraft 1.21.5: first protocol sending `HashedStack` digests instead of full item stacks in click packets. */
    const val HASHED_CLICK_PROTOCOL = 770

    /** Seam for unit tests; defaults to querying ViaVersion at runtime when installed. */
    var versionOf: (Player) -> Int? = ::viaVersion

    @Volatile
    private var viaResolved = false

    @Volatile
    private var getApiMethod: Method? = null

    @Volatile
    private var getPlayerVersionMethod: Method? = null

    /** Whether [player] speaks a pre-1.17 protocol (< 755, i.e. 1.13–1.16.5). */
    fun isLegacyInventoryClient(player: Player): Boolean {
        val protocol = versionOf(player) ?: return false
        return protocol < LEGACY_CLICK_PROTOCOL
    }

    /**
     * Whether [player] speaks a pre-1.21.5 protocol (< 770, i.e. 1.13–21.4 via ViaVersion/ViaBackwards).
     * Clients in this range need a debounced next-tick `player.updateInventory()` after cancelled GUI clicks so
     * translated component mismatches or missing `stateId` never leave ghost items on the cursor or hotbar.
     */
    fun isPreHashedClickClient(player: Player): Boolean {
        val protocol = versionOf(player) ?: return false
        return protocol < HASHED_CLICK_PROTOCOL
    }

    private fun viaVersion(player: Player): Int? {
        if (!Bukkit.getPluginManager().isPluginEnabled("ViaVersion")) return null
        if (!viaResolved) {
            synchronized(this) {
                if (!viaResolved) {
                    runCatching {
                        val viaClass = Class.forName("com.viaversion.viaversion.api.Via")
                        val apiMethod = viaClass.getMethod("getAPI")
                        val apiType = apiMethod.returnType
                        getPlayerVersionMethod = apiType.getMethod("getPlayerVersion", UUID::class.java)
                        getApiMethod = apiMethod
                    }
                    viaResolved = true
                }
            }
        }
        val apiMethod = getApiMethod ?: return null
        val versionMethod = getPlayerVersionMethod ?: return null
        val protocol = runCatching {
            val api = apiMethod.invoke(null) ?: return null
            (versionMethod.invoke(api, player.uniqueId) as? Int)
        }.getOrNull()
        return protocol?.takeIf { it > 0 }
    }
}
