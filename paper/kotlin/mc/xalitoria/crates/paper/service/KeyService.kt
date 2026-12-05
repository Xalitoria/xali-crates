package mc.xalitoria.crates.paper.service

import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.send
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalance
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository
import mc.xalitoria.crates.paper.data.model.FullInventoryPolicy
import net.xalitoria.crates.KeyGiveEvent
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages physical and virtual crate keys and virtual crates, with an online memory cache backed by atomic DB queries.
 */
class KeyService(private val plugin: XaliCrates) {
    private val cache = ConcurrentHashMap<UUID, Map<String, VirtualBalance>>()

    suspend fun load(player: UUID) {
        val data = VirtualBalanceRepository.of(player)
        if (plugin.server.getPlayer(player) != null) cache[player] = data
    }

    fun refresh(player: UUID) {
        if (plugin.server.getPlayer(player) != null) {
            plugin.scope.launch { runCatching { load(player) } }
        }
    }

    fun forget(player: UUID) {
        cache.remove(player)
    }

    fun cachedAll(player: UUID): Map<String, VirtualBalance> = cache[player].orEmpty()

    fun cachedBalance(player: UUID, crateId: String): VirtualBalance = cache[player]?.get(crateId.lowercase()) ?: VirtualBalance.ZERO

    fun totalVirtualKeys(player: UUID): Int = cache[player]?.values?.sumOf { it.keys } ?: 0

    fun countPhysicalKeys(player: Player, crateId: String): Int {
        val id = crateId.lowercase()
        var total = 0
        for (stack in player.inventory.storageContents) {
            if (stack != null && plugin.items.keyCrateIdOf(stack) == id) total += stack.amount
        }
        val offHand = player.inventory.itemInOffHand
        if (!offHand.type.isAir && plugin.items.keyCrateIdOf(offHand) == id) total += offHand.amount
        return total
    }

    /** Counts physical keys for all crates in a single pass over [player]'s inventory and off-hand. */
    fun countAllPhysicalKeys(player: Player): Map<String, Int> {
        val counts = HashMap<String, Int>()
        for (stack in player.inventory.storageContents) {
            if (stack == null || stack.type.isAir) continue
            val id = plugin.items.keyCrateIdOf(stack) ?: continue
            counts[id] = (counts[id] ?: 0) + stack.amount
        }
        val offHand = player.inventory.itemInOffHand
        if (!offHand.type.isAir) {
            plugin.items.keyCrateIdOf(offHand)?.let { id ->
                counts[id] = (counts[id] ?: 0) + offHand.amount
            }
        }
        return counts
    }

    fun hasAnyKey(player: Player, crateId: String): Boolean =
        countPhysicalKeys(player, crateId) > 0 || cachedBalance(player.uniqueId, crateId).keys > 0

    /** Consumes 1 physical key from [player]'s inventory (preferring main hand, then off-hand, then storage); returns true if taken. */
    fun consumePhysicalKey(player: Player, crateId: String): Boolean {
        val id = crateId.lowercase()
        val mainHand = player.inventory.itemInMainHand
        if (plugin.items.keyCrateIdOf(mainHand) == id) {
            if (mainHand.amount <= 1) player.inventory.setItemInMainHand(null)
            else {
                mainHand.amount -= 1
                player.inventory.setItemInMainHand(mainHand)
            }
            return true
        }
        val offHand = player.inventory.itemInOffHand
        if (!offHand.type.isAir && plugin.items.keyCrateIdOf(offHand) == id) {
            if (offHand.amount <= 1) player.inventory.setItemInOffHand(null)
            else {
                offHand.amount -= 1
                player.inventory.setItemInOffHand(offHand)
            }
            return true
        }
        val contents = player.inventory.storageContents
        for (i in contents.indices) {
            val stack = contents[i] ?: continue
            if (plugin.items.keyCrateIdOf(stack) == id) {
                if (stack.amount <= 1) player.inventory.setItem(i, null)
                else {
                    stack.amount -= 1
                    player.inventory.setItem(i, stack)
                }
                return true
            }
        }
        return false
    }

    /** Consumes 1 physical crate item from [player]'s inventory (preferring main hand, then off-hand, then storage); returns true if taken. */
    fun consumePhysicalCrate(player: Player, crateId: String): Boolean {
        val id = crateId.lowercase()
        val mainHand = player.inventory.itemInMainHand
        if (plugin.items.crateIdOf(mainHand) == id) {
            if (mainHand.amount <= 1) player.inventory.setItemInMainHand(null)
            else {
                mainHand.amount -= 1
                player.inventory.setItemInMainHand(mainHand)
            }
            return true
        }
        val offHand = player.inventory.itemInOffHand
        if (!offHand.type.isAir && plugin.items.crateIdOf(offHand) == id) {
            if (offHand.amount <= 1) player.inventory.setItemInOffHand(null)
            else {
                offHand.amount -= 1
                player.inventory.setItemInOffHand(offHand)
            }
            return true
        }
        val contents = player.inventory.storageContents
        for (i in contents.indices) {
            val stack = contents[i] ?: continue
            if (plugin.items.crateIdOf(stack) == id) {
                if (stack.amount <= 1) player.inventory.setItem(i, null)
                else {
                    stack.amount -= 1
                    player.inventory.setItem(i, stack)
                }
                return true
            }
        }
        return false
    }

    /** Gives physical keys to [player], respecting `keys.virtual-on-full-inventory` and XaliRedeem overflow. */
    fun givePhysicalKeys(player: Player, crateId: String, amount: Int): Boolean {
        if (amount <= 0) return false
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return false
        val template = plugin.items.buildKeyItem(id, 1) ?: return false
        val maxStack = template.maxStackSize.coerceAtLeast(1)
        val overflow = mutableListOf<org.bukkit.inventory.ItemStack>()
        var remaining = amount.coerceAtMost(MAX_PHYSICAL_GIVE_BATCH)
        while (remaining > 0) {
            val batch = minOf(remaining, maxStack)
            val stack = template.clone().also { it.amount = batch }
            overflow.addAll(player.inventory.addItem(stack).values)
            remaining -= batch
        }
        val cappedExcess = (amount - MAX_PHYSICAL_GIVE_BATCH).coerceAtLeast(0)
        if (cappedExcess > 0) {
            plugin.scope.launch {
                VirtualBalanceRepository.giveKeys(player.uniqueId, id, cappedExcess)
                refresh(player.uniqueId)
            }
        }
        if (overflow.isNotEmpty()) {
            val overflowCount = overflow.sumOf { it.amount }
            val redeem = plugin.redeemHook
            when {
                plugin.config.data.keys.virtualOnFullInventory -> {
                    plugin.scope.launch {
                        VirtualBalanceRepository.giveKeys(player.uniqueId, id, overflowCount)
                        refresh(player.uniqueId)
                    }
                }
                redeem != null && plugin.config.data.redeem.enabled && plugin.config.data.crates.fullInventory == FullInventoryPolicy.REDEEM -> {
                    redeem.storeOverflow(
                        player = player.uniqueId,
                        crateId = id,
                        crateName = plugin.displayNameOf(id, crate),
                        rewardName = crate.key.item.name ?: "$id Key",
                        items = overflow,
                        icon = overflow.first(),
                    )
                }
                else -> overflow.forEach { player.world.dropItemNaturally(player.location, it) }
            }
        }
        plugin.server.pluginManager.callEvent(KeyGiveEvent(player.uniqueId, id, amount, virtual = false))
        return true
    }

    fun givePhysicalCrates(player: Player, crateId: String, amount: Int): Boolean {
        if (amount <= 0) return false
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return false
        val template = plugin.items.buildCrateItem(id, 1) ?: return false
        val maxStack = template.maxStackSize.coerceAtLeast(1)
        val overflow = mutableListOf<org.bukkit.inventory.ItemStack>()
        var remaining = amount.coerceAtMost(MAX_PHYSICAL_GIVE_BATCH)
        while (remaining > 0) {
            val batch = minOf(remaining, maxStack)
            val stack = template.clone().also { it.amount = batch }
            overflow.addAll(player.inventory.addItem(stack).values)
            remaining -= batch
        }
        val cappedExcess = (amount - MAX_PHYSICAL_GIVE_BATCH).coerceAtLeast(0)
        if (cappedExcess > 0) {
            plugin.scope.launch {
                VirtualBalanceRepository.giveCrates(player.uniqueId, id, cappedExcess)
                refresh(player.uniqueId)
            }
        }
        if (overflow.isNotEmpty()) {
            val redeem = plugin.redeemHook
            if (redeem != null && plugin.config.data.redeem.enabled && plugin.config.data.crates.fullInventory == FullInventoryPolicy.REDEEM) {
                redeem.storeOverflow(
                    player = player.uniqueId,
                    crateId = id,
                    crateName = plugin.displayNameOf(id, crate),
                    rewardName = plugin.displayNameOf(id, crate),
                    items = overflow,
                    icon = overflow.first(),
                )
            } else {
                overflow.forEach { player.world.dropItemNaturally(player.location, it) }
            }
        }
        return true
    }

    suspend fun giveVirtualKeys(player: UUID, crateId: String, amount: Int): Int {
        val id = crateId.lowercase()
        val total = VirtualBalanceRepository.giveKeys(player, id, amount)
        refresh(player)
        plugin.runTask {
            plugin.server.pluginManager.callEvent(KeyGiveEvent(player, id, amount, virtual = true))
        }
        return total
    }

    suspend fun takeVirtualKeys(player: UUID, crateId: String, amount: Int): Int {
        val id = crateId.lowercase()
        val taken = VirtualBalanceRepository.takeKeys(player, id, amount)
        refresh(player)
        return taken
    }

    suspend fun giveVirtualCrates(player: UUID, crateId: String, amount: Int): Int {
        val id = crateId.lowercase()
        val total = VirtualBalanceRepository.giveCrates(player, id, amount)
        refresh(player)
        return total
    }

    suspend fun takeVirtualCrates(player: UUID, crateId: String, amount: Int): Int {
        val id = crateId.lowercase()
        val taken = VirtualBalanceRepository.takeCrates(player, id, amount)
        refresh(player)
        return taken
    }

    /** Withdraws [amount] virtual keys into physical key items (or all of [crateId] when [claimAll] is true). */
    fun claimKey(player: Player, crateId: String, amount: Int, claimAll: Boolean = false, after: Runnable? = null) {
        if (!player.isOnline || player.isDead) {
            after?.run()
            return
        }
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: run {
            player fail plugin.messageConfig.data.commands.unknownCrate(plugin.filler, crateId)
            after?.run()
            return
        }
        val msg = plugin.messageConfig.data
        val want = if (claimAll) Int.MAX_VALUE else amount.coerceAtLeast(1)
        val playerId = player.uniqueId
        plugin.scope.launch {
            val taken = withContext(NonCancellable) {
                val count = VirtualBalanceRepository.takeKeys(playerId, id, want)
                runCatching { load(playerId) }
                count
            }
            val refundOnRetire: () -> Unit = {
                if (taken > 0) plugin.scope.launch(NonCancellable) {
                    runCatching { VirtualBalanceRepository.giveKeys(playerId, id, taken) }
                    runCatching { load(playerId) }
                }
            }
            if (!plugin.isEnabled) {
                refundOnRetire()
                return@launch
            }
            val scheduled = runCatching {
                player.scheduler.run(plugin, {
                    if (!player.isOnline || player.isDead) {
                        refundOnRetire()
                        return@run
                    }
                    val display = plugin.displayNameOf(id, crate)
                    if (taken <= 0) {
                        player send if (claimAll) msg.keys.noneToClaimCrate(plugin.filler, display) else msg.keys.notEnough(plugin.filler, want, display)
                    } else {
                        givePhysicalKeys(player, id, taken)
                        player send msg.keys.claimed(plugin.filler, taken, display)
                    }
                    after?.run()
                }, { refundOnRetire() })
            }.getOrNull()
            if (scheduled == null) refundOnRetire()
        }
    }

    /** Withdraws all virtual keys across every loaded crate into physical key items. */
    fun claimAllKeys(player: Player, after: Runnable? = null) {
        if (!player.isOnline || player.isDead) {
            after?.run()
            return
        }
        val msg = plugin.messageConfig.data
        val playerId = player.uniqueId
        plugin.scope.launch {
            val claimed = withContext(NonCancellable) {
                val balances = VirtualBalanceRepository.of(playerId).filter { [id, bal] -> bal.keys > 0 && id in plugin.crates }
                val takenMap = linkedMapOf<String, Int>()
                for (id in balances.keys.sorted()) {
                    val taken = VirtualBalanceRepository.takeKeys(playerId, id, Int.MAX_VALUE)
                    if (taken > 0) takenMap[id] = taken
                }
                if (takenMap.isNotEmpty()) runCatching { load(playerId) }
                takenMap
            }
            val refundOnRetire: () -> Unit = {
                if (claimed.isNotEmpty()) plugin.scope.launch(NonCancellable) {
                    for ([id, taken] in claimed) runCatching { VirtualBalanceRepository.giveKeys(playerId, id, taken) }
                    runCatching { load(playerId) }
                }
            }
            if (!plugin.isEnabled) {
                refundOnRetire()
                return@launch
            }
            val scheduled = runCatching {
                player.scheduler.run(plugin, {
                    if (!player.isOnline || player.isDead) {
                        refundOnRetire()
                        return@run
                    }
                    if (claimed.isEmpty()) {
                        player send msg.keys.noneToClaim
                    } else {
                        for ([id, taken] in claimed) {
                            val display = plugin.crates[id]?.let { plugin.displayNameOf(id, it) } ?: id
                            givePhysicalKeys(player, id, taken)
                            player send msg.keys.claimed(plugin.filler, taken, display)
                        }
                    }
                    after?.run()
                }, { refundOnRetire() })
            }.getOrNull()
            if (scheduled == null) refundOnRetire()
        }
    }

    /** Deposits up to [amount] physical keys from [player]'s inventory into virtual keys. */
    fun depositKey(player: Player, crateId: String, amount: Int, after: Runnable? = null) {
        if (!player.isOnline || player.isDead) {
            after?.run()
            return
        }
        val msg = plugin.messageConfig.data
        if (!plugin.config.data.virtual.allowKeyDeposit) {
            player send msg.keys.depositDisabled
            after?.run()
            return
        }
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: run {
            player fail msg.commands.unknownCrate(plugin.filler, crateId)
            after?.run()
            return
        }
        var removed = 0
        val want = amount.coerceAtLeast(1)
        val contents = player.inventory.storageContents
        for (i in contents.indices) {
            if (removed >= want) break
            val stack = contents[i] ?: continue
            if (plugin.items.keyCrateIdOf(stack) != id) continue
            val take = minOf(stack.amount, want - removed)
            if (take >= stack.amount) player.inventory.setItem(i, null)
            else {
                stack.amount -= take
                player.inventory.setItem(i, stack)
            }
            removed += take
        }
        if (removed < want) {
            val offHand = player.inventory.itemInOffHand
            if (!offHand.type.isAir && plugin.items.keyCrateIdOf(offHand) == id) {
                val take = minOf(offHand.amount, want - removed)
                if (take >= offHand.amount) player.inventory.setItemInOffHand(null)
                else {
                    offHand.amount -= take
                    player.inventory.setItemInOffHand(offHand)
                }
                removed += take
            }
        }
        if (removed == 0) {
            player send msg.keys.noneToDeposit(plugin.filler, plugin.displayNameOf(id, crate))
            after?.run()
            return
        }
        val deposited = removed
        val playerId = player.uniqueId
        plugin.scope.launch {
            withContext(NonCancellable) {
                VirtualBalanceRepository.giveKeys(playerId, id, deposited)
                runCatching { load(playerId) }
            }
            if (plugin.isEnabled) {
                player.runTask(plugin) {
                    player send msg.keys.deposited(plugin.filler, deposited, plugin.displayNameOf(id, crate))
                    after?.run()
                }
            }
        }
    }

    /** Deposits every physical crate key in [player]'s inventory into virtual storage. */
    fun depositAllKeys(player: Player, after: Runnable? = null) {
        if (!player.isOnline || player.isDead) {
            after?.run()
            return
        }
        val msg = plugin.messageConfig.data
        if (!plugin.config.data.virtual.allowKeyDeposit) {
            player send msg.keys.depositDisabled
            after?.run()
            return
        }
        val removedByCrate = linkedMapOf<String, Int>()
        val contents = player.inventory.storageContents
        for (i in contents.indices) {
            val stack = contents[i] ?: continue
            val id = plugin.items.keyCrateIdOf(stack) ?: continue
            if (id !in plugin.crates) continue
            removedByCrate[id] = (removedByCrate[id] ?: 0) + stack.amount
            player.inventory.setItem(i, null)
        }
        val offHand = player.inventory.itemInOffHand
        if (!offHand.type.isAir) {
            val id = plugin.items.keyCrateIdOf(offHand)
            if (id != null && id in plugin.crates) {
                removedByCrate[id] = (removedByCrate[id] ?: 0) + offHand.amount
                player.inventory.setItemInOffHand(null)
            }
        }
        if (removedByCrate.isEmpty()) {
            player send msg.keys.noneToDepositAny
            after?.run()
            return
        }
        val playerId = player.uniqueId
        plugin.scope.launch {
            withContext(NonCancellable) {
                for ([id, count] in removedByCrate) {
                    VirtualBalanceRepository.giveKeys(playerId, id, count)
                }
                runCatching { load(playerId) }
            }
            if (plugin.isEnabled) {
                player.runTask(plugin) {
                    for ([id, count] in removedByCrate.toSortedMap()) {
                        val display = plugin.crates[id]?.let { plugin.displayNameOf(id, it) } ?: id
                        player send msg.keys.deposited(plugin.filler, count, display)
                    }
                    after?.run()
                }
            }
        }
    }

    private companion object {
        /** Upper bound on physical items materialized in a single call to prevent region-thread stalls / entity floods. */
        const val MAX_PHYSICAL_GIVE_BATCH = 2304
    }
}
