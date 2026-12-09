package net.xalitoria.crates

import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.plugin.Plugin
import java.util.UUID

/** Outcome returned by [CrateBehavior.checkOpen]. */
class BehaviorResult(
    val allowed: Boolean,
    val denyMessage: String?,
) {
    companion object {
        private val ALLOW = BehaviorResult(true, null)
        private val DENY = BehaviorResult(false, null)

        /** Permits the crate opening to proceed. */
        @JvmStatic
        fun allow(): BehaviorResult = ALLOW

        /** Denies the crate opening silently (the behavior may send its own feedback). */
        @JvmStatic
        fun deny(): BehaviorResult = DENY

        /** Denies the crate opening and sends [message] (with colors/MiniMessage) to the player. */
        @JvmStatic
        fun deny(message: String): BehaviorResult = BehaviorResult(false, message)
    }
}

/** Context for [CrateBehavior.checkOpen] and [CrateBehavior.onPreOpen]. */
interface BehaviorOpenContext {
    val plugin: Plugin
    val player: Player
    val crateId: String
    val crate: CrateInfo
    fun getLocation(): Location
    val placedCrate: PlacedCrateInfo?
    val isVirtual: Boolean
    val isForce: Boolean
    val isBatch: Boolean
    val settings: Map<String, String>
    fun formatText(text: String): String
}

/** Context for [CrateBehavior.onInteract] when a player clicks a placed crate. */
interface BehaviorInteractContext {
    val plugin: Plugin
    val player: Player
    val crateId: String
    val crate: CrateInfo
    val placedCrate: PlacedCrateInfo
    fun getLocation(): Location
    val isRightClick: Boolean
    val isSneaking: Boolean
    val settings: Map<String, String>
    fun formatText(text: String): String
}

/**
 * Lightweight context for [CrateBehavior.modifyWeight]. Runs during reward rolling and odds calculation, so it
 * avoids building ItemStacks and must stay cheap and side-effect free.
 */
interface BehaviorRollContext {
    /** Online player, or null when computing offline/generic probabilities. */
    val player: Player?
    /** Player UUID if known, or null. */
    val playerId: UUID?
    val crateId: String
    val rewardId: String
    val rarity: String
    val baseWeight: Double
    /** Weight after permission luck multipliers and earlier behaviors. */
    val currentWeight: Double
    val playerWins: Int
    val globalWins: Int
    val settings: Map<String, String>
}

/** Context for [CrateBehavior.onRewardDeliver]. */
interface BehaviorDeliveryContext {
    val plugin: Plugin
    val player: Player
    val crateId: String
    val crate: CrateInfo
    val reward: RewardInfo
    val wasFallback: Boolean
    val isLinked: Boolean
    val settings: Map<String, String>
    fun formatText(text: String): String
}

/** Context for [CrateBehavior.onOpenComplete]. */
interface BehaviorCompleteContext {
    val plugin: Plugin
    val player: Player
    val crateId: String
    val crate: CrateInfo
    fun getLocation(): Location
    val placedCrate: PlacedCrateInfo?
    val rewards: List<RewardInfo>
    val openedCount: Int
    val isVirtual: Boolean
    val isSilent: Boolean
    val isDeferred: Boolean
    val settings: Map<String, String>
}

/** Context for [CrateBehavior.onPlace]. */
interface BehaviorPlaceContext {
    val plugin: Plugin
    val player: Player?
    val crateId: String
    val placedCrate: PlacedCrateInfo
    fun getLocation(): Location
    val settings: Map<String, String>
}

/** Context for [CrateBehavior.onRemove]. */
interface BehaviorRemoveContext {
    val plugin: Plugin
    val player: Player?
    val crateId: String
    val placedCrate: PlacedCrateInfo
    val reason: CrateRemoveReason
    val settings: Map<String, String>
}

/**
 * Extensible crate behavior attached to a crate via `behaviors:` in `crates/<id>.yml`.
 *
 * Register through [CrateExtensionContext.registerBehavior] or [XaliCratesApi.registerBehavior]. Override only the
 * hooks you need: custom open requirements, custom world click handling, dynamic pity/weight rules, custom reward
 * delivery, post-open hooks, and placed-crate lifecycle callbacks.
 */
abstract class CrateBehavior {
    /**
     * Checks whether [BehaviorOpenContext.player] may open the crate. Runs before payment/confirmation checks (and
     * during `canOpenNow` checks). Return [BehaviorResult.deny] to block opening.
     */
    open fun checkOpen(context: BehaviorOpenContext): BehaviorResult = BehaviorResult.allow()

    /**
     * Called when a player right-clicks or left-clicks a placed instance of this crate.
     * Return `true` to handle the interaction completely (suppressing XaliCrates' default open/preview).
     */
    open fun onInteract(context: BehaviorInteractContext): Boolean = false

    /**
     * Dynamically adjusts a reward's effective weight during rolling and probability calculation (for example,
     * pity counters, streaks, RPG classes, or world conditions). Return a non-negative finite number (`0.0` excludes
     * the reward). Must be cheap and thread-safe.
     */
    open fun modifyWeight(context: BehaviorRollContext): Double = context.currentWeight

    /** Called once payment and confirmation succeed, right before the opening begins. */
    open fun onPreOpen(context: BehaviorOpenContext) {}

    /**
     * Called immediately before delivering each individual reward. Return `true` to take over delivery completely
     * (skipping XaliCrates' default items/commands/redeem delivery for this reward), or `false` to run alongside it.
     */
    open fun onRewardDeliver(context: BehaviorDeliveryContext): Boolean = false

    /** Called after rewards have been delivered (or queued pending) and the opening finishes. */
    open fun onOpenComplete(context: BehaviorCompleteContext) {}

    /** Called after a placed instance of this crate is placed in a world. */
    open fun onPlace(context: BehaviorPlaceContext) {}

    /** Called after a placed instance of this crate is removed from a world. */
    open fun onRemove(context: BehaviorRemoveContext) {}
}
