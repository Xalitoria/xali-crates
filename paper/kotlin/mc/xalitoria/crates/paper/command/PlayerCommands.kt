package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.paper.hasAnyPermission
import com.xalitoria.util.paper.runTask
import com.xalitoria.util.paper.suggestMatching
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.send
import com.xalitoria.util.time.Period
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands.argument
import io.papermc.paper.command.brigadier.Commands.literal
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
        literal("help").executor { it send helpFor(it) },
        literal("preview").permission(Permissions.PREVIEW)
            .then(crateArg().playerExecutor { openPreview(it, str("crate")) }),
        keysNode("keys"),
        literal("claim").permission(Permissions.CLAIM)
            .playerExecutor { plugin.keys.claimAllKeys(it) }
            .then(literal("all").playerExecutor { plugin.keys.claimAllKeys(it) })
            .then(crateArg()
                .playerExecutor { plugin.keys.claimKey(it, str("crate"), 1) }
                .then(literal("all").playerExecutor { plugin.keys.claimKey(it, str("crate"), 1, claimAll = true) })
                .then(amountArg().playerExecutor { plugin.keys.claimKey(it, str("crate"), num("amount")) })
            ),
        literal("deposit").permission(Permissions.KEYS)
            .playerExecutor { plugin.keys.depositAllKeys(it) }
            .then(literal("all").playerExecutor { plugin.keys.depositAllKeys(it) })
            .then(crateArg()
                .playerExecutor { plugin.keys.depositKey(it, str("crate"), Int.MAX_VALUE) }
                .then(literal("all").playerExecutor { plugin.keys.depositKey(it, str("crate"), Int.MAX_VALUE) })
                .then(amountArg().playerExecutor { plugin.keys.depositKey(it, str("crate"), num("amount")) })
            ),
        literal("history").permission(Permissions.HISTORY)
            .playerExecutor { if (!plugin.menuHook.openHistory(it)) showHistoryText(it, it.uniqueId, it.name, 15) }
            .then(amountArg("limit").playerExecutor { showHistoryText(it, it.uniqueId, it.name, num("limit")) })
            .then(literal("view").permission(Permissions.ADMIN)
                .then(playerArg()
                    .executor { showOtherHistory(it, str("player"), 15) }
                    .then(amountArg("limit").executor { showOtherHistory(it, str("player"), num("limit")) })
                )
            ),
        literal("luckychest").permission(Permissions.LUCKY_CHEST_TOGGLE)
            .playerExecutor { plugin.luckyChests.togglePlayer(it) }
            .then(literal("on").playerExecutor { plugin.luckyChests.setPlayer(it, true) })
            .then(literal("off").playerExecutor { plugin.luckyChests.setPlayer(it, false) }),
        literal("top").permission(Permissions.TOP)
            .executor { showTop(it, null, Period.ALL, 1) }
            .then(argument("scope", StringArgumentType.word())
                .suggests { _, b -> b.suggestMatching(listOf("all") + plugin.crates.keys + Period.entries.map { it.name.lowercase() }) }
                .executor { showTopFlexible(it, str("scope"), null, 1) }
                .then(argument("period", StringArgumentType.word())
                    .suggests { _, b -> b.suggestMatching(Period.entries.map { it.name.lowercase() }) }
                    .executor { showTopFlexible(it, str("scope"), str("period"), 1) }
                    .then(amountArg("page").executor { showTopFlexible(it, str("scope"), str("period"), num("page")) })
                )
            ),
    ]

    /** The standalone `/xkeys`. */
    fun keysRoot(name: String): LiteralArgumentBuilder<CommandSourceStack> = keysNode(name)

    /** The standalone `/xrewards <crate>`. */
    fun rewardsRoot(name: String): LiteralArgumentBuilder<CommandSourceStack> = literal(name)
        .permission(Permissions.PREVIEW)
        .executor { hub(it) }
        .then(crateArg().playerExecutor { openPreview(it, str("crate")) })

    /** Opens the hub menu (`/xalicrates`). */
    fun hub(sender: CommandSender) = withPlayer(sender) { player ->
        if (!plugin.menuHook.openCratesHub(player)) player send helpFor(player)
    }

    /** The help a sender gets: the sections of the commands they may run. */
    fun helpFor(sender: CommandSender): String = msg.commands.help(
        plugin.filler,
        label,
        admin = sender.hasPermission(Permissions.ADMIN),
        give = sender.hasAnyPermission(Permissions.ADMIN_GIVE, Permissions.ADMIN_TAKE),
        edit = sender.hasPermission(Permissions.ADMIN_EDIT),
        migrate = sender.hasPermission(Permissions.ADMIN_MIGRATE),
    )

    private fun keysNode(name: String): LiteralArgumentBuilder<CommandSourceStack> = literal(name)
        .permission(Permissions.KEYS)
        .playerExecutor { if (!plugin.menuHook.openKeys(it)) showKeysText(it, it.uniqueId, it.name) }
        .then(literal("list").playerExecutor { showKeysText(it, it.uniqueId, it.name) })
        .then(literal("send").permission(Permissions.KEYS_SEND)
            .then(playerArg()
                .then(crateArg()
                    .playerExecutor { sendKeys(it, str("player"), str("crate"), 1) }
                    .then(amountArg().playerExecutor { sendKeys(it, str("player"), str("crate"), num("amount")) })
                )
            )
        )
        .then(playerArg().permission(Permissions.ADMIN).executor { sender ->
            val playerName = str("player")
            val [uuid, resolvedName] = resolveOffline(playerName) ?: return@executor sender fail msg.commands.playerNotFound(plugin.filler, playerName)
            showKeysText(sender, uuid, resolvedName)
        })

    // ---- Handlers

    private fun openPreview(player: Player, crateId: String) {
        if (crateId.lowercase() !in plugin.crates) return player fail msg.commands.unknownCrate(plugin.filler, crateId)
        if (!plugin.menuHook.openPreview(player, crateId)) player fail msg.commands.previewMenuMissing
    }

    private fun showOtherHistory(sender: CommandSender, playerName: String, limit: Int) {
        val [uuid, name] = resolveOffline(playerName) ?: return sender fail msg.commands.playerNotFound(plugin.filler, playerName)
        showHistoryText(sender, uuid, name, limit)
    }

    internal fun showKeysText(sender: CommandSender, target: UUID, name: String) {
        plugin.scope.launch {
            val balances = VirtualBalanceRepository.of(target).filterValues { it.keys > 0 || it.crates > 0 }
            plugin.runTask {
                sender send msg.keys.header(plugin.filler, name)
                if (balances.isEmpty()) return@runTask sender send msg.keys.empty
                for ([id, bal] in balances.toSortedMap()) {
                    val display = plugin.crates[id]?.let { plugin.displayNameOf(id, it) } ?: id
                    sender send msg.keys.entry(plugin.filler, display, bal.keys, bal.crates)
                }
            }
        }
    }

    private fun sendKeys(sender: Player, targetName: String, crateId: String, amount: Int) {
        if (!plugin.config.data.keys.allowKeySending) return sender send msg.keys.sendingDisabled
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return sender fail msg.commands.unknownCrate(plugin.filler, crateId)
        val [targetId, targetDisplay] = resolveOffline(targetName) ?: return sender fail msg.commands.playerNotFound(plugin.filler, targetName)
        if (targetId == sender.uniqueId) return sender fail msg.keys.cannotSendSelf
        val crateDisplay = plugin.displayNameOf(id, crate)
        plugin.scope.launch {
            val ok = VirtualBalanceRepository.transferKeys(sender.uniqueId, targetId, id, amount)
            plugin.keys.refresh(sender.uniqueId)
            plugin.keys.refresh(targetId)
            sender.runTask(plugin) {
                if (!ok) return@runTask sender send msg.keys.notEnough(plugin.filler, amount, crateDisplay)
                sender send msg.keys.sent(plugin.filler, amount, crateDisplay, targetDisplay)
                Bukkit.getPlayer(targetId)?.let { online ->
                    online.runTask(plugin) { online send msg.keys.receivedFrom(plugin.filler, amount, crateDisplay, sender.name) }
                }
            }
        }
    }

    private fun showHistoryText(sender: CommandSender, target: UUID, name: String, limit: Int) {
        plugin.scope.launch {
            val rows = HistoryRepository.recent(target, limit.coerceIn(1, 50))
            plugin.runTask {
                sender send msg.admin.historyHeader(plugin.filler, name)
                if (rows.isEmpty()) return@runTask sender send msg.admin.historyEmpty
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

    private fun showTopFlexible(sender: CommandSender, scope: String, periodArg: String?, page: Int) {
        val cleanScope = scope.lowercase()
        // Allow `/xcrates top week` or `/xcrates top 2` as shorthand for all crates.
        if (periodArg == null) {
            cleanScope.toIntOrNull()?.takeIf { it >= 1 }?.let { return showTop(sender, null, Period.ALL, it) }
            if (cleanScope == "all") return showTop(sender, null, Period.ALL, page)
            Period.parse(cleanScope)?.let { return showTop(sender, null, it, page) }
            if (cleanScope !in plugin.crates) return sender fail msg.commands.unknownCrate(plugin.filler, scope)
            return showTop(sender, cleanScope, Period.ALL, page)
        }
        val crateId = if (cleanScope == "all") null else {
            if (cleanScope !in plugin.crates) return sender fail msg.commands.unknownCrate(plugin.filler, scope)
            cleanScope
        }
        val period = Period.parse(periodArg) ?: return sender fail msg.tools.unknownPeriod(plugin.filler, periodArg)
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
        if (slice.isEmpty()) return sender send msg.tools.topEmpty
        for ([idx, entry] in slice.withIndex()) {
            sender send msg.tools.topEntry(plugin.filler, (p - 1) * pageSize + idx + 1, entry.playerName, entry.opens)
        }
    }
}
