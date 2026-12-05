package mc.xalitoria.crates.paper.service

import com.xalitoria.util.bukkit.runConsoleCommand
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.message.send
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.db.repository.CooldownRepository
import mc.xalitoria.crates.paper.data.db.repository.HistoryRecord
import mc.xalitoria.crates.paper.data.db.repository.HistoryRepository
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRecord
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.FullInventoryPolicy
import mc.xalitoria.crates.paper.data.model.ObtainMethod
import mc.xalitoria.crates.paper.data.model.RedeemDeliveryMode
import net.xalitoria.crates.CrateOpenEvent
import net.xalitoria.crates.CratePreOpenEvent
import net.xalitoria.crates.KeyUseEvent
import net.xalitoria.crates.RewardInfo
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Orchestrates crate opening checks, confirmations, cooldowns, key & economy consumption, batch shift-click opening,
 * animation dispatch, reward delivery (with soft XaliRedeem overflow & ad-hoc reward routing), and history logging.
 */
class CrateOpenService(private val plugin: XaliCrates) {
    private val cooldowns = ConcurrentHashMap<UUID, ConcurrentHashMap<Pair<String, String>, Long>>()
    private val historyCache = ConcurrentHashMap<UUID, MutableList<HistoryRecord>>()
    private val confirmUntil = ConcurrentHashMap<Pair<UUID, String>, Long>()
    private val lastClickMs = ConcurrentHashMap<UUID, Long>()
    private val openingInFlight = ConcurrentHashMap.newKeySet<UUID>()
    private val lastPlayerByCrate = ConcurrentHashMap<String, String>()
    private val lastRewardIdByCrate = ConcurrentHashMap<String, String>()
    private val lastRewardNameByCrate = ConcurrentHashMap<String, String>()
    private val activeOpenings = AtomicInteger(0)

    suspend fun loadPlayer(player: UUID) {
        val activeCooldowns = CooldownRepository.activeOf(player)
        val recentHistory = HistoryRepository.recent(player, 50)
        if (plugin.server.getPlayer(player) != null) {
            cooldowns[player] = ConcurrentHashMap(activeCooldowns)
            historyCache[player] = java.util.Collections.synchronizedList(recentHistory.toMutableList())
        }
    }

    fun forgetPlayer(player: UUID) {
        cooldowns.remove(player)
        historyCache.remove(player)
        lastClickMs.remove(player)
        openingInFlight.remove(player)
        confirmUntil.keys.removeIf { it.first == player }
    }

    fun cachedHistory(player: UUID): List<HistoryRecord> {
        val list = historyCache[player] ?: return emptyList()
        return synchronized(list) { list.toList() }
    }

    fun lastOpenedBy(crateId: String): String? = lastPlayerByCrate[crateId.lowercase()]
    fun lastRewardId(crateId: String): String? = lastRewardIdByCrate[crateId.lowercase()]
    fun lastRewardName(crateId: String): String? = lastRewardNameByCrate[crateId.lowercase()]

    fun remainingCooldownSeconds(player: Player, crateId: String, placed: PlacedCrateRecord?): Long {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return 0L
        val bypass = crate.cooldown.bypassPermission
        if (!bypass.isNullOrBlank() && player.hasPermission(bypass)) return 0L
        val locKey = if (crate.cooldown.perLocation && placed != null) placed.blockKey.asKey() else ""
        val exp = cooldowns[player.uniqueId]?.get(id to locKey) ?: return 0L
        val rem = exp - System.currentTimeMillis()
        return if (rem <= 0L) 0L else (rem + 999L) / 1000L
    }

    fun canOpenNow(player: Player, crateId: String): Boolean {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return false
        if (!crate.enabled || crate.isMultiCrate) return false
        if (!crate.permission.isNullOrBlank() && !player.hasPermission(crate.permission)) return false
        if (remainingCooldownSeconds(player, id, null) > 0L) return false
        val hasKey = !crate.key.required || plugin.keys.hasAnyKey(player, id)
        val hasMoney = crate.cost.amount <= 0.0 || (plugin.economyHook?.has(player, crate.cost.amount, crate.cost.currency) == true)
        return if (crate.key.required && crate.cost.amount > 0.0 && crate.cost.keyOrEconomy) {
            hasKey || hasMoney
        } else {
            hasKey && hasMoney
        }
    }

    /**
     * Entry point for opening a crate (from clicking a placed crate, XaliMenu, or `/xcrates open`).
     */
    fun open(
        player: Player,
        crateId: String,
        placed: PlacedCrateRecord?,
        force: Boolean = false,
        skipAnimation: Boolean = false,
        virtual: Boolean = false,
        openAllShiftClick: Boolean = false,
        silent: Boolean = false,
        onConfirmedStart: (() -> Boolean)? = null,
    ): Boolean {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return false
        if (!player.isOnline || player.isDead) return false
        val msg = plugin.messageConfig.data
        val crateDisplay = plugin.displayNameOf(id, crate)

        if (!force) {
            val now = System.currentTimeMillis()
            val prev = lastClickMs.put(player.uniqueId, now) ?: 0L
            if (now - prev < 300L) return false
        }

        if (!crate.enabled) {
            player send msg.crate.disabled
            if (player.hasPermission(Permissions.ADMIN)) player send msg.crate.disabledAdmin
            return false
        }

        if (crate.isMultiCrate) {
            return plugin.menuHook.openCratesHub(player, id)
        }

        if (plugin.animations.isInAnimation(player.uniqueId) || player.uniqueId in openingInFlight) {
            player send msg.crate.alreadyOpening
            return false
        }

        if (!force && activeOpenings.get() >= plugin.config.data.crates.maxConcurrentOpenings) {
            player send msg.crate.maxOpening
            return false
        }

        val isBatchMode = !force && openAllShiftClick && plugin.config.data.keys.shiftClickOpenAll && crate.obtain == ObtainMethod.STATIC && crate.key.required
        val effectiveSkipAnimation = skipAnimation || (!force && openAllShiftClick && plugin.config.data.keys.shiftClickOpenAll && crate.obtain == ObtainMethod.STATIC && !crate.key.required)

        if (!force) {
            if (player.gameMode == GameMode.CREATIVE && !plugin.config.data.crates.openCreative) {
                player send msg.crate.denyCreative
                pushBack(player, placed != null)
                return false
            }
            if (!crate.permission.isNullOrBlank() && !player.hasPermission(crate.permission)) {
                player send msg.crate.noPermission
                pushBack(player, placed != null)
                return false
            }
            val rem = remainingCooldownSeconds(player, id, placed)
            if (rem > 0L) {
                player send msg.crate.cooldown(plugin.filler, rem, crateDisplay)
                pushBack(player, placed != null)
                return false
            }
            val policy = effectiveFullInventoryPolicy(crate)
            val neededSlots = if (crate.opening.requiredSlots >= 0) crate.opening.requiredSlots else plugin.config.data.crates.requiredSlots
            if (policy == FullInventoryPolicy.DENY && freeSlots(player) < neededSlots) {
                player send msg.crate.inventoryFull(plugin.filler, neededSlots)
                pushBack(player, placed != null)
                return false
            }
            if (virtual && plugin.config.data.virtual.requireVirtualCrateAndKey &&
                plugin.keys.cachedBalance(player.uniqueId, id).crates <= 0
            ) {
                player send msg.crate.missingVirtualCrate(plugin.filler, crateDisplay)
                return false
            }
            // Verify basic key/economy eligibility before asking for confirmation so players without a key fail immediately.
            val hasKeyNow = !crate.key.required || plugin.keys.hasAnyKey(player, id)
            val costNow = crate.cost.amount.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
            val ecoNow = plugin.economyHook
            val keyOrEcoNow = crate.key.required && costNow > 0.0 && crate.cost.keyOrEconomy
            val needKeyNow = crate.key.required && (!keyOrEcoNow || hasKeyNow)
            val needEcoNow = costNow > 0.0 && (!keyOrEcoNow || !hasKeyNow)
            if (needKeyNow && !hasKeyNow) {
                player send msg.crate.missingKey(plugin.filler, crateDisplay, crate.key.item.name ?: crate.key.item.material)
                pushBack(player, placed != null)
                return false
            }
            if (needEcoNow && (ecoNow == null || !ecoNow.has(player, costNow, crate.cost.currency))) {
                player send msg.crate.insufficientFunds(plugin.filler, ecoNow?.format(costNow, crate.cost.currency) ?: costNow.toString(), crateDisplay)
                pushBack(player, placed != null)
                return false
            }
            // Confirmation flow for normal open or shift-click open-all
            val needsConfirm = if (isBatchMode) {
                plugin.config.data.keys.shiftClickConfirm
            } else {
                plugin.config.data.crates.confirmOpen
            }
            if (needsConfirm) {
                val key = player.uniqueId to "$id:${isBatchMode}"
                val now = System.currentTimeMillis()
                val existing = confirmUntil[key]
                if (existing == null || existing < now) {
                    val timeoutMs = runCatching { parseDuration("confirm-timeout", plugin.config.data.crates.confirmTimeout).inWholeMilliseconds }.getOrDefault(3000L)
                    confirmUntil[key] = now + timeoutMs
                    val seconds = (timeoutMs + 999L) / 1000L
                    player send if (isBatchMode) msg.crate.confirmOpenAll(plugin.filler, seconds, crateDisplay) else msg.crate.confirmOpen(plugin.filler, seconds, crateDisplay)
                    return false
                }
                confirmUntil.remove(key)
            }
        }

        val singleUseClaimed = placed != null && crate.obtain != ObtainMethod.STATIC
        if (singleUseClaimed && !plugin.placed.claimSingleUse(placed!!.blockKey)) {
            return false
        }
        val releaseClaim = {
            if (singleUseClaimed) plugin.placed.releaseSingleUse(placed!!.blockKey)
        }

        val preEvent = CratePreOpenEvent(player, id, virtual, effectiveSkipAnimation || isBatchMode)
        plugin.server.pluginManager.callEvent(preEvent)
        if (preEvent.isCancelled) {
            releaseClaim()
            return false
        }

        // Shift-click open-all batch mode on static crates
        if (isBatchMode) {
            return openBatch(player, id, crate, placed, virtual)
        }

        val openLoc = placed?.let { rec ->
            Bukkit.getWorld(rec.world)?.let { Location(it, rec.x.toDouble(), rec.y.toDouble(), rec.z.toDouble()) }
        } ?: player.location

        if (force) {
            if (onConfirmedStart != null && !onConfirmedStart()) {
                releaseClaim()
                return false
            }
            startOpening(player, id, crate, placed, openLoc, effectiveSkipAnimation, virtual, silent)
            return true
        }

        // Consume payment (key and/or economy) cleanly
        val ok = consumePaymentAndStart(player, id, crate, placed, openLoc, effectiveSkipAnimation, virtual, silent, onConfirmedStart, releaseClaim)
        if (!ok) releaseClaim()
        return ok
    }

    private fun consumePaymentAndStart(
        player: Player,
        crateId: String,
        crate: CrateConfig,
        placed: PlacedCrateRecord?,
        openLoc: Location,
        skipAnimation: Boolean,
        virtual: Boolean,
        silent: Boolean = false,
        onConfirmedStart: (() -> Boolean)? = null,
        onAbortClaim: () -> Unit = {},
    ): Boolean {
        val msg = plugin.messageConfig.data
        val crateDisplay = plugin.displayNameOf(crateId, crate)
        val hasPhysical = plugin.keys.countPhysicalKeys(player, crateId) > 0
        val hasVirtual = plugin.keys.cachedBalance(player.uniqueId, crateId).keys > 0
        val hasKey = hasPhysical || hasVirtual
        val cost = crate.cost.amount.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val eco = plugin.economyHook

        val keyRequired = crate.key.required
        val keyOrEco = keyRequired && cost > 0.0 && crate.cost.keyOrEconomy

        val useKey = keyRequired && (!keyOrEco || hasKey)
        val useEco = cost > 0.0 && (!keyOrEco || !hasKey)

        if (useKey && !hasKey) {
            player send msg.crate.missingKey(plugin.filler, crateDisplay, crate.key.item.name ?: crate.key.item.material)
            pushBack(player, placed != null)
            return false
        }
        if (useEco) {
            if (eco == null || !eco.has(player, cost, crate.cost.currency)) {
                player send msg.crate.insufficientFunds(plugin.filler, eco?.format(cost, crate.cost.currency) ?: cost.toString(), crateDisplay)
                pushBack(player, placed != null)
                return false
            }
        }

        val preferPhysical = plugin.config.data.keys.prioritizePhysical
        val takeVirtualKey = useKey && (!preferPhysical && hasVirtual || !hasPhysical)

        if (useKey) {
            val keyEvent = KeyUseEvent(player, crateId, takeVirtualKey)
            plugin.server.pluginManager.callEvent(keyEvent)
            if (keyEvent.isCancelled) return false
        }

        if (useEco && !eco!!.withdraw(player, cost, crate.cost.currency)) {
            player send msg.crate.insufficientFunds(plugin.filler, eco.format(cost, crate.cost.currency), crateDisplay)
            return false
        }

        val consumeVirtualCrate = virtual && plugin.config.data.virtual.requireVirtualCrateAndKey
        if (!takeVirtualKey && !consumeVirtualCrate) {
            if (useKey && !plugin.keys.consumePhysicalKey(player, crateId)) {
                if (useEco) eco?.deposit(player, cost, crate.cost.currency)
                player send msg.crate.missingKey(plugin.filler, crateDisplay, crate.key.item.name ?: crate.key.item.material)
                return false
            }
            if (onConfirmedStart != null && !onConfirmedStart()) {
                if (useEco) eco?.deposit(player, cost, crate.cost.currency)
                if (useKey) plugin.keys.givePhysicalKeys(player, crateId, 1)
                return false
            }
            applyCooldown(player, crateId, crate, placed)
            startOpening(player, crateId, crate, placed, openLoc, skipAnimation, virtual, silent)
            return true
        }

        if (!openingInFlight.add(player.uniqueId)) {
            if (useEco) eco?.deposit(player, cost, crate.cost.currency)
            player send msg.crate.alreadyOpening
            return false
        }

        val playerId = player.uniqueId
        // Atomic async DB consumption for virtual key / virtual crate
        plugin.scope.launch {
            var keyOk = false
            var crateOk = false
            try {
                withContext(NonCancellable) {
                    keyOk = if (takeVirtualKey) VirtualBalanceRepository.consumeKeys(playerId, crateId, 1) else true
                    crateOk = if (keyOk && consumeVirtualCrate) VirtualBalanceRepository.consumeCrates(playerId, crateId, 1) else keyOk
                    if (keyOk && !crateOk && takeVirtualKey) VirtualBalanceRepository.giveKeys(playerId, crateId, 1)
                    runCatching { plugin.keys.load(playerId) }
                }
            } catch (e: Throwable) {
                openingInFlight.remove(playerId)
                onAbortClaim()
                if (useEco) runCatching { eco?.deposit(player, cost, crate.cost.currency) }
                if (keyOk && takeVirtualKey && !crateOk) {
                    plugin.scope.launch(NonCancellable) {
                        runCatching { VirtualBalanceRepository.giveKeys(playerId, crateId, 1) }
                        runCatching { plugin.keys.load(playerId) }
                    }
                }
                plugin.logger.warning("Failed to consume virtual crate balance for ${player.name}: ${e.message}")
                return@launch
            }

            val refundOnRetire: () -> Unit = {
                openingInFlight.remove(playerId)
                onAbortClaim()
                if (useEco) runCatching { eco?.deposit(player, cost, crate.cost.currency) }
                if (keyOk && crateOk && (takeVirtualKey || consumeVirtualCrate)) {
                    plugin.scope.launch(NonCancellable) {
                        if (takeVirtualKey) runCatching { VirtualBalanceRepository.giveKeys(playerId, crateId, 1) }
                        if (consumeVirtualCrate) runCatching { VirtualBalanceRepository.giveCrates(playerId, crateId, 1) }
                    }
                }
            }

            if (!plugin.isEnabled) {
                refundOnRetire()
                return@launch
            }

            val scheduled = runCatching {
                player.scheduler.run(plugin, {
                    openingInFlight.remove(playerId)
                    if (!player.isOnline || player.isDead) {
                        refundOnRetire()
                        return@run
                    }
                    if (!keyOk || !crateOk) {
                        onAbortClaim()
                        if (useEco) eco?.deposit(player, cost, crate.cost.currency)
                        if (!keyOk) player send msg.crate.missingKey(plugin.filler, crateDisplay, crate.key.item.name ?: crate.key.item.material)
                        else player send msg.crate.missingVirtualCrate(plugin.filler, crateDisplay)
                        return@run
                    }
                    if (useKey && !takeVirtualKey && !plugin.keys.consumePhysicalKey(player, crateId)) {
                        onAbortClaim()
                        if (useEco) eco?.deposit(player, cost, crate.cost.currency)
                        if (consumeVirtualCrate) plugin.scope.launch(NonCancellable) {
                            VirtualBalanceRepository.giveCrates(playerId, crateId, 1)
                            runCatching { plugin.keys.load(playerId) }
                        }
                        player send msg.crate.missingKey(plugin.filler, crateDisplay, crate.key.item.name ?: crate.key.item.material)
                        return@run
                    }
                    if (onConfirmedStart != null && !onConfirmedStart()) {
                        onAbortClaim()
                        if (useEco) eco?.deposit(player, cost, crate.cost.currency)
                        if (useKey && !takeVirtualKey) plugin.keys.givePhysicalKeys(player, crateId, 1)
                        if (takeVirtualKey || consumeVirtualCrate) plugin.scope.launch(NonCancellable) {
                            if (takeVirtualKey) VirtualBalanceRepository.giveKeys(playerId, crateId, 1)
                            if (consumeVirtualCrate) VirtualBalanceRepository.giveCrates(playerId, crateId, 1)
                            runCatching { plugin.keys.load(playerId) }
                        }
                        return@run
                    }
                    applyCooldown(player, crateId, crate, placed)
                    startOpening(player, crateId, crate, placed, openLoc, skipAnimation, virtual, silent)
                }, { refundOnRetire() })
            }.getOrNull()
            if (scheduled == null) refundOnRetire()
        }
        return true
    }

    private fun refundPhysicalOnRetire(player: Player, crateId: String, crate: CrateConfig, count: Int) {
        if (count <= 0) return
        val redeem = plugin.redeemHook
        if (redeem != null && plugin.config.data.redeem.enabled) {
            val template = plugin.items.buildKeyItem(crateId, 1)
            if (template != null) {
                val stacks = mutableListOf<org.bukkit.inventory.ItemStack>()
                var rem = count
                val max = template.maxStackSize.coerceAtLeast(1)
                while (rem > 0) {
                    val part = minOf(rem, max)
                    stacks.add(template.clone().also { it.amount = part })
                    rem -= part
                }
                redeem.storeOverflow(
                    player = player.uniqueId,
                    crateId = crateId,
                    crateName = plugin.displayNameOf(crateId, crate),
                    rewardName = crate.key.item.name ?: "$crateId Key",
                    items = stacks,
                    icon = stacks.first(),
                )
                return
            }
        }
        // Fallback when XaliRedeem is unavailable: keep keys safe in virtual balance rather than losing them.
        plugin.scope.launch(NonCancellable) {
            runCatching { VirtualBalanceRepository.giveKeys(player.uniqueId, crateId, count) }
        }
    }

    private fun openBatch(
        player: Player,
        crateId: String,
        crate: CrateConfig,
        placed: PlacedCrateRecord?,
        virtual: Boolean,
    ): Boolean {
        val msg = plugin.messageConfig.data
        val crateDisplay = plugin.displayNameOf(crateId, crate)
        val maxBatch = plugin.config.data.keys.maxShiftClickOpening
        val physicalAvail = plugin.keys.countPhysicalKeys(player, crateId)
        val cachedBal = plugin.keys.cachedBalance(player.uniqueId, crateId)
        val virtualAvail = cachedBal.keys
        val openLoc = placed?.let { rec ->
            Bukkit.getWorld(rec.world)?.let { Location(it, rec.x.toDouble(), rec.y.toDouble(), rec.z.toDouble()) }
        } ?: player.location

        if (!crate.key.required) {
            return open(player, crateId, placed, force = false, skipAnimation = true, virtual = virtual, openAllShiftClick = false)
        }
        val needEco = crate.cost.amount.isFinite() && crate.cost.amount > 0.0 && !crate.cost.keyOrEconomy
        val eco = plugin.economyHook
        if (needEco && eco == null) {
            player send msg.crate.insufficientFunds(plugin.filler, crate.cost.amount.toString(), crateDisplay)
            pushBack(player, placed != null)
            return false
        }
        val consumeVirtualCrates = virtual && plugin.config.data.virtual.requireVirtualCrateAndKey
        var want = minOf(maxBatch, physicalAvail + virtualAvail)
        if (consumeVirtualCrates) want = minOf(want, cachedBal.crates)
        val neededSlots = crate.opening.requiredSlots
        if (effectiveFullInventoryPolicy(crate) == FullInventoryPolicy.DENY && neededSlots > 0) {
            want = minOf(want, freeSlots(player) / neededSlots)
            if (want <= 0) {
                player send msg.crate.inventoryFull(plugin.filler, neededSlots)
                pushBack(player, placed != null)
                return false
            }
        }
        if (want <= 0) {
            if (consumeVirtualCrates && cachedBal.crates <= 0) player send msg.crate.missingVirtualCrate(plugin.filler, crateDisplay)
            else player send msg.crate.missingKey(plugin.filler, crateDisplay, crate.key.item.name ?: crate.key.item.material)
            pushBack(player, placed != null)
            return false
        }

        val keyEvent = KeyUseEvent(player, crateId, physicalAvail <= 0)
        plugin.server.pluginManager.callEvent(keyEvent)
        if (keyEvent.isCancelled) return false

        if (needEco) {
            var affordable = 0
            for (n in want downTo 1) {
                val totalCost = crate.cost.amount * n
                if (totalCost.isFinite() && eco!!.has(player, totalCost, crate.cost.currency)) {
                    affordable = n
                    break
                }
            }
            if (affordable <= 0) {
                player send msg.crate.insufficientFunds(plugin.filler, eco!!.format(crate.cost.amount, crate.cost.currency), crateDisplay)
                pushBack(player, placed != null)
                return false
            }
            want = affordable
        }

        if (!openingInFlight.add(player.uniqueId)) {
            player send msg.crate.alreadyOpening
            return false
        }

        val takePhysical = minOf(want, physicalAvail)
        val takeVirtual = want - takePhysical

        var actuallyPhysical = 0
        repeat(takePhysical) {
            if (plugin.keys.consumePhysicalKey(player, crateId)) actuallyPhysical++
        }
        val physTaken = actuallyPhysical
        val playerId = player.uniqueId

        plugin.scope.launch {
            var virtTaken = 0
            var cratesTaken = 0
            try {
                withContext(NonCancellable) {
                    virtTaken = if (takeVirtual > 0) VirtualBalanceRepository.takeKeys(playerId, crateId, takeVirtual) else 0
                    val keysTotal = physTaken + virtTaken
                    if (consumeVirtualCrates && keysTotal > 0) {
                        cratesTaken = VirtualBalanceRepository.takeCrates(playerId, crateId, keysTotal)
                        val excessKeys = keysTotal - cratesTaken
                        if (excessKeys > 0) {
                            val refundVirt = minOf(excessKeys, virtTaken)
                            if (refundVirt > 0) {
                                VirtualBalanceRepository.giveKeys(playerId, crateId, refundVirt)
                                virtTaken -= refundVirt
                            }
                        }
                    }
                    runCatching { plugin.keys.load(playerId) }
                }
            } catch (e: Throwable) {
                openingInFlight.remove(playerId)
                val refundVirt = virtTaken + if (plugin.config.data.virtual.allowKeyDeposit) physTaken else 0
                if (refundVirt > 0) runCatching {
                    plugin.scope.launch(NonCancellable) {
                        runCatching { VirtualBalanceRepository.giveKeys(playerId, crateId, refundVirt) }
                        runCatching { plugin.keys.load(playerId) }
                    }
                }
                if (physTaken > 0 && !plugin.config.data.virtual.allowKeyDeposit) {
                    refundPhysicalOnRetire(player, crateId, crate, physTaken)
                }
                plugin.logger.warning("Failed to consume batch crate balance for ${player.name}: ${e.message}")
                return@launch
            }

            val totalOpened = if (consumeVirtualCrates) cratesTaken else (physTaken + virtTaken)
            val refundPhys = if (consumeVirtualCrates) (physTaken - cratesTaken).coerceAtLeast(0) else 0

            val refundOnRetire: () -> Unit = {
                openingInFlight.remove(playerId)
                val depositAllowed = plugin.config.data.virtual.allowKeyDeposit
                val refundVirtKeys = virtTaken + if (depositAllowed) physTaken else 0
                if (refundVirtKeys > 0 || cratesTaken > 0) {
                    plugin.scope.launch(NonCancellable) {
                        if (refundVirtKeys > 0) runCatching { VirtualBalanceRepository.giveKeys(playerId, crateId, refundVirtKeys) }
                        if (cratesTaken > 0) runCatching { VirtualBalanceRepository.giveCrates(playerId, crateId, cratesTaken) }
                        runCatching { plugin.keys.load(playerId) }
                    }
                }
                if (physTaken > 0 && !depositAllowed) {
                    refundPhysicalOnRetire(player, crateId, crate, physTaken)
                }
            }

            if (!plugin.isEnabled) {
                refundOnRetire()
                return@launch
            }

            val scheduled = runCatching {
                player.scheduler.run(plugin, {
                    openingInFlight.remove(playerId)
                    if (!player.isOnline || player.isDead) {
                        refundOnRetire()
                        return@run
                    }
                    if (refundPhys > 0) plugin.keys.givePhysicalKeys(player, crateId, refundPhys)
                    if (totalOpened <= 0) {
                        player send msg.crate.missingKey(plugin.filler, crateDisplay, crate.key.item.name ?: crate.key.item.material)
                        return@run
                    }
                    var paidCount = totalOpened
                    if (needEco) {
                        val totalCost = crate.cost.amount * paidCount
                        if (!eco!!.withdraw(player, totalCost, crate.cost.currency)) {
                            // Refund consumed keys/crates since economy withdrawal failed
                            if (physTaken - refundPhys > 0) plugin.keys.givePhysicalKeys(player, crateId, physTaken - refundPhys)
                            if (virtTaken > 0 || cratesTaken > 0) {
                                plugin.scope.launch(NonCancellable) {
                                    if (virtTaken > 0) VirtualBalanceRepository.giveKeys(playerId, crateId, virtTaken)
                                    if (cratesTaken > 0) VirtualBalanceRepository.giveCrates(playerId, crateId, cratesTaken)
                                    runCatching { plugin.keys.load(playerId) }
                                }
                            }
                            player send msg.crate.insufficientFunds(plugin.filler, eco.format(totalCost, crate.cost.currency), crateDisplay)
                            return@run
                        }
                    }
                    applyCooldown(player, crateId, crate, placed)
                    val allWon = mutableListOf<NamedReward>()
                    repeat(paidCount) {
                        RewardRoller.roll(crate)?.let { allWon.add(it) }
                        allWon.addAll(RewardRoller.guaranteed(crate))
                    }
                    activeOpenings.incrementAndGet()
                    completeOpening(player, crateId, crate, placed, openLoc, allWon, paidCount, virtual)
                    player send msg.crate.batchOpened(plugin.filler, paidCount, crateDisplay)
                }, { refundOnRetire() })
            }.getOrNull()
            if (scheduled == null) refundOnRetire()
        }
        return true
    }

    private fun startOpening(
        player: Player,
        crateId: String,
        crate: CrateConfig,
        placed: PlacedCrateRecord?,
        openLoc: Location,
        skipAnimation: Boolean,
        virtual: Boolean,
        silent: Boolean = false,
    ) {
        activeOpenings.incrementAndGet()
        plugin.effects.playPreOpen(player, crateId, crate, silent = silent)

        // Remove non-static placed crate immediately unless open-chest handles it at end
        val animName = crate.opening.animation.lowercase()
        if (placed != null && crate.obtain != ObtainMethod.STATIC && (skipAnimation || animName != "open-chest")) {
            plugin.placed.removeAt(openLoc, clearBlock = true)
        }

        if (skipAnimation || animName == "instant") {
            val rolled = listOfNotNull(RewardRoller.roll(crate)) + RewardRoller.guaranteed(crate)
            completeOpening(player, crateId, crate, placed, openLoc, rolled, 1, virtual, silent)
            return
        }

        plugin.animations.start(player, crateId, crate, placed, openLoc, virtual) { won ->
            if (placed != null && crate.obtain != ObtainMethod.STATIC && animName == "open-chest") {
                plugin.placed.removeAt(openLoc, clearBlock = true)
            }
            completeOpening(player, crateId, crate, placed, openLoc, won, 1, virtual, silent)
        }
    }

    /** Delivers all won rewards, fires effects & holograms, records history, and dispatches [CrateOpenEvent]. */
    fun completeOpening(
        player: Player,
        crateId: String,
        crate: CrateConfig,
        placed: PlacedCrateRecord?,
        openLoc: Location,
        rewards: List<NamedReward>,
        openedCount: Int,
        virtual: Boolean,
        silent: Boolean = false,
    ) {
        try {
            val delivered = mutableListOf<NamedReward>()
            for (reward in rewards) {
                deliverSingleReward(player, crateId, crate, reward, delivered, HashSet())
            }
            if (delivered.isEmpty()) return

            lastPlayerByCrate[crateId] = player.name
            val primary = delivered.first()
            lastRewardIdByCrate[crateId] = primary.id
            lastRewardNameByCrate[crateId] = primary.config.displayItem.name ?: primary.id

            plugin.effects.playOpenEffects(player, openLoc, crateId, crate, delivered, silent = silent)
            if (placed != null && crate.obtain == ObtainMethod.STATIC && crate.hologram.rewardLine.isNotBlank()) {
                val text = plugin.effects.fillPlaceholders(player, crateId, crate, delivered, crate.hologram.rewardLine)
                plugin.placed.showRewardHologram(placed, crate, text)
            }

            if (plugin.config.data.history.enabled) {
                val rewardIds = delivered.map { it.id }
                val now = System.currentTimeMillis()
                val rec = HistoryRecord(0L, player.uniqueId, player.name, crateId, rewardIds, now, virtual)
                val maxCached = plugin.config.data.history.maxPerPlayer.coerceIn(1, 200)
                val list = historyCache.computeIfAbsent(player.uniqueId) { java.util.Collections.synchronizedList(mutableListOf()) }
                synchronized(list) {
                    list.add(0, rec)
                    while (list.size > maxCached) list.removeAt(list.lastIndex)
                }
                plugin.scope.launch(NonCancellable) {
                    runCatching {
                        HistoryRepository.record(
                            player = player.uniqueId,
                            playerName = player.name,
                            crateId = crateId,
                            rewards = rewardIds,
                            openedAt = now,
                            virtual = virtual,
                            maxPerPlayer = plugin.config.data.history.maxPerPlayer,
                        )
                    }
                }
            }

            val apiRewards = delivered.map { r ->
                RewardInfo(
                    id = r.id,
                    displayName = r.config.displayItem.name ?: r.id,
                    weight = r.config.weight,
                    probabilityPercent = RewardRoller.probabilityPercent(crate, r.id),
                    rarity = r.config.rarity,
                    guaranteed = r.config.guaranteed,
                    fallbackOnly = r.config.fallbackOnly,
                    displayStack = plugin.items.buildRewardPreviewItem(crateId, r.id),
                )
            }
            plugin.server.pluginManager.callEvent(CrateOpenEvent(player, crateId, apiRewards, openedCount, virtual))
        } finally {
            activeOpenings.updateAndGet { (it - 1).coerceAtLeast(0) }
        }
    }

    private fun deliverSingleReward(
        player: Player,
        crateId: String,
        crate: CrateConfig,
        original: NamedReward,
        delivered: MutableList<NamedReward>,
        visited: MutableSet<String>,
    ) {
        if (!visited.add(original.id)) return
        val [resolved, wasFallback] = RewardRoller.resolveFallback(crate, original) { perm -> player.hasPermission(perm) }
        if (wasFallback) {
            player send plugin.messageConfig.data.crate.fallbackAwarded(plugin.filler,
                original.config.displayItem.name ?: original.id,
                resolved.config.displayItem.name ?: resolved.id,
            )
        }
        delivered.add(resolved)
        val cfg = resolved.config
        val rewardDisplay = cfg.displayItem.name ?: resolved.id
        val crateDisplay = plugin.displayNameOf(crateId, crate)

        // Check explicit static XaliRedeem voucher grant
        val redeemHook = plugin.redeemHook
        if (redeemHook != null && plugin.config.data.redeem.enabled && !cfg.redeem.voucher.isNullOrBlank()) {
            redeemHook.giveVoucher(player.uniqueId, cfg.redeem.voucher, cfg.redeem.voucherAmount)
        }

        // Build all ItemStacks to give for this reward, splitting overstacked items into legal stack sizes so
        // non-stackable items (swords, tools, shulkers) never create illegal stacks on vanilla or ViaBackwards clients.
        val itemsToGive = mutableListOf<ItemStack>()
        if (cfg.giveItem.enabled) {
            plugin.items.buildRewardGrantItem(crateId, resolved.id)?.let { addSplitStacks(itemsToGive, it) }
        }
        for (extra in cfg.items) {
            addSplitStacks(itemsToGive, plugin.items.build(extra))
        }

        val expandedConsoleCmds = cfg.commands.map { expandRewardCommand(player, crateId, crate, resolved, it) }
        val expandedPlayerCmds = cfg.playerCommands.map { expandRewardCommand(player, crateId, crate, resolved, it) }

        val forceRedeemForDead = player.isDead && cfg.redeem.mode != RedeemDeliveryMode.NEVER &&
            redeemHook != null && plugin.config.data.redeem.enabled

        // Route entire ad-hoc reward into XaliRedeem when redeem.mode == ALWAYS (or when player died mid-animation)
        if ((cfg.redeem.mode == RedeemDeliveryMode.ALWAYS || forceRedeemForDead) && redeemHook != null && plugin.config.data.redeem.enabled) {
            val icon = plugin.items.buildRewardPreviewItem(crateId, resolved.id) ?: itemsToGive.firstOrNull()
            redeemHook.storeReward(
                player = player.uniqueId,
                crateId = crateId,
                title = rewardDisplay,
                description = ["&7Won from $crateDisplay"],
                icon = icon,
                items = itemsToGive,
                commands = expandedConsoleCmds,
                playerCommands = expandedPlayerCmds,
            )
        } else {
            // Give items directly; handle overflow via XaliRedeem or drop. Never insert into a dead player's inventory.
            if (itemsToGive.isNotEmpty()) {
                val overflow = if (player.isDead) itemsToGive else player.inventory.addItem(*itemsToGive.toTypedArray()).values.toList()
                if (overflow.isNotEmpty()) {
                    val policy = effectiveFullInventoryPolicy(crate)
                    val allowRedeem = cfg.redeem.mode != RedeemDeliveryMode.NEVER &&
                        policy == FullInventoryPolicy.REDEEM &&
                        redeemHook != null &&
                        plugin.config.data.redeem.enabled
                    if (allowRedeem) {
                        redeemHook.storeOverflow(
                            player = player.uniqueId,
                            crateId = crateId,
                            crateName = crateDisplay,
                            rewardName = rewardDisplay,
                            items = overflow,
                            icon = overflow.first(),
                        )
                        player send plugin.messageConfig.data.crate.overflowRedeem(plugin.filler, rewardDisplay)
                    } else {
                        overflow.forEach { player.world.dropItemNaturally(player.location, it) }
                    }
                }
            }
            for (cmd in expandedConsoleCmds) plugin.runConsoleCommand(cmd.removePrefix("/"))
            if (!player.isDead && player.isOnline) {
                for (cmd in expandedPlayerCmds) player.performCommand(cmd.removePrefix("/"))
            }
        }

        // Linked rewards
        for (linkedId in cfg.linkedRewards) {
            val child = crate.rewards[linkedId] ?: continue
            deliverSingleReward(player, crateId, crate, NamedReward(linkedId, child), delivered, visited)
        }
    }

    private fun expandRewardCommand(player: Player, crateId: String, crate: CrateConfig, reward: NamedReward, raw: String): String {
        val withAmounts = RewardRoller.expandRandomAmounts(raw)
        return plugin.effects.fillPlaceholders(player, crateId, crate, listOf(reward), withAmounts)
    }

    private fun applyCooldown(player: Player, crateId: String, crate: CrateConfig, placed: PlacedCrateRecord?) {
        val durationMs = runCatching { parseDuration("cooldown", crate.cooldown.duration).inWholeMilliseconds }.getOrDefault(0L)
        if (durationMs <= 0L) return
        val locKey = if (crate.cooldown.perLocation && placed != null) placed.blockKey.asKey() else ""
        val expiresAt = System.currentTimeMillis() + durationMs
        cooldowns.computeIfAbsent(player.uniqueId) { ConcurrentHashMap() }[crateId to locKey] = expiresAt
        plugin.scope.launch { CooldownRepository.set(player.uniqueId, crateId, locKey, expiresAt) }
    }

    private fun pushBack(player: Player, isPlacedBlock: Boolean) {
        if (!isPlacedBlock || !plugin.config.data.crates.pushBack) return
        val dir = player.location.direction.multiply(-0.8).setY(0.35)
        player.velocity = dir
        plugin.effects.playSound(player, player.location, plugin.config.data.crates.pushBackSound)
    }

    private fun effectiveFullInventoryPolicy(crate: CrateConfig): FullInventoryPolicy =
        crate.opening.fullInventory ?: plugin.config.data.crates.fullInventory

    private fun freeSlots(player: Player): Int =
        player.inventory.storageContents.count { it == null || it.type.isAir }

    private fun addSplitStacks(out: MutableList<ItemStack>, stack: ItemStack) {
        val maxStack = stack.maxStackSize.coerceAtLeast(1)
        if (stack.amount <= maxStack) {
            out.add(stack)
            return
        }
        var remaining = stack.amount
        while (remaining > 0) {
            val batch = minOf(remaining, maxStack)
            out.add(stack.clone().also { it.amount = batch })
            remaining -= batch
        }
    }
}
