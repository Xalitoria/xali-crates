package mc.xalitoria.crates.paper.service

import com.xalitoria.util.bukkit.runConsoleCommand
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.message.send
import com.xalitoria.util.message.toComponent
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.api.ApiSnapshots
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRecord
import mc.xalitoria.crates.paper.data.model.CrateActionConfig
import mc.xalitoria.crates.paper.data.model.CrateActionType
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CustomEffectConfig
import mc.xalitoria.crates.paper.data.model.EffectPhase
import mc.xalitoria.crates.paper.data.model.FireworkConfig
import mc.xalitoria.crates.paper.data.model.ParticleAnimation
import mc.xalitoria.crates.paper.data.model.ParticleConfig
import mc.xalitoria.crates.paper.data.model.SoundConfig
import mc.xalitoria.crates.paper.external.CratesExpansion
import net.kyori.adventure.title.Title
import net.xalitoria.crates.CrateEffectsPlayEvent
import net.xalitoria.crates.CrateInfo
import net.xalitoria.crates.EffectContext
import net.xalitoria.crates.PlacedCrateInfo
import net.xalitoria.crates.RewardInfo
import org.bukkit.Color
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.Particle
import org.bukkit.entity.Firework
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.time.Duration
import java.util.Collections
import java.util.logging.Level
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Plays Folia-safe particles (including all 7 geometric animation patterns), sounds, fireworks, and actions
 * (messages, broadcasts, titles, actionbars, console/player commands) with tier override resolution.
 */
class EffectPlayer(private val plugin: XaliCrates) {
    fun playPreOpen(
        player: Player,
        crateId: String,
        crate: CrateConfig,
        location: Location = player.location,
        placed: PlacedCrateRecord? = null,
        silent: Boolean = false,
    ) {
        val pre = crate.effects.actions.filter { it.type == CrateActionType.PRE_BROADCAST }
        val customPre = crate.effects.custom.filter { it.phase == EffectPhase.PRE_OPEN }
        if (pre.isEmpty() && customPre.isEmpty()) return

        var effectiveSilent = silent
        if (CrateEffectsPlayEvent.getHandlerList().registeredListeners.isNotEmpty()) {
            val event = CrateEffectsPlayEvent(
                player = player,
                crateId = crateId,
                location = location,
                placedCrate = placed?.let { ApiSnapshots.placedInfo(it, location) },
                rewards = [],
                rarity = "default",
                silent = effectiveSilent,
                preOpen = true,
            )
            plugin.server.pluginManager.callEvent(event)
            if (event.isCancelled) return
            effectiveSilent = event.silent
        }
        if (!effectiveSilent && pre.isNotEmpty()) {
            executeActions(player, crateId, crate, pre, [], silent = false)
        }
        if (customPre.isNotEmpty()) {
            runCustomEffects(player, location, crateId, crate, [], "default", placed, effectiveSilent, preOpen = true, customPre)
        }
    }

    fun playOpenEffects(
        player: Player,
        location: Location,
        crateId: String,
        crate: CrateConfig,
        won: List<NamedReward>,
        placed: PlacedCrateRecord? = null,
        silent: Boolean = false,
    ) {
        val rarity = won.firstOrNull()?.config?.rarity?.lowercase() ?: "default"
        val tier = crate.tiers.entries.firstOrNull { it.key.equals(rarity, ignoreCase = true) }?.value

        val actions = mutableListOf<CrateActionConfig>()
        val sounds = mutableListOf<SoundConfig>()
        val particles = mutableListOf<ParticleConfig>()
        val fireworks = mutableListOf<FireworkConfig>()
        val custom = mutableListOf<CustomEffectConfig>()

        val includeDefaults = tier == null || !tier.overrideDefaults
        if (includeDefaults) {
            actions.addAll(crate.effects.actions.filter { it.type != CrateActionType.PRE_BROADCAST })
            sounds.addAll(crate.effects.sounds)
            particles.addAll(crate.effects.particles)
            fireworks.addAll(crate.effects.fireworks)
            custom.addAll(crate.effects.custom.filter { it.phase == EffectPhase.OPEN })
        }
        if (tier != null) {
            actions.addAll(tier.actions.filter { it.type != CrateActionType.PRE_BROADCAST })
            sounds.addAll(tier.sounds)
            particles.addAll(tier.particles)
            fireworks.addAll(tier.fireworks)
            custom.addAll(tier.custom.filter { it.phase == EffectPhase.OPEN })
        }

        var effectiveSilent = silent
        if (CrateEffectsPlayEvent.getHandlerList().registeredListeners.isNotEmpty()) {
            val apiRewards = won.map { ApiSnapshots.rewardInfo(plugin, crateId, crate, it, player) }
            val event = CrateEffectsPlayEvent(
                player = player,
                crateId = crateId,
                location = location,
                placedCrate = placed?.let { ApiSnapshots.placedInfo(it, location) },
                rewards = apiRewards,
                rarity = rarity,
                silent = effectiveSilent,
                preOpen = false,
            )
            plugin.server.pluginManager.callEvent(event)
            if (event.isCancelled) return
            effectiveSilent = event.silent
        }

        executeActions(player, crateId, crate, actions, won, silent = effectiveSilent)
        sounds.forEach { playSound(player, location, it) }
        if (particles.isNotEmpty() || fireworks.isNotEmpty()) {
            location.runTask(plugin) {
                particles.forEach { spawnParticle(location, it, step = 0L) }
                fireworks.forEach { launchFirework(location, it) }
            }
        }
        if (custom.isNotEmpty()) {
            runCustomEffects(player, location, crateId, crate, won, rarity, placed, effectiveSilent, preOpen = false, custom)
        }
    }

    private fun runCustomEffects(
        player: Player,
        location: Location,
        crateId: String,
        crate: CrateConfig,
        won: List<NamedReward>,
        rarity: String,
        placed: PlacedCrateRecord?,
        silent: Boolean,
        preOpen: Boolean,
        configs: List<CustomEffectConfig>,
    ) {
        val crateSnapshot: CrateInfo by lazy { ApiSnapshots.crateInfo(plugin, crateId, crate, player) }
        val rewardSnapshots: List<RewardInfo> by lazy {
            Collections.unmodifiableList(won.map { ApiSnapshots.rewardInfo(plugin, crateId, crate, it, player) })
        }
        val placedSnapshot: PlacedCrateInfo? = placed?.let { ApiSnapshots.placedInfo(it, location) }
        for (cfg in configs) {
            val effect = plugin.extensionRegistry.effect(cfg.type) ?: continue
            val settingsMap = Collections.unmodifiableMap(LinkedHashMap(cfg.settings))
            val ctx = object : EffectContext {
                override val plugin: Plugin get() = this@EffectPlayer.plugin
                override val player: Player get() = player
                override val crateId: String get() = crateId
                override val crate: CrateInfo get() = crateSnapshot
                override fun getLocation(): Location = location.clone()
                override val placedCrate: PlacedCrateInfo? get() = placedSnapshot
                override val rewards: List<RewardInfo> get() = rewardSnapshots
                override val rarity: String get() = rarity
                override val isSilent: Boolean get() = silent
                override val isPreOpen: Boolean get() = preOpen
                override val settings: Map<String, String> get() = settingsMap
                override fun formatText(text: String): String = fillPlaceholders(player, crateId, crate, won, text)
            }
            try {
                effect.play(ctx)
            } catch (e: Exception) {
                plugin.logger.log(Level.WARNING, "Custom crate effect '${cfg.type}' threw on crate '$crateId'", e)
            }
        }
    }

    fun playSound(player: Player, location: Location, sound: SoundConfig) {
        val key = sound.sound.trim().lowercase()
        if (key.isEmpty()) return
        player.playSound(location, key, sound.volume.coerceAtLeast(0f), sound.pitch.coerceIn(0f, 2f))
    }

    private val dustOptionsCache = java.util.concurrent.ConcurrentHashMap<String, Particle.DustOptions>()

    fun spawnParticle(blockLoc: Location, cfg: ParticleConfig, step: Long, checkNearby: Boolean = true) {
        val world = blockLoc.world ?: return
        val particle = resolveParticle(cfg.type)?.takeIf(::isSpawnable) ?: return
        val center = blockLoc.clone().add(0.5 + cfg.offsetX, 0.5 + cfg.offsetY, 0.5 + cfg.offsetZ)

        if (checkNearby) {
            val maxDist = plugin.config.data.particles.viewDistance
            if (world.getNearbyPlayers(center, maxDist).isEmpty()) return
        }

        val data: Any? = if (particle == Particle.DUST) {
            val colorKey = cfg.color?.trim() ?: ""
            dustOptionsCache.computeIfAbsent(colorKey) {
                val c = if (it.isEmpty()) Color.RED else ItemFactory.parseColor(it) ?: Color.RED
                Particle.DustOptions(c, 1.0f)
            }
        } else null

        val points = computePatternPoints(center, cfg, step)
        for (pt in points) {
            if (cfg.animation == ParticleAnimation.NONE) {
                world.spawnParticle(particle, pt, cfg.amount, cfg.rangeX, cfg.rangeY, cfg.rangeZ, cfg.speed, data)
            } else {
                world.spawnParticle(particle, pt, cfg.amount, 0.0, 0.0, 0.0, cfg.speed, data)
            }
        }
    }

    fun launchFirework(blockLoc: Location, cfg: FireworkConfig) {
        val world = blockLoc.world ?: return
        val loc = blockLoc.clone().add(0.5, 1.0, 0.5)
        world.spawn(loc, Firework::class.java) { fw ->
            val meta = fw.fireworkMeta
            meta.power = cfg.power.coerceIn(0, 4)
            meta.addEffect(ItemFactory.buildFireworkEffect(cfg))
            fw.fireworkMeta = meta
        }
    }

    private fun executeActions(
        player: Player,
        crateId: String,
        crate: CrateConfig,
        actions: List<CrateActionConfig>,
        won: List<NamedReward>,
        silent: Boolean = false,
    ) {
        var titleText: String? = null
        var subtitleText: String? = null
        for (action in actions) {
            val formatted = fillPlaceholders(player, crateId, crate, won, action.value)
            when (action.type) {
                CrateActionType.MESSAGE -> player send formatted
                CrateActionType.BROADCAST, CrateActionType.PRE_BROADCAST -> {
                    if (!silent) {
                        val comp = formatted.toComponent()
                        plugin.server.onlinePlayers.forEach { it.sendMessage(comp) }
                    }
                }
                CrateActionType.ACTIONBAR -> player.sendActionBar(formatted.toComponent())
                CrateActionType.TITLE -> titleText = formatted
                CrateActionType.SUBTITLE -> subtitleText = formatted
                CrateActionType.COMMAND -> plugin.runConsoleCommand(formatted.filter { !it.isISOControl() }.removePrefix("/"))
                CrateActionType.PLAYER_COMMAND -> player.runTask(plugin) { player.performCommand(formatted.filter { !it.isISOControl() }.removePrefix("/")) }
            }
        }
        if (titleText != null || subtitleText != null) {
            val c = plugin.config.data.crates
            val fadeIn = runCatching { parseDuration("title-fade-in", c.titleFadeIn).inWholeMilliseconds }.getOrDefault(0L)
            val stay = runCatching { parseDuration("title-stay", c.titleStay).inWholeMilliseconds }.getOrDefault(4000L)
            val fadeOut = runCatching { parseDuration("title-fade-out", c.titleFadeOut).inWholeMilliseconds }.getOrDefault(1000L)
            val times = Title.Times.times(Duration.ofMillis(fadeIn), Duration.ofMillis(stay), Duration.ofMillis(fadeOut))
            val title = Title.title((titleText ?: "").toComponent(), (subtitleText ?: "").toComponent(), times)
            player.showTitle(title)
        }
    }

    fun fillPlaceholders(player: Player, crateId: String, crate: CrateConfig, won: List<NamedReward>, text: String): String {
        val crateDisplay = plugin.displayNameOf(crateId, crate)
        val rollCtx = plugin.openService.rollContextFor(player, crateId)
        val wonValues = won.map { RewardPlaceholders.compute(crateId, crate, crateDisplay, it.id, it.config, rollCtx) }
        val primary = wonValues.firstOrNull()
        val rewardNames = wonValues.joinToString(", ") { it.displayName }
        val rewardIds = wonValues.joinToString(", ") { it.rewardId }
        val chances = wonValues.joinToString(", ") { it.chance }
        val baseChances = wonValues.joinToString(", ") { it.baseChance }
        val rarityKey = primary?.rarityId ?: "default"
        val rarityDisplay = primary?.rarityDisplay ?: (crate.tiers[rarityKey]?.displayName ?: rarityKey)
        val keyName = crate.key.item.name ?: crate.key.item.material
        var result = text
            .replace("%player%", player.name)
            .replace("%name%", player.name)
            .replace("{player}", player.name)
            .replace("{name}", player.name)
            .replace("%displayname%", player.name)
            .replace("%crate%", crateId)
            .replace("{crate}", crateId)
            .replace("%cratename%", crateDisplay)
            .replace("{cratename}", crateDisplay)
            .replace("%key%", keyName)
            .replace("%keyname%", keyName)
            .replace("{key}", keyName)
            .replace("%reward%", rewardNames)
            .replace("%rewards%", rewardNames)
            .replace("{reward}", rewardNames)
            .replace("{rewards}", rewardNames)
            .replace("{reward_id}", rewardIds)
            .replace("%rarity%", rarityDisplay)
            .replace("%tier%", rarityDisplay)
            .replace("{rarity}", rarityDisplay)
            .replace("{rarity_id}", rarityKey)
            .replace("%chance%", chances)
            .replace("{chance}", chances)
            .replace("%base_chance%", baseChances)
            .replace("{base_chance}", baseChances)
        if (primary != null) {
            result = primary.setPlaceholders(result)
            result = primary.setPlaceholders(result, "reward_")
        }
        return PlayerPlaceholders.applyWithPapi(player, result, if (plugin.hasPlaceholders) CratesExpansion::parse else null)
    }

    companion object {
        /** Pure math helper computing particle coordinates for each of the 7 animation patterns. */
        fun computePatternPoints(center: Location, cfg: ParticleConfig, step: Long): List<Location> {
            val radius = cfg.rangeX.coerceAtLeast(0.3)
            val height = cfg.rangeY.coerceAtLeast(1.0)
            val angle = (step % 40) * (2.0 * PI / 40.0)
            return when (cfg.animation) {
                ParticleAnimation.NONE -> listOf(center)
                ParticleAnimation.CIRCLE -> listOf(
                    center.clone().add(cos(angle) * radius, 0.0, sin(angle) * radius),
                )
                ParticleAnimation.SPIRAL -> {
                    val y = ((step % 40) / 40.0) * height
                    listOf(center.clone().add(cos(angle * 2) * radius, y, sin(angle * 2) * radius))
                }
                ParticleAnimation.DOUBLE_SPIRAL -> {
                    val y = ((step % 40) / 40.0) * height
                    listOf(
                        center.clone().add(cos(angle * 2) * radius, y, sin(angle * 2) * radius),
                        center.clone().add(cos(angle * 2 + PI) * radius, y, sin(angle * 2 + PI) * radius),
                    )
                }
                ParticleAnimation.GROWING_SPIRAL -> {
                    val frac = (step % 40) / 40.0
                    val r = radius * (0.2 + 0.8 * frac)
                    listOf(center.clone().add(cos(angle * 2) * r, frac * height, sin(angle * 2) * r))
                }
                ParticleAnimation.TILTED_RINGS -> {
                    val tilt = PI / 4.0
                    val x = cos(angle) * radius
                    val y = sin(angle) * radius * sin(tilt)
                    val z = sin(angle) * radius * cos(tilt)
                    listOf(center.clone().add(x, y, z))
                }
                ParticleAnimation.OFFSET_TILTED_RINGS -> {
                    val tilt = PI / 4.0
                    val x1 = cos(angle) * radius
                    val y1 = sin(angle) * radius * sin(tilt)
                    val z1 = sin(angle) * radius * cos(tilt)
                    val x2 = cos(angle + PI) * radius
                    val y2 = -sin(angle + PI) * radius * sin(tilt)
                    val z2 = sin(angle + PI) * radius * cos(tilt)
                    listOf(center.clone().add(x1, y1, z1), center.clone().add(x2, y2, z2))
                }
            }
        }

        /** Whether [particle] can be spawned with what a crate file can say: no value, or dust's color. */
        fun isSpawnable(particle: Particle): Boolean = particle == Particle.DUST || particle.dataType == Void::class.java

        private val LEGACY_PARTICLES = mapOf(
            "villager_happy" to "happy_villager",
            "villager_angry" to "angry_villager",
            "smoke_normal" to "smoke",
            "crit_magic" to "enchanted_hit",
            "explosion_huge" to "explosion_emitter",
            "spell_witch" to "witch",
            "spell_instant" to "instant_effect",
            "fireworks_spark" to "firework",
            "redstone" to "dust",
            "suspended_depth" to "underwater",
        )
        private val PARTICLE_CACHE = java.util.concurrent.ConcurrentHashMap<String, java.util.Optional<Particle>>()

        fun resolveParticle(raw: String): Particle? {
            val normalized = raw.trim().lowercase().removePrefix("minecraft:")
            return PARTICLE_CACHE.computeIfAbsent(normalized) { keyName ->
                val key = NamespacedKey.fromString(LEGACY_PARTICLES[keyName] ?: keyName)
                val resolved = key?.let { RegistryAccess.registryAccess().getRegistry(RegistryKey.PARTICLE_TYPE).get(it) }
                java.util.Optional.ofNullable(resolved)
            }.orElse(null)
        }
    }
}
