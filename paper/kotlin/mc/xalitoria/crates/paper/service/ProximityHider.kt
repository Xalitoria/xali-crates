package mc.xalitoria.crates.paper.service

import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.bukkit.runTaskTimer
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import mc.xalitoria.crates.paper.XaliCrates
import org.bukkit.Bukkit
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Hides the players who stand close to a placed crate from each other (`display.hide-radius` of the crate, off at 0).
 *
 * Folia-safe: every player is looked at on their own thread, which is also where they are told to hide or show the others.
 * Each player publishes the crates they stand within the radius of ([near]) and hides whoever else is within one of the same
 * crates. Both sides do this, so the hiding is mutual a tick or two apart. Only what this plugin hid is ever shown again
 * (`hidePlayer(plugin, ...)` is per plugin, so a vanish plugin is left alone).
 */
class ProximityHider(private val plugin: XaliCrates) {
    private class SpotsSnapshot(
        val placedVersion: Long,
        val cratesRef: Map<String, mc.xalitoria.crates.paper.data.model.CrateConfig>,
        val byWorld: Map<String, List<ProximityRules.Spot>>,
    )

    private val near = ConcurrentHashMap<UUID, Set<String>>()
    private val byCrate = ConcurrentHashMap<String, MutableSet<UUID>>()
    private val hidden = ConcurrentHashMap<UUID, MutableSet<UUID>>()
    @Volatile
    private var cachedSpots: SpotsSnapshot? = null
    private var task: ScheduledTask? = null

    fun start() {
        task?.cancel()
        task = plugin.runTaskTimer(INTERVAL_TICKS, INTERVAL_TICKS) { step() }
    }

    fun shutdown() {
        task?.cancel()
        task = null
        if (plugin.isEnabled) {
            for (player in Bukkit.getOnlinePlayers()) {
                runCatching { player.runTask(plugin) { release(player) } }
            }
        } else {
            hidden.clear()
        }
        near.clear()
        byCrate.clear()
    }

    /** A player has left: nothing of theirs is kept (the others drop them on their next look). */
    fun forget(uuid: UUID) {
        val old = near.remove(uuid)
        if (old != null) {
            for (crateKey in old) {
                byCrate.computeIfPresent(crateKey) { _, set ->
                    set.remove(uuid)
                    if (set.isEmpty()) null else set
                }
            }
        }
        hidden.remove(uuid)
    }

    private fun step() {
        val spotsByWorld = spotsByWorld()
        val hasAnySpots = spotsByWorld.isNotEmpty()
        for (player in Bukkit.getOnlinePlayers()) {
            if (!hasAnySpots && near[player.uniqueId].isNullOrEmpty() && hidden[player.uniqueId].isNullOrEmpty()) continue
            player.runTask(plugin) { update(player, spotsByWorld) }
        }
    }

    private fun spotsByWorld(): Map<String, List<ProximityRules.Spot>> {
        val ver = plugin.placed.version
        val cratesRef = plugin.crates
        cachedSpots?.let { if (it.placedVersion == ver && it.cratesRef === cratesRef) return it.byWorld }
        val result = HashMap<String, MutableList<ProximityRules.Spot>>()
        for (rec in plugin.placed.all()) {
            val crate = cratesRef[rec.crateId] ?: continue
            val radius = crate.display.hideRadius
            if (!crate.enabled || !ProximityRules.active(radius)) continue
            result.getOrPut(rec.world) { ArrayList(4) }
                .add(ProximityRules.Spot(rec.blockKey.asKey(), rec.world, rec.x + 0.5, rec.y + 0.5, rec.z + 0.5, radius))
        }
        cachedSpots = SpotsSnapshot(ver, cratesRef, result)
        return result
    }

    /** Runs on [viewer]'s own thread. */
    private fun update(viewer: Player, spotsByWorld: Map<String, List<ProximityRules.Spot>>) {
        val loc = viewer.location
        val worldSpots = spotsByWorld[loc.world.name].orEmpty()
        val mine = if (worldSpots.isEmpty()) emptySet() else ProximityRules.within(worldSpots, loc.world.name, loc.x, loc.y, loc.z)
        val viewerId = viewer.uniqueId
        val prev = near.put(viewerId, mine).orEmpty()
        if (prev != mine) {
            for (removed in prev) {
                if (removed !in mine) {
                    byCrate.computeIfPresent(removed) { _, set ->
                        set.remove(viewerId)
                        if (set.isEmpty()) null else set
                    }
                }
            }
            for (added in mine) {
                if (added !in prev) {
                    byCrate.compute(added) { _, existing ->
                        (existing ?: ConcurrentHashMap.newKeySet()).also { it.add(viewerId) }
                    }
                }
            }
        }

        val current = hidden[viewerId]
        if (mine.isEmpty() && current.isNullOrEmpty()) return
        val hiddenSet = current ?: hidden.computeIfAbsent(viewerId) { ConcurrentHashMap.newKeySet() }
        val wanted = HashSet<UUID>()
        for (crateKey in mine) {
            val others = byCrate[crateKey] ?: continue
            for (otherId in others) {
                if (otherId != viewerId) wanted.add(otherId)
            }
        }
        for (id in wanted) {
            if (hiddenSet.add(id)) Bukkit.getPlayer(id)?.let { viewer.hidePlayer(plugin, it) } ?: hiddenSet.remove(id)
        }
        val iterator = hiddenSet.iterator()
        while (iterator.hasNext()) {
            val id = iterator.next()
            if (id in wanted) continue
            iterator.remove()
            Bukkit.getPlayer(id)?.let { viewer.showPlayer(plugin, it) }
        }
    }

    private fun release(viewer: Player) {
        val current = hidden.remove(viewer.uniqueId) ?: return
        for (id in current) Bukkit.getPlayer(id)?.let { viewer.showPlayer(plugin, it) }
    }

    private companion object {
        const val INTERVAL_TICKS = 5L
    }
}
