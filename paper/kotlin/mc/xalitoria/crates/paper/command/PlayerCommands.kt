package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.send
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
            .executes { run(it) { sender -> withPlayer(sender) { p -> claimAll(p) } } }
            .then(
                crateArg()
                    .executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.claimKey(p, str(it, "crate"), 1) } } }
                    .then(amountArg().executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.claimKey(p, str(it, "crate"), num(it, "amount")) } } }),
            ),
        Commands.literal("deposit").permission(Permissions.KEYS)
            .then(
                crateArg()
                    .executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.depositKey(p, str(it, "crate"), 64) } } }
                    .then(amountArg().executes { run(it) { sender -> withPlayer(sender) { p -> plugin.keys.depositKey(p, str(it, "crate"), num(it, "amount")) } } }),
            ),
        Commands.literal("history").permission(Permissions.HISTORY)
            .executes { run(it) { sender -> withPlayer(sender) { p -> openHistory(p, null) } } }
            .then(amountArg("limit").executes { run(it) { sender -> withPlayer(sender) { p -> showHistoryText(p, p.uniqueId, p.name, num(it, "limit")) } } }),
        Commands.literal("luckychest").permission(Permissions.LUCKY_CHEST_TOGGLE)
            .executes { run(it) { sender -> withPlayer(sender) { p -> plugin.luckyChests.togglePlayer(p) } } },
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
    fun helpFor(sender: CommandSender): String = msg.commands.help(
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
                        crateArg().then(
                            amountArg().executes {
                                run(it) { sender ->
                                    withPlayer(sender) { p -> sendKeys(p, str(it, "player"), str(it, "crate"), num(it, "amount")) }
                                }
                            },
                        ),
                    ),
                ),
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
            player fail msg.commands.unknownCrate(crateId)
            return
        }
        if (!plugin.menuHook.openPreview(player, crateId)) {
            player fail "Preview menu is not loaded in XaliMenu. Run /xmenu reload."
        }
    }

    private fun openKeys(player: Player) {
        if (!plugin.menuHook.openKeys(player)) {
            showKeysText(player, player.uniqueId, player.name)
        }
    }

    private fun openHistory(player: Player, limit: Int?) {
        if (limit == null && plugin.menuHook.openHistory(player)) return
        showHistoryText(player, player.uniqueId, player.name, limit ?: 15)
    }

    internal fun showKeysText(sender: CommandSender, target: UUID, name: String) {
        plugin.scope.launch {
            val balances = VirtualBalanceRepository.of(target).filterValues { it.keys > 0 || it.crates > 0 }
            plugin.runTask {
                sender send msg.keys.header(name)
                if (balances.isEmpty()) {
                    sender send msg.keys.empty
                } else {
                    for ([id, bal] in balances.toSortedMap()) {
                        val display = plugin.crates[id]?.let { plugin.displayNameOf(id, it) } ?: id
                        sender send msg.keys.entry(display, bal.keys, bal.crates)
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
            sender fail msg.commands.unknownCrate(crateId)
            return
        }
        val target = resolveOffline(targetName) ?: run {
            sender fail msg.commands.playerNotFound(targetName)
            return
        }
        if (target.first == sender.uniqueId) {
            sender fail "You cannot send keys to yourself."
            return
        }
        val crateDisplay = plugin.displayNameOf(id, crate)
        plugin.scope.launch {
            val ok = VirtualBalanceRepository.transferKeys(sender.uniqueId, target.first, id, amount)
            plugin.keys.refresh(sender.uniqueId)
            plugin.keys.refresh(target.first)
            sender.runTask(plugin) {
                if (!ok) {
                    sender send msg.keys.notEnough(amount, crateDisplay)
                } else {
                    sender send msg.keys.sent(amount, crateDisplay, target.second)
                    Bukkit.getPlayer(target.first)?.let { online ->
                        online.runTask(plugin) { online send msg.keys.receivedFrom(amount, crateDisplay, sender.name) }
                    }
                }
            }
        }
    }

    private fun claimAll(player: Player) {
        val owned = plugin.keys.cachedAll(player.uniqueId).filterValues { it.keys > 0 }
        if (owned.isEmpty()) {
            player send msg.keys.noneToClaim
            return
        }
        for ([id, bal] in owned) {
            plugin.keys.claimKey(player, id, bal.keys)
        }
    }

    private fun showHistoryText(sender: CommandSender, target: UUID, name: String, limit: Int) {
        plugin.scope.launch {
            val rows = HistoryRepository.recent(target, limit.coerceIn(1, 50))
            plugin.runTask {
                sender send msg.admin.historyHeader(name)
                if (rows.isEmpty()) {
                    sender send msg.admin.historyEmpty
                } else {
                    for (row in rows) {
                        val time = timeFormat.format(Instant.ofEpochMilli(row.openedAt))
                        val crateDisplay = plugin.crates[row.crateId]?.let { plugin.displayNameOf(row.crateId, it) } ?: row.crateId
                        sender send msg.admin.historyEntry(time, crateDisplay, row.rewards.joinToString(", "))
                    }
                }
            }
        }
    }
}
