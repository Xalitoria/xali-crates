package mc.xalitoria.crates.paper.external

import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.message.toComponent
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.api.ApiSnapshots
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRecord
import net.xalitoria.crates.CratePreviewOpenEvent
import mc.xalitoria.crates.paper.service.PlayerPlaceholders
import mc.xalitoria.crates.paper.service.RewardPlaceholders
import mc.xalitoria.crates.paper.service.RewardRoller
import net.kyori.adventure.text.format.TextDecoration
import net.xalitoria.menu.Action
import net.xalitoria.menu.Catalog
import net.xalitoria.menu.Condition
import net.xalitoria.menu.ItemSource
import net.xalitoria.menu.MenuContext
import net.xalitoria.menu.XaliMenuApi
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.writeText

/**
 * XaliMenu integration (required dependency).
 *
 * Registers catalogs, actions, conditions and an [ItemSource] so every player-facing crate menu (virtual crates hub,
 * multi-crates, reward previews, virtual keys, history) is a standard customizable XaliMenu `.conf` file.
 * Admin in-game crate editors remain hardcoded non-editable Bukkit inventories in `gui/editor/`.
 */
class MenuHook(private val plugin: XaliCrates) {
    private val api: XaliMenuApi = XaliMenuApi.get()

    init {
        api.registerCatalog(
            plugin,
            CATALOG_CRATES,
            CRATES_VALUES,
            mapOf("multi-crate" to "all-crates", "enabled-only" to "true", "owned-only" to "false"),
        ) { settings ->
            CratesCatalog(
                plugin = plugin,
                multiCrateId = settings.string("multi-crate", ""),
                enabledOnly = settings.boolean("enabled-only", true),
                ownedOnly = settings.boolean("owned-only", false),
            )
        }
        api.registerCatalog(
            plugin,
            CATALOG_REWARDS,
            REWARDS_VALUES,
            mapOf("crate" to "{crate}", "include-fallback" to "false"),
        ) { settings ->
            RewardsCatalog(
                plugin = plugin,
                crateExpr = settings.string("crate", "{crate}"),
                includeFallback = settings.boolean("include-fallback", false),
            )
        }
        api.registerCatalog(
            plugin,
            CATALOG_KEYS,
            KEYS_VALUES,
            mapOf("only-owned" to "false"),
        ) { settings ->
            KeysCatalog(plugin = plugin, onlyOwned = settings.boolean("only-owned", false))
        }
        api.registerCatalog(
            plugin,
            CATALOG_HISTORY,
            HISTORY_VALUES,
            mapOf("limit" to "28"),
        ) { settings ->
            HistoryCatalog(plugin = plugin, limit = settings.int("limit", 28))
        }

        api.registerAction(plugin, ACTION_OPEN) { settings ->
            OpenCrateAction(
                plugin = plugin,
                crateExpr = settings.requireString("crate"),
                skip = settings.boolean("skip-animation", false),
                virtual = settings.boolean("virtual", true),
            )
        }
        api.registerAction(plugin, ACTION_PREVIEW) { settings ->
            PreviewCrateAction(plugin, settings.requireString("crate"))
        }
        api.registerAction(plugin, ACTION_CLAIM_KEY) { settings ->
            ClaimKeyAction(plugin, settings.string("crate", ""), settings.int("amount", 1))
        }
        api.registerAction(plugin, ACTION_DEPOSIT_KEY) { settings ->
            DepositKeyAction(plugin, settings.string("crate", ""), settings.int("amount", 1))
        }
        api.registerAction(plugin, ACTION_TOGGLE_LUCKY) {
            ToggleLuckyAction(plugin)
        }

        api.registerCondition(plugin, COND_HAS_KEY) { settings ->
            HasKeyCondition(
                plugin = plugin,
                crateExpr = settings.requireString("crate"),
                amount = settings.int("amount", 1),
                virtualOnly = settings.boolean("virtual-only", false),
                physicalOnly = settings.boolean("physical-only", false),
            )
        }
        api.registerCondition(plugin, COND_CAN_OPEN) { settings ->
            CanOpenCondition(plugin, settings.requireString("crate"))
        }
        api.registerCondition(plugin, COND_ON_COOLDOWN) { settings ->
            OnCooldownCondition(plugin, settings.requireString("crate"))
        }

        api.registerItemSource(plugin, CratesItemSource(plugin))
    }

    val loadedMenus: Set<String> get() = api.menus

    /** The folder XaliCrates keeps its own menus in, which XaliMenu reads as the namespace [NAMESPACE]. */
    val menuFolder: java.nio.file.Path get() = plugin.dataPath.resolve("menus")

    /**
     * The id of the menu a config names: an id that is loaded as it is written (a menu of the server's own, or `xalicrates:history`), else the
     * menu of this plugin's own folder with that name, which is also what `xalicrates:history` comes to when another place wanted the
     * namespace and every id is a folder's path instead.
     */
    fun idOf(name: String): String? = if (name in api.menus) name else api.menuId(plugin, ShippedMenus.current(name))

    fun hasMenu(name: String): Boolean = idOf(name) != null

    /** Sorted list of all menu ids currently loaded by XaliMenu (including shipped `xalicrates:*` menus). */
    val menus: List<String> get() = runCatching { api.menus.sorted() }.getOrDefault([])

    fun open(player: Player, menu: String, args: List<String> = []): Boolean {
        val id = idOf(menu) ?: return false
        if (args.isEmpty()) api.open(player, id) else api.open(player, id, args)
        return true
    }

    /** `/crates` opens the hub menu, which takes no arguments; a multi-crate opens its own menu with its id as the argument. */
    fun openCratesHub(player: Player, multiCrateId: String? = null): Boolean {
        if (multiCrateId == null) return open(player, plugin.config.data.menus.crates)
        val crateMenu = plugin.crates[multiCrateId.lowercase()]?.menus?.multiCrate
        val menuName = crateMenu?.takeIf { it.isNotBlank() } ?: plugin.config.data.menus.multi
        return open(player, menuName, [multiCrateId])
    }

    fun openPreview(player: Player, crateId: String, placed: PlacedCrateRecord? = null): Boolean {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return false
        val event = CratePreviewOpenEvent(player, id, placed?.let { ApiSnapshots.placedInfo(it) })
        plugin.server.pluginManager.callEvent(event)
        if (event.isCancelled) return false
        val menuName = crate.menus.preview?.takeIf { it.isNotBlank() } ?: plugin.config.data.menus.preview
        return open(player, menuName, [id])
    }

    fun openKeys(player: Player): Boolean = open(player, plugin.config.data.menus.keys)

    fun openHistory(player: Player): Boolean = open(player, plugin.config.data.menus.history)

    /** The shipped menus: a name, which is the menu `xalicrates:<name>`, and the resource it is written from. */
    private fun shipped(): List<Pair<String, String>> = ShippedMenus.NAMES.map { it to "/menu/$it.conf" }

    /** Has XaliMenu read [menuFolder] as the namespace `xalicrates`, so the menus are `xalicrates:crates` and so on. Returns the namespace in effect. */
    fun registerMenus(): String = api.registerMenuFolder(plugin, menuFolder.toFile())

    /** Writes the default menus [menuFolder] does not have; a file that is there is left as the admin has it. Returns the names of those written. */
    fun writeDefaultMenus(): List<String> = ShippedMenus.write(menuFolder, shipped(), read = ::resource)

    /** Puts the shipped menu [name], or every one, back into [menuFolder]; a file it replaces is kept as `<name>.conf.bak`. Returns the names that differed and were written. */
    fun resetMenus(name: String? = null): List<String> =
        ShippedMenus.write(menuFolder, shipped().filter { name == null || it.first == name }, replace = true, read = ::resource)

    private fun resource(path: String): String? = MenuHook::class.java.getResourceAsStream(path)?.use { String(it.readAllBytes(), Charsets.UTF_8) }

    /** What the config names for the shipped menu [menu] (`history`): the id or name it opens. */
    fun configuredFor(menu: String): String? = with(plugin.config.data.menus) {
        when (menu) {
            "crates" -> crates
            "multi" -> multi
            "preview" -> preview
            "keys" -> keys
            "history" -> history
            else -> null
        }
    }

    /** The files an earlier version wrote into XaliMenu's own menus folder, which are not used any more (see [ShippedMenus.leftovers]). */
    fun leftovers(): List<ShippedMenus.Leftover> {
        val dir = plugin.server.pluginManager.getPlugin("XaliMenu")?.dataPath?.resolve("menus") ?: return []
        return ShippedMenus.leftovers(dir)
    }

    private class CratesCatalog(
        private val plugin: XaliCrates,
        private val multiCrateId: String,
        private val enabledOnly: Boolean,
        private val ownedOnly: Boolean,
    ) : Catalog {
        override fun elements(ctx: MenuContext): List<Map<String, String>> {
            val resolvedMulti = ctx.parse(multiCrateId).lowercase()
            val ids = if (resolvedMulti.isNotBlank()) {
                plugin.crates[resolvedMulti]?.multiCrate?.crates?.map { it.lowercase() }
                    ?.takeIf { it.isNotEmpty() }
                    ?: plugin.crates.entries.filter { !it.value.isMultiCrate }.map { it.key }
            } else {
                plugin.crates.entries.filter { !it.value.isMultiCrate }.map { it.key }
            }
            val physicalByCrate = plugin.keys.countAllPhysicalKeys(ctx.player)
            return ids.mapNotNull { id ->
                val crate = plugin.crates[id] ?: return@mapNotNull null
                if (enabledOnly && !crate.enabled) return@mapNotNull null
                val balance = plugin.keys.cachedBalance(ctx.player.uniqueId, id)
                val physical = physicalByCrate[id] ?: 0
                val totalKeys = balance.keys + physical
                if (ownedOnly && totalKeys <= 0 && balance.crates <= 0) return@mapNotNull null
                val cooldownSec = plugin.openService.remainingCooldownSeconds(ctx.player, id, null)
                val canOpen = plugin.openService.canOpenNow(ctx.player, id)
                mapOf(
                    "id" to id,
                    "name" to PlayerPlaceholders.apply(ctx.player, plugin.displayNameOf(id, crate)),
                    "material" to "xalicrates:crate/$id",
                    "keys" to balance.keys.toString(),
                    "physical_keys" to physical.toString(),
                    "total_keys" to totalKeys.toString(),
                    "crates" to balance.crates.toString(),
                    "cost" to crate.cost.amount.toString(),
                    "cooldown" to cooldownSec.toString(),
                    "can_open" to canOpen.toString(),
                    "reward_count" to crate.rewards.count { !it.value.fallbackOnly }.toString(),
                )
            }
        }
    }

    private class RewardsCatalog(
        private val plugin: XaliCrates,
        private val crateExpr: String,
        private val includeFallback: Boolean,
    ) : Catalog {
        override fun elements(ctx: MenuContext): List<Map<String, String>> {
            val crateId = ctx.parse(crateExpr).lowercase()
            val crate = plugin.crates[crateId] ?: return []
            val rollCtx = plugin.openService.rollContextFor(ctx.player, crateId)
            val hideUnobtainable = crate.menus.hideUnobtainable
            return crate.rewards.entries
                .filter { [rewardId, reward] ->
                    (includeFallback || !reward.fallbackOnly) &&
                        (!hideUnobtainable || RewardRoller.isObtainable(crate, rewardId, rollCtx))
                }
                .map { [rewardId, reward] ->
                    val values = RewardPlaceholders.compute(
                        crateId = crateId,
                        crate = crate,
                        crateDisplayName = plugin.displayNameOf(crateId, crate),
                        rewardId = rewardId,
                        reward = reward,
                        rollCtx = rollCtx,
                    )
                    mapOf(
                        "id" to rewardId,
                        "crate" to crateId,
                        "name" to PlayerPlaceholders.apply(ctx.player, values.displayName),
                        "material" to "xalicrates:reward/$crateId/$rewardId",
                        "chance" to values.chance,
                        "base_chance" to values.baseChance,
                        "weight" to values.weight,
                        "rarity" to values.rarityId,
                        "rarity_name" to values.rarityDisplay,
                        "guaranteed" to values.guaranteed.toString(),
                        "wins" to values.wins.toString(),
                        "max_wins" to values.maxWins.toString(),
                        "remaining_wins" to values.remainingWins,
                        "global_wins" to values.globalWins.toString(),
                        "global_max_wins" to values.globalMaxWins.toString(),
                        "obtainable" to values.obtainable.toString(),
                    )
                }
        }
    }

    private class KeysCatalog(
        private val plugin: XaliCrates,
        private val onlyOwned: Boolean,
    ) : Catalog {
        override fun elements(ctx: MenuContext): List<Map<String, String>> {
            val physicalByCrate = plugin.keys.countAllPhysicalKeys(ctx.player)
            return plugin.crates.entries
                .filter { it.value.enabled && !it.value.isMultiCrate }
                .mapNotNull { [id, crate] ->
                    val bal = plugin.keys.cachedBalance(ctx.player.uniqueId, id)
                    val physical = physicalByCrate[id] ?: 0
                    if (onlyOwned && bal.keys <= 0 && physical <= 0 && bal.crates <= 0) return@mapNotNull null
                    mapOf(
                        "id" to id,
                        "name" to PlayerPlaceholders.apply(ctx.player, plugin.displayNameOf(id, crate)),
                        "material" to "xalicrates:key/$id",
                        "keys" to bal.keys.toString(),
                        "physical_keys" to physical.toString(),
                        "crates" to bal.crates.toString(),
                    )
                }
        }
    }

    private class HistoryCatalog(private val plugin: XaliCrates, private val limit: Int) : Catalog {
        private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
        override fun elements(ctx: MenuContext): List<Map<String, String>> =
            plugin.openService.cachedHistory(ctx.player.uniqueId).take(limit).map { entry ->
                mapOf(
                    "crate" to entry.crateId,
                    "rewards" to entry.rewards.joinToString(", "),
                    "time" to formatter.format(Instant.ofEpochMilli(entry.openedAt)),
                    "virtual" to entry.virtual.toString(),
                    "material" to "xalicrates:crate/${entry.crateId}",
                )
            }
    }

    private class OpenCrateAction(
        private val plugin: XaliCrates,
        private val crateExpr: String,
        private val skip: Boolean,
        private val virtual: Boolean,
    ) : Action {
        override fun run(ctx: MenuContext) {
            val id = ctx.parse(crateExpr).lowercase()
            val player = ctx.player
            // Defer close + open out of XaliMenu's InventoryClickEvent so vanilla never processes the click against a changed window.
            player.runTask(plugin) {
                if (!player.isOnline || player.isDead) return@runTask
                player.closeInventory()
                plugin.openService.open(player, id, placed = null, force = false, skipAnimation = skip, virtual = virtual)
            }
        }
    }

    private class PreviewCrateAction(private val plugin: XaliCrates, private val crateExpr: String) : Action {
        override fun run(ctx: MenuContext) {
            plugin.menuHook.openPreview(ctx.player, ctx.parse(crateExpr))
        }
    }

    private class ClaimKeyAction(private val plugin: XaliCrates, private val crateExpr: String, private val amount: Int) : Action {
        init {
            require(amount >= 1) { "amount must be at least 1, not $amount" }
        }

        override fun run(ctx: MenuContext) {
            val id = ctx.parse(crateExpr).lowercase()
            plugin.keys.claimKey(ctx.player, id, amount) { ctx.refresh() }
        }
    }

    private class DepositKeyAction(private val plugin: XaliCrates, private val crateExpr: String, private val amount: Int) : Action {
        init {
            require(amount >= 1) { "amount must be at least 1, not $amount" }
        }

        override fun run(ctx: MenuContext) {
            val id = ctx.parse(crateExpr).lowercase()
            plugin.keys.depositKey(ctx.player, id, amount) { ctx.refresh() }
        }
    }

    private class ToggleLuckyAction(private val plugin: XaliCrates) : Action {
        override fun run(ctx: MenuContext) {
            plugin.luckyChests.togglePlayer(ctx.player)
            ctx.refresh()
        }
    }

    private class HasKeyCondition(
        private val plugin: XaliCrates,
        private val crateExpr: String,
        private val amount: Int,
        private val virtualOnly: Boolean,
        private val physicalOnly: Boolean,
    ) : Condition {
        override fun test(ctx: MenuContext): Boolean {
            val id = ctx.parse(crateExpr).lowercase()
            val virtual = if (physicalOnly) 0 else plugin.keys.countAcceptedVirtualKeys(ctx.player.uniqueId, id)
            val physical = if (virtualOnly) 0 else plugin.keys.countAcceptedPhysicalKeys(ctx.player, id)
            return (virtual + physical) >= amount
        }
    }

    private class CanOpenCondition(private val plugin: XaliCrates, private val crateExpr: String) : Condition {
        override fun test(ctx: MenuContext): Boolean = plugin.openService.canOpenNow(ctx.player, ctx.parse(crateExpr).lowercase())
    }

    private class OnCooldownCondition(private val plugin: XaliCrates, private val crateExpr: String) : Condition {
        override fun test(ctx: MenuContext): Boolean =
            plugin.openService.remainingCooldownSeconds(ctx.player, ctx.parse(crateExpr).lowercase(), null) > 0L
    }

    /**
     * Resolves `xalicrates:crate/<id>`, `xalicrates:key/<id>`, and `xalicrates:reward/<crate>/<reward>` to exact ItemStacks.
     */
    private class CratesItemSource(private val plugin: XaliCrates) : ItemSource {
        override val prefix: String = "xalicrates"

        override fun item(id: String): ItemStack? {
            val parts = id.split('/')
            return when {
                // Build display-only stacks WITHOUT live crate/key PDC tags so an escaped menu icon can never act as a real key or crate.
                parts.size == 2 && parts[0] == "crate" -> {
                    val crateId = parts[1].lowercase()
                    val crate = plugin.crates[crateId] ?: return null
                    plugin.items.build(crate.crateItem, amountOverride = 1).also { stack ->
                        if (crate.crateItem.name == null) {
                            stack.editMeta { it.customName(plugin.displayNameOf(crateId, crate).toComponent().decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)) }
                        }
                    }
                }
                parts.size == 2 && parts[0] == "key" -> {
                    val crateId = parts[1].lowercase()
                    val crate = plugin.crates[crateId] ?: return null
                    plugin.items.build(crate.key.item, amountOverride = 1)
                }
                parts.size == 3 && parts[0] == "reward" -> plugin.items.buildRewardPreviewItem(parts[1].lowercase(), parts[2])
                else -> null
            }
        }
    }

    companion object {
        const val CATALOG_CRATES = "xalicrates:crates"
        const val CATALOG_REWARDS = "xalicrates:rewards"
        const val CATALOG_KEYS = "xalicrates:keys"
        const val CATALOG_HISTORY = "xalicrates:history"

        const val ACTION_OPEN = "xalicrates:open"
        const val ACTION_PREVIEW = "xalicrates:preview"
        const val ACTION_CLAIM_KEY = "xalicrates:claim-key"
        const val ACTION_DEPOSIT_KEY = "xalicrates:deposit-key"
        const val ACTION_TOGGLE_LUCKY = "xalicrates:toggle-lucky"

        const val COND_HAS_KEY = "xalicrates:has-key"
        const val COND_CAN_OPEN = "xalicrates:can-open"
        const val COND_ON_COOLDOWN = "xalicrates:on-cooldown"

        private val CRATES_VALUES = mapOf(
            "id" to "starter",
            "name" to "Starter Crate",
            "material" to "chest",
            "keys" to "3",
            "physical_keys" to "1",
            "total_keys" to "4",
            "crates" to "0",
            "cost" to "0.0",
            "cooldown" to "0",
            "can_open" to "true",
            "reward_count" to "8",
        )

        private val REWARDS_VALUES = mapOf(
            "id" to "diamonds",
            "crate" to "starter",
            "name" to "3x Diamonds",
            "material" to "diamond",
            "chance" to "25",
            "base_chance" to "25",
            "weight" to "30",
            "rarity" to "rare",
            "rarity_name" to "Rare",
            "guaranteed" to "false",
            "wins" to "0",
            "max_wins" to "0",
            "remaining_wins" to "unlimited",
            "global_wins" to "0",
            "global_max_wins" to "0",
            "obtainable" to "true",
        )

        private val KEYS_VALUES = mapOf(
            "id" to "starter",
            "name" to "Starter Crate",
            "material" to "tripwire_hook",
            "keys" to "3",
            "physical_keys" to "1",
            "crates" to "0",
        )

        private val HISTORY_VALUES = mapOf(
            "crate" to "starter",
            "rewards" to "3x Diamonds",
            "time" to "2026-11-23 12:00",
            "virtual" to "true",
            "material" to "chest",
        )
    }
}
