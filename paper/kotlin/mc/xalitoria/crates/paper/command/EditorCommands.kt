package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.send
import com.xalitoria.util.message.toComponent
import com.xalitoria.util.paper.runOwned
import com.xalitoria.util.paper.runTask
import com.xalitoria.util.strings.verbatim
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands.literal
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.editor.PendingEdits.Kind
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.event.HoverEvent
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

/** The editors: the in-game one, the web editor (`web`, `share`) and the edits a shared link holds for approval (`edits`). */
internal class EditorCommands(plugin: XaliCrates) : CommandGroup(plugin) {
    fun nodes(): List<LiteralArgumentBuilder<CommandSourceStack>> = [
        literal("editor").permission(Permissions.ADMIN_EDIT)
            .playerExecutor { plugin.editorGui.openCrateList(it) }
            .then(crateArg().playerExecutor { player ->
                val crateId = str("crate")
                val id = crateId.lowercase()
                if (id !in plugin.crates) return@playerExecutor player fail msg.commands.unknownCrate(plugin.filler, crateId)
                plugin.editorGui.openCrateDetail(player, id)
            }),
        literal("web").permission(Permissions.ADMIN_EDIT)
            .executor { plugin.startWebEditor(it, initialCrate = null, autoReload = false) }
            .then(literal("stop").executor { stopWebSessions(it, shared = false) })
            .then(literal("auto-reload")
                .executor { plugin.startWebEditor(it, initialCrate = null, autoReload = true) }
                .then(crateArg().executor { plugin.startWebEditor(it, initialCrate = str("crate"), autoReload = true) })
            )
            .then(crateArg()
                .executor { plugin.startWebEditor(it, initialCrate = str("crate"), autoReload = false) }
                .then(literal("auto-reload").executor { plugin.startWebEditor(it, initialCrate = str("crate"), autoReload = true) })
            ),
        literal("share").permission(Permissions.ADMIN_EDIT)
            .executor { plugin.startSharedWebEditor(it, initialCrate = null, readOnly = false) }
            .then(literal("stop").executor { stopWebSessions(it, shared = true) })
            .then(literal("readonly")
                .executor { plugin.startSharedWebEditor(it, initialCrate = null, readOnly = true) }
                .then(crateArg().executor { plugin.startSharedWebEditor(it, initialCrate = str("crate"), readOnly = true) })
            )
            .then(crateArg()
                .executor { plugin.startSharedWebEditor(it, initialCrate = str("crate"), readOnly = false) }
                .then(literal("readonly").executor { plugin.startSharedWebEditor(it, initialCrate = str("crate"), readOnly = true) })
            ),
        literal("edits").permission(Permissions.ADMIN_EDIT)
            .executor { listPendingEdits(it) }
            .then(literal("inspect").then(amountArg("id").executor { inspectPendingEdit(it, num("id")) }))
            .then(literal("apply").then(amountArg("id").executor { applyPendingEdit(it, num("id")) }))
            .then(literal("drop").then(amountArg("id").executor { dropPendingEdit(it, num("id")) })),
    ]

    // ---- Handlers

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
        if (edits.isEmpty()) return sender send msg.editor.pendingNone
        sender send "{#a0a>}&lXALI{#fff<}&f&lCRATES &7> &dPending Edits"
        for (edit in edits) {
            val target = "${edit.kind.name.lowercase()}/${edit.name}"
            val warnNote = if (edit.problems.isEmpty()) "&a0 issues" else "&e${edit.problems.size} warning(s)"
            val privNote = if (edit.privilegedTotal == 0) "" else " &c[${edit.privilegedTotal} privileged cmd(s)]"
            val ipNote = edit.clientIp?.let { " &8(${it.verbatim()})" } ?: ""
            sender.sendMessage(
                "&d#${edit.id} &f${target.verbatim()} &7from &f${edit.from.verbatim()}$ipNote &8(${edit.reason.verbatim()}, $warnNote&8)$privNote ".toComponent()
                    .append(
                        "&b[Inspect]".toComponent()
                            .clickEvent(ClickEvent.runCommand("/$label edits inspect ${edit.id}"))
                            .hoverEvent(HoverEvent.showText("&bClick to inspect #${edit.id}".toComponent()))
                    )
                    .append(" ".toComponent())
                    .append(
                        "&a[Apply]".toComponent()
                            .clickEvent(ClickEvent.runCommand("/$label edits apply ${edit.id}"))
                            .hoverEvent(HoverEvent.showText("&aClick to apply #${edit.id}".toComponent()))
                    )
                    .append(" ".toComponent())
                    .append(
                        "&c[Drop]".toComponent()
                            .clickEvent(ClickEvent.runCommand("/$label edits drop ${edit.id}"))
                            .hoverEvent(HoverEvent.showText("&cClick to discard #${edit.id}".toComponent()))
                    )
            )
        }
    }

    private fun inspectPendingEdit(sender: CommandSender, id: Int) {
        val edit = plugin.pendingEdits.peek(id) ?: return sender fail msg.editor.pendingNotFound(plugin.filler, id)
        val target = "${edit.kind.name.lowercase()}/${edit.name}"
        sender send "{#a0a>}&lXALI{#fff<}&f&lCRATES &7> &dPending Edit #${edit.id} &7(${target.verbatim()})"
        sender send "&7From: &f${edit.from.verbatim()} &8| &7IP: &f${(edit.clientIp ?: "unknown").verbatim()} &8| &7Reason: &e${edit.reason.verbatim()}"
        if (edit.privilegedTotal == 0) {
            sender send "&aNo privileged commands or raw item blobs in this edit."
        } else {
            val suffix = if (edit.privilegedTotal > edit.privileged.size) " (showing first ${edit.privileged.size})" else ""
            sender send "&cPrivileged commands / item blobs (${edit.privilegedTotal})$suffix:"
            for (cmd in edit.privileged) sender send "  &c- &f${cmd.verbatim()}"
        }
        if (edit.problems.isNotEmpty()) {
            sender send "&eWarnings (${edit.problems.size}):"
            for (p in edit.problems.take(10)) sender send "  &e- &7${p.verbatim()}"
        }
    }

    private fun applyPendingEdit(sender: CommandSender, id: Int) {
        val edit = plugin.pendingEdits.take(id) ?: return sender fail msg.editor.pendingNotFound(plugin.filler, id)
        val target = "${edit.kind.name.lowercase()}/${edit.name}"
        when (edit.kind) {
            Kind.CRATE -> edit.crate?.let { plugin.editorFiles.saveCrate(edit.name, it) }
            Kind.ANIMATION -> edit.animation?.let { plugin.editorFiles.saveAnimation(edit.name, it) }
        }
        plugin.runTask {
            plugin.reload()
            sender.runOwned(plugin) { sender send msg.editor.pendingApplied(plugin.filler, edit.id, target) }
        }
    }

    private fun dropPendingEdit(sender: CommandSender, id: Int) {
        val edit = plugin.pendingEdits.take(id) ?: return sender fail msg.editor.pendingNotFound(plugin.filler, id)
        sender send msg.editor.pendingDropped(plugin.filler, edit.id)
    }
}
