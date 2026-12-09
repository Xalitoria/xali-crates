package mc.xalitoria.crates.paper.external

import net.milkbowl.vault2.economy.Economy
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.math.BigDecimal
import java.util.UUID

/**
 * Isolated optional economy hook using VaultUnlocked (`net.milkbowl.vault2.economy.Economy`) with classic Vault v1 fallback,
 * looked up dynamically per call so late-registering economy providers are picked up automatically.
 */
class EconomyHook private constructor(
    private val hasUnlockedApi: Boolean,
    private val hasLegacyApi: Boolean,
) {
    private val unlocked: Economy?
        get() = if (hasUnlockedApi) runCatching { Bukkit.getServicesManager().getRegistration(Economy::class.java)?.provider }.getOrNull() else null

    @Suppress("DEPRECATION")
    private val legacy: net.milkbowl.vault.economy.Economy?
        get() = if (hasLegacyApi) runCatching { Bukkit.getServicesManager().getRegistration(net.milkbowl.vault.economy.Economy::class.java)?.provider }.getOrNull() else null

    val available: Boolean get() = unlocked != null || legacy != null

    /** Returns multi-currency names reported by VaultUnlocked, or an empty list when using single-currency Vault. */
    fun currencies(): List<String> = runCatching {
        val eco = unlocked ?: return []
        if (!eco.hasMultiCurrencySupport()) return []
        eco.currencies().filter { it.isNotBlank() }.distinct().sorted()
    }.getOrDefault([])

    fun has(player: Player, amount: Double, currency: String = ""): Boolean {
        if (!amount.isFinite()) return false
        if (amount <= 0.0) return true
        unlocked?.let { eco ->
            val world = player.world.name
            val value = BigDecimal.valueOf(amount)
            return if (currency.isNotBlank() && eco.hasMultiCurrencySupport()) {
                eco.has(PLUGIN_ID, player.uniqueId, world, currency, value)
            } else {
                eco.has(PLUGIN_ID, player.uniqueId, world, value)
            }
        }
        if (currency.isNotBlank()) return false
        return legacy?.has(player, amount) == true
    }

    fun withdraw(player: Player, amount: Double, currency: String = ""): Boolean {
        if (!amount.isFinite()) return false
        if (amount <= 0.0) return true
        unlocked?.let { eco ->
            val world = player.world.name
            val value = BigDecimal.valueOf(amount)
            val response = if (currency.isNotBlank() && eco.hasMultiCurrencySupport()) {
                eco.withdraw(PLUGIN_ID, player.uniqueId, world, currency, value)
            } else {
                eco.withdraw(PLUGIN_ID, player.uniqueId, world, value)
            }
            return response.transactionSuccess()
        }
        if (currency.isNotBlank()) return false
        return legacy?.withdrawPlayer(player, amount)?.transactionSuccess() == true
    }

    fun deposit(player: Player, amount: Double, currency: String = ""): Boolean =
        deposit(player.uniqueId, player.world.name, amount, currency)

    /** Deposits [amount] into [playerId]'s account in [worldName] without reading live [Player] entity state (Folia-safe offline refund). */
    fun deposit(playerId: UUID, worldName: String, amount: Double, currency: String = ""): Boolean {
        if (!amount.isFinite()) return false
        if (amount <= 0.0) return true
        unlocked?.let { eco ->
            val value = BigDecimal.valueOf(amount)
            val response = if (currency.isNotBlank() && eco.hasMultiCurrencySupport()) {
                eco.deposit(PLUGIN_ID, playerId, worldName, currency, value)
            } else {
                eco.deposit(PLUGIN_ID, playerId, worldName, value)
            }
            return response.transactionSuccess()
        }
        if (currency.isNotBlank()) return false
        return legacy?.depositPlayer(Bukkit.getOfflinePlayer(playerId), amount)?.transactionSuccess() == true
    }

    fun format(amount: Double, currency: String = ""): String {
        if (!amount.isFinite()) return "0"
        unlocked?.let { eco ->
            val value = BigDecimal.valueOf(amount)
            return if (currency.isNotBlank() && eco.hasMultiCurrencySupport()) {
                eco.format(PLUGIN_ID, value, currency)
            } else {
                eco.format(PLUGIN_ID, value)
            }
        }
        return legacy?.format(amount) ?: amount.toString()
    }

    companion object {
        private const val PLUGIN_ID = "XaliCrates"

        fun create(plugin: Plugin? = null): EconomyHook? {
            val loader = plugin?.javaClass?.classLoader ?: EconomyHook::class.java.classLoader
            val hasUnlocked = runCatching { Class.forName("net.milkbowl.vault2.economy.Economy", false, loader) }.isSuccess
            val hasLegacy = runCatching { Class.forName("net.milkbowl.vault.economy.Economy", false, loader) }.isSuccess
            if (!hasUnlocked && !hasLegacy) return null
            return EconomyHook(hasUnlocked, hasLegacy)
        }
    }
}
