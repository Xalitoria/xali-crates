package net.xalitoria.crates

import org.bukkit.Location
import org.bukkit.entity.Entity
import org.bukkit.entity.Player
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin

/**
 * Creates one [CrateAnimationSession] per crate opening. Register through [CrateExtensionContext.registerAnimation]
 * or [XaliCratesApi.registerAnimation] and select in a crate via `opening.animation: "<namespace>:<name>"` or an
 * `animations/<id>.yml` preset with `type: EXTENSION`.
 */
fun interface CrateAnimationFactory {
    /** Creates the session for a single opening described by [context]. */
    fun create(context: AnimationContext): CrateAnimationSession
}

/**
 * Runtime context passed to a [CrateAnimationFactory] for one crate opening.
 *
 * Supports both world-space animations (Display entities, beams, bossbars, particles, mini-games) and optional
 * guarded inventory GUIs via [createGuardedInventory]. Call [complete] or [completeWithRolled] once the animation
 * finishes to hand control back to XaliCrates for rerolls, reward delivery, effects, and history logging.
 */
interface AnimationContext {
    /** XaliCrates plugin instance for Folia schedulers (`player.scheduler`, `Bukkit.getRegionScheduler()`, etc.). */
    val plugin: Plugin

    /** The player opening the crate. */
    val player: Player

    /** Identifier of the crate being opened. */
    val crateId: String

    /** Snapshot of the crate definition. */
    val crate: CrateInfo

    /** Animation identifier that triggered this session (`namespace:name` or preset animation id). */
    val animationId: String

    /** Unmodifiable key-value settings from `opening.animation-settings` merged with preset `settings`. */
    val settings: Map<String, String>

    /** Returns a defensive copy of the opening location (placed crate location, or player location). */
    fun getLocation(): Location

    /** Placed crate record if opened from a world crate, or null for virtual/in-hand/command opens. */
    val placedCrate: PlacedCrateInfo?

    /** True if this opening was triggered virtually (virtual crate/menu). */
    val isVirtual: Boolean

    /** Whether the crate allows skipping the animation early. */
    val isAllowSkip: Boolean

    /** Whether the crate auto-closes animation inventories on completion. */
    val isAutoClose: Boolean

    /** Base number of rewards configured for this crate (`opening.reward-count`). */
    val rewardCount: Int

    /** Configured inventory title template (`animations/<id>.yml` override or crate `opening.inventory-title`). */
    val inventoryTitle: String

    /** Rolls one eligible reward for [player], respecting win caps, luck multipliers, and behavior weight modifiers. */
    fun rollReward(): RewardInfo?

    /** Rolls one eligible reward for [player], excluding any reward ids in [excludeIds]. */
    fun rollReward(excludeIds: Collection<String>): RewardInfo?

    /** Rolls a full opening (base + guaranteed + bonus rewards) for [player]. */
    fun rollOpening(): List<RewardInfo>

    /** Returns all currently obtainable rewards for [player]. */
    fun getEligibleRewards(): List<RewardInfo>

    /** Builds a GUI-guarded display item for [rewardId] with player placeholders applied, or null if unknown. */
    fun getRewardItem(rewardId: String): ItemStack?

    /** Expands crate, player, and PlaceholderAPI placeholders in [text]. */
    fun formatText(text: String): String

    /**
     * Creates a XaliCrates-guarded inventory owned by this animation session so item theft, dragging, creative duping,
     * and swap-hand exploits are blocked automatically, and clicks/closes route to [CrateAnimationSession].
     */
    fun createGuardedInventory(size: Int, title: String): Inventory

    /** Stamps XaliCrates' GUI-item guard marker onto [item] and returns it. */
    fun markGuiItem(item: ItemStack): ItemStack

    /** Updates the open guarded animation inventory's title in-place without resetting the player's cursor. */
    fun updateInventoryTitle(title: String): Boolean

    /**
     * Marks a temporary world entity spawned by this animation (such as a Display entity or floating Item) so that
     * if the server crashes mid-animation, XaliCrates automatically sweeps it on chunk load.
     */
    fun tagTemporaryEntity(entity: Entity)

    /**
     * Finishes the animation and awards the rewards with [rewardIds]. Idempotent: calls after the first are ignored.
     * Safe to invoke from any Folia region thread (delivery runs on the player's region thread).
     * When rewards were picked via [rollOpening], XaliCrates does not append guaranteed or bonus rolls a second time.
     */
    fun complete(rewardIds: List<String>)

    /**
     * Finishes the animation by automatically rolling rewards if none were chosen. Idempotent.
     */
    fun completeWithRolled()

    /** Whether this animation session has already finished. */
    fun isFinished(): Boolean
}

/**
 * Lifecycle handler for one running custom animation created by a [CrateAnimationFactory].
 *
 * Subclass this rather than implementing an interface directly so future hooks remain binary-compatible.
 */
abstract class CrateAnimationSession {
    /** Starts the animation. Called on the player's region thread. */
    abstract fun start()

    /** Called when the player clicks [slot] in an inventory created with [AnimationContext.createGuardedInventory]. */
    open fun onInventoryClick(slot: Int) {}

    /**
     * Called when [player] closes an inventory created with [AnimationContext.createGuardedInventory].
     * Return `true` to use XaliCrates' default skip/reopen behavior, or `false` if this session handles close itself.
     */
    open fun onInventoryClose(player: Player): Boolean = true

    /**
     * Called when the animation ends (normally via [AnimationContext.complete], or abruptly due to skip, disconnect,
     * death, `/xalicrates reload`, or server shutdown). Clean up any scheduled tasks, bossbars, or spawned world
     * entities here.
     *
     * @param immediate true when forcibly terminated early (skip, quit, death, reload, shutdown)
     * @param deferred true when reward delivery must be queued pending (player offline/dead or server shutting down)
     */
    open fun onFinish(immediate: Boolean, deferred: Boolean) {}

    /**
     * When true, non-static (`DYNAMIC` / `LUCKY_CHEST`) placed crate blocks stay in the world until this animation
     * completes (like `open-chest`) instead of being cleared immediately on start.
     */
    open fun keepsPlacedBlockUntilComplete(): Boolean = false
}
