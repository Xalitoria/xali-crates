package mc.xalitoria.crates.paper.service

import com.xalitoria.util.message.fail
import com.xalitoria.util.message.send
import com.xalitoria.util.paper.runConsoleCommand
import com.xalitoria.util.paper.runTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.db.repository.KeyRejection
import mc.xalitoria.crates.paper.data.db.repository.KeyUser
import mc.xalitoria.crates.paper.data.db.repository.PhysicalKeyRepository
import mc.xalitoria.crates.paper.data.db.repository.RejectedKey
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalance
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository
import mc.xalitoria.crates.paper.data.db.tables.KeyState
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.FullInventoryPolicy
import mc.xalitoria.crates.paper.data.model.KeySource
import mc.xalitoria.crates.paper.data.model.PhysicalKeyLocation
import net.xalitoria.crates.KeyGiveEvent
import net.xalitoria.crates.KeyTakeEvent
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** One physical key taken out of an inventory. [serial] is null for a key without one (`keys.accept-untracked`). */
data class TakenKey(val item: ItemStack, val serial: UUID?)

/** Non-null tracked key serial UUIDs from this list of taken physical keys. */
val List<TakenKey>.serials: List<UUID> get() = mapNotNull { it.serial }

/** Count of untracked (unserialized) physical keys in this list. */
val List<TakenKey>.untracked: Int get() = count { it.serial == null }

/**
 * Manages physical and virtual crate keys and virtual crates, with an online memory cache backed by atomic DB queries.
 *
 * A physical key is only as good as its row in [PhysicalKeyRepository]. The order is always the same: the item leaves the
 * inventory on the player's own thread, then one conditional update uses its serial, and only then does anything come of
 * it. A new key is recorded before its item exists. When something fails in between, the key goes back to the player, or
 * becomes a virtual key when they are gone.
 */
class KeyService(private val plugin: XaliCrates) {
    private val cache = ConcurrentHashMap<UUID, Map<String, VirtualBalance>>()
    private val transferInFlight = ConcurrentHashMap<UUID, Any>()

    suspend fun load(player: UUID) {
        val data = VirtualBalanceRepository.of(player)
        if (plugin.server.getPlayer(player) != null) cache[player] = data
    }

    fun refresh(player: UUID) {
        if (plugin.server.getPlayer(player) != null) plugin.scope.launch { try { load(player) } catch (e: CancellationException) { throw e } catch (_: Exception) {} }
    }

    fun forget(player: UUID) {
        cache.remove(player)
    }

    fun cachedAll(player: UUID): Map<String, VirtualBalance> = cache[player].orEmpty()

    fun cachedBalance(player: UUID, crateId: String): VirtualBalance = cache[player]?.get(crateId.lowercase()) ?: VirtualBalance.ZERO

    fun totalVirtualKeys(player: UUID): Int = cache[player]?.values?.sumOf { it.keys } ?: 0

    // ---- Physical keys in an inventory (on the player's thread)

    /** The crate [stack] is a key of, when it is one that can be tried: it has a serial, or keys without one are accepted. */
    internal fun usableKeyCrate(stack: ItemStack?): String? {
        if (stack == null || stack.type.isAir) return null
        val id = plugin.items.keyCrateIdOf(stack) ?: return null
        if (plugin.items.keySerialOf(stack) != null) return id
        val keys = plugin.config.data.keys
        // A key with our tag and no serial is from before serials; one without our tag was matched by its looks,
        // which `require-pdc-tag: false` asks for.
        return id.takeIf { keys.acceptUntracked || !plugin.items.hasKeyTag(stack) }
    }

    /** Ordered list of key crate ids accepted by [crateId]: always [crateId] first, then `key.accepted-keys`. */
    fun acceptedKeyIds(crateId: String): List<String> {
        val id = crateId.lowercase()
        val extras = plugin.crates[id]?.key?.acceptedKeys.orEmpty()
        if (extras.isEmpty()) return [id]
        val out = ArrayList<String>(1 + extras.size)
        out.add(id)
        for (raw in extras) {
            val clean = raw.lowercase()
            if (clean.isNotBlank() && clean !in out) out.add(clean)
        }
        return out
    }

    /** Effective key source policy for [crateId] (`key.source` override or global `keys.source`). */
    fun effectiveKeySource(crateId: String): KeySource = effectiveKeySource(plugin.crates[crateId.lowercase()])

    /** Effective key source policy for [crate] (`key.source` override or global `keys.source`). */
    fun effectiveKeySource(crate: CrateConfig?): KeySource = crate?.key?.source ?: plugin.config.data.keys.source

    /** Effective physical key location requirement for [crateId] (`key.physical-location` override or global `keys.physical-location`). */
    fun effectivePhysicalLocation(crateId: String): PhysicalKeyLocation = effectivePhysicalLocation(plugin.crates[crateId.lowercase()])

    /** Effective physical key location requirement for [crate] (`key.physical-location` override or global `keys.physical-location`). */
    fun effectivePhysicalLocation(crate: CrateConfig?): PhysicalKeyLocation =
        crate?.key?.physicalLocation ?: plugin.config.data.keys.physicalLocation

    /** Whether [player] carries a key of [crateId] in [location] that is refused only because it has no serial. */
    fun holdsUntrackedKey(player: Player, crateId: String, location: PhysicalKeyLocation = PhysicalKeyLocation.INVENTORY): Boolean {
        val id = crateId.lowercase()
        return keySlots(player, location).any { slot ->
            val stack = player.inventory.getItem(slot)
            stack != null && plugin.items.keyCrateIdOf(stack) == id && usableKeyCrate(stack) == null
        }
    }

    /** Whether [player] carries an untracked key matching [crateId] or any of its `key.accepted-keys` in [location]. */
    fun holdsUntrackedAcceptedKey(player: Player, crateId: String, location: PhysicalKeyLocation = PhysicalKeyLocation.INVENTORY): Boolean =
        acceptedKeyIds(crateId).any { holdsUntrackedKey(player, it, location) }

    /** The slots a key is checked or taken from under [location], in priority order. */
    private fun keySlots(player: Player, location: PhysicalKeyLocation = PhysicalKeyLocation.INVENTORY): List<Int> {
        val inventory = player.inventory
        return KeyRules.physicalSlotOrder(inventory.heldItemSlot, OFF_HAND_SLOT, inventory.storageContents.indices, location)
    }

    /** How many keys a slot holds: a serial is one key however many of the item are stacked on it. */
    private fun keysIn(stack: ItemStack): Int = if (plugin.items.keySerialOf(stack) != null) 1 else stack.amount

    fun countPhysicalKeys(player: Player, crateId: String, location: PhysicalKeyLocation = PhysicalKeyLocation.INVENTORY): Int {
        val id = crateId.lowercase()
        return keySlots(player, location).sumOf { slot ->
            val stack = player.inventory.getItem(slot)
            if (stack != null && usableKeyCrate(stack) == id) keysIn(stack) else 0
        }
    }

    /** Counts physical keys for all crates in a single pass over [player]'s inventory and off-hand. */
    fun countAllPhysicalKeys(player: Player): Map<String, Int> {
        val counts = HashMap<String, Int>()
        for (slot in keySlots(player)) {
            val stack = player.inventory.getItem(slot) ?: continue
            val id = usableKeyCrate(stack) ?: continue
            counts[id] = (counts[id] ?: 0) + keysIn(stack)
        }
        return counts
    }

    /** Counts physical keys across [crateId] and any shared keys in `key.accepted-keys` within [location]. */
    fun countAcceptedPhysicalKeys(player: Player, crateId: String, location: PhysicalKeyLocation = PhysicalKeyLocation.INVENTORY): Int =
        acceptedKeyIds(crateId).sumOf { countPhysicalKeys(player, it, location) }

    /** Counts virtual keys across [crateId] and any shared keys in `key.accepted-keys`. */
    fun countAcceptedVirtualKeys(playerId: UUID, crateId: String): Int =
        acceptedKeyIds(crateId).sumOf { cachedBalance(playerId, it).keys }

    /**
     * Resolves which accepted key crate id and medium (physical vs virtual) to spend to open [crateId],
     * respecting the crate's effective [KeySource] and [PhysicalKeyLocation].
     * Returns `(keyCrateId to isVirtual)` or `null` when [player] has no usable key for [crateId].
     */
    fun resolveSpendKey(player: Player, crateId: String): Pair<String, Boolean>? {
        val id = crateId.lowercase()
        val crate = plugin.crates[id]
        val source = effectiveKeySource(crate)
        val location = effectivePhysicalLocation(crate)
        val ids = acceptedKeyIds(id)
        val allowPhys = source.allowsPhysical && mayUsePhysical(player)
        val physicalByKey = if (allowPhys) ids.associateWith { countPhysicalKeys(player, it, location) } else emptyMap()
        val virtualByKey = if (source.allowsVirtual) ids.associateWith { cachedBalance(player.uniqueId, it).keys } else emptyMap()
        return KeyRules.selectSpendKey(source, ids, physicalByKey, virtualByKey)
    }

    fun hasAnyKey(player: Player, crateId: String): Boolean = resolveSpendKey(player, crateId) != null

    /** Diagnoses why [player] could not provide a usable key for [crateId] under its effective key settings. */
    fun diagnoseMissingKey(player: Player, crateId: String, crate: CrateConfig? = plugin.crates[crateId.lowercase()]): MissingKeyReason {
        val id = crateId.lowercase()
        val location = effectivePhysicalLocation(crate)
        return KeyRules.diagnoseMissingKey(
            source = effectiveKeySource(crate),
            physicalLocation = location,
            mayUsePhysical = mayUsePhysical(player),
            hasUntrackedInEligibleSlot = holdsUntrackedAcceptedKey(player, id, location),
            hasUntrackedInInventory = holdsUntrackedAcceptedKey(player, id, PhysicalKeyLocation.INVENTORY),
            physicalInEligibleSlot = countAcceptedPhysicalKeys(player, id, location),
            physicalInInventory = countAcceptedPhysicalKeys(player, id, PhysicalKeyLocation.INVENTORY),
            virtualCount = countAcceptedVirtualKeys(player.uniqueId, id),
        )
    }

    /** Whether [player] may use physical keys at all: not in creative mode, unless the config or `xalicrates.admin` says so. */
    fun mayUsePhysical(player: Player): Boolean =
        player.gameMode != GameMode.CREATIVE || plugin.config.data.keys.useInCreative || player.hasPermission(Permissions.ADMIN)

    /**
     * Takes up to [max] physical keys of [crateId] out of [player]'s inventory within [location]. Nothing has been checked
     * yet: the serials still have to be used in the ledger. An item with a serial is taken whole, since a stack on one
     * serial is copies.
     */
    fun takePhysicalKeys(
        player: Player,
        crateId: String,
        max: Int,
        location: PhysicalKeyLocation = PhysicalKeyLocation.INVENTORY,
    ): List<TakenKey> {
        val id = crateId.lowercase()
        val taken = mutableListOf<TakenKey>()
        for (slot in keySlots(player, location)) {
            if (taken.size >= max) break
            val stack = player.inventory.getItem(slot) ?: continue
            if (usableKeyCrate(stack) != id) continue
            val serial = plugin.items.keySerialOf(stack)
            val copy = stack.clone().also { it.amount = 1 }
            if (serial != null) {
                player.inventory.setItem(slot, null)
                taken.add(TakenKey(copy, serial))
                continue
            }
            val take = minOf(stack.amount, max - taken.size)
            if (take >= stack.amount) player.inventory.setItem(slot, null)
            else player.inventory.setItem(slot, stack.clone().also { it.amount -= take })
            repeat(take) { taken.add(TakenKey(copy.clone(), null)) }
        }
        return taken
    }

    /** Consumes 1 physical crate item from [player]'s inventory (preferring main hand, then off-hand, then storage); returns true if taken. */
    fun consumePhysicalCrate(player: Player, crateId: String): Boolean {
        val id = crateId.lowercase()
        for (slot in keySlots(player)) {
            val stack = player.inventory.getItem(slot) ?: continue
            if (plugin.items.crateIdOf(stack) != id) continue
            if (stack.amount <= 1) player.inventory.setItem(slot, null)
            else player.inventory.setItem(slot, stack.clone().also { it.amount -= 1 })
            return true
        }
        return false
    }

    // ---- Between threads

    /**
     * Runs [block] on [player]'s thread and returns what it gives, or null when it never ran or the player is gone: offline,
     * dead, retired, the plugin stopping, or their region not answering. The block does not run after null was returned.
     */
    suspend fun <T : Any> onPlayer(player: Player, block: () -> T): T? {
        if (!plugin.isEnabled) return null
        val claimed = AtomicBoolean()
        val result = CompletableDeferred<Result<T>?>()
        val scheduled = try {
            player.scheduler.run(plugin, {
                if (claimed.compareAndSet(false, true)) {
                    result.complete(if (player.isOnline && !player.isDead) runCatching(block) else null)
                }
            }, { if (claimed.compareAndSet(false, true)) result.complete(null) })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            null
        }
        if (scheduled == null) return null
        val answer = withTimeoutOrNull(SCHEDULE_TIMEOUT_MS) { result.await() }
        if (answer != null) return answer.getOrThrow()
        return if (claimed.compareAndSet(false, true)) null else result.await()?.getOrThrow()
    }

    /**
     * Gives back keys that were taken for something that came to nothing: used serials become active again and the items
     * return, or, when the player is no longer there to take them, they become virtual keys.
     */
    // Runs inside NonCancellable rollback; restore/reload failures must not skip virtual-key fallback.
    @Suppress("KLOT_SWALLOWED_CANCELLATION")
    suspend fun returnKeys(
        player: Player,
        crateId: String,
        keys: List<TakenKey>,
        expectedUsedAt: Long = PhysicalKeyRepository.ACTIVE_ONLY,
    ) {
        if (keys.isEmpty()) return
        val id = crateId.lowercase()
        withContext(NonCancellable) {
            if (expectedUsedAt != PhysicalKeyRepository.ACTIVE_ONLY) {
                runCatching { PhysicalKeyRepository.restore(keys.serials, player.uniqueId, expectedUsedAt = expectedUsedAt) }
                    .onFailure { plugin.logger.severe("Could not restore ${player.name}'s $id key(s) ${keys.serials}: ${it.message}") }
            }
            val given = onPlayer(player) {
                val over = player.inventory.addItem(*keys.map { it.item.clone() }.toTypedArray()).values
                over.forEach { player.world.dropItemNaturally(player.location, it) { dropped -> dropped.thrower = player.uniqueId } }
            }
            if (given == null) keepAsVirtual(player.uniqueId, id, keys.serials, keys.untracked, expectedUsedAt = expectedUsedAt)
        }
    }

    // Runs inside NonCancellable rollback; virtual-key rescue and cache reload are best-effort.
    @Suppress("KLOT_SWALLOWED_CANCELLATION")
    private suspend fun keepAsVirtual(
        player: UUID,
        crateId: String,
        serials: List<UUID>,
        untracked: Int = 0,
        expectedUsedAt: Long = PhysicalKeyRepository.ACTIVE_ONLY,
    ) {
        runCatching { PhysicalKeyRepository.convertToVirtual(player, crateId, serials, untracked, expectedUsedAt = expectedUsedAt) }
            .onFailure { plugin.logger.severe("Could not save ${serials.size + untracked} $crateId key(s) of $player as virtual keys (serials $serials): ${it.message}") }
        try { load(player) } catch (_: Throwable) {}
    }

    /** Logs, tells the player and staff, and runs the configured commands for key items that were refused (and are gone). */
    fun reportRejected(player: Player, crateId: String, rejected: List<RejectedKey>) {
        if (rejected.isEmpty()) return
        val settings = plugin.config.data.keys
        val messages = plugin.messageConfig.data.keys
        for (key in rejected) {
            val serial = key.serial.toString()
            val short = serial.take(8)
            val type = when (key.reason) {
                KeyRejection.USED -> "copied"
                KeyRejection.REVOKED -> "revoked"
                KeyRejection.UNKNOWN, KeyRejection.WRONG_CRATE -> "forged"
            }
            val detail = when (key.reason) {
                KeyRejection.USED -> "(${key.record?.state?.name?.lowercase()} by ${key.record?.usedByName}, made for ${key.record?.issuedToName})"
                KeyRejection.REVOKED -> "(revoked by ${key.record?.usedByName})"
                KeyRejection.WRONG_CRATE -> "(a key of ${key.record?.crateId} edited to say $crateId)"
                KeyRejection.UNKNOWN -> "(this serial was never made)"
            }
            plugin.logger.warning("${player.name} (${player.uniqueId}) used a $type key for $crateId, serial $serial $detail. The item was removed.")
            player.runTask(plugin) {
                player send when (key.reason) {
                    USED -> messages.invalidUsed(plugin.filler, short)
                    REVOKED -> messages.invalidRevoked(plugin.filler, short)
                    UNKNOWN, WRONG_CRATE -> messages.invalidUnknown(plugin.filler, short)
                }
            }
            if (settings.alertStaff) {
                val alert = messages.alert(plugin.filler, player.name, type, crateId, short, detail)
                for (staff in Bukkit.getOnlinePlayers()) staff.runTask(plugin) { if (staff.hasPermission(Permissions.ALERTS)) staff send alert }
            }
            if (settings.onInvalidCommands.isNotEmpty()) {
                val templates = settings.onInvalidCommands.map { command ->
                    command.removePrefix("/")
                        .replace("{player}", player.name)
                        .replace("{uuid}", player.uniqueId.toString())
                        .replace("{crate}", crateId)
                        .replace("{serial}", serial)
                        .replace("{type}", type)
                }
                player.scheduler.run(plugin, {
                    for (t in templates) plugin.runConsoleCommand(PlayerPlaceholders.apply(player, t).filter { !it.isISOControl() })
                }, {
                    for (t in templates) plugin.runConsoleCommand(t.filter { !it.isISOControl() })
                })
            }
        }
    }

    // ---- Making keys

    private fun freeSlots(player: Player): Int =
        player.inventory.storageContents.count { it == null || it.type.isAir }

    /**
     * Gives [amount] physical keys to [player], each with its own serial. What does not fit becomes virtual keys, or with
     * `keys.virtual-on-full-inventory: false` is stored in XaliRedeem or dropped as `crates.full-inventory` says. For a
     * player who left or died, everything becomes virtual keys.
     *
     * @return false when the crate does not exist or there is nothing to give
     */
    suspend fun issuePhysicalKeys(player: Player, crateId: String, amount: Int, issuedBy: String): Boolean {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return false
        if (amount <= 0) return false
        val owner = KeyUser(player.uniqueId, player.name)
        withContext(NonCancellable) {
            val settings = plugin.config.data
            val toVirtual = settings.keys.virtualOnFullInventory
            val free = onPlayer(player) { freeSlots(player) }
            val items = when {
                free == null -> 0
                toVirtual -> minOf(amount, free)
                else -> minOf(amount, free + MAX_OVERFLOW_ITEMS)
            }
            val serials = PhysicalKeyRepository.issue(id, owner, issuedBy, items, virtual = amount - items)
            if (serials.isNotEmpty()) {
                val unplaced: List<UUID>? = onPlayer(player) {
                    val stacks = serials.mapNotNull { serial -> plugin.items.buildIssuedKey(id, serial, player)?.let { serial to it } }
                    val over = stacks.filter { player.inventory.addItem(it.second).isNotEmpty() }
                    val redeem = plugin.redeemHook
                    when {
                        over.isEmpty() -> []
                        toVirtual -> over.map { it.first }
                        redeem != null && settings.redeem.enabled && settings.crates.fullInventory == FullInventoryPolicy.REDEEM -> {
                            redeem.storeOverflow(
                                player = player.uniqueId,
                                crateId = id,
                                crateName = plugin.displayNameOf(id, crate),
                                rewardName = crate.key.item.name ?: "$id Key",
                                items = over.map { it.second },
                                icon = over.first().second,
                            )
                            []
                        }
                        else -> {
                            over.forEach { player.world.dropItemNaturally(player.location, it.second) { dropped -> dropped.thrower = player.uniqueId } }
                            []
                        }
                    }
                }
                val keep = unplaced ?: serials
                if (keep.isNotEmpty()) keepAsVirtual(player.uniqueId, id, keep)
            }
            try { load(player.uniqueId) } catch (_: Throwable) {}
            plugin.runTask { plugin.server.pluginManager.callEvent(KeyGiveEvent(player.uniqueId, id, amount, virtual = false)) }
        }
        return true
    }

    /** [issuePhysicalKeys] without waiting. Returns false when the crate does not exist or there is nothing to give. */
    fun givePhysicalKeys(player: Player, crateId: String, amount: Int, issuedBy: String = "api"): Boolean {
        val id = crateId.lowercase()
        if (amount <= 0 || id !in plugin.crates) return false
        plugin.scope.launch {
            runCatching { issuePhysicalKeys(player, id, amount, issuedBy) }.onFailure {
                plugin.logger.severe("Could not give $amount $id key(s) to ${player.name} ($issuedBy); nothing was given: ${it.message}")
            }
        }
        return true
    }

    /** Takes up to [amount] physical keys from [player] for good; returns how many good ones there were. */
    suspend fun takeBackPhysicalKeys(player: Player, crateId: String, amount: Int, by: String): Int {
        val id = crateId.lowercase()
        return withContext(NonCancellable) {
            val taken = onPlayer(player) { takePhysicalKeys(player, id, amount) } ?: return@withContext 0
            if (taken.serials.isEmpty()) return@withContext taken.untracked
            val opNow = PhysicalKeyRepository.nextTimestamp()
            val result = try {
                PhysicalKeyRepository.spend(taken.serials, id, KeyUser(player.uniqueId, player.name), KeyState.TAKEN, now = opNow)
            } catch (e: Exception) {
                returnKeys(player, id, taken, expectedUsedAt = opNow)
                throw e
            }
            plugin.logger.info("$by took ${result.spent.size + taken.untracked} physical $id key(s) from ${player.name}.")
            reportRejected(player, id, result.rejected)
            result.spent.size + taken.untracked
        }
    }

    fun givePhysicalCrates(player: Player, crateId: String, amount: Int): Boolean {
        if (amount <= 0) return false
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return false
        val template = plugin.items.buildCrateItem(id, 1, player) ?: return false
        val maxStack = template.maxStackSize.coerceAtLeast(1)
        val overflow = mutableListOf<ItemStack>()
        var remaining = amount.coerceAtMost(MAX_CRATE_GIVE)
        while (remaining > 0) {
            val batch = minOf(remaining, maxStack)
            val stack = template.clone().also { it.amount = batch }
            overflow.addAll(player.inventory.addItem(stack).values)
            remaining -= batch
        }
        val cappedExcess = (amount - MAX_CRATE_GIVE).coerceAtLeast(0)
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
                overflow.forEach { player.world.dropItemNaturally(player.location, it) { dropped -> dropped.thrower = player.uniqueId } }
            }
        }
        return true
    }

    // ---- Virtual keys and crates

    private fun updateCachedBalance(player: UUID, crateId: String, transform: (VirtualBalance) -> VirtualBalance?) {
        if (plugin.server.getPlayer(player) == null) return
        var needsRefresh = false
        val updated = cache.computeIfPresent(player) { _, existing ->
            val prev = existing[crateId] ?: VirtualBalance.ZERO
            val next = transform(prev)
            if (next == null) {
                needsRefresh = true
                existing
            } else {
                existing + (crateId to next)
            }
        }
        if (updated == null || needsRefresh) refresh(player)
    }

    suspend fun giveVirtualKeys(player: UUID, crateId: String, amount: Int): Int {
        val id = crateId.lowercase()
        val total = VirtualBalanceRepository.giveKeys(player, id, amount)
        updateCachedBalance(player, id) { it.copy(keys = total) }
        plugin.runTask { plugin.server.pluginManager.callEvent(KeyGiveEvent(player, id, amount, virtual = true)) }
        return total
    }

    suspend fun takeVirtualKeys(player: UUID, crateId: String, amount: Int): Int {
        val id = crateId.lowercase()
        val taken = VirtualBalanceRepository.takeKeys(player, id, amount)
        if (taken > 0) {
            updateCachedBalance(player, id) { if (it.keys < taken) null else it.copy(keys = it.keys - taken) }
            plugin.runTask { plugin.server.pluginManager.callEvent(KeyTakeEvent(player, id, taken, virtual = true)) }
        }
        return taken
    }

    suspend fun giveVirtualCrates(player: UUID, crateId: String, amount: Int): Int {
        val id = crateId.lowercase()
        val total = VirtualBalanceRepository.giveCrates(player, id, amount)
        updateCachedBalance(player, id) { it.copy(crates = total) }
        return total
    }

    suspend fun takeVirtualCrates(player: UUID, crateId: String, amount: Int): Int {
        val id = crateId.lowercase()
        val taken = VirtualBalanceRepository.takeCrates(player, id, amount)
        if (taken > 0) updateCachedBalance(player, id) { if (it.crates < taken) null else it.copy(crates = it.crates - taken) }
        return taken
    }

    // ---- Claiming and depositing

    /** Withdraws [amount] virtual keys into physical key items (or all of [crateId] when [claimAll] is true), as far as they fit. */
    fun claimKey(player: Player, crateId: String, amount: Int, claimAll: Boolean = false, after: Runnable? = null) {
        val id = crateId.lowercase()
        if (id !in plugin.crates) {
            player fail plugin.messageConfig.data.commands.unknownCrate(plugin.filler, crateId)
            after?.run()
            return
        }
        claim(player, [id], if (claimAll) Int.MAX_VALUE else amount.coerceAtLeast(1), claimAll, after)
    }

    /** Withdraws the virtual keys of every loaded crate into physical key items, as far as they fit. */
    fun claimAllKeys(player: Player, after: Runnable? = null) {
        claim(player, null, Int.MAX_VALUE, true, after)
    }

    private fun claim(player: Player, only: List<String>?, want: Int, all: Boolean, after: Runnable?) {
        if (!player.isOnline || player.isDead) {
            after?.run()
            return
        }
        val msg = plugin.messageConfig.data
        val free = freeSlots(player)
        if (free == 0) {
            player send msg.keys.noRoomToClaim
            after?.run()
            return
        }
        val owner = KeyUser(player.uniqueId, player.name)
        val lockToken = Any()
        if (transferInFlight.putIfAbsent(owner.id, lockToken) != null) {
            after?.run()
            return
        }
        plugin.scope.launch {
            try {
                withContext(NonCancellable) {
                    val claimed = linkedMapOf<String, List<UUID>>()
                    val held = try {
                        val ids = only ?: VirtualBalanceRepository.of(owner.id).filter { [id, balance] -> balance.keys > 0 && id in plugin.crates }.keys.sorted()
                        var room = free
                        for (id in ids) {
                            if (room <= 0) break
                            val serials = PhysicalKeyRepository.claim(owner, id, minOf(want, room))
                            if (serials.isNotEmpty()) claimed[id] = serials
                            room -= serials.size
                        }
                        true
                    } catch (e: Exception) {
                        plugin.logger.warning("Failed to claim keys for ${player.name}: ${e.message}")
                        false
                    }
                    val placed: Map<String, List<UUID>>? = onPlayer(player) {
                        claimed.mapValues { [id, serials] ->
                            serials.filter { serial ->
                                val stack = plugin.items.buildIssuedKey(id, serial, player)
                                stack != null && player.inventory.addItem(stack).isEmpty()
                            }
                        }
                    }
                    for ([id, serials] in claimed) {
                        val back = serials - placed?.get(id).orEmpty().toSet()
                        if (back.isNotEmpty()) keepAsVirtual(owner.id, id, back)
                    }
                    try { load(owner.id) } catch (_: Throwable) {}
                    onPlayer(player) {
                        var count = 0
                        for ([id, serials] in placed.orEmpty()) {
                            if (serials.isEmpty()) continue
                            count += serials.size
                            val display = plugin.crates[id]?.let { plugin.displayNameOf(id, it) } ?: id
                            player send msg.keys.claimed(plugin.filler, serials.size, display)
                        }
                        if (count == 0) {
                            val single = only?.singleOrNull()
                            val display = single?.let { id -> plugin.crates[id]?.let { plugin.displayNameOf(id, it) } ?: id }
                            player send when {
                                !held -> msg.keys.ledgerFailed
                                claimed.isNotEmpty() -> msg.keys.noRoomToClaim
                                display == null -> msg.keys.noneToClaim
                                all -> msg.keys.noneToClaimCrate(plugin.filler, display)
                                else -> msg.keys.notEnough(plugin.filler, want, display)
                            }
                        }
                        after?.run()
                        Unit
                    }
                }
            } finally {
                transferInFlight.remove(owner.id, lockToken)
            }
        }
    }

    /** Deposits up to [amount] physical keys from [player]'s inventory into virtual keys. */
    fun depositKey(player: Player, crateId: String, amount: Int, after: Runnable? = null) {
        val id = crateId.lowercase()
        if (id !in plugin.crates) {
            player fail plugin.messageConfig.data.commands.unknownCrate(plugin.filler, crateId)
            after?.run()
            return
        }
        deposit(player, [id], amount.coerceAtLeast(1), after)
    }

    /** Deposits every physical crate key in [player]'s inventory into virtual storage. */
    fun depositAllKeys(player: Player, after: Runnable? = null) {
        deposit(player, null, Int.MAX_VALUE, after)
    }

    private fun deposit(player: Player, only: List<String>?, max: Int, after: Runnable?) {
        if (!player.isOnline || player.isDead) {
            after?.run()
            return
        }
        val msg = plugin.messageConfig.data
        val refusal = when {
            !plugin.config.data.virtual.allowKeyDeposit -> msg.keys.depositDisabled
            !mayUsePhysical(player) -> msg.keys.notInCreative
            else -> null
        }
        if (refusal != null) {
            player send refusal
            after?.run()
            return
        }
        val lockToken = Any()
        if (transferInFlight.putIfAbsent(player.uniqueId, lockToken) != null) {
            after?.run()
            return
        }
        val ids = only ?: plugin.crates.keys.sorted()
        val untrackedOnly = ids.any { holdsUntrackedKey(player, it) }
        val taken = ids.associateWith { takePhysicalKeys(player, it, max) }.filterValues { it.isNotEmpty() }
        if (untrackedOnly) player send msg.keys.untracked
        if (taken.isEmpty()) {
            transferInFlight.remove(player.uniqueId, lockToken)
            val single = only?.singleOrNull()
            if (!untrackedOnly) {
                player send if (single == null) msg.keys.noneToDepositAny
                else msg.keys.noneToDeposit(plugin.filler, plugin.displayNameOf(single, plugin.crates.getValue(single)))
            }
            after?.run()
            return
        }
        val user = KeyUser(player.uniqueId, player.name)
        plugin.scope.launch {
            try {
                withContext(NonCancellable) {
                    val deposited = linkedMapOf<String, Int>()
                    var failed = false
                    for ([id, keys] in taken) {
                        try {
                            val result = PhysicalKeyRepository.deposit(keys.serials, id, user, keys.untracked)
                            reportRejected(player, id, result.rejected)
                            deposited[id] = result.spent.size + keys.untracked
                        } catch (e: Exception) {
                            failed = true
                            plugin.logger.warning("Failed to deposit ${player.name}'s $id key(s): ${e.message}")
                            returnKeys(player, id, keys, expectedUsedAt = PhysicalKeyRepository.ACTIVE_ONLY)
                        }
                    }
                    try { load(user.id) } catch (_: Throwable) {}
                    onPlayer(player) {
                        for ([id, count] in deposited) {
                            if (count == 0) continue
                            val display = plugin.crates[id]?.let { plugin.displayNameOf(id, it) } ?: id
                            player send msg.keys.deposited(plugin.filler, count, display)
                        }
                        if (failed) player send msg.keys.ledgerFailed
                        after?.run()
                        Unit
                    }
                }
            } finally {
                transferInFlight.remove(user.id, lockToken)
            }
        }
    }

    private companion object {
        /** The off hand's index in a player inventory. */
        const val OFF_HAND_SLOT = 40

        /** Keys beyond the free slots that are stored or dropped as items in one give; the rest become virtual keys. */
        const val MAX_OVERFLOW_ITEMS = 54

        /** Upper bound on crate items materialized in a single call to prevent region-thread stalls / entity floods. */
        const val MAX_CRATE_GIVE = 2304

        const val SCHEDULE_TIMEOUT_MS = 2_000L
    }
}
