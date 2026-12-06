package mc.xalitoria.crates.paper.command

import com.xalitoria.util.bukkit.runOwned
import com.xalitoria.util.message.verbatim
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.send
import com.xalitoria.util.message.toComponent
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.editor.PendingEdits
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

/** The editors: the in-game one, the web editor (`web`, `share`) and the edits a shared link holds for approval (`edits`). */
internal class EditorCommands(plugin: XaliCrates) : CommandGroup(plugin) {
    fun nodes(): List<LiteralArgumentBuilder<CommandSourceStack>> = [editorNode(), webNode(), shareNode(), editsNode()]

    private fun editorNode(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal("editor")
        .permission(Permissions.ADMIN_EDIT)
        .executes { run(it) { sender -> withPlayer(sender) { p -> plugin.editorGui.openCrateList(p) } } }
        .then(crateArg().executes { run(it) { sender -> withPlayer(sender) { p -> openInGameEditor(p, str(it, "crate")) } } })

    private fun webNode(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal("web")
        .permission(Permissions.ADMIN_EDIT)
        .executes { run(it) { sender -> plugin.startWebEditor(sender, initialCrate = null, autoReload = false) } }
        .then(Commands.literal("stop").executes { run(it) { sender -> stopWebSessions(sender, shared = false) } })
        .then(
            Commands.literal("auto-reload")
                .executes { run(it) { sender -> plugin.startWebEditor(sender, initialCrate = null, autoReload = true) } }
                .then(crateArg().executes { run(it) { sender -> plugin.startWebEditor(sender, initialCrate = str(it, "crate"), autoReload = true) } }),
        )
        .then(
            crateArg()
                .executes { run(it) { sender -> plugin.startWebEditor(sender, initialCrate = str(it, "crate"), autoReload = false) } }
                .then(
                    Commands.literal("auto-reload")
                        .executes { run(it) { sender -> plugin.startWebEditor(sender, initialCrate = str(it, "crate"), autoReload = true) } },
                ),
        )

    private fun shareNode(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal("share")
        .permission(Permissions.ADMIN_EDIT)
        .executes { run(it) { sender -> plugin.startSharedWebEditor(sender, initialCrate = null, readOnly = false) } }
        .then(Commands.literal("stop").executes { run(it) { sender -> stopWebSessions(sender, shared = true) } })
        .then(
            Commands.literal("readonly")
                .executes { run(it) { sender -> plugin.startSharedWebEditor(sender, initialCrate = null, readOnly = true) } }
                .then(crateArg().executes { run(it) { sender -> plugin.startSharedWebEditor(sender, initialCrate = str(it, "crate"), readOnly = true) } }),
        )
        .then(
            crateArg()
                .executes { run(it) { sender -> plugin.startSharedWebEditor(sender, initialCrate = str(it, "crate"), readOnly = false) } }
                .then(
                    Commands.literal("readonly")
                        .executes { run(it) { sender -> plugin.startSharedWebEditor(sender, initialCrate = str(it, "crate"), readOnly = true) } },
                ),
        )

    private fun editsNode(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal("edits")
        .permission(Permissions.ADMIN_EDIT)
        .executes { run(it) { sender -> listPendingEdits(sender) } }
        .then(Commands.literal("inspect").then(amountArg("id").executes { run(it) { sender -> inspectPendingEdit(sender, num(it, "id")) } }))
        .then(Commands.literal("apply").then(amountArg("id").executes { run(it) { sender -> applyPendingEdit(sender, num(it, "id")) } }))
        .then(Commands.literal("drop").then(amountArg("id").executes { run(it) { sender -> dropPendingEdit(sender, num(it, "id")) } }))

    // ---- Handlers

    private fun openInGameEditor(player: Player, crateId: String) {
        val id = crateId.lowercase()
        if (id !in plugin.crates) {
            player fail msg.commands.unknownCrate(plugin.filler, crateId)
            return
        }
        plugin.editorGui.openCrateDetail(player, id)
    }

    private fun stopWebSessions(sender: CommandSender, shared: Boolean) {
        val owner = if (sender is Player && !sender.hasPermission(Permissions.ADMIN)) sender.name else null
        plugin.server.asyncScheduler.runNow(plugin) {
            val stopped = plugin.stopWebSessions(owner, shared)
            sender.runOwned(plugin) {
                sender send if (stopped == 0) msg.editor.webStoppedNone else msg.editor.webStopped(plugin.filler, stopped)
            }
        }
    }

    private fun listPendingEdits(sender: CommandSender) {
        val edits = plugin.pendingEdits.list()
        if (edits.isEmpty()) {
            sender send msg.editor.pendingNone
            return
        }
        sender send "{#a0a>}&lXALI{#fff<}&f&lCRATES &7> &dPending Edits"
        for (edit in edits) {
            val target = "${edit.kind.name.lowercase()}/${edit.name}"
            val warnNote = if (edit.problems.isEmpty()) "&a0 issues" else "&e${edit.problems.size} warning(s)"
            val privNote = if (edit.privilegedTotal == 0) "" else " &c[${edit.privilegedTotal} privileged cmd(s)]"
            val ipNote = edit.clientIp?.let { " &8(${it.verbatim()})" } ?: ""
            val comp = "&d#${edit.id} &f${target.verbatim()} &7from &f${edit.from.verbatim()}$ipNote &8(${edit.reason.verbatim()}, $warnNote&8)$privNote ".toComponent()
                .append(
                    "&b[Inspect]".toComponent()
                        .clickEvent(ClickEvent.runCommand("/$label edits inspect ${edit.id}"))
                        .hoverEvent(HoverEvent.showText("&bClick to inspect #${edit.id}".toComponent())),
                )
                .append(" ".toComponent())
                .append(
                    "&a[Apply]".toComponent()
                        .clickEvent(ClickEvent.runCommand("/$label edits apply ${edit.id}"))
                        .hoverEvent(HoverEvent.showText("&aClick to apply #${edit.id}".toComponent())),
                )
                .append(" ".toComponent())
                .append(
                    "&c[Drop]".toComponent()
                        .clickEvent(ClickEvent.runCommand("/$label edits drop ${edit.id}"))
                        .hoverEvent(HoverEvent.showText("&cClick to discard #${edit.id}".toComponent())),
                )
            sender.sendMessage(comp)
        }
    }

    private fun inspectPendingEdit(sender: CommandSender, id: Int) {
        val edit = plugin.pendingEdits.peek(id) ?: run {
            sender fail msg.editor.pendingNotFound(plugin.filler, id)
            return
        }
        val target = "${edit.kind.name.lowercase()}/${edit.name}"
        sender send "{#a0a>}&lXALI{#fff<}&f&lCRATES &7> &dPending Edit #${edit.id} &7(${target.verbatim()})"
        sender send "&7From: &f${edit.from.verbatim()} &8| &7IP: &f${(edit.clientIp ?: "unknown").verbatim()} &8| &7Reason: &e${edit.reason.verbatim()}"
        if (edit.privilegedTotal == 0) {
            sender send "&aNo privileged commands or raw item blobs in this edit."
        } else {
            val suffix = if (edit.privilegedTotal > edit.privileged.size) " (showing first ${edit.privileged.size})" else ""
            sender send "&cPrivileged commands / item blobs (${edit.privilegedTotal})$suffix:"
            for (cmd in edit.privileged) {
                sender send "  &c- &f${cmd.verbatim()}"
            }
        }
        if (edit.problems.isNotEmpty()) {
            sender send "&eWarnings (${edit.problems.size}):"
            for (p in edit.problems.take(10)) sender send "  &e- &7${p.verbatim()}"
        }
    }

    private fun applyPendingEdit(sender: CommandSender, id: Int) {
        val edit = plugin.pendingEdits.take(id) ?: run {
            sender fail msg.editor.pendingNotFound(plugin.filler, id)
            return
        }
        val target = "${edit.kind.name.lowercase()}/${edit.name}"
        when (edit.kind) {
            PendingEdits.Kind.CRATE -> edit.crate?.let { plugin.editorFiles.saveCrate(edit.name, it) }
            PendingEdits.Kind.ANIMATION -> edit.animation?.let { plugin.editorFiles.saveAnimation(edit.name, it) }
        }
        plugin.reload()
        sender send msg.editor.pendingApplied(plugin.filler, edit.id, target)
    }

    private fun dropPendingEdit(sender: CommandSender, id: Int) {
        val edit = plugin.pendingEdits.take(id) ?: run {
            sender fail msg.editor.pendingNotFound(plugin.filler, id)
            return
        }
        sender send msg.editor.pendingDropped(plugin.filler, edit.id)
    }
}
