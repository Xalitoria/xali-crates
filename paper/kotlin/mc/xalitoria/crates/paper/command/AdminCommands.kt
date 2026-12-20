package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.paper.runOwned
import com.xalitoria.util.paper.runTask
import com.xalitoria.util.paper.suggestMatching
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.info
import com.xalitoria.util.message.pass
import com.xalitoria.util.message.send
import com.xalitoria.util.strings.verbatim
import com.xalitoria.util.message.warn
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands.argument
import io.papermc.paper.command.brigadier.Commands.literal
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.model.ConfigProblem.Severity
import mc.xalitoria.crates.paper.extension.CrateExtensions.State
import mc.xalitoria.crates.paper.external.ShippedMenus
import mc.xalitoria.crates.paper.service.CrateRegistry
import org.bukkit.command.CommandSender

/** The plugin itself: configuration problems, reload, debug logging and the ambient particles. */
internal class AdminCommands(plugin: XaliCrates) : CommandGroup(plugin) {
    fun nodes(): List<LiteralArgumentBuilder<CommandSourceStack>> = [
        literal("errors").permission(Permissions.ADMIN).executor { showProblems(it) },
        literal("reload").permission(Permissions.ADMIN).executor { doReload(it) },
        literal("menus").permission(Permissions.ADMIN)
            .then(literal("reset")
                .executor { resetMenus(it, null) }
                .then(argument("menu", StringArgumentType.word())
                    .suggests { _, b -> b.suggestMatching(ShippedMenus.NAMES) }
                    .executor { resetMenus(it, str("menu")) }
                )
            ),
        literal("animations").permission(Permissions.ADMIN)
            .then(literal("reset")
                .executor { resetAnimations(it, null) }
                .then(argument("animation", StringArgumentType.word())
                    .suggests { _, b -> b.suggestMatching(CrateRegistry.DEFAULT_ANIMATION_NAMES) }
                    .executor { resetAnimations(it, str("animation")) }
                )
            ),
        literal("extensions").permission(Permissions.ADMIN)
            .executor { listExtensions(it) }
            .then(literal("list").executor { listExtensions(it) })
            .then(literal("info")
                .then(argument("extension", StringArgumentType.word())
                    .suggests { _, b -> b.suggestMatching(plugin.extensions.entries.map { it.identifier }) }
                    .executor { extensionInfo(it, str("extension")) }
                )
            )
            .then(literal("reload").executor { reloadExtensions(it) }),
        literal("debug").permission(Permissions.ADMIN)
            .executor { it send msg.commands.debug.get(plugin.toggleDebug()) }
            .then(literal("on").executor { it send msg.commands.debug.get(plugin.setDebug(true)) })
            .then(literal("off").executor { it send msg.commands.debug.get(plugin.setDebug(false)) }),
        literal("particles").permission(Permissions.ADMIN)
            .executor { setParticles(it, !plugin.placed.particlesEnabled) }
            .then(literal("on").executor { setParticles(it, true) })
            .then(literal("off").executor { setParticles(it, false) }),
    ]

    // ---- Handlers

    private fun setParticles(sender: CommandSender, enabled: Boolean) {
        plugin.placed.particlesEnabled = enabled
        sender send msg.commands.particles.get(enabled)
    }

    private fun showProblems(sender: CommandSender) {
        val problems = plugin.problems
        if (problems.isEmpty()) return sender send msg.admin.errorsNone
        sender send msg.admin.errorsHeader
        for ([source, list] in problems) {
            for (p in list) {
                val color = if (p.severity == Severity.ERROR) "&cERROR" else "&eWARN"
                sender send "$color &f${source.verbatim()} &7(${p.path.verbatim()}): &r${p.message.verbatim()}"
            }
        }
    }

    private fun doReload(sender: CommandSender) {
        plugin.runTask {
            try {
                val [cratesCount, animsCount] = plugin.reload()
                val problemCount = plugin.problems.size
                sender.runOwned(plugin) {
                    sender pass msg.commands.reload(plugin.filler, cratesCount, animsCount)
                    if (problemCount > 0) sender warn msg.commands.reloadProblems(plugin.filler, problemCount, label)
                }
            } catch (e: Exception) {
                val reason = e.message ?: e::class.simpleName.orEmpty()
                sender.runOwned(plugin) { sender fail msg.commands.reloadFailed(plugin.filler, reason) }
            }
        }
    }

    /** Puts the shipped menu [name], or every one, back over what is in the plugin's folder, and has XaliMenu read the menus again. */
    private fun resetMenus(sender: CommandSender, name: String?) {
        val menu = name?.let { ShippedMenus.current(it.lowercase()) }
        if (menu != null && menu !in ShippedMenus.NAMES) {
            return sender fail msg.commands.menusUnknown(plugin.filler, name, ShippedMenus.NAMES.joinToString())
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
            return sender fail msg.commands.animationsUnknown(plugin.filler, name, CrateRegistry.DEFAULT_ANIMATION_NAMES.joinToString())
        }
        val written = CrateRegistry.writeDefaultAnimations(
            animsDir = plugin.dataPath.resolve("animations"),
            only = anim,
            replace = true,
        )
        plugin.runTask {
            plugin.reload()
            sender.runOwned(plugin) {
                if (written.isEmpty()) sender info msg.commands.animationsCurrent
                else sender pass msg.commands.animationsReset(plugin.filler, written.joinToString())
            }
        }
    }

    private fun stateText(state: State): String = when (state) {
        State.Registered -> msg.extensions.stateRegistered
        is State.Waiting -> msg.extensions.stateWaiting(plugin.filler, state.plugins.joinToString())
        State.Skipped -> msg.extensions.stateSkipped
        is State.Failed -> msg.extensions.stateFailed(plugin.filler, state.reason)
    }

    private fun listExtensions(sender: CommandSender) {
        val entries = plugin.extensions.entries
        val problems = plugin.extensions.problems
        if (entries.isEmpty() && problems.isEmpty()) return sender info msg.extensions.none
        sender info msg.extensions.header(plugin.filler, entries.size)
        for (entry in entries) sender info msg.extensions.line(plugin.filler, entry.identifier, entry.version, entry.author, stateText(entry.state))
        for ([file, reason] in problems) sender warn msg.extensions.problem(plugin.filler, file, reason)
    }

    private fun extensionInfo(sender: CommandSender, id: String) {
        val entry = plugin.extensions.find(id) ?: return sender fail msg.extensions.unknown(plugin.filler, id)
        sender info msg.extensions.infoHeader(plugin.filler, entry.identifier, entry.version, entry.author)
        sender info msg.extensions.infoLine(plugin.filler, "file", entry.file.fileName.toString().verbatim())
        sender info msg.extensions.infoLine(plugin.filler, "state", stateText(entry.state))
        val required = runCatching { entry.extension?.requiredPlugins.orEmpty() }.getOrDefault([])
        if (required.isNotEmpty()) sender info msg.extensions.infoLine(plugin.filler, "requires", required.joinToString().verbatim())
        val added = plugin.extensions.added(entry)
        sender info msg.extensions.infoLine(
            plugin.filler,
            "adds",
            if (added.isEmpty()) msg.extensions.addedNone else added.joinToString().verbatim(),
        )
    }

    private fun reloadExtensions(sender: CommandSender) {
        plugin.server.globalRegionScheduler.run(plugin) {
            plugin.animations.finishAllOnReload()
            plugin.extensions.unload()
            val registered = plugin.extensions.load()
            plugin.reload()
            sender.runOwned(plugin) {
                sender pass msg.extensions.reloaded(plugin.filler, registered, plugin.extensions.entries.size, plugin.extensions.problems.size)
            }
        }
    }
}
