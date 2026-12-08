package mc.xalitoria.crates.paper.hologram

import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.bukkit.runTaskLater
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.external.CratesExpansion
import mc.xalitoria.crates.paper.service.PlayerPlaceholders
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.event.player.PlayerRespawnEvent
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Holograms that exist only in packets: one fake `TextDisplay` per hologram, sent to the players near it. Nothing is
 * stored in a world, so there is nothing to clean up after a crash. [sender] is PacketEvents' or ProtocolLib's.
 */
internal class PacketBackend(private val plugin: XaliCrates, private val sender: PacketSender) : HologramBackend, Listener {
    override val provider get() = sender.provider
    override val needsRefresh = true

    private val holograms = ConcurrentHashMap.newKeySet<PacketHologram>()

    init {
        plugin.server.pluginManager.registerEvents(this, plugin)
    }

    override fun create(name: String, location: Location, lines: List<Component>): Hologram? =
        create(name, location, lines, emptyList())

    override fun create(name: String, location: Location, lines: List<Component>, rawTemplates: List<String>): Hologram? {
        val world = location.world ?: return null
        val settings = plugin.config.data.holograms
        val hologram = PacketHologram(
            sender = sender,
            entityId = sender.nextEntityId(world),
            uuid = UUID.randomUUID(),
            at = location.clone(),
            range = settings.viewRange.toDouble(),
            style = HologramStyles.default(settings.viewRange),
            text = HologramText.joined(lines),
            nearby = { at, range -> at.world.getNearbyPlayers(at, range) },
            onRemove = { holograms.remove(it) },
            rawTemplates = rawTemplates.takeIf { it.isNotEmpty() },
            hasPlaceholders = { plugin.hasPlaceholders },
            papiResolver = { p, s -> CratesExpansion.parse(p, s) },
            scheduleForViewer = { p, task -> p.runTask(plugin) { task() } },
        )
        holograms.add(hologram)
        hologram.refresh()
        return hologram
    }

    override fun close() {
        for (hologram in holograms.toList()) runCatching { hologram.remove() }
        holograms.clear()
        org.bukkit.event.HandlerList.unregisterAll(this)
    }

    private fun forget(player: UUID) {
        for (hologram in holograms) hologram.forget(player)
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) = forget(event.player.uniqueId)

    /** A new world is a new client level: every display is gone, so every hologram has to be sent again. */
    @EventHandler
    fun onWorldChange(event: PlayerChangedWorldEvent) = forget(event.player.uniqueId)

    @EventHandler
    fun onRespawn(event: PlayerRespawnEvent) {
        val player = event.player
        // The client rebuilds its level a moment after the event, so forgetting at once could send into the old one.
        player.runTaskLater(plugin, RESPAWN_DELAY_TICKS) { forget(player.uniqueId) }
    }

    private companion object {
        const val RESPAWN_DELAY_TICKS = 10L
    }
}

/** One fake text display and the players it has been sent to. */
internal class PacketHologram(
    private val sender: PacketSender,
    private val entityId: Int,
    private val uuid: UUID,
    private val at: Location,
    private val range: Double,
    private val style: DisplayStyle,
    text: Component,
    private val nearby: (Location, Double) -> Collection<Player>,
    private val onRemove: (PacketHologram) -> Unit,
    rawTemplates: List<String>? = null,
    private val hasPlaceholders: () -> Boolean = { false },
    private val papiResolver: ((Player, String) -> String)? = null,
    private val scheduleForViewer: (Player, () -> Unit) -> Unit = { _, task -> task() },
) : Hologram {
    @Volatile
    private var text: Component = text
    @Volatile
    private var templates: List<String>? = rawTemplates?.takeIf(::isDynamic)
    private val viewers = ConcurrentHashMap<UUID, Player>()
    private val spawned = ConcurrentHashMap.newKeySet<UUID>()
    private val lastSent = ConcurrentHashMap<UUID, Component>()

    private fun isDynamic(lines: List<String>): Boolean {
        val papiOn = papiResolver != null && hasPlaceholders()
        return lines.any { PlayerPlaceholders.hasPlayerPlaceholder(it) || (papiOn && '%' in it) }
    }

    private fun renderForViewer(viewer: Player, lines: List<String>): Component {
        val papi = if (hasPlaceholders()) papiResolver else null
        val resolved = lines.map { PlayerPlaceholders.applyWithPapi(viewer, it, papi) }
        return HologramText.joined(HologramText.lines(resolved))
    }

    private fun sendDynamicUpdate(viewer: Player) {
        val id = viewer.uniqueId
        scheduleForViewer(viewer) {
            if (viewers[id] !== viewer || !viewer.isOnline) return@scheduleForViewer
            if (id !in spawned) return@scheduleForViewer
            val current = templates
            val rendered = if (current != null) renderForViewer(viewer, current) else text
            val prev = lastSent.put(id, rendered)
            if (prev != rendered) {
                sender.update(viewer, entityId, DisplayData.text(rendered))
            }
        }
    }

    override fun lines(lines: List<Component>) {
        templates = null
        lastSent.clear()
        text = HologramText.joined(lines)
        if (viewers.isEmpty()) return
        val fields = DisplayData.text(text)
        sender.updateAll(viewers.values, entityId, fields)
    }

    override fun rawLines(templates: List<String>, fallback: List<Component>) {
        text = HologramText.joined(fallback)
        if (isDynamic(templates)) {
            this.templates = templates
            for (viewer in viewers.values) {
                if (viewer.isOnline) sendDynamicUpdate(viewer)
            }
        } else {
            this.templates = null
            lastSent.clear()
            if (viewers.isEmpty()) return
            sender.updateAll(viewers.values, entityId, DisplayData.text(text))
        }
    }

    override fun refresh() = update(nearby(at, range + HIDE_MARGIN))

    /**
     * Shows the hologram to the [candidates] within `range` and hides it from the ones that left `range` plus a margin
     * (so someone standing on the edge does not make it blink).
     */
    fun update(candidates: Collection<Player>) {
        val limit = range * range
        val keep = (range + HIDE_MARGIN) * (range + HIDE_MARGIN)
        val inside = HashSet<UUID>()
        val dynamic = templates != null
        var fullFields: List<DataField>? = null
        for (player in candidates) {
            if (!player.isOnline) continue
            val distance = player.location.distanceSquared(at)
            val id = player.uniqueId
            if (viewers.containsKey(id)) {
                if (distance <= keep) {
                    inside.add(id)
                    if (dynamic) sendDynamicUpdate(player)
                }
            } else if (distance <= limit) {
                inside.add(id)
                if (viewers.putIfAbsent(id, player) == null) {
                    if (dynamic) {
                        scheduleForViewer(player) {
                            if (viewers[id] !== player || !player.isOnline) return@scheduleForViewer
                            val current = templates
                            val rendered = if (current != null) renderForViewer(player, current) else text
                            spawned.add(id)
                            lastSent[id] = rendered
                            sender.spawn(player, entityId, uuid, at, DisplayData.full(rendered, style))
                        }
                    } else {
                        val fields = fullFields ?: DisplayData.full(text, style).also { fullFields = it }
                        spawned.add(id)
                        sender.spawn(player, entityId, uuid, at, fields)
                    }
                }
            }
        }
        for ([id, player] in viewers.entries.toList()) {
            if (id in inside || viewers.remove(id) == null) continue
            spawned.remove(id)
            lastSent.remove(id)
            if (player.isOnline) sender.destroy(player, entityId)
        }
    }

    /** Drops [player] without telling their client (it is gone, or about to forget the display itself). */
    fun forget(player: UUID) {
        viewers.remove(player)
        spawned.remove(player)
        lastSent.remove(player)
    }

    fun viewerCount(): Int = viewers.size

    override fun remove() {
        for (player in viewers.values) if (player.isOnline) sender.destroy(player, entityId)
        viewers.clear()
        spawned.clear()
        lastSent.clear()
        onRemove(this)
    }

    private companion object {
        const val HIDE_MARGIN = 4.0
    }
}
