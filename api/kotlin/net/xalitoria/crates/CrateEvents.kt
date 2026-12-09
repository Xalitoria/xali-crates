package net.xalitoria.crates

import org.bukkit.Location
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.Cancellable
import org.bukkit.event.Event
import org.bukkit.event.HandlerList
import java.util.Collections
import java.util.UUID

/**
 * Fired before a player opens a crate. Cancelling prevents the key/cost from being consumed and cancels the opening.
 * Listeners may override [animation], [skipAnimation], [silent], or set [cancelMessage] when cancelling.
 */
class CratePreOpenEvent(
    val player: Player,
    val crateId: String,
    location: Location,
    val placedCrate: PlacedCrateInfo?,
    val virtual: Boolean,
    val force: Boolean,
    val batch: Boolean,
    var skipAnimation: Boolean,
    var animation: String,
    var silent: Boolean,
) : Event(), Cancellable {
    private val openLocation: Location = location.clone()
    private var cancelled = false

    /** Optional message sent to [player] if this event is cancelled. */
    var cancelMessage: String? = null

    constructor(
        player: Player,
        crateId: String,
        virtual: Boolean,
        skipAnimation: Boolean,
    ) : this(player, crateId, player.location, null, virtual, false, false, skipAnimation, "", false)

    /** Returns a defensive copy of the opening location (placed crate location, or player location). */
    fun getLocation(): Location = openLocation.clone()

    override fun isCancelled(): Boolean = cancelled
    override fun setCancelled(cancel: Boolean) { cancelled = cancel }
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/**
 * Fired after payment/cooldown are confirmed and right before the opening animation starts.
 * Listeners may change [animationId] (for example to an extension animation `namespace:name`) or set
 * [skipAnimation] to `true` to skip straight to reward resolution.
 */
class CrateAnimationStartEvent(
    val player: Player,
    val crateId: String,
    var animationId: String,
    location: Location,
    val placedCrate: PlacedCrateInfo?,
    val virtual: Boolean,
    var skipAnimation: Boolean,
) : Event() {
    private val openLocation: Location = location.clone()

    /** Returns a defensive copy of the opening location. */
    fun getLocation(): Location = openLocation.clone()

    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/**
 * Fired after rewards are rolled for an opening (including batch opens and rerolls), before the Reroll GUI or
 * reward delivery runs. Listeners may inspect [initialRewards] and mutate [getRewardIds] or call [setRewardIds]
 * to add, remove, or replace winning reward ids within [crateId].
 */
class CrateRewardRollEvent(
    val player: Player,
    val crateId: String,
    location: Location,
    val placedCrate: PlacedCrateInfo?,
    val virtual: Boolean,
    val batch: Boolean,
    val reroll: Boolean,
    initialRewards: List<RewardInfo>,
) : Event() {
    private val openLocation: Location = location.clone()

    /** Immutable snapshot of the rewards originally rolled before listener modifications. */
    val initialRewards: List<RewardInfo> = Collections.unmodifiableList(ArrayList(initialRewards))

    private val rewardIds: MutableList<String> = ArrayList<String>(initialRewards.size).apply {
        for (reward in initialRewards) add(reward.id)
    }

    /** Returns a defensive copy of the opening location. */
    fun getLocation(): Location = openLocation.clone()

    /** Mutable list of reward ids that will proceed to reroll/delivery. */
    fun getRewardIds(): MutableList<String> = rewardIds

    /** Replaces the list of reward ids that will proceed to reroll/delivery. */
    fun setRewardIds(ids: List<String>) {
        rewardIds.clear()
        rewardIds.addAll(ids)
    }

    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/**
 * Fired when [player] clicks Reroll in the post-roll Claim/Reroll GUI, before economy withdrawal and rolling again.
 * Listeners may adjust [cost] (e.g. set to `0.0` for a free reroll) or cancel the reroll.
 */
class CrateRerollEvent(
    val player: Player,
    val crateId: String,
    val attempt: Int,
    val maxRerolls: Int,
    var cost: Double,
    val currency: String?,
    currentRewards: List<RewardInfo>,
) : Event(), Cancellable {
    private var cancelled = false

    /** Immutable snapshot of the rewards currently held before this reroll. */
    val currentRewards: List<RewardInfo> = Collections.unmodifiableList(ArrayList(currentRewards))

    override fun isCancelled(): Boolean = cancelled
    override fun setCancelled(cancel: Boolean) { cancelled = cancel }
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/**
 * Fired immediately before an individual reward is delivered to [player] (after permission fallback resolution).
 * Cancelling prevents XaliCrates' default item/command/redeem delivery for this reward so an extension or plugin
 * can grant it directly. Listeners can also selectively set [suppressItems] or [suppressCommands].
 */
class CrateRewardDeliverEvent(
    val player: Player,
    val crateId: String,
    val reward: RewardInfo,
    val wasFallback: Boolean,
    val linked: Boolean,
) : Event(), Cancellable {
    private var cancelled = false

    /** When true, skips giving physical items (display item & extra items) while still running commands. */
    var suppressItems: Boolean = false

    /** When true, skips running console and player commands while still giving items. */
    var suppressCommands: Boolean = false

    override fun isCancelled(): Boolean = cancelled
    override fun setCancelled(cancel: Boolean) { cancelled = cancel }
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/**
 * Fired right before crate opening or pre-open effects (actions, sounds, particles, fireworks, and extension effects)
 * are played. Cancelling suppresses all effects for this trigger; setting [silent] suppresses server-wide broadcasts.
 */
class CrateEffectsPlayEvent(
    val player: Player,
    val crateId: String,
    location: Location,
    val placedCrate: PlacedCrateInfo?,
    rewards: List<RewardInfo>,
    val rarity: String,
    var silent: Boolean,
    val preOpen: Boolean,
) : Event(), Cancellable {
    private val effectLocation: Location = location.clone()
    private var cancelled = false

    /** Immutable snapshot of won rewards (empty when [preOpen] is true). */
    val rewards: List<RewardInfo> = Collections.unmodifiableList(ArrayList(rewards))

    /** Returns a defensive copy of the effect location. */
    fun getLocation(): Location = effectLocation.clone()

    override fun isCancelled(): Boolean = cancelled
    override fun setCancelled(cancel: Boolean) { cancelled = cancel }
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Fired after rewards have been selected and granted (or queued pending) to [player] for opening [crateId]. */
class CrateOpenEvent(
    val player: Player,
    val crateId: String,
    rewards: List<RewardInfo>,
    val openedCount: Int,
    val virtual: Boolean,
    location: Location,
    val placedCrate: PlacedCrateInfo?,
    val silent: Boolean,
    val deferred: Boolean,
) : Event() {
    private val openLocation: Location = location.clone()
    val rewards: List<RewardInfo> = Collections.unmodifiableList(ArrayList(rewards))

    constructor(
        player: Player,
        crateId: String,
        rewards: List<RewardInfo>,
        openedCount: Int,
        virtual: Boolean,
    ) : this(player, crateId, rewards, openedCount, virtual, player.location, null, false, false)

    /** Returns a defensive copy of the opening location. */
    fun getLocation(): Location = openLocation.clone()

    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Fired when keys are given to a player (physical or virtual). */
class KeyGiveEvent(
    val playerUuid: UUID,
    val crateId: String,
    val amount: Int,
    val virtual: Boolean,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Fired when keys are taken from a player (physical or virtual). */
class KeyTakeEvent(
    val playerUuid: UUID,
    val crateId: String,
    val amount: Int,
    val virtual: Boolean,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/**
 * Fired before a player consumes one or more keys to open [crateId]. Cancelling prevents consumption.
 * [keyCrateId] identifies the actual key type spent (which may differ from [crateId] for shared/accepted keys).
 */
class KeyUseEvent(
    val player: Player,
    val crateId: String,
    val keyCrateId: String,
    val amount: Int,
    val virtual: Boolean,
) : Event(), Cancellable {
    private var cancelled = false

    constructor(
        player: Player,
        crateId: String,
        virtual: Boolean,
    ) : this(player, crateId, crateId, 1, virtual)

    override fun isCancelled(): Boolean = cancelled
    override fun setCancelled(cancel: Boolean) { cancelled = cancel }
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Fired before a crate is placed in a world. Cancelling prevents placement. */
class CratePlaceEvent(
    val player: Player?,
    val crateId: String,
    location: Location,
    var expiresAt: Long,
) : Event(), Cancellable {
    private val placeLocation: Location = location.clone()
    private var cancelled = false

    /** Returns a defensive copy of the target placement location. */
    fun getLocation(): Location = placeLocation.clone()

    override fun isCancelled(): Boolean = cancelled
    override fun setCancelled(cancel: Boolean) { cancelled = cancel }
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Fired after a placed crate has been removed from a world. */
class CrateRemoveEvent(
    val player: Player?,
    val placedCrate: PlacedCrateInfo,
    val reason: CrateRemoveReason,
) : Event() {
    val crateId: String get() = placedCrate.crateId

    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Fired before a crate reward preview menu is opened for [player]. Cancelling stops the preview from opening. */
class CratePreviewOpenEvent(
    val player: Player,
    val crateId: String,
    val placedCrate: PlacedCrateInfo?,
) : Event(), Cancellable {
    private var cancelled = false

    override fun isCancelled(): Boolean = cancelled
    override fun setCancelled(cancel: Boolean) { cancelled = cancel }
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Fired when a lucky chest is about to spawn from breaking a block. Cancelling prevents it from spawning. */
class LuckyChestSpawnEvent(
    val player: Player,
    val crateId: String,
    val block: Block,
    private val spawnLocation: Location,
) : Event(), Cancellable {
    private var cancelled = false

    /** Returns a defensive copy of the location where the lucky chest will spawn. */
    fun getLocation(): Location = spawnLocation.clone()
    override fun isCancelled(): Boolean = cancelled
    override fun setCancelled(cancel: Boolean) { cancelled = cancel }
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}

/** Fired after XaliCrates finishes reloading crates, animations, and extensions. */
class CrateReloadEvent(
    val crateCount: Int,
    val animationCount: Int,
    val extensionCount: Int,
) : Event() {
    override fun getHandlers(): HandlerList = HANDLERS

    companion object {
        private val HANDLERS = HandlerList()
        @JvmStatic fun getHandlerList(): HandlerList = HANDLERS
    }
}
