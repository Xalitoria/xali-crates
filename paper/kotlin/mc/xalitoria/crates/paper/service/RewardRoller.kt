package mc.xalitoria.crates.paper.service

import mc.xalitoria.crates.paper.data.config.MainConfig
import mc.xalitoria.crates.paper.data.model.BonusChanceMode
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.RewardConfig
import java.math.BigDecimal
import java.text.DecimalFormat
import java.util.Collections
import java.util.WeakHashMap
import kotlin.random.Random

/** One resolved reward paired with its id in the crate. */
data class NamedReward(val id: String, val config: RewardConfig)

/**
 * Per-player and server-wide state applied while rolling or previewing a crate:
 * win counters enforcing `max-wins` / `global-max-wins`, and permission-based luck weight multipliers.
 */
data class RollContext(
    val playerWins: Map<String, Int> = emptyMap(),
    val globalWins: Map<String, Int> = emptyMap(),
    val weightMultiplier: (NamedReward) -> Double = { 1.0 },
) {
    companion object {
        val DEFAULT = RollContext()
    }
}

/**
 * Pure reward rolling, probability calculation, repeat-prevention, fallback resolution, and `%amountX-Y%` expansion.
 * Platform-free so unit tests verify every rule directly without a server.
 */
object RewardRoller {
    private val AMOUNT_RANGE = Regex("""%amount(\d+)-(\d+)%""")

    private class CompiledPool(crate: CrateConfig) {
        val rollable: List<NamedReward>
        val guaranteed: List<NamedReward>
        val cumulative: DoubleArray
        val totalWeight: Double
        val probabilities: Map<String, Double>

        init {
            val r = ArrayList<NamedReward>()
            val g = ArrayList<NamedReward>()
            for ([id, cfg] in crate.rewards) {
                if (cfg.fallbackOnly) continue
                if (cfg.guaranteed) {
                    g.add(NamedReward(id, cfg))
                } else if (cfg.weight.isFinite() && cfg.weight > 0.0) {
                    r.add(NamedReward(id, cfg))
                }
            }
            rollable = r
            guaranteed = g
            val cum = DoubleArray(r.size)
            var sum = 0.0
            for (i in r.indices) {
                val next = sum + r[i].config.weight
                sum = if (next.isFinite()) next else Double.MAX_VALUE / 2.0
                cum[i] = sum
            }
            cumulative = cum
            totalWeight = sum
            val probs = HashMap<String, Double>(crate.rewards.size * 2)
            for ([id, cfg] in crate.rewards) {
                probs[id] = when {
                    cfg.guaranteed -> 100.0
                    cfg.fallbackOnly || cfg.weight <= 0.0 || sum <= 0.0 -> 0.0
                    else -> (cfg.weight / sum) * 100.0
                }
            }
            probabilities = probs
        }

        fun pickUnfiltered(random: Random): NamedReward? {
            if (rollable.isEmpty()) return null
            if (totalWeight <= 0.0) return rollable[0]
            val target = random.nextDouble(0.0, totalWeight)
            var lo = 0
            var hi = cumulative.size - 1
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (target <= cumulative[mid]) hi = mid else lo = mid + 1
            }
            return rollable[lo]
        }
    }

    private val compiledCache = Collections.synchronizedMap(WeakHashMap<CrateConfig, CompiledPool>())

    private fun compiled(crate: CrateConfig): CompiledPool =
        compiledCache[crate] ?: CompiledPool(crate).also { compiledCache[crate] = it }

    /** All rewards eligible for random rolling (excludes `fallbackOnly` and `guaranteed`). */
    fun rollable(crate: CrateConfig): List<NamedReward> = compiled(crate).rollable

    /** All guaranteed rewards that are always granted alongside rolled rewards (respecting `max-wins` and `global-max-wins` when [context] is supplied). */
    fun guaranteed(crate: CrateConfig, context: RollContext = RollContext.DEFAULT): List<NamedReward> {
        val base = compiled(crate).guaranteed
        if (context === RollContext.DEFAULT) return base
        return base.filter { withinWinCaps(it, context, pendingCount = 0) }
    }

    /** Sum of weights of all rollable rewards in [crate]. */
    fun totalWeight(crate: CrateConfig): Double = compiled(crate).totalWeight

    /**
     * Resolves the highest-priority luck multiplier from [rules] matching [rarity] and [hasPermission].
     * A rule with an empty `rarities` list applies to every rarity tier.
     */
    fun resolveMultiplier(
        rules: List<MainConfig.LuckMultiplier>,
        rarity: String,
        hasPermission: (String) -> Boolean,
    ): Double {
        if (rules.isEmpty()) return 1.0
        var bestPriority = Int.MIN_VALUE
        var bestMultiplier = 1.0
        var matched = false
        for (rule in rules) {
            if (rule.permission.isBlank() || !rule.multiplier.isFinite() || rule.multiplier <= 0.0) continue
            if (rule.rarities.isNotEmpty() && rule.rarities.none { it.equals(rarity, ignoreCase = true) }) continue
            if (!hasPermission(rule.permission)) continue
            if (!matched || rule.priority > bestPriority) {
                bestPriority = rule.priority
                bestMultiplier = rule.multiplier
                matched = true
            }
        }
        return bestMultiplier
    }

    /** Computes how many extra bonus rewards are awarded from [chances] under [mode]. */
    fun countBonus(chances: List<Double>, mode: BonusChanceMode, random: Random = Random.Default): Int {
        if (chances.isEmpty()) return 0
        return when (mode) {
            BonusChanceMode.OVERALL -> {
                val roll = random.nextDouble(0.0, 100.0)
                chances.count { it.coerceIn(0.0, 100.0) > roll }
            }
            BonusChanceMode.CHAINED -> {
                var won = 0
                for (raw in chances) {
                    val c = raw.coerceIn(0.0, 100.0)
                    if (c > 0.0 && (c >= 100.0 || random.nextDouble(0.0, 100.0) < c)) won++ else break
                }
                won
            }
            BonusChanceMode.INDEPENDENT -> {
                var won = 0
                for (raw in chances) {
                    val c = raw.coerceIn(0.0, 100.0)
                    if (c > 0.0 && (c >= 100.0 || random.nextDouble(0.0, 100.0) < c)) won++
                }
                won
            }
        }
    }

    private fun withinWinCaps(reward: NamedReward, context: RollContext, pendingCount: Int): Boolean {
        val cfg = reward.config
        if (cfg.maxWins > 0 && (context.playerWins[reward.id] ?: 0) + pendingCount >= cfg.maxWins) return false
        if (cfg.globalMaxWins > 0 && (context.globalWins[reward.id] ?: 0) + pendingCount >= cfg.globalMaxWins) return false
        return true
    }

    private fun effectiveWeight(reward: NamedReward, context: RollContext): Double {
        if (!reward.config.weight.isFinite() || reward.config.weight <= 0.0) return 0.0
        val mult = context.weightMultiplier(reward)
        if (!mult.isFinite() || mult <= 0.0) return 0.0
        val w = reward.config.weight * mult
        return if (w.isFinite() && w > 0.0) w else Double.MAX_VALUE / 1e6
    }

    /** Whether [rewardId] can still be won under [context] (not capped by `max-wins` / `global-max-wins`). */
    fun isObtainable(crate: CrateConfig, rewardId: String, context: RollContext = RollContext.DEFAULT): Boolean {
        val cfg = crate.rewards[rewardId] ?: return false
        if (cfg.fallbackOnly) return false
        if (!cfg.guaranteed && cfg.weight <= 0.0) return false
        return withinWinCaps(NamedReward(rewardId, cfg), context, pendingCount = 0)
    }

    /** Whether [crate] has at least one rollable or guaranteed reward still obtainable under [context]. */
    fun hasAnyEligibleReward(crate: CrateConfig, context: RollContext = RollContext.DEFAULT): Boolean {
        val compiledPool = compiled(crate)
        if (context === RollContext.DEFAULT) return compiledPool.rollable.isNotEmpty() || compiledPool.guaranteed.isNotEmpty()
        return compiledPool.rollable.any { withinWinCaps(it, context, 0) && effectiveWeight(it, context) > 0.0 } ||
            compiledPool.guaranteed.any { withinWinCaps(it, context, 0) }
    }

    /**
     * Upper bound on how many consecutive opens (up to [requested]) can still yield at least one reward before
     * every reward hits `max-wins` or `global-max-wins`, so bulk opens stop cleanly without wasting keys.
     */
    fun maxBatchOpens(crate: CrateConfig, context: RollContext, requested: Int): Int {
        if (requested <= 0) return 0
        val compiledPool = compiled(crate)
        var totalRemaining = 0L
        for (reward in compiledPool.rollable) {
            if (effectiveWeight(reward, context) <= 0.0) continue
            val cap = remainingWins(reward, context)
            if (cap == Int.MAX_VALUE) return requested
            totalRemaining += cap
        }
        for (reward in compiledPool.guaranteed) {
            val cap = remainingWins(reward, context)
            if (cap == Int.MAX_VALUE) return requested
            totalRemaining += cap
        }
        return minOf(requested.toLong(), totalRemaining).toInt().coerceAtLeast(0)
    }

    private fun remainingWins(reward: NamedReward, context: RollContext): Int {
        val cfg = reward.config
        var rem = Int.MAX_VALUE
        if (cfg.maxWins > 0) {
            rem = minOf(rem, (cfg.maxWins - (context.playerWins[reward.id] ?: 0)).coerceAtLeast(0))
        }
        if (cfg.globalMaxWins > 0) {
            rem = minOf(rem, (cfg.globalMaxWins - (context.globalWins[reward.id] ?: 0)).coerceAtLeast(0))
        }
        return rem
    }

    /** Exact percentage probability (0.0 to 100.0) of rolling [rewardId] in [crate] under [context]. */
    fun probabilityPercent(crate: CrateConfig, rewardId: String, context: RollContext = RollContext.DEFAULT): Double {
        if (context === RollContext.DEFAULT) return compiled(crate).probabilities[rewardId] ?: 0.0
        val cfg = crate.rewards[rewardId] ?: return 0.0
        val target = NamedReward(rewardId, cfg)
        if (cfg.fallbackOnly || !withinWinCaps(target, context, 0)) return 0.0
        if (cfg.guaranteed) return 100.0
        val targetWeight = effectiveWeight(target, context)
        if (targetWeight <= 0.0) return 0.0
        var total = 0.0
        for (candidate in compiled(crate).rollable) {
            if (!withinWinCaps(candidate, context, 0)) continue
            total += effectiveWeight(candidate, context)
        }
        return if (total <= 0.0) 0.0 else (targetWeight / total) * 100.0
    }

    /** Formats a percentage with up to two decimals (or enough significant digits for sub-1% probabilities). */
    fun formatPercent(percent: Double): String {
        if (percent <= 0.0) return "0"
        if (percent >= 1.0) return DecimalFormat("#.##").format(percent)
        val plain = BigDecimal.valueOf(percent).toPlainString()
        val dot = plain.indexOf('.')
        if (dot < 0) return plain
        var pattern = "#."
        for (i in (dot + 1) until plain.length) {
            pattern += "#"
            if (plain[i] != '0') break
        }
        return DecimalFormat("$pattern#").format(percent)
    }

    /**
     * Rolls one reward from [crate], respecting `max-wins`, `global-max-wins`, `bonus-eligible`,
     * `repeat.chance` / `repeat.max` relative to [previous], and luck multipliers in [context].
     * Returns `null` when no reward satisfies the hard win caps.
     */
    fun roll(
        crate: CrateConfig,
        previous: List<NamedReward> = [],
        random: Random = Random.Default,
        context: RollContext = RollContext.DEFAULT,
        bonus: Boolean = false,
    ): NamedReward? {
        val compiledPool = compiled(crate)
        if (context === RollContext.DEFAULT && previous.isEmpty() && !bonus) {
            return compiledPool.pickUnfiltered(random)
        }
        val pool = compiledPool.rollable
        if (pool.isEmpty()) return null
        val counts = HashMap<String, Int>(previous.size * 2)
        for (prev in previous) counts[prev.id] = (counts[prev.id] ?: 0) + 1

        val hardEligible = ArrayList<NamedReward>(pool.size)
        val hardWeights = DoubleArray(pool.size)
        var hardSum = 0.0

        val repeatEligible = ArrayList<NamedReward>(pool.size)
        val repeatWeights = DoubleArray(pool.size)
        var repeatSum = 0.0

        for (candidate in pool) {
            if (bonus && !candidate.config.bonusEligible) continue
            val seen = counts[candidate.id] ?: 0
            if (!withinWinCaps(candidate, context, seen)) continue
            val w = effectiveWeight(candidate, context)
            if (w <= 0.0) continue

            hardWeights[hardEligible.size] = w
            hardEligible.add(candidate)
            hardSum += w

            val allowedByRepeat = if (seen == 0) {
                true
            } else {
                val repeat = candidate.config.repeat
                if (repeat.max <= 0 || seen >= repeat.max || repeat.chance <= 0.0) false
                else repeat.chance >= 100.0 || random.nextDouble(0.0, 100.0) < repeat.chance
            }
            if (allowedByRepeat) {
                repeatWeights[repeatEligible.size] = w
                repeatEligible.add(candidate)
                repeatSum += w
            }
        }
        if (hardEligible.isEmpty()) return null
        val chosen = if (repeatEligible.isNotEmpty()) repeatEligible else hardEligible
        val weights = if (repeatEligible.isNotEmpty()) repeatWeights else hardWeights
        val sum = if (repeatEligible.isNotEmpty()) repeatSum else hardSum
        if (!sum.isFinite() || sum <= 0.0) return chosen[random.nextInt(chosen.size)]
        val target = random.nextDouble(0.0, sum)
        var acc = 0.0
        for (i in chosen.indices) {
            acc += weights[i]
            if (target <= acc) return chosen[i]
        }
        return chosen.last()
    }

    /**
     * Rolls all rewards for one opening of [crate]: `opening.rewardCount` base rolls, plus any bonus rolls won from
     * `opening.bonusChances` under `opening.bonusMode`, plus eligible `guaranteed` rewards.
     */
    fun rollOpening(
        crate: CrateConfig,
        context: RollContext = RollContext.DEFAULT,
        random: Random = Random.Default,
        alreadyWon: List<NamedReward> = [],
    ): List<NamedReward> {
        val picked = ArrayList<NamedReward>()
        val running = ArrayList<NamedReward>(alreadyWon)
        val baseCount = crate.opening.rewardCount.coerceAtLeast(1)
        repeat(baseCount) {
            val next = roll(crate, running, random, context, bonus = false) ?: return@repeat
            picked.add(next)
            running.add(next)
        }
        val bonusCount = countBonus(crate.opening.bonusChances, crate.opening.bonusMode, random)
        repeat(bonusCount) {
            val next = roll(crate, running, random, context, bonus = true) ?: return@repeat
            picked.add(next)
            running.add(next)
        }
        for (g in guaranteed(crate, context)) {
            val pendingCount = running.count { it.id == g.id }
            if (withinWinCaps(g, context, pendingCount)) {
                picked.add(g)
                running.add(g)
            }
        }
        return picked
    }

    /**
     * Resolves permission-based fallback replacement. [hasPermission] tests whether the player holds a permission node.
     * Guards against cycles by tracking visited reward ids.
     */
    fun resolveFallback(
        crate: CrateConfig,
        won: NamedReward,
        hasPermission: (String) -> Boolean,
    ): Pair<NamedReward, Boolean> {
        var current = won
        var replaced = false
        val visited = HashSet<String>()
        while (visited.add(current.id)) {
            val fb = current.config.fallback ?: break
            if (fb.bypassPermission.isNotBlank() && hasPermission(fb.bypassPermission)) break
            if (!hasPermission(fb.permission)) break
            val next = crate.rewards[fb.reward] ?: break
            current = NamedReward(fb.reward, next)
            replaced = true
        }
        return current to replaced
    }

    /** Expands `%amountX-Y%` tokens in a command into random integers within `[min(X,Y), max(X,Y)]` inclusive. */
    fun expandRandomAmounts(text: String, random: Random = Random.Default): String =
        AMOUNT_RANGE.replace(text) { match ->
            val a = match.groupValues[1].toIntOrNull() ?: return@replace match.value
            val b = match.groupValues[2].toIntOrNull() ?: return@replace match.value
            val low = minOf(a, b)
            val high = maxOf(a, b)
            val picked = if (low == high) low else random.nextInt(low, high + 1)
            picked.toString()
        }
}
