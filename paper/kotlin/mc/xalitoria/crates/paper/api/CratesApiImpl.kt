package mc.xalitoria.crates.paper.api

import kotlinx.coroutines.launch
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository
import mc.xalitoria.crates.paper.extension.ExtensionRegistry
import net.xalitoria.crates.AmbientCrateEffect
import net.xalitoria.crates.CrateAnimationFactory
import net.xalitoria.crates.CrateBehavior
import net.xalitoria.crates.CrateEffect
import net.xalitoria.crates.CrateInfo
import net.xalitoria.crates.PlacedCrateInfo
import net.xalitoria.crates.XaliCratesApi
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** Implementation of [XaliCratesApi] registered in Bukkit's services manager. */
class CratesApiImpl(private val plugin: XaliCrates) : XaliCratesApi {
    override fun getCrateIds(): Set<String> = plugin.crates.keys.toSet()

    override fun getCrate(crateId: String): CrateInfo? {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return null
        return ApiSnapshots.crateInfo(plugin, id, crate)
    }

    override fun getPlacedCrates(): List<PlacedCrateInfo> = plugin.placed.all().map { ApiSnapshots.placedInfo(it) }

    override fun getPlacedCrateAt(location: Location): PlacedCrateInfo? {
        val rec = plugin.placed.at(location) ?: return null
        return ApiSnapshots.placedInfo(rec, location)
    }

    override fun getVirtualKeys(player: UUID, crateId: String): CompletableFuture<Int> = future {
        VirtualBalanceRepository.get(player, crateId.lowercase()).keys
    }

    override fun giveVirtualKeys(player: UUID, crateId: String, amount: Int): CompletableFuture<Int> = future {
        plugin.keys.giveVirtualKeys(player, crateId.lowercase(), amount)
    }

    override fun takeVirtualKeys(player: UUID, crateId: String, amount: Int): CompletableFuture<Int> = future {
        plugin.keys.takeVirtualKeys(player, crateId.lowercase(), amount)
    }

    override fun getVirtualCrates(player: UUID, crateId: String): CompletableFuture<Int> = future {
        VirtualBalanceRepository.get(player, crateId.lowercase()).crates
    }

    override fun giveVirtualCrates(player: UUID, crateId: String, amount: Int): CompletableFuture<Int> = future {
        plugin.keys.giveVirtualCrates(player, crateId.lowercase(), amount)
    }

    override fun takeVirtualCrates(player: UUID, crateId: String, amount: Int): CompletableFuture<Int> = future {
        plugin.keys.takeVirtualCrates(player, crateId.lowercase(), amount)
    }

    override fun createKeyItem(crateId: String, amount: Int): ItemStack? = plugin.items.buildKeyItem(crateId, amount)

    override fun createCrateItem(crateId: String, amount: Int): ItemStack? = plugin.items.buildCrateItem(crateId, amount)

    override fun givePhysicalKeys(player: Player, crateId: String, amount: Int): Boolean =
        plugin.keys.givePhysicalKeys(player, crateId, amount)

    override fun givePhysicalCrates(player: Player, crateId: String, amount: Int): Boolean =
        plugin.keys.givePhysicalCrates(player, crateId, amount)

    override fun openCrate(player: Player, crateId: String, force: Boolean, skipAnimation: Boolean): Boolean =
        plugin.openService.open(player, crateId, placed = null, force = force, skipAnimation = skipAnimation, virtual = !force)

    override fun openPreview(player: Player, crateId: String): Boolean = plugin.menuHook.openPreview(player, crateId)

    override fun reload(): Int = plugin.reload().first

    override fun isInAnimation(playerId: UUID): Boolean = plugin.animations.isInAnimation(playerId)

    override fun registerAnimation(owner: Plugin, name: String, factory: CrateAnimationFactory) {
        val qualified = ExtensionRegistry.qualifyForPlugin(owner.name, name)
        plugin.extensionRegistry.addAnimation(owner, qualified, factory)
    }

    override fun registerEffect(owner: Plugin, name: String, effect: CrateEffect) {
        val qualified = ExtensionRegistry.qualifyForPlugin(owner.name, name)
        plugin.extensionRegistry.addEffect(owner, qualified, effect)
    }

    override fun registerAmbientEffect(owner: Plugin, name: String, effect: AmbientCrateEffect) {
        val qualified = ExtensionRegistry.qualifyForPlugin(owner.name, name)
        plugin.extensionRegistry.addAmbientEffect(owner, qualified, effect)
    }

    override fun registerBehavior(owner: Plugin, name: String, behavior: CrateBehavior) {
        val qualified = ExtensionRegistry.qualifyForPlugin(owner.name, name)
        plugin.extensionRegistry.addBehavior(owner, qualified, behavior)
    }

    override fun unregisterAll(owner: Plugin) {
        plugin.extensionRegistry.removeAll(owner)
    }

    override fun getRegisteredAnimations(): Set<String> = Collections.unmodifiableSet(plugin.extensionRegistry.animationIds)

    override fun getRegisteredEffects(): Set<String> = Collections.unmodifiableSet(plugin.extensionRegistry.effectIds)

    override fun getRegisteredAmbientEffects(): Set<String> = Collections.unmodifiableSet(plugin.extensionRegistry.ambientEffectIds)

    override fun getRegisteredBehaviors(): Set<String> = Collections.unmodifiableSet(plugin.extensionRegistry.behaviorIds)

    private fun <T> future(block: suspend () -> T): CompletableFuture<T> {
        val result = CompletableFuture<T>()
        plugin.scope.launch {
            try {
                result.complete(block())
            } catch (e: Throwable) {
                result.completeExceptionally(e)
            }
        }
        return result
    }
}
