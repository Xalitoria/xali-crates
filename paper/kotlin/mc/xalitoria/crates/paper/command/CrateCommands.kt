package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.arguments.IntegerArgumentType
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.bukkit.suggestMatching
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.pass
import com.xalitoria.util.message.send
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.service.CrateRegistry
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player

/**
 * Staff commands whose subject is a crate, in the order a sentence reads: `crate <crate> <verb>`, plus `crate list` and the
 * crates that stand in the world (`placed`).
 */
internal class CrateCommands(plugin: XaliCrates) : CommandGroup(plugin) {
    /** `/xalicrates crate list` and `crate <crate> info|enable|disable|open|place`. */
    fun crateNode(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal("crate")
        .permission(Permissions.ADMIN, Permissions.ADMIN_EDIT)
        .then(Commands.literal("list").permission(Permissions.ADMIN).executes { run(it) { sender -> listCrates(sender) } })
        .then(
            crateArg()
                .then(Commands.literal("info").permission(Permissions.ADMIN).executes { run(it) { sender -> crateInfo(sender, str(it, "crate")) } })
                .then(Commands.literal("enable").permission(Permissions.ADMIN).executes { run(it) { sender -> setCrateEnabled(sender, str(it, "crate"), true) } })
                .then(Commands.literal("disable").permission(Permissions.ADMIN).executes { run(it) { sender -> setCrateEnabled(sender, str(it, "crate"), false) } })
                .then(
                    Commands.literal("open").permission(Permissions.ADMIN)
                        .executes { run(it) { sender -> withPlayer(sender) { p -> plugin.openService.open(p, str(it, "crate"), null, force = false, virtual = true) } } }
                        .then(
                            playerOrAllArg()
                                .executes { run(it) { sender -> openForTarget(sender, str(it, "crate"), str(it, "player"), force = false) } }
                                .then(
                                    Commands.literal("force")
                                        .executes { run(it) { sender -> openForTarget(sender, str(it, "crate"), str(it, "player"), force = true) } },
                                ),
                        ),
                )
                .then(
                    Commands.literal("place").permission(Permissions.ADMIN_EDIT)
                        .executes { run(it) { sender -> withPlayer(sender) { p -> setCrateHere(p, str(it, "crate")) } } }
                        .then(
                            Commands.argument("world", StringArgumentType.word())
                                .suggests { _, b -> b.suggestMatching(Bukkit.getWorlds().map { it.name }) }
                                .then(
                                    Commands.argument("x", IntegerArgumentType.integer())
                                        .then(
                                            Commands.argument("y", IntegerArgumentType.integer())
                                                .then(
                                                    Commands.argument("z", IntegerArgumentType.integer())
                                                        .executes {
                                                            run(it) { sender ->
                                                                spawnCrateAt(sender, str(it, "crate"), str(it, "world"), num(it, "x"), num(it, "y"), num(it, "z"))
                                                            }
                                                        },
                                                ),
                                        ),
                                ),
                        ),
                ),
        )

    /** `/xalicrates placed remove` (the one in sight) and `placed clear <crate>` (every one of a crate). */
    fun placedNode(): LiteralArgumentBuilder<CommandSourceStack> = Commands.literal("placed")
        .permission(Permissions.ADMIN_EDIT)
        .then(Commands.literal("remove").executes { run(it) { sender -> withPlayer(sender) { p -> deleteTargetCrate(p) } } })
        .then(Commands.literal("clear").then(crateArg().executes { run(it) { sender -> deleteAllPlaced(sender, str(it, "crate")) } }))

    // ---- Handlers

    private fun listCrates(sender: CommandSender) {
        sender send msg.admin.listHeader
        for ([id, crate] in plugin.crates.toSortedMap()) {
            val state = if (crate.enabled) "&aenabled" else "&cdisabled"
            sender send msg.admin.listEntry(id, state, crate.rewards.size, plugin.placed.countOf(id))
        }
    }

    private fun crateInfo(sender: CommandSender, crateId: String) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: run {
            sender fail msg.commands.unknownCrate(crateId)
            return
        }
        sender send "{#a0a>}&lXALI{#fff<}&f&lCRATES &7> &d$id"
        sender send "&7Display: &r${plugin.displayNameOf(id, crate)} &8(${if (crate.enabled) "&aenabled" else "&cdisabled"}&8)"
        sender send "&7Obtain: &f${crate.obtain.name} &8| &7Animation: &f${crate.opening.animation} &8| &7Multi-crate: &f${crate.isMultiCrate}"
        sender send "&7Key required: &f${crate.key.required} &8| &7Cost: &f${crate.cost.amount} &8| &7Cooldown: &f${crate.cooldown.duration}"
        sender send "&7Rewards: &f${crate.rewards.size} &8| &7Tiers: &f${crate.tiers.size} &8| &7Placed: &f${plugin.placed.countOf(id)}"
    }

    /** The emergency switch: takes effect in memory at once (no reload, so no hologram flicker) and is then saved to the crate's file. */
    private fun setCrateEnabled(sender: CommandSender, crateId: String, enabled: Boolean) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id]
        if (crate == null) {
            sender fail msg.commands.unknownCrate(id)
            return
        }
        val display = plugin.displayNameOf(id, crate)
        if (crate.enabled == enabled) {
            sender send msg.admin.crateAlready(display, if (enabled) "&aenabled" else "&cdisabled")
            return
        }
        val updated = crate.copy(enabled = enabled)
        plugin.crates = plugin.crates + (id to updated)
        try {
            CrateRegistry.saveCrate(plugin.dataPath.resolve("crates"), id, updated)
        } catch (e: Exception) {
            sender fail msg.admin.crateNotSaved(id, e.message ?: e::class.simpleName.orEmpty())
        }
        plugin.logger.info("${sender.name} ${if (enabled) "enabled" else "disabled"} crate $id")
        sender send if (enabled) msg.admin.crateEnabled(display) else msg.admin.crateDisabled(display)
    }

    private fun openForTarget(sender: CommandSender, crateId: String, target: String, force: Boolean) {
        val id = crateId.lowercase()
        if (id !in plugin.crates) {
            sender fail msg.commands.unknownCrate(crateId)
            return
        }
        val targets = if (target.equals("all", ignoreCase = true)) {
            Bukkit.getOnlinePlayers().toList()
        } else {
            val p = Bukkit.getPlayerExact(target) ?: run {
                sender fail msg.commands.playerNotFound(target)
                return
            }
            listOf(p)
        }
        for (p in targets) {
            p.runTask(plugin) { plugin.openService.open(p, id, null, force = force, virtual = true) }
        }
        sender pass "Opening $id for ${targets.size} player(s)."
    }

    private fun setCrateHere(player: Player, crateId: String) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: run {
            player fail msg.commands.unknownCrate(crateId)
            return
        }
        val block = player.getTargetBlockExact(6) ?: run {
            player send msg.admin.noCrateTargeted
            return
        }
        plugin.placed.place(block.location, id, setBlock = false)
        player send msg.crate.placedSuccess(plugin.displayNameOf(id, crate), "${block.x}, ${block.y}, ${block.z}")
    }

    private fun spawnCrateAt(sender: CommandSender, crateId: String, worldName: String, x: Int, y: Int, z: Int) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: run {
            sender fail msg.commands.unknownCrate(crateId)
            return
        }
        val world = Bukkit.getWorld(worldName) ?: run {
            sender fail "Unknown world '$worldName'."
            return
        }
        val loc = Location(world, x.toDouble(), y.toDouble(), z.toDouble())
        plugin.placed.place(loc, id, setBlock = true)
        sender send msg.crate.placedSuccess(plugin.displayNameOf(id, crate), "$worldName $x, $y, $z")
    }

    private fun deleteTargetCrate(player: Player) {
        val block = player.getTargetBlockExact(6) ?: run {
            player send msg.admin.noCrateTargeted
            return
        }
        val removed = plugin.placed.removeAt(block.location, clearBlock = false) ?: run {
            player send msg.admin.notAPlacedCrate
            return
        }
        val display = plugin.crates[removed.crateId]?.let { plugin.displayNameOf(removed.crateId, it) } ?: removed.crateId
        player send msg.crate.removedSuccess(display)
    }

    private fun deleteAllPlaced(sender: CommandSender, crateId: String) {
        val id = crateId.lowercase()
        val count = plugin.placed.removeAllOf(id, clearBlock = false)
        val display = plugin.crates[id]?.let { plugin.displayNameOf(id, it) } ?: id
        sender send msg.admin.deletedAll(count, display)
    }
}
