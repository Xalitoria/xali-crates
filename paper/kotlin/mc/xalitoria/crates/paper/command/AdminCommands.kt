package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.message.pass
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.send
import com.xalitoria.util.message.warn
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.model.ConfigProblem
import org.bukkit.command.CommandSender

/** The plugin itself: configuration problems, reload, debug logging and the ambient particles. */
internal class AdminCommands(plugin: XaliCrates) : CommandGroup(plugin) {
    fun nodes(): List<LiteralArgumentBuilder<CommandSourceStack>> = [
        Commands.literal("errors").permission(Permissions.ADMIN).executes { run(it) { sender -> showProblems(sender) } },
        Commands.literal("reload").permission(Permissions.ADMIN).executes { run(it) { sender -> doReload(sender) } },
        Commands.literal("debug").permission(Permissions.ADMIN)
            .executes { run(it) { sender -> sender send msg.commands.debug.get(plugin.toggleDebug()) } },
        Commands.literal("particles").permission(Permissions.ADMIN)
            .executes {
                run(it) { sender ->
                    plugin.placed.particlesEnabled = !plugin.placed.particlesEnabled
                    sender send msg.commands.particles.get(plugin.placed.particlesEnabled)
                }
            },
    ]

    // ---- Handlers

    private fun showProblems(sender: CommandSender) {
        val problems = plugin.problems
        if (problems.isEmpty()) {
            sender send msg.admin.errorsNone
            return
        }
        sender send msg.admin.errorsHeader
        for ([source, list] in problems) {
            for (p in list) {
                val color = if (p.severity == ConfigProblem.Severity.ERROR) "&cERROR" else "&eWARN"
                sender send "$color &f$source &7(${p.path}): &r${p.message}"
            }
        }
    }

    private fun doReload(sender: CommandSender) {
        try {
            val [cratesCount, animsCount] = plugin.reload()
            sender pass msg.commands.reload(cratesCount, animsCount)
            if (plugin.problems.isNotEmpty()) {
                sender warn "Found problems in ${plugin.problems.size} file(s). Run /$label errors for details."
            }
        } catch (e: Exception) {
            sender fail msg.commands.reloadFailed(e.message ?: e::class.simpleName.orEmpty())
        }
    }

    // ---- Argument helpers
}
