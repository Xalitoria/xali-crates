package net.xalitoria.crates

import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin

/**
 * A custom effect executed when a crate opens (or pre-opens), configured under `effects.custom` or
 * `tiers.<rarity>.custom`. Register via [CrateExtensionContext.registerEffect] or [XaliCratesApi.registerEffect].
 */
fun interface CrateEffect {
    /** Plays this effect. Called on the player's region thread; use `context.getLocation()` with Folia region schedulers for world edits. */
    fun play(context: EffectContext)
}

/** Context passed to [CrateEffect.play]. */
interface EffectContext {
    /** XaliCrates plugin instance for Folia schedulers. */
    val plugin: Plugin

    /** The player who opened the crate. */
    val player: Player

    /** Identifier of the opened crate. */
    val crateId: String

    /** Snapshot of the crate definition. */
    val crate: CrateInfo

    /** Returns a defensive copy of the effect origin location (placed crate location, or player location). */
    fun getLocation(): Location

    /** Placed crate record if opened from a world crate, or null. */
    val placedCrate: PlacedCrateInfo?

    /** Unmodifiable snapshot of won rewards (empty during pre-open). */
    val rewards: List<RewardInfo>

    /** Resolved primary rarity tier id (`default` if none). */
    val rarity: String

    /** True when public/server-wide effects should be suppressed (e.g. silent test opens). */
    val isSilent: Boolean

    /** True when triggered in the pre-open phase before animation starts. */
    val isPreOpen: Boolean

    /** Unmodifiable key-value settings configured on this custom effect entry. */
    val settings: Map<String, String>

    /** Expands crate, reward, player, and PlaceholderAPI placeholders in [text]. */
    fun formatText(text: String): String
}

/**
 * A custom ambient effect ticked continuously around placed crates, configured under `ambient.custom`.
 * Register via [CrateExtensionContext.registerAmbientEffect] or [XaliCratesApi.registerAmbientEffect].
 */
fun interface AmbientCrateEffect {
    /**
     * Runs one ambient tick for a placed crate. Always called on the crate's Folia region thread while its chunk
     * is loaded and players are within [AmbientEffectContext.viewDistance].
     */
    fun tick(context: AmbientEffectContext)
}

/** Context passed to [AmbientCrateEffect.tick]. */
interface AmbientEffectContext {
    /** XaliCrates plugin instance for Folia schedulers. */
    val plugin: Plugin

    /** Identifier of the placed crate. */
    val crateId: String

    /** Snapshot of the crate definition. */
    val crate: CrateInfo

    /** Snapshot of the placed crate instance. */
    val placedCrate: PlacedCrateInfo

    /** Returns a defensive copy of the placed crate block location. */
    fun getLocation(): Location

    /** Monotonically increasing ambient tick counter. */
    val step: Long

    /** Configured particle/ambient view distance in blocks. */
    val viewDistance: Double

    /** Unmodifiable key-value settings configured on this ambient effect entry. */
    val settings: Map<String, String>
}
