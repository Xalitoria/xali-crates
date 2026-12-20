package mc.xalitoria.crates.paper.service

import com.xalitoria.util.paper.runTask
import com.xalitoria.util.paper.runTaskLater
import com.xalitoria.util.paper.runTaskTimer
import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.message.toComponent
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.api.ApiSnapshots
import mc.xalitoria.crates.paper.data.db.repository.BlockPos
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRecord
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRepository
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateDisplayKind
import mc.xalitoria.crates.paper.data.model.HologramAnimationType
import mc.xalitoria.crates.paper.data.model.ObtainMethod
import mc.xalitoria.crates.paper.hologram.Hologram
import mc.xalitoria.crates.paper.hologram.HologramProviders
import mc.xalitoria.crates.paper.hologram.HologramText
import net.kyori.adventure.text.Component
import net.xalitoria.crates.AmbientEffectContext
import net.xalitoria.crates.BehaviorPlaceContext
import net.xalitoria.crates.BehaviorRemoveContext
import net.xalitoria.crates.CrateInfo
import net.xalitoria.crates.CratePlaceEvent
import net.xalitoria.crates.CrateRemoveEvent
import net.xalitoria.crates.CrateRemoveReason
import net.xalitoria.crates.PlacedCrateInfo
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.Entity
import org.bukkit.entity.EntityType
import org.bukkit.entity.LivingEntity
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.logging.Level
import kotlin.math.abs

/**
 * Manages placed crates in worlds, Folia-safe ambient particles, holograms (drawn by the provider that
 * [mc.xalitoria.crates.paper.hologram.HologramService] chose, with animated prefixes & temporary reward text),
 * entity displays, and lucky chest despawning.
 */
class PlacedCrateService(private val plugin: XaliCrates) {
    private data class ChunkKey(val world: String, val cx: Int, val cz: Int)

    private val placed = ConcurrentHashMap<BlockPos, PlacedCrateRecord>()
    private val byPosKey = ConcurrentHashMap<String, PlacedCrateRecord>()
    private val byChunk = ConcurrentHashMap<ChunkKey, MutableSet<BlockPos>>()
    private val holograms = ConcurrentHashMap<BlockPos, Hologram>()
    private val holoFrameCache = ConcurrentHashMap<String, List<Component>>()
    private val displayEntities = ConcurrentHashMap<BlockPos, UUID>()
    private val rewardHoloUntil = ConcurrentHashMap<BlockPos, Long>()
    private val claimedSingleUse = ConcurrentHashMap.newKeySet<BlockPos>()
    private val dbWrites = ConcurrentHashMap<BlockPos, Job>()
    private val tickCounter = AtomicLong(0L)
    private val changeVersion = AtomicLong(0L)
    private var tickTask: ScheduledTask? = null

    val entityMarkerKey = NamespacedKey(plugin, "crate_entity")

    /** Monotonic version bumped whenever placed crates are added, removed, or reloaded. */
    val version: Long get() = changeVersion.get()

    @Volatile
    var particlesEnabled: Boolean = true

    private fun launchOrderedDbWrite(pos: BlockPos, block: suspend () -> Unit) {
        dbWrites.compute(pos) { _, prev ->
            val job = plugin.scope.launch {
                prev?.join()
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    plugin.logger.log(Level.WARNING, "Database sync failed for crate at $pos", e)
                }
            }
            job.invokeOnCompletion { dbWrites.remove(pos, job) }
            job
        }
    }

    private fun indexRecord(rec: PlacedCrateRecord) {
        val pos = rec.blockKey
        placed[pos] = rec
        byPosKey[pos.asKey()] = rec
        byChunk.compute(ChunkKey(pos.world, pos.x shr 4, pos.z shr 4)) { _, existing ->
            (existing ?: ConcurrentHashMap.newKeySet()).also { it.add(pos) }
        }
        changeVersion.incrementAndGet()
    }

    private fun unindexRecord(pos: BlockPos): PlacedCrateRecord? {
        val removed = placed.remove(pos) ?: return null
        byPosKey.remove(pos.asKey())
        val ck = ChunkKey(pos.world, pos.x shr 4, pos.z shr 4)
        byChunk.computeIfPresent(ck) { _, set ->
            set.remove(pos)
            if (set.isEmpty()) null else set
        }
        changeVersion.incrementAndGet()
        return removed
    }

    /** Atomically claims a single-use (`DYNAMIC` / `LUCKY_CHEST`) placed crate so concurrent clicks cannot duplicate it. */
    fun claimSingleUse(pos: BlockPos): Boolean = placed.containsKey(pos) && claimedSingleUse.add(pos)

    /** Releases a single-use claim if opening failed or was cancelled before consumption. */
    fun releaseSingleUse(pos: BlockPos) {
        claimedSingleUse.remove(pos)
    }

    fun count(): Int = placed.size

    fun all(): List<PlacedCrateRecord> = placed.values.toList()

    fun countOf(crateId: String): Int = placed.values.count { it.crateId.equals(crateId, ignoreCase = true) }

    /** Direct map lookup by [BlockPos] without consulting multi-block furniture bridges. */
    internal fun atBlockPos(pos: BlockPos): PlacedCrateRecord? = placed[pos]

    /** Placed crate positions in [world] within Chebyshev distance [radius] of ([x], [y], [z]), using the chunk index. */
    internal fun nearbyPositions(world: String, x: Int, y: Int, z: Int, radius: Int = 8): List<BlockPos> {
        if (byChunk.isEmpty()) return []
        val minCx = (x - radius) shr 4
        val maxCx = (x + radius) shr 4
        val minCz = (z - radius) shr 4
        val maxCz = (z + radius) shr 4
        var out: MutableList<BlockPos>? = null
        for (cx in minCx..maxCx) {
            for (cz in minCz..maxCz) {
                val set = byChunk[ChunkKey(world, cx, cz)] ?: continue
                for (pos in set) {
                    if (abs(pos.x - x) <= radius && abs(pos.y - y) <= radius && abs(pos.z - z) <= radius) {
                        if (out == null) out = ArrayList(4)
                        out.add(pos)
                    }
                }
            }
        }
        return out ?: []
    }

    fun at(location: Location): PlacedCrateRecord? {
        if (placed.isEmpty()) return null
        val world = location.world?.name ?: return null
        val pos = BlockPos(world, location.blockX, location.blockY, location.blockZ)
        val bridge = plugin.worldBridge
        return PlacedLookup.find(pos, placed) { lookup ->
            bridge?.findLinked(location, lookup)
        }
    }

    /** Looks up a placed crate owned by one of XaliCrates' own display entities (`display.kind: ENTITY`). */
    internal fun byDisplayEntity(entity: Entity): PlacedCrateRecord? {
        if (byPosKey.isEmpty()) return null
        val posKey = entity.persistentDataContainer.get(entityMarkerKey, PersistentDataType.STRING) ?: return null
        return byPosKey[posKey]
    }

    fun byEntity(entity: Entity): PlacedCrateRecord? {
        byDisplayEntity(entity)?.let { return it }
        if (placed.isEmpty()) return null
        return plugin.worldBridge?.findLinkedEntity(entity) { pos -> placed[pos] }
    }

    suspend fun loadAllFromDb() {
        val records = PlacedCrateRepository.all()
        placed.clear()
        byPosKey.clear()
        byChunk.clear()
        holoFrameCache.clear()
        changeVersion.incrementAndGet()
        for (rec in records) {
            indexRecord(rec)
            spawnVisuals(rec)
        }
        startTicker()
    }

    fun place(
        location: Location,
        crateId: String,
        expiresAt: Long = 0L,
        setBlock: Boolean = true,
        player: Player? = null,
    ): PlacedCrateRecord? {
        val world = location.world ?: return null
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return null
        val canonicalLoc = plugin.worldBridge?.canonicalLocation(location) ?: location
        val pos = BlockPos(world.name, canonicalLoc.blockX, canonicalLoc.blockY, canonicalLoc.blockZ)
        val now = System.currentTimeMillis()
        var effectiveExpires = if (expiresAt > 0L) {
            expiresAt
        } else if (crate.obtain == ObtainMethod.LUCKY_CHEST) {
            val raw = crate.luckyChest?.despawnAfter ?: plugin.config.data.luckyChest.despawnAfter
            val ms = runCatching { parseDuration("despawn-after", raw).inWholeMilliseconds }.getOrDefault(0L)
            if (ms > 0L) now + ms else 0L
        } else 0L
        if (CratePlaceEvent.getHandlerList().registeredListeners.isNotEmpty()) {
            val event = CratePlaceEvent(player, id, canonicalLoc, effectiveExpires)
            plugin.server.pluginManager.callEvent(event)
            if (event.isCancelled) return null
            effectiveExpires = event.expiresAt
        }
        // If an older crate record was anchored to a different barrier of this same furniture, migrate it cleanly.
        val linkedExisting = at(canonicalLoc)
        if (linkedExisting != null && linkedExisting.blockKey != pos) removeAt(linkedExisting.blockKey, clearBlock = false, reason = CrateRemoveReason.OTHER)
        val provisional = PlacedCrateRecord(0L, world.name, pos.x, pos.y, pos.z, id, now, effectiveExpires)
        if (placed.containsKey(pos)) cleanupVisuals(pos, canonicalLoc, clearBlock = false)
        claimedSingleUse.remove(pos)
        indexRecord(provisional)
        if (setBlock || crate.display.kind == CrateDisplayKind.ENTITY) {
            applyWorldDisplay(canonicalLoc, crate, pos, allowCustomFurniturePlace = setBlock)
        } else {
            spawnHologram(canonicalLoc, crate, pos)
        }
        launchOrderedDbWrite(pos) {
            if (placed[pos] !== provisional) return@launchOrderedDbWrite
            val saved = PlacedCrateRepository.put(world.name, pos.x, pos.y, pos.z, id, now, effectiveExpires)
            placed.compute(pos) { _, current -> if (current === provisional) saved else current }
            byPosKey.compute(pos.asKey()) { _, current -> if (current === provisional) saved else current }
        }
        if (crate.behaviors.isNotEmpty()) {
            val placedInfo = ApiSnapshots.placedInfo(provisional, canonicalLoc)
            for (cfg in crate.behaviors) {
                val behavior = plugin.extensionRegistry.behavior(cfg.type) ?: continue
                val settingsMap = Collections.unmodifiableMap(LinkedHashMap(cfg.settings))
                val ctx = object : BehaviorPlaceContext {
                    override val plugin: Plugin get() = this@PlacedCrateService.plugin
                    override val player: Player? get() = player
                    override val crateId: String get() = id
                    override val placedCrate: PlacedCrateInfo get() = placedInfo
                    override fun getLocation(): Location = canonicalLoc.clone()
                    override val settings: Map<String, String> get() = settingsMap
                }
                try {
                    behavior.onPlace(ctx)
                } catch (e: Exception) {
                    plugin.logger.log(Level.WARNING, "Crate behavior '${cfg.type}' threw in onPlace for '$id'", e)
                }
            }
        }
        return provisional
    }

    fun removeAt(
        location: Location,
        clearBlock: Boolean = false,
        player: Player? = null,
        reason: CrateRemoveReason = CrateRemoveReason.OTHER,
    ): PlacedCrateRecord? {
        val rec = at(location) ?: return null
        return removeAt(rec.blockKey, clearBlock, player, reason)
    }

    /** Removes a placed crate by [BlockPos], working even when its world is currently unloaded. */
    fun removeAt(
        pos: BlockPos,
        clearBlock: Boolean = false,
        player: Player? = null,
        reason: CrateRemoveReason = CrateRemoveReason.OTHER,
    ): PlacedCrateRecord? {
        claimedSingleUse.remove(pos)
        val removed = unindexRecord(pos) ?: return null
        val world = Bukkit.getWorld(pos.world)
        val loc = world?.let { Location(it, pos.x.toDouble(), pos.y.toDouble(), pos.z.toDouble()) }
        cleanupVisuals(pos, loc, clearBlock)
        launchOrderedDbWrite(pos) {
            PlacedCrateRepository.deleteAt(pos.world, pos.x, pos.y, pos.z)
        }
        val crate = plugin.crates[removed.crateId]
        val hasRemoveListeners = CrateRemoveEvent.getHandlerList().registeredListeners.isNotEmpty()
        val hasBehaviors = crate != null && crate.behaviors.isNotEmpty()
        if (hasRemoveListeners || hasBehaviors) {
            val placedInfo = ApiSnapshots.placedInfo(removed, loc)
            if (hasRemoveListeners) {
                plugin.server.pluginManager.callEvent(CrateRemoveEvent(player, placedInfo, reason))
            }
            if (hasBehaviors) {
                for (cfg in crate.behaviors) {
                    val behavior = plugin.extensionRegistry.behavior(cfg.type) ?: continue
                    val settingsMap = Collections.unmodifiableMap(LinkedHashMap(cfg.settings))
                    val ctx = object : BehaviorRemoveContext {
                        override val plugin: Plugin get() = this@PlacedCrateService.plugin
                        override val player: Player? get() = player
                        override val crateId: String get() = removed.crateId
                        override val placedCrate: PlacedCrateInfo get() = placedInfo
                        override val reason: CrateRemoveReason get() = reason
                        override val settings: Map<String, String> get() = settingsMap
                    }
                    try {
                        behavior.onRemove(ctx)
                    } catch (e: Exception) {
                        plugin.logger.log(Level.WARNING, "Crate behavior '${cfg.type}' threw in onRemove for '${removed.crateId}'", e)
                    }
                }
            }
        }
        return removed
    }

    /** Removes any [entityMarkerKey]-tagged display entities in [entities] that no longer correspond to an active placed crate. */
    fun sweepOrphanedDisplayEntities(entities: Array<Entity>): Int {
        var removed = 0
        for (entity in entities) {
            val pdc = entity.persistentDataContainer
            if (!pdc.has(entityMarkerKey, PersistentDataType.STRING)) continue
            val posKey = pdc.get(entityMarkerKey, PersistentDataType.STRING) ?: continue
            val rec = byPosKey[posKey]
            val activeId = rec?.let { displayEntities[it.blockKey] }
            if (rec == null || activeId != entity.uniqueId) {
                entity.remove()
                removed++
            }
        }
        return removed
    }

    fun removeAllOf(crateId: String, clearBlock: Boolean = false): Int {
        val id = crateId.lowercase()
        val targets = placed.values.filter { it.crateId == id }
        for (rec in targets) {
            claimedSingleUse.remove(rec.blockKey)
            unindexRecord(rec.blockKey)
            val world = Bukkit.getWorld(rec.world)
            val loc = world?.let { Location(it, rec.x.toDouble(), rec.y.toDouble(), rec.z.toDouble()) }
            cleanupVisuals(rec.blockKey, loc, clearBlock)
        }
        plugin.scope.launch { PlacedCrateRepository.deleteByCrate(id) }
        return targets.size
    }

    /** Temporarily swaps the crate's hologram to show the won reward text. */
    fun showRewardHologram(record: PlacedCrateRecord, crate: CrateConfig, rewardText: String) {
        if (!crate.hologram.enabled || crate.hologram.rewardLine.isBlank()) return
        val world = Bukkit.getWorld(record.world) ?: return
        val loc = Location(world, record.x.toDouble(), record.y.toDouble(), record.z.toDouble())
        val durationMs = runCatching { parseDuration("reward-duration", crate.hologram.rewardDuration).inWholeMilliseconds }.getOrDefault(3000L)
        if (durationMs <= 0L) return
        val pos = record.blockKey
        val deadline = System.currentTimeMillis() + durationMs
        rewardHoloUntil[pos] = deadline
        loc.runTask(plugin) { holograms[pos]?.lines([rewardText.toComponent()]) }
        val ticks = (durationMs / 50L).coerceAtLeast(1L)
        loc.runTaskLater(plugin, ticks) {
            if (!rewardHoloUntil.remove(pos, deadline)) return@runTaskLater
            val current = placed[pos] ?: return@runTaskLater
            val c = plugin.crates[current.crateId] ?: return@runTaskLater
            holograms[pos]?.rawLines(renderHologramRawLines(c, 0L), renderHologramLines(current.crateId, c, 0L))
        }
    }

    fun rebuildVisuals() {
        holoFrameCache.clear()
        removeAllVisuals()
        for (rec in placed.values) spawnVisuals(rec)
    }

    /** Makes the visuals of the placed crates of [crateId] again, after the crate changed. */
    fun refreshVisuals(crateId: String) {
        val id = crateId.lowercase()
        holoFrameCache.keys.removeIf { it.startsWith("$id#") }
        for (record in placed.values.filter { it.crateId == id }) {
            val world = Bukkit.getWorld(record.world) ?: continue
            cleanupVisuals(record.blockKey, Location(world, record.x.toDouble(), record.y.toDouble(), record.z.toDouble()), clearBlock = false)
            spawnVisuals(record)
        }
    }

    fun shutdown() {
        tickTask?.cancel()
        tickTask = null
        claimedSingleUse.clear()
        removeAllVisuals()
    }

    internal fun startTicker() {
        tickTask?.cancel()
        val interval = plugin.config.data.particles.tickInterval.coerceAtLeast(1).toLong()
        particlesEnabled = plugin.config.data.particles.enabled
        val refreshHolograms = plugin.holograms.needsRefresh
        val refreshPeriod = plugin.config.data.holograms.refreshTicks.coerceIn(1, 1200).toLong()
        tickTask = plugin.runTaskTimer(interval, interval) {
            if (placed.isEmpty()) return@runTaskTimer
            val step = tickCounter.incrementAndGet()
            val now = System.currentTimeMillis()
            val viewDist = plugin.config.data.particles.viewDistance
            for (rec in placed.values) {
                if (rec.expiresAt > 0L && now >= rec.expiresAt) {
                    val world = Bukkit.getWorld(rec.world)
                    if (world != null) {
                        val loc = Location(world, rec.x.toDouble(), rec.y.toDouble(), rec.z.toDouble())
                        loc.runTask(plugin) { removeAt(loc, clearBlock = true, reason = CrateRemoveReason.EXPIRED) }
                    }
                    continue
                }
                val crate = plugin.crates[rec.crateId] ?: continue
                if (!crate.enabled) continue
                val needParticles = particlesEnabled && crate.ambient.particles.isNotEmpty()
                val needCustomAmbient = particlesEnabled && crate.ambient.custom.isNotEmpty()
                val holoAnim = crate.hologram.animation
                val needHoloUpdate = crate.hologram.enabled &&
                    holoAnim.type != NONE &&
                    holoAnim.prefixes.isNotEmpty() &&
                    HologramProviders.due(step, interval, holoAnim.interval.coerceAtLeast(1).toLong()) &&
                    !rewardHoloUntil.containsKey(rec.blockKey)
                val needHoloRefresh = crate.hologram.enabled && refreshHolograms &&
                    HologramProviders.due(step, interval, refreshPeriod)

                if (needParticles || needCustomAmbient || needHoloUpdate || needHoloRefresh) {
                    val world = Bukkit.getWorld(rec.world) ?: continue
                    val loc = Location(world, rec.x.toDouble(), rec.y.toDouble(), rec.z.toDouble())
                    loc.runTask(plugin) {
                        if (!loc.isChunkLoaded) return@runTask
                        if (needParticles || needCustomAmbient) {
                            val center = Location(world, rec.x + 0.5, rec.y + 0.5, rec.z + 0.5)
                            if (world.getNearbyPlayers(center, viewDist).isNotEmpty()) {
                                if (needParticles) {
                                    for (p in crate.ambient.particles) {
                                        plugin.effects.spawnParticle(loc, p, step, checkNearby = false)
                                    }
                                }
                                if (needCustomAmbient) {
                                    val crateSnapshot: CrateInfo by lazy { ApiSnapshots.crateInfo(plugin, rec.crateId, crate, includeItems = false) }
                                    val placedSnapshot: PlacedCrateInfo by lazy { ApiSnapshots.placedInfo(rec, loc) }
                                    for (cfg in crate.ambient.custom) {
                                        val ambient = plugin.extensionRegistry.ambientEffect(cfg.type) ?: continue
                                        val settingsMap = Collections.unmodifiableMap(LinkedHashMap(cfg.settings))
                                        val ctx = object : AmbientEffectContext {
                                            override val plugin: Plugin get() = this@PlacedCrateService.plugin
                                            override val crateId: String get() = rec.crateId
                                            override val crate: CrateInfo get() = crateSnapshot
                                            override val placedCrate: PlacedCrateInfo get() = placedSnapshot
                                            override fun getLocation(): Location = loc.clone()
                                            override val step: Long get() = step
                                            override val viewDistance: Double get() = viewDist
                                            override val settings: Map<String, String> get() = settingsMap
                                        }
                                        try {
                                            ambient.tick(ctx)
                                        } catch (e: Exception) {
                                            plugin.logger.log(Level.WARNING, "Ambient effect '${cfg.type}' threw on crate '${rec.crateId}'", e)
                                        }
                                    }
                                }
                            }
                        }
                        if (needHoloUpdate) {
                            holograms[rec.blockKey]?.rawLines(renderHologramRawLines(crate, step), renderHologramLines(rec.crateId, crate, step))
                        }
                        if (needHoloRefresh) {
                            holograms[rec.blockKey]?.refresh()
                        }
                    }
                }
            }
        }
    }

    private fun spawnVisuals(rec: PlacedCrateRecord) {
        val world = Bukkit.getWorld(rec.world) ?: return
        val crate = plugin.crates[rec.crateId] ?: return
        val loc = Location(world, rec.x.toDouble(), rec.y.toDouble(), rec.z.toDouble())
        loc.runTask(plugin) {
            if (loc.isChunkLoaded && loc.chunk.isEntitiesLoaded) {
                if (plugin.config.data.crates.keepBlockConsistent) {
                    applyWorldDisplay(loc, crate, rec.blockKey, allowCustomFurniturePlace = false)
                } else {
                    spawnHologram(loc, crate, rec.blockKey)
                }
            } else if (!plugin.holograms.needsLoadedChunk) {
                // A hologram that is no entity does not wait for its chunk/entities; block and entity displays do,
                // see onChunkLoad and onEntitiesLoad.
                spawnHologram(loc, crate, rec.blockKey)
            }
        }
    }

    /** Makes the visuals of the placed crates of a chunk that has just loaded (a startup finds most chunks unloaded, and an unloaded chunk loses its entities). */
    fun onChunkLoad(world: String, chunkX: Int, chunkZ: Int) {
        val positions = byChunk[ChunkKey(world, chunkX, chunkZ)] ?: return
        for (pos in positions) placed[pos]?.let(::spawnVisuals)
    }

    private fun applyWorldDisplay(
        loc: Location,
        crate: CrateConfig,
        pos: BlockPos,
        allowCustomFurniturePlace: Boolean = false,
    ) {
        loc.runTask(plugin) {
            when (crate.display.kind) {
                BLOCK -> {
                    val bridge = plugin.worldBridge
                    val hasCustom = bridge?.isCustomObjectAt(loc) == true
                    val isExistingHead = loc.block.type == PLAYER_HEAD || loc.block.type == PLAYER_WALL_HEAD
                    when (PlacedLookup.decideBlockDisplay(crate.crateItem.material, hasCustom, bridge != null, isExistingHead)) {
                        KEEP -> {
                            spawnHologram(loc, crate, pos)
                            return@runTask
                        }
                        PLACE_CUSTOM -> {
                            bridge?.placeForMaterial(crate.crateItem.material, loc, allowFurniture = allowCustomFurniturePlace)
                            spawnHologram(loc, crate, pos)
                            return@runTask
                        }
                        PLACE_VANILLA -> {
                            val mat = Material.matchMaterial(crate.crateItem.material.substringBefore(';'))
                                ?.takeIf { it.isBlock } ?: Material.CHEST
                            if (loc.block.type != mat) loc.block.type = mat
                        }
                    }
                }
                ENTITY -> {
                    val existing = displayEntities[pos]?.let { Bukkit.getEntity(it) }
                    if (existing == null || !existing.isValid) {
                        val type = crate.display.entity?.let { runCatching { EntityType.valueOf(it.uppercase()) }.getOrNull() }
                            ?: EntityType.ARMOR_STAND
                        val spawnLoc = loc.clone().add(0.5, 0.0, 0.5)
                        val entity = loc.world.spawnEntity(spawnLoc, type)
                        entity.isInvulnerable = true
                        entity.isPersistent = false
                        entity.setGravity(false)
                        if (entity is LivingEntity) {
                            entity.setAI(false)
                            entity.isCollidable = false
                        }
                        crate.display.entityName?.let {
                            entity.customName(it.toComponent())
                            entity.isCustomNameVisible = true
                        }
                        entity.persistentDataContainer.set(entityMarkerKey, PersistentDataType.STRING, pos.asKey())
                        displayEntities[pos] = entity.uniqueId
                    }
                }
            }
            spawnHologram(loc, crate, pos)
        }
    }

    private fun spawnHologram(loc: Location, crate: CrateConfig, pos: BlockPos) {
        if (!crate.hologram.enabled || crate.hologram.lines.isEmpty()) return
        loc.runTask(plugin) {
            // One that is still there is kept: a chunk that loads again must not blink the hologram of a packet or hosted one.
            val existing = holograms[pos]
            if (existing != null && existing.valid) return@runTask
            existing?.remove()
            holograms.remove(pos)
            val yOffset = 1.35 + plugin.config.data.holograms.offset + crate.hologram.offset
            val anchor = loc.clone().add(0.5, yOffset, 0.5)
            val name = HologramProviders.name(pos.world, pos.x, pos.y, pos.z)
            val crateId = placed[pos]?.crateId ?: ""
            plugin.holograms.create(name, anchor, renderHologramLines(crateId, crate, 0L), renderHologramRawLines(crate, 0L))?.let { holograms[pos] = it }
        }
    }

    private fun renderHologramRawLines(crate: CrateConfig, step: Long): List<String> {
        val lines = crate.hologram.lines
        val anim = crate.hologram.animation
        if (anim.type == HologramAnimationType.NONE || anim.prefixes.isEmpty()) return lines
        val frameIdx = ((step / anim.interval.coerceAtLeast(1)) % anim.prefixes.size).toInt()
        return when (anim.type) {
            HologramAnimationType.TEXT_CHANGE -> {
                val prefix = anim.prefixes[frameIdx]
                lines.mapIndexed { i, line -> if (i == 0) "$prefix$line" else line }
            }
            HologramAnimationType.MULTI_LINE_CHANGE -> lines.mapIndexed { i, line ->
                val prefix = anim.prefixes[(frameIdx + i) % anim.prefixes.size]
                "$prefix$line"
            }
            HologramAnimationType.NONE -> lines
        }
    }

    private fun renderHologramLines(crateId: String, crate: CrateConfig, step: Long): List<Component> {
        val anim = crate.hologram.animation
        val frameIdx = if (anim.type == HologramAnimationType.NONE || anim.prefixes.isEmpty()) {
            0
        } else {
            ((step / anim.interval.coerceAtLeast(1)) % anim.prefixes.size).toInt()
        }
        val cacheKey = if (crateId.isNotEmpty()) "$crateId#$frameIdx" else null
        if (cacheKey != null) {
            holoFrameCache[cacheKey]?.let { return it }
        }
        val rendered = renderHologramRawLines(crate, step)
        val built = HologramText.lines(rendered)
        if (cacheKey != null) holoFrameCache[cacheKey] = built
        return built
    }

    private fun cleanupVisuals(pos: BlockPos, loc: Location?, clearBlock: Boolean) {
        val hologram = holograms.remove(pos)
        val entId = displayEntities.remove(pos)
        rewardHoloUntil.remove(pos)
        if (loc != null) {
            loc.runTask(plugin) {
                hologram?.remove()
                entId?.let { Bukkit.getEntity(it)?.remove() }
                if (clearBlock) {
                    val removedCustom = plugin.worldBridge?.removeAt(loc) == true
                    if (!removedCustom || !loc.block.type.isAir) {
                        loc.block.type = AIR
                    }
                }
            }
        } else {
            hologram?.let { try { it.remove() } catch (_: Throwable) {} }
        }
    }

    /** Removes every hologram and entity display; they are made again by [rebuildVisuals]. */
    fun removeVisuals() = removeAllVisuals()

    private fun removeAllVisuals() {
        for ([pos, hologram] in holograms.entries.toList()) {
            holograms.remove(pos)
            try { hologram.remove() } catch (_: Throwable) {}
        }
        for ([pos, id] in displayEntities.entries.toList()) {
            displayEntities.remove(pos)
            try {
                Bukkit.getEntity(id)?.let { entity ->
                    if (plugin.isEnabled) entity.runTask(plugin) { entity.remove() }
                }
            } catch (_: Throwable) {}
        }
    }
}
