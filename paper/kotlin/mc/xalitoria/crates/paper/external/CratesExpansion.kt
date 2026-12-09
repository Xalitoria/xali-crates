package mc.xalitoria.crates.paper.external

import com.xalitoria.util.time.Period
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.service.PlaceholderGuard
import mc.xalitoria.crates.paper.service.RewardPlaceholderValues
import mc.xalitoria.crates.paper.service.RewardPlaceholders
import me.clip.placeholderapi.PlaceholderAPI
import me.clip.placeholderapi.expansion.PlaceholderExpansion
import org.bukkit.OfflinePlayer
import org.bukkit.entity.Player

/**
 * PlaceholderAPI expansion `%xcrates_...%` (matching and extending all SpecializedCrates placeholders).
 *
 * - `%xcrates_placed%` — total placed crates
 * - `%xcrates_virtual_keys_total%` — player's total virtual keys across all crates
 * - `%xcrates_virtual_keys_<crate>%` — player's virtual keys for `<crate>`
 * - `%xcrates_virtual_crates_<crate>%` — player's virtual crates for `<crate>`
 * - `%xcrates_cooldown_<crate>%` — formatted remaining cooldown or `-`
 * - `%xcrates_last_player_<crate>%` — last player to open `<crate>`
 * - `%xcrates_last_reward_<crate>%` — last reward id won from `<crate>`
 * - `%xcrates_last_reward_name_<crate>%` — last reward display name won from `<crate>`
 * - `%xcrates_last_crate_opened%` — player's most recently opened crate
 * - `%xcrates_last_crate_opened_rewards%` — rewards from player's most recent opening
 * - `%xcrates_crate_name_<crate>%` — formatted crate display name (for XaliMenu titles/items)
 * - `%xcrates_reward_name_<crate>_<reward>%` — formatted reward display name
 * - `%xcrates_reward_chance_<crate>_<reward>%` — player-calculated reward chance percent (with luck & win caps)
 * - `%xcrates_reward_base_chance_<crate>_<reward>%` — base reward chance percent (without luck/win caps)
 * - `%xcrates_reward_weight_<crate>_<reward>%` — configured reward weight
 * - `%xcrates_reward_rarity_<crate>_<reward>%` — raw rarity tier id
 * - `%xcrates_reward_rarity_name_<crate>_<reward>%` — formatted rarity tier display name
 * - `%xcrates_reward_amount_<crate>_<reward>%` — reward display item stack amount
 * - `%xcrates_reward_guaranteed_<crate>_<reward>%` — whether the reward is guaranteed
 * - `%xcrates_reward_fallback_only_<crate>_<reward>%` — whether the reward is fallback-only
 * - `%xcrates_reward_bonus_eligible_<crate>_<reward>%` — whether the reward is eligible on bonus rolls
 * - `%xcrates_reward_wins_<crate>_<reward>%` — player's recorded win count for this reward
 * - `%xcrates_reward_max_wins_<crate>_<reward>%` — per-player win cap (`0` = unlimited)
 * - `%xcrates_reward_remaining_wins_<crate>_<reward>%` — remaining wins for this player (`unlimited` if uncapped)
 * - `%xcrates_reward_global_wins_<crate>_<reward>%` — server-wide win count for this reward
 * - `%xcrates_reward_global_max_wins_<crate>_<reward>%` — server-wide win cap (`0` = unlimited)
 * - `%xcrates_reward_obtainable_<crate>_<reward>%` — whether the player can still win this reward
 */
class CratesExpansion(private val plugin: XaliCrates) : PlaceholderExpansion() {
    override fun getIdentifier() = "xcrates"
    override fun getAuthor() = "audizian"
    override fun getVersion() = plugin.pluginMeta.version
    override fun persist() = true
    override fun getPlaceholders(): List<String> = crateExpansionPlaceholders(plugin.crates)

    override fun onRequest(offline: OfflinePlayer?, params: String): String? {
        val lower = params.lowercase()
        return PlaceholderGuard.guardRequest(lower) {
            resolveRequest(offline, params, lower)
        }
    }

    private fun resolveRequest(offline: OfflinePlayer?, params: String, lower: String): String? {
        val player = offline?.player
        return when {
            lower == "placed" || lower == "placedcrates" -> plugin.placed.count().toString()
            lower == "virtual_keys_total" || lower == "total_virtual_keys" ->
                if (offline == null) "0" else plugin.keys.totalVirtualKeys(offline.uniqueId).toString()
            lower == "lucky_enabled" ->
                if (offline == null) "false" else plugin.luckyChests.isEnabledFor(offline.uniqueId).toString()
            lower.startsWith("virtual_keys_") -> {
                val id = lower.removePrefix("virtual_keys_")
                if (offline == null) "0" else plugin.keys.cachedBalance(offline.uniqueId, id).keys.toString()
            }
            lower.startsWith("keys_") -> {
                val id = lower.removePrefix("keys_")
                if (offline == null) "0" else plugin.keys.cachedBalance(offline.uniqueId, id).keys.toString()
            }
            lower.startsWith("physical_keys_") -> {
                val id = lower.removePrefix("physical_keys_")
                if (player == null) "0" else plugin.keys.countPhysicalKeys(player, id).toString()
            }
            lower.startsWith("total_keys_") -> {
                val id = lower.removePrefix("total_keys_")
                if (offline == null) "0" else {
                    val virt = plugin.keys.cachedBalance(offline.uniqueId, id).keys
                    val phys = if (player != null) plugin.keys.countPhysicalKeys(player, id) else 0
                    (virt + phys).toString()
                }
            }
            lower.startsWith("virtual_crates_") -> {
                val id = lower.removePrefix("virtual_crates_")
                if (offline == null) "0" else plugin.keys.cachedBalance(offline.uniqueId, id).crates.toString()
            }
            lower.startsWith("crates_") -> {
                val id = lower.removePrefix("crates_")
                if (offline == null) "0" else plugin.keys.cachedBalance(offline.uniqueId, id).crates.toString()
            }
            lower.startsWith("cooldown_") -> {
                val id = lower.removePrefix("cooldown_")
                if (player == null) "-" else {
                    val sec = plugin.openService.remainingCooldownSeconds(player, id, null)
                    if (sec <= 0L) "-" else plugin.messageConfig.data.words.duration(sec)
                }
            }
            lower == "last_crate_opened" ->
                offline?.let { plugin.openService.cachedHistory(it.uniqueId).firstOrNull()?.crateId } ?: "None"
            lower == "last_crate_opened_rewards" ->
                offline?.let { plugin.openService.cachedHistory(it.uniqueId).firstOrNull()?.rewards?.joinToString(", ") } ?: "None"
            lower.startsWith("last_player_") -> {
                val id = lower.removePrefix("last_player_")
                plugin.openService.lastOpenedBy(id) ?: "Nobody"
            }
            lower.startsWith("last_reward_name_") -> {
                val id = lower.removePrefix("last_reward_name_")
                plugin.openService.lastRewardName(id) ?: "Nothing"
            }
            lower.startsWith("last_reward_") -> {
                val id = lower.removePrefix("last_reward_")
                plugin.openService.lastRewardId(id) ?: "Nothing"
            }
            lower.startsWith("crate_name_") -> {
                val id = lower.removePrefix("crate_name_")
                val crate = plugin.crates[id] ?: return ""
                plugin.displayNameOf(id, crate)
            }
            lower.startsWith("reward_") -> resolveRewardRequest(offline, player, params, lower)
            lower.startsWith("opens_") -> resolveOpensPlaceholder(offline, lower.removePrefix("opens_"))
            lower.startsWith("top_") -> resolveTopPlaceholder(lower.removePrefix("top_"))
            else -> null
        }
    }

    private fun resolveRewardRequest(offline: OfflinePlayer?, player: Player?, params: String, lower: String): String? {
        val [field, rawRest] = splitRewardField(params, lower) ?: return null
        val [crateId, rewardId] = splitCrateReward(rawRest) ?: return ""
        val crate = plugin.crates[crateId] ?: return ""
        val reward = crate.rewards[rewardId] ?: return ""
        val ctx = plugin.openService.rollContextFor(offline?.uniqueId, player, crateId)
        val values = RewardPlaceholders.compute(crateId, crate, plugin.displayNameOf(crateId, crate), rewardId, reward, ctx)
        return resolveRewardFieldValue(field, values)
    }

    private fun resolveOpensPlaceholder(offline: OfflinePlayer?, rest: String): String? {
        val playerId = offline?.uniqueId ?: return "0"
        Period.parse(rest)?.let { period ->
            return plugin.leaderboards.opensOf(playerId, null, period).toString()
        }
        val crateId = sortedCrateIds().firstOrNull { rest.startsWith("${it}_") } ?: return null
        val period = Period.parse(rest.substring(crateId.length + 1)) ?: return null
        return plugin.leaderboards.opensOf(playerId, crateId, period).toString()
    }

    private fun resolveTopPlaceholder(rest: String): String? {
        // Forms: top_<period>_<n>_player|opens OR top_<crate>_<period>_<n>_player|opens
        var crateId: String? = null
        var split = Period.split(rest)
        if (split == null) {
            val matched = sortedCrateIds().firstOrNull { rest.startsWith("${it}_") } ?: return null
            crateId = matched
            split = Period.split(rest.substring(matched.length + 1)) ?: return null
        }
        val tail = split.rest
        val sep = tail.indexOf('_')
        if (sep <= 0) return null
        val rank = tail.substring(0, sep).toIntOrNull()?.takeIf { it >= 1 } ?: return null
        val field = tail.substring(sep + 1)
        val entry = plugin.leaderboards.top(crateId, split.period).getOrNull(rank - 1)
        return when (field) {
            "player", "name" -> entry?.playerName ?: "-"
            "opens", "count" -> (entry?.opens ?: 0L).toString()
            else -> null
        }
    }

    @Volatile
    private var sortedIdsRef: Pair<Map<String, mc.xalitoria.crates.paper.data.model.CrateConfig>, List<String>>? = null

    private fun sortedCrateIds(): List<String> {
        val current = plugin.crates
        sortedIdsRef?.let { if (it.first === current) return it.second }
        val sorted = current.keys.sortedByDescending { it.length }
        sortedIdsRef = current to sorted
        return sorted
    }

    private fun splitCrateReward(rest: String): Pair<String, String>? {
        val restLower = rest.lowercase()
        val exactCrate = sortedCrateIds().firstOrNull { restLower.startsWith("${it}_") }
        if (exactCrate != null) return exactCrate to rest.substring(exactCrate.length + 1)
        val idx = rest.indexOf('_')
        if (idx <= 0) return null
        return rest.substring(0, idx).lowercase() to rest.substring(idx + 1)
    }

    companion object {
        fun parse(player: Player, text: String): String {
            if ('%' !in text) return text
            return PlaceholderGuard.guardParse(text) { PlaceholderAPI.setPlaceholders(player, it) }
        }
    }
}

private val REWARD_FIELD_PREFIXES: List<Pair<String, String>> = listOf(
    "reward_rarity_name_" to "rarity_name",
    "reward_base_chance_" to "base_chance",
    "reward_fallback_only_" to "fallback_only",
    "reward_bonus_eligible_" to "bonus_eligible",
    "reward_remaining_wins_" to "remaining_wins",
    "reward_global_max_wins_" to "global_max_wins",
    "reward_global_wins_" to "global_wins",
    "reward_max_wins_" to "max_wins",
    "reward_guaranteed_" to "guaranteed",
    "reward_obtainable_" to "obtainable",
    "reward_chance_" to "chance",
    "reward_weight_" to "weight",
    "reward_rarity_" to "rarity",
    "reward_amount_" to "amount",
    "reward_name_" to "name",
    "reward_wins_" to "wins",
)

/** Splits `reward_<field>_<crate>_<reward>` into `(field, "<crate>_<reward>")`, matching longer prefixes first. */
internal fun splitRewardField(params: String, lower: String = params.lowercase()): Pair<String, String>? {
    for ([prefix, field] in REWARD_FIELD_PREFIXES) {
        if (lower.startsWith(prefix)) return field to params.substring(prefix.length)
    }
    return null
}

/** Resolves a reward placeholder [field] from precomputed [values] without re-entering PlaceholderAPI. */
internal fun resolveRewardFieldValue(field: String, values: RewardPlaceholderValues): String? = when (field) {
    "name" -> values.displayName
    "chance" -> values.chance
    "base_chance" -> values.baseChance
    "weight" -> values.weight
    "rarity" -> values.rarityId
    "rarity_name" -> values.rarityDisplay
    "amount" -> values.amount.toString()
    "guaranteed" -> values.guaranteed.toString()
    "fallback_only" -> values.fallbackOnly.toString()
    "bonus_eligible" -> values.bonusEligible.toString()
    "wins" -> values.wins.toString()
    "max_wins" -> values.maxWins.toString()
    "remaining_wins" -> values.remainingWins
    "global_wins" -> values.globalWins.toString()
    "global_max_wins" -> values.globalMaxWins.toString()
    "obtainable" -> values.obtainable.toString()
    else -> null
}

private const val MAX_DYNAMIC_CRATES = 16

private val CRATES_STATIC_PLACEHOLDERS: List<String> = listOf(
    "%xcrates_placed%",
    "%xcrates_total_virtual_keys%",
    "%xcrates_virtual_keys_total%",
    "%xcrates_lucky_enabled%",
    "%xcrates_last_crate_opened%",
    "%xcrates_last_crate_opened_rewards%",
    "%xcrates_opens_all%",
    "%xcrates_opens_day%",
    "%xcrates_opens_week%",
    "%xcrates_opens_month%",
    "%xcrates_opens_year%",
    "%xcrates_opens_rolling_day%",
    "%xcrates_opens_rolling_week%",
    "%xcrates_opens_rolling_month%",
    "%xcrates_opens_rolling_year%",
    "%xcrates_top_all_1_player%",
    "%xcrates_top_all_1_opens%",
    "%xcrates_top_<period>_<n>_player%",
    "%xcrates_top_<period>_<n>_opens%",
    "%xcrates_keys_<crate>%",
    "%xcrates_virtual_keys_<crate>%",
    "%xcrates_physical_keys_<crate>%",
    "%xcrates_total_keys_<crate>%",
    "%xcrates_crates_<crate>%",
    "%xcrates_virtual_crates_<crate>%",
    "%xcrates_cooldown_<crate>%",
    "%xcrates_last_player_<crate>%",
    "%xcrates_last_reward_<crate>%",
    "%xcrates_last_reward_name_<crate>%",
    "%xcrates_crate_name_<crate>%",
    "%xcrates_reward_name_<crate>_<reward>%",
    "%xcrates_reward_chance_<crate>_<reward>%",
    "%xcrates_reward_base_chance_<crate>_<reward>%",
    "%xcrates_reward_weight_<crate>_<reward>%",
    "%xcrates_reward_rarity_<crate>_<reward>%",
    "%xcrates_reward_rarity_name_<crate>_<reward>%",
    "%xcrates_reward_amount_<crate>_<reward>%",
    "%xcrates_reward_guaranteed_<crate>_<reward>%",
    "%xcrates_reward_fallback_only_<crate>_<reward>%",
    "%xcrates_reward_bonus_eligible_<crate>_<reward>%",
    "%xcrates_reward_wins_<crate>_<reward>%",
    "%xcrates_reward_max_wins_<crate>_<reward>%",
    "%xcrates_reward_remaining_wins_<crate>_<reward>%",
    "%xcrates_reward_global_wins_<crate>_<reward>%",
    "%xcrates_reward_global_max_wins_<crate>_<reward>%",
    "%xcrates_reward_obtainable_<crate>_<reward>%",
    "%xcrates_opens_<crate>_<period>%",
    "%xcrates_top_<crate>_<period>_<n>_player%",
    "%xcrates_top_<crate>_<period>_<n>_opens%",
)

/** Placeholder list reported to PlaceholderAPI for `/papi parse` tab-completion and `/papi info`. */
internal fun crateExpansionPlaceholders(crates: Map<String, CrateConfig> = emptyMap()): List<String> {
    if (crates.isEmpty()) return CRATES_STATIC_PLACEHOLDERS
    val out = ArrayList<String>(CRATES_STATIC_PLACEHOLDERS.size + minOf(crates.size, MAX_DYNAMIC_CRATES) * 10)
    out.addAll(CRATES_STATIC_PLACEHOLDERS)
    for ([id, crate] in crates.entries.sortedBy { it.key }.take(MAX_DYNAMIC_CRATES)) {
        out.add("%xcrates_crate_name_$id%")
        if (crate.isMultiCrate) continue
        out.add("%xcrates_keys_$id%")
        out.add("%xcrates_physical_keys_$id%")
        out.add("%xcrates_total_keys_$id%")
        out.add("%xcrates_crates_$id%")
        out.add("%xcrates_cooldown_$id%")
        out.add("%xcrates_last_player_$id%")
        out.add("%xcrates_last_reward_$id%")
        out.add("%xcrates_last_reward_name_$id%")
        out.add("%xcrates_opens_${id}_all%")
    }
    return out
}
