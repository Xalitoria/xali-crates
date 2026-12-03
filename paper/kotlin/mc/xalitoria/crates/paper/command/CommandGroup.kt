package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.ArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import com.xalitoria.util.bukkit.suggestMatching
import com.xalitoria.util.bukkit.visiblePlayerNames
import com.xalitoria.util.message.fail
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import mc.xalitoria.crates.paper.XaliCrates
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.CompletableFuture

/** A node is there for a sender who holds at least one of [nodes], so the tab completion and `help` of everyone else leave it out. */
internal fun <T : ArgumentBuilder<CommandSourceStack, T>> T.permission(vararg nodes: String): T =
    requires { source -> nodes.any { source.sender.hasPermission(it) } }

/**
 * What every area of the command tree shares: the arguments (a crate, a player or `all`, an amount), a sender that has to be a
 * player, and the offline lookup. An area (`PlayerCommands`, `CrateCommands`...) owns its nodes and the handlers they run.
 */
internal abstract class CommandGroup(protected val plugin: XaliCrates) {
    protected val msg get() = plugin.messageConfig.data
    protected val label get() = CratesCommand.LABEL

    // ---- Arguments

    protected fun crateArg(name: String = "crate"): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument(name, StringArgumentType.word()).suggests { _, b -> b.suggestMatching(plugin.crates.keys) }

    protected fun playerArg(name: String = "player"): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument(name, StringArgumentType.word()).suggests { ctx, b ->
            b.suggestMatching(Bukkit.getServer().visiblePlayerNames(ctx.source.sender).toList())
        }

    /** A player, or `all` for everyone online. */
    protected fun playerOrAllArg(name: String = "player"): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument(name, StringArgumentType.word()).suggests { ctx, b ->
            b.suggestMatching(listOf("all") + Bukkit.getServer().visiblePlayerNames(ctx.source.sender))
        }

    protected fun amountArg(name: String = "amount"): RequiredArgumentBuilder<CommandSourceStack, Int> =
        Commands.argument(name, IntegerArgumentType.integer(1))

    /**
     * Suggests tokens for the last space-separated word inside a `greedyString` argument,
     * shifting the suggestion range so the client replaces only the word being typed.
     */
    protected fun SuggestionsBuilder.suggestLastToken(
        candidates: (prior: List<String>) -> Collection<String>,
    ): CompletableFuture<Suggestions> {
        val raw = remaining
        val lastSpace = raw.lastIndexOf(' ')
        val prior = if (lastSpace < 0) emptyList() else raw.substring(0, lastSpace).trim().split(WHITESPACE).filter { it.isNotEmpty() }
        val sub = if (lastSpace < 0) this else createOffset(start + lastSpace + 1)
        return sub.suggestMatching(candidates(prior))
    }

    protected fun str(ctx: CommandContext<CommandSourceStack>, name: String): String = ctx.getArgument(name, String::class.java)
    protected fun num(ctx: CommandContext<CommandSourceStack>, name: String): Int = ctx.getArgument(name, Int::class.java)

    // ---- Execution

    protected fun run(ctx: CommandContext<CommandSourceStack>, block: (CommandSender) -> Unit): Int {
        block(ctx.source.sender)
        return Command.SINGLE_SUCCESS
    }

    protected fun withPlayer(sender: CommandSender, block: (Player) -> Unit) {
        if (sender !is Player) {
            sender fail msg.commands.playerOnly
            return
        }
        block(sender)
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
