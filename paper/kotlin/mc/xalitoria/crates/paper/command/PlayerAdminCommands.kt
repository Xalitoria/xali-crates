package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.pass
import com.xalitoria.util.message.send
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import kotlinx.coroutines.launch
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.UUID

/**
 * Staff commands whose subject is a player, `player <player|all> <thing> <verb>`: their keys (`keys`) and the keys and crates they
 * are given or lose. `all` means everyone online. `virtual` after the amount works on the balance kept in the database instead of
 * the items, and is the only way to reach a player who is offline.
 */
internal class PlayerAdminCommands(plugin: XaliCrates, private val players: PlayerCommands) : CommandGroup(plugin) {
    /** `/xalicrates player <player|all> keys | key give|take <crate> [amount] [virtual] | crate give <crate> [amount] [virtual]`. */
    fun node(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal("player")
        .permission(Permissions.ADMIN, Permissions.ADMIN_GIVE, Permissions.ADMIN_TAKE)
        .then(
            playerOrAllArg()
                .then(Commands.literal("keys").permission(Permissions.ADMIN).executes { run(it) { sender -> showOtherKeys(sender, str(it, "player")) } })
                .then(
                    Commands.literal("key")
                        .then(holding("give", isGive = true, isCrate = false))
                        .then(holding("take", isGive = false, isCrate = false)),
                )
                .then(Commands.literal("crate").then(holding("give", isGive = true, isCrate = true))),
        )

    /** `give|take <crate> [amount] [virtual]`, which a sender needs `xalicrates.admin.give` or `.take` for. */
    private fun holding(verb: String, isGive: Boolean, isCrate: Boolean): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(verb)
            .permission(if (isGive) Permissions.ADMIN_GIVE else Permissions.ADMIN_TAKE)
            .then(
                crateArg()
                    .executes { run(it) { sender -> modifyHolding(sender, str(it, "player"), str(it, "crate"), 1, isGive, isCrate, virtual = false) } }
                    .then(
                        Commands.literal("virtual")
                            .executes { run(it) { sender -> modifyHolding(sender, str(it, "player"), str(it, "crate"), 1, isGive, isCrate, virtual = true) } },
                    )
                    .then(
                        amountArg()
                            .executes { run(it) { sender -> modifyHolding(sender, str(it, "player"), str(it, "crate"), num(it, "amount"), isGive, isCrate, virtual = false) } }
                            .then(
                                Commands.literal("virtual")
                                    .executes { run(it) { sender -> modifyHolding(sender, str(it, "player"), str(it, "crate"), num(it, "amount"), isGive, isCrate, virtual = true) } },
                            ),
                    ),
            )

    // ---- Handlers

    private fun showOtherKeys(sender: CommandSender, playerName: String) {
        val target = resolveOffline(playerName) ?: run {
            sender fail msg.commands.playerNotFound(playerName)
            return
        }
        players.showKeysText(sender, target.first, target.second)
    }

    private fun modifyHolding(
        sender: CommandSender,
        targetArg: String,
        crateId: String,
        amount: Int,
        isGive: Boolean,
        isCrate: Boolean,
        virtual: Boolean,
    ) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: run {
            sender fail msg.commands.unknownCrate(crateId)
            return
        }
        val crateDisplay = plugin.displayNameOf(id, crate)
        val kindWord = if (virtual) "virtual" else "physical"

        if (targetArg.equals("all", ignoreCase = true)) {
            val online = Bukkit.getOnlinePlayers().toList()
            for (p in online) {
                applyOneHolding(p.uniqueId, p.name, p, id, crateDisplay, amount, isGive, isCrate, virtual, kindWord, sender, silentSender = true)
            }
            sender pass "${if (isGive) "Gave" else "Took"} ${amount}x $crateDisplay $kindWord ${if (isCrate) "crates" else "keys"} (${online.size} online players)."
            return
        }

        val resolved = resolveOffline(targetArg) ?: run {
            sender fail msg.commands.playerNotFound(targetArg)
            return
        }
        val online = Bukkit.getPlayer(resolved.first)
        if (!virtual && online == null) {
            sender fail "${resolved.second} is offline. Add virtual to modify virtual balances offline."
            return
        }
        applyOneHolding(resolved.first, resolved.second, online, id, crateDisplay, amount, isGive, isCrate, virtual, kindWord, sender, silentSender = false)
    }

    private fun applyOneHolding(
        uuid: UUID,
        name: String,
        online: Player?,
        crateId: String,
        crateDisplay: String,
        amount: Int,
        isGive: Boolean,
        isCrate: Boolean,
        virtual: Boolean,
        kindWord: String,
        sender: CommandSender,
        silentSender: Boolean,
    ) {
        if (virtual) {
            plugin.scope.launch {
                if (isGive) {
                    if (isCrate) plugin.keys.giveVirtualCrates(uuid, crateId, amount)
                    else plugin.keys.giveVirtualKeys(uuid, crateId, amount)
                } else {
                    if (isCrate) plugin.keys.takeVirtualCrates(uuid, crateId, amount)
                    else plugin.keys.takeVirtualKeys(uuid, crateId, amount)
                }
                plugin.runTask {
                    if (!silentSender) {
                        sender send when {
                            isGive && isCrate -> msg.admin.gaveCrate(name, amount, crateDisplay, kindWord)
                            isGive -> msg.admin.gaveKey(name, amount, crateDisplay, kindWord)
                            else -> msg.admin.tookKey(name, amount, crateDisplay, kindWord)
                        }
                    }
                    if (isGive && online != null && online.isOnline) {
                        online.runTask(plugin) {
                            online send if (isCrate) msg.admin.receivedCrate(amount, crateDisplay, kindWord)
                            else msg.admin.receivedKey(amount, crateDisplay, kindWord)
                        }
                    }
                }
            }
        } else if (online != null) {
            online.runTask(plugin) {
                if (isGive) {
                    if (isCrate) plugin.keys.givePhysicalCrates(online, crateId, amount)
                    else plugin.keys.givePhysicalKeys(online, crateId, amount)
                    if (!silentSender) {
                        sender send if (isCrate) msg.admin.gaveCrate(name, amount, crateDisplay, kindWord)
                        else msg.admin.gaveKey(name, amount, crateDisplay, kindWord)
                    }
                    online send if (isCrate) msg.admin.receivedCrate(amount, crateDisplay, kindWord)
                    else msg.admin.receivedKey(amount, crateDisplay, kindWord)
                } else {
                    var taken = 0
                    repeat(amount) { if (plugin.keys.consumePhysicalKey(online, crateId)) taken++ }
                    if (!silentSender) sender send msg.admin.tookKey(name, taken, crateDisplay, kindWord)
                }
            }
        }
    }
}
