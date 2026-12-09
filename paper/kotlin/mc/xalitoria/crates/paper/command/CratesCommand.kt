package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.bukkit.register
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions

/**
 * The command map of XaliCrates: every command starts with its verb and reads naturally from left to right.
 *
 * ```
 * /xalicrates [help | preview <crate> | keys [list | send <player> <crate> [amount] | <player>] | claim [crate [amount|all]] | deposit [crate [amount|all]] | history [limit | view <player> [limit]] | luckychest [on|off]]
 * /xalicrates give|take <player|all> <crate> [amount] [key|crate] [physical|virtual] [-s|-silent]
 * /xalicrates list | info <crate> | enable <crate> | disable <crate> | open <crate> [player|all] [force] [-s|-silent] | set <crate> [<world> <x> <y> <z>] | unset [all <crate>]
 * /xalicrates create <id> | clone <crate> <id> | delete <crate> [confirm] | add reward <crate> [weight]
 * /xalicrates odds <crate> | simulate <crate> [rolls] | test <crate> <reward> [player] [dry] [-s|-silent] | grant <player> <crate> <reward> | placed [crate] [page] | reset cooldown <player> [crate] | lookup [key <serial> | player <player>] | revoke <serial>
 * /xalicrates editor | web | share | edits | errors | menus reset [menu] | animations reset [animation] | extensions [list|info <id>|reload] | reload | debug [on|off] | particles [on|off] | migrate
 * ```
 *
 * Aliases: `/xalicrates` is `crates`, `xcrates`, `crate`, `xcrate`; `/xkeys` is `keys`, `cratekeys`, `xcratekeys`, `cratekey`,
 * `xcratekey`; `/xrewards` is `rewards`. Each area of the tree is a [CommandGroup] that owns its nodes and the handlers they run.
 */
class CratesCommand(private val plugin: XaliCrates) {
    private val player = PlayerCommands(plugin)
    private val crate = CrateCommands(plugin)
    private val holdings = PlayerAdminCommands(plugin)
    private val tools = ToolCommands(plugin)
    private val editors = EditorCommands(plugin)
    private val admin = AdminCommands(plugin)
    private val migrate = MigrateCommand(plugin)

    fun register(registrar: Commands) {
        registrar.register(plugin, main().build(), DESCRIPTION, ALIASES)
        registrar.register(plugin, player.keysRoot(KEYS).build(), "View and send virtual crate keys", KEYS_ALIASES)
        registrar.register(plugin, player.rewardsRoot(REWARDS).build(), "Preview crate rewards", REWARDS_ALIASES)
    }

    /** The whole tree under `/xalicrates`. */
    internal fun main(): LiteralArgumentBuilder<CommandSourceStack> {
        val root = Commands.literal(LABEL)
            .permission(Permissions.USE)
            .executes { ctx -> player.hub(ctx.source.sender); 1 }
        player.nodes().forEach { root.then(it) }
        holdings.nodes().forEach { root.then(it) }
        crate.nodes().forEach { root.then(it) }
        tools.nodes().forEach { root.then(it) }
        editors.nodes().forEach { root.then(it) }
        admin.nodes().forEach { root.then(it) }
        root.then(migrate.node())
        return root
    }

    companion object {
        const val LABEL = "xalicrates"
        const val KEYS = "xkeys"
        const val REWARDS = "xrewards"
        const val DESCRIPTION = "Open crates, preview rewards, manage keys and edit crates"
        val ALIASES = withAndWithoutX(["crates", "crate"])
        val KEYS_ALIASES = withAndWithoutX(["keys", "cratekeys", "cratekey"]) - KEYS
        val REWARDS_ALIASES = withAndWithoutX(["rewards"]) - REWARDS

        /** Each name with and without a leading `x` (not for one letter: `/r` has no `/xr`), as every module registers its aliases. */
        internal fun withAndWithoutX(names: List<String>): List<String> =
            names.flatMap { name -> name.removePrefix("x").let { if (it.length > 1) [it, "x$it"] else [it] } }.distinct()
    }
}
