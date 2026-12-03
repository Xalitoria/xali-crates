package mc.xalitoria.crates.paper.data.config

import com.charleskorn.kaml.YamlComment
import com.xalitoria.util.message.TimeWords
import com.xalitoria.util.message.formatArgs
import com.xalitoria.util.serial.message.State
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

private const val HEAD = "{#a0a>}&lXALI{#fff<}&f&lCRATES &7>"
private const val PREFIX = "$HEAD "

private fun plural(count: Int, one: String, many: String = "${one}s"): String =
    if (count == 1) one else many

/** Every player-facing message for XaliCrates, saved in `language/<language>.yml`. */
@Serializable
data class MessageConfig(
    val commands: Commands = Commands(),
    val crate: CrateMessages = CrateMessages(),
    val keys: KeyMessages = KeyMessages(),
    val lucky: LuckyMessages = LuckyMessages(),
    val admin: AdminMessages = AdminMessages(),
    val editor: EditorMessages = EditorMessages(),
    val migrate: MigrateMessages = MigrateMessages(),
    @YamlComment("Localized time units for cooldowns and durations.")
    val words: TimeWords = TimeWords(),
) {
    @Serializable
    data class Commands(
        @SerialName("no-permission")
        val noPermission: String = "You don't have permission to use this command.",
        @SerialName("player-only")
        val playerOnly: String = "You must be a player to use this command.",
        @SerialName("player-not-found")
        private val playerNotFound: String = "No player called {0} has joined.",
        @SerialName("no-online-players")
        val noOnlinePlayers: String = "There are no online players.",
        @SerialName("unknown-crate")
        private val unknownCrate: String = "There is no crate called {0}.",
        @SerialName("unknown-world")
        private val unknownWorld: String = "There is no world called {0}.",
        @SerialName("preview-menu-missing")
        val previewMenuMissing: String = "Preview menu is not loaded in XaliMenu. Run /xmenu reload.",
        private val help: String = """
            $HEAD &dHELP
            &d/{0} &r- open the virtual crates menu
            &d/{0} &rpreview <crate> &7- preview a crate's rewards
            &d/{0} &rkeys [list|send <player> <crate> [amount]] &7- view or send virtual keys
            &d/{0} &rclaim [crate [amount|all]] &7- withdraw virtual keys as physical keys
            &d/{0} &rdeposit [crate [amount|all]] &7- deposit physical keys into virtual storage
            &d/{0} &rhistory [limit] &7- view your recent crate openings
            &d/{0} &rluckychest [on|off] &7- toggle lucky chest spawns
        """.trimIndent(),
        @SerialName("admin-help")
        private val adminHelp: String = """
            &d/{0} &rlist &7- list the crates
            &d/{0} &rinfo <crate> &7- show a crate
            &d/{0} &renable|disable <crate> &7- turn a crate on or off at once
            &d/{0} &ropen <crate> [player|all] [force] [-s] &7- open a crate for yourself or players
            &d/{0} &rkeys <player> &7- view a player's virtual keys
            &d/{0} &rhistory view <player> [limit] &7- view a player's opening history
            &d/{0} &rerrors|reload|debug|particles &7- config problems, reload, debug log, ambient particles
            &d/{0} &rmenus reset [menu] &7- put the shipped menus back, keeping yours as .conf.bak
        """.trimIndent(),
        @SerialName("give-help")
        private val giveHelp: String = """
            &d/{0} &rgive <player|all> <crate> [amount] [key|crate] [virtual] [-s] &7- give keys or crates
            &d/{0} &rtake <player|all> <crate> [amount] [key|crate] [virtual] [-s] &7- take keys or crates
        """.trimIndent(),
        @SerialName("edit-help")
        private val editHelp: String = """
            &d/{0} &rset <crate> [<world> <x> <y> <z>] &7- place a crate where you look, or at a position
            &d/{0} &runset [all <crate>] &7- remove the crate you look at, or every placed one of a crate
            &d/{0} &reditor [crate] &7- open the in-game crate editor
            &d/{0} &rweb [crate] [auto-reload]|stop &7- open the web editor
            &d/{0} &rshare [readonly] [crate]|stop &7- share a web editor link
            &d/{0} &redits [inspect|apply|drop <id>] &7- inspect or approve held web edits
        """.trimIndent(),
        @SerialName("migrate-help")
        private val migrateHelp: String = """
            &d/{0} &rmigrate specializedcrates [path] [--dry-run] [--overwrite] [--skip-data] &7- migrate from SpecializedCrates
        """.trimIndent(),
        private val reload: String = "Configuration reloaded: {0} {1}, {2} {3}.",
        @SerialName("reload-problems")
        private val reloadProblems: String = "Found problems in {0} {1}. Run /{2} errors for details.",
        @SerialName("menus-reset")
        private val menusReset: String = "Reset to the shipped version: {0}. A file that was there is kept beside it as .conf.bak.",
        @SerialName("menus-current")
        val menusCurrent: String = "Nothing to reset: that is already the shipped version.",
        @SerialName("menus-unknown")
        private val menusUnknown: String = "There is no menu {0}. The menus: {1}.",
        @SerialName("reload-failed")
        private val reloadFailed: String = "Configuration could not be reloaded: {0}",
        val debug: State = State("Debug logging is on.", "Debug logging is off."),
        val particles: State = State("Ambient crate particles are on.", "Ambient crate particles are off."),
        @SerialName("unexpected-error")
        val unexpectedError: String = "An unexpected error occurred. Please try again.",
    ) {
        fun playerNotFound(name: String): String = playerNotFound.formatArgs(name)
        fun unknownCrate(id: String): String = unknownCrate.formatArgs(id)
        fun unknownWorld(world: String): String = unknownWorld.formatArgs(world)
        /** The help of the sections a sender may run: the player's own, and the staff's by what they hold. */
        fun help(label: String, admin: Boolean = false, give: Boolean = false, edit: Boolean = false, migrate: Boolean = false): String =
            listOfNotNull(
                help,
                adminHelp.takeIf { admin },
                giveHelp.takeIf { give },
                editHelp.takeIf { edit },
                migrateHelp.takeIf { migrate },
            ).joinToString("\n") { it.formatArgs(label) }
        fun reload(crates: Int, animations: Int): String =
            reload.formatArgs(crates, plural(crates, "crate"), animations, plural(animations, "animation"))
        fun reloadProblems(files: Int, label: String): String =
            reloadProblems.formatArgs(files, plural(files, "file"), label)
        fun reloadFailed(reason: String): String = reloadFailed.formatArgs(reason)
        fun menusReset(menus: String): String = menusReset.formatArgs(menus)
        fun menusUnknown(name: String, menus: String): String = menusUnknown.formatArgs(name, menus)
    }

    @Serializable
    data class CrateMessages(
        val disabled: String = "&cThis crate is currently disabled.",
        @SerialName("disabled-admin")
        val disabledAdmin: String = "&7Check &e/xcrates errors &7for details.",
        @SerialName("no-permission")
        val noPermission: String = "&cYou do not have permission to open this crate.",
        @SerialName("inventory-full")
        private val inventoryFull: String = "&cYou need at least {0} free inventory {1} to open this crate.",
        @SerialName("overflow-redeem")
        private val overflowRedeem: String = "$PREFIX&eYour inventory was full; &f{0} &ewas sent to &b/redeem&e.",
        @SerialName("missing-key")
        private val missingKey: String = "&cYou need a {1}&c to open {0}&c.",
        @SerialName("missing-virtual-crate")
        private val missingVirtualCrate: String = "&cYou don't have a virtual {0}&c crate.",
        @SerialName("insufficient-funds")
        private val insufficientFunds: String = "&cYou need {0} to open {1}&c.",
        @SerialName("already-opening")
        val alreadyOpening: String = "&cYou are already opening a crate.",
        @SerialName("max-opening")
        val maxOpening: String = "&cToo many crates are opening right now. Try again shortly.",
        @SerialName("deny-creative")
        val denyCreative: String = "&cYou cannot do that in creative mode.",
        private val cooldown: String = "&cYou must wait {0} before opening {1}&c again.",
        @SerialName("confirm-open")
        private val confirmOpen: String = "$PREFIX&eClick again within &f{0}&e to confirm opening {1}&e.",
        @SerialName("confirm-open-all")
        private val confirmOpenAll: String = "$PREFIX&eShift-click again within &f{0}&e to open all keys for {1}&e.",
        @SerialName("fallback-awarded")
        private val fallbackAwarded: String = "$PREFIX&eYou already unlocked {0}&e, so you received {1}&e instead.",
        @SerialName("denied-place")
        val deniedPlace: String = "&cYou cannot place this crate here.",
        @SerialName("denied-place-static")
        val deniedPlaceStatic: String = "&cYou don't have permission to place static crates.",
        @SerialName("placed-success")
        private val placedSuccess: String = "$PREFIX&aPlaced {0}&a at &f{1}&a.",
        @SerialName("removed-success")
        private val removedSuccess: String = "$PREFIX&aRemoved placed {0}&a.",
        @SerialName("batch-opened")
        private val batchOpened: String = "$PREFIX&aOpened &f{0}x &r{1}&a.",
    ) {
        fun inventoryFull(slots: Int): String = inventoryFull.formatArgs(slots, plural(slots, "slot"))
        fun overflowRedeem(reward: String): String = overflowRedeem.formatArgs(reward)
        fun missingKey(crate: String, key: String): String = missingKey.formatArgs(crate, key)
        fun missingVirtualCrate(crate: String): String = missingVirtualCrate.formatArgs(crate)
        fun insufficientFunds(cost: String, crate: String): String = insufficientFunds.formatArgs(cost, crate)
        fun cooldown(time: String, crate: String): String = cooldown.formatArgs(time, crate)
        fun confirmOpen(time: String, crate: String): String = confirmOpen.formatArgs(time, crate)
        fun confirmOpenAll(time: String, crate: String): String = confirmOpenAll.formatArgs(time, crate)
        fun fallbackAwarded(original: String, fallback: String): String = fallbackAwarded.formatArgs(original, fallback)
        fun placedSuccess(crate: String, coords: String): String = placedSuccess.formatArgs(crate, coords)
        fun removedSuccess(crate: String): String = removedSuccess.formatArgs(crate)
        fun batchOpened(count: Int, crate: String): String = batchOpened.formatArgs(count, crate)
    }

    @Serializable
    data class KeyMessages(
        private val header: String = "$PREFIX&dVirtual Keys &7({0})",
        private val entry: String = "&d{0} &7- &f{1} {3} &7/ &f{2} {4}",
        val empty: String = "&7No virtual keys or crates.",
        @SerialName("sending-disabled")
        val sendingDisabled: String = "&cSending virtual keys to other players is disabled.",
        @SerialName("cannot-send-self")
        val cannotSendSelf: String = "You cannot send keys to yourself.",
        @SerialName("not-enough")
        private val notEnough: String = "&cYou don't have {0} virtual {2} for {1}&c.",
        @SerialName("sent")
        private val sent: String = "$PREFIX&aSent &f{0}x &r{1}&a virtual {3} to &f{2}&a.",
        @SerialName("received-from")
        private val receivedFrom: String = "$PREFIX&aYou received &f{0}x &r{1}&a virtual {3} from &f{2}&a.",
        @SerialName("claimed")
        private val claimed: String = "$PREFIX&aClaimed &f{0}x &r{1}&a physical {2}.",
        @SerialName("deposited")
        private val deposited: String = "$PREFIX&aDeposited &f{0}x &r{1}&a {2} into virtual storage.",
        @SerialName("deposit-disabled")
        val depositDisabled: String = "&cDepositing physical keys is disabled.",
        @SerialName("none-to-deposit")
        private val noneToDeposit: String = "&cYou have no physical {0}&c keys in your inventory.",
        @SerialName("none-to-deposit-any")
        val noneToDepositAny: String = "&cYou have no physical crate keys in your inventory.",
        @SerialName("none-to-claim")
        val noneToClaim: String = "&cYou have no virtual keys to claim.",
        @SerialName("none-to-claim-crate")
        private val noneToClaimCrate: String = "&cYou have no virtual {0}&c keys to claim.",
    ) {
        fun header(player: String): String = header.formatArgs(player)
        fun entry(crate: String, keys: Int, crates: Int): String =
            entry.formatArgs(crate, keys, crates, plural(keys, "key"), plural(crates, "crate"))
        fun notEnough(amount: Int, crate: String): String = notEnough.formatArgs(amount, crate, plural(amount, "key"))
        fun sent(amount: Int, crate: String, target: String): String =
            sent.formatArgs(amount, crate, target, plural(amount, "key"))
        fun receivedFrom(amount: Int, crate: String, sender: String): String =
            receivedFrom.formatArgs(amount, crate, sender, plural(amount, "key"))
        fun claimed(amount: Int, crate: String): String = claimed.formatArgs(amount, crate, plural(amount, "key"))
        fun deposited(amount: Int, crate: String): String = deposited.formatArgs(amount, crate, plural(amount, "key"))
        fun noneToDeposit(crate: String): String = noneToDeposit.formatArgs(crate)
        fun noneToClaimCrate(crate: String): String = noneToClaimCrate.formatArgs(crate)
    }

    @Serializable
    data class LuckyMessages(
        val toggle: State = State("Lucky chest spawns are on.", "Lucky chest spawns are off."),
        private val spawned: String = "$PREFIX&aA lucky {0}&a appeared!",
    ) {
        fun spawned(crate: String): String = spawned.formatArgs(crate)
    }

    @Serializable
    data class AdminMessages(
        @SerialName("gave-key")
        private val gaveKey: String = "&aGave &f{0}&a &f{1}x &r{2}&a {3} {4}.",
        @SerialName("gave-key-self")
        private val gaveKeySelf: String = "&aGave yourself &f{0}x &r{1}&a {2} {3}.",
        @SerialName("took-key")
        private val tookKey: String = "&aTook &f{1}x &r{2}&a {3} {4} from &f{0}&a.",
        @SerialName("took-key-self")
        private val tookKeySelf: String = "&aTook &f{0}x &r{1}&a {2} {3} from yourself.",
        @SerialName("received-key")
        private val receivedKey: String = "$PREFIX&aYou received &f{0}x &r{1}&a {2} {3}.",
        @SerialName("taken-key")
        private val takenKey: String = "$PREFIX&f{0}x &r{1}&e {2} {3} {4} taken from you.",
        @SerialName("gave-crate")
        private val gaveCrate: String = "&aGave &f{0}&a &f{1}x &r{2}&a {3} {4}.",
        @SerialName("gave-crate-self")
        private val gaveCrateSelf: String = "&aGave yourself &f{0}x &r{1}&a {2} {3}.",
        @SerialName("took-crate")
        private val tookCrate: String = "&aTook &f{1}x &r{2}&a {3} {4} from &f{0}&a.",
        @SerialName("took-crate-self")
        private val tookCrateSelf: String = "&aTook &f{0}x &r{1}&a {2} {3} from yourself.",
        @SerialName("received-crate")
        private val receivedCrate: String = "$PREFIX&aYou received &f{0}x &r{1}&a {2} {3}.",
        @SerialName("taken-crate")
        private val takenCrate: String = "$PREFIX&f{0}x &r{1}&e {2} {3} {4} taken from you.",
        @SerialName("gave-all")
        private val gaveAll: String = "&aGave &f{0}x &r{1}&a {2} {3} to &f{4}&a online {5}.",
        @SerialName("took-all")
        private val tookAll: String = "&aTook &f{0}x &r{1}&a {2} {3} from &f{4}&a online {5}.",
        @SerialName("nothing-to-take")
        private val nothingToTake: String = "{0} has no {1}&c {2} {3} to take.",
        @SerialName("nothing-to-take-self")
        private val nothingToTakeSelf: String = "You have no {0}&c {1} {2} to take.",
        @SerialName("nothing-to-take-all")
        private val nothingToTakeAll: String = "No online players had any {0}&c {1} {2} to take.",
        @SerialName("offline-needs-virtual")
        private val offlineNeedsVirtual: String = "{0} is offline. Add virtual to modify virtual balances offline.",
        @SerialName("silent-tag")
        val silentTag: String = " &8(silent)",
        @SerialName("opened-for")
        private val openedFor: String = "&aOpened {0}&a for &f{1}&a.",
        @SerialName("opened-all")
        private val openedAll: String = "&aOpened {0}&a for &f{1}&a online {2}.",
        @SerialName("open-failed")
        private val openFailed: String = "Could not open {0}&c for {1}.",
        @SerialName("deleted-all")
        private val deletedAll: String = "&aRemoved &f{0}&a placed {2} of {1}&a.",
        @SerialName("crate-enabled")
        private val crateEnabled: String = "&a{0}&a is now enabled.",
        @SerialName("crate-disabled")
        private val crateDisabled: String = "&c{0}&c is now disabled. Nobody can open it until it is enabled again.",
        @SerialName("crate-already")
        private val crateAlready: String = "&7{0}&7 is already {1}&7.",
        @SerialName("crate-not-saved")
        private val crateNotSaved: String = "The change is on until the next reload or restart, but {0}.yml could not be saved: {1}",
        @SerialName("no-crate-targeted")
        val noCrateTargeted: String = "&cLook at a block within 6 blocks.",
        @SerialName("not-a-placed-crate")
        val notAPlacedCrate: String = "&cThere is no placed crate at that block.",
        @SerialName("list-header")
        val listHeader: String = "$PREFIX&dLoaded Crates",
        @SerialName("list-empty")
        val listEmpty: String = "&7No crates are loaded.",
        @SerialName("list-entry")
        private val listEntry: String = "&d{0} &7- {1} &8({2} {4}, {3} placed)",
        @SerialName("list-multi-entry")
        private val listMultiEntry: String = "&d{0} &7- {1} &8(multi-crate, {2} placed)",
        @SerialName("errors-header")
        val errorsHeader: String = "$PREFIX&dConfiguration Problems",
        @SerialName("errors-none")
        val errorsNone: String = "&aNo configuration problems found.",
        @SerialName("history-header")
        private val historyHeader: String = "$PREFIX&dRecent Openings &7({0})",
        @SerialName("history-entry")
        private val historyEntry: String = "&7[{0}] &d{1} &7-> &f{2}",
        @SerialName("history-empty")
        val historyEmpty: String = "&7No crate opening history found.",
    ) {
        fun gaveKey(player: String, amount: Int, crate: String, kind: String, silent: Boolean = false): String =
            gaveKey.formatArgs(player, amount, crate, kind, plural(amount, "key")) + if (silent) silentTag else ""
        fun gaveKeySelf(amount: Int, crate: String, kind: String): String =
            gaveKeySelf.formatArgs(amount, crate, kind, plural(amount, "key"))
        fun tookKey(player: String, amount: Int, crate: String, kind: String, silent: Boolean = false): String =
            tookKey.formatArgs(player, amount, crate, kind, plural(amount, "key")) + if (silent) silentTag else ""
        fun tookKeySelf(amount: Int, crate: String, kind: String): String =
            tookKeySelf.formatArgs(amount, crate, kind, plural(amount, "key"))
        fun receivedKey(amount: Int, crate: String, kind: String): String =
            receivedKey.formatArgs(amount, crate, kind, plural(amount, "key"))
        fun takenKey(amount: Int, crate: String, kind: String): String =
            takenKey.formatArgs(amount, crate, kind, plural(amount, "key"), if (amount == 1) "was" else "were")
        fun gaveCrate(player: String, amount: Int, crate: String, kind: String, silent: Boolean = false): String =
            gaveCrate.formatArgs(player, amount, crate, kind, plural(amount, "crate")) + if (silent) silentTag else ""
        fun gaveCrateSelf(amount: Int, crate: String, kind: String): String =
            gaveCrateSelf.formatArgs(amount, crate, kind, plural(amount, "crate"))
        fun tookCrate(player: String, amount: Int, crate: String, kind: String, silent: Boolean = false): String =
            tookCrate.formatArgs(player, amount, crate, kind, plural(amount, "crate")) + if (silent) silentTag else ""
        fun tookCrateSelf(amount: Int, crate: String, kind: String): String =
            tookCrateSelf.formatArgs(amount, crate, kind, plural(amount, "crate"))
        fun receivedCrate(amount: Int, crate: String, kind: String): String =
            receivedCrate.formatArgs(amount, crate, kind, plural(amount, "crate"))
        fun takenCrate(amount: Int, crate: String, kind: String): String =
            takenCrate.formatArgs(amount, crate, kind, plural(amount, "crate"), if (amount == 1) "was" else "were")
        fun gaveAll(amount: Int, crate: String, kind: String, isCrate: Boolean, players: Int, silent: Boolean = false): String =
            gaveAll.formatArgs(amount, crate, kind, plural(amount, if (isCrate) "crate" else "key"), players, plural(players, "player")) +
                if (silent) silentTag else ""
        fun tookAll(totalTaken: Int, crate: String, kind: String, isCrate: Boolean, players: Int, silent: Boolean = false): String =
            tookAll.formatArgs(totalTaken, crate, kind, plural(totalTaken, if (isCrate) "crate" else "key"), players, plural(players, "player")) +
                if (silent) silentTag else ""
        fun nothingToTake(player: String, crate: String, kind: String, isCrate: Boolean): String =
            nothingToTake.formatArgs(player, crate, kind, if (isCrate) "crates" else "keys")
        fun nothingToTakeSelf(crate: String, kind: String, isCrate: Boolean): String =
            nothingToTakeSelf.formatArgs(crate, kind, if (isCrate) "crates" else "keys")
        fun nothingToTakeAll(crate: String, kind: String, isCrate: Boolean): String =
            nothingToTakeAll.formatArgs(crate, kind, if (isCrate) "crates" else "keys")
        fun offlineNeedsVirtual(player: String): String = offlineNeedsVirtual.formatArgs(player)
        fun openedFor(crate: String, player: String, silent: Boolean = false): String =
            openedFor.formatArgs(crate, player) + if (silent) silentTag else ""
        fun openedAll(crate: String, players: Int, silent: Boolean = false): String =
            openedAll.formatArgs(crate, players, plural(players, "player")) + if (silent) silentTag else ""
        fun openFailed(crate: String, player: String): String = openFailed.formatArgs(crate, player)
        fun deletedAll(count: Int, crate: String): String = deletedAll.formatArgs(count, crate, plural(count, "instance"))
        fun crateEnabled(crate: String): String = crateEnabled.formatArgs(crate)
        fun crateDisabled(crate: String): String = crateDisabled.formatArgs(crate)
        fun crateAlready(crate: String, state: String): String = crateAlready.formatArgs(crate, state)
        fun crateNotSaved(id: String, reason: String): String = crateNotSaved.formatArgs(id, reason)
        fun listEntry(id: String, state: String, rewards: Int, placed: Int): String =
            listEntry.formatArgs(id, state, rewards, placed, plural(rewards, "reward"))
        fun listMultiEntry(id: String, state: String, placed: Int): String =
            listMultiEntry.formatArgs(id, state, placed)
        fun historyHeader(player: String): String = historyHeader.formatArgs(player)
        fun historyEntry(time: String, crate: String, rewards: String): String = historyEntry.formatArgs(time, crate, rewards)
    }

    @Serializable
    data class EditorMessages(
        @SerialName("web-link")
        private val webLink: String = "$PREFIX&aWeb editor ready: &b{0}",
        @SerialName("web-stopped")
        private val webStopped: String = "&aStopped &f{0}&a active web editor {1}.",
        @SerialName("web-stopped-none")
        val webStoppedNone: String = "&7There are no active web editor sessions.",
        @SerialName("web-failed")
        private val webFailed: String = "&cCould not start web editor session: {0}",
        @SerialName("web-saved")
        private val webSaved: String = "$PREFIX&aSaved {0} &f{1}&a from web editor ({2}).",
        @SerialName("pending-held")
        private val pendingHeld: String = "$PREFIX&eShared edit &f#{0}&e for &f{1}&e from &f{2}&e. Use &b/xcrates edits apply {0}&e.",
        @SerialName("pending-applied")
        private val pendingApplied: String = "&aApplied shared edit #{0} ({1}).",
        @SerialName("pending-dropped")
        private val pendingDropped: String = "&eDropped shared edit #{0}.",
        @SerialName("pending-not-found")
        private val pendingNotFound: String = "There is no pending edit #{0}.",
        @SerialName("pending-none")
        val pendingNone: String = "&7There are no pending shared edits.",
        @SerialName("prompt-chat")
        private val promptChat: String = "$PREFIX&eType {0} in chat, or type &ccancel&e.",
        @SerialName("prompt-cancelled")
        val promptCancelled: String = "&7Edit canceled.",
        @SerialName("ingame-saved")
        private val ingameSaved: String = "$PREFIX&aSaved crate &f{0}&a.",
    ) {
        fun webLink(url: String): String = webLink.formatArgs(url)
        fun webStopped(count: Int): String = webStopped.formatArgs(count, plural(count, "session"))
        fun webFailed(reason: String): String = webFailed.formatArgs(reason)
        fun webSaved(kind: String, name: String, note: String): String = webSaved.formatArgs(kind, name, note)
        fun pendingHeld(id: Int, target: String, from: String): String = pendingHeld.formatArgs(id, target, from)
        fun pendingApplied(id: Int, target: String): String = pendingApplied.formatArgs(id, target)
        fun pendingDropped(id: Int): String = pendingDropped.formatArgs(id)
        fun pendingNotFound(id: Int): String = pendingNotFound.formatArgs(id)
        fun promptChat(what: String): String = promptChat.formatArgs(what)
        fun ingameSaved(crate: String): String = ingameSaved.formatArgs(crate)
    }

    @Serializable
    data class MigrateMessages(
        @SerialName("started")
        private val started: String = "$PREFIX&eMigrating from SpecializedCrates at &f{0}&e...",
        @SerialName("finished")
        private val finished: String = "$PREFIX&aMigration complete ({0}): &f{1}&a crates, &f{2}&a animations, &f{3}&a menus, &f{4}&a placed crates, &f{5}&a player records.",
        @SerialName("warning-count")
        private val warningCount: String = "&e{0} {1} logged (see console for full details).",
        @SerialName("source-missing")
        private val sourceMissing: String = "&cMigration source folder not found: {0}",
        @SerialName("menus-reload-hint")
        private val menusReloadHint: String = "Run /xmenu reload to load the {0} generated XaliMenu {1}.",
        @SerialName("failed")
        private val failed: String = "Migration failed: {0}",
    ) {
        fun started(path: String): String = started.formatArgs(path)
        fun finished(mode: String, crates: Int, anims: Int, menus: Int, placed: Int, players: Int): String =
            finished.formatArgs(mode, crates, anims, menus, placed, players)
        fun warningCount(count: Int): String =
            warningCount.formatArgs(count, if (count == 1) "warning was" else "warnings were")
        fun sourceMissing(path: String): String = sourceMissing.formatArgs(path)
        fun menusReloadHint(count: Int): String = menusReloadHint.formatArgs(count, plural(count, "menu"))
        fun failed(reason: String): String = failed.formatArgs(reason)
    }
}
