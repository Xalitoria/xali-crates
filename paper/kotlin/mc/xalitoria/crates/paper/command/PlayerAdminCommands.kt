package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.bukkit.runOwned
import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.send
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import kotlinx.coroutines.launch
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import org.bukkit.Bukkit
import org.bukkit.command.CommandSender
import org.bukkit.entity.Player
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/** Parsed modifiers for `/xalicrates give|take <player|all> <crate> [amount] [key|crate] [physical|virtual] [-s|-silent]`. */
internal data class HoldingOptions(
    val crateId: String,
    val amount: Int = 1,
    val isCrate: Boolean = false,
    val virtual: Boolean = false,
    val silent: Boolean = false,
) {
    sealed interface Result {
        data class Ok(val options: HoldingOptions) : Result
        data class Invalid(val message: String) : Result
    }

    companion object {
        fun parse(
            firstArg: String,
            rawOptions: String,
            knownCrates: Set<String> = emptySet(),
        ): Result {
            val tokens = rawOptions.trim().split(CommandGroup.WHITESPACE).filter { it.isNotEmpty() }
            var crateId: String? = firstArg
            var amount: Int? = null
            var isCrate: Boolean? = null
            var virtual: Boolean? = null
            var silent = false

            // Support `<player> <amount> <crate> ...` as a natural fallback when the second token is a number, not a crate id.
            val firstAsInt = firstArg.toIntOrNull()
            if (firstAsInt != null && firstArg.lowercase() !in knownCrates) {
                if (firstAsInt <= 0) return Result.Invalid("Amount must be at least 1.")
                amount = firstAsInt
                crateId = null
            }

            for (token in tokens) {
                val lower = token.lowercase()
                val asInt = lower.toIntOrNull()
                when {
                    CommandGroup.isSilentFlag(lower) -> silent = true
                    asInt != null -> {
                        if (asInt <= 0) return Result.Invalid("Amount must be at least 1.")
                        if (amount != null) return Result.Invalid("Specify only one amount.")
                        amount = asInt
                    }
                    lower == "key" || lower == "keys" -> {
                        if (isCrate == true) return Result.Invalid("Choose either key or crate, not both.")
                        isCrate = false
                    }
                    lower == "crate" || lower == "crates" -> {
                        if (isCrate == false) return Result.Invalid("Choose either key or crate, not both.")
                        isCrate = true
                    }
                    lower == "virtual" -> {
                        if (virtual == false) return Result.Invalid("Choose either physical or virtual, not both.")
                        virtual = true
                    }
                    lower == "physical" -> {
                        if (virtual == true) return Result.Invalid("Choose either physical or virtual, not both.")
                        virtual = false
                    }
                    crateId == null -> crateId = token
                    else -> return Result.Invalid("Unknown option '$token'. Use [amount] [key|crate] [physical|virtual] [-s|-silent].")
                }
            }

            val resolvedCrate = crateId ?: return Result.Invalid("Specify a crate name.")
            return Result.Ok(
                HoldingOptions(
                    crateId = resolvedCrate,
                    amount = amount ?: 1,
                    isCrate = isCrate ?: false,
                    virtual = virtual ?: false,
                    silent = silent,
                ),
            )
        }

        /** Suggests the next valid option tokens given [firstArg] and any already-typed [prior] tokens. */
        fun suggestions(firstArg: String, prior: List<String>, knownCrates: Collection<String>): List<String> {
            val firstIsNumber = firstArg.toIntOrNull()?.let { it > 0 } == true && firstArg.lowercase() !in knownCrates.map { it.lowercase() }
            var hasCrate = !firstIsNumber
            var hasAmount = firstIsNumber
            var hasKind = false
            var hasStorage = false
            var hasSilent = false
            for (token in prior) {
                val lower = token.lowercase()
                when {
                    CommandGroup.isSilentFlag(lower) -> hasSilent = true
                    lower.toIntOrNull() != null -> hasAmount = true
                    lower == "key" || lower == "keys" || lower == "crate" || lower == "crates" -> hasKind = true
                    lower == "virtual" || lower == "physical" -> hasStorage = true
                    !hasCrate -> hasCrate = true
                }
            }
            if (!hasCrate) return knownCrates.toList()
            return buildList {
                if (!hasAmount) add("1")
                if (!hasKind) {
                    add("key")
                    add("crate")
                }
                if (!hasStorage) {
                    add("virtual")
                    add("physical")
                }
                if (!hasSilent) {
                    add("-s")
                    add("-silent")
                }
            }
        }
    }
}

/**
 * Staff commands to give or take physical/virtual keys and crates:
 * `/xalicrates give|take <player|all> <crate> [amount] [key|crate] [physical|virtual] [-s|-silent]`.
 */
internal class PlayerAdminCommands(plugin: XaliCrates) : CommandGroup(plugin) {
    fun nodes(): List<LiteralArgumentBuilder<CommandSourceStack>> = [
        holdingNode("give", isGive = true),
        holdingNode("take", isGive = false),
    ]

    private fun holdingNode(verb: String, isGive: Boolean): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(verb)
            .permission(if (isGive) Permissions.ADMIN_GIVE else Permissions.ADMIN_TAKE)
            .then(
                playerOrAllArg().then(
                    crateArg()
                        .executes { run(it) { sender -> handleHolding(sender, str(it, "player"), str(it, "crate"), "", isGive) } }
                        .then(
                            Commands.argument("options", StringArgumentType.greedyString())
                                .suggests { ctx, b ->
                                    val firstArg = runCatching { str(ctx, "crate") }.getOrDefault("")
                                    b.suggestLastToken { prior -> HoldingOptions.suggestions(firstArg, prior, plugin.crates.keys) }
                                }
                                .executes {
                                    run(it) { sender ->
                                        handleHolding(sender, str(it, "player"), str(it, "crate"), str(it, "options"), isGive)
                                    }
                                },
                        ),
                ),
            )

    // ---- Handlers

    private fun handleHolding(sender: CommandSender, targetArg: String, firstArg: String, rawOptions: String, isGive: Boolean) {
        val opts = when (val parsed = HoldingOptions.parse(firstArg, rawOptions, plugin.crates.keys)) {
            is HoldingOptions.Result.Invalid -> {
                sender fail parsed.message
                return
            }
            is HoldingOptions.Result.Ok -> parsed.options
        }
        val id = opts.crateId.lowercase()
        val crate = plugin.crates[id] ?: run {
            sender fail msg.commands.unknownCrate(plugin.filler, opts.crateId)
            return
        }
        val crateDisplay = plugin.displayNameOf(id, crate)
        val kindWord = if (opts.virtual) "virtual" else "physical"

        if (targetArg.equals("all", ignoreCase = true)) {
            applyAll(sender, id, crateDisplay, opts, isGive, kindWord)
            return
        }

        val resolved = resolveOffline(targetArg) ?: run {
            sender fail msg.commands.playerNotFound(plugin.filler, targetArg)
            return
        }
        val online = Bukkit.getPlayer(resolved.first)
        if (!opts.virtual && online == null) {
            sender fail msg.admin.offlineNeedsVirtual(plugin.filler, resolved.second)
            return
        }
        applyOne(resolved.first, resolved.second, online, id, crateDisplay, opts, isGive, kindWord, sender)
    }

    private fun applyAll(
        sender: CommandSender,
        crateId: String,
        crateDisplay: String,
        opts: HoldingOptions,
        isGive: Boolean,
        kindWord: String,
    ) {
        val online = Bukkit.getOnlinePlayers().toList()
        if (online.isEmpty()) {
            sender fail msg.commands.noOnlinePlayers
            return
        }

        if (opts.virtual) {
            plugin.scope.launch {
                var totalTaken = 0
                var affected = 0
                for (p in online) {
                    val self = isSelf(sender, p.uniqueId)
                    if (isGive) {
                        if (opts.isCrate) plugin.keys.giveVirtualCrates(p.uniqueId, crateId, opts.amount)
                        else plugin.keys.giveVirtualKeys(p.uniqueId, crateId, opts.amount)
                        if (!opts.silent && !self && p.isOnline) {
                            p.runTask(plugin) {
                                p send if (opts.isCrate) msg.admin.receivedCrate(plugin.filler, opts.amount, crateDisplay, kindWord)
                                else msg.admin.receivedKey(plugin.filler, opts.amount, crateDisplay, kindWord)
                            }
                        }
                    } else {
                        val taken = if (opts.isCrate) plugin.keys.takeVirtualCrates(p.uniqueId, crateId, opts.amount)
                        else plugin.keys.takeVirtualKeys(p.uniqueId, crateId, opts.amount)
                        if (taken > 0) {
                            totalTaken += taken
                            affected++
                            if (!opts.silent && !self && p.isOnline) {
                                p.runTask(plugin) {
                                    p send if (opts.isCrate) msg.admin.takenCrate(plugin.filler, taken, crateDisplay, kindWord)
                                    else msg.admin.takenKey(plugin.filler, taken, crateDisplay, kindWord)
                                }
                            }
                        }
                    }
                }
                sender.runOwned(plugin) {
                    if (isGive) {
                        sender send msg.admin.gaveAll(plugin.filler, opts.amount, crateDisplay, kindWord, opts.isCrate, online.size, opts.silent)
                    } else if (totalTaken == 0) {
                        sender fail msg.admin.nothingToTakeAll(plugin.filler, crateDisplay, kindWord, opts.isCrate)
                    } else {
                        sender send msg.admin.tookAll(plugin.filler, totalTaken, crateDisplay, kindWord, opts.isCrate, affected, opts.silent)
                    }
                }
            }
            return
        }

        if (isGive) {
            for (p in online) {
                val self = isSelf(sender, p.uniqueId)
                p.runTask(plugin) {
                    if (opts.isCrate) plugin.keys.givePhysicalCrates(p, crateId, opts.amount)
                    else plugin.keys.givePhysicalKeys(p, crateId, opts.amount)
                    if (!opts.silent && !self) {
                        p send if (opts.isCrate) msg.admin.receivedCrate(plugin.filler, opts.amount, crateDisplay, kindWord)
                        else msg.admin.receivedKey(plugin.filler, opts.amount, crateDisplay, kindWord)
                    }
                }
            }
            sender send msg.admin.gaveAll(plugin.filler, opts.amount, crateDisplay, kindWord, opts.isCrate, online.size, opts.silent)
        } else {
            val remaining = AtomicInteger(online.size)
            val totalTaken = AtomicInteger(0)
            val affected = AtomicInteger(0)
            val finishOne: () -> Unit = {
                if (remaining.decrementAndGet() == 0) {
                    sender.runOwned(plugin) {
                        val total = totalTaken.get()
                        if (total == 0) sender fail msg.admin.nothingToTakeAll(plugin.filler, crateDisplay, kindWord, opts.isCrate)
                        else sender send msg.admin.tookAll(plugin.filler, total, crateDisplay, kindWord, opts.isCrate, affected.get(), opts.silent)
                    }
                }
            }
            for (p in online) {
                val self = isSelf(sender, p.uniqueId)
                val scheduled = runCatching {
                    p.scheduler.run(plugin, {
                        var taken = 0
                        while (taken < opts.amount) {
                            val removed = if (opts.isCrate) plugin.keys.consumePhysicalCrate(p, crateId)
                            else plugin.keys.consumePhysicalKey(p, crateId)
                            if (!removed) break
                            taken++
                        }
                        if (taken > 0) {
                            totalTaken.addAndGet(taken)
                            affected.incrementAndGet()
                            if (!opts.silent && !self) {
                                p send if (opts.isCrate) msg.admin.takenCrate(plugin.filler, taken, crateDisplay, kindWord)
                                else msg.admin.takenKey(plugin.filler, taken, crateDisplay, kindWord)
                            }
                        }
                        finishOne()
                    }, { finishOne() })
                }.getOrNull()
                if (scheduled == null) finishOne()
            }
        }
    }

    private fun applyOne(
        uuid: UUID,
        name: String,
        online: Player?,
        crateId: String,
        crateDisplay: String,
        opts: HoldingOptions,
        isGive: Boolean,
        kindWord: String,
        sender: CommandSender,
    ) {
        val self = isSelf(sender, uuid)
        if (opts.virtual) {
            plugin.scope.launch {
                val actual = if (isGive) {
                    if (opts.isCrate) plugin.keys.giveVirtualCrates(uuid, crateId, opts.amount)
                    else plugin.keys.giveVirtualKeys(uuid, crateId, opts.amount)
                    opts.amount
                } else {
                    if (opts.isCrate) plugin.keys.takeVirtualCrates(uuid, crateId, opts.amount)
                    else plugin.keys.takeVirtualKeys(uuid, crateId, opts.amount)
                }
                sender.runOwned(plugin) {
                    sendSingleOutcome(sender, name, self, online, crateDisplay, actual, opts, isGive, kindWord)
                }
            }
        } else if (online != null) {
            online.runTask(plugin) {
                val actual = if (isGive) {
                    if (opts.isCrate) plugin.keys.givePhysicalCrates(online, crateId, opts.amount)
                    else plugin.keys.givePhysicalKeys(online, crateId, opts.amount)
                    opts.amount
                } else {
                    var taken = 0
                    while (taken < opts.amount) {
                        val removed = if (opts.isCrate) plugin.keys.consumePhysicalCrate(online, crateId)
                        else plugin.keys.consumePhysicalKey(online, crateId)
                        if (!removed) break
                        taken++
                    }
                    taken
                }
                sender.runOwned(plugin) {
                    sendSingleOutcome(sender, name, self, online, crateDisplay, actual, opts, isGive, kindWord)
                }
            }
        }
    }

    private fun sendSingleOutcome(
        sender: CommandSender,
        targetName: String,
        self: Boolean,
        online: Player?,
        crateDisplay: String,
        actual: Int,
        opts: HoldingOptions,
        isGive: Boolean,
        kindWord: String,
    ) {
        if (!isGive && actual <= 0) {
            sender fail if (self) msg.admin.nothingToTakeSelf(plugin.filler, crateDisplay, kindWord, opts.isCrate)
            else msg.admin.nothingToTake(plugin.filler, targetName, crateDisplay, kindWord, opts.isCrate)
            return
        }

        if (self) {
            if (!opts.silent) {
                sender send when {
                    isGive && opts.isCrate -> msg.admin.gaveCrateSelf(plugin.filler, actual, crateDisplay, kindWord)
                    isGive -> msg.admin.gaveKeySelf(plugin.filler, actual, crateDisplay, kindWord)
                    opts.isCrate -> msg.admin.tookCrateSelf(plugin.filler, actual, crateDisplay, kindWord)
                    else -> msg.admin.tookKeySelf(plugin.filler, actual, crateDisplay, kindWord)
                }
            }
            return
        }

        sender send when {
            isGive && opts.isCrate -> msg.admin.gaveCrate(plugin.filler, targetName, actual, crateDisplay, kindWord, opts.silent)
            isGive -> msg.admin.gaveKey(plugin.filler, targetName, actual, crateDisplay, kindWord, opts.silent)
            opts.isCrate -> msg.admin.tookCrate(plugin.filler, targetName, actual, crateDisplay, kindWord, opts.silent)
            else -> msg.admin.tookKey(plugin.filler, targetName, actual, crateDisplay, kindWord, opts.silent)
        }

        if (!opts.silent && online != null && online.isOnline) {
            online.runTask(plugin) {
                online send when {
                    isGive && opts.isCrate -> msg.admin.receivedCrate(plugin.filler, actual, crateDisplay, kindWord)
                    isGive -> msg.admin.receivedKey(plugin.filler, actual, crateDisplay, kindWord)
                    opts.isCrate -> msg.admin.takenCrate(plugin.filler, actual, crateDisplay, kindWord)
                    else -> msg.admin.takenKey(plugin.filler, actual, crateDisplay, kindWord)
                }
            }
        }
    }
}
