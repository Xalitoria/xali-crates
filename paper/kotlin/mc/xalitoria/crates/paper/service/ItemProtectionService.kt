package mc.xalitoria.crates.paper.service

import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.bukkit.runTaskLater
import com.xalitoria.util.message.send
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.db.repository.PhysicalKeyRepository
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.ItemProtectionConfig
import mc.xalitoria.crates.paper.gui.GuiGuard
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.World
import org.bukkit.entity.Entity
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.entity.EntityCombustEvent
import org.bukkit.event.entity.EntityDamageEvent
import org.bukkit.event.entity.EntityRemoveEvent
import org.bukkit.event.entity.ItemDespawnEvent
import org.bukkit.event.entity.ItemSpawnEvent
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.util.Vector
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps physical crate keys and physical crate items lying on the ground from being lost to lava, fire, explosions,
 * cactus, lightning, mob pickup, despawning, or the void — including keys and crates carried inside shulker boxes and
 * bundles.
 *
 * Folia-safe: every entity mutation and void-check ticker runs on that item's own entity scheduler, chunk scans hop to
 * each chunk's region thread, death-drop attribution is stored per player in a concurrent map, and void teleports use
 * `teleportAsync`.
 */
class ItemProtectionService(private val plugin: XaliCrates) {
    private data class RescueBucket(val recipient: UUID, val crateId: String, val kind: ProtectedItemKind)

    val protectedMarkerKey = NamespacedKey(plugin, "protected_item")

    private val tracked = ConcurrentHashMap<UUID, Item>()
    private val voidTasks = ConcurrentHashMap<UUID, ScheduledTask>()
    private val teleportInFlight = ConcurrentHashMap.newKeySet<UUID>()
    private val recentDeaths = ConcurrentHashMap<UUID, RecentDeath>()
    private val rescuedEntities = ConcurrentHashMap<UUID, Long>()
    private val rescuedSerials = ConcurrentHashMap<UUID, Long>()

    /** Effective protection for physical keys of [crateId] (`key.protection` over global `keys.protection`). */
    fun effectiveKeyProtection(crateId: String): ItemProtectionConfig =
        effectiveKeyProtection(plugin.crates[crateId.lowercase()])

    /** Effective protection for physical keys of [crate] (`key.protection` over global `keys.protection`). */
    fun effectiveKeyProtection(crate: CrateConfig?): ItemProtectionConfig {
        val defaults = plugin.config.data.keys.protection
        return crate?.key?.protection?.resolve(defaults) ?: defaults
    }

    /** Effective protection for physical crate items of [crateId] (`crate-protection` over global `crates.protection`). */
    fun effectiveCrateProtection(crateId: String): ItemProtectionConfig =
        effectiveCrateProtection(plugin.crates[crateId.lowercase()])

    /** Effective protection for physical crate items of [crate] (`crate-protection` over global `crates.protection`). */
    fun effectiveCrateProtection(crate: CrateConfig?): ItemProtectionConfig {
        val defaults = plugin.config.data.crates.protection
        return crate?.crateProtection?.resolve(defaults) ?: defaults
    }

    /** Scans already-loaded chunks on startup so items dropped before enable are protected. */
    fun start() {
        scanLoadedChunks()
    }

    /** Re-applies protection flags after a reload or crate edit, turning flags both on and off as configured. */
    fun refreshAll() {
        val snapshot = tracked.values.toList()
        for (item in snapshot) {
            runCatching {
                item.runTask(plugin) {
                    if (item.isValid) applyProtection(item) else untrack(item.uniqueId)
                }
            }
        }
        scanLoadedChunks()
    }

    fun shutdown() {
        for (task in voidTasks.values) runCatching { task.cancel() }
        voidTasks.clear()
        tracked.clear()
        teleportInFlight.clear()
        recentDeaths.clear()
        rescuedEntities.clear()
        rescuedSerials.clear()
    }

    /** Records a player's death location so thrower-less death drops spawned immediately after can be attributed to them. */
    fun recordDeath(player: Player) {
        val loc = player.location
        val world = loc.world ?: return
        val now = System.currentTimeMillis()
        recentDeaths.values.removeIf { now - it.atMs > ItemProtectionRules.DEATH_ATTRIBUTION_MS }
        val entry = RecentDeath(player.uniqueId, world.name, loc.x, loc.y, loc.z, now)
        recentDeaths[player.uniqueId] = entry
        player.runTaskLater(plugin, 1L) {
            recentDeaths.remove(player.uniqueId, entry)
        }
    }

    /** Applies protection to a newly spawned ground item, attributing death drops and immediately rescuing void spawns. */
    fun onItemSpawn(event: ItemSpawnEvent) {
        val item = event.entity
        if (plugin.animations.isRollItem(item)) return
        val entries = inspect(item.itemStack)
        val protection = applyProtection(item, entries)
        if (!protection.anyEnabled) return

        if (item.thrower == null && recentDeaths.isNotEmpty()) {
            val loc = event.location
            val world = loc.world
            if (world != null) {
                val matched = ItemProtectionRules.matchRecentDeath(
                    recentDeaths.values,
                    world.name,
                    loc.x,
                    loc.y,
                    loc.z,
                    System.currentTimeMillis(),
                )
                if (matched != null) item.thrower = matched
            }
        }

        // A player who died in the void drops below the world, where the item would be deleted before a tick runs.
        if (protection.voidRescue && event.location.y < item.world.minHeight) {
            event.isCancelled = true
            untrack(item.uniqueId)
            val landing = findLanding(item.world, event.location)
            if (landing == null) {
                rescueToVirtual(item, event.location, entries)
                return
            }
            val thrower = item.thrower
            val stack = item.itemStack.clone()
            item.world.dropItem(landing, stack) { dropped ->
                dropped.thrower = thrower
                dropped.velocity = Vector()
            }
        }
    }

    /** Protects items loaded with a chunk (including items saved before protection was turned on or off). */
    fun onEntitiesLoaded(entities: Iterable<Entity>) {
        for (entity in entities) {
            if (entity is Item) applyProtection(entity)
        }
    }

    /** Array overload for `Chunk.entities` without extra copying. */
    fun onEntitiesLoaded(entities: Array<Entity>) {
        for (entity in entities) {
            if (entity is Item) applyProtection(entity)
        }
    }

    /** Cleans up tracking on removal and rescues items removed via `OUT_OF_WORLD` that the periodic check missed. */
    fun onEntityRemove(event: EntityRemoveEvent) {
        val item = event.entity as? Item ?: return
        untrack(item.uniqueId)
        if (event.cause != EntityRemoveEvent.Cause.OUT_OF_WORLD || plugin.animations.isRollItem(item)) return
        val entries = inspect(item.itemStack)
        if (ItemProtectionRules.effectiveProtection(entries).voidRescue) {
            rescueToVirtual(item, item.location, entries)
        }
    }

    /** Cancels non-void, non-`/kill` damage on invulnerable dropped keys and crates (and containers holding them). */
    fun onEntityDamage(event: EntityDamageEvent) {
        val item = event.entity as? Item ?: return
        if (plugin.animations.isRollItem(item)) return
        val protection = ItemProtectionRules.effectiveProtection(inspect(item.itemStack))
        val cause = event.cause
        if (ItemProtectionRules.shouldCancelDamage(
                protection = protection,
                isVoid = cause == EntityDamageEvent.DamageCause.VOID,
                isKill = cause == EntityDamageEvent.DamageCause.KILL,
            )
        ) {
            event.isCancelled = true
        }
    }

    /** Prevents flames from igniting invulnerable dropped keys and crates sitting in fire or lava. */
    fun onEntityCombust(event: EntityCombustEvent) {
        val item = event.entity as? Item ?: return
        if (plugin.animations.isRollItem(item)) return
        if (ItemProtectionRules.effectiveProtection(inspect(item.itemStack)).invulnerable) {
            event.isCancelled = true
        }
    }

    /** Prevents despawning of dropped keys and crates when `no-despawn` is enabled. */
    fun onItemDespawn(event: ItemDespawnEvent) {
        val item = event.entity
        if (plugin.animations.isRollItem(item)) return
        if (ItemProtectionRules.effectiveProtection(inspect(item.itemStack)).noDespawn) {
            event.isCancelled = true
        }
    }

    /** Inspects [stack] (and up to 2 levels of shulker box / bundle contents) for protected keys and crate items. */
    fun inspect(stack: ItemStack?): List<CarriedEntry> {
        if (stack == null || stack.isEmpty || GuiGuard.isGuiItem(stack)) return []
        val out = mutableListOf<CarriedEntry>()
        collect(stack, out, 0)
        return out
    }

    private fun collect(stack: ItemStack?, out: MutableList<CarriedEntry>, depth: Int) {
        if (stack == null || stack.isEmpty || GuiGuard.isGuiItem(stack)) return
        val keyCrateId = plugin.items.keyCrateIdOf(stack)
        if (keyCrateId != null) {
            val serial = plugin.items.keySerialOf(stack)
            val usable = when {
                serial == ItemFactory.FORGED_SERIAL -> false
                serial != null -> true
                else -> plugin.keys.usableKeyCrate(stack) != null
            }
            if (usable) {
                val id = keyCrateId.lowercase()
                val amount = if (serial != null) 1 else stack.amount.coerceAtLeast(1)
                out.add(CarriedEntry(ProtectedItemKind.KEY, id, amount, serial, effectiveKeyProtection(id)))
            }
        } else {
            val crateId = plugin.items.crateIdOf(stack)
            if (crateId != null) {
                val id = crateId.lowercase()
                out.add(CarriedEntry(ProtectedItemKind.CRATE, id, stack.amount.coerceAtLeast(1), null, effectiveCrateProtection(id)))
            }
        }
        if (depth >= ItemProtectionRules.MAX_CONTAINER_DEPTH) return
        val container = stack.getData(DataComponentTypes.CONTAINER)
        if (container != null) {
            for (inner in container.contents()) collect(inner, out, depth + 1)
        }
        val bundle = stack.getData(DataComponentTypes.BUNDLE_CONTENTS)
        if (bundle != null) {
            for (inner in bundle.contents()) collect(inner, out, depth + 1)
        }
    }

    /** Applies or clears entity protection flags on [item]. Must run on [item]'s owning region thread. */
    private fun applyProtection(item: Item, preInspected: List<CarriedEntry>? = null): ItemProtectionConfig {
        if (plugin.animations.isRollItem(item)) return ItemProtectionConfig.NONE
        val entries = preInspected ?: inspect(item.itemStack)
        val protection = ItemProtectionRules.effectiveProtection(entries)
        val pdc = item.persistentDataContainer
        if (protection.anyEnabled) {
            pdc.set(protectedMarkerKey, PersistentDataType.BYTE, 1)
            item.isInvulnerable = protection.invulnerable
            item.setCanMobPickup(!protection.invulnerable)
            item.isUnlimitedLifetime = protection.noDespawn
            tracked[item.uniqueId] = item
            if (protection.voidRescue) ensureVoidWatcher(item) else cancelVoidWatcher(item.uniqueId)
        } else {
            untrack(item.uniqueId)
            if (pdc.has(protectedMarkerKey, PersistentDataType.BYTE)) {
                pdc.remove(protectedMarkerKey)
                item.isInvulnerable = false
                item.setCanMobPickup(true)
                item.isUnlimitedLifetime = false
            }
        }
        return protection
    }

    private fun ensureVoidWatcher(item: Item) {
        val id = item.uniqueId
        if (voidTasks.containsKey(id)) return
        val scheduled = runCatching {
            item.scheduler.runAtFixedRate(
                plugin,
                { checkVoid(item) },
                { untrack(id) },
                ItemProtectionRules.VOID_CHECK_TICKS,
                ItemProtectionRules.VOID_CHECK_TICKS,
            )
        }.getOrNull() ?: return
        val previous = voidTasks.putIfAbsent(id, scheduled)
        if (previous != null) scheduled.cancel()
    }

    private fun cancelVoidWatcher(id: UUID) {
        voidTasks.remove(id)?.let { runCatching { it.cancel() } }
        teleportInFlight.remove(id)
    }

    private fun untrack(id: UUID) {
        tracked.remove(id)
        cancelVoidWatcher(id)
    }

    /** Runs on [item]'s owning region thread every [ItemProtectionRules.VOID_CHECK_TICKS] ticks while `void-rescue` is active. */
    private fun checkVoid(item: Item) {
        val id = item.uniqueId
        if (!item.isValid) {
            untrack(id)
            return
        }
        val entries = inspect(item.itemStack)
        val protection = ItemProtectionRules.effectiveProtection(entries)
        if (!protection.voidRescue) {
            cancelVoidWatcher(id)
            return
        }
        val at = item.location
        if (at.y >= item.world.minHeight) return
        val landing = findLanding(item.world, at)
        if (landing != null) {
            if (!teleportInFlight.add(id)) return
            item.velocity = Vector()
            item.teleportAsync(landing).whenComplete { ok, _ ->
                teleportInFlight.remove(id)
                if (ok == true) {
                    runCatching { item.runTask(plugin) { if (item.isValid) item.velocity = Vector() } }
                }
            }
            return
        }
        untrack(id)
        rescueToVirtual(item, at, entries)
        item.remove()
    }

    private fun rescueToVirtual(item: Item, where: Location, preInspected: List<CarriedEntry>? = null) {
        val now = System.currentTimeMillis()
        rescuedEntities.values.removeIf { now - it > ItemProtectionRules.RESCUE_MEMORY_MS }
        if (rescuedEntities.putIfAbsent(item.uniqueId, now) != null) return

        val entries = (preInspected ?: inspect(item.itemStack)).filter { it.protection.voidRescue }
        if (entries.isEmpty()) return

        val thrower = item.thrower
        val whereDesc = "${where.world?.name ?: "unknown"} (${where.blockX}, ${where.blockY}, ${where.blockZ})"

        plugin.scope.launch {
            withContext(NonCancellable) {
                val credited = linkedMapOf<RescueBucket, Int>()
                for (entry in entries) {
                    when (entry.kind) {
                        ProtectedItemKind.KEY -> {
                            val serial = entry.serial
                            if (serial != null) {
                                val serialNow = System.currentTimeMillis()
                                rescuedSerials.values.removeIf { serialNow - it > ItemProtectionRules.RESCUE_MEMORY_MS }
                                if (rescuedSerials.putIfAbsent(serial, serialNow) != null) continue
                                val recipient = runCatching {
                                    PhysicalKeyRepository.rescueToVirtual(serial, entry.crateId, thrower)
                                }.onFailure {
                                    plugin.logger.severe("Failed to rescue physical key $serial ('${entry.crateId}') from the void at $whereDesc: ${it.message}")
                                }.getOrNull() ?: continue
                                val bucket = RescueBucket(recipient, entry.crateId, ProtectedItemKind.KEY)
                                credited[bucket] = (credited[bucket] ?: 0) + 1
                                plugin.logger.info(
                                    "Rescued key ${serial.toString().take(8)} ('${entry.crateId}') from the void at $whereDesc as a virtual key for $recipient.",
                                )
                            } else if (thrower != null) {
                                runCatching { plugin.keys.giveVirtualKeys(thrower, entry.crateId, entry.amount) }
                                    .onSuccess {
                                        val bucket = RescueBucket(thrower, entry.crateId, ProtectedItemKind.KEY)
                                        credited[bucket] = (credited[bucket] ?: 0) + entry.amount
                                        plugin.logger.info(
                                            "Rescued ${entry.amount} untracked '${entry.crateId}' key(s) from the void at $whereDesc as virtual key(s) for $thrower.",
                                        )
                                    }
                                    .onFailure {
                                        plugin.logger.severe("Failed to rescue untracked '${entry.crateId}' key(s) from the void at $whereDesc: ${it.message}")
                                    }
                            } else {
                                plugin.logger.info("Untracked '${entry.crateId}' key(s) fell into the void at $whereDesc with no owner or safe floor.")
                            }
                        }

                        ProtectedItemKind.CRATE -> {
                            if (thrower != null) {
                                runCatching { plugin.keys.giveVirtualCrates(thrower, entry.crateId, entry.amount) }
                                    .onSuccess {
                                        val bucket = RescueBucket(thrower, entry.crateId, ProtectedItemKind.CRATE)
                                        credited[bucket] = (credited[bucket] ?: 0) + entry.amount
                                        plugin.logger.info(
                                            "Rescued ${entry.amount} '${entry.crateId}' crate item(s) from the void at $whereDesc as virtual crate(s) for $thrower.",
                                        )
                                    }
                                    .onFailure {
                                        plugin.logger.severe("Failed to rescue '${entry.crateId}' crate item(s) from the void at $whereDesc: ${it.message}")
                                    }
                            } else {
                                plugin.logger.info("Physical '${entry.crateId}' crate item(s) fell into the void at $whereDesc with no owner or safe floor.")
                            }
                        }
                    }
                }

                if (credited.isEmpty()) return@withContext
                val recipients = credited.keys.map { it.recipient }.toSet()
                for (recipient in recipients) {
                    runCatching { plugin.keys.load(recipient) }
                }
                for ([bucket, count] in credited) {
                    val online = Bukkit.getPlayer(bucket.recipient) ?: continue
                    val display = plugin.crates[bucket.crateId]?.let { plugin.displayNameOf(bucket.crateId, it) } ?: bucket.crateId
                    val msg = when (bucket.kind) {
                        ProtectedItemKind.KEY -> plugin.messageConfig.data.keys.voidRescued(plugin.filler, count, display)
                        ProtectedItemKind.CRATE -> plugin.messageConfig.data.crate.voidRescued(plugin.filler, count, display)
                    }
                    runCatching {
                        online.runTask(plugin) {
                            if (online.isOnline) online send msg
                        }
                    }
                }
            }
        }
    }

    private fun scanLoadedChunks() {
        for (world in plugin.server.worlds) {
            val chunks = runCatching { world.loadedChunks }.getOrNull() ?: continue
            for (chunk in chunks) {
                val anchor = Location(world, (chunk.x shl 4).toDouble(), world.minHeight.toDouble(), (chunk.z shl 4).toDouble())
                runCatching {
                    anchor.runTask(plugin) {
                        if (chunk.isLoaded) onEntitiesLoaded(chunk.entities)
                    }
                }
            }
        }
    }

    private fun findLanding(world: World, at: Location): Location? {
        val x = at.blockX
        val z = at.blockZ
        val y = ItemProtectionRules.findLandingY(
            minY = world.minHeight,
            maxY = world.maxHeight,
            isSolid = { row -> world.getBlockAt(x, row, z).type.isSolid },
            isHazardous = { row -> isHazardous(world.getBlockAt(x, row, z).type) },
        ) ?: return null
        return Location(world, x + 0.5, y.toDouble(), z + 0.5)
    }

    private companion object {
        fun isHazardous(material: Material): Boolean =
            material == Material.LAVA || material == Material.FIRE || material == Material.SOUL_FIRE
    }
}
