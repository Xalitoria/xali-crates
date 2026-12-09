package mc.xalitoria.crates.paper.service

import com.xalitoria.util.message.LocalizedPlaceholders
import com.xalitoria.util.message.Placeholderable
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.RewardConfig

/**
 * Computed placeholder values for a single reward inside a crate under a given [RollContext].
 *
 * Implements [Placeholderable] backed by [LocalizedPlaceholders] so `{chance}`, `{weight}`, `{rarity}`, `{wins}`,
 * `{remaining_wins}`, etc. (as well as optional prefix forms like `{reward_chance}` and formatters like `{rarity|upper}`
 * or `{wins|plural:win,wins}`) expand in a single pass, alongside legacy `%chance%` / `%writtenchance%` / `%rarity%` tokens.
 */
data class RewardPlaceholderValues(
    val crateId: String,
    val crateName: String,
    val rewardId: String,
    val displayName: String,
    val chance: String,
    val baseChance: String,
    val weight: String,
    val rawWeight: String,
    val rarityId: String,
    val rarityDisplay: String,
    val amount: Int,
    val guaranteed: Boolean,
    val fallbackOnly: Boolean,
    val bonusEligible: Boolean,
    val wins: Int,
    val maxWins: Int,
    val globalWins: Int,
    val globalMaxWins: Int,
    val remainingWins: String,
    val obtainable: Boolean,
) : Placeholderable {
    private val baseLocalized: LocalizedPlaceholders by lazy {
        LocalizedPlaceholders().with(
            "chance" to chance,
            "base_chance" to baseChance,
            "weight" to weight,
            "rarity" to rarityDisplay,
            "rarity_id" to rarityId,
            "reward" to rewardId,
            "reward_id" to rewardId,
            "crate" to crateId,
            "cratename" to crateName,
            "amount" to amount,
            "guaranteed" to guaranteed,
            "fallback_only" to fallbackOnly,
            "bonus_eligible" to bonusEligible,
            "wins" to wins,
            "max_wins" to maxWins,
            "global_wins" to globalWins,
            "global_max_wins" to globalMaxWins,
            "remaining_wins" to remainingWins,
            "obtainable" to obtainable,
        )
    }

    private val fullLocalized: LocalizedPlaceholders by lazy {
        baseLocalized.with("displayname" to displayName)
    }

    private val legacyPercentVars: Map<String, String> by lazy {
        mapOf(
            "%chance%" to chance,
            "%base_chance%" to baseChance,
            "%weight%" to weight,
            "%writtenchance%" to rawWeight,
            "%rarity%" to rarityDisplay,
            "%rewardname%" to rewardId,
            "%crate%" to crateId,
            "%cratename%" to crateName,
        )
    }

    private val fullLegacyPercentVars: Map<String, String> by lazy {
        legacyPercentVars + ("%displayname%" to displayName)
    }

    override fun setPlaceholders(message: String, prefix: String): String =
        setPlaceholders(message, prefix, includeDisplayName = true)

    /**
     * Single-pass expansion of `{<prefix>key}` (via [LocalizedPlaceholders]) and, when [prefix] is empty, legacy
     * `%chance%` / `%writtenchance%` / `%rarity%` / `%rewardname%` / `%displayname%` tokens.
     *
     * Pass [includeDisplayName] = `false` when expanding the reward's own `display-item.name` to prevent self-reference.
     */
    fun setPlaceholders(message: String, prefix: String = placeholderPrefix, includeDisplayName: Boolean = true): String {
        val hasBrace = '{' in message
        val hasPercent = prefix.isEmpty() && '%' in message
        if (!hasBrace && !hasPercent) return message
        val localized = if (includeDisplayName) fullLocalized else baseLocalized
        if (!hasPercent) return localized.setPlaceholders(message, prefix)
        val legacyMap = if (includeDisplayName) fullLegacyPercentVars else legacyPercentVars
        if (!hasBrace) return RewardPlaceholders.replaceLegacyPercent(message, legacyMap)
        return RewardPlaceholders.replaceCombined(message, localized, legacyMap)
    }
}

/**
 * Pure, single-pass reward placeholder calculation and cache classification used by `ItemFactory`, `EffectPlayer`,
 * `CratesExpansion` (PlaceholderAPI), and `MenuHook` (`xalicrates:rewards` catalog).
 */
object RewardPlaceholders {
    private val LEGACY_PERCENT_REGEX = Regex("""%[a-z_]+%""")
    private val COMBINED_TOKEN_REGEX = Regex("""\{[A-Za-z0-9_.]+(?:\|[a-z]+(?::[^}]*)?)?\}|%[a-z_]+%""")

    private val PLAYER_DEPENDENT_TOKENS = listOf(
        "{wins}",
        "{wins|",
        "{remaining_wins}",
        "{remaining_wins|",
        "{obtainable}",
        "{obtainable|",
        "{reward_wins}",
        "{reward_remaining_wins}",
        "{reward_obtainable}",
    )

    private val CHANCE_TOKENS = listOf(
        "{chance}",
        "{chance|",
        "{reward_chance}",
        "%chance%",
    )

    private val BUILTIN_PERCENT_TOKENS = setOf(
        "%chance%",
        "%base_chance%",
        "%weight%",
        "%writtenchance%",
        "%rarity%",
        "%rewardname%",
        "%displayname%",
        "%crate%",
        "%cratename%",
    )

    /** Formats a weight cleanly (`50.0` -> `"50"`, `12.5` -> `"12.5"`). */
    fun formatWeight(weight: Double): String {
        if (!weight.isFinite() || weight <= 0.0) return "0"
        val asLong = weight.toLong()
        return if (weight == asLong.toDouble()) asLong.toString() else weight.toString()
    }

    /** Remaining wins before hitting either `max-wins` or `global-max-wins`, or `"unlimited"` when both are `0`. */
    fun remainingWinsText(reward: RewardConfig, playerWins: Int, globalWins: Int): String {
        var remaining = Int.MAX_VALUE
        if (reward.maxWins > 0) remaining = minOf(remaining, (reward.maxWins - playerWins).coerceAtLeast(0))
        if (reward.globalMaxWins > 0) remaining = minOf(remaining, (reward.globalMaxWins - globalWins).coerceAtLeast(0))
        return if (remaining == Int.MAX_VALUE) "unlimited" else remaining.toString()
    }

    /** Computes all calculated placeholder values for [rewardId] of [crateId] under [rollCtx]. */
    fun compute(
        crateId: String,
        crate: CrateConfig,
        crateDisplayName: String,
        rewardId: String,
        reward: RewardConfig,
        rollCtx: RollContext = RollContext.DEFAULT,
    ): RewardPlaceholderValues {
        val chance = RewardRoller.formatPercent(RewardRoller.probabilityPercent(crate, rewardId, rollCtx))
        val baseChance = if (rollCtx === RollContext.DEFAULT) {
            chance
        } else {
            RewardRoller.formatPercent(RewardRoller.probabilityPercent(crate, rewardId, RollContext.DEFAULT))
        }
        val weight = formatWeight(reward.weight)
        val rawWeight = reward.weight.toString()
        val rarityDisplay = crate.tiers[reward.rarity]?.displayName ?: reward.rarity
        val pWins = rollCtx.playerWins[rewardId] ?: 0
        val gWins = rollCtx.globalWins[rewardId] ?: 0
        val remaining = remainingWinsText(reward, pWins, gWins)
        val obtainable = RewardRoller.isObtainable(crate, rewardId, rollCtx)

        val base = RewardPlaceholderValues(
            crateId = crateId,
            crateName = crateDisplayName,
            rewardId = rewardId,
            displayName = rewardId,
            chance = chance,
            baseChance = baseChance,
            weight = weight,
            rawWeight = rawWeight,
            rarityId = reward.rarity,
            rarityDisplay = rarityDisplay,
            amount = reward.displayItem.amount,
            guaranteed = reward.guaranteed,
            fallbackOnly = reward.fallbackOnly,
            bonusEligible = reward.bonusEligible,
            wins = pWins,
            maxWins = reward.maxWins,
            globalWins = gWins,
            globalMaxWins = reward.globalMaxWins,
            remainingWins = remaining,
            obtainable = obtainable,
        )
        // Resolve built-in tokens inside display-item.name once without `{displayname}` so a name cannot reference itself.
        val rawName = reward.displayItem.name ?: rewardId
        val resolvedName = base.setPlaceholders(rawName, "", includeDisplayName = false)
        return base.copy(displayName = resolvedName)
    }

    /** Single-pass replacement for legacy `%token%` keys without re-scanning substituted values. */
    internal fun replaceLegacyPercent(text: String, vars: Map<String, String>): String {
        if (vars.isEmpty() || '%' !in text) return text
        return LEGACY_PERCENT_REGEX.replace(text) { match -> vars[match.value] ?: match.value }
    }

    /** Single-pass replacement across both `{token}` and legacy `%token%` without re-scanning substituted values. */
    internal fun replaceCombined(
        text: String,
        localized: LocalizedPlaceholders,
        legacyMap: Map<String, String>,
    ): String = COMBINED_TOKEN_REGEX.replace(text) { match ->
        val token = match.value
        if (token[0] == '{') localized.setPlaceholders(token, "") else (legacyMap[token] ?: token)
    }

    /** True when [spec] uses per-player reward tokens (such as `{wins}`) or external PlaceholderAPI tokens (`%...%`). */
    fun hasPerPlayerTokens(spec: CrateItem, checkPapi: Boolean): Boolean {
        fun check(s: String): Boolean {
            if (PLAYER_DEPENDENT_TOKENS.any { it in s }) return true
            if (checkPapi && hasExternalPapiToken(s)) return true
            return false
        }
        return check(spec.material) ||
            (spec.name != null && check(spec.name)) ||
            spec.lore.any(::check)
    }

    /** True when [spec] references `{chance}` or `%chance%`, which vary per player when luck or win caps apply. */
    fun hasChanceTokens(spec: CrateItem): Boolean {
        fun check(s: String): Boolean = CHANCE_TOKENS.any { it in s }
        return (spec.name != null && check(spec.name)) || spec.lore.any(::check)
    }

    /** True when [text] contains a `%...%` sequence other than XaliCrates' own built-in `%chance%`/`%rarity%`/etc. tokens. */
    private fun hasExternalPapiToken(text: String): Boolean {
        if ('%' !in text) return false
        var pos = 0
        while (pos < text.length) {
            val start = text.indexOf('%', pos)
            if (start < 0) return false
            val end = text.indexOf('%', start + 1)
            if (end < 0) return false
            val token = text.substring(start, end + 1)
            if (token.length > 2 && token !in BUILTIN_PERCENT_TOKENS && ' ' !in token) return true
            pos = end + 1
        }
        return false
    }
}

/**
 * Thread-local re-entrancy and depth guard preventing `StackOverflowError` when PlaceholderAPI placeholders reference
 * themselves directly (`a -> a`), mutually (`a -> b -> a`), or through deeply nested external expansions.
 */
object PlaceholderGuard {
    const val MAX_REQUEST_DEPTH = 4
    const val MAX_PARSE_DEPTH = 2

    private val activeRequests = ThreadLocal.withInitial { ArrayDeque<String>() }
    private val parseDepth = ThreadLocal.withInitial { 0 }

    /**
     * Executes [block] for placeholder request [key] unless [key] is already active on this thread or nesting has
     * reached [MAX_REQUEST_DEPTH], in which case `""` is returned immediately.
     */
    fun guardRequest(key: String, block: () -> String?): String? {
        val stack = activeRequests.get()
        if (stack.size >= MAX_REQUEST_DEPTH || key in stack) return ""
        stack.addLast(key)
        return try {
            block()
        } finally {
            stack.removeLast()
            if (stack.isEmpty()) activeRequests.remove()
        }
    }

    /**
     * Executes a PlaceholderAPI parse pass [block] on [text] unless this thread has already reached [MAX_PARSE_DEPTH],
     * in which case [text] is returned untouched without recursing into PlaceholderAPI.
     */
    fun guardParse(text: String, block: (String) -> String): String {
        val depth = parseDepth.get()
        if (depth >= MAX_PARSE_DEPTH) return text
        parseDepth.set(depth + 1)
        return try {
            block(text)
        } finally {
            if (depth == 0) parseDepth.remove() else parseDepth.set(depth)
        }
    }
}
