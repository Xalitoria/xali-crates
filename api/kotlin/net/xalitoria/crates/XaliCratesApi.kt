package net.xalitoria.crates

import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.util.UUID
import java.util.concurrent.CompletableFuture

/**
 * The public API of XaliCrates, registered in Bukkit's services manager.
 * Uses JDK and Bukkit types only so plugins carrying their own Kotlin runtime can call it safely.
 */
interface XaliCratesApi {
    /** All loaded crate identifiers. */
    fun getCrateIds(): Set<String>

    /** Returns the [CrateInfo] for [crateId], or null if no crate with that id is loaded. */
    fun getCrate(crateId: String): CrateInfo?

    /** All currently placed crates across loaded worlds. */
    fun getPlacedCrates(): List<PlacedCrateInfo>

    /** Returns the placed crate at [location], or null if none is there. */
    fun getPlacedCrateAt(location: Location): PlacedCrateInfo?

    /** Reads how many virtual keys [player] holds for [crateId]. */
    fun getVirtualKeys(player: UUID, crateId: String): CompletableFuture<Int>

    /** Gives [amount] virtual keys for [crateId] to [player]; completes with the new balance. */
    fun giveVirtualKeys(player: UUID, crateId: String, amount: Int): CompletableFuture<Int>

    /** Takes up to [amount] virtual keys for [crateId] from [player]; completes with how many were taken. */
    fun takeVirtualKeys(player: UUID, crateId: String, amount: Int): CompletableFuture<Int>

    /** Reads how many virtual crates [player] holds for [crateId]. */
    fun getVirtualCrates(player: UUID, crateId: String): CompletableFuture<Int>

    /** Gives [amount] virtual crates for [crateId] to [player]; completes with the new balance. */
    fun giveVirtualCrates(player: UUID, crateId: String, amount: Int): CompletableFuture<Int>

    /** Takes up to [amount] virtual crates for [crateId] from [player]; completes with how many were taken. */
    fun takeVirtualCrates(player: UUID, crateId: String, amount: Int): CompletableFuture<Int>

    /**
     * Builds an item that looks like the key of [crateId], or null if the crate does not exist. It carries no serial and
     * opens nothing: to hand out keys use [givePhysicalKeys], which records each one.
     */
    fun createKeyItem(crateId: String, amount: Int): ItemStack?

    /** Builds a physical crate [ItemStack] for [crateId], or null if the crate does not exist. */
    fun createCrateItem(crateId: String, amount: Int): ItemStack?

    /**
     * Gives [amount] physical keys to [player], each with its own serial (those that do not fit become virtual keys, or
     * follow the config). Returns at once; false when the crate does not exist or [amount] is not positive.
     */
    fun givePhysicalKeys(player: Player, crateId: String, amount: Int): Boolean

    /** Gives [amount] physical crates to [player]. */
    fun givePhysicalCrates(player: Player, crateId: String, amount: Int): Boolean

    /** Opens [crateId] for [player]. When [force] is true, bypasses key, cost, cooldown and permission checks. */
    fun openCrate(player: Player, crateId: String, force: Boolean, skipAnimation: Boolean): Boolean

    /** Opens the XaliMenu reward preview menu for [crateId] for [player]. */
    fun openPreview(player: Player, crateId: String): Boolean

    /** Reloads configuration, crates and animations; returns the number of loaded crates. */
    fun reload(): Int

    /** Whether [playerId] currently has an active crate opening animation or reroll session. */
    fun isInAnimation(playerId: UUID): Boolean

    /**
     * Registers a custom animation named `<owner-lowercase>:<name>` (or `namespace:name` if [name] already includes a
     * namespace). Automatically unregistered when [owner] disables.
     */
    fun registerAnimation(owner: Plugin, name: String, factory: CrateAnimationFactory)

    /** Registers a custom open/pre-open effect owned by [owner]. Automatically unregistered when [owner] disables. */
    fun registerEffect(owner: Plugin, name: String, effect: CrateEffect)

    /** Registers a custom ambient effect owned by [owner]. Automatically unregistered when [owner] disables. */
    fun registerAmbientEffect(owner: Plugin, name: String, effect: AmbientCrateEffect)

    /** Registers a custom crate behavior owned by [owner]. Automatically unregistered when [owner] disables. */
    fun registerBehavior(owner: Plugin, name: String, behavior: CrateBehavior)

    /** Unregisters every animation, effect, ambient effect, and behavior previously registered by [owner]. */
    fun unregisterAll(owner: Plugin)

    /** All currently registered custom animation ids (`namespace:name`). */
    fun getRegisteredAnimations(): Set<String>

    /** All currently registered custom open/pre-open effect ids (`namespace:name`). */
    fun getRegisteredEffects(): Set<String>

    /** All currently registered custom ambient effect ids (`namespace:name`). */
    fun getRegisteredAmbientEffects(): Set<String>

    /** All currently registered custom crate behavior ids (`namespace:name`). */
    fun getRegisteredBehaviors(): Set<String>

    companion object {
        /** Returns the registered [XaliCratesApi] service, or null if XaliCrates is not enabled. */
        @JvmStatic
        fun find(): XaliCratesApi? = Bukkit.getServicesManager().load(XaliCratesApi::class.java)

        /** Returns the registered [XaliCratesApi] service, throwing if XaliCrates is not enabled. */
        @JvmStatic
        fun get(): XaliCratesApi = find()
            ?: error("XaliCrates is not enabled; add it as a dependency of your plugin")
    }
}
