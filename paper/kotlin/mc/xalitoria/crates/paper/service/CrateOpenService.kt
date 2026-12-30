package mc.xalitoria.crates.paper.service

import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.message.send
import com.xalitoria.util.paper.runConsoleCommand
import com.xalitoria.util.paper.runTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.api.ApiSnapshots
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.db.repository.CooldownRepository
import mc.xalitoria.crates.paper.data.db.repository.HistoryRecord
import mc.xalitoria.crates.paper.data.db.repository.HistoryRepository
import mc.xalitoria.crates.paper.data.db.repository.KeyUser
import mc.xalitoria.crates.paper.data.db.repository.PendingRewardRepository
import mc.xalitoria.crates.paper.data.db.repository.PhysicalKeyRepository
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRecord
import mc.xalitoria.crates.paper.data.db.repository.RewardWinsRepository
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.FullInventoryPolicy
import mc.xalitoria.crates.paper.data.model.ObtainMethod
import mc.xalitoria.crates.paper.data.model.PhysicalKeyLocation
import mc.xalitoria.crates.paper.data.model.RedeemDeliveryMode
import net.xalitoria.crates.BehaviorCompleteContext
import net.xalitoria.crates.BehaviorDeliveryContext
import net.xalitoria.crates.BehaviorOpenContext
import net.xalitoria.crates.BehaviorResult
import net.xalitoria.crates.BehaviorRollContext
import net.xalitoria.crates.CrateAnimationStartEvent
import net.xalitoria.crates.CrateInfo
import net.xalitoria.crates.CrateOpenEvent
import net.xalitoria.crates.CratePreOpenEvent
import net.xalitoria.crates.CrateRemoveReason
import net.xalitoria.crates.CrateRewardDeliverEvent
import net.xalitoria.crates.CrateRewardRollEvent
import net.xalitoria.crates.KeyUseEvent
import net.xalitoria.crates.PlacedCrateInfo
import net.xalitoria.crates.RewardInfo
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.bukkit.plugin.Plugin
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Level

/**
 * Orchestrates crate opening checks, confirmations, cooldowns, key & economy consumption, batch shift-click opening,
 * animation dispatch, reward delivery (with soft XaliRedeem overflow & ad-hoc reward routing), and history logging.
 */
class CrateOpenService(private val plugin: XaliCrates) {
    private val cooldowns = ConcurrentHashMap<UUID, ConcurrentHashMap<Pair<String, String>, Long>>()
    private val historyCache = ConcurrentHashMap<UUID, MutableList<HistoryRecord>>()
    private val playerRewardWins = ConcurrentHashMap<UUID, ConcurrentHashMap<Pair<String, String>, Int>>()
    private val globalRewardWins = ConcurrentHashMap<Pair<String, String>, Int>()
    private val confirmUntil = ConcurrentHashMap<Pair<UUID, String>, Long>()
    private val lastClickMs = ConcurrentHashMap<UUID, Long>()
    private val openingInFlight = ConcurrentHashMap<UUID, Any>()
    private val pendingInFlight = ConcurrentHashMap.newKeySet<UUID>()
    private val loadedPlayers = ConcurrentHashMap.newKeySet<UUID>()
    private val lastPlayerByCrate = ConcurrentHashMap<String, String>()
    private val lastRewardIdByCrate = ConcurrentHashMap<String, String>()
    private val lastRewardNameByCrate = ConcurrentHashMap<String, String>()
    private val activeOpenings = AtomicInteger(0)

    /** Warms up `last_player` / `last_reward` placeholders and global reward win caps from SQL on startup. */
    suspend fun warmupLastOpened() {
        val crates = plugin.crates
        val latest = HistoryRepository.latestByCrate(crates.keys)
        for ([crateId, rec] in latest) {
            lastPlayerByCrate.putIfAbsent(crateId, rec.playerName)
            val primaryId = rec.rewards.firstOrNull() ?: continue
            lastRewardIdByCrate.putIfAbsent(crateId, primaryId)
            val display = crates[crateId]?.rewards?.get(primaryId)?.displayItem?.name ?: primaryId
            lastRewardNameByCrate.putIfAbsent(crateId, display)
        }
        val globalWins = RewardWinsRepository.allGlobal()
        globalRewardWins.clear()
        globalRewardWins.putAll(globalWins)
    }

    /** Builds the [RollContext] for an online or offline player (win caps, permission luck multipliers, and behavior weight modifiers). */
    fun rollContextFor(playerId: UUID?, player: Player?, crateId: String): RollContext {
        val id = crateId.lowercase()
        val pMap = playerId?.let { playerRewardWins[it] }
        val playerWins = if (pMap == null || pMap.isEmpty()) emptyMap() else buildMap {
            for ([k, v] in pMap) if (k.first == id) put(k.second, v)
        }
        val globalWins = if (globalRewardWins.isEmpty()) emptyMap() else buildMap {
            for ([k, v] in globalRewardWins) if (k.first == id) put(k.second, v)
        }
        val luckRules = if (player != null) plugin.config.data.luck else []
        val crate = plugin.crates[id]
        val behaviorEntries = crate?.behaviors.orEmpty().mapNotNull { cfg ->
            plugin.extensionRegistry.behavior(cfg.type)?.let { it to Collections.unmodifiableMap(LinkedHashMap(cfg.settings)) }
        }
        if (playerWins.isEmpty() && globalWins.isEmpty() && luckRules.isEmpty() && behaviorEntries.isEmpty()) return RollContext.DEFAULT
        val multiplierFn: (NamedReward) -> Double = if (luckRules.isEmpty() && behaviorEntries.isEmpty()) {
            { 1.0 }
        } else {
            { reward ->
                val baseWeight = reward.config.weight
                var mult = if (luckRules.isEmpty() || player == null) {
                    1.0
                } else {
                    RewardRoller.resolveMultiplier(luckRules, reward.config.rarity) { perm -> player.hasPermission(perm) }
                }
                if (behaviorEntries.isNotEmpty() && baseWeight.isFinite() && baseWeight > 0.0) {
                    var current = baseWeight * mult
                    val pWins = playerWins[reward.id] ?: 0
                    val gWins = globalWins[reward.id] ?: 0
                    for ([behavior, settingsMap] in behaviorEntries) {
                        val ctx = object : BehaviorRollContext {
                            override val player: Player? get() = player
                            override val playerId: UUID? get() = playerId
                            override val crateId: String get() = id
                            override val rewardId: String get() = reward.id
                            override val rarity: String get() = reward.config.rarity
                            override val baseWeight: Double get() = baseWeight
                            override val currentWeight: Double get() = current
                            override val playerWins: Int get() = pWins
                            override val globalWins: Int get() = gWins
                            override val settings: Map<String, String> get() = settingsMap
                        }
                        val adjusted = try {
                            behavior.modifyWeight(ctx)
                        } catch (e: Exception) {
                            plugin.logger.log(Level.WARNING, "Crate behavior threw in modifyWeight for '$id'", e)
                            current
                        }
                        current = if (adjusted.isFinite() && adjusted >= 0.0) adjusted else 0.0
                    }
                    mult = current / baseWeight
                }
                mult
            }
        }
        return RollContext(playerWins = playerWins, globalWins = globalWins, weightMultiplier = multiplierFn)
    }

    /** Builds the per-player [RollContext] for [crateId] (win caps + permission luck multipliers). */
    fun rollContextFor(player: Player, crateId: String): RollContext =
        rollContextFor(player.uniqueId, player, crateId)

    /** Whether [rewardId] of [crateId] can still be won by [player] (not capped by `max-wins` / `global-max-wins`). */
    fun isRewardObtainable(player: Player, crateId: String, rewardId: String): Boolean {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return false
        return RewardRoller.isObtainable(crate, rewardId, rollContextFor(player, id))
    }

    /** Resets cached & persisted per-player win counters for [player]. */
    suspend fun resetPlayerWins(player: UUID, crateId: String? = null, rewardId: String? = null): Int {
        val cleanCrate = crateId?.lowercase()
        val removed = RewardWinsRepository.resetPlayer(player, cleanCrate, rewardId)
        playerRewardWins[player]?.keys?.removeIf { (cleanCrate == null || it.first == cleanCrate) && (rewardId == null || it.second == rewardId) }
        return removed
    }

    /** Resets cached & persisted player + global win counters across all players. */
    suspend fun resetAllWins(crateId: String? = null, rewardId: String? = null): Int {
        val cleanCrate = crateId?.lowercase()
        val removed = RewardWinsRepository.resetAll(cleanCrate, rewardId)
        for (map in playerRewardWins.values)
            map.keys.removeIf { (cleanCrate == null || it.first == cleanCrate) && (rewardId == null || it.second == rewardId) }
        globalRewardWins.keys.removeIf { (cleanCrate == null || it.first == cleanCrate) && (rewardId == null || it.second == rewardId) }
        return removed
    }

    /** Atomically claims and delivers any pending crate rewards saved when [player] disconnected, died, or during restart. */
    fun deliverPending(player: Player) {
        val playerId = player.uniqueId
        if (!player.isOnline || player.isDead) return
        if (!pendingInFlight.add(playerId)) return
        plugin.scope.launch {
            var handedOff = false
            try {
                val pending = runCatching { PendingRewardRepository.takeAll(playerId) }.getOrNull().orEmpty()
                if (pending.isEmpty()) return@launch
                val pairs = pending.map { it.crateId to it.rewardId }
                val requeue = {
                    plugin.scope.launch {
                        try {
                            withContext(NonCancellable) {
                                try { PendingRewardRepository.queuePairs(playerId, pairs) } catch (_: Throwable) {}
                            }
                        } finally {
                            pendingInFlight.remove(playerId)
                        }
                    }
                    Unit
                }
                val scheduled = runCatching {
                    player.scheduler.run(plugin, {
                        if (!player.isOnline || player.isDead) {
                            requeue()
                            return@run
                        }
                        try {
                            var deliveredCount = 0
                            for ([crateId, rewardId] in pairs) {
                                val crate = plugin.crates[crateId.lowercase()] ?: continue
                                val rewardCfg = crate.rewards[rewardId] ?: continue
                                val delivered = mutableListOf<NamedReward>()
                                deliverSingleReward(player, crateId.lowercase(), crate, NamedReward(rewardId, rewardCfg), delivered, HashSet())
                                if (delivered.isNotEmpty()) deliveredCount++
                            }
                            if (deliveredCount > 0) player send plugin.messageConfig.data.crate.pendingDelivered(plugin.filler, deliveredCount)
                        } finally {
                            pendingInFlight.remove(playerId)
                        }
                    }, { requeue() })
                }.getOrNull()
                handedOff = true
                if (scheduled == null) requeue()
            } finally {
                if (!handedOff) pendingInFlight.remove(playerId)
            }
        }
    }

    suspend fun loadPlayer(player: UUID) {
        try {
            val activeCooldowns = CooldownRepository.activeOf(player)
            val recentHistory = HistoryRepository.recent(player, 50)
            val wins = RewardWinsRepository.ofPlayer(player)
            if (plugin.server.getPlayer(player) != null) {
                val cdMap = cooldowns.computeIfAbsent(player) { ConcurrentHashMap() }
                for ([k, exp] in activeCooldowns) cdMap.merge(k, exp) { a, b -> maxOf(a, b) }
                historyCache.putIfAbsent(player, Collections.synchronizedList(recentHistory.toMutableList()))
                val winMap = playerRewardWins.computeIfAbsent(player) { ConcurrentHashMap() }
                for ([k, count] in wins) winMap.merge(k, count) { a, b -> maxOf(a, b) }
            }
        } finally {
            if (plugin.server.getPlayer(player) != null) loadedPlayers.add(player)
        }
    }

    fun forgetPlayer(player: UUID) {
        loadedPlayers.remove(player)
        cooldowns.remove(player)
        historyCache.remove(player)
        playerRewardWins.remove(player)
        lastClickMs.remove(player)
        confirmUntil.keys.removeIf { it.first == player }
    }

    /** Drops what is remembered of [player]'s cooldowns (of [crateId], or all), after they were cleared in the database. */
    fun forgetCooldowns(player: UUID, crateId: String?) {
        cooldowns[player]?.keys?.removeIf { crateId == null || it.first == crateId }
    }

    fun cachedHistory(player: UUID): List<HistoryRecord> {
        val list = historyCache[player] ?: return []
        return synchronized(list) { list.toList() }
    }

    fun lastOpenedBy(crateId: String): String? = lastPlayerByCrate[crateId.lowercase()]
    fun lastRewardId(crateId: String): String? = lastRewardIdByCrate[crateId.lowercase()]
    fun lastRewardName(crateId: String): String? = lastRewardNameByCrate[crateId.lowercase()]

    /**
     * Atomically reserves one win slot for [reward] against both `max-wins` and `global-max-wins` before delivery.
     * Prevents two players finishing animations/choose/reroll simultaneously from both claiming a `global-max-wins: 1`
     * reward. Returns `true` when claimed (already incremented in memory), or `false` if a cap was reached.
     */
    private fun tryReserveWin(playerId: UUID, crateId: String, reward: NamedReward): Boolean {
        val key = crateId to reward.id
        val playerMax = reward.config.maxWins
        val globalMax = reward.config.globalMaxWins
        val pMap = playerRewardWins.computeIfAbsent(playerId) { ConcurrentHashMap() }

        var playerClaimed = false
        pMap.compute(key) { _, cur ->
            val count = cur ?: 0
            if (playerMax > 0 && count >= playerMax) {
                cur
            } else {
                playerClaimed = true
                count + 1
            }
        }
        if (!playerClaimed) return false

        var globalClaimed = false
        globalRewardWins.compute(key) { _, cur ->
            val count = cur ?: 0
            if (globalMax > 0 && count >= globalMax) {
                cur
            } else {
                globalClaimed = true
                count + 1
            }
        }
        if (!globalClaimed) {
            pMap.computeIfPresent(key) { _, cur -> if (cur <= 1) null else cur - 1 }
            return false
        }
        return true
    }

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
        if (checkBehaviorsOpen(player, id, crate, null, player.location, virtual = true, force = false, batch = false)?.allowed == false) return false
        val hasKey = !crate.key.required || plugin.keys.hasAnyKey(player, id)
        val hasMoney = crate.cost.amount <= 0.0 || (plugin.economyHook?.has(player, crate.cost.amount, crate.cost.currency) == true)
        return if (crate.key.required && crate.cost.amount > 0.0 && crate.cost.keyOrEconomy) hasKey || hasMoney else hasKey && hasMoney
    }

    private fun checkBehaviorsOpen(
        player: Player,
        crateId: String,
        crate: CrateConfig,
        placed: PlacedCrateRecord?,
        openLoc: Location,
        virtual: Boolean,
        force: Boolean,
        batch: Boolean,
    ): BehaviorResult? {
        if (crate.behaviors.isEmpty()) return null
        val crateSnapshot: CrateInfo by lazy { ApiSnapshots.crateInfo(plugin, crateId, crate, player, includeItems = false) }
        val placedSnapshot: PlacedCrateInfo? = placed?.let { ApiSnapshots.placedInfo(it, openLoc) }
        for (cfg in crate.behaviors) {
            val behavior = plugin.extensionRegistry.behavior(cfg.type) ?: continue
            val settingsMap = Collections.unmodifiableMap(LinkedHashMap(cfg.settings))
            val ctx = object : BehaviorOpenContext {
                override val plugin: Plugin get() = this@CrateOpenService.plugin
                override val player: Player get() = player
                override val crateId: String get() = crateId
                override val crate: CrateInfo get() = crateSnapshot
                override fun getLocation(): Location = openLoc.clone()
                override val placedCrate: PlacedCrateInfo? get() = placedSnapshot
                override val isVirtual: Boolean get() = virtual
                override val isForce: Boolean get() = force
                override val isBatch: Boolean get() = batch
                override val settings: Map<String, String> get() = settingsMap
                override fun formatText(text: String): String = this@CrateOpenService.plugin.effects.fillPlaceholders(player, crateId, crate, [], text)
            }
            val result = try {
                behavior.checkOpen(ctx)
            } catch (e: Exception) {
                plugin.logger.log(Level.WARNING, "Crate behavior '${cfg.type}' threw in checkOpen for '$crateId'", e)
                BehaviorResult.allow()
            }
            if (!result.allowed) return result
        }
        return null
    }

    private fun runBehaviorsPreOpen(
        player: Player,
        crateId: String,
        crate: CrateConfig,
        placed: PlacedCrateRecord?,
        openLoc: Location,
        virtual: Boolean,
        force: Boolean,
        batch: Boolean,
    ) {
        if (crate.behaviors.isEmpty()) return
        val crateSnapshot: CrateInfo by lazy { ApiSnapshots.crateInfo(plugin, crateId, crate, player, includeItems = false) }
        val placedSnapshot: PlacedCrateInfo? = placed?.let { ApiSnapshots.placedInfo(it, openLoc) }
        for (cfg in crate.behaviors) {
            val behavior = plugin.extensionRegistry.behavior(cfg.type) ?: continue
            val settingsMap = Collections.unmodifiableMap(LinkedHashMap(cfg.settings))
            val ctx = object : BehaviorOpenContext {
                override val plugin: Plugin get() = this@CrateOpenService.plugin
                override val player: Player get() = player
                override val crateId: String get() = crateId
                override val crate: CrateInfo get() = crateSnapshot
                override fun getLocation(): Location = openLoc.clone()
                override val placedCrate: PlacedCrateInfo? get() = placedSnapshot
                override val isVirtual: Boolean get() = virtual
                override val isForce: Boolean get() = force
                override val isBatch: Boolean get() = batch
                override val settings: Map<String, String> get() = settingsMap
                override fun formatText(text: String): String = this@CrateOpenService.plugin.effects.fillPlaceholders(player, crateId, crate, [], text)
            }
            try {
                behavior.onPreOpen(ctx)
            } catch (e: Exception) {
                plugin.logger.log(Level.WARNING, "Crate behavior '${cfg.type}' threw in onPreOpen for '$crateId'", e)
            }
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

        if (crate.isMultiCrate) return plugin.menuHook.openCratesHub(player, id)

        if (plugin.animations.isInAnimation(player.uniqueId) || openingInFlight.containsKey(player.uniqueId)) {
            player send msg.crate.alreadyOpening
            return false
        }

        if (!force && activeOpenings.get() >= plugin.config.data.crates.maxConcurrentOpenings) {
            player send msg.crate.maxOpening
            return false
        }

        val bypassCd = crate.cooldown.bypassPermission
        val hasCooldown = (bypassCd.isNullOrBlank() || !player.hasPermission(bypassCd)) &&
            runCatching { parseDuration("cooldown", crate.cooldown.duration).inWholeMilliseconds > 0L }.getOrDefault(false)
        val hasWinCaps = crate.rewards.values.any { it.maxWins > 0 || it.globalMaxWins > 0 }
        if (!force && (hasCooldown || hasWinCaps) && player.uniqueId !in loadedPlayers) {
            plugin.scope.launch { try { loadPlayer(player.uniqueId) } catch (e: CancellationException) { throw e } catch (_: Exception) {} }
            player send msg.crate.alreadyOpening
            return false
        }
        var isBatchMode = !force && openAllShiftClick && plugin.config.data.keys.shiftClickOpenAll &&
            crate.obtain == ObtainMethod.STATIC && crate.key.required && !hasCooldown
        val effectiveSkipAnimation = skipAnimation || (!force && openAllShiftClick && plugin.config.data.keys.shiftClickOpenAll && crate.obtain == ObtainMethod.STATIC && !crate.key.required)

        val openLoc = placed?.let { rec ->
            Bukkit.getWorld(rec.world)?.let { Location(it, rec.x.toDouble(), rec.y.toDouble(), rec.z.toDouble()) }
        } ?: player.location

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
            val behaviorCheck = checkBehaviorsOpen(player, id, crate, placed, openLoc, virtual, force = false, batch = isBatchMode)
            if (behaviorCheck != null && !behaviorCheck.allowed) {
                behaviorCheck.denyMessage?.takeIf { it.isNotBlank() }?.let { player send it }
                pushBack(player, placed != null)
                return false
            }
            if (!RewardRoller.hasAnyEligibleReward(crate, rollContextFor(player, id))) {
                player send msg.crate.allRewardsWon(plugin.filler, crateDisplay)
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
                tellMissingKey(player, id, crate)
                pushBack(player, placed != null)
                return false
            }
            if (needEcoNow && (ecoNow == null || !ecoNow.has(player, costNow, crate.cost.currency))) {
                player send msg.crate.insufficientFunds(plugin.filler, ecoNow?.format(costNow, crate.cost.currency) ?: costNow.toString(), crateDisplay)
                pushBack(player, placed != null)
                return false
            }
            // Paying with economy under key-or-economy: fall back to normal single open.
            if (isBatchMode && !hasKeyNow) isBatchMode = false
            // Confirmation flow for normal open or shift-click open-all
            val needsConfirm = if (isBatchMode) plugin.config.data.keys.shiftClickConfirm else plugin.config.data.crates.confirmOpen
            if (needsConfirm) {
                val key = player.uniqueId to "$id:${isBatchMode}"
                val now = System.currentTimeMillis()
                val existing = confirmUntil[key]
                if (existing == null || existing < now) {
                    val timeoutMs = runCatching { parseDuration("confirm-timeout", plugin.config.data.crates.confirmTimeout).inWholeMilliseconds }.getOrDefault(3000L)
                    confirmUntil[key] = now + timeoutMs
                    val seconds = (timeoutMs + 999L) / 1000L
                    player send if (isBatchMode) {
                        val batchCount = estimateBatchCount(player, id, crate, virtual).coerceAtLeast(1)
                        msg.crate.confirmOpenAll(plugin.filler, seconds, crateDisplay, batchCount)
                    } else {
                        msg.crate.confirmOpen(plugin.filler, seconds, crateDisplay)
                    }
                    return false
                }
                confirmUntil.remove(key)
            }
        }

        val singleUseClaimed = placed != null && crate.obtain != ObtainMethod.STATIC
        if (singleUseClaimed && !plugin.placed.claimSingleUse(placed.blockKey)) return false
        val releaseClaim = { if (singleUseClaimed) plugin.placed.releaseSingleUse(placed.blockKey) }

        val preEvent = CratePreOpenEvent(
            player = player,
            crateId = id,
            location = openLoc,
            placedCrate = placed?.let { ApiSnapshots.placedInfo(it, openLoc) },
            virtual = virtual,
            force = force,
            batch = isBatchMode,
            skipAnimation = effectiveSkipAnimation || isBatchMode,
            animation = crate.opening.animation,
            silent = silent,
        )
        plugin.server.pluginManager.callEvent(preEvent)
        if (preEvent.isCancelled) {
            preEvent.cancelMessage?.takeIf { it.isNotBlank() }?.let { player send it }
            releaseClaim()
            return false
        }
        val finalSkipAnimation = preEvent.skipAnimation
        val finalAnimation = preEvent.animation.ifBlank { crate.opening.animation }
        val finalSilent = preEvent.silent

        // Shift-click open-all batch mode on static crates
        if (isBatchMode) return openBatch(player, id, crate, placed, virtual, finalSilent)

        if (force) {
            if (onConfirmedStart != null && !onConfirmedStart()) {
                releaseClaim()
                return false
            }
            startOpening(player, id, crate, placed, openLoc, finalSkipAnimation, virtual, finalSilent, force = true, animationOverride = finalAnimation)
            return true
        }

        // Consume payment (key and/or economy) cleanly
        val ok = consumePaymentAndStart(player, id, crate, placed, openLoc, finalSkipAnimation, virtual, finalSilent, finalAnimation, onConfirmedStart, releaseClaim)
        if (!ok) releaseClaim()
        return ok
    }

    /**
     * Gives [player] the reward [rewardId] of a crate as if they had won it, without a key, a roll, effects or a history
     * entry: for making up a lost reward. On the player's thread.
     */
    fun grant(player: Player, crateId: String, rewardId: String): Boolean {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return false
        val reward = crate.rewards[rewardId] ?: return false
        deliverSingleReward(player, id, crate, NamedReward(rewardId, reward), mutableListOf(), HashSet())
        return true
    }

    /**
     * Tests [rewardId] of [crateId] for [player] without consuming keys/money/cooldowns, incrementing win caps,
     * recording history/leaderboards, or firing [CrateOpenEvent]. On the player's thread.
     *
     * When [dry] is `false`, delivers the reward (including fallback and linked rewards) and plays the crate's opening
     * and rarity-tier effects (respecting [silent] to suppress server-wide broadcasts/public effects).
     * When [dry] is `true`, resolves placeholders, fallback rules, win caps, items, commands, and effects without
     * mutating the player or world.
     */
    fun testReward(
        player: Player,
        crateId: String,
        rewardId: String,
        dry: Boolean = false,
        silent: Boolean = false,
    ): RewardTestReport? {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return null
        val reward = crate.rewards[rewardId] ?: return null
        val rollCtx = rollContextFor(player, id)
        val crateDisplay = plugin.displayNameOf(id, crate)

        val report = inspectReward(
            crateId = id,
            crate = crate,
            crateDisplayName = crateDisplay,
            rewardId = rewardId,
            rollCtx = rollCtx,
            hasPermission = { perm -> player.hasPermission(perm) },
            expandCommand = { resolved, raw -> expandRewardCommand(player, id, crate, resolved, raw) },
            dry = dry,
            silent = silent,
        ) ?: return null

        if (!dry) {
            val delivered = mutableListOf<NamedReward>()
            deliverSingleReward(player, id, crate, NamedReward(rewardId, reward), delivered, HashSet())
            if (delivered.isNotEmpty()) {
                plugin.effects.playOpenEffects(player, player.location, id, crate, delivered, silent = silent)
            }
        }
        return report
    }

    private fun tellMissingKey(player: Player, crateId: String, crate: CrateConfig) {
        val msg = plugin.messageConfig.data
        val crateDisplay = plugin.displayNameOf(crateId, crate)
        val keyDisplay = crate.key.item.name ?: crate.key.item.material
        player send when (plugin.keys.diagnoseMissingKey(player, crateId, crate)) {
            MissingKeyReason.UNTRACKED -> msg.keys.untracked
            MissingKeyReason.NOT_IN_CREATIVE -> msg.keys.notInCreative
            MissingKeyReason.HOLD_IN_HAND -> msg.crate.holdKey(plugin.filler, crateDisplay, keyDisplay)
            MissingKeyReason.HOLD_IN_MAIN_HAND -> msg.crate.holdKeyMainHand(plugin.filler, crateDisplay, keyDisplay)
            MissingKeyReason.PHYSICAL_ONLY_HAS_VIRTUAL -> msg.crate.physicalKeyRequired(plugin.filler, crateDisplay, keyDisplay)
            MissingKeyReason.VIRTUAL_ONLY_HAS_PHYSICAL -> msg.crate.virtualKeyRequired(plugin.filler, crateDisplay, keyDisplay)
            MissingKeyReason.MISSING -> msg.crate.missingKey(plugin.filler, crateDisplay, keyDisplay)
        }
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
        animationOverride: String = crate.opening.animation,
        onConfirmedStart: (() -> Boolean)? = null,
        onAbortClaim: () -> Unit = {},
    ): Boolean {
        val msg = plugin.messageConfig.data
        val crateDisplay = plugin.displayNameOf(crateId, crate)
        val resolvedKey = plugin.keys.resolveSpendKey(player, crateId)
        val hasKey = resolvedKey != null
        val cost = crate.cost.amount.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
        val eco = plugin.economyHook

        val keyRequired = crate.key.required
        val keyOrEco = keyRequired && cost > 0.0 && crate.cost.keyOrEconomy

        val useKey = keyRequired && (!keyOrEco || hasKey)
        val useEco = cost > 0.0 && (!keyOrEco || !hasKey)

        if (useKey && !hasKey) {
            tellMissingKey(player, crateId, crate)
            pushBack(player, placed != null)
            return false
        }
        if (useEco && (eco == null || !eco.has(player, cost, crate.cost.currency))) {
            player send msg.crate.insufficientFunds(plugin.filler, eco?.format(cost, crate.cost.currency) ?: cost.toString(), crateDisplay)
            pushBack(player, placed != null)
            return false
        }

        val spendKeyId = resolvedKey?.first ?: crateId
        val takeVirtualKey = useKey && (resolvedKey?.second == true)

        if (useKey) {
            val keyEvent = KeyUseEvent(player, crateId, spendKeyId, 1, takeVirtualKey)
            plugin.server.pluginManager.callEvent(keyEvent)
            if (keyEvent.isCancelled) return false
        }

        val chargeWorld = player.world.name
        val chargePlayerId = player.uniqueId
        if (useEco && !eco!!.withdraw(player, cost, crate.cost.currency)) {
            player send msg.crate.insufficientFunds(plugin.filler, eco.format(cost, crate.cost.currency), crateDisplay)
            return false
        }
        val refundMoney = {
            if (useEco) {
                val depositAction = { try { eco?.deposit(chargePlayerId, chargeWorld, cost, crate.cost.currency) } catch (_: Throwable) {}; Unit }
                val scheduled = runCatching {
                    player.scheduler.run(plugin, { depositAction() }, { plugin.runTask { depositAction() } })
                }.getOrNull()
                if (scheduled == null) plugin.runTask { depositAction() }
            }
        }

        // The item leaves the inventory here, before the ledger is asked, so a second click finds nothing to use.
        val physicalLocation = plugin.keys.effectivePhysicalLocation(crate)
        val taken = if (useKey && !takeVirtualKey) plugin.keys.takePhysicalKeys(player, spendKeyId, 1, physicalLocation) else []
        if (useKey && !takeVirtualKey && taken.isEmpty()) {
            refundMoney()
            tellMissingKey(player, crateId, crate)
            return false
        }

        val consumeVirtualCrate = virtual && plugin.config.data.virtual.requireVirtualCrateAndKey
        if (!takeVirtualKey && !consumeVirtualCrate && taken.serials.isEmpty()) {
            // Nothing for the database: no key, or one without a serial.
            if (onConfirmedStart != null && !onConfirmedStart()) {
                refundMoney()
                taken.forEach { player.inventory.addItem(it.item) }
                return false
            }
            applyCooldown(player, crateId, crate, placed)
            startOpening(player, crateId, crate, placed, openLoc, skipAnimation, virtual, silent, force = false, animationOverride = animationOverride)
            return true
        }

        val playerId = player.uniqueId
        val lockToken = Any()
        if (openingInFlight.putIfAbsent(playerId, lockToken) != null) {
            onAbortClaim()
            refundMoney()
            taken.forEach { player.inventory.addItem(it.item) }
            player send msg.crate.alreadyOpening
            return false
        }
        plugin.scope.launch {
            withContext(NonCancellable) {
                var keyOk = false
                var crateOk = false
                var refused = false
                var failed = false
                var spentAt = PhysicalKeyRepository.ACTIVE_ONLY
                try {
                    keyOk = when {
                        takeVirtualKey -> VirtualBalanceRepository.consumeKeys(playerId, spendKeyId, 1)
                        taken.serials.isNotEmpty() -> {
                            spentAt = PhysicalKeyRepository.nextTimestamp()
                            val result = PhysicalKeyRepository.spend(taken.serials, spendKeyId, KeyUser(playerId, player.name), now = spentAt)
                            refused = result.rejected.isNotEmpty()
                            plugin.keys.reportRejected(player, spendKeyId, result.rejected)
                            result.spent.isNotEmpty()
                        }
                        else -> true
                    }
                    crateOk = keyOk && (!consumeVirtualCrate || VirtualBalanceRepository.consumeCrates(playerId, crateId, 1))
                } catch (e: Exception) {
                    failed = true
                    plugin.logger.warning("Failed to use up a key or virtual crate for ${player.name}: ${e.message}")
                }

                // Runs inside NonCancellable rollback; every refund step must run so keys/crates are never lost.
                @Suppress("KLOT_SWALLOWED_CANCELLATION")
                suspend fun undo() {
                    onAbortClaim()
                    refundMoney()
                    if (keyOk && takeVirtualKey) try { VirtualBalanceRepository.giveKeys(playerId, spendKeyId, 1) } catch (_: Throwable) {}
                    // A refused item is gone for good; anything else goes back.
                    if (!refused) plugin.keys.returnKeys(player, spendKeyId, taken, expectedUsedAt = spentAt)
                    try { plugin.keys.load(playerId) } catch (_: Throwable) {}
                }

                try {
                    if (failed || !keyOk || !crateOk) {
                        undo()
                        plugin.keys.onPlayer(player) {
                            when {
                                failed -> player send msg.keys.ledgerFailed
                                refused -> Unit
                                !keyOk -> tellMissingKey(player, crateId, crate)
                                else -> player send msg.crate.missingVirtualCrate(plugin.filler, crateDisplay)
                            }
                        }
                        return@withContext
                    }
                    try { plugin.keys.load(playerId) } catch (_: Throwable) {}
                    val started = plugin.keys.onPlayer(player) {
                        openingInFlight.remove(playerId, lockToken)
                        if (onConfirmedStart != null && !onConfirmedStart()) return@onPlayer false
                        applyCooldown(player, crateId, crate, placed)
                        startOpening(player, crateId, crate, placed, openLoc, skipAnimation, virtual, silent, force = false, animationOverride = animationOverride)
                        true
                    }
                    if (started != true) {
                        undo()
                        if (consumeVirtualCrate) try { VirtualBalanceRepository.giveCrates(playerId, crateId, 1) } catch (_: Throwable) {}
                    }
                } finally {
                    openingInFlight.remove(playerId, lockToken)
                }
            }
        }
        return true
    }

    private data class BatchAvailability(
        val keyIds: List<String>,
        val physicalByKey: Map<String, Int>,
        val virtualByKey: Map<String, Int>,
        val physicalTotal: Int,
        val virtualTotal: Int,
    )

    private fun batchAvailability(player: Player, crateId: String, crate: CrateConfig): BatchAvailability {
        val source = plugin.keys.effectiveKeySource(crate)
        val location = plugin.keys.effectivePhysicalLocation(crate)
        val keyIds = plugin.keys.acceptedKeyIds(crateId)
        val canUsePhysical = source.allowsPhysical && plugin.keys.mayUsePhysical(player) &&
            plugin.keys.countAcceptedPhysicalKeys(player, crateId, location) > 0
        val physicalByKey = linkedMapOf<String, Int>()
        val virtualByKey = linkedMapOf<String, Int>()
        var physicalTotal = 0
        var virtualTotal = 0
        for (keyId in keyIds) {
            val phys = if (canUsePhysical) plugin.keys.countPhysicalKeys(player, keyId, PhysicalKeyLocation.INVENTORY) else 0
            val virt = if (source.allowsVirtual) plugin.keys.cachedBalance(player.uniqueId, keyId).keys else 0
            if (phys > 0) physicalByKey[keyId] = phys
            if (virt > 0) virtualByKey[keyId] = virt
            physicalTotal += phys
            virtualTotal += virt
        }
        return BatchAvailability(keyIds, physicalByKey, virtualByKey, physicalTotal, virtualTotal)
    }

    private fun estimateBatchCount(player: Player, crateId: String, crate: CrateConfig, virtual: Boolean): Int {
        val avail = batchAvailability(player, crateId, crate)
        var want = minOf(plugin.config.data.keys.maxShiftClickOpening, avail.physicalTotal + avail.virtualTotal)
        if (virtual && plugin.config.data.virtual.requireVirtualCrateAndKey) {
            want = minOf(want, plugin.keys.cachedBalance(player.uniqueId, crateId).crates)
        }
        val neededSlots = if (crate.opening.requiredSlots >= 0) crate.opening.requiredSlots else plugin.config.data.crates.requiredSlots
        if (effectiveFullInventoryPolicy(crate) == FullInventoryPolicy.DENY && neededSlots > 0) {
            want = minOf(want, freeSlots(player) / neededSlots)
        }
        if (want <= 0) return 0
        want = RewardRoller.maxBatchOpens(crate, rollContextFor(player, crateId), want)
        val needEco = crate.cost.amount.isFinite() && crate.cost.amount > 0.0 && !crate.cost.keyOrEconomy
        if (needEco && want > 0) {
            val eco = plugin.economyHook ?: return 0
            var affordable = 0
            for (n in want downTo 1) {
                val totalCost = crate.cost.amount * n
                if (totalCost.isFinite() && eco.has(player, totalCost, crate.cost.currency)) {
                    affordable = n
                    break
                }
            }
            want = affordable
        }
        return want
    }

    private fun openBatch(
        player: Player,
        crateId: String,
        crate: CrateConfig,
        placed: PlacedCrateRecord?,
        virtual: Boolean,
        silent: Boolean = false,
    ): Boolean {
        val msg = plugin.messageConfig.data
        val crateDisplay = plugin.displayNameOf(crateId, crate)
        val maxBatch = plugin.config.data.keys.maxShiftClickOpening
        val source = plugin.keys.effectiveKeySource(crate)
        val avail = batchAvailability(player, crateId, crate)
        val cachedBal = plugin.keys.cachedBalance(player.uniqueId, crateId)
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
        var want = minOf(maxBatch, avail.physicalTotal + avail.virtualTotal)
        if (consumeVirtualCrates) want = minOf(want, cachedBal.crates)
        val neededSlots = if (crate.opening.requiredSlots >= 0) crate.opening.requiredSlots else plugin.config.data.crates.requiredSlots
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
            else tellMissingKey(player, crateId, crate)
            pushBack(player, placed != null)
            return false
        }
        val maxByWins = RewardRoller.maxBatchOpens(crate, rollContextFor(player, crateId), want)
        if (maxByWins <= 0) {
            player send msg.crate.allRewardsWon(plugin.filler, crateDisplay)
            pushBack(player, placed != null)
            return false
        }
        want = maxByWins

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

        val plan = KeyRules.planBatchKeys(source, want, avail.keyIds, avail.physicalByKey, avail.virtualByKey)
        if (plan.total <= 0) {
            tellMissingKey(player, crateId, crate)
            pushBack(player, placed != null)
            return false
        }

        val primaryKeyId = (plan.physical.keys.firstOrNull() ?: plan.virtual.keys.firstOrNull()) ?: crateId
        val keyEvent = KeyUseEvent(player, crateId, primaryKeyId, plan.total, plan.primaryIsVirtual)
        plugin.server.pluginManager.callEvent(keyEvent)
        if (keyEvent.isCancelled) return false

        val lockToken = Any()
        if (openingInFlight.putIfAbsent(player.uniqueId, lockToken) != null) {
            player send msg.crate.alreadyOpening
            return false
        }

        val takenByKey = linkedMapOf<String, List<TakenKey>>()
        for ([keyId, count] in plan.physical) {
            val take = plugin.keys.takePhysicalKeys(player, keyId, count, PhysicalKeyLocation.INVENTORY)
            if (take.isNotEmpty()) takenByKey[keyId] = take
        }
        val takeVirtualByKey = linkedMapOf<String, Int>()
        takeVirtualByKey.putAll(plan.virtual)
        val playerId = player.uniqueId

        plugin.scope.launch {
            withContext(NonCancellable) {
                val physicalByKey = linkedMapOf<String, MutableList<TakenKey>>()
                val spentAtByKey = HashMap<String, Long>()
                val virtTakenByKey = linkedMapOf<String, Int>()
                var cratesTaken = 0
                val checkedKeys = HashSet<String>()

                // Runs inside NonCancellable rollback; every refund step must run so keys/crates are never lost.
                @Suppress("KLOT_SWALLOWED_CANCELLATION")
                suspend fun undo() {
                    for ([keyId, count] in virtTakenByKey) {
                        if (count > 0) try { VirtualBalanceRepository.giveKeys(playerId, keyId, count) } catch (_: Throwable) {}
                    }
                    if (cratesTaken > 0) try { VirtualBalanceRepository.giveCrates(playerId, crateId, cratesTaken) } catch (_: Throwable) {}
                    for ([keyId, list] in physicalByKey) {
                        if (list.isNotEmpty()) {
                            plugin.keys.returnKeys(player, keyId, list, expectedUsedAt = spentAtByKey[keyId] ?: PhysicalKeyRepository.ACTIVE_ONLY)
                        }
                    }
                    for ([keyId, list] in takenByKey) {
                        if (keyId !in checkedKeys && list.isNotEmpty()) {
                            plugin.keys.returnKeys(player, keyId, list, expectedUsedAt = PhysicalKeyRepository.ACTIVE_ONLY)
                        }
                    }
                    try { plugin.keys.load(playerId) } catch (_: Throwable) {}
                }

                try {
                    try {
                        for ([keyId, taken] in takenByKey) {
                            if (taken.serials.isNotEmpty()) {
                                val opNow = PhysicalKeyRepository.nextTimestamp()
                                spentAtByKey[keyId] = opNow
                                val result = PhysicalKeyRepository.spend(taken.serials, keyId, KeyUser(playerId, player.name), now = opNow)
                                plugin.keys.reportRejected(player, keyId, result.rejected)
                                val good = result.spent.toMutableSet()
                                physicalByKey[keyId] = taken.filter { it.serial == null || good.remove(it.serial) }.toMutableList()
                            } else {
                                physicalByKey[keyId] = taken.toMutableList()
                            }
                            checkedKeys.add(keyId)
                        }
                        for ([keyId, takeCount] in takeVirtualByKey) {
                            if (takeCount > 0) {
                                val took = VirtualBalanceRepository.takeKeys(playerId, keyId, takeCount)
                                if (took > 0) virtTakenByKey[keyId] = took
                            }
                        }
                        val keysTotal = physicalByKey.values.sumOf { it.size } + virtTakenByKey.values.sum()
                        if (consumeVirtualCrates && keysTotal > 0) {
                            cratesTaken = VirtualBalanceRepository.takeCrates(playerId, crateId, keysTotal)
                            var excess = keysTotal - cratesTaken
                            for (keyId in virtTakenByKey.keys.toList().asReversed()) {
                                if (excess <= 0) break
                                val takenVirt = virtTakenByKey[keyId] ?: 0
                                val spare = minOf(excess, takenVirt)
                                if (spare > 0) {
                                    VirtualBalanceRepository.giveKeys(playerId, keyId, spare)
                                    virtTakenByKey[keyId] = takenVirt - spare
                                    excess -= spare
                                }
                            }
                            for (keyId in physicalByKey.keys.toList().asReversed()) {
                                if (excess <= 0) break
                                val list = physicalByKey[keyId] ?: continue
                                val giveBack = minOf(excess, list.size)
                                if (giveBack > 0) {
                                    val slice = list.takeLast(giveBack)
                                    plugin.keys.returnKeys(player, keyId, slice, expectedUsedAt = spentAtByKey[keyId] ?: PhysicalKeyRepository.ACTIVE_ONLY)
                                    repeat(giveBack) { list.removeAt(list.lastIndex) }
                                    excess -= giveBack
                                }
                            }
                        }
                    } catch (e: Exception) {
                        plugin.logger.warning("Failed to use up keys for ${player.name}: ${e.message}")
                        undo()
                        plugin.keys.onPlayer(player) { player send msg.keys.ledgerFailed }
                        return@withContext
                    }
                    try { plugin.keys.load(playerId) } catch (_: Throwable) {}

                    val opened = physicalByKey.values.sumOf { it.size } + virtTakenByKey.values.sum()
                    val started = plugin.keys.onPlayer(player) {
                        openingInFlight.remove(playerId, lockToken)
                        if (opened <= 0) {
                            tellMissingKey(player, crateId, crate)
                            return@onPlayer true
                        }
                        applyCooldown(player, crateId, crate, placed)
                        val rollCtx = rollContextFor(player, crateId)
                        val allWon = mutableListOf<NamedReward>()
                        var actualOpened = 0
                        repeat(opened) {
                            val batch = RewardRoller.rollOpening(crate, rollCtx, alreadyWon = allWon)
                            if (batch.isEmpty()) return@repeat
                            allWon.addAll(batch)
                            actualOpened++
                        }
                        if (actualOpened <= 0) {
                            player send msg.crate.allRewardsWon(plugin.filler, crateDisplay)
                            return@onPlayer false
                        }
                        if (needEco) {
                            val totalCost = crate.cost.amount * actualOpened
                            if (!eco!!.withdraw(player, totalCost, crate.cost.currency)) {
                                player send msg.crate.insufficientFunds(plugin.filler, eco.format(totalCost, crate.cost.currency), crateDisplay)
                                return@onPlayer false
                            }
                        }
                        // Refund any unspent keys/crates back to the exact consumed keyIds when win caps stop a batch early.
                        val unspent = opened - actualOpened
                        if (unspent > 0) {
                            val keyRefunds = linkedMapOf<String, Int>()
                            var rem = unspent
                            for (keyId in virtTakenByKey.keys.toList().asReversed()) {
                                if (rem <= 0) break
                                val takeBack = minOf(rem, virtTakenByKey[keyId] ?: 0)
                                if (takeBack > 0) {
                                    keyRefunds[keyId] = (keyRefunds[keyId] ?: 0) + takeBack
                                    rem -= takeBack
                                }
                            }
                            for (keyId in physicalByKey.keys.toList().asReversed()) {
                                if (rem <= 0) break
                                val takeBack = minOf(rem, physicalByKey[keyId]?.size ?: 0)
                                if (takeBack > 0) {
                                    keyRefunds[keyId] = (keyRefunds[keyId] ?: 0) + takeBack
                                    rem -= takeBack
                                }
                            }
                            plugin.scope.launch {
                                withContext(NonCancellable) {
                                    for ([keyId, count] in keyRefunds) {
                                        try { VirtualBalanceRepository.giveKeys(playerId, keyId, count) } catch (_: Exception) {}
                                    }
                                    if (consumeVirtualCrates) {
                                        try { VirtualBalanceRepository.giveCrates(playerId, crateId, unspent) } catch (_: Exception) {}
                                    }
                                    try { plugin.keys.load(playerId) } catch (_: Exception) {}
                                }
                            }
                        }
                        runBehaviorsPreOpen(player, crateId, crate, placed, openLoc, virtual, force = false, batch = true)
                        var batchRewards: List<NamedReward> = allWon
                        if (CrateRewardRollEvent.getHandlerList().registeredListeners.isNotEmpty() && batchRewards.isNotEmpty()) {
                            val rollEvent = CrateRewardRollEvent(
                                player = player,
                                crateId = crateId,
                                location = openLoc,
                                placedCrate = placed?.let { ApiSnapshots.placedInfo(it, openLoc) },
                                virtual = virtual,
                                batch = true,
                                reroll = false,
                                initialRewards = batchRewards.map { ApiSnapshots.rewardInfo(plugin, crateId, crate, it, player) },
                            )
                            plugin.server.pluginManager.callEvent(rollEvent)
                            batchRewards = rollEvent.getRewardIds().mapNotNull { rid -> crate.rewards[rid]?.let { NamedReward(rid, it) } }
                        }
                        activeOpenings.incrementAndGet()
                        completeOpening(player, crateId, crate, placed, openLoc, batchRewards, actualOpened, virtual, silent)
                        player send msg.crate.batchOpened(plugin.filler, actualOpened, crateDisplay)
                        true
                    }
                    if (started != true) undo()
                } finally {
                    openingInFlight.remove(playerId, lockToken)
                }
            }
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
        force: Boolean = false,
        animationOverride: String = crate.opening.animation,
    ) {
        activeOpenings.incrementAndGet()
        runBehaviorsPreOpen(player, crateId, crate, placed, openLoc, virtual, force = force, batch = false)
        plugin.effects.playPreOpen(player, crateId, crate, location = openLoc, placed = placed, silent = silent)

        var effectiveAnim = animationOverride.lowercase()
        var effectiveSkip = skipAnimation
        if (CrateAnimationStartEvent.getHandlerList().registeredListeners.isNotEmpty()) {
            val animEvent = CrateAnimationStartEvent(
                player = player,
                crateId = crateId,
                animationId = effectiveAnim,
                location = openLoc,
                placedCrate = placed?.let { ApiSnapshots.placedInfo(it, openLoc) },
                virtual = virtual,
                skipAnimation = effectiveSkip,
            )
            plugin.server.pluginManager.callEvent(animEvent)
            effectiveAnim = animEvent.animationId.ifBlank { effectiveAnim }.lowercase()
            effectiveSkip = animEvent.skipAnimation
        }

        val rollCtx = rollContextFor(player, crateId)
        val allowReroll = !effectiveSkip && !silent && crate.reroll.enabled &&
            (crate.reroll.permission.isNullOrBlank() || player.hasPermission(crate.reroll.permission))

        fun fireRollEvent(candidates: List<NamedReward>): List<NamedReward> {
            if (CrateRewardRollEvent.getHandlerList().registeredListeners.isEmpty() || candidates.isEmpty()) return candidates
            val rollEvent = CrateRewardRollEvent(
                player = player,
                crateId = crateId,
                location = openLoc,
                placedCrate = placed?.let { ApiSnapshots.placedInfo(it, openLoc) },
                virtual = virtual,
                batch = false,
                reroll = false,
                initialRewards = candidates.map { ApiSnapshots.rewardInfo(plugin, crateId, crate, it, player) },
            )
            plugin.server.pluginManager.callEvent(rollEvent)
            return rollEvent.getRewardIds().mapNotNull { rid -> crate.rewards[rid]?.let { NamedReward(rid, it) } }
        }

        fun finishOrReroll(rawWon: List<NamedReward>, deferDelivery: Boolean) {
            val finalWon = fireRollEvent(rawWon)
            if (allowReroll && !deferDelivery && player.isOnline && !player.isDead && finalWon.isNotEmpty()) {
                plugin.animations.startReroll(player, crateId, crate, placed, openLoc, virtual, rollCtx, finalWon) { claimed, rerollDefer ->
                    completeOpening(player, crateId, crate, placed, openLoc, claimed, 1, virtual, silent, rerollDefer)
                }
            } else {
                completeOpening(player, crateId, crate, placed, openLoc, finalWon, 1, virtual, silent, deferDelivery)
            }
        }

        if (effectiveSkip || effectiveAnim == "instant") {
            if (placed != null && crate.obtain != ObtainMethod.STATIC) {
                plugin.placed.removeAt(openLoc, clearBlock = true, player = player, reason = CrateRemoveReason.SINGLE_USE)
            }
            val rolled = RewardRoller.rollOpening(crate, rollCtx)
            finishOrReroll(rolled, deferDelivery = false)
            return
        }

        val removedPlaced = AtomicBoolean(false)
        val kept = plugin.animations.start(
            player = player,
            crateId = crateId,
            crate = crate,
            placed = placed,
            openLoc = openLoc,
            virtual = virtual,
            rollContext = rollCtx,
            animationId = effectiveAnim,
        ) { won, deferDelivery, fullOpening ->
            if (placed != null && crate.obtain != ObtainMethod.STATIC && removedPlaced.compareAndSet(false, true)) {
                plugin.placed.removeAt(openLoc, clearBlock = true, player = player, reason = CrateRemoveReason.SINGLE_USE)
            }
            val finalWon = ArrayList(won)
            if (!fullOpening) {
                val nonGuaranteed = finalWon.count { !it.config.guaranteed }
                val extraBase = (crate.opening.rewardCount - nonGuaranteed).coerceAtLeast(0)
                repeat(extraBase) {
                    RewardRoller.roll(crate, finalWon, context = rollCtx, bonus = false)?.let { finalWon.add(it) }
                }
                val bonusCount = RewardRoller.countBonus(crate.opening.bonusChances, crate.opening.bonusMode)
                repeat(bonusCount) {
                    RewardRoller.roll(crate, finalWon, context = rollCtx, bonus = true)?.let { finalWon.add(it) }
                }
            }
            finishOrReroll(finalWon, deferDelivery)
        }
        if (placed != null && crate.obtain != ObtainMethod.STATIC && !kept && removedPlaced.compareAndSet(false, true)) {
            plugin.placed.removeAt(openLoc, clearBlock = true, player = player, reason = CrateRemoveReason.SINGLE_USE)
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
        deferDelivery: Boolean = false,
    ) {
        try {
            val shouldDefer = deferDelivery || !player.isOnline || !player.isConnected || player.isDead
            if (plugin.config.data.debug) {
                plugin.logger.info("[Debug] completeOpening for ${player.name} crate=$crateId deferParam=$deferDelivery online=${player.isOnline} connected=${player.isConnected} dead=${player.isDead} shouldDefer=$shouldDefer")
            }

            // Resolve fallbacks before reserving win caps so a redirected reward doesn't burn the original reward's cap
            // and respects its own max-wins / global-max-wins.
            val reserved = mutableListOf<NamedReward>()
            val reservedCounts = HashMap<String, Int>()
            for (candidate in rewards) {
                val [effective, _] = RewardRoller.resolveFallback(crate, candidate) { perm -> player.hasPermission(perm) }
                val chosen = if (tryReserveWin(player.uniqueId, crateId, effective)) {
                    effective
                } else {
                    val freshCtx = rollContextFor(player, crateId)
                    val replacement = RewardRoller.roll(crate, reserved, context = freshCtx)
                    val resolvedRep = replacement?.let { RewardRoller.resolveFallback(crate, it) { perm -> player.hasPermission(perm) }.first }
                    if (resolvedRep != null && tryReserveWin(player.uniqueId, crateId, resolvedRep)) resolvedRep else null
                }
                if (chosen != null) {
                    reserved.add(chosen)
                    reservedCounts[chosen.id] = (reservedCounts[chosen.id] ?: 0) + 1
                }
            }

            val delivered = mutableListOf<NamedReward>()
            if (shouldDefer) {
                for (reward in reserved) {
                    val [resolved, _] = RewardRoller.resolveFallback(crate, reward) { perm -> player.hasPermission(perm) }
                    delivered.add(resolved)
                }
                val rewardIds = delivered.map { it.id }
                if (rewardIds.isNotEmpty()) {
                    if (plugin.isEnabled) {
                        plugin.scope.launch {
                            withContext(NonCancellable) {
                                runCatching { PendingRewardRepository.queue(player.uniqueId, crateId, rewardIds) }
                                    .onFailure { plugin.logger.warning("Failed to queue pending rewards for ${player.name}: ${it.message}") }
                            }
                        }
                    } else {
                        runBlocking {
                            withTimeoutOrNull(2_000L) {
                                runCatching { PendingRewardRepository.queue(player.uniqueId, crateId, rewardIds) }
                                    .onFailure { plugin.logger.warning("Failed to queue pending rewards on shutdown for ${player.name}: ${it.message}") }
                            }
                        }
                    }
                }
            } else {
                for (reward in reserved) {
                    deliverSingleReward(player, crateId, crate, reward, delivered, HashSet(), reservedCounts = reservedCounts)
                }
            }
            if (delivered.isEmpty()) return

            lastPlayerByCrate[crateId] = player.name
            val primary = delivered.first()
            lastRewardIdByCrate[crateId] = primary.id
            lastRewardNameByCrate[crateId] = primary.config.displayItem.name ?: primary.id

            // Persist the atomically reserved win counters (plus any fallback/linked reward ids not already reserved).
            val dbWinCounts = HashMap(reservedCounts)
            val extraCounts = HashMap<String, Int>()
            for (r in delivered) {
                if (r.id !in reservedCounts) {
                    extraCounts[r.id] = (extraCounts[r.id] ?: 0) + 1
                    dbWinCounts[r.id] = (dbWinCounts[r.id] ?: 0) + 1
                }
            }
            if (extraCounts.isNotEmpty()) {
                val pWins = playerRewardWins.computeIfAbsent(player.uniqueId) { ConcurrentHashMap() }
                for ([rewardId, delta] in extraCounts) {
                    pWins.merge(crateId to rewardId, delta, Int::plus)
                    globalRewardWins.merge(crateId to rewardId, delta, Int::plus)
                }
            }
            if (dbWinCounts.isNotEmpty()) {
                if (plugin.isEnabled) {
                    plugin.scope.launch {
                        withContext(NonCancellable) {
                            try { RewardWinsRepository.increment(player.uniqueId, crateId, dbWinCounts) } catch (_: Exception) {}
                        }
                    }
                } else {
                    runBlocking {
                        withTimeoutOrNull(2_000L) {
                            try { RewardWinsRepository.increment(player.uniqueId, crateId, dbWinCounts) } catch (_: Exception) {}
                        }
                    }
                }
            }

            if (!shouldDefer) {
                plugin.effects.playOpenEffects(player, openLoc, crateId, crate, delivered, placed = placed, silent = silent)
                if (placed != null && crate.obtain == ObtainMethod.STATIC && crate.hologram.rewardLine.isNotBlank()) {
                    val text = plugin.effects.fillPlaceholders(player, crateId, crate, delivered, crate.hologram.rewardLine)
                    plugin.placed.showRewardHologram(placed, crate, text)
                }
            }

            if (plugin.config.data.history.enabled) {
                val rewardIds = delivered.map { it.id }
                val now = System.currentTimeMillis()
                val rec = HistoryRecord(0L, player.uniqueId, player.name, crateId, rewardIds, now, virtual)
                val maxCached = plugin.config.data.history.maxPerPlayer.coerceIn(1, 200)
                val list = historyCache.computeIfAbsent(player.uniqueId) { Collections.synchronizedList(mutableListOf()) }
                synchronized(list) {
                    list.add(0, rec)
                    while (list.size > maxCached) list.removeAt(list.lastIndex)
                }
                plugin.scope.launch {
                    withContext(NonCancellable) {
                        try {
                            HistoryRepository.record(
                                player = player.uniqueId,
                                playerName = player.name,
                                crateId = crateId,
                                rewards = rewardIds,
                                openedAt = now,
                                virtual = virtual,
                                maxPerPlayer = plugin.config.data.history.maxPerPlayer,
                            )
                        } catch (_: Exception) {}
                    }
                }
                plugin.leaderboards.recordOpen(player.uniqueId, crateId, openedCount.coerceAtLeast(1).toLong())
            }

            val hasOpenListeners = CrateOpenEvent.getHandlerList().registeredListeners.isNotEmpty()
            val hasBehaviors = crate.behaviors.isNotEmpty()
            if (hasOpenListeners || hasBehaviors) {
                val apiRewards = Collections.unmodifiableList(delivered.map { r -> ApiSnapshots.rewardInfo(plugin, crateId, crate, r, player) })
                val placedSnapshot = placed?.let { ApiSnapshots.placedInfo(it, openLoc) }
                if (hasOpenListeners) plugin.server.pluginManager.callEvent(
                    CrateOpenEvent(player, crateId, apiRewards, openedCount, virtual, openLoc, placedSnapshot, silent, shouldDefer)
                )
                if (hasBehaviors) {
                    val crateSnapshot: CrateInfo by lazy { ApiSnapshots.crateInfo(plugin, crateId, crate, player) }
                    for (cfg in crate.behaviors) {
                        val behavior = plugin.extensionRegistry.behavior(cfg.type) ?: continue
                        val settingsMap = Collections.unmodifiableMap(LinkedHashMap(cfg.settings))
                        val ctx = object : BehaviorCompleteContext {
                            override val plugin: Plugin get() = this@CrateOpenService.plugin
                            override val player: Player get() = player
                            override val crateId: String get() = crateId
                            override val crate: CrateInfo get() = crateSnapshot
                            override fun getLocation(): Location = openLoc.clone()
                            override val placedCrate: PlacedCrateInfo? get() = placedSnapshot
                            override val rewards: List<RewardInfo> get() = apiRewards
                            override val openedCount: Int get() = openedCount
                            override val isVirtual: Boolean get() = virtual
                            override val isSilent: Boolean get() = silent
                            override val isDeferred: Boolean get() = shouldDefer
                            override val settings: Map<String, String> get() = settingsMap
                        }
                        try {
                            behavior.onOpenComplete(ctx)
                        } catch (e: Exception) {
                            plugin.logger.log(Level.WARNING, "Crate behavior '${cfg.type}' threw in onOpenComplete for '$crateId'", e)
                        }
                    }
                }
            }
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
        isLinked: Boolean = false,
        reservedCounts: MutableMap<String, Int>? = null,
    ) {
        if (!visited.add(original.id)) return
        val [resolved, wasFallback] = RewardRoller.resolveFallback(crate, original) { perm -> player.hasPermission(perm) }
        if (wasFallback) {
            player send plugin.messageConfig.data.crate.fallbackAwarded(
                plugin.filler,
                PlayerPlaceholders.apply(player, original.config.displayItem.name ?: original.id),
                PlayerPlaceholders.apply(player, resolved.config.displayItem.name ?: resolved.id),
            )
        }
        delivered.add(resolved)

        var handledByBehavior = false
        val hasDeliverListeners = CrateRewardDeliverEvent.getHandlerList().registeredListeners.isNotEmpty()
        val rewardSnapshot: RewardInfo by lazy { ApiSnapshots.rewardInfo(plugin, crateId, crate, resolved, player) }
        if (crate.behaviors.isNotEmpty()) {
            val crateSnapshot: CrateInfo by lazy { ApiSnapshots.crateInfo(plugin, crateId, crate, player) }
            for (cfg in crate.behaviors) {
                val behavior = plugin.extensionRegistry.behavior(cfg.type) ?: continue
                val settingsMap = Collections.unmodifiableMap(LinkedHashMap(cfg.settings))
                val ctx = object : BehaviorDeliveryContext {
                    override val plugin: Plugin get() = this@CrateOpenService.plugin
                    override val player: Player get() = player
                    override val crateId: String get() = crateId
                    override val crate: CrateInfo get() = crateSnapshot
                    override val reward: RewardInfo get() = rewardSnapshot
                    override val wasFallback: Boolean get() = wasFallback
                    override val isLinked: Boolean get() = isLinked
                    override val settings: Map<String, String> get() = settingsMap
                    override fun formatText(text: String): String =
                        this@CrateOpenService.plugin.effects.fillPlaceholders(player, crateId, crate, [resolved], text)
                }
                val handled = try {
                    behavior.onRewardDeliver(ctx)
                } catch (e: Exception) {
                    plugin.logger.log(Level.WARNING, "Crate behavior '${cfg.type}' threw in onRewardDeliver for '$crateId'", e)
                    false
                }
                if (handled) handledByBehavior = true
            }
        }

        var suppressItems = false
        var suppressCommands = false
        var skipDefault = handledByBehavior
        if (!skipDefault && hasDeliverListeners) {
            val deliverEvent = CrateRewardDeliverEvent(player, crateId, rewardSnapshot, wasFallback, isLinked)
            plugin.server.pluginManager.callEvent(deliverEvent)
            if (deliverEvent.isCancelled) {
                skipDefault = true
            } else {
                suppressItems = deliverEvent.suppressItems
                suppressCommands = deliverEvent.suppressCommands
            }
        }

        val cfg = resolved.config
        if (!skipDefault) {
            val rollCtx = rollContextFor(player, crateId)
            val rewardValues = RewardPlaceholders.compute(crateId, crate, plugin.displayNameOf(crateId, crate), resolved.id, cfg, rollCtx)
            val rewardDisplay = PlayerPlaceholders.apply(player, rewardValues.displayName)
            val crateDisplay = PlayerPlaceholders.apply(player, plugin.displayNameOf(crateId, crate))

            // Check explicit static XaliRedeem voucher grant
            val redeemHook = plugin.redeemHook
            if (redeemHook != null && plugin.config.data.redeem.enabled && !cfg.redeem.voucher.isNullOrBlank()) {
                redeemHook.giveVoucher(player.uniqueId, cfg.redeem.voucher, cfg.redeem.voucherAmount)
            }

            // Build all ItemStacks to give for this reward, splitting overstacked items into legal stack sizes so
            // non-stackable items (swords, tools, shulkers) never create illegal stacks on vanilla or ViaBackwards clients.
            val itemsToGive = mutableListOf<ItemStack>()
            if (!suppressItems) {
                if (cfg.giveItem.enabled) {
                    plugin.items.buildRewardGrantItem(crateId, resolved.id, player)?.let { addSplitStacks(itemsToGive, it) }
                }
                for (extra in cfg.items) {
                    addSplitStacks(
                        itemsToGive,
                        plugin.items.build(extra, placeholderable = rewardValues, player = player, expandPapi = plugin.hasPlaceholders),
                    )
                }
            }

            val expandedConsoleCmds = if (suppressCommands) [] else cfg.commands.map { expandRewardCommand(player, crateId, crate, resolved, it) }
            val expandedPlayerCmds = if (suppressCommands) [] else cfg.playerCommands.map { expandRewardCommand(player, crateId, crate, resolved, it) }

            val forceRedeemForDead = player.isDead && cfg.redeem.mode != RedeemDeliveryMode.NEVER &&
                redeemHook != null && plugin.config.data.redeem.enabled

            // Route entire ad-hoc reward into XaliRedeem when redeem.mode == ALWAYS (or when player died mid-animation)
            if ((cfg.redeem.mode == RedeemDeliveryMode.ALWAYS || forceRedeemForDead) && redeemHook != null && plugin.config.data.redeem.enabled) {
                redeemHook.storeReward(
                    player = player.uniqueId,
                    crateId = crateId,
                    title = rewardDisplay,
                    description = ["&7Won from $crateDisplay"],
                    icon = plugin.items.buildRewardPreviewItem(crateId, resolved.id, player) ?: itemsToGive.firstOrNull(),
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
        }

        // Linked rewards
        for (linkedId in cfg.linkedRewards) {
            if (linkedId in visited) continue
            val child = crate.rewards[linkedId] ?: continue
            if (reservedCounts != null) {
                val [resolvedLinked, _] = RewardRoller.resolveFallback(crate, NamedReward(linkedId, child)) { perm -> player.hasPermission(perm) }
                if (!tryReserveWin(player.uniqueId, crateId, resolvedLinked)) continue
                reservedCounts[resolvedLinked.id] = (reservedCounts[resolvedLinked.id] ?: 0) + 1
            }
            deliverSingleReward(player, crateId, crate, NamedReward(linkedId, child), delivered, visited, isLinked = true, reservedCounts = reservedCounts)
        }
    }

    private fun expandRewardCommand(player: Player, crateId: String, crate: CrateConfig, reward: NamedReward, raw: String): String =
        plugin.effects.fillPlaceholders(player, crateId, crate, [reward], RewardRoller.expandRandomAmounts(raw)).filter { !it.isISOControl() }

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
        player.velocity = player.location.direction.multiply(-0.8).setY(0.35)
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

    companion object {
        /**
         * Pure inspection of how [rewardId] in [crate] resolves for a player with [rollCtx] and [hasPermission],
         * usable both by `/xalicrates test` (live & dry-run) and unit tests without a running server.
         */
        fun inspectReward(
            crateId: String,
            crate: CrateConfig,
            crateDisplayName: String,
            rewardId: String,
            rollCtx: RollContext = RollContext.DEFAULT,
            hasPermission: (String) -> Boolean = { false },
            expandCommand: (NamedReward, String) -> String = { resolved, raw ->
                val vals = RewardPlaceholders.compute(crateId, crate, crateDisplayName, resolved.id, resolved.config, rollCtx)
                vals.setPlaceholders(RewardRoller.expandRandomAmounts(raw))
            },
            dry: Boolean = false,
            silent: Boolean = false,
        ): RewardTestReport? {
            val originalCfg = crate.rewards[rewardId] ?: return null
            val original = NamedReward(rewardId, originalCfg)
            val [primaryResolved, fallbackTriggered] = RewardRoller.resolveFallback(crate, original, hasPermission)
            val values = RewardPlaceholders.compute(crateId, crate, crateDisplayName, primaryResolved.id, primaryResolved.config, rollCtx)

            val consoleCmds = mutableListOf<String>()
            val playerCmds = mutableListOf<String>()
            val linkedIds = mutableListOf<String>()
            var itemCount = 0
            val visited = HashSet<String>()

            fun walk(entry: NamedReward, isLinked: Boolean) {
                if (!visited.add(entry.id)) return
                val [resolved, _] = RewardRoller.resolveFallback(crate, entry, hasPermission)
                if (isLinked) linkedIds.add(resolved.id)
                val cfg = resolved.config
                if (cfg.giveItem.enabled) itemCount++
                itemCount += cfg.items.size
                for (cmd in cfg.commands) consoleCmds.add(expandCommand(resolved, cmd))
                for (cmd in cfg.playerCommands) playerCmds.add(expandCommand(resolved, cmd))
                for (nextId in cfg.linkedRewards) {
                    val nextCfg = crate.rewards[nextId] ?: continue
                    walk(NamedReward(nextId, nextCfg), isLinked = true)
                }
            }

            walk(original, isLinked = false)

            val tier = crate.tiers[primaryResolved.config.rarity]
            val hasEffects = (tier != null && (tier.actions.isNotEmpty() || tier.sounds.isNotEmpty() || tier.particles.isNotEmpty() || tier.fireworks.isNotEmpty())) ||
                crate.effects.actions.isNotEmpty() ||
                crate.effects.sounds.isNotEmpty() ||
                crate.effects.particles.isNotEmpty() ||
                crate.effects.fireworks.isNotEmpty()

            return RewardTestReport(
                requestedId = rewardId,
                resolvedId = primaryResolved.id,
                fallbackTriggered = fallbackTriggered,
                fallbackPermission = if (fallbackTriggered) originalCfg.fallback?.permission else null,
                displayName = values.displayName,
                chance = values.chance,
                baseChance = values.baseChance,
                weight = values.weight,
                rarity = values.rarityDisplay,
                obtainable = values.obtainable,
                wins = values.wins,
                maxWins = values.maxWins,
                globalWins = values.globalWins,
                globalMaxWins = values.globalMaxWins,
                itemCount = itemCount,
                consoleCommands = consoleCmds,
                playerCommands = playerCmds,
                linkedRewards = linkedIds,
                voucher = primaryResolved.config.redeem.voucher?.takeIf { it.isNotBlank() },
                hasEffects = hasEffects,
                dry = dry,
                silent = silent,
            )
        }
    }
}

/** Diagnostic report returned by [CrateOpenService.testReward] and [CrateOpenService.inspectReward]. */
data class RewardTestReport(
    val requestedId: String,
    val resolvedId: String,
    val fallbackTriggered: Boolean,
    val fallbackPermission: String?,
    val displayName: String,
    val chance: String,
    val baseChance: String,
    val weight: String,
    val rarity: String,
    val obtainable: Boolean,
    val wins: Int,
    val maxWins: Int,
    val globalWins: Int,
    val globalMaxWins: Int,
    val itemCount: Int,
    val consoleCommands: List<String>,
    val playerCommands: List<String>,
    val linkedRewards: List<String>,
    val voucher: String?,
    val hasEffects: Boolean,
    val dry: Boolean,
    val silent: Boolean,
)
