package mc.xalitoria.crates.paper.animation

import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.bukkit.runTaskLater
import com.xalitoria.util.message.send
import com.xalitoria.util.message.toComponent
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.api.ApiSnapshots
import mc.xalitoria.crates.paper.data.db.repository.BlockPos
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRecord
import mc.xalitoria.crates.paper.data.model.AnimationConfig
import mc.xalitoria.crates.paper.data.model.AnimationItem
import mc.xalitoria.crates.paper.data.model.AnimationType
import mc.xalitoria.crates.paper.data.model.ChooseConfig
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.CsgoConfig
import mc.xalitoria.crates.paper.data.model.DiscoverConfig
import mc.xalitoria.crates.paper.data.model.EncloseConfig
import mc.xalitoria.crates.paper.data.model.MatchConfig
import mc.xalitoria.crates.paper.data.model.MenuAnimConfig
import mc.xalitoria.crates.paper.data.model.OpenChestConfig
import mc.xalitoria.crates.paper.data.model.RouletteConfig
import mc.xalitoria.crates.paper.data.model.SlotMachineConfig
import mc.xalitoria.crates.paper.data.model.SoundConfig
import mc.xalitoria.crates.paper.data.model.StageInventoryChange
import mc.xalitoria.crates.paper.external.CratesExpansion
import mc.xalitoria.crates.paper.external.TitleTags
import mc.xalitoria.crates.paper.gui.GuiGuard
import mc.xalitoria.crates.paper.service.NamedReward
import mc.xalitoria.crates.paper.service.PlayerPlaceholders
import mc.xalitoria.crates.paper.service.RewardRoller
import mc.xalitoria.crates.paper.service.RollContext
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.TextDecoration
import net.xalitoria.crates.AnimationContext
import net.xalitoria.crates.CrateAnimationFactory
import net.xalitoria.crates.CrateAnimationSession
import net.xalitoria.crates.CrateInfo
import net.xalitoria.crates.CrateRerollEvent
import net.xalitoria.crates.CrateRewardRollEvent
import net.xalitoria.crates.PlacedCrateInfo
import net.xalitoria.crates.RewardInfo
import org.bukkit.Bukkit
import org.bukkit.EntityEffect
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.block.Lidded
import org.bukkit.entity.Entity
import org.bukkit.entity.Item
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.event.inventory.InventoryCloseEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import org.bukkit.persistence.PersistentDataType
import org.bukkit.plugin.Plugin
import org.bukkit.potion.PotionEffect
import org.bukkit.util.Vector
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Level
import kotlin.random.Random

/** Marker holder identifying an active XaliCrates opening animation inventory. */
class CrateAnimationHolder(val playerId: UUID) : InventoryHolder {
    private lateinit var inv: Inventory
    fun attach(inventory: Inventory) { inv = inventory }
    override fun getInventory(): Inventory = inv
}

/**
 * Folia-safe engine for all built-in animations (`open-chest`, `roulette`, `csgo`, `slot-machine`, `match`, `choose`,
 * `menu`, `enclose`, `discover`, `discover-eula`), post-roll Claim/Reroll GUIs, and custom stage-based animations from
 * `animations/<id>.yml`.
 */
class AnimationManager(private val plugin: XaliCrates) {
    private val sessions = ConcurrentHashMap<UUID, ActiveSession>()
    private val floatingItems = ConcurrentHashMap.newKeySet<UUID>()
    private val openLids = ConcurrentHashMap<BlockPos, AtomicInteger>()

    /** Persistent entity tag stamped on world-dropped animation items so crash orphans are swept on chunk load. */
    val rollItemMarkerKey = NamespacedKey(plugin, "roll_item")

    fun isInAnimation(playerId: UUID): Boolean = sessions.containsKey(playerId)

    fun isAnimationInventory(inventory: Inventory?): Boolean = inventory?.getHolder(false) is CrateAnimationHolder

    fun isFloatingItem(entityId: UUID): Boolean = entityId in floatingItems

    /** True for any active floating animation item OR a crash-orphaned entity carrying [rollItemMarkerKey]. */
    fun isRollItem(entity: Entity): Boolean =
        entity.uniqueId in floatingItems || entity.persistentDataContainer.has(rollItemMarkerKey, PersistentDataType.BYTE)

    /** Removes any [rollItemMarkerKey]-tagged entity in [entities] that is not owned by an active animation session. */
    fun sweepOrphanedRollItems(entities: Array<Entity>): Int {
        var removed = 0
        for (entity in entities) {
            if (entity.uniqueId !in floatingItems && entity.persistentDataContainer.has(rollItemMarkerKey, PersistentDataType.BYTE)) {
                entity.remove()
                removed++
            }
        }
        return removed
    }

    /**
     * Starts an opening animation for [player] and returns `true` when the started session keeps a non-static placed
     * crate block in the world until completion (such as `open-chest` or an extension animation overriding
     * [CrateAnimationSession.keepsPlacedBlockUntilComplete]).
     */
    fun start(
        player: Player,
        crateId: String,
        crate: CrateConfig,
        placed: PlacedCrateRecord?,
        openLoc: Location,
        virtual: Boolean,
        rollContext: RollContext = RollContext.DEFAULT,
        animationId: String = crate.opening.animation,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ): Boolean {
        val animId = animationId.lowercase()
        val custom = plugin.animationConfigs[animId]
        val defaults = plugin.config.data.animations
        val session: ActiveSession = if (custom != null) {
            when (custom.type) {
                AnimationType.STAGES -> CustomStageSession(plugin, player, crateId, crate, openLoc, custom, rollContext, onComplete)
                AnimationType.OPEN_CHEST -> OpenChestSession(plugin, player, crateId, crate, placed, openLoc, floatingItems, openLids, rollItemMarkerKey, rollContext, custom.openChest ?: defaults.openChest, onComplete)
                AnimationType.ROULETTE -> RouletteSession(plugin, player, crateId, crate, openLoc, rollContext, custom.roulette ?: defaults.roulette, custom.inventoryTitle, onComplete)
                AnimationType.CSGO -> CsgoSession(plugin, player, crateId, crate, openLoc, rollContext, custom.csgo ?: defaults.csgo, custom.inventoryTitle, onComplete)
                AnimationType.SLOT_MACHINE -> SlotMachineSession(plugin, player, crateId, crate, openLoc, rollContext, custom.slotMachine ?: defaults.slotMachine, custom.inventoryTitle, onComplete)
                AnimationType.MATCH -> MatchSession(plugin, player, crateId, crate, openLoc, rollContext, custom.match ?: defaults.match, custom.inventoryTitle, onComplete)
                AnimationType.CHOOSE -> ChooseSession(plugin, player, crateId, crate, openLoc, rollContext, custom.choose ?: defaults.choose, custom.inventoryTitle, onComplete)
                AnimationType.MENU -> MenuSession(plugin, player, crateId, crate, openLoc, rollContext, custom.menu ?: defaults.menu, custom.inventoryTitle, onComplete)
                AnimationType.ENCLOSE -> EncloseSession(plugin, player, crateId, crate, openLoc, rollContext, custom.enclose ?: defaults.enclose, custom.inventoryTitle, onComplete)
                AnimationType.DISCOVER -> DiscoverSession(plugin, player, crateId, crate, openLoc, eulaFriendly = false, rollContext, custom.discover ?: defaults.discover, custom.inventoryTitle, onComplete)
                AnimationType.DISCOVER_EULA -> DiscoverSession(plugin, player, crateId, crate, openLoc, eulaFriendly = true, rollContext, custom.discover ?: defaults.discover, custom.inventoryTitle, onComplete)
                AnimationType.EXTENSION -> {
                    val extId = custom.extension?.trim().orEmpty()
                    val factory = extId.takeIf { it.isNotEmpty() }?.let { plugin.extensionRegistry.animation(it) }
                    if (factory != null) {
                        val mergedSettings = LinkedHashMap(custom.settings).apply { putAll(crate.opening.animationSettings) }
                        ExtensionAnimationSession(
                            plugin, player, crateId, crate, placed, openLoc, virtual, animId, mergedSettings,
                            custom.inventoryTitle, factory, floatingItems, rollItemMarkerKey, rollContext, onComplete,
                        )
                    } else {
                        plugin.logger.warning("Extension animation '$extId' (referenced by animations/$animId.yml) is not registered; falling back to csgo.")
                        CsgoSession(plugin, player, crateId, crate, openLoc, rollContext, defaults.csgo, custom.inventoryTitle, onComplete)
                    }
                }
            }
        } else {
            val directFactory = plugin.extensionRegistry.animation(animId)
            if (directFactory != null) {
                ExtensionAnimationSession(
                    plugin, player, crateId, crate, placed, openLoc, virtual, animId, crate.opening.animationSettings,
                    null, directFactory, floatingItems, rollItemMarkerKey, rollContext, onComplete,
                )
            } else {
                when (animId) {
                    "open-chest" -> OpenChestSession(plugin, player, crateId, crate, placed, openLoc, floatingItems, openLids, rollItemMarkerKey, rollContext, defaults.openChest, onComplete)
                    "roulette" -> RouletteSession(plugin, player, crateId, crate, openLoc, rollContext, defaults.roulette, null, onComplete)
                    "csgo" -> CsgoSession(plugin, player, crateId, crate, openLoc, rollContext, defaults.csgo, null, onComplete)
                    "slot-machine" -> SlotMachineSession(plugin, player, crateId, crate, openLoc, rollContext, defaults.slotMachine, null, onComplete)
                    "match" -> MatchSession(plugin, player, crateId, crate, openLoc, rollContext, defaults.match, null, onComplete)
                    "choose" -> ChooseSession(plugin, player, crateId, crate, openLoc, rollContext, defaults.choose, null, onComplete)
                    "menu" -> MenuSession(plugin, player, crateId, crate, openLoc, rollContext, defaults.menu, null, onComplete)
                    "enclose" -> EncloseSession(plugin, player, crateId, crate, openLoc, rollContext, defaults.enclose, null, onComplete)
                    "discover" -> DiscoverSession(plugin, player, crateId, crate, openLoc, eulaFriendly = false, rollContext, defaults.discover, null, onComplete)
                    "discover-eula" -> DiscoverSession(plugin, player, crateId, crate, openLoc, eulaFriendly = true, rollContext, defaults.discover, null, onComplete)
                    else -> CsgoSession(plugin, player, crateId, crate, openLoc, rollContext, defaults.csgo, null, onComplete)
                }
            }
        }
        val keepsBlock = session.keepsPlacedBlockUntilComplete
        sessions[player.uniqueId] = session
        session.onCleanup = { sessions.remove(player.uniqueId, session) }
        session.start()
        return keepsBlock
    }

    /**
     * Opens the post-roll Claim / Reroll confirmation GUI holding [initialRewards].
     * Disconnect, death, reload, or server shutdown safely delivers (or persists) the currently held rewards.
     */
    fun startReroll(
        player: Player,
        crateId: String,
        crate: CrateConfig,
        placed: PlacedCrateRecord?,
        openLoc: Location,
        virtual: Boolean,
        rollContext: RollContext,
        initialRewards: List<NamedReward>,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) {
        val session = RerollSession(plugin, player, crateId, crate, placed, openLoc, virtual, rollContext, initialRewards, onComplete)
        sessions[player.uniqueId] = session
        session.onCleanup = { sessions.remove(player.uniqueId, session) }
        session.start()
    }

    fun handleClick(event: InventoryClickEvent) {
        val holder = event.inventory.getHolder(false) as? CrateAnimationHolder ?: return
        event.isCancelled = true
        val player = event.whoClicked as? Player ?: return
        if (!player.isOnline || player.isDead) return
        if (player.uniqueId != holder.playerId) return
        if (event.clickedInventory !== event.view.topInventory) return
        if (!GuiGuard.isHandledClick(event.click)) return
        val slot = event.slot
        val activeSession = sessions[holder.playerId] ?: return
        if (!activeSession.ownsInventory(event.inventory)) return
        val expectedRevision = activeSession.revision
        // Defer click handling out of InventoryClickEvent so stage close/open or reward delivery never runs mid-click (B1).
        player.runTask(plugin) {
            if (!player.isOnline || player.isDead || player.openInventory.topInventory.getHolder(false) !== holder) return@runTask
            val session = sessions[holder.playerId] ?: return@runTask
            if (!session.ownsInventory(event.inventory) || session.revision != expectedRevision) return@runTask
            session.onClick(slot)
        }
    }

    fun handleClose(event: InventoryCloseEvent) {
        val holder = event.inventory.getHolder(false) as? CrateAnimationHolder ?: return
        val viewer = event.player as? Player ?: return
        val defer = event.reason == InventoryCloseEvent.Reason.DISCONNECT ||
            event.reason == InventoryCloseEvent.Reason.DEATH ||
            event.reason == InventoryCloseEvent.Reason.UNLOADED ||
            event.reason == InventoryCloseEvent.Reason.CANT_USE ||
            !viewer.isOnline ||
            !viewer.isConnected ||
            viewer.isDead
        if (plugin.config.data.debug) {
            plugin.logger.info("[Debug] Animation close for ${viewer.name}: reason=${event.reason} online=${viewer.isOnline} connected=${viewer.isConnected} dead=${viewer.isDead} defer=$defer")
        }
        val session = sessions[holder.playerId] ?: return
        if (!session.ownsInventory(event.inventory)) return
        session.onClose(viewer, defer)
    }

    fun handleQuit(player: Player) {
        if (plugin.config.data.debug) {
            plugin.logger.info("[Debug] Animation quit for ${player.name}: hasSession=${sessions.containsKey(player.uniqueId)}")
        }
        sessions.remove(player.uniqueId)?.finishImmediately(closeInv = false, deferDelivery = true)
    }

    fun handleDeath(player: Player) {
        sessions.remove(player.uniqueId)?.finishImmediately(closeInv = false, deferDelivery = true)
    }

    /** Finalizes in-flight animations cleanly before `/xcrates reload` swaps crate catalogs. */
    fun finishAllOnReload() {
        for ([playerId, session] in sessions.entries.toList()) {
            if (!sessions.remove(playerId, session)) continue
            runCatching {
                val player = Bukkit.getPlayer(playerId)
                if (player != null && player.isOnline) {
                    player.runTask(plugin) {
                        runCatching { session.finishImmediately(closeInv = true, deferDelivery = player.isDead) }
                    }
                } else {
                    session.finishImmediately(closeInv = false, deferDelivery = true)
                }
            }
        }
    }

    fun shutdown() {
        for (session in sessions.values.toList()) {
            runCatching { session.finishImmediately(closeInv = false, deferDelivery = true) }
        }
        sessions.clear()
        for (itemId in floatingItems.toList()) {
            floatingItems.remove(itemId)
            runCatching {
                Bukkit.getEntity(itemId)?.let { entity ->
                    if (plugin.isEnabled) entity.runTask(plugin) { entity.remove() }
                }
            }
        }
    }

    /** Base lifecycle state for one in-flight crate opening animation session. */
    internal abstract class ActiveSession(
        protected val plugin: XaliCrates,
        protected val player: Player,
        protected val crateId: String,
        protected val crate: CrateConfig,
        protected val openLoc: Location,
        protected val rollContext: RollContext,
        private val onComplete: (List<NamedReward>, Boolean) -> Unit,
        private val defaultTitleOverride: String? = null,
    ) {
        var onCleanup: () -> Unit = {}
        private val finishedFlag = AtomicBoolean(false)
        private val awardedFlag = AtomicBoolean(false)
        protected val finished: Boolean get() = finishedFlag.get()
        protected fun markFinished(): Boolean = finishedFlag.compareAndSet(false, true)
        @Volatile var revision = 0
            protected set
        protected var inventory: Inventory? = null
        protected var creationTitle: Component = Component.empty()
        protected var shownTitle: Component = Component.empty()
        protected val won = mutableListOf<NamedReward>()
        private val rewardStackCache = HashMap<String, ItemStack>()
        private val fillerStackCache = HashMap<Pair<String, String>, ItemStack>()

        open val keepsPlacedBlockUntilComplete: Boolean = false
        abstract fun start()
        open fun onClick(slot: Int) {}

        open fun onClose(viewer: Player, deferDelivery: Boolean = false) {
            if (finished) {
                onCleanup()
                return
            }
            if (deferDelivery || viewer.isDead || !viewer.isOnline) {
                finishImmediately(closeInv = false, deferDelivery = true)
            } else if (crate.opening.allowSkip) {
                finishImmediately(closeInv = false, deferDelivery = false)
            } else {
                val inv = inventory ?: return
                viewer.runTaskLater(plugin, 1L) {
                    if (!finished && viewer.isOnline && !viewer.isDead) {
                        if (viewer.openInventory(inv) == null) {
                            finishImmediately(closeInv = false)
                        } else if (shownTitle != creationTitle) {
                            InventoryTitles.updateTitle(viewer, inv, shownTitle)
                        }
                    } else if (!finished) {
                        finishImmediately(closeInv = false, deferDelivery = true)
                    }
                }
            }
        }

        internal fun ownsInventory(inv: Inventory): Boolean = inventory === inv

        protected fun openInventoryChecked(inv: Inventory): Boolean {
            if (!player.isOnline || player.isDead || player.openInventory(inv) == null) {
                finishImmediately(closeInv = false)
                return false
            }
            return true
        }

        open fun finishImmediately(closeInv: Boolean, deferDelivery: Boolean = false) {
            if (!markFinished()) return
            if (won.isEmpty()) {
                RewardRoller.roll(crate, context = rollContext)?.let { won.add(it) }
            }
            deliverOnce(deferDelivery)
            if (closeInv && player.isOnline && inventory != null && player.openInventory.topInventory == inventory) {
                player.closeInventory()
            }
            onCleanup()
        }

        protected fun resolveTitle(template: String, stageNumber: Int? = null, totalStages: Int? = null): Component {
            val formatted = InventoryTitles.formatTitle(
                template = template,
                crateId = crateId,
                crateDisplay = plugin.displayNameOf(crateId, crate),
                playerName = player.name,
                stageNumber = stageNumber,
                totalStages = totalStages,
            )
            val withPlaceholders = PlayerPlaceholders.applyWithPapi(
                player,
                formatted,
                if (plugin.hasPlaceholders) CratesExpansion::parse else null,
            )
            val withGlyphs = TitleTags.expand(withPlaceholders)
            return withGlyphs.toComponent()
        }

        protected fun createInventory(size: Int, customTitle: String? = null, customComponentTitle: Component? = null): Inventory {
            val holder = CrateAnimationHolder(player.uniqueId)
            val title = customComponentTitle ?: resolveTitle(customTitle ?: defaultTitleOverride ?: crate.opening.inventoryTitle)
            creationTitle = title
            shownTitle = title
            val inv = Bukkit.createInventory(holder, size.coerceIn(9, 54), title)
            holder.attach(inv)
            inventory = inv
            return inv
        }

        /** Updates the open animation inventory's title in place without closing the screen or resetting the cursor. */
        protected fun updateInventoryTitle(title: Component) {
            if (title == shownTitle) return
            val inv = inventory ?: return
            if (InventoryTitles.updateTitle(player, inv, title)) {
                shownTitle = title
            }
        }

        protected fun rewardStack(reward: NamedReward): ItemStack =
            rewardStackCache.getOrPut(reward.id) {
                GuiGuard.mark(plugin.items.buildRewardPreviewItem(crateId, reward.id, player) ?: ItemStack(Material.DIAMOND))
            }

        protected fun fillerStack(materialName: String, name: String = " "): ItemStack =
            fillerStackCache.getOrPut(materialName to name) {
                val resolvedMaterial = PlayerPlaceholders.apply(player, materialName)
                val resolvedName = PlayerPlaceholders.apply(player, name)
                val mat = Material.matchMaterial(resolvedMaterial.substringBefore(';')) ?: Material.GRAY_STAINED_GLASS_PANE
                val stack = ItemStack(if (mat.isItem) mat else Material.GRAY_STAINED_GLASS_PANE)
                stack.editMeta { it.customName(resolvedName.toComponent().decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)) }
                GuiGuard.mark(stack)
            }

        protected fun buildAnimItem(item: AnimationItem, slot: Int = 0): ItemStack {
            val spec = CrateItem(
                material = item.material,
                amount = if (item.amountFromSlot) (slot + 1).coerceIn(1, 64) else 1,
                name = item.name,
                lore = item.lore,
                glow = item.glow,
                customModelData = item.customModelData,
                itemModel = item.itemModel,
            )
            return GuiGuard.mark(plugin.items.build(spec, player = player))
        }

        protected open val includeGuaranteedOnDeliver: Boolean = true

        protected fun deliverOnce(deferDelivery: Boolean = false) {
            if (!awardedFlag.compareAndSet(false, true)) return
            val total = if (includeGuaranteedOnDeliver) won + RewardRoller.guaranteed(crate, rollContext) else won.toList()
            onComplete(total, deferDelivery)
        }

        protected fun scheduleAutoClose(delayTicks: Long) {
            if (!crate.opening.autoClose) {
                onCleanup()
                return
            }
            player.runTaskLater(plugin, delayTicks.coerceAtLeast(1L)) {
                if (player.isOnline && inventory != null && player.openInventory.topInventory == inventory) {
                    player.closeInventory()
                }
                onCleanup()
            }
        }
    }

    /** Block chest lid opens, reward floats above it with pickup disabled, then closes and awards. */
    private class OpenChestSession(
        plugin: XaliCrates,
        player: Player,
        crateId: String,
        crate: CrateConfig,
        private val placed: PlacedCrateRecord?,
        openLoc: Location,
        private val floatingItems: MutableSet<UUID>,
        private val openLids: ConcurrentHashMap<BlockPos, AtomicInteger>,
        private val rollItemMarkerKey: NamespacedKey,
        rollContext: RollContext,
        private val cfg: OpenChestConfig,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) : ActiveSession(plugin, player, crateId, crate, openLoc, rollContext, onComplete) {
        private var itemId: UUID? = null
        private var lidPos: BlockPos? = null
        override val keepsPlacedBlockUntilComplete: Boolean = true

        override fun start() {
            val picked = RewardRoller.roll(crate, context = rollContext) ?: run { finishImmediately(false); return }
            won.add(picked)
            val duration = cfg.openDurationTicks.coerceAtLeast(10).toLong()
            val earlyHoloText = if (cfg.earlyRewardHologram && placed != null && crate.hologram.rewardLine.isNotBlank()) {
                plugin.effects.fillPlaceholders(player, crateId, crate, won, crate.hologram.rewardLine)
            } else {
                null
            }

            openLoc.runTask(plugin) {
                if (finished) return@runTask
                val state = openLoc.block.state
                if (state is Lidded) {
                    val pos = openLoc.world?.let { BlockPos(it.name, openLoc.blockX, openLoc.blockY, openLoc.blockZ) }
                    if (pos != null) {
                        lidPos = pos
                        openLids.computeIfAbsent(pos) { AtomicInteger(0) }.incrementAndGet()
                    }
                    state.open()
                }
                val spawnLoc = if (placed != null) {
                    openLoc.clone().add(0.5, 1.05, 0.5)
                } else {
                    openLoc.clone().add(0.0, 1.05, 0.0)
                }
                val stack = rewardStack(picked)
                val drop: Item = openLoc.world.dropItem(spawnLoc, stack)
                drop.pickupDelay = Int.MAX_VALUE
                drop.setCanPlayerPickup(false)
                drop.setCanMobPickup(false)
                drop.setWillAge(false)
                drop.isPersistent = false
                drop.isInvulnerable = true
                drop.velocity = Vector(0.0, 0.08, 0.0)
                drop.customName(PlayerPlaceholders.apply(player, picked.config.displayItem.name ?: picked.id).toComponent())
                drop.isCustomNameVisible = true
                drop.persistentDataContainer.set(rollItemMarkerKey, PersistentDataType.BYTE, 1)
                itemId = drop.uniqueId
                floatingItems.add(drop.uniqueId)

                if (earlyHoloText != null && placed != null) {
                    plugin.placed.showRewardHologram(placed, crate, earlyHoloText)
                }

                openLoc.runTaskLater(plugin, duration) {
                    releaseLid()
                    itemId?.let { id ->
                        floatingItems.remove(id)
                        Bukkit.getEntity(id)?.remove()
                    }
                    val finishAction = { defer: Boolean ->
                        if (markFinished()) {
                            deliverOnce(defer)
                            onCleanup()
                        }
                    }
                    val scheduled = runCatching {
                        player.scheduler.run(plugin, { finishAction(!player.isOnline || player.isDead) }, { finishAction(true) })
                    }.getOrNull()
                    if (scheduled == null) finishAction(true)
                }
            }
        }

        private fun releaseLid() {
            val pos = lidPos ?: return
            lidPos = null
            val remaining = openLids[pos]?.decrementAndGet() ?: 0
            if (remaining <= 0) {
                openLids.remove(pos)
                val currentState = openLoc.block.state
                if (currentState is Lidded) currentState.close()
            }
        }

        override fun finishImmediately(closeInv: Boolean, deferDelivery: Boolean) {
            if (lidPos != null && plugin.isEnabled) {
                runCatching { openLoc.runTask(plugin) { releaseLid() } }
            }
            itemId?.let { id ->
                floatingItems.remove(id)
                if (plugin.isEnabled) {
                    Bukkit.getEntity(id)?.let { entity -> runCatching { entity.runTask(plugin) { entity.remove() } } }
                }
            }
            super.finishImmediately(closeInv, deferDelivery)
        }
    }

    /** Cycling border panes with a spinning reward in the center slot that decelerates to the winning reward. */
    private class RouletteSession(
        plugin: XaliCrates,
        player: Player,
        crateId: String,
        crate: CrateConfig,
        openLoc: Location,
        rollContext: RollContext,
        private val cfg: RouletteConfig,
        titleOverride: String?,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) : ActiveSession(plugin, player, crateId, crate, openLoc, rollContext, onComplete, titleOverride) {
        private var currentDelay = cfg.tileUpdateTicks.coerceAtLeast(1)
        private var stepsAtSpeed = 0
        private var currentShown: NamedReward? = null

        override fun start() {
            val inv = createInventory(27)
            if (!openInventoryChecked(inv)) return
            step()
        }

        private fun step() {
            if (finished || !player.isOnline) return
            val inv = inventory ?: return
            val fillers = cfg.fillerBlocks.ifEmpty { listOf("gray_stained_glass_pane") }
            for (slot in 0 until 27) {
                if (slot != 13) inv.setItem(slot, fillerStack(fillers.random()))
            }
            val next = RewardRoller.roll(crate, context = rollContext)
            if (next != null) {
                currentShown = next
                inv.setItem(13, rewardStack(next))
            }
            plugin.effects.playSound(player, player.location, cfg.tickSound)

            stepsAtSpeed++
            if (stepsAtSpeed >= cfg.stepsPerSpeed.coerceAtLeast(1)) {
                stepsAtSpeed = 0
                currentDelay++
            }
            if (currentDelay >= cfg.finalTickLength.coerceAtLeast(2)) {
                if (!markFinished()) return
                currentShown?.let { won.add(it) }
                deliverOnce()
                scheduleAutoClose(40L)
            } else {
                player.runTaskLater(plugin, currentDelay.toLong()) { step() }
            }
        }
    }

    /** CS:GO horizontal scrolling reel across row 2 with top & bottom indicator markers. */
    private class CsgoSession(
        plugin: XaliCrates,
        player: Player,
        crateId: String,
        crate: CrateConfig,
        openLoc: Location,
        rollContext: RollContext,
        private val cfg: CsgoConfig,
        titleOverride: String?,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) : ActiveSession(plugin, player, crateId, crate, openLoc, rollContext, onComplete, titleOverride) {
        private val reel = ArrayDeque<NamedReward>()
        private var currentDelay = cfg.tileUpdateTicks.coerceAtLeast(1)
        private var stepsAtSpeed = 0

        override fun start() {
            val inv = createInventory(27)
            val indicator = fillerStack(cfg.indicatorMaterial, "&e▼ Winner ▼")
            inv.setItem(4, indicator)
            inv.setItem(22, fillerStack(cfg.indicatorMaterial, "&e▲ Winner ▲"))
            repeat(9) { RewardRoller.roll(crate, context = rollContext)?.let { reel.addLast(it) } }
            reel.forEachIndexed { idx, reward -> inv.setItem(9 + idx, rewardStack(reward)) }
            if (!openInventoryChecked(inv)) return
            step()
        }

        private fun step() {
            if (finished || !player.isOnline) return
            val inv = inventory ?: return
            val fillers = cfg.fillerBlocks.ifEmpty { listOf("gray_stained_glass_pane") }
            for (slot in 0 until 27) {
                if (slot in 9..17 || slot == 4 || slot == 22) continue
                inv.setItem(slot, fillerStack(fillers.random()))
            }
            if (reel.isNotEmpty()) {
                reel.removeFirst()
                val next = RewardRoller.roll(crate, context = rollContext)
                if (next != null) reel.addLast(next)
                for (i in 0 until 8) {
                    inv.setItem(9 + i, inv.getItem(10 + i))
                }
                inv.setItem(17, next?.let(::rewardStack))
            }
            plugin.effects.playSound(player, player.location, cfg.tickSound)

            stepsAtSpeed++
            if (stepsAtSpeed >= cfg.stepsPerSpeed.coerceAtLeast(1)) {
                stepsAtSpeed = 0
                currentDelay++
            }
            if (currentDelay >= cfg.finalTickLength.coerceAtLeast(2)) {
                if (!markFinished()) return
                reel.getOrNull(4)?.let { won.add(it) }
                deliverOnce()
                scheduleAutoClose(cfg.closeDelayTicks.toLong().coerceAtLeast(20L))
            } else {
                player.runTaskLater(plugin, currentDelay.toLong()) { step() }
            }
        }
    }

    /** Instant chest menu revealing 1..N rolled rewards at once. */
    private class MenuSession(
        plugin: XaliCrates,
        player: Player,
        crateId: String,
        crate: CrateConfig,
        openLoc: Location,
        rollContext: RollContext,
        private val cfg: MenuAnimConfig,
        titleOverride: String?,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) : ActiveSession(plugin, player, crateId, crate, openLoc, rollContext, onComplete, titleOverride) {
        override fun start() {
            val rows = cfg.rows.coerceIn(1, 6)
            val inv = createInventory(rows * 9)
            val min = cfg.minRewards.coerceAtLeast(1)
            val max = cfg.maxRewards.coerceAtLeast(min)
            val count = if (min == max) min else Random.nextInt(min, max + 1)
            val slots = (0 until inv.size).shuffled().take(count)
            for (slot in slots) {
                val r = RewardRoller.roll(crate, won, context = rollContext) ?: continue
                won.add(r)
                inv.setItem(slot, rewardStack(r))
            }
            val opened = openInventoryChecked(inv)
            if (!markFinished()) return
            deliverOnce()
            if (opened) scheduleAutoClose(60L) else onCleanup()
        }
    }

    /** Outer slots progressively enclose inward until only the final reward slot(s) remain. */
    private class EncloseSession(
        plugin: XaliCrates,
        player: Player,
        crateId: String,
        crate: CrateConfig,
        openLoc: Location,
        rollContext: RollContext,
        private val cfg: EncloseConfig,
        titleOverride: String?,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) : ActiveSession(plugin, player, crateId, crate, openLoc, rollContext, onComplete, titleOverride) {
        private val openSlots = mutableListOf<Int>()
        private val slotRewards = HashMap<Int, NamedReward>()

        override fun start() {
            val rows = cfg.rows.coerceIn(1, 6)
            val inv = createInventory(rows * 9)
            for (slot in 0 until inv.size) {
                val r = RewardRoller.roll(crate, context = rollContext) ?: continue
                slotRewards[slot] = r
                inv.setItem(slot, rewardStack(r))
                openSlots.add(slot)
            }
            openSlots.shuffle()
            if (!openInventoryChecked(inv)) return
            step()
        }

        private fun step() {
            if (finished || !player.isOnline) return
            val inv = inventory ?: return
            val keep = cfg.rewardAmount.coerceIn(1, inv.size)
            if (openSlots.size <= keep) {
                if (!markFinished()) return
                for (slot in openSlots) slotRewards[slot]?.let { won.add(it) }
                deliverOnce()
                scheduleAutoClose(40L)
                return
            }
            val removeSlot = openSlots.removeAt(0)
            inv.setItem(removeSlot, fillerStack(cfg.fillMaterial))
            plugin.effects.playSound(player, player.location, cfg.tickSound)
            player.runTaskLater(plugin, cfg.updateTicks.coerceAtLeast(1).toLong()) { step() }
        }

        override fun finishImmediately(closeInv: Boolean, deferDelivery: Boolean) {
            if (!finished && won.isEmpty() && openSlots.isNotEmpty()) {
                val keep = cfg.rewardAmount.coerceIn(1, openSlots.size)
                for (slot in openSlots.take(keep)) slotRewards[slot]?.let { won.add(it) }
            }
            super.finishImmediately(closeInv, deferDelivery)
        }
    }

    /** Interactive pick-your-chests animation (`discover` and `discover-eula`). */
    private class DiscoverSession(
        plugin: XaliCrates,
        player: Player,
        crateId: String,
        crate: CrateConfig,
        openLoc: Location,
        private val eulaFriendly: Boolean,
        rollContext: RollContext,
        private val cfg: DiscoverConfig,
        titleOverride: String?,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) : ActiveSession(plugin, player, crateId, crate, openLoc, rollContext, onComplete, titleOverride) {
        private val rows = cfg.rows.coerceIn(1, 6)
        private val targetPicks = run {
            val maxSlots = rows * 9
            val min = cfg.minRewards.coerceIn(1, maxSlots)
            val max = cfg.maxRewards.coerceIn(min, maxSlots)
            if (min == max) min else Random.nextInt(min, max + 1)
        }
        private val pickedSlots = LinkedHashMap<Int, NamedReward>()
        private val revealedSlots = HashSet<Int>()
        private var revealPhase = false

        override fun start() {
            if (RewardRoller.rollable(crate).isEmpty()) {
                finishImmediately(closeInv = false)
                return
            }
            val inv = createInventory(rows * 9)
            drawCovers(inv)
            openInventoryChecked(inv)
        }

        private fun drawCovers(inv: Inventory) {
            val remaining = (targetPicks - pickedSlots.size).coerceAtLeast(0)
            for (slot in 0 until inv.size) {
                if (slot in pickedSlots) continue
                val stack = plugin.items.build(
                    CrateItem(
                        material = cfg.coverMaterial,
                        amount = if (cfg.showSlotCount) (slot + 1).coerceIn(1, 64) else 1,
                        name = cfg.coverName.replace("%number%", (slot + 1).toString()),
                        lore = [cfg.coverLore.replace("%remaining%", remaining.toString())],
                    ),
                    player = player,
                )
                inv.setItem(slot, GuiGuard.mark(stack))
            }
        }

        override fun onClick(slot: Int) {
            if (finished) return
            val inv = inventory ?: return
            if (slot !in 0 until inv.size) return
            if (!revealPhase) {
                if (slot in pickedSlots) return
                val reward = RewardRoller.roll(crate, pickedSlots.values.toList(), context = rollContext) ?: return
                pickedSlots[slot] = reward
                plugin.effects.playSound(player, player.location, cfg.clickSound)
                if (pickedSlots.size < targetPicks) {
                    inv.setItem(slot, fillerStack(cfg.pickedMaterial, cfg.pickedName))
                    drawCovers(inv)
                } else {
                    revealPhase = true
                    revision++
                    if (eulaFriendly) {
                        for (s in 0 until inv.size) {
                            if (s !in pickedSlots) inv.setItem(s, null)
                        }
                    }
                    for (s in pickedSlots.keys) {
                        inv.setItem(s, fillerStack(cfg.pickedMaterial, cfg.unlockName))
                    }
                }
            } else {
                val reward = pickedSlots[slot] ?: return
                if (!revealedSlots.add(slot)) return
                inv.setItem(slot, rewardStack(reward))
                plugin.effects.playSound(player, player.location, cfg.uncoverSound)
                if (revealedSlots.size >= pickedSlots.size) {
                    if (!markFinished()) return
                    won.addAll(pickedSlots.values)
                    deliverOnce()
                    scheduleAutoClose(60L)
                }
            }
        }

        override fun finishImmediately(closeInv: Boolean, deferDelivery: Boolean) {
            if (!finished) {
                if (pickedSlots.isNotEmpty()) won.addAll(pickedSlots.values)
                val remaining = (targetPicks - pickedSlots.size).coerceAtLeast(0)
                repeat(remaining) { RewardRoller.roll(crate, won, context = rollContext)?.let { won.add(it) } }
            }
            super.finishImmediately(closeInv, deferDelivery)
        }
    }

    /** Executes a custom stage-based YAML animation from `animations/<id>.yml`. */
    private class CustomStageSession(
        plugin: XaliCrates,
        player: Player,
        crateId: String,
        crate: CrateConfig,
        openLoc: Location,
        private val anim: AnimationConfig,
        rollContext: RollContext,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) : ActiveSession(plugin, player, crateId, crate, openLoc, rollContext, onComplete) {
        private var stageIndex = 0 // 0-based into anim.stages
        private var stageToken = 0
        private var stageSelectTarget = anim.minSelect.coerceAtLeast(1)
        private val parsedGrids = HashMap<Int, List<List<String>>>()
        private val fillerValues = anim.fillers.values.toList()
        private var currentGrid: List<List<String>> = emptyList()
        private val persistentRewards = HashMap<String, NamedReward>()
        private val shownAtSlot = HashMap<Int, NamedReward>()
        private val selectedSlots = LinkedHashMap<Int, NamedReward>()
        private val revealedSelected = HashSet<Int>()
        private val revealedRewardSlots = HashSet<Int>()
        private val revealedPool = mutableListOf<NamedReward>()
        private var srCursor = 0
        private var temporarilyClosed = false

        override fun start() {
            if (anim.stages.isEmpty()) {
                finishImmediately(false)
                return
            }
            val first = anim.stages[0]
            val firstTarget = if (first.repeatStage > 0) anim.stages.getOrNull(first.repeatStage - 1) else null
            val initialTitle = resolveStageTitle(
                stageTitle = firstTarget?.inventoryTitle ?: first.inventoryTitle,
                repeatTitleOverride = if (firstTarget != null) first.inventoryTitle else null,
                displayStageIndex = 0,
            )
            val inv = createInventory(anim.inventorySize, customComponentTitle = initialTitle)
            if (!openInventoryChecked(inv)) return
            runStage(0, isRepeat = false)
        }

        override fun onClose(viewer: Player, deferDelivery: Boolean) {
            if (temporarilyClosed && !deferDelivery) return
            super.onClose(viewer, deferDelivery)
        }

        private fun resolveStageTitle(
            stageTitle: String?,
            repeatTitleOverride: String?,
            displayStageIndex: Int,
        ): Component {
            val template = InventoryTitles.resolveTemplate(
                stageTitle = stageTitle,
                repeatTitleOverride = repeatTitleOverride,
                animationTitle = anim.inventoryTitle,
                crateTitle = crate.opening.inventoryTitle,
            )
            return resolveTitle(
                template = template,
                stageNumber = displayStageIndex + 1,
                totalStages = anim.stages.size,
            )
        }

        private fun runStage(index: Int, isRepeat: Boolean, repeatTitleOverride: String? = null) {
            if (finished || !player.isOnline || player.isDead) return
            val stage = anim.stages.getOrNull(index) ?: run { finishStageAnimation(); return }
            if (isRepeat && stage.repeatStage > 0) return
            val token = if (!isRepeat) {
                stageIndex = index
                revision++
                ++stageToken
            } else {
                stageToken
            }

            for (resetSym in stage.resetRewards) persistentRewards.remove(resetSym)
            if (stage.grid.isNotEmpty()) {
                val parsed = parsedGrids.getOrPut(index) { stage.grid.map { row -> row.split(',').map { it.trim() } } }
                renderGrid(parsed)
            }

            when (stage.inventoryChange) {
                StageInventoryChange.CLOSE -> {
                    temporarilyClosed = true
                    try {
                        player.closeInventory()
                    } finally {
                        temporarilyClosed = false
                    }
                }
                StageInventoryChange.OPEN -> {
                    temporarilyClosed = false
                    inventory?.let {
                        if (player.openInventory(it) == null) {
                            finishImmediately(closeInv = false)
                            return
                        }
                        shownTitle = creationTitle
                    }
                }
                StageInventoryChange.NONE -> {}
            }

            val isRepeatWrapper = stage.repeatStage > 0 && stage.repeatTimes > 0
            if (!isRepeatWrapper && stage.inventoryChange != StageInventoryChange.CLOSE) {
                val targetTitle = resolveStageTitle(
                    stageTitle = stage.inventoryTitle,
                    repeatTitleOverride = repeatTitleOverride,
                    displayStageIndex = stageIndex,
                )
                updateInventoryTitle(targetTitle)
            }

            if (stage.totemEffect) player.playEffect(EntityEffect.PROTECTED_FROM_DEATH)
            for (pot in stage.potionEffects) {
                val type = io.papermc.paper.registry.RegistryAccess.registryAccess()
                    .getRegistry(io.papermc.paper.registry.RegistryKey.MOB_EFFECT)
                    .get(NamespacedKey.minecraft(pot.effect.lowercase())) ?: continue
                player.addPotionEffect(PotionEffect(type, pot.duration, pot.amplifier))
            }

            val sound = stage.sound ?: anim.sounds.stage
            if (sound != null) plugin.effects.playSound(player, player.location, sound)

            val stay = if (stage.stayTicks == 0) anim.defaultFrameTicks else stage.stayTicks
            if (isRepeatWrapper) {
                val target = (stage.repeatStage - 1).coerceIn(0, anim.stages.lastIndex)
                val stepDelay = stay.coerceAtLeast(1)
                runStage(target, isRepeat = true, repeatTitleOverride = stage.inventoryTitle)
                for (i in 1 until stage.repeatTimes) {
                    player.runTaskLater(plugin, (stepDelay * i).toLong()) {
                        if (!finished && stageToken == token) {
                            runStage(target, isRepeat = true, repeatTitleOverride = stage.inventoryTitle)
                        }
                    }
                }
                if (!isRepeat) {
                    val nextDelay = (stepDelay * stage.repeatTimes).toLong().coerceAtLeast(1L)
                    scheduleNextOrEnd(index, nextDelay, token)
                }
                return
            }

            if (!isRepeat) {
                if (stay < 0) return // wait for player interaction (select/reveal/next-stage)
                scheduleNextOrEnd(index, stay.toLong().coerceAtLeast(1L), token)
            }
        }

        private fun scheduleNextOrEnd(currentIndex: Int, delayTicks: Long, expectedToken: Int) {
            if (currentIndex + 1 < anim.stages.size) {
                player.runTaskLater(plugin, delayTicks) {
                    if (!finished && stageToken == expectedToken) runStage(currentIndex + 1, isRepeat = false)
                }
            } else {
                player.runTaskLater(plugin, delayTicks) {
                    if (!finished && stageToken == expectedToken) finishStageAnimation()
                }
            }
        }

        private fun renderGrid(parsed: List<List<String>>) {
            val inv = inventory ?: return
            inv.clear()
            shownAtSlot.clear()
            srCursor = 0
            currentGrid = parsed
            val sym = anim.symbols
            var rsSlots = 0
            for (r in parsed.indices) {
                val cols = parsed[r]
                for (c in cols.indices) {
                    val slot = r * 9 + c
                    if (slot >= inv.size) continue
                    val token = cols[c]
                    if (token.isEmpty() || token.equals(sym.air, ignoreCase = true)) continue
                    if (token.equals(sym.selectReward, ignoreCase = true)) rsSlots++
                    val stack = resolveSymbol(token, slot)
                    if (stack != null) inv.setItem(slot, GuiGuard.mark(stack))
                }
            }
            if (rsSlots > 0) {
                stageSelectTarget = minOf(anim.minSelect.coerceAtLeast(1), rsSlots)
            }
        }

        private fun resolveSymbol(token: String, slot: Int): ItemStack? {
            val sym = anim.symbols
            anim.fillers[token]?.let { return buildAnimItem(it, slot) }
            return when {
                token.equals(sym.randomFiller, ignoreCase = true) -> {
                    if (fillerValues.isEmpty()) null else buildAnimItem(fillerValues.random(), slot)
                }
                token.equals(sym.randomReward, ignoreCase = true) -> {
                    val reward = RewardRoller.roll(crate, context = rollContext) ?: return null
                    shownAtSlot[slot] = reward
                    rewardStack(reward)
                }
                token in sym.rewardSymbols -> {
                    val reward = persistentRewards.getOrPut(token) { RewardRoller.roll(crate, context = rollContext) ?: return null }
                    shownAtSlot[slot] = reward
                    rewardStack(reward)
                }
                token.equals(sym.selectReward, ignoreCase = true) -> {
                    if (slot in selectedSlots) buildAnimItem(anim.selectedItem, slot)
                    else buildAnimItem(anim.closedSelectItem, slot)
                }
                token.equals(sym.openSelectedReward, ignoreCase = true) -> {
                    val reward = selectedSlots[slot]
                    if (reward == null) {
                        resolveUnselectedItem(slot)
                    } else if (anim.openedSelectedItem.revealInstantly || slot in revealedSelected) {
                        shownAtSlot[slot] = reward
                        rewardStack(reward)
                    } else {
                        val byRarity = anim.openedSelectedItem.byRarity.entries
                            .firstOrNull { it.key.equals(reward.config.rarity, ignoreCase = true) }?.value
                        buildAnimItem(byRarity ?: anim.openedSelectedItem.item, slot)
                    }
                }
                token.equals(sym.revealReward, ignoreCase = true) -> buildAnimItem(anim.revealItem, slot)
                token.equals(sym.selectedRevealReward, ignoreCase = true) -> {
                    val reward = revealedPool.getOrNull(srCursor++) ?: return null
                    shownAtSlot[slot] = reward
                    rewardStack(reward)
                }
                token.equals(sym.nextStage, ignoreCase = true) -> buildAnimItem(anim.nextStageItem, slot)
                else -> null
            }
        }

        private fun resolveUnselectedItem(slot: Int): ItemStack? {
            val u = anim.unselectedItem
            if (u.randomFiller && anim.fillers.isNotEmpty()) return buildAnimItem(anim.fillers.values.random(), slot)
            if (!u.filler.isNullOrBlank()) anim.fillers[u.filler]?.let { return buildAnimItem(it, slot) }
            if (u.item.material.equals("air", ignoreCase = true)) return null
            return buildAnimItem(u.item, slot)
        }

        override fun onClick(slot: Int) {
            if (finished) return
            val inv = inventory ?: return
            val row = slot / 9
            val col = slot % 9
            val token = currentGrid.getOrNull(row)?.getOrNull(col) ?: return
            val sym = anim.symbols

            when {
                token.equals(sym.selectReward, ignoreCase = true) -> {
                    if (slot in selectedSlots) return
                    val reward = RewardRoller.roll(crate, selectedSlots.values.toList(), context = rollContext) ?: return
                    selectedSlots[slot] = reward
                    anim.sounds.click?.let { plugin.effects.playSound(player, player.location, it) }
                    inv.setItem(slot, buildAnimItem(anim.selectedItem, slot))
                    if (selectedSlots.size >= stageSelectTarget) {
                        advanceInteractiveStage()
                    }
                }
                token.equals(sym.openSelectedReward, ignoreCase = true) -> {
                    val reward = selectedSlots[slot] ?: return
                    if (!revealedSelected.add(slot)) return
                    anim.sounds.click?.let { plugin.effects.playSound(player, player.location, it) }
                    shownAtSlot[slot] = reward
                    inv.setItem(slot, rewardStack(reward))
                    if (revealedSelected.size >= selectedSlots.size) {
                        advanceInteractiveStage()
                    }
                }
                token.equals(sym.revealReward, ignoreCase = true) -> {
                    if (slot in shownAtSlot || !revealedRewardSlots.add(slot)) return
                    val reward = RewardRoller.roll(crate, revealedPool.toList(), context = rollContext) ?: return
                    revealedPool.add(reward)
                    shownAtSlot[slot] = reward
                    anim.sounds.click?.let { plugin.effects.playSound(player, player.location, it) }
                    inv.setItem(slot, rewardStack(reward))
                }
                token.equals(sym.nextStage, ignoreCase = true) -> {
                    anim.sounds.click?.let { plugin.effects.playSound(player, player.location, it) }
                    advanceInteractiveStage()
                }
            }
        }

        private fun advanceInteractiveStage() {
            if (stageIndex + 1 < anim.stages.size) {
                runStage(stageIndex + 1, isRepeat = false)
            } else {
                finishStageAnimation()
            }
        }

        private fun finishStageAnimation() {
            if (!markFinished()) return
            collectStageRewards()
            anim.sounds.end?.let { plugin.effects.playSound(player, player.location, it) }
            for (p in anim.endEffects.particles) {
                plugin.effects.spawnParticle(player.location, p, step = 0L)
            }
            deliverOnce()
            scheduleAutoClose(anim.autoCloseTicks.toLong())
        }

        override fun finishImmediately(closeInv: Boolean, deferDelivery: Boolean) {
            if (!finished) {
                collectStageRewards()
            }
            super.finishImmediately(closeInv, deferDelivery)
        }

        private fun collectStageRewards() {
            if (selectedSlots.isNotEmpty()) {
                won.addAll(selectedSlots.values)
                val remaining = (stageSelectTarget - selectedSlots.size).coerceAtLeast(0)
                repeat(remaining) { RewardRoller.roll(crate, won, context = rollContext)?.let { won.add(it) } }
                return
            }
            val finalStage = anim.stages.getOrNull(stageIndex)
            if (finalStage != null && finalStage.rewardSlots.isNotEmpty()) {
                for (coord in finalStage.rewardSlots) {
                    val parts = coord.split(',').map { it.trim().toIntOrNull() }
                    if (parts.size == 2 && parts[0] != null && parts[1] != null) {
                        val slot = (parts[0]!! - 1) * 9 + (parts[1]!! - 1)
                        shownAtSlot[slot]?.let { won.add(it) }
                    }
                }
            }
            if (won.isEmpty() && revealedPool.isNotEmpty()) won.addAll(revealedPool)
            if (won.isEmpty()) RewardRoller.roll(crate, context = rollContext)?.let { won.add(it) }
        }
    }

    /** 3-reel vertical slot machine (`slot-machine`) with staggered reel lock-in on the center payline. */
    private class SlotMachineSession(
        plugin: XaliCrates,
        player: Player,
        crateId: String,
        crate: CrateConfig,
        openLoc: Location,
        rollContext: RollContext,
        private val cfg: SlotMachineConfig,
        titleOverride: String?,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) : ActiveSession(plugin, player, crateId, crate, openLoc, rollContext, onComplete, titleOverride) {
        private val reelColumns = listOf(intArrayOf(2, 11, 20), intArrayOf(4, 13, 22), intArrayOf(6, 15, 24))
        private val indicators = setOf(10, 12, 14, 16)
        private val reelSlotSet = reelColumns.flatMap { it.toList() }.toSet()
        private val reelTargets = ArrayList<NamedReward>(3)
        private val awardTargets = ArrayList<NamedReward>(3)
        private val reelState = Array(3) { arrayOfNulls<NamedReward>(3) }
        private val reelStopped = BooleanArray(3)
        private val stopSteps = IntArray(3) { idx ->
            cfg.reelSteps.coerceAtLeast(3) + idx * cfg.reelStagger.coerceAtLeast(1)
        }
        private var stepCount = 0

        override fun start() {
            if (crate.opening.rewardCount >= 3) {
                val running = mutableListOf<NamedReward>()
                repeat(3) {
                    val r = RewardRoller.roll(crate, running, context = rollContext)
                        ?: running.lastOrNull()
                    if (r != null) {
                        running.add(r)
                        reelTargets.add(r)
                    }
                }
                awardTargets.addAll(reelTargets)
            } else {
                val single = RewardRoller.roll(crate, context = rollContext)
                if (single != null) {
                    repeat(3) { reelTargets.add(single) }
                    awardTargets.add(single)
                }
            }
            if (reelTargets.size < 3) {
                finishImmediately(closeInv = false)
                return
            }
            val inv = createInventory(27)
            val indicator = fillerStack(cfg.indicatorMaterial, "&e▶ Payline ◀")
            for (slot in indicators) inv.setItem(slot, indicator)
            for (r in 0 until 3) {
                for (row in 0 until 3) {
                    val sample = RewardRoller.roll(crate, context = rollContext) ?: reelTargets[r]
                    reelState[r][row] = sample
                    inv.setItem(reelColumns[r][row], rewardStack(sample))
                }
            }
            if (!openInventoryChecked(inv)) return
            step()
        }

        private fun step() {
            if (finished || !player.isOnline) return
            val inv = inventory ?: return
            stepCount++
            val fillers = cfg.fillerBlocks.ifEmpty { listOf("gray_stained_glass_pane") }
            for (slot in 0 until 27) {
                if (slot in reelSlotSet || slot in indicators) continue
                inv.setItem(slot, fillerStack(fillers.random()))
            }

            var lockedNow = false
            for (r in 0 until 3) {
                if (reelStopped[r]) continue
                val col = reelColumns[r]
                val state = reelState[r]
                state[2] = state[1]
                state[1] = state[0]
                state[0] = RewardRoller.roll(crate, context = rollContext) ?: reelTargets[r]
                if (stepCount >= stopSteps[r]) {
                    state[1] = reelTargets[r]
                    reelStopped[r] = true
                    lockedNow = true
                }
                for (row in 0 until 3) {
                    state[row]?.let { inv.setItem(col[row], rewardStack(it)) }
                }
            }
            plugin.effects.playSound(player, player.location, if (lockedNow) cfg.stopSound else cfg.tickSound)

            if (reelStopped.all { it }) {
                if (!markFinished()) return
                won.addAll(awardTargets)
                deliverOnce()
                scheduleAutoClose(cfg.closeDelayTicks.toLong().coerceAtLeast(20L))
            } else {
                player.runTaskLater(plugin, cfg.spinTicks.coerceAtLeast(1).toLong()) { step() }
            }
        }

        override fun finishImmediately(closeInv: Boolean, deferDelivery: Boolean) {
            if (!finished && won.isEmpty() && awardTargets.isNotEmpty()) {
                won.addAll(awardTargets)
            }
            super.finishImmediately(closeInv, deferDelivery)
        }
    }

    /** Interactive scratch-card grid (`match`): uncover tiles until [matchCount] copies of the rolled winner match. */
    private class MatchSession(
        plugin: XaliCrates,
        player: Player,
        crateId: String,
        crate: CrateConfig,
        openLoc: Location,
        rollContext: RollContext,
        private val cfg: MatchConfig,
        titleOverride: String?,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) : ActiveSession(plugin, player, crateId, crate, openLoc, rollContext, onComplete, titleOverride) {
        private val rows = cfg.rows.coerceIn(2, 6)
        private val matchCount = cfg.matchCount.coerceIn(2, 5)
        private val tileRewards = HashMap<Int, NamedReward>()
        private val revealed = HashSet<Int>()
        private val revealedCounts = HashMap<String, Int>()
        private var winner: NamedReward? = null

        override fun start() {
            val picked = RewardRoller.roll(crate, context = rollContext) ?: run {
                finishImmediately(closeInv = false)
                return
            }
            winner = picked
            val invSize = rows * 9
            val deck = ArrayList<NamedReward>(invSize)
            repeat(matchCount) { deck.add(picked) }
            val decoys = RewardRoller.rollable(crate)
                .filter { it.id != picked.id && RewardRoller.isObtainable(crate, it.id, rollContext) }
                .shuffled()
            for (decoy in decoys) {
                repeat(matchCount - 1) {
                    if (deck.size < invSize) deck.add(decoy)
                }
                if (deck.size >= invSize) break
            }
            deck.shuffle()

            val activeSlots = if (deck.size >= invSize) {
                (0 until invSize).toList()
            } else {
                val offset = (invSize - deck.size) / 2
                (offset until offset + deck.size).toList()
            }
            val inv = createInventory(invSize)
            val fillers = cfg.fillerBlocks.ifEmpty { listOf("gray_stained_glass_pane") }
            for (slot in 0 until invSize) {
                inv.setItem(slot, fillerStack(fillers[slot % fillers.size]))
            }
            activeSlots.forEachIndexed { idx, slot ->
                tileRewards[slot] = deck[idx]
                val cover = plugin.items.build(
                    CrateItem(
                        material = cfg.coverMaterial,
                        name = cfg.coverName.replace("%number%", (idx + 1).toString()),
                        lore = [cfg.coverLore.replace("%needed%", matchCount.toString())],
                    ),
                    player = player,
                )
                inv.setItem(slot, GuiGuard.mark(cover))
            }
            openInventoryChecked(inv)
        }

        override fun onClick(slot: Int) {
            if (finished) return
            val inv = inventory ?: return
            val reward = tileRewards[slot] ?: return
            if (!revealed.add(slot)) return
            inv.setItem(slot, rewardStack(reward))
            val count = (revealedCounts[reward.id] ?: 0) + 1
            revealedCounts[reward.id] = count
            val target = winner
            if (target != null && reward.id == target.id && count >= matchCount) {
                if (!markFinished()) return
                plugin.effects.playSound(player, player.location, cfg.winSound)
                won.add(target)
                deliverOnce()
                scheduleAutoClose(cfg.closeDelayTicks.toLong().coerceAtLeast(20L))
            } else {
                plugin.effects.playSound(player, player.location, cfg.clickSound)
            }
        }

        override fun finishImmediately(closeInv: Boolean, deferDelivery: Boolean) {
            if (!finished && won.isEmpty()) {
                winner?.let { won.add(it) }
            }
            super.finishImmediately(closeInv, deferDelivery)
        }
    }

    /** Pick-your-own reward GUI (`choose`), supporting multi-pick crates and pagination for large reward pools. */
    private class ChooseSession(
        plugin: XaliCrates,
        player: Player,
        crateId: String,
        crate: CrateConfig,
        openLoc: Location,
        rollContext: RollContext,
        private val cfg: ChooseConfig,
        titleOverride: String?,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) : ActiveSession(plugin, player, crateId, crate, openLoc, rollContext, onComplete, titleOverride) {
        private val picksNeeded = crate.opening.rewardCount.coerceIn(1, 54)
        private val slotMap = HashMap<Int, NamedReward>()
        private var page = 0
        private var paginated = false

        override fun start() {
            val initial = eligibleChoices()
            if (initial.isEmpty()) {
                finishImmediately(closeInv = false)
                return
            }
            paginated = initial.size > 54
            val size = if (paginated) 54 else ((initial.size + 8) / 9).coerceIn(1, 6) * 9
            val inv = createInventory(size)
            renderPage(inv)
            openInventoryChecked(inv)
        }

        private fun eligibleChoices(): List<NamedReward> {
            val freshCtx = plugin.openService.rollContextFor(player, crateId)
            val counts = HashMap<String, Int>()
            for (r in won) counts[r.id] = (counts[r.id] ?: 0) + 1
            return RewardRoller.rollable(crate).filter { reward ->
                if (!RewardRoller.isObtainable(crate, reward.id, freshCtx)) return@filter false
                val seen = counts[reward.id] ?: 0
                if (reward.config.maxWins > 0 && (freshCtx.playerWins[reward.id] ?: 0) + seen >= reward.config.maxWins) return@filter false
                if (reward.config.globalMaxWins > 0 && (freshCtx.globalWins[reward.id] ?: 0) + seen >= reward.config.globalMaxWins) return@filter false
                seen == 0 || (reward.config.repeat.max > seen && reward.config.repeat.chance > 0.0)
            }
        }

        private fun renderPage(inv: Inventory) {
            inv.clear()
            slotMap.clear()
            val choices = eligibleChoices()
            val perPage = if (paginated) 45 else inv.size
            val totalPages = ((choices.size + perPage - 1) / perPage).coerceAtLeast(1)
            page = page.coerceIn(0, totalPages - 1)
            val slice = choices.drop(page * perPage).take(perPage)
            val remaining = (picksNeeded - won.size).coerceAtLeast(1)
            for ([idx, reward] in slice.withIndex()) {
                slotMap[idx] = reward
                val stack = rewardStack(reward).clone()
                if (cfg.hintLore.isNotBlank()) {
                    stack.editMeta { meta ->
                        val lore = meta.lore()?.toMutableList() ?: mutableListOf()
                        lore.add(net.kyori.adventure.text.Component.empty())
                        lore.add(
                            PlayerPlaceholders.apply(
                                player,
                                cfg.hintLore.replace("%remaining%", remaining.toString()),
                            )
                                .toComponent()
                                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE),
                        )
                        meta.lore(lore)
                    }
                }
                inv.setItem(idx, GuiGuard.mark(stack))
            }
            if (paginated) {
                val filler = fillerStack(cfg.fillerMaterial)
                for (s in 45 until 54) inv.setItem(s, filler)
                if (page > 0) inv.setItem(45, fillerStack("arrow", "&e← Previous Page"))
                inv.setItem(49, fillerStack("paper", "&fPage ${page + 1}/$totalPages &7($remaining left)"))
                if (page + 1 < totalPages) inv.setItem(53, fillerStack("arrow", "&eNext Page →"))
            }
        }

        override fun onClick(slot: Int) {
            if (finished) return
            val inv = inventory ?: return
            if (paginated && slot == 45 && page > 0) {
                page--
                revision++
                renderPage(inv)
                return
            }
            if (paginated && slot == 53) {
                val totalPages = ((eligibleChoices().size + 44) / 45).coerceAtLeast(1)
                if (page + 1 < totalPages) {
                    page++
                    revision++
                    renderPage(inv)
                }
                return
            }
            val picked = slotMap[slot] ?: return
            val freshCtx = plugin.openService.rollContextFor(player, crateId)
            if (!RewardRoller.isObtainable(crate, picked.id, freshCtx)) {
                revision++
                renderPage(inv)
                return
            }
            won.add(picked)
            plugin.effects.playSound(player, player.location, cfg.pickSound)
            if (won.size >= picksNeeded || eligibleChoices().isEmpty()) {
                if (!markFinished()) return
                deliverOnce()
                scheduleAutoClose(10L)
            } else {
                revision++
                renderPage(inv)
            }
        }

        override fun finishImmediately(closeInv: Boolean, deferDelivery: Boolean) {
            if (!finished) {
                val missing = (picksNeeded - won.size).coerceAtLeast(0)
                repeat(missing) {
                    RewardRoller.roll(crate, won, context = rollContext)?.let { won.add(it) }
                }
            }
            super.finishImmediately(closeInv, deferDelivery)
        }
    }

    /**
     * Adapter hosting a code-provided [CrateAnimationSession] inside XaliCrates' Folia-safe session lifecycle,
     * GUI guard, orphan entity sweeper, and deferred offline reward recovery.
     */
    private class ExtensionAnimationSession(
        plugin: XaliCrates,
        player: Player,
        crateId: String,
        crate: CrateConfig,
        private val placed: PlacedCrateRecord?,
        openLoc: Location,
        private val virtual: Boolean,
        private val animationId: String,
        rawSettings: Map<String, String>,
        titleOverride: String?,
        factory: CrateAnimationFactory,
        private val floatingItems: MutableSet<UUID>,
        private val rollItemMarkerKey: NamespacedKey,
        rollContext: RollContext,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) : ActiveSession(plugin, player, crateId, crate, openLoc, rollContext, onComplete, titleOverride) {
        private val settingsMap: Map<String, String> = Collections.unmodifiableMap(LinkedHashMap(rawSettings))
        private val crateSnapshot: CrateInfo by lazy { ApiSnapshots.crateInfo(plugin, crateId, crate, player) }
        private val placedSnapshot: PlacedCrateInfo? = placed?.let { ApiSnapshots.placedInfo(it, openLoc) }
        private val taggedItemIds = ConcurrentHashMap.newKeySet<UUID>()
        private val extSession: CrateAnimationSession?

        private val apiContext = object : AnimationContext {
            override val plugin: Plugin get() = this@ExtensionAnimationSession.plugin
            override val player: Player get() = this@ExtensionAnimationSession.player
            override val crateId: String get() = this@ExtensionAnimationSession.crateId
            override val crate: CrateInfo get() = crateSnapshot
            override val animationId: String get() = this@ExtensionAnimationSession.animationId
            override val settings: Map<String, String> get() = settingsMap
            override fun getLocation(): Location = openLoc.clone()
            override val placedCrate: PlacedCrateInfo? get() = placedSnapshot
            override val isVirtual: Boolean get() = virtual
            override val isAllowSkip: Boolean get() = crate.opening.allowSkip
            override val isAutoClose: Boolean get() = crate.opening.autoClose
            override val rewardCount: Int get() = crate.opening.rewardCount
            override val inventoryTitle: String get() = titleOverride ?: crate.opening.inventoryTitle

            override fun rollReward(): RewardInfo? =
                RewardRoller.roll(crate, context = rollContext)?.let { ApiSnapshots.rewardInfo(plugin, crateId, crate, it, player) }

            override fun rollReward(excludeIds: Collection<String>): RewardInfo? {
                val excluded = excludeIds.mapNotNull { id -> crate.rewards[id]?.let { NamedReward(id, it) } }
                return RewardRoller.roll(crate, excluded, context = rollContext)
                    ?.let { ApiSnapshots.rewardInfo(plugin, crateId, crate, it, player) }
            }

            override fun rollOpening(): List<RewardInfo> =
                Collections.unmodifiableList(
                    RewardRoller.rollOpening(crate, rollContext).map { ApiSnapshots.rewardInfo(plugin, crateId, crate, it, player) },
                )

            override fun getEligibleRewards(): List<RewardInfo> = Collections.unmodifiableList(
                RewardRoller.rollable(crate)
                    .filter { RewardRoller.isObtainable(crate, it.id, rollContext) }
                    .map { ApiSnapshots.rewardInfo(plugin, crateId, crate, it, player) },
            )

            override fun getRewardItem(rewardId: String): ItemStack? {
                val cfg = crate.rewards[rewardId] ?: return null
                return rewardStack(NamedReward(rewardId, cfg)).clone()
            }

            override fun formatText(text: String): String = plugin.effects.fillPlaceholders(player, crateId, crate, [], text)

            override fun createGuardedInventory(size: Int, title: String): Inventory =
                createInventory(size, customTitle = title)

            override fun markGuiItem(item: ItemStack): ItemStack = GuiGuard.mark(item)

            override fun updateInventoryTitle(title: String): Boolean {
                val inv = inventory ?: return false
                val comp = resolveTitle(title)
                if (comp == shownTitle) return true
                return if (InventoryTitles.updateTitle(player, inv, comp)) {
                    shownTitle = comp
                    true
                } else {
                    false
                }
            }

            override fun tagTemporaryEntity(entity: Entity) {
                entity.persistentDataContainer.set(rollItemMarkerKey, PersistentDataType.BYTE, 1)
                if (entity is Item) {
                    floatingItems.add(entity.uniqueId)
                    taggedItemIds.add(entity.uniqueId)
                }
            }

            override fun complete(rewardIds: List<String>) {
                finishFromExtension(rewardIds)
            }

            override fun completeWithRolled() {
                finishFromExtension([])
            }

            override fun isFinished(): Boolean = finished
        }

        init {
            extSession = try {
                factory.create(apiContext)
            } catch (e: Exception) {
                plugin.logger.log(Level.WARNING, "Extension animation '$animationId' failed to create session for '$crateId'", e)
                null
            }
        }

        override val keepsPlacedBlockUntilComplete: Boolean = try {
            extSession?.keepsPlacedBlockUntilComplete() ?: false
        } catch (_: Exception) {
            false
        }

        override fun start() {
            val s = extSession
            if (s == null) {
                finishImmediately(closeInv = false, deferDelivery = false)
                return
            }
            try {
                s.start()
            } catch (e: Exception) {
                plugin.logger.log(Level.WARNING, "Extension animation '$animationId' threw in start() for '$crateId'", e)
                finishImmediately(closeInv = true, deferDelivery = false)
            }
        }

        override fun onClick(slot: Int) {
            if (finished) return
            try {
                extSession?.onInventoryClick(slot)
            } catch (e: Exception) {
                plugin.logger.log(Level.WARNING, "Extension animation '$animationId' threw in onInventoryClick()", e)
            }
        }

        override fun onClose(viewer: Player, deferDelivery: Boolean) {
            if (finished) {
                onCleanup()
                return
            }
            val useDefault = try {
                extSession?.onInventoryClose(viewer) ?: true
            } catch (e: Exception) {
                plugin.logger.log(Level.WARNING, "Extension animation '$animationId' threw in onInventoryClose()", e)
                true
            }
            if (useDefault) super.onClose(viewer, deferDelivery)
        }

        private fun finishFromExtension(rewardIds: List<String>) {
            if (!markFinished()) return
            for (rid in rewardIds) {
                val cfg = crate.rewards[rid] ?: continue
                won.add(NamedReward(rid, cfg))
            }
            if (won.isEmpty()) {
                RewardRoller.roll(crate, context = rollContext)?.let { won.add(it) }
            }
            val deliver: () -> Unit = {
                try {
                    extSession?.onFinish(immediate = false, deferred = !player.isOnline || player.isDead)
                } catch (e: Exception) {
                    plugin.logger.log(Level.WARNING, "Extension animation '$animationId' threw in onFinish()", e)
                }
                releaseTaggedItems()
                val defer = !player.isOnline || player.isDead
                deliverOnce(defer)
                if (!defer && crate.opening.autoClose && inventory != null && player.openInventory.topInventory == inventory) {
                    player.closeInventory()
                }
                onCleanup()
            }
            if (plugin.isEnabled && player.isOnline) {
                val scheduled = runCatching {
                    player.scheduler.run(plugin, { deliver() }, { deliver() })
                }.getOrNull()
                if (scheduled == null) deliver()
            } else {
                deliver()
            }
        }

        override fun finishImmediately(closeInv: Boolean, deferDelivery: Boolean) {
            if (!markFinished()) return
            try {
                extSession?.onFinish(immediate = true, deferred = deferDelivery)
            } catch (e: Exception) {
                plugin.logger.log(Level.WARNING, "Extension animation '$animationId' threw in onFinish()", e)
            }
            releaseTaggedItems()
            if (won.isEmpty()) {
                RewardRoller.roll(crate, context = rollContext)?.let { won.add(it) }
            }
            deliverOnce(deferDelivery)
            if (closeInv && player.isOnline && inventory != null && player.openInventory.topInventory == inventory) {
                player.closeInventory()
            }
            onCleanup()
        }

        private fun releaseTaggedItems() {
            for (id in taggedItemIds) floatingItems.remove(id)
            taggedItemIds.clear()
        }
    }

    /**
     * Post-roll Claim / Reroll confirmation GUI.
     * Holds the currently rolled rewards in [won] (already including guaranteed/bonus rewards) and delivers or defers
     * them safely on Claim, close (`claim-on-close`), quit, death, reload, or server shutdown.
     */
    private class RerollSession(
        plugin: XaliCrates,
        player: Player,
        crateId: String,
        crate: CrateConfig,
        private val placed: PlacedCrateRecord?,
        openLoc: Location,
        private val virtual: Boolean,
        rollContext: RollContext,
        initialRewards: List<NamedReward>,
        onComplete: (List<NamedReward>, Boolean) -> Unit,
    ) : ActiveSession(plugin, player, crateId, crate, openLoc, rollContext, onComplete) {
        override val includeGuaranteedOnDeliver: Boolean = false
        private val reroll = crate.reroll
        private val maxRerolls = reroll.maxRerolls.coerceIn(1, 50)
        private var rerollsUsed = 0

        init {
            won.addAll(initialRewards)
        }

        override fun start() {
            val title = plugin.messageConfig.data.crate.rerollTitle(plugin.filler, plugin.displayNameOf(crateId, crate))
            val inv = createInventory(27, customTitle = title)
            render(inv)
            // Defer opening out of any in-flight InventoryCloseEvent (e.g. ESC-skip from a prior animation).
            player.runTask(plugin) {
                if (finished) return@runTask
                openInventoryChecked(inv)
            }
        }

        private fun isFree(): Boolean =
            !reroll.freePermission.isNullOrBlank() && player.hasPermission(reroll.freePermission)

        private fun nextCost(): Double = if (isFree()) 0.0 else reroll.costForAttempt(rerollsUsed)

        private fun render(inv: Inventory) {
            val filler = fillerStack("gray_stained_glass_pane")
            for (slot in 0 until 27) inv.setItem(slot, filler)

            val display = won.take(7)
            val startSlot = 13 - (display.size / 2)
            display.forEachIndexed { idx, reward ->
                inv.setItem(startSlot + idx, rewardStack(reward))
            }

            val claimLore = mutableListOf("&7Click to keep and claim:")
            for (r in won.take(5)) claimLore.add("&8- &f${r.config.displayItem.name ?: r.id}")
            if (won.size > 5) claimLore.add("&7...and ${won.size - 5} more")
            val claimBtn = plugin.items.build(
                CrateItem(
                    material = "emerald_block",
                    name = "&a&lClaim Reward",
                    lore = claimLore,
                    glow = true,
                ),
                player = player,
            )
            inv.setItem(SLOT_CLAIM, GuiGuard.mark(claimBtn))

            val remaining = (maxRerolls - rerollsUsed).coerceAtLeast(0)
            val rerollBtn = if (remaining > 0) {
                val cost = nextCost()
                val costLabel = if (cost <= 0.0) {
                    "&aFree"
                } else {
                    plugin.economyHook?.format(cost, reroll.currency) ?: cost.toString()
                }
                plugin.items.build(
                    CrateItem(
                        material = "ender_eye",
                        name = "&e&lReroll &7($remaining/$maxRerolls left)",
                        lore = [
                            "&7Discard current reward(s) and roll again.",
                            "&7Cost: &f$costLabel",
                        ],
                        glow = true,
                    ),
                    player = player,
                )
            } else {
                plugin.items.build(
                    CrateItem(
                        material = "barrier",
                        name = "&c&lNo Rerolls Left",
                        lore = ["&7Click &aClaim Reward &7to collect your prize."],
                    ),
                    player = player,
                )
            }
            inv.setItem(SLOT_REROLL, GuiGuard.mark(rerollBtn))
        }

        override fun onClick(slot: Int) {
            if (finished) return
            val inv = inventory ?: return
            when (slot) {
                SLOT_CLAIM -> {
                    if (!markFinished()) return
                    plugin.effects.playSound(player, player.location, SoundConfig("entity.player.levelup", 0.8f, 1.2f))
                    deliverOnce(false)
                    if (player.isOnline && player.openInventory.topInventory == inv) player.closeInventory()
                    onCleanup()
                }
                SLOT_REROLL -> {
                    if (rerollsUsed >= maxRerolls) {
                        player send plugin.messageConfig.data.crate.rerollNoneLeft
                        plugin.effects.playSound(player, player.location, SoundConfig("entity.villager.no", 0.8f, 1.0f))
                        return
                    }
                    var cost = nextCost()
                    val eco = plugin.economyHook
                    val chargeWorld = player.world.name
                    if (CrateRerollEvent.getHandlerList().registeredListeners.isNotEmpty()) {
                        val held = won.map { ApiSnapshots.rewardInfo(plugin, crateId, crate, it, player) }
                        val rerollEvent = CrateRerollEvent(player, crateId, rerollsUsed + 1, maxRerolls, cost, reroll.currency, held)
                        plugin.server.pluginManager.callEvent(rerollEvent)
                        if (rerollEvent.isCancelled) return
                        cost = rerollEvent.cost.coerceAtLeast(0.0)
                    }
                    if (!cost.isFinite()) {
                        plugin.effects.playSound(player, player.location, SoundConfig("entity.villager.no", 0.8f, 1.0f))
                        return
                    }
                    if (cost > 0.0) {
                        if (eco == null || !eco.has(player, cost, reroll.currency) || !eco.withdraw(player, cost, reroll.currency)) {
                            player send plugin.messageConfig.data.crate.rerollInsufficientFunds(
                                plugin.filler,
                                eco?.format(cost, reroll.currency) ?: cost.toString(),
                            )
                            plugin.effects.playSound(player, player.location, SoundConfig("entity.villager.no", 0.8f, 1.0f))
                            return
                        }
                    }
                    val freshCtx = plugin.openService.rollContextFor(player, crateId)
                    var next = RewardRoller.rollOpening(crate, freshCtx)
                    if (CrateRewardRollEvent.getHandlerList().registeredListeners.isNotEmpty() && next.isNotEmpty()) {
                        val rollEvent = CrateRewardRollEvent(
                            player = player,
                            crateId = crateId,
                            location = openLoc,
                            placedCrate = placed?.let { ApiSnapshots.placedInfo(it, openLoc) },
                            virtual = virtual,
                            batch = false,
                            reroll = true,
                            initialRewards = next.map { ApiSnapshots.rewardInfo(plugin, crateId, crate, it, player) },
                        )
                        plugin.server.pluginManager.callEvent(rollEvent)
                        val modified = rollEvent.getRewardIds().mapNotNull { rid -> crate.rewards[rid]?.let { NamedReward(rid, it) } }
                        next = modified
                    }
                    if (next.isEmpty()) {
                        if (cost > 0.0) runCatching { eco?.deposit(player.uniqueId, chargeWorld, cost, reroll.currency) }
                        plugin.effects.playSound(player, player.location, SoundConfig("entity.villager.no", 0.8f, 1.0f))
                        return
                    }
                    won.clear()
                    won.addAll(next)
                    rerollsUsed++
                    revision++
                    render(inv)
                    plugin.effects.playSound(player, player.location, SoundConfig("entity.experience_orb.pickup", 0.8f, 1.3f))
                    player send plugin.messageConfig.data.crate.rerollDone(plugin.filler, (maxRerolls - rerollsUsed).coerceAtLeast(0))
                }
            }
        }

        override fun onClose(viewer: Player, deferDelivery: Boolean) {
            if (finished) {
                onCleanup()
                return
            }
            if (deferDelivery || viewer.isDead || !viewer.isOnline) {
                finishImmediately(closeInv = false, deferDelivery = true)
            } else if (reroll.claimOnClose) {
                finishImmediately(closeInv = false, deferDelivery = false)
            } else {
                val inv = inventory ?: return
                viewer.runTaskLater(plugin, 1L) {
                    if (!finished && viewer.isOnline && !viewer.isDead) {
                        if (viewer.openInventory(inv) == null) finishImmediately(closeInv = false)
                    } else if (!finished) {
                        finishImmediately(closeInv = false, deferDelivery = true)
                    }
                }
            }
        }

        private companion object {
            const val SLOT_CLAIM = 20
            const val SLOT_REROLL = 24
        }
    }
}
