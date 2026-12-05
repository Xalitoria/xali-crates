package mc.xalitoria.crates.paper.service

import com.xalitoria.util.message.send
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.db.repository.BlockPos
import mc.xalitoria.crates.paper.data.model.BlockFilterMode
import mc.xalitoria.crates.paper.data.model.ObtainMethod
import net.xalitoria.crates.LuckyChestSpawnEvent
import org.bukkit.GameMode
import org.bukkit.block.Block
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**
 * Handles mining-spawned lucky chests (`obtain: LUCKY_CHEST`), tracking player-placed blocks in memory so players
 * cannot place and re-break blocks to farm lucky chests.
 */
class LuckyChestService(private val plugin: XaliCrates) {
    private val playerPlacedBlocks = object : LinkedHashSet<BlockPos>() {}
    private val disabledPlayers = ConcurrentHashMap.newKeySet<UUID>()

    fun recordPlacedBlock(block: Block) {
        if (plugin.config.data.luckyChest.allowPlacedBlocks) return
        val pos = BlockPos(block.world.name, block.x, block.y, block.z)
        synchronized(playerPlacedBlocks) {
            playerPlacedBlocks.remove(pos)
            playerPlacedBlocks.add(pos)
            while (playerPlacedBlocks.size > MAX_PLACED_BLOCKS) {
                val iter = playerPlacedBlocks.iterator()
                if (iter.hasNext()) {
                    iter.next()
                    iter.remove()
                }
            }
        }
    }

    fun clearPlacedBlock(block: Block): Boolean {
        val pos = BlockPos(block.world.name, block.x, block.y, block.z)
        return synchronized(playerPlacedBlocks) { playerPlacedBlocks.remove(pos) }
    }

    /** Tracks piston-shifted blocks as player-placed so piston + Silk Touch cannot farm lucky chests. */
    fun handlePistonMove(blocks: List<Block>, direction: org.bukkit.block.BlockFace) {
        if (blocks.isEmpty() || plugin.config.data.luckyChest.allowPlacedBlocks) return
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
                    iter.next()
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
        val wasPlaced = clearPlacedBlock(block)
        if (wasPlaced && !plugin.config.data.luckyChest.allowPlacedBlocks) return false
        if (!isEnabledFor(player.uniqueId)) return false
        if (player.gameMode == GameMode.CREATIVE && !plugin.config.data.luckyChest.allowCreative) return false

        val blockMat = block.type.name
        val worldName = block.world.name

        for ([id, crate] in plugin.crates) {
            if (!crate.enabled || crate.obtain != ObtainMethod.LUCKY_CHEST) continue
            val lc = crate.luckyChest ?: continue
            if (lc.requirePermission && !player.hasPermission(Permissions.LUCKY_CHEST) && !player.hasPermission("${Permissions.LUCKY_CHEST}.$id")) {
                continue
            }
            if (lc.worlds.isNotEmpty() && lc.worlds.none { it.equals(worldName, ignoreCase = true) }) continue
            if (lc.blocks.isNotEmpty()) {
                val listed = lc.blocks.any { it.equals(blockMat, ignoreCase = true) }
                val allowed = if (lc.blockFilter == BlockFilterMode.WHITELIST) listed else !listed
                if (!allowed) continue
            }
            if (lc.chance <= 0.0 || random.nextDouble(0.0, 100.0) >= lc.chance) continue

            val event = LuckyChestSpawnEvent(player, id, block, block.location)
            plugin.server.pluginManager.callEvent(event)
            if (event.isCancelled) continue

            val giveItem = lc.giveItemInstead ?: plugin.config.data.luckyChest.giveItemInstead
            if (giveItem) {
                plugin.keys.givePhysicalCrates(player, id, 1)
            } else {
                plugin.placed.place(block.location, id, setBlock = true)
            }
            player send plugin.messageConfig.data.lucky.spawned(plugin.filler, plugin.displayNameOf(id, crate))
            return !giveItem
        }
        return false
    }

    private companion object {
        const val MAX_PLACED_BLOCKS = 50_000
    }
}
