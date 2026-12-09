package mc.xalitoria.crates.paper.command

import com.xalitoria.util.message.verbatim
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.bukkit.runOwned
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.bukkit.suggestMatching
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.info
import com.xalitoria.util.message.pass
import com.xalitoria.util.message.send
import com.xalitoria.util.message.warn
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.model.ConfigProblem
import mc.xalitoria.crates.paper.external.ShippedMenus
import mc.xalitoria.crates.paper.service.CrateRegistry
import org.bukkit.command.CommandSender

/** The plugin itself: configuration problems, reload, debug logging and the ambient particles. */
internal class AdminCommands(plugin: XaliCrates) : CommandGroup(plugin) {
    fun nodes(): List<LiteralArgumentBuilder<CommandSourceStack>> = [
        Commands.literal("errors").permission(Permissions.ADMIN).executes { run(it) { sender -> showProblems(sender) } },
        Commands.literal("reload").permission(Permissions.ADMIN).executes { run(it) { sender -> doReload(sender) } },
        Commands.literal("menus").permission(Permissions.ADMIN).then(
            Commands.literal("reset")
                .executes { run(it) { sender -> resetMenus(sender, null) } }
                .then(
                    Commands.argument("menu", StringArgumentType.word())
                        .suggests { _, b -> b.suggestMatching(ShippedMenus.NAMES) }
                        .executes { run(it) { sender -> resetMenus(sender, str(it, "menu")) } },
                ),
        ),
        Commands.literal("animations").permission(Permissions.ADMIN).then(
            Commands.literal("reset")
                .executes { run(it) { sender -> resetAnimations(sender, null) } }
                .then(
                    Commands.argument("animation", StringArgumentType.word())
                        .suggests { _, b -> b.suggestMatching(CrateRegistry.DEFAULT_ANIMATION_NAMES) }
                        .executes { run(it) { sender -> resetAnimations(sender, str(it, "animation")) } },
                ),
        ),
        Commands.literal("debug").permission(Permissions.ADMIN)
            .executes { run(it) { sender -> sender send msg.commands.debug.get(plugin.toggleDebug()) } }
            .then(Commands.literal("on").executes { run(it) { sender -> sender send msg.commands.debug.get(plugin.setDebug(true)) } })
            .then(Commands.literal("off").executes { run(it) { sender -> sender send msg.commands.debug.get(plugin.setDebug(false)) } }),
        Commands.literal("particles").permission(Permissions.ADMIN)
            .executes { run(it) { sender -> setParticles(sender, !plugin.placed.particlesEnabled) } }
            .then(Commands.literal("on").executes { run(it) { sender -> setParticles(sender, true) } })
            .then(Commands.literal("off").executes { run(it) { sender -> setParticles(sender, false) } }),
    ]

    // ---- Handlers

    private fun setParticles(sender: CommandSender, enabled: Boolean) {
        plugin.placed.particlesEnabled = enabled
        sender send msg.commands.particles.get(enabled)
    }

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
                sender send "$color &f${source.verbatim()} &7(${p.path.verbatim()}): &r${p.message.verbatim()}"
            }
        }
    }

    private fun doReload(sender: CommandSender) {
        try {
            val [cratesCount, animsCount] = plugin.reload()
            sender pass msg.commands.reload(plugin.filler, cratesCount, animsCount)
            if (plugin.problems.isNotEmpty()) {
                sender warn msg.commands.reloadProblems(plugin.filler, plugin.problems.size, label)
            }
        } catch (e: Exception) {
            sender fail msg.commands.reloadFailed(plugin.filler, e.message ?: e::class.simpleName.orEmpty())
        }
    }

    /** Puts the shipped menu [name], or every one, back over what is in the plugin's folder, and has XaliMenu read the menus again. */
    private fun resetMenus(sender: CommandSender, name: String?) {
        val menu = name?.let { ShippedMenus.current(it.lowercase()) }
        if (menu != null && menu !in ShippedMenus.NAMES) {
            sender fail msg.commands.menusUnknown(plugin.filler, name, ShippedMenus.NAMES.joinToString())
            return
        }
        val written = plugin.menuHook.resetMenus(menu)
        // Registering the folder again is what has XaliMenu read it, which it does on the global thread. With nothing written
        // too: what XaliMenu has loaded may be older than the files.
        plugin.runTask {
            plugin.menuHook.registerMenus()
            sender.runOwned(plugin) {
                if (written.isEmpty()) sender info msg.commands.menusCurrent
                else sender pass msg.commands.menusReset(plugin.filler, written.joinToString())
            }
        }
    }

    /** Restores default animation file [name] (or all shipped defaults) in `animations/`, keeping any prior file as `.yml.bak`. */
    private fun resetAnimations(sender: CommandSender, name: String?) {
        val anim = name?.lowercase()
        if (anim != null && anim !in CrateRegistry.DEFAULT_ANIMATION_NAMES) {
            sender fail msg.commands.animationsUnknown(plugin.filler, name, CrateRegistry.DEFAULT_ANIMATION_NAMES.joinToString())
            return
        }
        val written = CrateRegistry.writeDefaultAnimations(
            animsDir = plugin.dataPath.resolve("animations"),
            only = anim,
            replace = true,
        )
        plugin.reload()
        if (written.isEmpty()) sender info msg.commands.animationsCurrent
        else sender pass msg.commands.animationsReset(plugin.filler, written.joinToString())
    }

    // ---- Argument helpers
}
