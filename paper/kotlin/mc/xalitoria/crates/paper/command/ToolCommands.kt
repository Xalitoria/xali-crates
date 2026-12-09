package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.xalitoria.util.bukkit.runOwned
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.bukkit.suggestMatching
import com.xalitoria.util.bukkit.visiblePlayerNames
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.send
import com.xalitoria.util.message.toComponent
import com.xalitoria.util.message.verbatim
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import kotlinx.coroutines.launch
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.db.repository.CooldownRepository
import mc.xalitoria.crates.paper.data.db.repository.KeyRecord
import mc.xalitoria.crates.paper.data.db.repository.PhysicalKeyRepository
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRecord
import mc.xalitoria.crates.paper.data.db.tables.KeyState
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.service.RewardRoller
import net.kyori.adventure.text.event.ClickCallback
import net.kyori.adventure.text.event.ClickEvent
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Parsed modifiers for `/xalicrates test <crate> <reward> [player] [dry] [-s|-silent]`. */
internal data class TestRewardOptions(
    val target: String? = null,
    val dry: Boolean = false,
    val silent: Boolean = false,
) {
    /** Parse outcome for [TestRewardOptions.parse]. */
    sealed interface Result {
        /** Valid parsed [options]. */
        data class Ok(val options: TestRewardOptions) : Result

        /** Parse failure with player-facing [message]. */
        data class Invalid(val message: String) : Result
    }

    companion object {
        fun parse(raw: String): Result {
            var target: String? = null
            var dry = false
            var silent = false
            for (token in raw.trim().split(CommandGroup.WHITESPACE).filter { it.isNotEmpty() }) {
                val lower = token.lowercase()
                when {
                    lower == "dry" || lower == "--dry-run" || lower == "-dry" -> dry = true
                    CommandGroup.isSilentFlag(lower) -> silent = true
                    target == null -> target = token
                    else -> return Result.Invalid("Unknown option '$token'. Use [player] [dry] [-s|-silent].")
                }
            }
            return Result.Ok(TestRewardOptions(target = target, dry = dry, silent = silent))
        }

        fun suggestions(prior: List<String>, playerNames: Collection<String>): List<String> {
            var hasTarget = false
            var hasDry = false
            var hasSilent = false
            for (token in prior) {
                val lower = token.lowercase()
                when {
                    lower == "dry" || lower == "--dry-run" || lower == "-dry" -> hasDry = true
                    CommandGroup.isSilentFlag(lower) -> hasSilent = true
                    else -> hasTarget = true
                }
            }
            return buildList {
                if (!hasTarget) addAll(playerNames)
                if (!hasDry) add("dry")
                if (!hasSilent) {
                    add("-s")
                    add("-silent")
                }
            }
        }
    }
}

/**
 * Staff tools: looking at a crate's odds (`odds`, `simulate`), testing or handing out one reward (`test`, `grant`),
 * finding placed crates (`placed`), clearing cooldowns (`reset cooldown`) and following physical keys by their serial
 * (`lookup`, `revoke`).
 */
internal class ToolCommands(plugin: XaliCrates) : CommandGroup(plugin) {
    private val timeFormat = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

    fun nodes(): List<LiteralArgumentBuilder<CommandSourceStack>> = [
        Commands.literal("odds").permission(Permissions.ADMIN)
            .then(crateArg().executes { run(it) { sender -> showOdds(sender, str(it, "crate")) } }),
        Commands.literal("simulate").permission(Permissions.ADMIN)
            .then(
                crateArg()
                    .executes { run(it) { sender -> simulate(sender, str(it, "crate"), DEFAULT_ROLLS) } }
                    .then(amountArg("rolls").executes { run(it) { sender -> simulate(sender, str(it, "crate"), num(it, "rolls")) } }),
            ),
        Commands.literal("test").permission(Permissions.ADMIN_GIVE)
            .then(
                crateArg().then(
                    Commands.argument("reward", StringArgumentType.word())
                        .suggests { ctx, b -> b.suggestMatching(rewardIds(ctx)) }
                        .executes { run(it) { sender -> testReward(sender, str(it, "crate"), str(it, "reward"), "") } }
                        .then(
                            Commands.argument("options", StringArgumentType.greedyString())
                                .suggests { ctx, b ->
                                    val players = Bukkit.getServer().visiblePlayerNames(ctx.source.sender).toList()
                                    b.suggestLastToken { prior -> TestRewardOptions.suggestions(prior, players) }
                                }
                                .executes { run(it) { sender -> testReward(sender, str(it, "crate"), str(it, "reward"), str(it, "options")) } },
                        ),
                ),
            ),
        Commands.literal("grant").permission(Permissions.ADMIN_GIVE)
            .then(
                playerArg().then(
                    crateArg().then(
                        Commands.argument("reward", StringArgumentType.word())
                            .suggests { ctx, b -> b.suggestMatching(rewardIds(ctx)) }
                            .executes { run(it) { sender -> grant(sender, str(it, "player"), str(it, "crate"), str(it, "reward")) } },
                    ),
                ),
            ),
        Commands.literal("placed").permission(Permissions.ADMIN)
            .executes { run(it) { sender -> showPlaced(sender, null, 1) } }
            .then(
                crateArg()
                    .executes { run(it) { sender -> showPlaced(sender, str(it, "crate"), 1) } }
                    .then(amountArg("page").executes { run(it) { sender -> showPlaced(sender, str(it, "crate"), num(it, "page")) } }),
            ),
        Commands.literal("reset").permission(Permissions.ADMIN)
            .then(
                Commands.literal("cooldown").then(
                    playerArg()
                        .executes { run(it) { sender -> resetCooldown(sender, str(it, "player"), null) } }
                        .then(crateArg().executes { run(it) { sender -> resetCooldown(sender, str(it, "player"), str(it, "crate")) } }),
                ),
            )
            .then(
                Commands.literal("wins")
                    .then(
                        Commands.literal("all")
                            .executes { run(it) { sender -> resetWinsAll(sender, null, null) } }
                            .then(
                                crateArg()
                                    .executes { run(it) { sender -> resetWinsAll(sender, str(it, "crate"), null) } }
                                    .then(
                                        Commands.argument("reward", StringArgumentType.word())
                                            .suggests { ctx, b -> b.suggestMatching(rewardIds(ctx)) }
                                            .executes { run(it) { sender -> resetWinsAll(sender, str(it, "crate"), str(it, "reward")) } },
                                    ),
                            ),
                    )
                    .then(
                        playerArg()
                            .executes { run(it) { sender -> resetWinsPlayer(sender, str(it, "player"), null, null) } }
                            .then(
                                crateArg()
                                    .executes { run(it) { sender -> resetWinsPlayer(sender, str(it, "player"), str(it, "crate"), null) } }
                                    .then(
                                        Commands.argument("reward", StringArgumentType.word())
                                            .suggests { ctx, b -> b.suggestMatching(rewardIds(ctx)) }
                                            .executes { run(it) { sender -> resetWinsPlayer(sender, str(it, "player"), str(it, "crate"), str(it, "reward")) } },
                                    ),
                            ),
                    ),
            ),
        Commands.literal("lookup").permission(Permissions.ADMIN)
            .executes { run(it) { sender -> withPlayer(sender) { p -> lookupHeld(p) } } }
            .then(Commands.literal("key").then(serialArg().executes { run(it) { sender -> lookupSerial(sender, str(it, "serial")) } }))
            .then(Commands.literal("player").then(playerArg().executes { run(it) { sender -> lookupPlayer(sender, str(it, "player")) } })),
        Commands.literal("revoke").permission(Permissions.ADMIN_TAKE)
            .then(serialArg().executes { run(it) { sender -> revoke(sender, str(it, "serial")) } }),
    ]

    private fun serialArg() = Commands.argument("serial", StringArgumentType.word())

    private fun rewardIds(ctx: CommandContext<CommandSourceStack>): Collection<String> =
        runCatching { plugin.crates[str(ctx, "crate").lowercase()]?.rewards?.keys }.getOrNull().orEmpty()

    private fun crateOf(sender: CommandSender, crateId: String): Pair<String, CrateConfig>? {
        val id = crateId.lowercase()
        val crate = plugin.crates[id]
        if (crate == null) {
            sender fail msg.commands.unknownCrate(plugin.filler, crateId)
            return null
        }
        return id to crate
    }

    /** Runs [block] away from the server's threads and tells [sender] when the database lets it down. */
    private fun withDatabase(sender: CommandSender, block: suspend () -> Unit) {
        plugin.scope.launch {
            try {
                block()
            } catch (e: Exception) {
                plugin.logger.warning("A command of ${sender.name} failed: ${e.message}")
                sender.runOwned(plugin) { sender fail msg.admin.failed(plugin.filler, e.message ?: e::class.simpleName.orEmpty()) }
            }
        }
    }

    // ---- Odds

    private fun showOdds(sender: CommandSender, crateId: String) {
        val [id, crate] = crateOf(sender, crateId) ?: return
        sender send msg.tools.oddsHeader(plugin.filler, plugin.displayNameOf(id, crate))
        if (crate.rewards.isEmpty()) {
            sender send msg.tools.noRewards
            return
        }
        for ([rewardId, reward] in crate.rewards.entries.sortedByDescending { it.value.weight }) {
            val chance = when {
                reward.guaranteed -> msg.tools.always
                reward.fallbackOnly -> msg.tools.fallbackOnly
                else -> RewardRoller.formatPercent(RewardRoller.probabilityPercent(crate, rewardId)) + "%"
            }
            sender send msg.tools.oddsEntry(plugin.filler, rewardId, chance, reward.weight.toString(), reward.rarity)
        }
    }

    private fun simulate(sender: CommandSender, crateId: String, rolls: Int) {
        val [id, crate] = crateOf(sender, crateId) ?: return
        val count = rolls.coerceIn(1, MAX_ROLLS)
        plugin.scope.launch {
            val won = HashMap<String, Int>()
            repeat(count) { RewardRoller.roll(crate)?.let { won.merge(it.id, 1, Int::plus) } }
            sender.runOwned(plugin) {
                sender send msg.tools.simulated(plugin.filler, count, plugin.displayNameOf(id, crate))
                if (won.isEmpty()) sender send msg.tools.noRewards
                for ([rewardId, times] in won.entries.sortedByDescending { it.value }.take(SHOWN)) {
                    val share = String.format(Locale.ROOT, "%.2f%%", times * 100.0 / count)
                    val expected = RewardRoller.formatPercent(RewardRoller.probabilityPercent(crate, rewardId)) + "%"
                    sender send msg.tools.simulatedEntry(plugin.filler, rewardId, times, share, expected)
                }
            }
        }
    }

    private fun testReward(sender: CommandSender, crateId: String, rewardId: String, rawOptions: String) {
        val [id, crate] = crateOf(sender, crateId) ?: return
        if (rewardId !in crate.rewards) {
            sender fail msg.tools.unknownReward(plugin.filler, rewardId, id)
            return
        }
        val opts = when (val parsed = TestRewardOptions.parse(rawOptions)) {
            is TestRewardOptions.Result.Invalid -> {
                sender fail parsed.message
                return
            }
            is TestRewardOptions.Result.Ok -> parsed.options
        }
        val target = if (opts.target == null) {
            sender as? Player ?: run {
                sender fail msg.commands.playerOnly
                return
            }
        } else {
            Bukkit.getPlayerExact(opts.target) ?: run {
                sender fail msg.commands.playerNotFound(plugin.filler, opts.target)
                return
            }
        }
        target.runTask(plugin) {
            val report = plugin.openService.testReward(target, id, rewardId, dry = opts.dry, silent = opts.silent) ?: return@runTask
            val modeLabel = when {
                report.dry -> msg.tools.testModeDry
                report.silent -> msg.tools.testModeSilent
                else -> msg.tools.testModeLive
            }
            if (!report.dry) {
                plugin.logger.info("${sender.name} tested reward ${report.resolvedId} of $id on ${target.name} ($modeLabel).")
            }
            sender.runOwned(plugin) {
                val crateDisplay = plugin.displayNameOf(id, crate)
                sender send msg.tools.testHeader(plugin.filler, report.resolvedId, crateDisplay, target.name, modeLabel)
                if (report.fallbackTriggered) {
                    sender send msg.tools.testFallback(plugin.filler, report.requestedId, report.resolvedId, report.fallbackPermission.orEmpty())
                }
                sender send msg.tools.testStats(
                    plugin.filler,
                    report.chance,
                    report.baseChance,
                    report.weight,
                    report.rarity,
                    if (report.obtainable) "yes" else "no",
                )
                if (report.maxWins > 0 || report.globalMaxWins > 0 || report.wins > 0 || report.globalWins > 0) {
                    sender send msg.tools.testWins(
                        plugin.filler,
                        report.wins,
                        if (report.maxWins > 0) report.maxWins.toString() else "∞",
                        report.globalWins,
                        if (report.globalMaxWins > 0) report.globalMaxWins.toString() else "∞",
                    )
                }
                val linkedText = if (report.linkedRewards.isEmpty()) "none" else report.linkedRewards.joinToString(", ")
                val effectsText = when {
                    !report.hasEffects -> "none"
                    report.dry -> "skipped (dry-run)"
                    report.silent -> "played (silent)"
                    else -> "played"
                }
                val totalCmds = report.consoleCommands.size + report.playerCommands.size
                sender send msg.tools.testDelivery(plugin.filler, report.itemCount, totalCmds, linkedText, effectsText)
                if (report.dry) {
                    for (cmd in report.consoleCommands) sender send msg.tools.testCommand(plugin.filler, "console", cmd)
                    for (cmd in report.playerCommands) sender send msg.tools.testCommand(plugin.filler, "player", cmd)
                }
            }
        }
    }

    private fun grant(sender: CommandSender, playerName: String, crateId: String, rewardId: String) {
        val [id, crate] = crateOf(sender, crateId) ?: return
        if (rewardId !in crate.rewards) {
            sender fail msg.tools.unknownReward(plugin.filler, rewardId, id)
            return
        }
        val target = Bukkit.getPlayerExact(playerName) ?: run {
            sender fail msg.commands.playerNotFound(plugin.filler, playerName)
            return
        }
        target.runTask(plugin) {
            if (plugin.openService.grant(target, id, rewardId)) {
                plugin.logger.info("${sender.name} granted reward $rewardId of $id to ${target.name}.")
                sender.runOwned(plugin) { sender send msg.tools.granted(plugin.filler, rewardId, target.name) }
            }
        }
    }

    // ---- Placed crates

    private fun showPlaced(sender: CommandSender, crateId: String?, page: Int) {
        val id = crateId?.lowercase()
        val records = plugin.placed.all()
            .filter { id == null || it.crateId == id }
            .sortedWith(compareBy<PlacedCrateRecord>({ it.crateId }, { it.world }, { it.x }, { it.z }).thenBy { it.y })
        if (records.isEmpty()) {
            sender send msg.tools.nonePlaced
            return
        }
        val pages = (records.size + SHOWN - 1) / SHOWN
        val shown = page.coerceIn(1, pages)
        sender send msg.tools.placedHeader(plugin.filler, records.size, shown, pages)
        for (record in records.drop((shown - 1) * SHOWN).take(SHOWN)) {
            val line = msg.tools.placedEntry(plugin.filler, record.crateId, record.world, "${record.x}, ${record.y}, ${record.z}")
            if (sender !is Player || !sender.hasPermission(Permissions.ADMIN_EDIT)) {
                sender send line
                continue
            }
            sender.sendMessage(
                line.toComponent()
                    .hoverEvent(msg.tools.clickToTeleport.toComponent())
                    .clickEvent(
                        ClickEvent.callback(
                            { audience -> (audience as? Player)?.let { player -> player.runTask(plugin) { teleport(player, record) } } },
                            ClickCallback.Options.builder().uses(ClickCallback.UNLIMITED_USES).build(),
                        ),
                    ),
            )
        }
    }

    private fun teleport(player: Player, record: PlacedCrateRecord) {
        if (!player.hasPermission(Permissions.ADMIN_EDIT)) return
        val world = Bukkit.getWorld(record.world) ?: run {
            player fail msg.commands.unknownWorld(plugin.filler, record.world)
            return
        }
        player.teleportAsync(Location(world, record.x + 0.5, record.y + 1.0, record.z + 0.5))
    }

    // ---- Cooldowns

    private fun resetCooldown(sender: CommandSender, playerName: String, crateId: String?) {
        val target = resolveOffline(playerName) ?: run {
            sender fail msg.commands.playerNotFound(plugin.filler, playerName)
            return
        }
        // An id that is no longer loaded may still have cooldowns, so any id is taken.
        val id = crateId?.lowercase()
        withDatabase(sender) {
            val cleared = CooldownRepository.clear(target.first, id)
            plugin.openService.forgetCooldowns(target.first, id)
            sender.runOwned(plugin) { sender send msg.tools.cooldownsReset(plugin.filler, cleared, target.second) }
        }
    }

    private fun resetWinsPlayer(sender: CommandSender, playerName: String, crateId: String?, rewardId: String?) {
        val target = resolveOffline(playerName) ?: run {
            sender fail msg.commands.playerNotFound(plugin.filler, playerName)
            return
        }
        val id = crateId?.lowercase()
        withDatabase(sender) {
            val cleared = plugin.openService.resetPlayerWins(target.first, id, rewardId)
            sender.runOwned(plugin) { sender send msg.tools.winsResetPlayer(plugin.filler, cleared, target.second) }
        }
    }

    private fun resetWinsAll(sender: CommandSender, crateId: String?, rewardId: String?) {
        val id = crateId?.lowercase()
        withDatabase(sender) {
            val cleared = plugin.openService.resetAllWins(id, rewardId)
            sender.runOwned(plugin) { sender send msg.tools.winsResetAll(plugin.filler, cleared) }
        }
    }

    // ---- Keys by serial

    private fun lookupHeld(player: Player) {
        val stack = player.inventory.itemInMainHand
        val crate = plugin.items.keyCrateIdOf(stack) ?: run {
            player send msg.tools.notHoldingKey
            return
        }
        val serial = plugin.items.keySerialOf(stack) ?: run {
            player send msg.tools.heldUntracked(plugin.filler, crate)
            return
        }
        lookupSerial(player, serial.toString())
    }

    private fun lookupSerial(sender: CommandSender, serial: String) {
        withDatabase(sender) {
            val found = PhysicalKeyRepository.findByPrefix(serial)
            sender.runOwned(plugin) {
                if (found.isEmpty()) sender send msg.tools.unknownSerial(plugin.filler, serial)
                found.forEach { describe(sender, it) }
            }
        }
    }

    private fun lookupPlayer(sender: CommandSender, playerName: String) {
        val target = resolveOffline(playerName) ?: run {
            sender fail msg.commands.playerNotFound(plugin.filler, playerName)
            return
        }
        withDatabase(sender) {
            val keys = PhysicalKeyRepository.issuedTo(target.first, SHOWN)
            sender.runOwned(plugin) {
                sender send msg.tools.keysHeader(plugin.filler, target.second)
                if (keys.isEmpty()) sender send msg.tools.noKeys
                for (key in keys) {
                    sender.sendMessage(
                        msg.tools.keyEntry(plugin.filler, key.serial.toString().take(8), key.crateId, state(key), time(key.issuedAt)).toComponent()
                            .clickEvent(ClickEvent.runCommand("/$label lookup key ${key.serial}")),
                    )
                }
            }
        }
    }

    private fun describe(sender: CommandSender, key: KeyRecord) {
        sender send msg.tools.keyHeader(plugin.filler, key.serial.toString())
        sender send msg.tools.keyMade(plugin.filler, key.crateId, key.issuedToName, key.issuedBy, time(key.issuedAt))
        if (key.state == KeyState.ACTIVE) sender send msg.tools.keyUnused
        else sender send msg.tools.keyUsed(plugin.filler, state(key), key.usedByName ?: "-", if (key.usedAt > 0L) time(key.usedAt) else "-")
    }

    private fun revoke(sender: CommandSender, serial: String) {
        // A short id is enough to look a key up, but cancelling takes one that names exactly one key.
        if (serial.replace("-", "").length < 8) {
            sender fail msg.tools.unknownSerial(plugin.filler, serial)
            return
        }
        withDatabase(sender) {
            val found = PhysicalKeyRepository.findByPrefix(serial)
            val key = found.singleOrNull()
            val revoked = key != null && PhysicalKeyRepository.revoke(key.serial, sender.name)
            if (revoked) plugin.logger.info("${sender.name} revoked key ${key.serial} (${key.crateId}, made for ${key.issuedToName}).")
            sender.runOwned(plugin) {
                when {
                    found.size > 1 -> sender fail msg.tools.serialAmbiguous(plugin.filler, serial, found.size)
                    key == null -> sender fail msg.tools.unknownSerial(plugin.filler, serial)
                    revoked -> sender send msg.tools.revoked(plugin.filler, key.serial.toString().take(8), key.issuedToName)
                    else -> sender fail msg.tools.notRevocable(plugin.filler, state(key))
                }
            }
        }
    }

    private fun state(key: KeyRecord): String = key.state.name.lowercase()

    private fun time(millis: Long): String = timeFormat.format(Instant.ofEpochMilli(millis))

    private companion object {
        const val SHOWN = 12
        const val DEFAULT_ROLLS = 10_000
        const val MAX_ROLLS = 1_000_000
    }
}
