package mc.xalitoria.crates.paper.data.config

import com.charleskorn.kaml.YamlComment
import com.xalitoria.util.strings.TimeWords
import com.xalitoria.util.strings.SafeFiller
import com.xalitoria.util.serial.message.State
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import com.xalitoria.util.strings.CommandMessages
import com.xalitoria.util.strings.Heading

private const val HEAD = "${Heading.PREFIX}CRATES${Heading.SUFFIX}"
private const val PREFIX = "$HEAD "

/**
 * Every player-facing message for XaliCrates, saved in `language/<language>.yml`. A `{name}` is filled in by the plugin, and each message says
 * which it takes. Text that players typed is made safe on its way in (see `SafeFiller` in util); crate, key and reward names keep their colors.
 */
@Serializable
data class MessageConfig(
    val commands: Commands = Commands(),
    val crate: CrateMessages = CrateMessages(),
    val keys: KeyMessages = KeyMessages(),
    val lucky: LuckyMessages = LuckyMessages(),
    val admin: AdminMessages = AdminMessages(),
    val editor: EditorMessages = EditorMessages(),
    val tools: ToolMessages = ToolMessages(),
    val migrate: MigrateMessages = MigrateMessages(),
    val extensions: ExtensionMessages = ExtensionMessages(),
    @YamlComment("Localized time units for cooldowns and durations.")
    val words: TimeWords = TimeWords(),
) {
    /** General command, help, reload, and error templates. */
    @Serializable
    data class Commands(
        @SerialName("no-permission")
        val noPermission: String = CommandMessages.NO_PERMISSION,
        @SerialName("player-only")
        val playerOnly: String = CommandMessages.PLAYER_ONLY,
        @YamlComment("Placeholders: {player}")
        @SerialName("player-not-found")
        private val playerNotFound: String = CommandMessages.PLAYER_NOT_FOUND,
        @SerialName("no-online-players")
        val noOnlinePlayers: String = "There are no online players.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("unknown-crate")
        private val unknownCrate: String = "There is no crate called {crate}.",
        @YamlComment("Placeholders: {world}")
        @SerialName("unknown-world")
        private val unknownWorld: String = "There is no world called {world}.",
        @SerialName("preview-menu-missing")
        val previewMenuMissing: String = "Preview menu is not loaded in XaliMenu. Run /xmenu reload.",
        @YamlComment("Placeholders: {label}")
        private val help: String = """
            $HEAD &dHELP
            &d/{label} &r- open the virtual crates menu
            &d/{label} &rpreview <crate> &7- preview a crate's rewards
            &d/{label} &rkeys [list|send <player> <crate> [amount]] &7- view or send virtual keys
            &d/{label} &rclaim [crate [amount|all]] &7- withdraw virtual keys as physical keys
            &d/{label} &rdeposit [crate [amount|all]] &7- deposit physical keys into virtual storage
            &d/{label} &rhistory [limit] &7- view your recent crate openings
            &d/{label} &rluckychest [on|off] &7- toggle lucky chest spawns
        """.trimIndent(),
        @YamlComment("Placeholders: {label}")
        @SerialName("admin-help")
        private val adminHelp: String = """
            &d/{label} &rlist &7- list the crates
            &d/{label} &rinfo <crate> &7- show a crate
            &d/{label} &renable|disable <crate> &7- turn a crate on or off at once
            &d/{label} &ropen <crate> [player|all] [force] [-s] &7- open a crate for yourself or players
            &d/{label} &rkeys <player> &7- view a player's virtual keys
            &d/{label} &rhistory view <player> [limit] &7- view a player's opening history
            &d/{label} &rodds <crate> | simulate <crate> [rolls] &7- show or try a crate's chances
            &d/{label} &rplaced [crate] [page] &7- list the placed crates
            &d/{label} &rreset cooldown <player> [crate] &7- clear a player's cooldowns
            &d/{label} &rlookup [key <serial> | player <name>] &7- follow a physical key, or the one you hold
            &d/{label} &rerrors|reload|debug|particles &7- config problems, reload, debug log, ambient particles
            &d/{label} &rmenus reset [menu] &7- put the shipped menus back, keeping yours as .conf.bak
            &d/{label} &ranimations reset [animation] &7- restore provided animation files, keeping yours as .yml.bak
            &d/{label} &rextensions [list|info <id>|reload] &7- list, inspect, or reload code extensions
        """.trimIndent(),
        @YamlComment("Placeholders: {label}")
        @SerialName("give-help")
        private val giveHelp: String = """
            &d/{label} &rgive <player|all> <crate> [amount] [key|crate] [virtual] [-s] &7- give keys or crates
            &d/{label} &rtake <player|all> <crate> [amount] [key|crate] [virtual] [-s] &7- take keys or crates
            &d/{label} &rtest <crate> <reward> [player] [dry] [-s] &7- test a reward with its effects, or dry-run it
            &d/{label} &rgrant <player> <crate> <reward> &7- give one reward, without an opening
            &d/{label} &rrevoke <serial> &7- cancel a physical key
        """.trimIndent(),
        @YamlComment("Placeholders: {label}")
        @SerialName("edit-help")
        private val editHelp: String = """
            &d/{label} &rset <crate> [<world> <x> <y> <z>] &7- place a crate where you look, or at a position
            &d/{label} &runset [all <crate>] &7- remove the crate you look at, or every placed one of a crate
            &d/{label} &rcreate <id> | clone <crate> <id> | delete <crate> &7- make, copy or delete a crate
            &d/{label} &radd reward <crate> [weight] &7- make a reward of the item in your hand
            &d/{label} &reditor [crate] &7- open the in-game crate editor
            &d/{label} &rweb [crate] [auto-reload]|stop &7- open the web editor
            &d/{label} &rshare [readonly] [crate]|stop &7- share a web editor link
            &d/{label} &redits [inspect|apply|drop <id>] &7- inspect or approve held web edits
        """.trimIndent(),
        @YamlComment("Placeholders: {label}")
        @SerialName("migrate-help")
        private val migrateHelp: String = """
            &d/{label} &rmigrate specializedcrates|crazycrates|excellentcrates [path] [--dry-run] [--overwrite] [--skip-data] &7- migrate from another crates plugin
        """.trimIndent(),
        @YamlComment("Placeholders: {crates}, {animations}")
        private val reload: String = "Configuration reloaded: {crates|number} {crates|plural:crate,crates}, {animations|number} {animations|plural:animation,animations}.",
        @YamlComment("Placeholders: {files}, {label}")
        @SerialName("reload-problems")
        private val reloadProblems: String = "Found problems in {files|number} {files|plural:file,files}. Run /{label} errors for details.",
        @YamlComment("Placeholders: {menus}")
        @SerialName("menus-reset")
        private val menusReset: String = CommandMessages.MENUS_RESET,
        @SerialName("menus-current")
        val menusCurrent: String = CommandMessages.MENUS_CURRENT,
        @YamlComment("Placeholders: {menu}, {available}")
        @SerialName("menus-unknown")
        private val menusUnknown: String = CommandMessages.MENUS_UNKNOWN,
        @YamlComment("Placeholders: {animations}")
        @SerialName("animations-reset")
        private val animationsReset: String = "Restored default animation files: {animations}. Any previous file is kept beside it as .yml.bak.",
        @SerialName("animations-current")
        val animationsCurrent: String = "Nothing to reset: those animation files already match the defaults.",
        @YamlComment("Placeholders: {animation}, {available}")
        @SerialName("animations-unknown")
        private val animationsUnknown: String = "There is no default animation {animation}. Defaults: {available}.",
        @YamlComment("Placeholders: {reason}")
        @SerialName("reload-failed")
        private val reloadFailed: String = "Configuration could not be reloaded: {reason}",
        val debug: State = State(CommandMessages.DEBUG_ON, CommandMessages.DEBUG_OFF),
        val particles: State = State("Ambient crate particles are on.", "Ambient crate particles are off."),
        @SerialName("unexpected-error")
        val unexpectedError: String = CommandMessages.UNEXPECTED_ERROR,
    ) {
        fun playerNotFound(filler: SafeFiller, name: String): String =
            filler.fill(playerNotFound, "player" to name)
        fun unknownCrate(filler: SafeFiller, id: String): String =
            filler.fill(unknownCrate, "crate" to id)
        fun unknownWorld(filler: SafeFiller, world: String): String =
            filler.fill(unknownWorld, "world" to world)
        fun reload(filler: SafeFiller, crates: Int, animations: Int): String =
            filler.fill(reload, "crates" to crates, "animations" to animations)
        fun reloadProblems(filler: SafeFiller, files: Int, label: String): String =
            filler.fill(reloadProblems, "files" to files, "label" to label)
        fun reloadFailed(filler: SafeFiller, reason: String): String =
            filler.fill(reloadFailed, "reason" to reason)
        fun menusReset(filler: SafeFiller, menus: String): String =
            filler.fill(menusReset, "menus" to menus)
        fun menusUnknown(filler: SafeFiller, name: String, menus: String): String =
            filler.fill(menusUnknown, "menu" to name, "available" to menus)
        fun animationsReset(filler: SafeFiller, animations: String): String =
            filler.fill(animationsReset, "animations" to animations)
        fun animationsUnknown(filler: SafeFiller, name: String, available: String): String =
            filler.fill(animationsUnknown, "animation" to name, "available" to available)
        /** The help of the sections a sender may run: the player's own, and the staff's by what they hold. */
        fun help(filler: SafeFiller, label: String, admin: Boolean = false, give: Boolean = false, edit: Boolean = false, migrate: Boolean = false): String =
            listOfNotNull(
                help,
                adminHelp.takeIf { admin },
                giveHelp.takeIf { give },
                editHelp.takeIf { edit },
                migrateHelp.takeIf { migrate },
            ).joinToString("\n") { filler.fill(it, "label" to label) }
    }

    /** Crate opening, cooldown, confirmation, full-inventory, and win announcement templates. */
    @Serializable
    data class CrateMessages(
        val disabled: String = "&cThis crate is currently disabled.",
        @SerialName("disabled-admin")
        val disabledAdmin: String = "&7Check &e/xcrates errors &7for details.",
        @SerialName("no-permission")
        val noPermission: String = "&cYou do not have permission to open this crate.",
        @YamlComment("Placeholders: {slots}")
        @SerialName("inventory-full")
        private val inventoryFull: String = "&cYou need at least {slots|number} free inventory {slots|plural:slot,slots} to open this crate.",
        @YamlComment("Placeholders: {reward}")
        @SerialName("overflow-redeem")
        private val overflowRedeem: String = "$PREFIX&eYour inventory was full; &f{reward} &ewas sent to &b/redeem&e.",
        @YamlComment("Placeholders: {crate}, {key}")
        @SerialName("missing-key")
        private val missingKey: String = "&cYou need a {key}&c to open {crate}&c.",
        @YamlComment("Placeholders: {crate}, {key}")
        @SerialName("hold-key")
        private val holdKey: String = "&cHold a {key}&c in your hand to open {crate}&c.",
        @YamlComment("Placeholders: {crate}, {key}")
        @SerialName("hold-key-main-hand")
        private val holdKeyMainHand: String = "&cHold a {key}&c in your main hand to open {crate}&c.",
        @YamlComment("Placeholders: {crate}, {key}")
        @SerialName("physical-key-required")
        private val physicalKeyRequired: String = "&cYou need a physical {key}&c to open {crate}&c. Use &f/crates claim &cto withdraw virtual keys.",
        @YamlComment("Placeholders: {crate}, {key}")
        @SerialName("virtual-key-required")
        private val virtualKeyRequired: String = "&cYou need a virtual {key}&c to open {crate}&c. Use &f/crates deposit &cto deposit physical keys.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("missing-virtual-crate")
        private val missingVirtualCrate: String = "&cYou don't have a virtual {crate}&c crate.",
        @YamlComment("Placeholders: {cost}, {crate}")
        @SerialName("insufficient-funds")
        private val insufficientFunds: String = "&cYou need {cost} to open {crate}&c.",
        @SerialName("already-opening")
        val alreadyOpening: String = "&cYou are already opening a crate.",
        @SerialName("max-opening")
        val maxOpening: String = "&cToo many crates are opening right now. Try again shortly.",
        @SerialName("deny-creative")
        val denyCreative: String = "&cYou cannot do that in creative mode.",
        @YamlComment("Placeholders: {time}, {crate}")
        private val cooldown: String = "&cYou must wait {time|duration} before opening {crate}&c again.",
        @YamlComment("Placeholders: {time}, {crate}")
        @SerialName("confirm-open")
        private val confirmOpen: String = "$PREFIX&eClick again within &f{time|duration}&e to confirm opening {crate}&e.",
        @YamlComment("Placeholders: {time}, {crate}, {count}")
        @SerialName("confirm-open-all")
        private val confirmOpenAll: String = "$PREFIX&eWarning: shift-click again within &f{time|duration}&e to open &f{count|number}x &r{crate}&e at once.",
        @YamlComment("Placeholders: {reward}, {fallback}")
        @SerialName("fallback-awarded")
        private val fallbackAwarded: String = "$PREFIX&eYou already unlocked {reward}&e, so you received {fallback}&e instead.",
        @SerialName("denied-place")
        val deniedPlace: String = "&cYou cannot place this crate here.",
        @SerialName("denied-place-static")
        val deniedPlaceStatic: String = "&cYou don't have permission to place static crates.",
        @YamlComment("Placeholders: {crate}, {location}")
        @SerialName("placed-success")
        private val placedSuccess: String = "$PREFIX&aPlaced {crate}&a at &f{location}&a.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("removed-success")
        private val removedSuccess: String = "$PREFIX&aRemoved placed {crate}&a.",
        @YamlComment("Placeholders: {count}, {crate}")
        @SerialName("batch-opened")
        private val batchOpened: String = "$PREFIX&aOpened &f{count|number}x &r{crate}&a.",
        @YamlComment("Placeholders: {count}")
        @SerialName("pending-delivered")
        private val pendingDelivered: String = "$PREFIX&aDelivered &f{count|number} &apending crate {count|plural:reward,rewards}.",
        @SerialName("cannot-break-crate")
        val cannotBreakCrate: String = "$PREFIX&eThis block is a placed crate. Sneak-break or run &f/xcrates unset &eto remove it.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("all-rewards-won")
        private val allRewardsWon: String = "&cYou have already won every available reward in {crate}&c.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("reroll-title")
        private val rerollTitle: String = "&8&l> &d{crate} &7(Claim / Reroll)",
        @YamlComment("Placeholders: {cost}")
        @SerialName("reroll-insufficient-funds")
        private val rerollInsufficientFunds: String = "&cYou need {cost} to reroll this reward.",
        @YamlComment("Placeholders: {remaining}")
        @SerialName("reroll-done")
        private val rerollDone: String = "$PREFIX&eRerolled! &7({remaining|number} {remaining|plural:reroll,rerolls} left)",
        @SerialName("reroll-none-left")
        val rerollNoneLeft: String = "&cYou have no rerolls left for this opening.",
        @YamlComment("Placeholders: {amount}, {crate}")
        @SerialName("void-rescued")
        private val voidRescued: String = "$PREFIX&aRescued &f{amount|number}x &r{crate}&a {amount|plural:crate,crates} from the void into your virtual crates.",
    ) {
        fun inventoryFull(filler: SafeFiller, slots: Int): String =
            filler.fill(inventoryFull, "slots" to slots)
        fun overflowRedeem(filler: SafeFiller, reward: String): String =
            filler.fillExcept(overflowRedeem, setOf("reward"), "reward" to reward)
        fun missingKey(filler: SafeFiller, crate: String, key: String): String =
            filler.fillExcept(missingKey, setOf("crate", "key"), "crate" to crate, "key" to key)
        fun holdKey(filler: SafeFiller, crate: String, key: String): String =
            filler.fillExcept(holdKey, setOf("crate", "key"), "crate" to crate, "key" to key)
        fun holdKeyMainHand(filler: SafeFiller, crate: String, key: String): String =
            filler.fillExcept(holdKeyMainHand, setOf("crate", "key"), "crate" to crate, "key" to key)
        fun physicalKeyRequired(filler: SafeFiller, crate: String, key: String): String =
            filler.fillExcept(physicalKeyRequired, setOf("crate", "key"), "crate" to crate, "key" to key)
        fun virtualKeyRequired(filler: SafeFiller, crate: String, key: String): String =
            filler.fillExcept(virtualKeyRequired, setOf("crate", "key"), "crate" to crate, "key" to key)
        fun missingVirtualCrate(filler: SafeFiller, crate: String): String =
            filler.fillExcept(missingVirtualCrate, setOf("crate"), "crate" to crate)
        fun insufficientFunds(filler: SafeFiller, cost: String, crate: String): String =
            filler.fillExcept(insufficientFunds, setOf("cost", "crate"), "cost" to cost, "crate" to crate)
        fun cooldown(filler: SafeFiller, seconds: Long, crate: String): String =
            filler.fillExcept(cooldown, setOf("crate"), "time" to seconds, "crate" to crate)
        fun confirmOpen(filler: SafeFiller, seconds: Long, crate: String): String =
            filler.fillExcept(confirmOpen, setOf("crate"), "time" to seconds, "crate" to crate)
        fun confirmOpenAll(filler: SafeFiller, seconds: Long, crate: String, count: Int): String =
            filler.fillExcept(confirmOpenAll, setOf("crate"), "time" to seconds, "crate" to crate, "count" to count)
        fun fallbackAwarded(filler: SafeFiller, original: String, fallback: String): String =
            filler.fillExcept(fallbackAwarded, setOf("reward", "fallback"), "reward" to original, "fallback" to fallback)
        fun placedSuccess(filler: SafeFiller, crate: String, location: String): String =
            filler.fillExcept(placedSuccess, setOf("crate"), "crate" to crate, "location" to location)
        fun removedSuccess(filler: SafeFiller, crate: String): String =
            filler.fillExcept(removedSuccess, setOf("crate"), "crate" to crate)
        fun batchOpened(filler: SafeFiller, count: Int, crate: String): String =
            filler.fillExcept(batchOpened, setOf("crate"), "count" to count, "crate" to crate)
        fun pendingDelivered(filler: SafeFiller, count: Int): String =
            filler.fill(pendingDelivered, "count" to count)
        fun allRewardsWon(filler: SafeFiller, crate: String): String =
            filler.fillExcept(allRewardsWon, setOf("crate"), "crate" to crate)
        fun rerollTitle(filler: SafeFiller, crate: String): String =
            filler.fillExcept(rerollTitle, setOf("crate"), "crate" to crate)
        fun rerollInsufficientFunds(filler: SafeFiller, cost: String): String =
            filler.fillExcept(rerollInsufficientFunds, setOf("cost"), "cost" to cost)
        fun rerollDone(filler: SafeFiller, remaining: Int): String =
            filler.fill(rerollDone, "remaining" to remaining)
        fun voidRescued(filler: SafeFiller, amount: Int, crate: String): String =
            filler.fillExcept(voidRescued, setOf("crate"), "amount" to amount, "crate" to crate)
    }

    /** Code extension listing, inspection, and reload messages. */
    @Serializable
    data class ExtensionMessages(
        val none: String = "No extension jars are installed in plugins/XaliCrates/extensions/.",
        @YamlComment("Placeholders: {count}")
        private val header: String = "$HEAD &dEXTENSIONS &7({count|number})",
        @YamlComment("Placeholders: {id}, {version}, {author}, {state}")
        private val line: String = "&d{id} &7v{version} by &f{author} &7- {state}",
        @YamlComment("Placeholders: {file}, {reason}")
        private val problem: String = "&e{file}&7: {reason}",
        @YamlComment("Placeholders: {id}")
        private val unknown: String = "No extension called {id} is loaded.",
        @YamlComment("Placeholders: {id}, {version}, {author}")
        @SerialName("info-header")
        private val infoHeader: String = "$HEAD &dEXTENSION &f{id} &7v{version} by {author}",
        @YamlComment("Placeholders: {key}, {value}")
        @SerialName("info-line")
        private val infoLine: String = "&7{key}: &f{value}",
        @SerialName("added-none")
        val addedNone: String = "none",
        @SerialName("state-registered")
        val stateRegistered: String = "&aregistered",
        @YamlComment("Placeholders: {plugins}")
        @SerialName("state-waiting")
        private val stateWaiting: String = "&ewaiting for {plugins}",
        @SerialName("state-skipped")
        val stateSkipped: String = "&7skipped",
        @YamlComment("Placeholders: {reason}")
        @SerialName("state-failed")
        private val stateFailed: String = "&cfailed: {reason}",
        @YamlComment("Placeholders: {registered}, {total}, {problems}")
        private val reloaded: String = "Reloaded extensions: {registered|number}/{total|number} registered ({problems|number} broken {problems|plural:jar,jars}).",
    ) {
        fun header(filler: SafeFiller, count: Int): String = filler.fill(header, "count" to count)
        fun line(filler: SafeFiller, id: String, version: String, author: String, state: String): String =
            filler.fillExcept(line, setOf("state"), "id" to id, "version" to version, "author" to author, "state" to state)
        fun problem(filler: SafeFiller, file: String, reason: String): String =
            filler.fill(problem, "file" to file, "reason" to reason)
        fun unknown(filler: SafeFiller, id: String): String = filler.fill(unknown, "id" to id)
        fun infoHeader(filler: SafeFiller, id: String, version: String, author: String): String =
            filler.fill(infoHeader, "id" to id, "version" to version, "author" to author)
        fun infoLine(filler: SafeFiller, key: String, value: String): String =
            filler.fillExcept(infoLine, setOf("value"), "key" to key, "value" to value)
        fun stateWaiting(filler: SafeFiller, plugins: String): String = filler.fill(stateWaiting, "plugins" to plugins)
        fun stateFailed(filler: SafeFiller, reason: String): String = filler.fill(stateFailed, "reason" to reason)
        fun reloaded(filler: SafeFiller, registered: Int, total: Int, problems: Int): String =
            filler.fill(reloaded, "registered" to registered, "total" to total, "problems" to problems)
    }

    /** Physical and virtual key balance, send, deposit, and validation templates. */
    @Serializable
    data class KeyMessages(
        @YamlComment("Placeholders: {player}")
        private val header: String = "$PREFIX&dVirtual Keys &7({player})",
        @YamlComment("Placeholders: {crate}, {keys}, {crates}")
        private val entry: String = "&d{crate} &7- &f{keys|number} {keys|plural:key,keys} &7/ &f{crates|number} {crates|plural:crate,crates}",
        val empty: String = "&7No virtual keys or crates.",
        @SerialName("sending-disabled")
        val sendingDisabled: String = "&cSending virtual keys to other players is disabled.",
        @SerialName("cannot-send-self")
        val cannotSendSelf: String = "You cannot send keys to yourself.",
        @YamlComment("Placeholders: {amount}, {crate}")
        @SerialName("not-enough")
        private val notEnough: String = "&cYou don't have {amount|number} virtual {amount|plural:key,keys} for {crate}&c.",
        @YamlComment("Placeholders: {amount}, {crate}, {player}")
        @SerialName("sent")
        private val sent: String = "$PREFIX&aSent &f{amount|number}x &r{crate}&a virtual {amount|plural:key,keys} to &f{player}&a.",
        @YamlComment("Placeholders: {amount}, {crate}, {player}")
        @SerialName("received-from")
        private val receivedFrom: String = "$PREFIX&aYou received &f{amount|number}x &r{crate}&a virtual {amount|plural:key,keys} from &f{player}&a.",
        @YamlComment("Placeholders: {amount}, {crate}")
        @SerialName("claimed")
        private val claimed: String = "$PREFIX&aClaimed &f{amount|number}x &r{crate}&a physical {amount|plural:key,keys}.",
        @YamlComment("Placeholders: {amount}, {crate}")
        @SerialName("deposited")
        private val deposited: String = "$PREFIX&aDeposited &f{amount|number}x &r{crate}&a {amount|plural:key,keys} into virtual storage.",
        @SerialName("deposit-disabled")
        val depositDisabled: String = "&cDepositing physical keys is disabled.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("none-to-deposit")
        private val noneToDeposit: String = "&cYou have no physical {crate}&c keys in your inventory.",
        @SerialName("none-to-deposit-any")
        val noneToDepositAny: String = "&cYou have no physical crate keys in your inventory.",
        @SerialName("none-to-claim")
        val noneToClaim: String = "&cYou have no virtual keys to claim.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("none-to-claim-crate")
        private val noneToClaimCrate: String = "&cYou have no virtual {crate}&c keys to claim.",
        @SerialName("no-room-to-claim")
        val noRoomToClaim: String = "&cMake room in your inventory first: physical keys do not stack.",
        @YamlComment("Placeholders: {serial}")
        @SerialName("invalid-used")
        private val invalidUsed: String = "$PREFIX&cThat key (#{serial}) was already used. The copy was removed.",
        @YamlComment("Placeholders: {serial}")
        @SerialName("invalid-unknown")
        private val invalidUnknown: String = "$PREFIX&cThat is not a real key (#{serial}). It was removed.",
        @YamlComment("Placeholders: {serial}")
        @SerialName("invalid-revoked")
        private val invalidRevoked: String = "$PREFIX&cThat key (#{serial}) was canceled by staff. It was removed.",
        @SerialName("untracked")
        val untracked: String = "&cThat key has no serial number and cannot be used any more. Ask staff for a new one.",
        @SerialName("not-in-creative")
        val notInCreative: String = "&cPhysical keys cannot be used in creative mode.",
        @SerialName("ledger-failed")
        val ledgerFailed: String = "&cYour keys could not be checked right now. Nothing was used; try again shortly.",
        @YamlComment("Placeholders: {player}, {type}, {crate}, {serial}, {detail}")
        @SerialName("alert")
        private val alert: String = "$PREFIX&c{player} used a {type} key for {crate}: #{serial} &7{detail}",
        @YamlComment("Placeholders: {amount}, {crate}")
        @SerialName("void-rescued")
        private val voidRescued: String = "$PREFIX&aRescued &f{amount|number}x &r{crate}&a {amount|plural:key,keys} from the void into your virtual keys.",
    ) {
        fun invalidUsed(filler: SafeFiller, serial: String): String = filler.fill(invalidUsed, "serial" to serial)
        fun invalidUnknown(filler: SafeFiller, serial: String): String = filler.fill(invalidUnknown, "serial" to serial)
        fun invalidRevoked(filler: SafeFiller, serial: String): String = filler.fill(invalidRevoked, "serial" to serial)
        fun alert(filler: SafeFiller, player: String, type: String, crate: String, serial: String, detail: String): String =
            filler.fill(alert, "player" to player, "type" to type, "crate" to crate, "serial" to serial, "detail" to detail)
        fun header(filler: SafeFiller, player: String): String =
            filler.fill(header, "player" to player)
        fun entry(filler: SafeFiller, crate: String, keys: Int, crates: Int): String =
            filler.fillExcept(entry, setOf("crate"), "crate" to crate, "keys" to keys, "crates" to crates)
        fun notEnough(filler: SafeFiller, amount: Int, crate: String): String =
            filler.fillExcept(notEnough, setOf("crate"), "amount" to amount, "crate" to crate)
        fun sent(filler: SafeFiller, amount: Int, crate: String, target: String): String =
            filler.fillExcept(sent, setOf("crate"), "amount" to amount, "crate" to crate, "player" to target)
        fun receivedFrom(filler: SafeFiller, amount: Int, crate: String, sender: String): String =
            filler.fillExcept(receivedFrom, setOf("crate"), "amount" to amount, "crate" to crate, "player" to sender)
        fun claimed(filler: SafeFiller, amount: Int, crate: String): String =
            filler.fillExcept(claimed, setOf("crate"), "amount" to amount, "crate" to crate)
        fun deposited(filler: SafeFiller, amount: Int, crate: String): String =
            filler.fillExcept(deposited, setOf("crate"), "amount" to amount, "crate" to crate)
        fun noneToDeposit(filler: SafeFiller, crate: String): String =
            filler.fillExcept(noneToDeposit, setOf("crate"), "crate" to crate)
        fun noneToClaimCrate(filler: SafeFiller, crate: String): String =
            filler.fillExcept(noneToClaimCrate, setOf("crate"), "crate" to crate)
        fun voidRescued(filler: SafeFiller, amount: Int, crate: String): String =
            filler.fillExcept(voidRescued, setOf("crate"), "amount" to amount, "crate" to crate)
    }

    /** Lucky-chest spawn and toggle message templates. */
    @Serializable
    data class LuckyMessages(
        val toggle: State = State("Lucky chest spawns are on.", "Lucky chest spawns are off."),
        @YamlComment("Placeholders: {crate}")
        private val spawned: String = "$PREFIX&aA lucky {crate}&a appeared!",
    ) {
        fun spawned(filler: SafeFiller, crate: String): String =
            filler.fillExcept(spawned, setOf("crate"), "crate" to crate)
    }

    /** Administrator crate, key, placement, and menu management templates. */
    @Serializable
    data class AdminMessages(
        @YamlComment("Placeholders: {player}, {amount}, {crate}, {kind}")
        @SerialName("gave-key")
        private val gaveKey: String = "&aGave &f{player}&a &f{amount|number}x &r{crate}&a {kind} {amount|plural:key,keys}.",
        @YamlComment("Placeholders: {amount}, {crate}, {kind}")
        @SerialName("gave-key-self")
        private val gaveKeySelf: String = "&aGave yourself &f{amount|number}x &r{crate}&a {kind} {amount|plural:key,keys}.",
        @YamlComment("Placeholders: {player}, {amount}, {crate}, {kind}")
        @SerialName("took-key")
        private val tookKey: String = "&aTook &f{amount|number}x &r{crate}&a {kind} {amount|plural:key,keys} from &f{player}&a.",
        @YamlComment("Placeholders: {amount}, {crate}, {kind}")
        @SerialName("took-key-self")
        private val tookKeySelf: String = "&aTook &f{amount|number}x &r{crate}&a {kind} {amount|plural:key,keys} from yourself.",
        @YamlComment("Placeholders: {amount}, {crate}, {kind}")
        @SerialName("received-key")
        private val receivedKey: String = "$PREFIX&aYou received &f{amount|number}x &r{crate}&a {kind} {amount|plural:key,keys}.",
        @YamlComment("Placeholders: {amount}, {crate}, {kind}")
        @SerialName("taken-key")
        private val takenKey: String = "$PREFIX&f{amount|number}x &r{crate}&e {kind} {amount|plural:key,keys} {amount|plural:was,were} taken from you.",
        @YamlComment("Placeholders: {player}, {amount}, {crate}, {kind}")
        @SerialName("gave-crate")
        private val gaveCrate: String = "&aGave &f{player}&a &f{amount|number}x &r{crate}&a {kind} {amount|plural:crate,crates}.",
        @YamlComment("Placeholders: {amount}, {crate}, {kind}")
        @SerialName("gave-crate-self")
        private val gaveCrateSelf: String = "&aGave yourself &f{amount|number}x &r{crate}&a {kind} {amount|plural:crate,crates}.",
        @YamlComment("Placeholders: {player}, {amount}, {crate}, {kind}")
        @SerialName("took-crate")
        private val tookCrate: String = "&aTook &f{amount|number}x &r{crate}&a {kind} {amount|plural:crate,crates} from &f{player}&a.",
        @YamlComment("Placeholders: {amount}, {crate}, {kind}")
        @SerialName("took-crate-self")
        private val tookCrateSelf: String = "&aTook &f{amount|number}x &r{crate}&a {kind} {amount|plural:crate,crates} from yourself.",
        @YamlComment("Placeholders: {amount}, {crate}, {kind}")
        @SerialName("received-crate")
        private val receivedCrate: String = "$PREFIX&aYou received &f{amount|number}x &r{crate}&a {kind} {amount|plural:crate,crates}.",
        @YamlComment("Placeholders: {amount}, {crate}, {kind}")
        @SerialName("taken-crate")
        private val takenCrate: String = "$PREFIX&f{amount|number}x &r{crate}&e {kind} {amount|plural:crate,crates} {amount|plural:was,were} taken from you.",
        @YamlComment("Placeholders: {amount}, {crate}, {kind}, {players}")
        @SerialName("gave-all-keys")
        private val gaveAllKeys: String = "&aGave &f{amount|number}x &r{crate}&a {kind} {amount|plural:key,keys} to &f{players|number}&a online {players|plural:player,players}.",
        @YamlComment("Placeholders: {amount}, {crate}, {kind}, {players}")
        @SerialName("gave-all-crates")
        private val gaveAllCrates: String = "&aGave &f{amount|number}x &r{crate}&a {kind} {amount|plural:crate,crates} to &f{players|number}&a online {players|plural:player,players}.",
        @YamlComment("Placeholders: {amount}, {crate}, {kind}, {players}")
        @SerialName("took-all-keys")
        private val tookAllKeys: String = "&aTook &f{amount|number}x &r{crate}&a {kind} {amount|plural:key,keys} from &f{players|number}&a online {players|plural:player,players}.",
        @YamlComment("Placeholders: {amount}, {crate}, {kind}, {players}")
        @SerialName("took-all-crates")
        private val tookAllCrates: String = "&aTook &f{amount|number}x &r{crate}&a {kind} {amount|plural:crate,crates} from &f{players|number}&a online {players|plural:player,players}.",
        @YamlComment("Placeholders: {player}, {crate}, {kind}")
        @SerialName("nothing-to-take-keys")
        private val nothingToTakeKeys: String = "{player} has no {crate}&c {kind} keys to take.",
        @YamlComment("Placeholders: {player}, {crate}, {kind}")
        @SerialName("nothing-to-take-crates")
        private val nothingToTakeCrates: String = "{player} has no {crate}&c {kind} crates to take.",
        @YamlComment("Placeholders: {crate}, {kind}")
        @SerialName("nothing-to-take-self-keys")
        private val nothingToTakeSelfKeys: String = "You have no {crate}&c {kind} keys to take.",
        @YamlComment("Placeholders: {crate}, {kind}")
        @SerialName("nothing-to-take-self-crates")
        private val nothingToTakeSelfCrates: String = "You have no {crate}&c {kind} crates to take.",
        @YamlComment("Placeholders: {crate}, {kind}")
        @SerialName("nothing-to-take-all-keys")
        private val nothingToTakeAllKeys: String = "No online players had any {crate}&c {kind} keys to take.",
        @YamlComment("Placeholders: {crate}, {kind}")
        @SerialName("nothing-to-take-all-crates")
        private val nothingToTakeAllCrates: String = "No online players had any {crate}&c {kind} crates to take.",
        @YamlComment("Placeholders: {player}")
        @SerialName("offline-needs-virtual")
        private val offlineNeedsVirtual: String = "{player} is offline. Add virtual to modify virtual balances offline.",
        @SerialName("silent-tag")
        val silentTag: String = " &8(silent)",
        @YamlComment("Placeholders: {crate}, {player}")
        @SerialName("opened-for")
        private val openedFor: String = "&aOpened {crate}&a for &f{player}&a.",
        @YamlComment("Placeholders: {crate}, {players}")
        @SerialName("opened-all")
        private val openedAll: String = "&aOpened {crate}&a for &f{players|number}&a online {players|plural:player,players}.",
        @YamlComment("Placeholders: {crate}, {player}")
        @SerialName("open-failed")
        private val openFailed: String = "Could not open {crate}&c for {player}.",
        @YamlComment("Placeholders: {count}, {crate}")
        @SerialName("deleted-all")
        private val deletedAll: String = "&aRemoved &f{count|number}&a placed {count|plural:instance,instances} of {crate}&a.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("crate-enabled")
        private val crateEnabled: String = "&a{crate}&a is now enabled.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("crate-disabled")
        private val crateDisabled: String = "&c{crate}&c is now disabled. Nobody can open it until it is enabled again.",
        @YamlComment("Placeholders: {crate}, {state}")
        @SerialName("crate-already")
        private val crateAlready: String = "&7{crate}&7 is already {state}&7.",
        @YamlComment("Placeholders: {crate}, {reason}")
        @SerialName("crate-not-saved")
        private val crateNotSaved: String = "The change is on until the next reload or restart, but {crate}.yml could not be saved: {reason}",
        @SerialName("no-crate-targeted")
        val noCrateTargeted: String = "&cLook at a block within 6 blocks.",
        @SerialName("not-a-placed-crate")
        val notAPlacedCrate: String = "&cThere is no placed crate at that block.",
        @SerialName("list-header")
        val listHeader: String = "$PREFIX&dLoaded Crates",
        @SerialName("list-empty")
        val listEmpty: String = "&7No crates are loaded.",
        @YamlComment("Placeholders: {crate}, {state}, {rewards}, {placed}")
        @SerialName("list-entry")
        private val listEntry: String = "&d{crate} &7- {state} &8({rewards|number} {rewards|plural:reward,rewards}, {placed|number} placed)",
        @YamlComment("Placeholders: {crate}, {state}, {placed}")
        @SerialName("list-multi-entry")
        private val listMultiEntry: String = "&d{crate} &7- {state} &8(multi-crate, {placed|number} placed)",
        @SerialName("errors-header")
        val errorsHeader: String = "$PREFIX&dConfiguration Problems",
        @SerialName("errors-none")
        val errorsNone: String = "&aNo configuration problems found.",
        @YamlComment("Placeholders: {player}")
        @SerialName("history-header")
        private val historyHeader: String = "$PREFIX&dRecent Openings &7({player})",
        @YamlComment("Placeholders: {time}, {crate}, {rewards}")
        @SerialName("history-entry")
        private val historyEntry: String = "&7[{time}] &d{crate} &7-> &f{rewards}",
        @SerialName("history-empty")
        val historyEmpty: String = "&7No crate opening history found.",
        @YamlComment("Placeholders: {reason}")
        private val failed: String = "That did not work: {reason}",
        @YamlComment("Placeholders: {players}")
        @SerialName("failed-for")
        private val failedFor: String = "That did not work for {players|number} {players|plural:player,players}; the console says why.",
        @YamlComment("Placeholders: {max}")
        @SerialName("too-many-physical")
        private val tooManyPhysical: String = "No more than {max|number} physical keys or crates at once. Use virtual for larger amounts.",
    ) {
        fun failed(filler: SafeFiller, reason: String): String = filler.fill(failed, "reason" to reason)
        fun failedFor(filler: SafeFiller, players: Int): String = filler.fill(failedFor, "players" to players)
        fun tooManyPhysical(filler: SafeFiller, max: Int): String = filler.fill(tooManyPhysical, "max" to max)
        fun gaveKey(filler: SafeFiller, player: String, amount: Int, crate: String, kind: String, silent: Boolean = false): String =
            filler.fillExcept(
                gaveKey,
                setOf("crate"),
                "player" to player,
                "amount" to amount,
                "crate"  to crate,
                "kind"   to kind,
            ) + if (silent) silentTag else ""
        fun gaveKeySelf(filler: SafeFiller, amount: Int, crate: String, kind: String): String =
            filler.fillExcept(gaveKeySelf, setOf("crate"), "amount" to amount, "crate" to crate, "kind" to kind)
        fun tookKey(filler: SafeFiller, player: String, amount: Int, crate: String, kind: String, silent: Boolean = false): String =
            filler.fillExcept(
                tookKey,
                setOf("crate"),
                "player" to player,
                "amount" to amount,
                "crate"  to crate,
                "kind"   to kind,
            ) + if (silent) silentTag else ""
        fun tookKeySelf(filler: SafeFiller, amount: Int, crate: String, kind: String): String =
            filler.fillExcept(tookKeySelf, setOf("crate"), "amount" to amount, "crate" to crate, "kind" to kind)
        fun receivedKey(filler: SafeFiller, amount: Int, crate: String, kind: String): String =
            filler.fillExcept(receivedKey, setOf("crate"), "amount" to amount, "crate" to crate, "kind" to kind)
        fun takenKey(filler: SafeFiller, amount: Int, crate: String, kind: String): String =
            filler.fillExcept(takenKey, setOf("crate"), "amount" to amount, "crate" to crate, "kind" to kind)
        fun gaveCrate(filler: SafeFiller, player: String, amount: Int, crate: String, kind: String, silent: Boolean = false): String =
            filler.fillExcept(
                gaveCrate,
                setOf("crate"),
                "player" to player,
                "amount" to amount,
                "crate"  to crate,
                "kind"   to kind,
            ) + if (silent) silentTag else ""
        fun gaveCrateSelf(filler: SafeFiller, amount: Int, crate: String, kind: String): String =
            filler.fillExcept(gaveCrateSelf, setOf("crate"), "amount" to amount, "crate" to crate, "kind" to kind)
        fun tookCrate(filler: SafeFiller, player: String, amount: Int, crate: String, kind: String, silent: Boolean = false): String =
            filler.fillExcept(
                tookCrate,
                setOf("crate"),
                "player" to player,
                "amount" to amount,
                "crate"  to crate,
                "kind"   to kind,
            ) + if (silent) silentTag else ""
        fun tookCrateSelf(filler: SafeFiller, amount: Int, crate: String, kind: String): String =
            filler.fillExcept(tookCrateSelf, setOf("crate"), "amount" to amount, "crate" to crate, "kind" to kind)
        fun receivedCrate(filler: SafeFiller, amount: Int, crate: String, kind: String): String =
            filler.fillExcept(receivedCrate, setOf("crate"), "amount" to amount, "crate" to crate, "kind" to kind)
        fun takenCrate(filler: SafeFiller, amount: Int, crate: String, kind: String): String =
            filler.fillExcept(takenCrate, setOf("crate"), "amount" to amount, "crate" to crate, "kind" to kind)
        fun offlineNeedsVirtual(filler: SafeFiller, player: String): String =
            filler.fill(offlineNeedsVirtual, "player" to player)
        fun openedFor(filler: SafeFiller, crate: String, player: String, silent: Boolean = false): String =
            filler.fillExcept(openedFor, setOf("crate"), "crate" to crate, "player" to player) + if (silent) silentTag else ""
        fun openedAll(filler: SafeFiller, crate: String, players: Int, silent: Boolean = false): String =
            filler.fillExcept(openedAll, setOf("crate"), "crate" to crate, "players" to players) + if (silent) silentTag else ""
        fun openFailed(filler: SafeFiller, crate: String, player: String): String =
            filler.fillExcept(openFailed, setOf("crate"), "crate" to crate, "player" to player)
        fun deletedAll(filler: SafeFiller, count: Int, crate: String): String =
            filler.fillExcept(deletedAll, setOf("crate"), "count" to count, "crate" to crate)
        fun crateEnabled(filler: SafeFiller, crate: String): String =
            filler.fillExcept(crateEnabled, setOf("crate"), "crate" to crate)
        fun crateDisabled(filler: SafeFiller, crate: String): String =
            filler.fillExcept(crateDisabled, setOf("crate"), "crate" to crate)
        fun crateAlready(filler: SafeFiller, crate: String, state: String): String =
            filler.fillExcept(crateAlready, setOf("crate", "state"), "crate" to crate, "state" to state)
        fun crateNotSaved(filler: SafeFiller, id: String, reason: String): String =
            filler.fill(crateNotSaved, "crate" to id, "reason" to reason)
        fun listEntry(filler: SafeFiller, id: String, state: String, rewards: Int, placed: Int): String =
            filler.fillExcept(listEntry, setOf("state"), "crate" to id, "state" to state, "rewards" to rewards, "placed" to placed)
        fun listMultiEntry(filler: SafeFiller, id: String, state: String, placed: Int): String =
            filler.fillExcept(listMultiEntry, setOf("state"), "crate" to id, "state" to state, "placed" to placed)
        fun historyHeader(filler: SafeFiller, player: String): String =
            filler.fill(historyHeader, "player" to player)
        fun historyEntry(filler: SafeFiller, time: String, crate: String, rewards: String): String =
            filler.fillExcept(historyEntry, setOf("crate", "rewards"), "time" to time, "crate" to crate, "rewards" to rewards)
        fun gaveAll(filler: SafeFiller, amount: Int, crate: String, kind: String, isCrate: Boolean, players: Int, silent: Boolean = false): String =
            filler.fillExcept(
                if (isCrate) gaveAllCrates else gaveAllKeys,
                setOf("crate"),
                "amount"  to amount,
                "crate"   to crate,
                "kind"    to kind,
                "players" to players,
            ) + if (silent) silentTag else ""
        fun tookAll(filler: SafeFiller, totalTaken: Int, crate: String, kind: String, isCrate: Boolean, players: Int, silent: Boolean = false): String =
            filler.fillExcept(
                if (isCrate) tookAllCrates else tookAllKeys,
                setOf("crate"),
                "amount"  to totalTaken,
                "crate"   to crate,
                "kind"    to kind,
                "players" to players,
            ) + if (silent) silentTag else ""
        fun nothingToTake(filler: SafeFiller, player: String, crate: String, kind: String, isCrate: Boolean): String =
            filler.fillExcept(
                if (isCrate) nothingToTakeCrates else nothingToTakeKeys,
                setOf("crate"),
                "player" to player,
                "crate"  to crate,
                "kind"   to kind,
            )
        fun nothingToTakeSelf(filler: SafeFiller, crate: String, kind: String, isCrate: Boolean): String =
            filler.fillExcept(
                if (isCrate) nothingToTakeSelfCrates else nothingToTakeSelfKeys,
                setOf("crate"),
                "crate" to crate,
                "kind"  to kind,
            )
        fun nothingToTakeAll(filler: SafeFiller, crate: String, kind: String, isCrate: Boolean): String =
            filler.fillExcept(
                if (isCrate) nothingToTakeAllCrates else nothingToTakeAllKeys,
                setOf("crate"),
                "crate" to crate,
                "kind"  to kind,
            )
    }

    /** Web editor link, share, and pending-edit review templates. */
    @Serializable
    data class EditorMessages(
        @YamlComment("Placeholders: {url}")
        @SerialName("web-link")
        private val webLink: String = "$PREFIX&aWeb editor ready: &b{url}",
        @YamlComment("Placeholders: {count}")
        @SerialName("web-stopped")
        private val webStopped: String = "&aStopped &f{count|number}&a active web editor {count|plural:session,sessions}.",
        @SerialName("web-stopped-none")
        val webStoppedNone: String = "&7There are no active web editor sessions.",
        @YamlComment("Placeholders: {reason}")
        @SerialName("web-failed")
        private val webFailed: String = "&cCould not start web editor session: {reason}",
        @YamlComment("Placeholders: {kind}, {name}, {note}")
        @SerialName("web-saved")
        private val webSaved: String = "$PREFIX&aSaved {kind} &f{name}&a from web editor ({note}).",
        @YamlComment("Placeholders: {id}, {target}, {from}")
        @SerialName("pending-held")
        private val pendingHeld: String = "$PREFIX&eShared edit &f#{id}&e for &f{target}&e from &f{from}&e. Use &b/xcrates edits apply {id}&e.",
        @YamlComment("Placeholders: {id}, {target}")
        @SerialName("pending-applied")
        private val pendingApplied: String = "&aApplied shared edit #{id} ({target}).",
        @YamlComment("Placeholders: {id}")
        @SerialName("pending-dropped")
        private val pendingDropped: String = "&eDropped shared edit #{id}.",
        @YamlComment("Placeholders: {id}")
        @SerialName("pending-not-found")
        private val pendingNotFound: String = "There is no pending edit #{id}.",
        @SerialName("pending-none")
        val pendingNone: String = "&7There are no pending shared edits.",
        @YamlComment("Placeholders: {what}")
        @SerialName("prompt-chat")
        private val promptChat: String = "$PREFIX&eType {what} in chat, or type &ccancel&e.",
        @SerialName("prompt-cancelled")
        val promptCancelled: String = "&7Edit canceled.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("ingame-saved")
        private val ingameSaved: String = "$PREFIX&aSaved crate &f{crate}&a.",
        @YamlComment("Placeholders: {value}")
        @SerialName("prompt-current")
        private val promptCurrent: String = "&7Now: &f{value} &8(click to put it in the chat box)",
        @YamlComment("Placeholders: {value}")
        @SerialName("bad-input")
        private val badInput: String = "That cannot be used here: {value}",
        @SerialName("hold-item")
        val holdItem: String = "Hold an item in your main hand first.",
        @SerialName("no-file")
        val noFile: String = "That crate has no file any more. Run /xalicrates reload.",
        val exists: String = "There is a crate file with that id already.",
        @YamlComment("Placeholders: {reason}")
        private val unreadable: String = "Nothing was saved: the crate file cannot be read, fix it first. {reason}",
        @YamlComment("Placeholders: {problems}")
        private val rejected: String = "Nothing was saved, because the crate would not load: {problems}",
        @YamlComment("Placeholders: {reason}")
        @SerialName("not-saved")
        private val notSaved: String = "The crate could not be saved: {reason}",
        @YamlComment("Placeholders: {crate}")
        private val deleted: String = "$PREFIX&aDeleted crate &f{crate}&a. Its file was kept as .bak.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("broken-crate")
        private val brokenCrate: String = "{crate} did not load. Fix its file (see /xalicrates errors) and reload.",
    ) {
        fun promptCurrent(filler: SafeFiller, value: String): String = filler.fill(promptCurrent, "value" to value)
        fun badInput(filler: SafeFiller, value: String): String = filler.fill(badInput, "value" to value)
        fun unreadable(filler: SafeFiller, reason: String): String = filler.fill(unreadable, "reason" to reason)
        fun rejected(filler: SafeFiller, problems: String): String = filler.fill(rejected, "problems" to problems)
        fun notSaved(filler: SafeFiller, reason: String): String = filler.fill(notSaved, "reason" to reason)
        fun deleted(filler: SafeFiller, crate: String): String = filler.fill(deleted, "crate" to crate)
        fun brokenCrate(filler: SafeFiller, crate: String): String = filler.fill(brokenCrate, "crate" to crate)
        fun webLink(filler: SafeFiller, url: String): String =
            filler.fill(webLink, "url" to url)
        fun webStopped(filler: SafeFiller, count: Int): String =
            filler.fill(webStopped, "count" to count)
        fun webFailed(filler: SafeFiller, reason: String): String =
            filler.fill(webFailed, "reason" to reason)
        fun webSaved(filler: SafeFiller, kind: String, name: String, note: String): String =
            filler.fill(webSaved, "kind" to kind, "name" to name, "note" to note)
        fun pendingHeld(filler: SafeFiller, id: Int, target: String, from: String): String =
            filler.fill(pendingHeld, "id" to id, "target" to target, "from" to from)
        fun pendingApplied(filler: SafeFiller, id: Int, target: String): String =
            filler.fill(pendingApplied, "id" to id, "target" to target)
        fun pendingDropped(filler: SafeFiller, id: Int): String =
            filler.fill(pendingDropped, "id" to id)
        fun pendingNotFound(filler: SafeFiller, id: Int): String =
            filler.fill(pendingNotFound, "id" to id)
        fun promptChat(filler: SafeFiller, what: String): String =
            filler.fill(promptChat, "what" to what)
        fun ingameSaved(filler: SafeFiller, crate: String): String =
            filler.fill(ingameSaved, "crate" to crate)
    }

    /** In-game admin tool, validation, and inspection templates. */
    @Serializable
    data class ToolMessages(
        @YamlComment("Placeholders: {crate}, {label}")
        private val created: String = "$PREFIX&aMade crate &f{crate}&a. Edit it with /{label} editor {crate}.",
        @YamlComment("Placeholders: {crate}, {placed}, {label}")
        @SerialName("confirm-delete")
        private val confirmDelete: String = "$PREFIX&eThis deletes crate &f{crate}&e and its {placed|number} placed {placed|plural:instance,instances}. Run &f/{label} delete {crate} confirm&e.",
        @YamlComment("Placeholders: {reward}, {crate}")
        @SerialName("reward-added")
        private val rewardAdded: String = "$PREFIX&aAdded reward &f{reward}&a to &f{crate}&a.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("list-broken")
        private val listBroken: String = "&c{crate} &7- not loaded, see the errors command",
        @YamlComment("Placeholders: {crate}")
        @SerialName("odds-header")
        private val oddsHeader: String = "$PREFIX&dOdds of {crate}",
        @YamlComment("Placeholders: {reward}, {chance}, {weight}, {rarity}")
        @SerialName("odds-entry")
        private val oddsEntry: String = "&d{reward} &f{chance} &8(weight {weight}, {rarity})",
        val always: String = "always",
        @SerialName("fallback-only")
        val fallbackOnly: String = "fallback only",
        @SerialName("no-rewards")
        val noRewards: String = "&7No rewards can be rolled.",
        @YamlComment("Placeholders: {rolls}, {crate}")
        private val simulated: String = "$PREFIX&d{rolls|number} {rolls|plural:roll,rolls} of {crate}",
        @YamlComment("Placeholders: {reward}, {times}, {share}, {expected}")
        @SerialName("simulated-entry")
        private val simulatedEntry: String = "&d{reward} &f{times|number}x &7{share} &8(expected {expected})",
        @YamlComment("Placeholders: {reward}, {crate}")
        @SerialName("unknown-reward")
        private val unknownReward: String = "There is no reward {reward} in {crate}.",
        @YamlComment("Placeholders: {reward}, {player}")
        private val granted: String = "&aGave reward &f{reward}&a to &f{player}&a.",
        @YamlComment("Placeholders: {reward}, {crate}, {player}, {mode}")
        @SerialName("test-header")
        private val testHeader: String = "$PREFIX&dReward test: &f{reward} &7({crate}, {player}, {mode})",
        @YamlComment("Placeholders: {from}, {to}, {permission}")
        @SerialName("test-fallback")
        private val testFallback: String = "&eFallback active: &f{from} &7-> &f{to} &8(has {permission})",
        @YamlComment("Placeholders: {chance}, {base_chance}, {weight}, {rarity}, {obtainable}")
        @SerialName("test-stats")
        private val testStats: String = "&7Chance: &f{chance}% &8(base {base_chance}%, weight {weight}) &8| &7Rarity: &d{rarity} &8| &7Obtainable: &f{obtainable}",
        @YamlComment("Placeholders: {wins}, {max_wins}, {global_wins}, {global_max_wins}")
        @SerialName("test-wins")
        private val testWins: String = "&7Wins: &f{wins}/{max_wins} &7player &8| &f{global_wins}/{global_max_wins} &7global",
        @YamlComment("Placeholders: {items}, {commands}, {linked}, {effects}")
        @SerialName("test-delivery")
        private val testDelivery: String = "&7Items: &f{items|number} &8| &7Commands: &f{commands|number} &8| &7Linked: &f{linked} &8| &7Effects: &f{effects}",
        @YamlComment("Placeholders: {kind}, {command}")
        @SerialName("test-command")
        private val testCommand: String = "&8  > &7[{kind}] &f{command}",
        @SerialName("test-mode-live")
        val testModeLive: String = "live",
        @SerialName("test-mode-silent")
        val testModeSilent: String = "live, silent",
        @SerialName("test-mode-dry")
        val testModeDry: String = "dry-run",
        @SerialName("none-placed")
        val nonePlaced: String = "&7No crates are placed.",
        @YamlComment("Placeholders: {count}, {page}, {pages}")
        @SerialName("placed-header")
        private val placedHeader: String = "$PREFIX&dPlaced Crates &7({count|number}, page {page|number}/{pages|number})",
        @YamlComment("Placeholders: {crate}, {world}, {location}")
        @SerialName("placed-entry")
        private val placedEntry: String = "&d{crate} &7- &f{world} {location}",
        @SerialName("click-to-teleport")
        val clickToTeleport: String = "&eClick to teleport",
        @YamlComment("Placeholders: {count}, {player}")
        @SerialName("cooldowns-reset")
        private val cooldownsReset: String = "&aCleared {count|number} {count|plural:cooldown,cooldowns} of &f{player}&a.",
        @SerialName("not-holding-key")
        val notHoldingKey: String = "&cHold a crate key in your main hand, or name a serial.",
        @YamlComment("Placeholders: {crate}")
        @SerialName("held-untracked")
        private val heldUntracked: String = "&eThis key of {crate} has no serial.",
        @YamlComment("Placeholders: {serial}")
        @SerialName("unknown-serial")
        private val unknownSerial: String = "&cNo key was made with the serial {serial}.",
        @YamlComment("Placeholders: {serial}, {count}")
        @SerialName("serial-ambiguous")
        private val serialAmbiguous: String = "{count|number} keys start with {serial}. Write more of it.",
        @YamlComment("Placeholders: {serial}")
        @SerialName("key-header")
        private val keyHeader: String = "$PREFIX&dKey &f{serial}",
        @YamlComment("Placeholders: {crate}, {player}, {by}, {time}")
        @SerialName("key-made")
        private val keyMade: String = "&7Crate: &f{crate} &8| &7Made for: &f{player} &8| &7By: &f{by} &8| &f{time}",
        @SerialName("key-unused")
        val keyUnused: String = "&aNot used yet.",
        @YamlComment("Placeholders: {state}, {player}, {time}")
        @SerialName("key-used")
        private val keyUsed: String = "&7State: &c{state} &8| &7By: &f{player} &8| &f{time}",
        @YamlComment("Placeholders: {player}")
        @SerialName("keys-header")
        private val keysHeader: String = "$PREFIX&dKeys made for {player} &7(newest first)",
        @SerialName("no-keys")
        val noKeys: String = "&7No physical keys.",
        @YamlComment("Placeholders: {serial}, {crate}, {state}, {time}")
        @SerialName("key-entry")
        private val keyEntry: String = "&f#{serial} &d{crate} &7{state} &8({time})",
        @YamlComment("Placeholders: {serial}, {player}")
        private val revoked: String = "&aCanceled key &f#{serial}&a, made for &f{player}&a.",
        @YamlComment("Placeholders: {state}")
        @SerialName("not-revocable")
        private val notRevocable: String = "That key is {state} already.",
        @YamlComment("Placeholders: {count}, {player}")
        @SerialName("wins-reset-player")
        private val winsResetPlayer: String = "$PREFIX&aCleared &f{count|number} &areward win {count|plural:counter,counters} for &f{player}&a.",
        @YamlComment("Placeholders: {count}")
        @SerialName("wins-reset-all")
        private val winsResetAll: String = "$PREFIX&aCleared &f{count|number} &areward win {count|plural:counter,counters} across all players.",
        @YamlComment("Placeholders: {target}, {period}, {page}, {pages}")
        @SerialName("top-header")
        private val topHeader: String = "$PREFIX&dTop Openers &7({target} | {period}, page {page}/{pages})",
        @YamlComment("Placeholders: {rank}, {player}, {opens}")
        @SerialName("top-entry")
        private val topEntry: String = "&d#{rank|number} &f{player} &7- &f{opens|number} {opens|plural:open,opens}",
        @SerialName("top-empty")
        val topEmpty: String = "&7No crate openings recorded for that period yet.",
        @YamlComment("Placeholders: {period}")
        @SerialName("unknown-period")
        private val unknownPeriod: String = "Unknown period '{period}'. Use day, week, month, year, rolling_day, rolling_week, rolling_month, rolling_year, or all.",
    ) {
        fun created(filler: SafeFiller, crate: String, label: String): String = filler.fill(created, "crate" to crate, "label" to label)
        fun confirmDelete(filler: SafeFiller, crate: String, placed: Int, label: String): String =
            filler.fill(confirmDelete, "crate" to crate, "placed" to placed, "label" to label)
        fun rewardAdded(filler: SafeFiller, reward: String, crate: String): String = filler.fill(rewardAdded, "reward" to reward, "crate" to crate)
        fun listBroken(filler: SafeFiller, crate: String): String = filler.fill(listBroken, "crate" to crate)
        fun oddsHeader(filler: SafeFiller, crate: String): String = filler.fillExcept(oddsHeader, setOf("crate"), "crate" to crate)
        fun oddsEntry(filler: SafeFiller, reward: String, chance: String, weight: String, rarity: String): String =
            filler.fill(oddsEntry, "reward" to reward, "chance" to chance, "weight" to weight, "rarity" to rarity)
        fun simulated(filler: SafeFiller, rolls: Int, crate: String): String = filler.fillExcept(simulated, setOf("crate"), "rolls" to rolls, "crate" to crate)
        fun simulatedEntry(filler: SafeFiller, reward: String, times: Int, share: String, expected: String): String =
            filler.fill(simulatedEntry, "reward" to reward, "times" to times, "share" to share, "expected" to expected)
        fun unknownReward(filler: SafeFiller, reward: String, crate: String): String = filler.fill(unknownReward, "reward" to reward, "crate" to crate)
        fun granted(filler: SafeFiller, reward: String, player: String): String = filler.fill(granted, "reward" to reward, "player" to player)
        fun testHeader(filler: SafeFiller, reward: String, crate: String, player: String, mode: String): String =
            filler.fillExcept(testHeader, setOf("crate"), "reward" to reward, "crate" to crate, "player" to player, "mode" to mode)
        fun testFallback(filler: SafeFiller, from: String, to: String, permission: String): String =
            filler.fill(testFallback, "from" to from, "to" to to, "permission" to permission)
        fun testStats(
            filler: SafeFiller,
            chance: String,
            baseChance: String,
            weight: String,
            rarity: String,
            obtainable: String,
        ): String = filler.fillExcept(
            testStats,
            setOf("rarity"),
            "chance"      to chance,
            "base_chance" to baseChance,
            "weight"      to weight,
            "rarity"      to rarity,
            "obtainable"  to obtainable,
        )
        fun testWins(filler: SafeFiller, wins: Int, maxWins: String, globalWins: Int, globalMaxWins: String): String =
            filler.fill(
                testWins,
                "wins"            to wins,
                "max_wins"        to maxWins,
                "global_wins"     to globalWins,
                "global_max_wins" to globalMaxWins,
            )
        fun testDelivery(filler: SafeFiller, items: Int, commands: Int, linked: String, effects: String): String =
            filler.fill(testDelivery, "items" to items, "commands" to commands, "linked" to linked, "effects" to effects)
        fun testCommand(filler: SafeFiller, kind: String, command: String): String =
            filler.fill(testCommand, "kind" to kind, "command" to command)
        fun placedHeader(filler: SafeFiller, count: Int, page: Int, pages: Int): String =
            filler.fill(placedHeader, "count" to count, "page" to page, "pages" to pages)
        fun placedEntry(filler: SafeFiller, crate: String, world: String, location: String): String =
            filler.fill(placedEntry, "crate" to crate, "world" to world, "location" to location)
        fun cooldownsReset(filler: SafeFiller, count: Int, player: String): String = filler.fill(cooldownsReset, "count" to count, "player" to player)
        fun heldUntracked(filler: SafeFiller, crate: String): String = filler.fill(heldUntracked, "crate" to crate)
        fun unknownSerial(filler: SafeFiller, serial: String): String = filler.fill(unknownSerial, "serial" to serial)
        fun serialAmbiguous(filler: SafeFiller, serial: String, count: Int): String = filler.fill(serialAmbiguous, "serial" to serial, "count" to count)
        fun keyHeader(filler: SafeFiller, serial: String): String = filler.fill(keyHeader, "serial" to serial)
        fun keyMade(filler: SafeFiller, crate: String, player: String, by: String, time: String): String =
            filler.fill(keyMade, "crate" to crate, "player" to player, "by" to by, "time" to time)
        fun keyUsed(filler: SafeFiller, state: String, player: String, time: String): String =
            filler.fill(keyUsed, "state" to state, "player" to player, "time" to time)
        fun keysHeader(filler: SafeFiller, player: String): String = filler.fill(keysHeader, "player" to player)
        fun keyEntry(filler: SafeFiller, serial: String, crate: String, state: String, time: String): String =
            filler.fill(keyEntry, "serial" to serial, "crate" to crate, "state" to state, "time" to time)
        fun revoked(filler: SafeFiller, serial: String, player: String): String = filler.fill(revoked, "serial" to serial, "player" to player)
        fun notRevocable(filler: SafeFiller, state: String): String = filler.fill(notRevocable, "state" to state)
        fun winsResetPlayer(filler: SafeFiller, count: Int, player: String): String = filler.fill(winsResetPlayer, "count" to count, "player" to player)
        fun winsResetAll(filler: SafeFiller, count: Int): String = filler.fill(winsResetAll, "count" to count)
        fun topHeader(filler: SafeFiller, target: String, period: String, page: Int, pages: Int): String =
            filler.fillExcept(
                topHeader,
                setOf("target"),
                "target" to target,
                "period" to period,
                "page"   to page,
                "pages"  to pages,
            )
        fun topEntry(filler: SafeFiller, rank: Int, player: String, opens: Long): String =
            filler.fill(topEntry, "rank" to rank, "player" to player, "opens" to opens)
        fun unknownPeriod(filler: SafeFiller, period: String): String = filler.fill(unknownPeriod, "period" to period)
    }

    /** Third-party crate migration feedback templates. */
    @Serializable
    data class MigrateMessages(
        @YamlComment("Placeholders: {path}")
        @SerialName("started")
        private val started: String = "$PREFIX&eMigrating from SpecializedCrates at &f{path}&e...",
        @YamlComment("Placeholders: {source}, {path}")
        @SerialName("started-from")
        private val startedFrom: String = "$PREFIX&eMigrating from &f{source}&e at &f{path}&e...",
        @YamlComment("Placeholders: {mode}, {crates}, {animations}, {menus}, {placed}, {players}")
        @SerialName("finished")
        private val finished: String = "$PREFIX&aMigration complete ({mode}): &f{crates|number}&a crates, &f{animations|number}&a animations, &f{menus|number}&a menus, &f{placed|number}&a placed crates, &f{players|number}&a player records.",
        @YamlComment("Placeholders: {count}")
        @SerialName("warning-count")
        private val warningCount: String = "&e{count|number} {count|plural:warning was,warnings were} logged (see console for full details).",
        @YamlComment("Placeholders: {path}")
        @SerialName("source-missing")
        private val sourceMissing: String = "&cMigration source folder not found: {path}",
        @YamlComment("Placeholders: {count}")
        @SerialName("menus-reload-hint")
        private val menusReloadHint: String = "Run /xmenu reload to load the {count|number} generated XaliMenu {count|plural:menu,menus}.",
        @YamlComment("Placeholders: {reason}")
        @SerialName("failed")
        private val failed: String = "Migration failed: {reason}",
    ) {
        fun started(filler: SafeFiller, path: String): String =
            filler.fill(started, "path" to path)
        fun startedFrom(filler: SafeFiller, source: String, path: String): String =
            filler.fill(startedFrom, "source" to source, "path" to path)
        fun finished(filler: SafeFiller, mode: String, crates: Int, anims: Int, menus: Int, placed: Int, players: Int): String =
            filler.fill(
                finished,
                "mode"       to mode,
                "crates"     to crates,
                "animations" to anims,
                "menus"      to menus,
                "placed"     to placed,
                "players"    to players,
            )
        fun warningCount(filler: SafeFiller, count: Int): String =
            filler.fill(warningCount, "count" to count)
        fun sourceMissing(filler: SafeFiller, path: String): String =
            filler.fill(sourceMissing, "path" to path)
        fun menusReloadHint(filler: SafeFiller, count: Int): String =
            filler.fill(menusReloadHint, "count" to count)
        fun failed(filler: SafeFiller, reason: String): String =
            filler.fill(failed, "reason" to reason)
    }
}
