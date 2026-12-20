package mc.xalitoria.crates.paper

import com.xalitoria.util.strings.Placeholderable
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.data.model.TierConfig
import mc.xalitoria.crates.paper.external.crateExpansionPlaceholders
import mc.xalitoria.crates.paper.external.resolveRewardFieldValue
import mc.xalitoria.crates.paper.external.splitRewardField
import mc.xalitoria.crates.paper.service.PlaceholderGuard
import mc.xalitoria.crates.paper.service.RewardPlaceholders
import mc.xalitoria.crates.paper.service.RollContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RewardPlaceholdersTest {
    private val crate = CrateConfig(
        displayName = "&dStarter Crate",
        tiers = mapOf("rare" to TierConfig(displayName = "&bRare Tier")),
        rewards = linkedMapOf(
            "common_gold" to RewardConfig(
                weight = 75.0,
                rarity = "default",
                displayItem = CrateItem(material = "gold_ingot", amount = 8, name = "&eGold"),
            ),
            "hero_blade" to RewardConfig(
                weight = 25.0,
                rarity = "rare",
                maxWins = 3,
                globalMaxWins = 10,
                bonusEligible = false,
                displayItem = CrateItem(
                    material = "diamond_sword",
                    amount = 1,
                    name = "&bHero Blade ({chance}%)",
                    lore = ["&7Chance: &f{chance}%", "&7Base: &f{base_chance}%", "&7Wins: {wins}/{max_wins} ({remaining_wins} left)"],
                ),
            ),
        ),
    )

    @Test
    fun `RewardPlaceholderValues implements Placeholderable and expands calculated chance and reward tokens`() {
        val reward = crate.rewards.getValue("hero_blade")
        val values = RewardPlaceholders.compute("starter", crate, "&dStarter Crate", "hero_blade", reward)
        val placeholderable: Placeholderable = values

        assertEquals("25", values.chance)
        assertEquals("25", values.baseChance)
        assertEquals("25", values.weight)
        assertEquals("&bHero Blade (25%)", values.displayName)
        assertEquals(
            "&7Chance: &f25% | Weight: 25 | Rarity: &bRare Tier (rare) | Wins: 0/3 (3 left)",
            placeholderable.setPlaceholders("&7Chance: &f{chance}% | Weight: {weight} | Rarity: {rarity} ({rarity_id}) | Wins: {wins}/{max_wins} ({remaining_wins} left)"),
        )
        // Legacy %chance% and %writtenchance% continue to work alongside {chance}.
        assertEquals("25% (25.0) &bRare Tier", placeholderable.setPlaceholders("%chance%% (%writtenchance%) %rarity%"))
        // Prefix + LocalizedPlaceholders formatters work via Placeholderable.
        assertEquals("25% RARE", placeholderable.setPlaceholders("{reward_chance}% {reward_rarity_id|upper}", "reward_"))
    }

    @Test
    fun `contextual luck multipliers and win caps adjust chance while preserving base_chance`() {
        val reward = crate.rewards.getValue("hero_blade")
        val luckyCtx = RollContext(
            playerWins = mapOf("hero_blade" to 2),
            globalWins = mapOf("hero_blade" to 4),
            weightMultiplier = { r -> if (r.config.rarity == "rare") 3.0 else 1.0 },
        )
        // Effective weights: common_gold = 75, hero_blade = 25 * 3 = 75 -> 50% calculated chance (25% base).
        val values = RewardPlaceholders.compute("starter", crate, "&dStarter Crate", "hero_blade", reward, luckyCtx)

        assertEquals("50", values.chance)
        assertEquals("25", values.baseChance)
        assertEquals(2, values.wins)
        assertEquals(4, values.globalWins)
        assertEquals("1", values.remainingWins)
        assertTrue(values.obtainable)
        assertEquals("Chance: 50% (base 25%), 1 left", values.setPlaceholders("Chance: {chance}% (base {base_chance}%), {remaining_wins} left"))
        assertEquals("2 wins", values.setPlaceholders("{wins} {wins|plural:win,wins}"))
    }

    @Test
    fun `self-referential reward display names do not recurse or overflow`() {
        val trickyCrate = CrateConfig(
            rewards = mapOf(
                "loop" to RewardConfig(
                    weight = 10.0,
                    displayItem = CrateItem(
                        material = "diamond",
                        name = "Loop {displayname} %displayname% {chance}%",
                        lore = ["Name: {displayname}", "Legacy: %displayname%"],
                    ),
                ),
            ),
        )
        val values = RewardPlaceholders.compute("test", trickyCrate, "Test", "loop", trickyCrate.rewards.getValue("loop"))

        assertEquals("Loop {displayname} %displayname% 100%", values.displayName)
        assertEquals("Loop {displayname} %displayname% 100%", values.setPlaceholders(trickyCrate.rewards.getValue("loop").displayItem.name!!, includeDisplayName = false))
        assertEquals("Name: Loop {displayname} %displayname% 100%", values.setPlaceholders("Name: {displayname}"))
        assertEquals("Legacy: Loop {displayname} %displayname% 100%", values.setPlaceholders("Legacy: %displayname%"))
        assertEquals("Mixed: Loop {displayname} %displayname% 100% (100%)", values.setPlaceholders("Mixed: {displayname} (%chance%%)"))
        assertEquals("Mixed2: Loop {displayname} %displayname% 100% (100%)", values.setPlaceholders("Mixed2: %displayname% ({chance}%)"))
    }

    @Test
    fun `PlaceholderGuard prevents direct cycles, mutual cycles, and deep recursion without StackOverflowError`() {
        // Direct cycle: a -> a
        fun directCycle(key: String): String =
            PlaceholderGuard.guardRequest(key) { "[$key:" + directCycle(key) + "]" } ?: ""
        assertEquals("[reward_name_starter_a:]", directCycle("reward_name_starter_a"))

        // Mutual cycle: a -> b -> a
        fun mutual(key: String): String = PlaceholderGuard.guardRequest(key) {
            val next = if (key == "a") "b" else "a"
            "($key->" + mutual(next) + ")"
        } ?: ""
        assertEquals("(a->(b->))", mutual("a"))

        // Deep chain capped at MAX_REQUEST_DEPTH
        var calls = 0
        fun chain(i: Int): String = PlaceholderGuard.guardRequest("k$i") {
            calls++
            chain(i + 1)
        } ?: ""
        chain(0)
        assertEquals(PlaceholderGuard.MAX_REQUEST_DEPTH, calls)

        // Parse depth guard prevents infinite PlaceholderAPI.setPlaceholders re-entrancy
        var parseCalls = 0
        fun nestedParse(text: String): String = PlaceholderGuard.guardParse(text) { current ->
            parseCalls++
            nestedParse("wrapped($current)")
        }
        val out = nestedParse("%xcrates_reward_name_starter_a%")
        assertEquals(PlaceholderGuard.MAX_PARSE_DEPTH, parseCalls)
        assertEquals("wrapped(wrapped(%xcrates_reward_name_starter_a%))", out)

        // Exceptions still clean up thread-local state so subsequent calls succeed.
        assertThrows(IllegalStateException::class.java) { PlaceholderGuard.guardRequest("boom") { throw IllegalStateException("fail") } }
        assertEquals("ok", PlaceholderGuard.guardRequest("boom") { "ok" })
    }

    @Test
    fun `CratesExpansion reward placeholder routing resolves every reward field cleanly`() {
        val reward = crate.rewards.getValue("hero_blade")
        val ctx = RollContext(playerWins = mapOf("hero_blade" to 1), globalWins = mapOf("hero_blade" to 4))
        val values = RewardPlaceholders.compute("starter", crate, "&dStarter Crate", "hero_blade", reward, ctx)

        val cases = mapOf(
            "reward_name_starter_hero_blade"        to "&bHero Blade (25%)",
            "reward_chance_starter_hero_blade"      to "25",
            "reward_base_chance_starter_hero_blade" to "25",
            "reward_weight_starter_hero_blade"      to "25",
            "reward_amount_starter_hero_blade"      to "1",

            "reward_rarity_starter_hero_blade"         to "rare",
            "reward_rarity_name_starter_hero_blade"    to "&bRare Tier",
            "reward_guaranteed_starter_hero_blade"     to "false",
            "reward_fallback_only_starter_hero_blade"  to "false",
            "reward_bonus_eligible_starter_hero_blade" to "false",

            "reward_wins_starter_hero_blade"            to "1",
            "reward_max_wins_starter_hero_blade"        to "3",
            "reward_remaining_wins_starter_hero_blade"  to "2",
            "reward_global_wins_starter_hero_blade"     to "4",
            "reward_global_max_wins_starter_hero_blade" to "10",
            "reward_obtainable_starter_hero_blade"      to "true",
        )
        for ([raw, expected] in cases) {
            val split = splitRewardField(raw)
            assertNotNull(split, "Expected $raw to match a reward field prefix")
            val [field, rest] = split!!
            assertEquals("starter_hero_blade", rest, "Remainder mismatch for $raw")
            assertEquals(expected, resolveRewardFieldValue(field, values), "Value mismatch for $raw")
        }
        assertNull(splitRewardField("reward_unknown_starter_hero_blade"))

        val listed = crateExpansionPlaceholders()
        assertTrue("%xcrates_reward_chance_<crate>_<reward>%" in listed)
        assertTrue("%xcrates_reward_base_chance_<crate>_<reward>%" in listed)
        assertTrue("%xcrates_reward_weight_<crate>_<reward>%" in listed)
        assertTrue("%xcrates_reward_rarity_name_<crate>_<reward>%" in listed)
        assertTrue("%xcrates_reward_wins_<crate>_<reward>%" in listed)
        assertTrue("%xcrates_reward_remaining_wins_<crate>_<reward>%" in listed)
        assertTrue("%xcrates_reward_obtainable_<crate>_<reward>%" in listed)
    }

    @Test
    fun `dynamic preview cache classification detects per-player tokens, PAPI, and chance tokens accurately`() {
        val staticItem = CrateItem(material = "diamond", name = "&bDiamonds", lore = ["&7Chance: &f{chance}%"])
        assertTrue(RewardPlaceholders.hasChanceTokens(staticItem))
        assertFalse(RewardPlaceholders.hasPerPlayerTokens(staticItem, checkPapi = true))

        val legacyChance = CrateItem(material = "diamond", lore = ["&7Chance: &f%chance%%"])
        assertTrue(RewardPlaceholders.hasChanceTokens(legacyChance))
        assertFalse(RewardPlaceholders.hasPerPlayerTokens(legacyChance, checkPapi = true))

        val winsItem = CrateItem(material = "diamond", lore = ["&7Wins: {wins}/{max_wins}"])
        assertTrue(RewardPlaceholders.hasPerPlayerTokens(winsItem, checkPapi = false))

        val papiItem = CrateItem(material = "diamond", lore = ["&7Balance: %vault_eco_balance%"])
        assertFalse(RewardPlaceholders.hasPerPlayerTokens(papiItem, checkPapi = false))
        assertTrue(RewardPlaceholders.hasPerPlayerTokens(papiItem, checkPapi = true))
    }
}
