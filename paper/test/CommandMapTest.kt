package mc.xalitoria.crates.paper

import com.mojang.brigadier.CommandDispatcher
import io.papermc.paper.command.brigadier.CommandSourceStack
import mc.xalitoria.crates.paper.command.CratesCommand
import mc.xalitoria.crates.paper.command.MigrateOptions
import mc.xalitoria.crates.paper.data.config.MessageConfig
import mc.xalitoria.crates.paper.data.constants.Permissions
import org.bukkit.command.CommandSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy

/** The command map, walked with Brigadier's own dispatcher: no server, a sender that is only a set of permissions. */
class CommandMapTest {
    /** Every node the plugin registers: a sender who holds them all must see the whole map. */
    private val everything: Set<String> = Permissions.DEFAULTS.keys
    private val players = setOf(
        Permissions.USE, Permissions.KEYS, Permissions.KEYS_SEND, Permissions.CLAIM, Permissions.PREVIEW, Permissions.HISTORY,
        Permissions.LUCKY_CHEST_TOGGLE,
    )

    private val dispatcher = CommandDispatcher<CommandSourceStack>().also {
        // The handlers are never run, so the plugin is an instance that was never constructed.
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").also { f -> f.isAccessible = true }.get(null)
        val plugin = unsafe.javaClass.getMethod("allocateInstance", Class::class.java).invoke(unsafe, XaliCrates::class.java) as XaliCrates
        it.register(CratesCommand(plugin).main())
    }

    private fun source(held: Set<String>): CommandSourceStack {
        val sender = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(CommandSender::class.java)) { _, method, args ->
            if (method.name == "hasPermission") args[0] in held else error("unexpected ${method.name}")
        } as CommandSender
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(CommandSourceStack::class.java)) { _, method, _ ->
            if (method.name == "getSender") sender else error("unexpected ${method.name}")
        } as CommandSourceStack
    }

    /** The commands a sender can run, as the usage strings Brigadier prints, without the label. */
    private fun usage(held: Set<String>): List<String> =
        dispatcher.getAllUsage(dispatcher.root.getChild("xalicrates"), source(held), true).map { it.removePrefix("xalicrates").trim() }.filter { it.isNotEmpty() }

    private fun runnable(held: Set<String>, input: String): Boolean {
        val parse = dispatcher.parse("xalicrates $input".trim(), source(held))
        return !parse.reader.canRead() && parse.exceptions.isEmpty() && parse.context.build(input).command != null
    }

    @Test
    fun theMapAStaffMemberSees() {
        assertEquals(
            """
            help
            preview <crate>
            keys
            keys list
            keys send <player> <crate> <amount>
            claim
            claim <crate>
            claim <crate> <amount>
            deposit <crate>
            deposit <crate> <amount>
            history
            history <limit>
            luckychest
            list
            info <crate>
            enable <crate>
            disable <crate>
            open <crate>
            open <crate> <player>
            open <crate> <player> force
            set <crate>
            set <crate> <world> <x> <y> <z>
            unset
            unset all <crate>
            player <player> keys
            player <player> key give <crate>
            player <player> key give <crate> virtual
            player <player> key give <crate> <amount>
            player <player> key give <crate> <amount> virtual
            player <player> key take <crate>
            player <player> key take <crate> virtual
            player <player> key take <crate> <amount>
            player <player> key take <crate> <amount> virtual
            player <player> crate give <crate>
            player <player> crate give <crate> virtual
            player <player> crate give <crate> <amount>
            player <player> crate give <crate> <amount> virtual
            editor
            editor <crate>
            web
            web stop
            web auto-reload
            web <crate>
            web <crate> auto-reload
            share
            share stop
            share readonly
            share readonly <crate>
            share <crate>
            edits
            edits inspect <id>
            edits apply <id>
            edits drop <id>
            errors
            reload
            menus reset
            menus reset <menu>
            debug
            particles
            migrate specializedcrates
            migrate specializedcrates <options>
            """.trimIndent().lines(),
            usage(everything),
        )
    }

    @Test
    fun aPlayerSeesNoStaffCommand() {
        val seen = usage(players)
        assertEquals(
            ["help", "preview <crate>", "keys", "keys list", "keys send <player> <crate> <amount>", "claim", "claim <crate>",
                "claim <crate> <amount>", "deposit <crate>", "deposit <crate> <amount>", "history", "history <limit>", "luckychest"],
            seen,
        )
    }

    @Test
    fun eachStaffPermissionOpensItsOwnPart() {
        val admin = usage(players + Permissions.ADMIN)
        assertTrue("enable <crate>" in admin && "disable <crate>" in admin && "open <crate>" in admin && "player <player> keys" in admin && "reload" in admin)
        assertFalse(admin.any { it.startsWith("set ") || it.startsWith("unset") || it.startsWith("editor") || it.startsWith("migrate") || " key " in it })

        val give = usage(players + Permissions.ADMIN_GIVE)
        assertTrue("player <player> key give <crate>" in give && "player <player> crate give <crate>" in give)
        assertFalse(give.any { " key take" in it || it.startsWith("enable") || it == "reload" })

        val take = usage(players + Permissions.ADMIN_TAKE)
        assertTrue("player <player> key take <crate>" in take)
        assertFalse(take.any { " give" in it })

        val edit = usage(players + Permissions.ADMIN_EDIT)
        assertTrue("set <crate>" in edit && "unset all <crate>" in edit && "editor" in edit && "web" in edit && "edits" in edit)
        assertFalse(edit.any { it.startsWith("enable") || it == "reload" || it.startsWith("migrate") })

        assertEquals(["migrate specializedcrates", "migrate specializedcrates <options>"], usage(players + Permissions.ADMIN_MIGRATE).filter { it.startsWith("migrate") })
    }

    @Test
    fun everyCommandNodeIsOneTheCommandsNeed() {
        val full = usage(everything)
        // Lucky chests and the placement bypass are checked by the listeners, not by a command.
        for (node in everything - Permissions.LUCKY_CHEST - Permissions.PLACE_BYPASS) {
            assertTrue(usage(everything - node) != full, "$node is registered but no command asks for it")
        }
    }

    @Test
    fun theReadmeListsEveryNode() {
        val readme = java.nio.file.Path.of("..", "README.md")
        org.junit.jupiter.api.Assumptions.assumeTrue(java.nio.file.Files.exists(readme), "README.md is not next to the module")
        val text = java.nio.file.Files.readString(readme)
        for (node in everything) assertTrue("`$node`" in text, "README.md does not list $node")
    }

    @Test
    fun noPermissionMeansNoCommandAtAll() {
        assertEquals(emptyList<String>(), usage(emptySet()))
    }

    @Test
    fun commandsThatRun() {
        for (input in listOf(
            "", "help", "preview starter", "keys", "keys send Notch starter 5", "claim", "claim starter 3", "history 20",
            "list", "info starter", "enable starter", "disable starter",
            "open starter", "open starter all", "open starter Notch force",
            "set starter world 10 64 -20",
            "set starter", "unset", "unset all starter",
            "player Notch keys", "player all key give starter", "player Notch key give starter 5 virtual",
            "player Notch key take starter virtual", "player all crate give starter 2",
            "editor", "editor starter", "web", "web stop", "web starter auto-reload", "share readonly starter", "share stop",
            "edits", "edits apply 3", "errors", "reload", "menus reset", "menus reset history", "debug", "particles",
            "migrate specializedcrates", "migrate specializedcrates --dry-run /srv/old",
        )) {
            assertTrue(runnable(everything, input), "/xalicrates $input should run")
        }
    }

    @Test
    fun theOldNamesAreGone() {
        for (input in listOf(
            "givekey Notch starter", "takekey Notch starter", "givecrate Notch starter", "forceopen starter", "place starter", "placed remove", "placed clear starter",
            "setcrate starter", "spawncrate starter world 1 2 3", "deletecrate", "delall starter",
            "validate", "toggleparticles", "admin enable starter", "open starter Notch virtual", "player Notch key give starter 5 --virtual",
            "keys Notch", "crate list", "crate starter info", "crate starter enable",
        )) {
            assertFalse(runnable(everything, input), "/xalicrates $input should not exist")
        }
    }

    @Test
    fun aliasesComeWithAndWithoutTheX() {
        assertEquals(["crates", "xcrates", "crate", "xcrate"], CratesCommand.ALIASES)
        assertEquals(["keys", "cratekeys", "xcratekeys", "cratekey", "xcratekey"], CratesCommand.KEYS_ALIASES)
        assertEquals(["rewards"], CratesCommand.REWARDS_ALIASES)
        for ([label, aliases] in listOf(
            CratesCommand.LABEL to CratesCommand.ALIASES,
            CratesCommand.KEYS to CratesCommand.KEYS_ALIASES,
            CratesCommand.REWARDS to CratesCommand.REWARDS_ALIASES,
        )) {
            val names = aliases + label
            // The plugin's own command (`xalicrates`) has `crates` and `xcrates`; a standalone one is `x<name>` with `<name>` an alias.
            for (name in aliases) {
                val twin = if (name.startsWith("x")) name.removePrefix("x") else "x$name"
                assertTrue(twin in names, "/$name has no /$twin next to it")
            }
            assertEquals(names.size, names.toSet().size, "a name is registered twice for /$label")
        }
        assertEquals(["a", "ab", "xab"], CratesCommand.withAndWithoutX(["a", "ab"]))
    }

    @Test
    fun helpListsOnlyTheSectionsAPermissionOpens() {
        val commands = MessageConfig().commands
        val player = commands.help("xalicrates")
        assertTrue("/xalicrates preview <crate>" in player.replace("&d", "").replace("&r", ""))
        assertFalse(listOf("crate list", "player <player", "placed", "editor", "reload", "migrate").any { it in player })

        assertTrue("migrate" !in commands.help("xalicrates", admin = true, give = true, edit = true))
        assertTrue("migrate specializedcrates" in commands.help("xalicrates", migrate = true))
        assertTrue("key give|take" in commands.help("xalicrates", give = true))
        assertTrue("unset [all <crate>]" in commands.help("xalicrates", edit = true))
        // Every command a help line names is one the map has.
        val everyone = commands.help("xalicrates", admin = true, give = true, edit = true, migrate = true)
        for (word in listOf("list", "enable|disable <crate>", "player <player> keys", "particles", "auto-reload", "edits")) {
            assertTrue(word in everyone, "help does not mention $word")
        }
        assertFalse(listOf("givekey", "setcrate", "delall", "toggleparticles", "forceopen").any { it in everyone })
    }

    @Test
    fun migrateFlagsComeInAnyOrder() {
        assertEquals(MigrateOptions(), MigrateOptions.parse(""))
        assertEquals(MigrateOptions(dryRun = true), MigrateOptions.parse("--dry-run"))
        assertEquals(MigrateOptions(path = "/srv/old", dryRun = true, skipData = true), MigrateOptions.parse("--skip-data /srv/old --DRY-RUN"))
        assertEquals(MigrateOptions(path = "a", overwrite = true), MigrateOptions.parse("  a   --overwrite  b "))
        assertNull(MigrateOptions.parse("--overwrite").path)
    }
}
