package mc.xalitoria.crates.paper.command

import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.xalitoria.util.bukkit.register
import io.papermc.paper.command.brigadier.CommandSourceStack
import io.papermc.paper.command.brigadier.Commands
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions

/**
 * The command map of XaliCrates, in the way LuckPerms lays out `/lp`: what a player does for themselves is a verb at the top
 * (`preview`, `keys`, `claim`...), and staff commands put the verb first and then what it is about (`enable <crate>`), or
 * name their subject first when it has verbs of its own (`player <player> key give <crate>`, `placed clear <crate>`).
 *
 * ```
 * /xalicrates [help | preview <crate> | keys [list | send <player> <crate> <amount>] | claim | deposit | history | luckychest]
 * /xalicrates list | info <crate> | enable <crate> | disable <crate> | open <crate> [<player|all> [force]] | place <crate> [<world> <x> <y> <z>]
 * /xalicrates placed remove | clear <crate>
 * /xalicrates player <player|all> keys | key give|take <crate> [amount] [virtual] | crate give <crate> [amount] [virtual]
 * /xalicrates editor | web | share | edits | errors | reload | debug | particles | migrate
 * ```
 *
 * Aliases: `/xalicrates` is `crates`, `xcrates`, `crate`, `xcrate`; `/xkeys` is `keys`, `cratekeys`, `xcratekeys`, `cratekey`,
 * `xcratekey`; `/xrewards` is `rewards`. Each area of the tree is a [CommandGroup] that owns its nodes and the handlers they run.
 */
class CratesCommand(private val plugin: XaliCrates) {
    private val player = PlayerCommands(plugin)
    private val crate = CrateCommands(plugin)
    private val holdings = PlayerAdminCommands(plugin, player)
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
        crate.nodes().forEach { root.then(it) }
        root.then(crate.placedNode())
        root.then(holdings.node())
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
        val ALIASES = ["crates", "xcrates", "crate", "xcrate"]
        val KEYS_ALIASES = ["keys", "cratekeys", "xcratekeys", "cratekey", "xcratekey"]
        val REWARDS_ALIASES = ["rewards"]
    }
}
