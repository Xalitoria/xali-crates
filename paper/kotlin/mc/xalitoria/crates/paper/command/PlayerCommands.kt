package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.bukkit.suggestMatching
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.send
import com.xalitoria.util.time.Period
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import kotlinx.coroutines.launch
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.db.repository.HistoryRepository
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/** What a player does for themselves: the hub, previews, their keys and history, and the lucky chest. */
internal class PlayerCommands(plugin: XaliCrates) : CommandGroup(plugin) {
    private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

    /** `/xalicrates help`, `preview`, `keys`, `claim`, `deposit`, `history` and `luckychest`. */
    fun nodes(): List<LiteralArgumentBuilder<CommandSourceStack>> = [
        Commands.literal("help").executes { run(it) { sender -> sender send helpFor(sender) } },
        previewNode("preview"),
        keysNode("keys"),
        Commands.literal("claim").permission(Permissions.CLAIM)
            .executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.claimAllKeys(p) } } }
            .then(Commands.literal("all").executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.claimAllKeys(p) } } })
            .then(
                crateArg()
                    .executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.claimKey(p, str(it, "crate"), 1) } } }
                    .then(Commands.literal("all").executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.claimKey(p, str(it, "crate"), 1, claimAll = true) } } })
                    .then(amountArg().executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.claimKey(p, str(it, "crate"), num(it, "amount")) } } }),
            ),
        Commands.literal("deposit").permission(Permissions.KEYS)
            .executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.depositAllKeys(p) } } }
            .then(Commands.literal("all").executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.depositAllKeys(p) } } })
            .then(
                crateArg()
                    .executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.depositKey(p, str(it, "crate"), Int.MAX_VALUE) } } }
                    .then(Commands.literal("all").executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.depositKey(p, str(it, "crate"), Int.MAX_VALUE) } } })
                    .then(amountArg().executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.depositKey(p, str(it, "crate"), num(it, "amount")) } } }),
            ),
        Commands.literal("history").permission(Permissions.HISTORY)
            .executes { run(it) { sender -> withPlayer(sender) { p -> openHistory(p, null) } } }
            .then(amountArg("limit").executes { run(it) { sender -> withPlayer(sender) { p -> showHistoryText(p, p.uniqueId, p.name, num(it, "limit")) } } })
            .then(
                Commands.literal("view").permission(Permissions.ADMIN)
                    .then(
                        playerArg()
                            .executes { run(it) { sender -> showOtherHistory(sender, str(it, "player"), 15) } }
                            .then(amountArg("limit").executes { run(it) { sender -> showOtherHistory(sender, str(it, "player"), num(it, "limit")) } }),
                    ),
            ),
        Commands.literal("luckychest").permission(Permissions.LUCKY_CHEST_TOGGLE)
            .executes { run(it) { sender -> withPlayer(sender) { p -> plugin.luckyChests.togglePlayer(p) } } }
            .then(Commands.literal("on").executes { run(it) { sender -> withPlayer(sender) { p -> plugin.luckyChests.setPlayer(p, true) } } })
            .then(Commands.literal("off").executes { run(it) { sender -> withPlayer(sender) { p -> plugin.luckyChests.setPlayer(p, false) } } }),
        Commands.literal("top").permission(Permissions.TOP)
            .executes { run(it) { sender -> showTop(sender, null, Period.ALL, 1) } }
            .then(
                Commands.argument("scope", StringArgumentType.word())
                    .suggests { _, b -> b.suggestMatching(listOf("all") + plugin.crates.keys + Period.entries.map { it.name.lowercase() }) }
                    .executes { run(it) { sender -> showTopFlexible(sender, str(it, "scope"), null, 1) } }
                    .then(
                        Commands.argument("period", StringArgumentType.word())
                            .suggests { _, b -> b.suggestMatching(Period.entries.map { it.name.lowercase() }) }
                            .executes { run(it) { sender -> showTopFlexible(sender, str(it, "scope"), str(it, "period"), 1) } }
                            .then(
                                amountArg("page").executes {
                                    run(it) { sender -> showTopFlexible(sender, str(it, "scope"), str(it, "period"), num(it, "page")) }
                                },
                            ),
                    ),
            ),
    ]

    /** The standalone `/xkeys`. */
    fun keysRoot(name: String): LiteralArgumentBuilder<CommandSourceStack> = keysNode(name)

    /** The standalone `/xrewards <crate>`. */
    fun rewardsRoot(name: String): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal(name)
        .permission(Permissions.PREVIEW)
        .executes { run(it) { sender -> openHub(sender) } }
        .then(crateArg().executes { run(it) { sender -> withPlayer(sender) { p -> openPreview(p, str(it, "crate")) } } })

    /** Opens the hub menu (`/xalicrates`). */
    fun hub(sender: CommandSender) = openHub(sender)

    /** The help a sender gets: the sections of the commands they may run. */
    fun helpFor(sender: CommandSender): String = msg.commands.help(plugin.filler,
        label,
        admin = sender.hasPermission(Permissions.ADMIN),
        give = sender.hasPermission(Permissions.ADMIN_GIVE) || sender.hasPermission(Permissions.ADMIN_TAKE),
        edit = sender.hasPermission(Permissions.ADMIN_EDIT),
        migrate = sender.hasPermission(Permissions.ADMIN_MIGRATE),
    )

    private fun previewNode(name: String): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal(name)
        .permission(Permissions.PREVIEW)
        .then(crateArg().executes { run(it) { sender -> withPlayer(sender) { p -> openPreview(p, str(it, "crate")) } } })

    private fun keysNode(name: String): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal(name)
        .permission(Permissions.KEYS)
        .executes { run(it) { sender -> withPlayer(sender) { p -> openKeys(p) } } }
        .then(Commands.literal("list").executes { run(it) { sender -> withPlayer(sender) { p -> showKeysText(p, p.uniqueId, p.name) } } })
        .then(
            Commands.literal("send").permission(Permissions.KEYS_SEND)
                .then(
                    playerArg().then(
                        crateArg()
                            .executes { run(it) { sender -> withPlayer(sender) { p -> sendKeys(p, str(it, "player"), str(it, "crate"), 1) } } }
                            .then(
                                amountArg().executes {
                                    run(it) { sender ->
                                        withPlayer(sender) { p -> sendKeys(p, str(it, "player"), str(it, "crate"), num(it, "amount")) }
                                    }
                                },
                            ),
                    ),
                ),
        )
        .then(
            playerArg().permission(Permissions.ADMIN)
                .executes { run(it) { sender -> showOtherKeys(sender, str(it, "player")) } },
        )

    // ---- Handlers

    private fun openHub(sender: CommandSender) {
        withPlayer(sender) { player ->
            if (!plugin.menuHook.openCratesHub(player)) {
                player send helpFor(player)
            }
        }
    }

    private fun openPreview(player: Player, crateId: String) {
        if (crateId.lowercase() !in plugin.crates) {
            player fail msg.commands.unknownCrate(plugin.filler, crateId)
            return
        }
        if (!plugin.menuHook.openPreview(player, crateId)) {
            player fail msg.commands.previewMenuMissing
        }
    }

    private fun openKeys(player: Player) {
        if (!plugin.menuHook.openKeys(player)) {
            showKeysText(player, player.uniqueId, player.name)
        }
    }

    private fun showOtherKeys(sender: CommandSender, playerName: String) {
        val target = resolveOffline(playerName) ?: run {
            sender fail msg.commands.playerNotFound(plugin.filler, playerName)
            return
        }
        showKeysText(sender, target.first, target.second)
    }

    private fun showOtherHistory(sender: CommandSender, playerName: String, limit: Int) {
        val target = resolveOffline(playerName) ?: run {
            sender fail msg.commands.playerNotFound(plugin.filler, playerName)
            return
        }
        showHistoryText(sender, target.first, target.second, limit)
    }

    private fun openHistory(player: Player, limit: Int?) {
        if (limit == null && plugin.menuHook.openHistory(player)) return
        showHistoryText(player, player.uniqueId, player.name, limit ?: 15)
    }

    internal fun showKeysText(sender: CommandSender, target: UUID, name: String) {
        plugin.scope.launch {
            val balances = VirtualBalanceRepository.of(target).filterValues { it.keys > 0 || it.crates > 0 }
            plugin.runTask {
                sender send msg.keys.header(plugin.filler, name)
                if (balances.isEmpty()) {
                    sender send msg.keys.empty
                } else {
                    for ([id, bal] in balances.toSortedMap()) {
                        val display = plugin.crates[id]?.let { plugin.displayNameOf(id, it) } ?: id
                        sender send msg.keys.entry(plugin.filler, display, bal.keys, bal.crates)
                    }
                }
            }
        }
    }

    private fun sendKeys(sender: Player, targetName: String, crateId: String, amount: Int) {
        if (!plugin.config.data.keys.allowKeySending) {
            sender send msg.keys.sendingDisabled
            return
        }
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: run {
            sender fail msg.commands.unknownCrate(plugin.filler, crateId)
            return
        }
        val target = resolveOffline(targetName) ?: run {
            sender fail msg.commands.playerNotFound(plugin.filler, targetName)
            return
        }
        if (target.first == sender.uniqueId) {
            sender fail msg.keys.cannotSendSelf
            return
        }
        val crateDisplay = plugin.displayNameOf(id, crate)
        plugin.scope.launch {
            val ok = VirtualBalanceRepository.transferKeys(sender.uniqueId, target.first, id, amount)
            plugin.keys.refresh(sender.uniqueId)
            plugin.keys.refresh(target.first)
            sender.runTask(plugin) {
                if (!ok) {
                    sender send msg.keys.notEnough(plugin.filler, amount, crateDisplay)
                } else {
                    sender send msg.keys.sent(plugin.filler, amount, crateDisplay, target.second)
                    Bukkit.getPlayer(target.first)?.let { online ->
                        online.runTask(plugin) { online send msg.keys.receivedFrom(plugin.filler, amount, crateDisplay, sender.name) }
                    }
                }
            }
        }
    }

    private fun showHistoryText(sender: CommandSender, target: UUID, name: String, limit: Int) {
        plugin.scope.launch {
            val rows = HistoryRepository.recent(target, limit.coerceIn(1, 50))
            plugin.runTask {
                sender send msg.admin.historyHeader(plugin.filler, name)
                if (rows.isEmpty()) {
                    sender send msg.admin.historyEmpty
                } else {
                    for (row in rows) {
                        val time = timeFormat.format(Instant.ofEpochMilli(row.openedAt))
                        val crate = plugin.crates[row.crateId]
                        val crateDisplay = crate?.let { plugin.displayNameOf(row.crateId, it) } ?: row.crateId
                        val rewards = row.rewards.joinToString("&7, &f") { rid ->
                            crate?.rewards?.get(rid)?.displayItem?.name ?: rid
                        }
                        sender send msg.admin.historyEntry(plugin.filler, time, crateDisplay, rewards)
                    }
                }
            }
        }
    }

    private fun showTopFlexible(sender: CommandSender, scope: String, periodArg: String?, page: Int) {
        val cleanScope = scope.lowercase()
        // Allow `/xcrates top week` or `/xcrates top 2` as shorthand for all crates.
        if (periodArg == null) {
            cleanScope.toIntOrNull()?.takeIf { it >= 1 }?.let {
                showTop(sender, null, Period.ALL, it)
                return
            }
            if (cleanScope == "all") {
                showTop(sender, null, Period.ALL, page)
                return
            }
            Period.parse(cleanScope)?.let { period ->
                showTop(sender, null, period, page)
                return
            }
            if (cleanScope !in plugin.crates) {
                sender fail msg.commands.unknownCrate(plugin.filler, scope)
                return
            }
            showTop(sender, cleanScope, Period.ALL, page)
            return
        }
        val crateId = if (cleanScope == "all") null else {
            if (cleanScope !in plugin.crates) {
                sender fail msg.commands.unknownCrate(plugin.filler, scope)
                return
            }
            cleanScope
        }
        val period = Period.parse(periodArg) ?: run {
            sender fail msg.tools.unknownPeriod(plugin.filler, periodArg)
            return
        }
        showTop(sender, crateId, period, page)
    }

    private fun showTop(sender: CommandSender, crateId: String?, period: Period, page: Int) {
        val entries = plugin.leaderboards.top(crateId, period)
        val targetLabel = if (crateId == null) "All Crates" else {
            plugin.crates[crateId]?.let { plugin.displayNameOf(crateId, it) } ?: crateId
        }
        val pageSize = 10
        val totalPages = ((entries.size + pageSize - 1) / pageSize).coerceAtLeast(1)
        val p = page.coerceIn(1, totalPages)
        sender send msg.tools.topHeader(plugin.filler, targetLabel, period.name.lowercase(), p, totalPages)
        val slice = entries.drop((p - 1) * pageSize).take(pageSize)
        if (slice.isEmpty()) {
            sender send msg.tools.topEmpty
            return
        }
        for ([idx, entry] in slice.withIndex()) {
            val rank = (p - 1) * pageSize + idx + 1
            sender send msg.tools.topEntry(plugin.filler, rank, entry.playerName, entry.opens)
        }
    }
}
