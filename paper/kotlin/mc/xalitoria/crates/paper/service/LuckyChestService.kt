package mc.xalitoria.crates.paper.service

import com.xalitoria.util.paper.hasAnyPermission
import com.xalitoria.util.paper.runTask
import com.xalitoria.util.message.send
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.db.repository.BlockPos
import mc.xalitoria.crates.paper.data.model.BlockFilterMode
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.LuckyChestConfig
import mc.xalitoria.crates.paper.data.model.ObtainMethod
import net.xalitoria.crates.LuckyChestSpawnEvent
import org.bukkit.GameMode
import org.bukkit.Material
import org.bukkit.block.Block
import org.bukkit.block.BlockFace
import org.bukkit.block.TileState
import org.bukkit.entity.Player
import java.util.EnumSet
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Handles mining-spawned lucky chests (`obtain: LUCKY_CHEST`), tracking player-placed blocks in memory so players
 * cannot place and re-break blocks to farm lucky chests.
 */
class LuckyChestService(private val plugin: XaliCrates) {
    private class CompiledEntry(
        val id: String,
        val crate: CrateConfig,
        val config: LuckyChestConfig,
        val permNode: String,
        val worldsLower: Set<String>,
        val materials: Set<Material>,
        val unknownBlocks: Set<String>,
    )

    private class CompiledLucky(
        val cratesRef: Map<String, CrateConfig>,
        val entries: List<CompiledEntry>,
    )

    @Volatile
    private var compiled: CompiledLucky? = null

    private val playerPlacedBlocks = object : LinkedHashSet<BlockPos>() {}
    private val disabledPlayers = ConcurrentHashMap.newKeySet<UUID>()

    private fun activeEntries(): List<CompiledEntry> {
        val current = plugin.crates
        compiled?.let { if (it.cratesRef === current) return it.entries }
        val built = ArrayList<CompiledEntry>()
        for ([id, crate] in current) {
            if (!crate.enabled || crate.obtain != ObtainMethod.LUCKY_CHEST) continue
            val lc = crate.luckyChest ?: continue
            if (lc.chance <= 0.0) continue
            val worlds = if (lc.worlds.isEmpty()) emptySet() else lc.worlds.mapTo(HashSet(lc.worlds.size)) { it.lowercase() }
            val mats = EnumSet.noneOf(Material::class.java)
            val unknown = HashSet<String>()
            for (raw in lc.blocks) {
                val mat = Material.matchMaterial(raw)
                if (mat != null) mats.add(mat) else unknown.add(raw.uppercase())
            }
            built.add(CompiledEntry(id, crate, lc, "${Permissions.LUCKY_CHEST}.$id", worlds, mats, unknown))
        }
        compiled = CompiledLucky(current, built)
        return built
    }

    fun recordPlacedBlock(block: Block) {
        if (plugin.config.data.luckyChest.allowPlacedBlocks || activeEntries().isEmpty()) return
        val pos = BlockPos(block.world.name, block.x, block.y, block.z)
        synchronized(playerPlacedBlocks) {
            playerPlacedBlocks.remove(pos)
            playerPlacedBlocks.add(pos)
            while (playerPlacedBlocks.size > MAX_PLACED_BLOCKS) {
                val iter = playerPlacedBlocks.iterator()
                if (iter.hasNext()) {
                    iter.next().run {}
                    iter.remove()
                }
            }
        }
    }

    fun clearPlacedBlock(block: Block): Boolean {
        synchronized(playerPlacedBlocks) {
            if (playerPlacedBlocks.isEmpty()) return false
            val pos = BlockPos(block.world.name, block.x, block.y, block.z)
            return playerPlacedBlocks.remove(pos)
        }
    }

    /** Tracks piston-shifted blocks as player-placed so piston + Silk Touch cannot farm lucky chests. */
    fun handlePistonMove(blocks: List<Block>, direction: BlockFace) {
        if (blocks.isEmpty() || plugin.config.data.luckyChest.allowPlacedBlocks || activeEntries().isEmpty()) return
        synchronized(playerPlacedBlocks) {
            val movedTargets = ArrayList<BlockPos>(blocks.size)
            for (block in blocks) {
                val oldPos = BlockPos(block.world.name, block.x, block.y, block.z)
                playerPlacedBlocks.remove(oldPos)
                val dest = block.getRelative(direction)
                movedTargets.add(BlockPos(dest.world.name, dest.x, dest.y, dest.z))
            }
            for (pos in movedTargets) {
                playerPlacedBlocks.remove(pos)
                playerPlacedBlocks.add(pos)
            }
            while (playerPlacedBlocks.size > MAX_PLACED_BLOCKS) {
                val iter = playerPlacedBlocks.iterator()
                if (iter.hasNext()) {
                    iter.next().run {}
                    iter.remove()
                }
            }
        }
    }

    fun isEnabledFor(player: UUID): Boolean = player !in disabledPlayers

    fun togglePlayer(player: Player): Boolean = setPlayer(player, !isEnabledFor(player.uniqueId))

    fun setPlayer(player: Player, enabled: Boolean): Boolean {
        if (enabled) disabledPlayers.remove(player.uniqueId) else disabledPlayers.add(player.uniqueId)
        player send plugin.messageConfig.data.lucky.toggle.get(enabled)
        return enabled
    }

    /** Called on [org.bukkit.event.block.BlockBreakEvent] (on the block/player region thread). */
    fun handleBlockBreak(player: Player, block: Block, random: Random = Random.Default): Boolean {
        val entries = activeEntries()
        if (entries.isEmpty()) return false
        val wasPlaced = clearPlacedBlock(block)
        if (wasPlaced && !plugin.config.data.luckyChest.allowPlacedBlocks) return false
        if (!isEnabledFor(player.uniqueId)) return false
        if (player.gameMode == GameMode.CREATIVE && !plugin.config.data.luckyChest.allowCreative) return false

        val blockType = block.type
        val worldLower = block.world.name.lowercase()
        val isTileBlock by lazy(LazyThreadSafetyMode.NONE) { block.state is TileState }

        for (entry in entries) {
            val id = entry.id
            val crate = entry.crate
            val lc = entry.config
            if (lc.requirePermission && !player.hasAnyPermission(Permissions.LUCKY_CHEST, entry.permNode)) continue
            if (entry.worldsLower.isNotEmpty() && worldLower !in entry.worldsLower) continue
            val explicitlyWhitelisted = lc.blockFilter == BlockFilterMode.WHITELIST && lc.blocks.isNotEmpty() &&
                (blockType in entry.materials || (entry.unknownBlocks.isNotEmpty() && blockType.name in entry.unknownBlocks))
            if (lc.blocks.isNotEmpty()) {
                val listed = blockType in entry.materials || (entry.unknownBlocks.isNotEmpty() && blockType.name in entry.unknownBlocks)
                val allowed = if (lc.blockFilter == BlockFilterMode.WHITELIST) listed else !listed
                if (!allowed) continue
            }
            val giveItem = lc.giveItemInstead ?: plugin.config.data.luckyChest.giveItemInstead
            // Never replace a container/spawner/tile entity block with a lucky chest unless explicitly whitelisted.
            if (!giveItem && !explicitlyWhitelisted && isTileBlock) continue
            if (random.nextDouble(0.0, 100.0) >= lc.chance) continue

            val event = LuckyChestSpawnEvent(player, id, block, block.location)
            plugin.server.pluginManager.callEvent(event)
            if (event.isCancelled) continue

            if (giveItem) {
                plugin.keys.givePhysicalCrates(player, id, 1)
            } else {
                val loc = block.location.clone()
                loc.runTask(plugin) {
                    if (plugin.placed.at(loc) == null) plugin.placed.place(loc, id, setBlock = true, player = player)
                }
            }
            player send plugin.messageConfig.data.lucky.spawned(plugin.filler, plugin.displayNameOf(id, crate))
            return false
        }
        return false
    }

    private companion object {
        const val MAX_PLACED_BLOCKS = 50_000
    }
}
