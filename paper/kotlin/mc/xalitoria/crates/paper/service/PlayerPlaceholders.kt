package mc.xalitoria.crates.paper.service

import com.xalitoria.util.bukkit.placeholder.placeholderable
import mc.xalitoria.crates.paper.data.model.CrateItem
import org.bukkit.entity.Player

/**
 * Expands `util` [com.xalitoria.util.message.Placeholderable] player placeholders (`{player_...}`) for a [Player]
 * across crate text entries, with a testable seam and `%`-shielding when combined with PlaceholderAPI.
 */
internal object PlayerPlaceholders {
    private const val PERCENT_SHIELD = '\u0000'
    private val TOKEN = Regex("\\{player_[^{}]+}")

    @Volatile
    var resolver: (Player?, String) -> String = { player, text ->
        if (player == null || "{player_" !in text) text else player.placeholderable.setPlaceholders(text)
    }

    /** True when [text] contains any `{player_...}` placeholder token. */
    fun hasPlayerPlaceholder(text: String): Boolean = "{player_" in text

    /** True when [spec]'s material, display name, or lore contains any `{player_...}` placeholder token. */
    fun hasDynamicPlaceholders(spec: CrateItem): Boolean =
        hasPlayerPlaceholder(spec.material) ||
            (spec.name != null && hasPlayerPlaceholder(spec.name)) ||
            spec.lore.any(::hasPlayerPlaceholder)

    /** Expands `{player_...}` placeholders in [text] for [player]. */
    fun apply(player: Player?, text: String): String =
        if (player == null || !hasPlayerPlaceholder(text)) text else resolver(player, text)

    /**
     * Expands `{player_...}` placeholders and (when [papi] is provided and [text] itself contains `%`) PlaceholderAPI
     * placeholders. Any `%` introduced by a `{player_...}` value is shielded so player-controlled values (such as an
     * anvil-renamed item name) cannot trigger PlaceholderAPI expansion while still preserving literal `%` characters.
     */
    fun applyWithPapi(player: Player?, text: String, papi: ((Player, String) -> String)?): String {
        if (player == null) return text
        val hadPercent = papi != null && '%' in text
        val hasPlayer = hasPlayerPlaceholder(text)
        if (!hadPercent) return if (hasPlayer) resolver(player, text) else text
        if (!hasPlayer) return papi(player, text)

        var shielded = false
        val canShield = PERCENT_SHIELD !in text
        val withPlayer = TOKEN.replace(text) { match ->
            val expanded = resolver(player, match.value)
            if (expanded != match.value && '%' in expanded) {
                if (canShield) {
                    shielded = true
                    expanded.filter { it != PERCENT_SHIELD }.replace('%', PERCENT_SHIELD)
                } else {
                    expanded.filter { it != '%' }
                }
            } else {
                expanded
            }
        }
        val withPapi = if ('%' in withPlayer) papi(player, withPlayer) else withPlayer
        return if (shielded) withPapi.replace(PERCENT_SHIELD, '%') else withPapi
    }
}
