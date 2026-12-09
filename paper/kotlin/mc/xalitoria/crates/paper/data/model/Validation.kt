package mc.xalitoria.crates.paper.data.model

import com.xalitoria.util.kotlin.parseDuration

/** A validation problem reported for a crate or animation file. */
data class ConfigProblem(
    val path: String,
    val message: String,
    val severity: Severity = Severity.ERROR,
) {
    /** Diagnostic severity reported by [Validation]. */
    enum class Severity { WARNING, ERROR }

    override fun toString(): String = "$path: $message"
}

/** Registered extension identifiers known to the validator. */
data class KnownExtensions(
    val loaded: Boolean = false,
    val animations: Set<String> = emptySet(),
    val effects: Set<String> = emptySet(),
    val ambientEffects: Set<String> = emptySet(),
    val behaviors: Set<String> = emptySet(),
) {
    companion object {
        val Unchecked = KnownExtensions()
    }
}

/**
 * Pure semantic validator for [CrateConfig] and [AnimationConfig].
 * Used on startup, `/xcrates validate`, `/xcrates reload`, and the web editor backend.
 */
object Validation {
    val ID_PATTERN = Regex("[a-z0-9_-]{1,64}")

    val BUILTIN_ANIMATIONS = setOf(
        "instant",
        "open-chest",
        "roulette",
        "csgo",
        "slot-machine",
        "match",
        "choose",
        "menu",
        "enclose",
        "discover",
        "discover-eula",
    )

    fun validateCrate(
        id: String,
        crate: CrateConfig,
        knownAnimations: Set<String> = emptySet(),
        knownCrates: Set<String> = emptySet(),
        names: GameNames = GameNames.Unchecked,
        extensions: KnownExtensions = KnownExtensions.Unchecked,
    ): List<ConfigProblem> = buildList {
        if (!ID_PATTERN.matches(id)) {
            add(ConfigProblem("id", "'$id' must be 1–64 lowercase letters, digits, '_' or '-'"))
        }
        validateItem("crate-item", crate.crateItem, names, this)
        if (!crate.isMultiCrate) {
            validateItem("key.item", crate.key.item, names, this)
            crate.key.acceptedKeys.forEachIndexed { idx, keyCrate ->
                val clean = keyCrate.lowercase()
                if (clean == id) {
                    warn("key.accepted-keys[$idx]", "already accepts its own key '$id'", this)
                } else if (knownCrates.isNotEmpty() && clean !in knownCrates) {
                    warn("key.accepted-keys[$idx]", "references unknown key crate '$keyCrate'", this)
                }
            }
        }
        if (!crate.cost.amount.isFinite() || crate.cost.amount < 0.0) {
            add(ConfigProblem("cost.amount", "must be a finite number >= 0"))
        }
        if (crate.reroll.maxRerolls !in 1..50) {
            add(ConfigProblem("reroll.max-rerolls", "must be between 1 and 50"))
        }
        if (!crate.reroll.cost.isFinite() || crate.reroll.cost < 0.0) {
            add(ConfigProblem("reroll.cost", "must be a finite number >= 0"))
        }
        if (!crate.reroll.costScale.isFinite() || crate.reroll.costScale < 0.0) {
            add(ConfigProblem("reroll.cost-scale", "must be a finite number >= 0"))
        }
        if (!crate.reroll.costStep.isFinite() || crate.reroll.costStep < 0.0) {
            add(ConfigProblem("reroll.cost-step", "must be a finite number >= 0"))
        }
        checkDuration("cooldown.duration", crate.cooldown.duration, this)
        checkDuration("hologram.reward-duration", crate.hologram.rewardDuration, this)
        if (crate.opening.requiredSlots !in -1..36) {
            add(ConfigProblem("opening.required-slots", "must be between -1 and 36"))
        }
        if (crate.opening.rewardCount !in 1..54) {
            add(ConfigProblem("opening.reward-count", "must be between 1 and 54"))
        }
        crate.opening.bonusChances.forEachIndexed { idx, chance ->
            if (!chance.isFinite() || chance !in 0.0..100.0) {
                add(ConfigProblem("opening.bonus-chances[$idx]", "must be between 0 and 100"))
            }
        }
        if (!crate.display.hideRadius.isFinite() || crate.display.hideRadius < 0.0) {
            add(ConfigProblem("display.hide-radius", "must be a finite number >= 0"))
        }
        if (crate.display.kind == CrateDisplayKind.ENTITY && crate.display.entity.isNullOrBlank()) {
            add(ConfigProblem("display.entity", "is required when display.kind is ENTITY"))
        }

        if (crate.display.kind == CrateDisplayKind.ENTITY) {
            crate.display.entity?.takeIf { it.isNotBlank() }?.let { check("display.entity", names.entity(it), this) }
        }
        val holo = crate.hologram.animation
        if (holo.type != HologramAnimationType.NONE && holo.prefixes.isEmpty()) {
            warn("hologram.animation.prefixes", "is empty, so the ${holo.type} animation does nothing", this)
        }

        if (crate.isMultiCrate) {
            if (crate.rewards.isNotEmpty()) warn("rewards", "a multi-crate only lists other crates: its rewards are never won", this)
            val children = crate.multiCrate?.crates.orEmpty()
            for ([i, child] in children.withIndex()) {
                if (child.equals(id, ignoreCase = true)) {
                    add(ConfigProblem("multi-crate.crates[$i]", "a multi-crate cannot reference itself"))
                } else if (knownCrates.isNotEmpty() && child.lowercase() !in knownCrates) {
                    add(ConfigProblem("multi-crate.crates[$i]", "references unknown crate '$child'", ConfigProblem.Severity.WARNING))
                }
            }
        } else {
            val anim = crate.opening.animation.lowercase()
            val isExtAnim = anim in extensions.animations || (!extensions.loaded && ':' in anim)
            if (anim !in BUILTIN_ANIMATIONS && !isExtAnim && knownAnimations.isNotEmpty() && anim !in knownAnimations) {
                add(ConfigProblem("opening.animation", "unknown animation '${crate.opening.animation}'", ConfigProblem.Severity.WARNING))
            }
            if (crate.rewards.isEmpty()) {
                if (crate.enabled) {
                    add(ConfigProblem("rewards", "crate has no rewards configured", ConfigProblem.Severity.WARNING))
                }
            } else {
                var totalWeight = 0.0
                for ([rewardId, reward] in crate.rewards) {
                    val base = "rewards.$rewardId"
                    if (!reward.weight.isFinite() || reward.weight < 0.0) {
                        add(ConfigProblem("$base.weight", "must be a finite number >= 0"))
                    } else if (!reward.fallbackOnly && !reward.guaranteed) {
                        totalWeight += reward.weight
                    }
                    if (reward.maxWins !in 0..1_000_000) {
                        add(ConfigProblem("$base.max-wins", "must be between 0 and 1000000"))
                    }
                    if (reward.globalMaxWins !in 0..1_000_000) {
                        add(ConfigProblem("$base.global-max-wins", "must be between 0 and 1000000"))
                    }
                    validateItem("$base.display-item", reward.displayItem, names, this)
                    reward.items.forEachIndexed { idx, item -> validateItem("$base.items[$idx]", item, names, this) }
                    if (!reward.rarity.equals("default", ignoreCase = true) && reward.rarity !in crate.tiers) {
                        warn("$base.rarity", "there is no tier '${reward.rarity}' under tiers, so the crate's own effects are used", this)
                    }
                    for (linked in reward.linkedRewards) {
                        if (linked == rewardId) {
                            add(ConfigProblem("$base.linked-rewards", "cannot link to itself"))
                        } else if (linked !in crate.rewards) {
                            add(ConfigProblem("$base.linked-rewards", "references unknown reward '$linked'", ConfigProblem.Severity.WARNING))
                        }
                    }
                    for (contained in reward.shulkerContents) {
                        if (contained !in crate.rewards) {
                            add(ConfigProblem("$base.shulker-contents", "references unknown reward '$contained'", ConfigProblem.Severity.WARNING))
                        }
                    }
                    reward.fallback?.let { fb ->
                        if (fb.permission.isBlank()) add(ConfigProblem("$base.fallback.permission", "must not be blank"))
                        if (fb.reward == rewardId) add(ConfigProblem("$base.fallback.reward", "cannot fall back to itself"))
                        else if (fb.reward !in crate.rewards) {
                            add(ConfigProblem("$base.fallback.reward", "references unknown reward '${fb.reward}'"))
                        }
                    }
                    if (!reward.repeat.chance.isFinite() || reward.repeat.chance !in 0.0..100.0) {
                        add(ConfigProblem("$base.repeat.chance", "must be between 0 and 100"))
                    }
                    if (reward.repeat.max < 0) {
                        add(ConfigProblem("$base.repeat.max", "must not be negative"))
                    }
                    val grantsAnything = reward.giveItem.enabled ||
                        reward.items.isNotEmpty() ||
                        reward.commands.isNotEmpty() ||
                        reward.playerCommands.isNotEmpty() ||
                        reward.linkedRewards.isNotEmpty() ||
                        !reward.redeem.voucher.isNullOrBlank()
                    if (!grantsAnything) {
                        add(
                            ConfigProblem(
                                base,
                                "reward grants no item, command, linked reward, or voucher (enable give-item or add items/commands)",
                                ConfigProblem.Severity.WARNING,
                            ),
                        )
                    }
                }
                if (totalWeight <= 0.0 && crate.rewards.values.none { it.guaranteed }) {
                    add(ConfigProblem("rewards", "total rollable reward weight must be greater than 0", ConfigProblem.Severity.WARNING))
                }
            }
        }

        if (!crate.isMultiCrate && crate.obtain == ObtainMethod.STATIC && !crate.key.required &&
            crate.cost.amount <= 0.0 && crate.permission.isNullOrBlank() && isNoTime(crate.cooldown.duration)
        ) {
            warn("key.required", "no key, cost, cooldown or permission: anyone can open it again and again", this)
        }

        if (crate.obtain == ObtainMethod.LUCKY_CHEST) {
            val lc = crate.luckyChest
            if (lc == null) {
                add(ConfigProblem("lucky-chest", "lucky-chest section is required when obtain is LUCKY_CHEST"))
            } else {
                if (!lc.chance.isFinite() || lc.chance !in 0.0..100.0) add(ConfigProblem("lucky-chest.chance", "must be between 0 and 100"))
                lc.despawnAfter?.let { checkDuration("lucky-chest.despawn-after", it, this) }
                lc.blocks.forEachIndexed { i, block -> check("lucky-chest.blocks[$i]", names.block(block), this) }
            }
        }

        crate.ambient.particles.forEachIndexed { i, p -> validateParticle("ambient.particles[$i]", p, names, this) }
        crate.ambient.custom.forEachIndexed { i, e -> validateCustomRef("ambient.custom[$i].type", e.type, "ambient effect", extensions.ambientEffects, extensions.loaded, this) }
        crate.effects.particles.forEachIndexed { i, p -> validateParticle("effects.particles[$i]", p, names, this) }
        crate.effects.sounds.forEachIndexed { i, s -> validateSound("effects.sounds[$i]", s, names, this) }
        crate.effects.custom.forEachIndexed { i, e -> validateCustomRef("effects.custom[$i].type", e.type, "effect", extensions.effects, extensions.loaded, this) }
        crate.tiers.forEach { [tierName, tier] ->
            tier.particles.forEachIndexed { i, p -> validateParticle("tiers.$tierName.particles[$i]", p, names, this) }
            tier.sounds.forEachIndexed { i, s -> validateSound("tiers.$tierName.sounds[$i]", s, names, this) }
            tier.custom.forEachIndexed { i, e -> validateCustomRef("tiers.$tierName.custom[$i].type", e.type, "effect", extensions.effects, extensions.loaded, this) }
        }
        crate.behaviors.forEachIndexed { i, b -> validateCustomRef("behaviors[$i].type", b.type, "behavior", extensions.behaviors, extensions.loaded, this) }
    }

    fun validateAnimation(
        id: String,
        anim: AnimationConfig,
        names: GameNames = GameNames.Unchecked,
        extensions: KnownExtensions = KnownExtensions.Unchecked,
    ): List<ConfigProblem> = buildList {
        if (!ID_PATTERN.matches(id)) {
            add(ConfigProblem("id", "'$id' must be 1–64 lowercase letters, digits, '_' or '-'"))
        }
        if (anim.type != AnimationType.STAGES) {
            validateBuiltInAnimation(anim, names, extensions, this)
            return@buildList
        }
        anim.fillers.forEach { [symbol, item] -> check("fillers.$symbol.material", names.item(item.material), this) }
        if (anim.inventorySize !in 9..54 || anim.inventorySize % 9 != 0) {
            add(ConfigProblem("inventory-size", "must be a multiple of 9 between 9 and 54"))
        }
        if (anim.defaultFrameTicks < 1) {
            add(ConfigProblem("default-frame-ticks", "must be at least 1"))
        }
        if (anim.autoCloseTicks < 0) {
            add(ConfigProblem("auto-close-ticks", "must not be negative"))
        }
        if (anim.stages.isEmpty()) {
            add(ConfigProblem("stages", "animation must define at least one stage"))
        }
        val expectedRows = anim.inventorySize / 9
        val knownSymbols = buildSet {
            add(anim.symbols.air)
            add(anim.symbols.randomReward)
            add(anim.symbols.randomFiller)
            add(anim.symbols.selectReward)
            add(anim.symbols.openSelectedReward)
            add(anim.symbols.revealReward)
            add(anim.symbols.selectedRevealReward)
            add(anim.symbols.nextStage)
            addAll(anim.symbols.rewardSymbols)
            addAll(anim.fillers.keys)
        }
        anim.stages.forEachIndexed { idx, stage ->
            val base = "stages[$idx]"
            if (stage.repeatStage != 0) {
                if (stage.repeatStage == idx + 1) {
                    add(ConfigProblem("$base.repeat-stage", "cannot repeat itself"))
                } else if (stage.repeatStage < 1 || stage.repeatStage > anim.stages.size) {
                    add(ConfigProblem("$base.repeat-stage", "references stage ${stage.repeatStage} outside 1..${anim.stages.size}"))
                }
                if (stage.repeatTimes < 1) {
                    add(ConfigProblem("$base.repeat-times", "must be at least 1 when repeat-stage is set"))
                }
            }
            if (stage.grid.isNotEmpty()) {
                if (stage.grid.size != expectedRows) {
                    add(ConfigProblem("$base.grid", "has ${stage.grid.size} rows but inventory-size ${anim.inventorySize} expects $expectedRows"))
                }
                stage.grid.forEachIndexed { r, row ->
                    val cells = row.split(',').map { it.trim() }
                    if (cells.size != 9) {
                        add(ConfigProblem("$base.grid[$r]", "must have 9 comma-separated cells, found ${cells.size}"))
                    }
                    cells.forEach { cell ->
                        if (cell.isNotEmpty() && cell !in knownSymbols) {
                            add(ConfigProblem("$base.grid[$r]", "unknown symbol '$cell'", ConfigProblem.Severity.WARNING))
                        }
                    }
                }
            }
            stage.rewardSlots.forEachIndexed { rIdx, coord ->
                val parts = coord.split(',').map { it.trim().toIntOrNull() }
                if (parts.size != 2 || parts[0] == null || parts[1] == null || parts[0]!! !in 1..expectedRows || parts[1]!! !in 1..9) {
                    add(ConfigProblem("$base.reward-slots[$rIdx]", "'$coord' must be 'row,col' within 1..$expectedRows, 1..9"))
                }
            }
        }
    }

    private fun validateCustomRef(
        path: String,
        rawType: String,
        kind: String,
        known: Set<String>,
        loaded: Boolean,
        out: MutableList<ConfigProblem>,
    ) {
        val clean = rawType.trim().lowercase()
        if (clean.isEmpty()) {
            out.add(ConfigProblem(path, "must not be blank"))
        } else if ((loaded || known.isNotEmpty()) && clean !in known) {
            warn(path, "unknown extension $kind '$rawType'", out)
        }
    }

    private fun validateBuiltInAnimation(
        anim: AnimationConfig,
        names: GameNames,
        extensions: KnownExtensions,
        out: MutableList<ConfigProblem>,
    ) {
        fun checkSound(path: String, sound: SoundConfig) {
            if (sound.sound.isNotBlank()) check("$path.sound", names.sound(sound.sound), out)
        }
        fun checkMaterials(path: String, mats: List<String>) {
            mats.forEachIndexed { idx, mat ->
                if (mat.isNotBlank()) check("$path[$idx]", names.item(mat), out)
            }
        }
        when (anim.type) {
            AnimationType.STAGES -> Unit
            AnimationType.OPEN_CHEST -> anim.openChest?.let { cfg ->
                if (cfg.openDurationTicks < 1) out.add(ConfigProblem("open-chest.open-duration-ticks", "must be at least 1"))
                if (cfg.rewardHologramDelayTicks < 0) out.add(ConfigProblem("open-chest.reward-hologram-delay-ticks", "must not be negative"))
            }
            AnimationType.ROULETTE -> anim.roulette?.let { cfg ->
                checkSound("roulette.tick-sound", cfg.tickSound)
                checkMaterials("roulette.filler-blocks", cfg.fillerBlocks)
                if (cfg.tileUpdateTicks < 1) out.add(ConfigProblem("roulette.tile-update-ticks", "must be at least 1"))
                if (cfg.stepsPerSpeed < 1) out.add(ConfigProblem("roulette.steps-per-speed", "must be at least 1"))
                if (cfg.finalTickLength < 2) out.add(ConfigProblem("roulette.final-tick-length", "must be at least 2"))
            }
            AnimationType.CSGO -> anim.csgo?.let { cfg ->
                checkSound("csgo.tick-sound", cfg.tickSound)
                check("csgo.indicator-material", names.item(cfg.indicatorMaterial), out)
                checkMaterials("csgo.filler-blocks", cfg.fillerBlocks)
                if (cfg.tileUpdateTicks < 1) out.add(ConfigProblem("csgo.tile-update-ticks", "must be at least 1"))
                if (cfg.stepsPerSpeed < 1) out.add(ConfigProblem("csgo.steps-per-speed", "must be at least 1"))
                if (cfg.finalTickLength < 2) out.add(ConfigProblem("csgo.final-tick-length", "must be at least 2"))
                if (cfg.closeDelayTicks < 0) out.add(ConfigProblem("csgo.close-delay-ticks", "must not be negative"))
            }
            AnimationType.SLOT_MACHINE -> anim.slotMachine?.let { cfg ->
                checkSound("slot-machine.tick-sound", cfg.tickSound)
                checkSound("slot-machine.stop-sound", cfg.stopSound)
                check("slot-machine.indicator-material", names.item(cfg.indicatorMaterial), out)
                checkMaterials("slot-machine.filler-blocks", cfg.fillerBlocks)
                if (cfg.spinTicks < 1) out.add(ConfigProblem("slot-machine.spin-ticks", "must be at least 1"))
                if (cfg.reelSteps < 1) out.add(ConfigProblem("slot-machine.reel-steps", "must be at least 1"))
                if (cfg.reelStagger < 1) out.add(ConfigProblem("slot-machine.reel-stagger", "must be at least 1"))
                if (cfg.closeDelayTicks < 0) out.add(ConfigProblem("slot-machine.close-delay-ticks", "must not be negative"))
            }
            AnimationType.MATCH -> anim.match?.let { cfg ->
                checkSound("match.click-sound", cfg.clickSound)
                checkSound("match.win-sound", cfg.winSound)
                check("match.cover-material", names.item(cfg.coverMaterial), out)
                checkMaterials("match.filler-blocks", cfg.fillerBlocks)
                if (cfg.rows !in 1..6) out.add(ConfigProblem("match.rows", "must be between 1 and 6"))
                if (cfg.matchCount !in 2..9) out.add(ConfigProblem("match.match-count", "must be between 2 and 9"))
                if (cfg.closeDelayTicks < 0) out.add(ConfigProblem("match.close-delay-ticks", "must not be negative"))
            }
            AnimationType.CHOOSE -> anim.choose?.let { cfg ->
                checkSound("choose.pick-sound", cfg.pickSound)
                check("choose.filler-material", names.item(cfg.fillerMaterial), out)
            }
            AnimationType.MENU -> anim.menu?.let { cfg ->
                if (cfg.rows !in 1..6) out.add(ConfigProblem("menu.rows", "must be between 1 and 6"))
                if (cfg.minRewards < 1) out.add(ConfigProblem("menu.min-rewards", "must be at least 1"))
                if (cfg.maxRewards < cfg.minRewards) out.add(ConfigProblem("menu.max-rewards", "must be at least min-rewards"))
            }
            AnimationType.ENCLOSE -> anim.enclose?.let { cfg ->
                checkSound("enclose.tick-sound", cfg.tickSound)
                check("enclose.fill-material", names.item(cfg.fillMaterial), out)
                if (cfg.rows !in 1..6) out.add(ConfigProblem("enclose.rows", "must be between 1 and 6"))
                if (cfg.rewardAmount < 1) out.add(ConfigProblem("enclose.reward-amount", "must be at least 1"))
                if (cfg.updateTicks < 1) out.add(ConfigProblem("enclose.update-ticks", "must be at least 1"))
            }
            AnimationType.DISCOVER, AnimationType.DISCOVER_EULA -> anim.discover?.let { cfg ->
                checkSound("discover.tick-sound", cfg.tickSound)
                checkSound("discover.click-sound", cfg.clickSound)
                checkSound("discover.uncover-sound", cfg.uncoverSound)
                check("discover.cover-material", names.item(cfg.coverMaterial), out)
                check("discover.picked-material", names.item(cfg.pickedMaterial), out)
                if (cfg.rows !in 1..6) out.add(ConfigProblem("discover.rows", "must be between 1 and 6"))
                if (cfg.minRewards < 1) out.add(ConfigProblem("discover.min-rewards", "must be at least 1"))
                if (cfg.maxRewards < cfg.minRewards) out.add(ConfigProblem("discover.max-rewards", "must be at least min-rewards"))
            }
            AnimationType.EXTENSION -> {
                val ext = anim.extension?.trim().orEmpty()
                if (ext.isEmpty()) {
                    out.add(ConfigProblem("extension", "must name a registered extension animation (namespace:name)"))
                } else if ((extensions.loaded || extensions.animations.isNotEmpty()) && ext.lowercase() !in extensions.animations) {
                    warn("extension", "unknown extension animation '$ext'", out)
                }
            }
        }
    }

    private fun validateItem(path: String, item: CrateItem, names: GameNames, out: MutableList<ConfigProblem>) {
        if (item.material.isBlank()) out.add(ConfigProblem("$path.material", "must not be blank"))
        // Saved item data is the base of the item, so the material beside it is only read when the data is not.
        else if (item.data == null) check("$path.material", names.item(item.material), out)
        item.data?.let { check("$path.data", names.itemData(it), out) }
        if (item.nbt != null) warn("$path.nbt", "is kept from a migration but not applied; set the item again in the in-game editor", out)
        if (item.amount !in 1..99) out.add(ConfigProblem("$path.amount", "must be between 1 and 99"))
        if (item.damage < 0) out.add(ConfigProblem("$path.damage", "must not be negative"))
        if (item.color != null && !HEX_COLOR.matches(item.color)) {
            warn("$path.color", "'${item.color}' must be a hex color like #RRGGBB", out)
        }
        item.enchantments.keys.forEach { check("$path.enchantments.$it", names.enchantment(it), out) }
        item.flags.forEachIndexed { i, flag -> check("$path.flags[$i]", names.itemFlag(flag), out) }
    }

    private fun validateParticle(path: String, particle: ParticleConfig, names: GameNames, out: MutableList<ConfigProblem>) {
        if (particle.type.isBlank()) out.add(ConfigProblem("$path.type", "must not be blank"))
        else check("$path.type", names.particle(particle.type), out)
        if (particle.amount !in 1..500) out.add(ConfigProblem("$path.amount", "must be between 1 and 500"))
        if (particle.color != null && !HEX_COLOR.matches(particle.color)) {
            warn("$path.color", "'${particle.color}' must be #RRGGBB", out)
        }
    }

    private fun validateSound(path: String, sound: SoundConfig, names: GameNames, out: MutableList<ConfigProblem>) {
        if (sound.sound.isBlank()) out.add(ConfigProblem("$path.sound", "must not be blank"))
        else check("$path.sound", names.sound(sound.sound), out)
        if (!sound.volume.isFinite() || sound.volume < 0f) out.add(ConfigProblem("$path.volume", "must be a finite number >= 0"))
        if (!sound.pitch.isFinite() || sound.pitch !in 0f..2f) warn("$path.pitch", "must be between 0.0 and 2.0", out)
    }

    private fun warn(path: String, message: String, out: MutableList<ConfigProblem>) {
        out.add(ConfigProblem(path, message, ConfigProblem.Severity.WARNING))
    }

    /** A warning when [problem] says something is wrong: the plugin has a stand-in for every name it cannot find. */
    private fun check(path: String, problem: String?, out: MutableList<ConfigProblem>) {
        if (problem != null) warn(path, problem, out)
    }

    private fun isNoTime(text: String): Boolean =
        runCatching { parseDuration("duration", text).inWholeMilliseconds <= 0L }.getOrDefault(true)

    private fun checkDuration(path: String, text: String, out: MutableList<ConfigProblem>) {
        runCatching { parseDuration(path, text) }.onFailure {
            out.add(ConfigProblem(path, it.message?.removePrefix("$path: ") ?: "invalid duration '$text'"))
        }
    }

    private val HEX_COLOR = Regex("#?[0-9A-Fa-f]{6}")
}
