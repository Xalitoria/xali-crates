package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.xalitoria.util.message.fail
import com.xalitoria.util.paper.hasAnyPermission
import com.xalitoria.util.paper.suggestMatching
import com.xalitoria.util.paper.visiblePlayerNames
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands.argument
import mc.xalitoria.crates.paper.XaliCrates
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.UUID

/** A node is there for a sender who holds at least one of [nodes], so the tab completion and `help` of everyone else leave it out. */
internal fun <T : ArgumentBuilder<CommandSourceStack, T>> T.permission(vararg nodes: String): T =
    requires { it.sender.hasAnyPermission(*nodes) }

/**
 * What every area of the command tree shares: the arguments (a crate, a player or `all`, an amount), a sender that has to be a
 * player, and the offline lookup. An area (`PlayerCommands`, `CrateCommands`...) owns its nodes and the handlers they run.
 */
internal abstract class CommandGroup(protected val plugin: XaliCrates) {
    protected val msg get() = plugin.messageConfig.data
    protected val label get() = CratesCommand.LABEL

    // ---- Arguments

    protected fun crateArg(name: String = "crate"): RequiredArgumentBuilder<CommandSourceStack, String> =
        argument(name, StringArgumentType.word()).suggests { _, b -> b.suggestMatching(plugin.crates.keys) }

    protected fun playerArg(name: String = "player"): RequiredArgumentBuilder<CommandSourceStack, String> =
        argument(name, StringArgumentType.word()).suggests { ctx, b ->
            b.suggestMatching(Bukkit.getServer().visiblePlayerNames(ctx.source.sender).toList())
        }

    /** A player, or `all` for everyone online. */
    protected fun playerOrAllArg(name: String = "player"): RequiredArgumentBuilder<CommandSourceStack, String> =
        argument(name, StringArgumentType.word()).suggests { ctx, b ->
            b.suggestMatching(listOf("all") + Bukkit.getServer().visiblePlayerNames(ctx.source.sender))
        }

    protected fun amountArg(name: String = "amount"): RequiredArgumentBuilder<CommandSourceStack, Int> =
        argument(name, IntegerArgumentType.integer(1))

    protected fun CommandContext<CommandSourceStack>.str(name: String): String = getArgument(name, String::class.java)
    protected fun CommandContext<CommandSourceStack>.num(name: String): Int = getArgument(name, Int::class.java)

    // ---- Execution

    protected fun <T : ArgumentBuilder<CommandSourceStack, T>> T.executor(
        block: CommandContext<CommandSourceStack>.(CommandSender) -> Unit,
    ): T = executes { ctx ->
        ctx.block(ctx.source.sender)
        Command.SINGLE_SUCCESS
    }

    protected fun <T : ArgumentBuilder<CommandSourceStack, T>> T.playerExecutor(
        block: CommandContext<CommandSourceStack>.(Player) -> Unit,
    ): T = executor { sender ->
        val player = sender as? Player ?: return@executor sender fail msg.commands.playerOnly
        block(player)
    }

    protected fun withPlayer(sender: CommandSender, block: (Player) -> Unit) {
        val player = sender as? Player ?: return sender fail msg.commands.playerOnly
        block(player)
    }

    protected fun isSelf(sender: CommandSender, target: UUID): Boolean =
        sender is Player && sender.uniqueId == target

    protected fun resolveOffline(name: String): Pair<UUID, String>? {
        Bukkit.getPlayerExact(name)?.let { return it.uniqueId to it.name }
        val offline = Bukkit.getOfflinePlayerIfCached(name) ?: return null
        return offline.uniqueId to (offline.name ?: name)
    }

    companion object {
        val WHITESPACE = Regex("""\s+""")
        val SILENT_FLAGS = ["-s", "-silent"]

        fun isSilentFlag(token: String): Boolean = when (token.lowercase()) {
            "-s", "-silent", "--silent" -> true
            else -> false
        }
    }
}
