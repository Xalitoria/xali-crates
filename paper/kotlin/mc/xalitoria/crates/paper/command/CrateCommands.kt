package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.send
import com.xalitoria.util.paper.runOwned
import com.xalitoria.util.paper.runTask
import com.xalitoria.util.paper.suggestLastToken
import com.xalitoria.util.paper.suggestMatching
import com.xalitoria.util.paper.visiblePlayerNames
import com.xalitoria.util.strings.Heading
import com.xalitoria.util.strings.verbatim
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands.argument
import io.papermc.paper.command.brigadier.Commands.literal
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.GiveItemConfig
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.gui.GuiGuard
import mc.xalitoria.crates.paper.gui.editor.CrateEditorManager
import mc.xalitoria.crates.paper.service.CrateRegistry
import mc.xalitoria.crates.paper.service.CrateSave
import mc.xalitoria.crates.paper.service.ItemProtectionRules
import net.xalitoria.crates.CrateRemoveReason
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

/** Parsed modifiers for `/xalicrates open <crate> [player|all] [force] [-s|-silent]`. */
internal data class OpenOptions(
    val target: String? = null,
    val force: Boolean = false,
    val silent: Boolean = false,
) {
    /** Parse outcome for [OpenOptions.parse]. */
    sealed interface Result {
        /** Valid parsed [options]. */
        data class Ok(val options: OpenOptions) : Result

        /** Parse failure with player-facing [message]. */
        data class Invalid(val message: String) : Result
    }

    companion object {
        fun parse(raw: String): Result {
            var target: String? = null
            var force = false
            var silent = false
            for (token in raw.trim().split(CommandGroup.WHITESPACE).filter { it.isNotEmpty() }) {
                val lower = token.lowercase()
                when {
                    lower == "force" -> force = true
                    CommandGroup.isSilentFlag(lower) -> silent = true
                    target == null -> target = token
                    else -> return Result.Invalid("Unknown option '$token'. Use [player|all] [force] [-s|-silent].")
                }
            }
            return Result.Ok(OpenOptions(target = target, force = force, silent = silent))
        }

        fun suggestions(prior: List<String>, playerNames: Collection<String>): List<String> {
            var hasTarget = false
            var hasForce = false
            var hasSilent = false
            for (token in prior) {
                val lower = token.lowercase()
                when {
                    lower == "force" -> hasForce = true
                    CommandGroup.isSilentFlag(lower) -> hasSilent = true
                    else -> hasTarget = true
                }
            }
            return buildList {
                if (!hasTarget) {
                    add("all")
                    addAll(playerNames)
                }
                if (!hasForce) add("force")
                if (!hasSilent) {
                    add("-s")
                    add("-silent")
                }
            }
        }
    }
}

/**
 * Staff commands about crates, verb first and the crate after it: `list`, `info`, `enable`, `disable`, `open`,
 * and `set` / `unset` for the crates that stand in the world.
 */
internal class CrateCommands(plugin: XaliCrates) : CommandGroup(plugin) {
    private companion object {
        const val DEFAULT_WEIGHT = 10
    }

    /** `/xalicrates list`, `info <crate>`, `enable <crate>`, `disable <crate>`, `open <crate> [player|all] [force] [-s|-silent]`, `set <crate> [<world> <x> <y> <z>]` and `unset [all <crate>]`. */
    fun nodes(): List<LiteralArgumentBuilder<CommandSourceStack>> = [
        literal("list").permission(Permissions.ADMIN).executor { listCrates(it) },
        literal("info").permission(Permissions.ADMIN)
            .then(crateArg().executor { crateInfo(it, str("crate")) }),
        literal("enable").permission(Permissions.ADMIN)
            .then(crateArg().executor { setCrateEnabled(it, str("crate"), true) }),
        literal("disable").permission(Permissions.ADMIN)
            .then(crateArg().executor { setCrateEnabled(it, str("crate"), false) }),
        literal("open").permission(Permissions.ADMIN)
            .then(crateArg()
                .executor { handleOpen(it, str("crate"), "") }
                .then(argument("options", StringArgumentType.greedyString())
                    .suggests { ctx, b ->
                        val players = Bukkit.getServer().visiblePlayerNames(ctx.source.sender).toList()
                        b.suggestLastToken { prior -> OpenOptions.suggestions(prior, players) }
                    }
                    .executor { handleOpen(it, str("crate"), str("options")) }
                )
            ),
        literal("create").permission(Permissions.ADMIN_EDIT)
            .then(argument("id", StringArgumentType.word()).executor { createCrate(it, str("id")) }),
        literal("clone").permission(Permissions.ADMIN_EDIT)
            .then(crateArg().then(argument("id", StringArgumentType.word()).executor { cloneCrate(it, str("crate"), str("id")) })),
        literal("delete").permission(Permissions.ADMIN_EDIT)
            .then(crateArg()
                .executor { deleteCrate(it, str("crate"), confirmed = false) }
                .then(literal("confirm").executor { deleteCrate(it, str("crate"), confirmed = true) })
            ),
        literal("add").permission(Permissions.ADMIN_EDIT)
            .then(literal("reward")
                .then(crateArg()
                    .playerExecutor { addReward(it, str("crate"), DEFAULT_WEIGHT) }
                    .then(amountArg("weight").playerExecutor { addReward(it, str("crate"), num("weight")) })
                )
            ),
        literal("set").permission(Permissions.ADMIN_EDIT)
            .then(crateArg()
                .playerExecutor { setCrateHere(it, str("crate")) }
                .then(argument("world", StringArgumentType.word())
                    .suggests { _, b -> b.suggestMatching(Bukkit.getWorlds().map { it.name }) }
                    .then(argument("x", IntegerArgumentType.integer())
                        .then(argument("y", IntegerArgumentType.integer())
                            .then(argument("z", IntegerArgumentType.integer())
                                .executor { spawnCrateAt(it, str("crate"), str("world"), num("x"), num("y"), num("z")) }
                            )
                        )
                    )
                )
            ),
        literal("unset").permission(Permissions.ADMIN_EDIT)
            .playerExecutor { deleteTargetCrate(it) }
            .then(literal("all").then(crateArg().executor { deleteAllPlaced(it, str("crate")) })),
    ]

    // ---- Handlers

    private fun createCrate(sender: CommandSender, id: String) {
        val clean = id.lowercase()
        if (report(sender, id, plugin.crateStore.create(clean, CrateConfig(displayName = "&d$clean")))) {
            sender send msg.tools.created(plugin.filler, clean, label)
        }
    }

    private fun cloneCrate(sender: CommandSender, from: String, to: String) {
        val clean = to.lowercase()
        if (report(sender, to, plugin.crateStore.copy(from.lowercase(), clean))) sender send msg.tools.created(plugin.filler, clean, label)
    }

    private fun deleteCrate(sender: CommandSender, crateId: String, confirmed: Boolean) {
        val id = crateId.lowercase()
        if (CrateRegistry.crateFile(plugin.dataPath.resolve("crates"), id) == null) {
            return sender fail msg.commands.unknownCrate(plugin.filler, crateId)
        }
        if (!confirmed) return sender send msg.tools.confirmDelete(plugin.filler, id, plugin.placed.countOf(id), label)
        if (plugin.crateStore.delete(id)) {
            plugin.placed.removeAllOf(id, clearBlock = false)
            plugin.logger.info("${sender.name} deleted crate $id")
            sender send msg.editor.deleted(plugin.filler, id)
        }
    }

    private fun addReward(player: Player, crateId: String, weight: Int) {
        val id = crateId.lowercase()
        val held = player.inventory.itemInMainHand
        if (held.type.isAir || GuiGuard.isGuiItem(held)) return player fail msg.editor.holdItem
        val item = plugin.items.fromItemStack(held)
        var added = ""
        val result = plugin.crateStore.modify(id) { crate ->
            added = CrateEditorManager.freeRewardId(crate, held.type.key.key)
            crate.copy(rewards = crate.rewards + (added to RewardConfig(weight = weight.toDouble(), displayItem = item, giveItem = GiveItemConfig(enabled = true))))
        }
        if (report(player, crateId, result)) player send msg.tools.rewardAdded(plugin.filler, added, id)
    }

    /** Says why a change to a crate file did not happen; true when it did. */
    private fun report(sender: CommandSender, crateId: String, result: CrateSave): Boolean {
        when (result) {
            is CrateSave.Saved -> return true
            CrateSave.Missing -> sender fail msg.commands.unknownCrate(plugin.filler, crateId)
            CrateSave.Exists -> sender fail msg.editor.exists
            is CrateSave.BadId -> sender fail msg.editor.badInput(plugin.filler, result.id)
            is CrateSave.Unreadable -> sender fail msg.editor.unreadable(plugin.filler, result.reason)
            is CrateSave.Rejected -> sender fail msg.editor.rejected(plugin.filler, result.problems.joinToString("; "))
            is CrateSave.Failed -> sender fail msg.editor.notSaved(plugin.filler, result.reason)
        }
        return false
    }

    private fun listCrates(sender: CommandSender) {
        sender send msg.admin.listHeader
        val broken = plugin.problems.keys.filter { it.startsWith("crates/") }.map { it.removePrefix("crates/") }.filter { it !in plugin.crates }
        if (plugin.crates.isEmpty() && broken.isEmpty()) return sender send msg.admin.listEmpty
        for (id in broken.sorted()) sender send msg.tools.listBroken(plugin.filler, id)
        for ([id, crate] in plugin.crates.toSortedMap()) {
            val state = if (crate.enabled) "&aenabled" else "&cdisabled"
            val placed = plugin.placed.countOf(id)
            sender send if (crate.isMultiCrate) msg.admin.listMultiEntry(plugin.filler, id, state, placed)
            else msg.admin.listEntry(plugin.filler, id, state, crate.rewards.size, placed)
        }
    }

    private fun crateInfo(sender: CommandSender, crateId: String) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return sender fail msg.commands.unknownCrate(plugin.filler, crateId)
        val costText = if (crate.cost.amount <= 0.0) "none" else crate.cost.amount.toString()
        val cooldownText = crate.cooldown.duration.takeIf { it.isNotBlank() && it != "0s" && it != "0" } ?: "none"
        sender send "${Heading.of("CRATES")} &d${id.verbatim()}"
        sender send "&7Display: &r${plugin.displayNameOf(id, crate)} &8(${if (crate.enabled) "&aenabled" else "&cdisabled"}&8)"
        sender send "&7Obtain: &f${crate.obtain.name} &8| &7Animation: &f${crate.opening.animation.verbatim()} &8| &7Multi-crate: &f${crate.isMultiCrate}"
        val keyDetail = if (crate.key.required) {
            "true &8(&f${plugin.keys.effectiveKeySource(crate).name}&7, &f${plugin.keys.effectivePhysicalLocation(crate).name}&8)"
        } else {
            "false"
        }
        sender send "&7Key required: &f$keyDetail &8| &7Cost: &f${costText.verbatim()} &8| &7Cooldown: &f${cooldownText.verbatim()}"
        val keyProt = plugin.itemProtection.effectiveKeyProtection(crate)
        val crateProt = plugin.itemProtection.effectiveCrateProtection(crate)
        if (keyProt.anyEnabled || crateProt.anyEnabled) {
            sender send "&7Protection: &7key=&f${ItemProtectionRules.describe(keyProt).verbatim()} &8| &7crate=&f${ItemProtectionRules.describe(crateProt).verbatim()}"
        }
        sender send "&7Rewards: &f${crate.rewards.size} &8| &7Tiers: &f${crate.tiers.size} &8| &7Placed: &f${plugin.placed.countOf(id)}"
        for (problem in plugin.problems["crates/$id"].orEmpty()) sender send "&e! &7${problem.toString().verbatim()}"
    }

    /** The emergency switch: takes effect in memory at once (no reload, so no hologram flicker) and is then saved to the crate's file. */
    private fun setCrateEnabled(sender: CommandSender, crateId: String, enabled: Boolean) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return sender fail msg.commands.unknownCrate(plugin.filler, id)
        val display = plugin.displayNameOf(id, crate)
        if (crate.enabled == enabled) {
            return sender send msg.admin.crateAlready(plugin.filler, display, if (enabled) "&aenabled" else "&cdisabled")
        }
        // Off or on at once, whatever happens to the file.
        plugin.crates = plugin.crates + (id to crate.copy(enabled = enabled))
        val saved = plugin.crateStore.modify(id) { it.copy(enabled = enabled) }
        if (saved !is CrateSave.Saved) {
            val reason = when (saved) {
                is CrateSave.Unreadable -> saved.reason
                is CrateSave.Failed -> saved.reason
                is CrateSave.Rejected -> saved.problems.joinToString("; ")
                else -> "there is no file for it"
            }
            sender fail msg.admin.crateNotSaved(plugin.filler, id, reason)
        }
        plugin.logger.info("${sender.name} ${if (enabled) "enabled" else "disabled"} crate $id")
        sender send if (enabled) msg.admin.crateEnabled(plugin.filler, display) else msg.admin.crateDisabled(plugin.filler, display)
    }

    private fun handleOpen(sender: CommandSender, crateId: String, rawOptions: String) {
        val opts = when (val parsed = OpenOptions.parse(rawOptions)) {
            is OpenOptions.Result.Invalid -> return sender fail parsed.message.verbatim()
            is OpenOptions.Result.Ok -> parsed.options
        }
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return sender fail msg.commands.unknownCrate(plugin.filler, crateId)
        if (!crate.enabled) return sender send msg.crate.disabled
        val crateDisplay = plugin.displayNameOf(id, crate)

        if (opts.target == null) {
            withPlayer(sender) { p ->
                plugin.openService.open(p, id, null, force = opts.force, virtual = true, silent = opts.silent)
            }
            return
        }

        if (opts.target.equals("all", ignoreCase = true)) {
            val targets = Bukkit.getOnlinePlayers().toList()
            if (targets.isEmpty()) return sender fail msg.commands.noOnlinePlayers
            for (p in targets) p.runTask(plugin) { plugin.openService.open(p, id, null, force = opts.force, virtual = true, silent = opts.silent) }
            sender send msg.admin.openedAll(plugin.filler, crateDisplay, targets.size, opts.silent)
            return
        }

        val target = Bukkit.getPlayerExact(opts.target) ?: return sender fail msg.commands.playerNotFound(plugin.filler, opts.target)
        val self = isSelf(sender, target.uniqueId)
        target.runTask(plugin) {
            val opened = plugin.openService.open(target, id, null, force = opts.force, virtual = true, silent = opts.silent)
            if (!self) {
                sender.runOwned(plugin) {
                    if (opened) sender send msg.admin.openedFor(plugin.filler, crateDisplay, target.name, opts.silent)
                    else sender fail msg.admin.openFailed(plugin.filler, crateDisplay, target.name)
                }
            }
        }
    }

    private fun targetBlockLocation(player: Player): Location? {
        plugin.worldBridge?.targetFurnitureLocation(player, 6.0)?.let { return it }
        val block = player.getTargetBlockExact(6) ?: return null
        return plugin.worldBridge?.canonicalLocation(block.location) ?: block.location
    }

    private fun setCrateHere(player: Player, crateId: String) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return player fail msg.commands.unknownCrate(plugin.filler, crateId)
        val target = targetBlockLocation(player) ?: return player send msg.admin.noCrateTargeted
        val placed = plugin.placed.place(target, id, setBlock = false, player = player) ?: return
        player send msg.crate.placedSuccess(plugin.filler, plugin.displayNameOf(id, crate), "${placed.x}, ${placed.y}, ${placed.z}")
    }

    private fun spawnCrateAt(sender: CommandSender, crateId: String, worldName: String, x: Int, y: Int, z: Int) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return sender fail msg.commands.unknownCrate(plugin.filler, crateId)
        val world = Bukkit.getWorld(worldName) ?: return sender fail msg.commands.unknownWorld(plugin.filler, worldName)
        val loc = Location(world, x.toDouble(), y.toDouble(), z.toDouble())
        loc.runTask(plugin) {
            val placed = plugin.placed.place(loc, id, setBlock = true, player = sender as? Player) ?: return@runTask
            sender.runOwned(plugin) {
                sender send msg.crate.placedSuccess(plugin.filler, plugin.displayNameOf(id, crate), "$worldName ${placed.x}, ${placed.y}, ${placed.z}")
            }
        }
    }

    private fun deleteTargetCrate(player: Player) {
        val target = targetBlockLocation(player) ?: return player send msg.admin.noCrateTargeted
        val removed = plugin.placed.removeAt(target, clearBlock = false, player = player, reason = CrateRemoveReason.COMMAND)
            ?: return player send msg.admin.notAPlacedCrate
        val display = plugin.crates[removed.crateId]?.let { plugin.displayNameOf(removed.crateId, it) } ?: removed.crateId
        player send msg.crate.removedSuccess(plugin.filler, display)
    }

    private fun deleteAllPlaced(sender: CommandSender, crateId: String) {
        val id = crateId.lowercase()
        val count = plugin.placed.removeAllOf(id, clearBlock = false)
        if (count == 0 && id !in plugin.crates) return sender fail msg.commands.unknownCrate(plugin.filler, crateId)
        val display = plugin.crates[id]?.let { plugin.displayNameOf(id, it) } ?: id
        sender send msg.admin.deletedAll(plugin.filler, count, display)
    }
}
