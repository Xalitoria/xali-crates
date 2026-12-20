package mc.xalitoria.crates.paper

import com.xalitoria.util.strings.SafeFiller
import com.mojang.brigadier.CommandDispatcher
import com.xalitoria.util.paper.withAndWithoutX
import io.papermc.paper.command.brigadier.CommandSourceStack
import mc.xalitoria.crates.paper.command.CratesCommand
import mc.xalitoria.crates.paper.command.HoldingOptions
import mc.xalitoria.crates.paper.command.MigrateOptions
import mc.xalitoria.crates.paper.command.OpenOptions
import mc.xalitoria.crates.paper.command.TestRewardOptions
import mc.xalitoria.crates.paper.data.config.MessageConfig
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.model.CrateActionConfig
import mc.xalitoria.crates.paper.data.model.CrateActionType
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.FallbackRewardConfig
import mc.xalitoria.crates.paper.data.model.GiveItemConfig
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.data.model.TierConfig
import mc.xalitoria.crates.paper.service.CrateOpenService
import mc.xalitoria.crates.paper.service.RollContext
import org.bukkit.command.CommandSender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.util.Locale

/** The command map, walked with Brigadier's own dispatcher: no server, a sender that is only a set of permissions. */
class CommandMapTest {
    private val filler = SafeFiller(Locale.US)

    /** Every node the plugin registers: a sender who holds them all must see the whole map. */
    private val everything: Set<String> = Permissions.DEFAULTS.keys
    private val players = setOf(
        Permissions.USE, Permissions.KEYS, Permissions.KEYS_SEND, Permissions.CLAIM, Permissions.PREVIEW, Permissions.HISTORY,
        Permissions.TOP, Permissions.LUCKY_CHEST_TOGGLE,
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
    fun `the map a staff member sees`() {
        assertEquals(
            """
            help
            preview <crate>
            keys
            keys list
            keys send <player> <crate>
            keys send <player> <crate> <amount>
            keys <player>
            claim
            claim all
            claim <crate>
            claim <crate> all
            claim <crate> <amount>
            deposit
            deposit all
            deposit <crate>
            deposit <crate> all
            deposit <crate> <amount>
            history
            history <limit>
            history view <player>
            history view <player> <limit>
            luckychest
            luckychest on
            luckychest off
            top
            top <scope>
            top <scope> <period>
            top <scope> <period> <page>
            give <player> <crate>
            give <player> <crate> <options>
            take <player> <crate>
            take <player> <crate> <options>
            list
            info <crate>
            enable <crate>
            disable <crate>
            open <crate>
            open <crate> <options>
            create <id>
            clone <crate> <id>
            delete <crate>
            delete <crate> confirm
            add reward <crate>
            add reward <crate> <weight>
            set <crate>
            set <crate> <world> <x> <y> <z>
            unset
            unset all <crate>
            odds <crate>
            simulate <crate>
            simulate <crate> <rolls>
            test <crate> <reward>
            test <crate> <reward> <options>
            grant <player> <crate> <reward>
            placed
            placed <crate>
            placed <crate> <page>
            reset cooldown <player>
            reset cooldown <player> <crate>
            reset wins all
            reset wins all <crate>
            reset wins all <crate> <reward>
            reset wins <player>
            reset wins <player> <crate>
            reset wins <player> <crate> <reward>
            lookup
            lookup key <serial>
            lookup player <player>
            revoke <serial>
            editor
            editor <crate>
            web
            web stop
            web auto-reload
            web auto-reload <crate>
            web <crate>
            web <crate> auto-reload
            share
            share stop
            share readonly
            share readonly <crate>
            share <crate>
            share <crate> readonly
            edits
            edits inspect <id>
            edits apply <id>
            edits drop <id>
            errors
            reload
            menus reset
            menus reset <menu>
            animations reset
            animations reset <animation>
            extensions
            extensions list
            extensions info <extension>
            extensions reload
            debug
            debug on
            debug off
            particles
            particles on
            particles off
            migrate specializedcrates
            migrate specializedcrates <options>
            migrate crazycrates
            migrate crazycrates <options>
            migrate excellentcrates
            migrate excellentcrates <options>
            """.trimIndent().lines(),
            usage(everything),
        )
    }

    @Test
    fun `a player sees no staff command`() {
        val seen = usage(players)
        assertEquals(
            [
                "help", "preview <crate>", "keys", "keys list",
                "keys send <player> <crate>", "keys send <player> <crate> <amount>",
                "claim", "claim all", "claim <crate>", "claim <crate> all", "claim <crate> <amount>",
                "deposit", "deposit all", "deposit <crate>", "deposit <crate> all", "deposit <crate> <amount>",
                "history", "history <limit>",
                "luckychest", "luckychest on", "luckychest off",
                "top", "top <scope>", "top <scope> <period>", "top <scope> <period> <page>",
            ],
            seen,
        )
    }

    @Test
    fun `each staff permission opens its own part`() {
        val admin = usage(players + Permissions.ADMIN)
        assertTrue(
            "enable <crate>" in admin &&
                "disable <crate>" in admin &&
                "open <crate>" in admin &&
                "keys <player>" in admin &&
                "history view <player>" in admin &&
                "reload" in admin,
        )
        assertFalse(admin.any { it.startsWith("give ") || it.startsWith("take ") || it.startsWith("set ") || it.startsWith("unset") || it.startsWith("editor") || it.startsWith("migrate") })
        assertTrue("odds <crate>" in admin && "reset cooldown <player>" in admin && "lookup key <serial>" in admin)
        assertFalse(admin.any { it.startsWith("create") || it.startsWith("delete") || it.startsWith("test") || it.startsWith("grant") || it.startsWith("revoke") })

        val give = usage(players + Permissions.ADMIN_GIVE)
        assertTrue(
            "give <player> <crate>" in give &&
                "give <player> <crate> <options>" in give &&
                "test <crate> <reward>" in give &&
                "test <crate> <reward> <options>" in give &&
                "grant <player> <crate> <reward>" in give,
        )
        assertFalse(give.any { it.startsWith("take ") || it.startsWith("enable") || it == "reload" })

        val take = usage(players + Permissions.ADMIN_TAKE)
        assertTrue("take <player> <crate>" in take && "take <player> <crate> <options>" in take && "revoke <serial>" in take)
        assertFalse(take.any { it.startsWith("give ") || it.startsWith("enable") || it == "reload" })

        val edit = usage(players + Permissions.ADMIN_EDIT)
        assertTrue("set <crate>" in edit && "unset all <crate>" in edit && "editor" in edit && "web" in edit && "edits" in edit)
        assertFalse(edit.any { it.startsWith("enable") || it == "reload" || it.startsWith("migrate") })

        assertEquals(
            [
                "migrate specializedcrates",
                "migrate specializedcrates <options>",
                "migrate crazycrates",
                "migrate crazycrates <options>",
                "migrate excellentcrates",
                "migrate excellentcrates <options>",
            ],
            usage(players + Permissions.ADMIN_MIGRATE).filter { it.startsWith("migrate") },
        )
    }

    @Test
    fun `every command node is one the commands need`() {
        val full = usage(everything)
        // Lucky chests and the placement bypass are checked by the listeners, not by a command; alerts are only received.
        for (node in everything - Permissions.LUCKY_CHEST - Permissions.PLACE_BYPASS - Permissions.ALERTS)
            assertTrue(usage(everything - node) != full, "$node is registered but no command asks for it")
    }

    @Test
    fun `the wiki lists every node`() {
        val doc = Path.of("..", "wiki", "Commands-and-Permissions.md")
        assumeTrue(Files.exists(doc), "wiki/Commands-and-Permissions.md is not next to the module")
        val text = Files.readString(doc)
        for (node in everything) assertTrue("`$node`" in text, "wiki/Commands-and-Permissions.md does not list $node")
    }

    @Test
    fun `no permission means no command at all`() {
        assertEquals(emptyList<String>(), usage(emptySet()))
    }

    @Test
    fun `commands that run`() {
        for (input in [
            "", "help", "preview starter",
            "keys", "keys list", "keys Notch", "keys send Notch starter", "keys send Notch starter 5",
            "claim", "claim all", "claim starter", "claim starter 3", "claim starter all",
            "deposit", "deposit all", "deposit starter", "deposit starter 3", "deposit starter all",
            "history", "history 20", "history view Notch", "history view Notch 10",
            "luckychest", "luckychest on", "luckychest off",
            "give all starter", "give Notch starter 5 virtual", "give Notch starter 1 key virtual -s",
            "give Notch starter 2 crate virtual -silent", "give Notch 5 starter key virtual",
            "take Notch starter", "take Notch starter virtual -s", "take all starter 2 crate virtual",
            "list", "info starter", "enable starter", "disable starter",
            "open starter", "open starter force", "open starter -s", "open starter force -s",
            "open starter all", "open starter Notch force -silent",
            "set starter world 10 64 -20", "set starter", "unset", "unset all starter",
            "editor", "editor starter",
            "web", "web stop", "web starter auto-reload", "web auto-reload starter",
            "share", "share readonly starter", "share starter readonly", "share stop",
            "create vip", "clone starter vip", "delete starter", "delete starter confirm", "add reward starter", "add reward starter 25",
            "odds starter", "simulate starter", "simulate starter 500",
            "test starter diamonds", "test starter diamonds dry", "test starter diamonds -s", "test starter diamonds Notch dry -silent",
            "grant Notch starter diamonds",
            "placed", "placed starter", "placed starter 2", "reset cooldown Notch", "reset cooldown Notch starter",
            "lookup", "lookup key 1a2b3c4d", "lookup player Notch", "revoke 1a2b3c4d",
            "edits", "edits inspect 1", "edits apply 3", "edits drop 2",
            "errors", "reload", "menus reset", "menus reset history", "animations reset", "animations reset csgo",
            "extensions", "extensions list", "extensions info cinematic", "extensions reload",
            "debug", "debug on", "debug off", "particles", "particles on", "particles off",
            "migrate specializedcrates", "migrate specializedcrates --dry-run /srv/old",
            "migrate crazycrates", "migrate crazycrates --dry-run /srv/cc",
            "migrate excellentcrates", "migrate excellentcrates --overwrite /srv/ec",
        ]) assertTrue(runnable(everything, input), "/xalicrates $input should run")
    }

    @Test
    fun `the old names are gone`() {
        for (input in [
            "givekey Notch starter", "takekey Notch starter", "givecrate Notch starter", "forceopen starter",
            "place starter", "placed clear starter",
            "setcrate starter", "spawncrate starter world 1 2 3", "deletecrate", "delall starter",
            "validate", "toggleparticles", "admin enable starter",
            "player Notch keys", "player Notch key give starter 5 virtual", "player all crate give starter 2",
            "crate list", "crate starter info", "crate starter enable",
        ]) assertFalse(runnable(everything, input), "/xalicrates $input should not exist")
    }

    @Test
    fun `holding options parsing`() {
        val crates = setOf("starter", "legendary")
        assertEquals(
            HoldingOptions.Result.Ok(HoldingOptions(crateId = "starter", amount = 1, isCrate = false, virtual = false, silent = false)),
            HoldingOptions.parse("starter", "", crates),
        )
        assertEquals(
            HoldingOptions.Result.Ok(HoldingOptions(crateId = "starter", amount = 5, isCrate = false, virtual = true, silent = true)),
            HoldingOptions.parse("starter", "5 key virtual -s", crates),
        )
        assertEquals(
            HoldingOptions.Result.Ok(HoldingOptions(crateId = "legendary", amount = 3, isCrate = true, virtual = true, silent = true)),
            HoldingOptions.parse("legendary", "-silent virtual crate 3", crates),
        )
        // Amount-first natural fallback: `/xcrates give Steve 1 starter key virtual`
        assertEquals(
            HoldingOptions.Result.Ok(HoldingOptions(crateId = "starter", amount = 1, isCrate = false, virtual = true, silent = false)),
            HoldingOptions.parse("1", "starter key virtual", crates),
        )
        assertTrue(HoldingOptions.parse("starter", "0", crates) is HoldingOptions.Result.Invalid)
        assertTrue(HoldingOptions.parse("starter", "-2", crates) is HoldingOptions.Result.Invalid)
        assertTrue(HoldingOptions.parse("starter", "5 10", crates) is HoldingOptions.Result.Invalid)
        assertTrue(HoldingOptions.parse("starter", "key crate", crates) is HoldingOptions.Result.Invalid)
        assertTrue(HoldingOptions.parse("starter", "physical virtual", crates) is HoldingOptions.Result.Invalid)
        assertTrue(HoldingOptions.parse("starter", "bogus", crates) is HoldingOptions.Result.Invalid)
        assertTrue(HoldingOptions.parse("5", "virtual", crates) is HoldingOptions.Result.Invalid)

        assertEquals(listOf("1", "key", "crate", "virtual", "physical", "-s", "-silent"), HoldingOptions.suggestions("starter", [], crates))
        assertEquals(listOf("key", "crate", "-s", "-silent"), HoldingOptions.suggestions("starter", ["5", "virtual"], crates))
        assertEquals(listOf("-s", "-silent"), HoldingOptions.suggestions("starter", ["5", "key", "virtual"], crates))
        assertEquals(emptyList<String>(), HoldingOptions.suggestions("starter", ["5", "key", "virtual", "-s"], crates))
        assertEquals(crates.toList(), HoldingOptions.suggestions("5", [], crates))
    }

    @Test
    fun `open options parsing`() {
        assertEquals(OpenOptions.Result.Ok(OpenOptions()), OpenOptions.parse(""))
        assertEquals(OpenOptions.Result.Ok(OpenOptions(target = null, force = true, silent = true)), OpenOptions.parse("force -s"))
        assertEquals(OpenOptions.Result.Ok(OpenOptions(target = null, force = true, silent = true)), OpenOptions.parse("-silent force"))
        assertEquals(OpenOptions.Result.Ok(OpenOptions(target = "Notch", force = true, silent = true)), OpenOptions.parse("Notch force -s"))
        assertEquals(OpenOptions.Result.Ok(OpenOptions(target = "all", force = false, silent = true)), OpenOptions.parse("-s all"))
        assertTrue(OpenOptions.parse("Notch extra") is OpenOptions.Result.Invalid)

        assertEquals(listOf("all", "Notch", "force", "-s", "-silent"), OpenOptions.suggestions([], ["Notch"]))
        assertEquals(listOf("force", "-s", "-silent"), OpenOptions.suggestions(["Notch"], ["Notch"]))
        assertEquals(listOf("-s", "-silent"), OpenOptions.suggestions(["Notch", "force"], ["Notch"]))
        assertEquals(emptyList<String>(), OpenOptions.suggestions(["Notch", "force", "-s"], ["Notch"]))
    }

    @Test
    fun `aliases come with and without the x`() {
        assertEquals(["crates", "xcrates", "crate", "xcrate"], CratesCommand.ALIASES)
        assertEquals(["keys", "cratekeys", "xcratekeys", "cratekey", "xcratekey"], CratesCommand.KEYS_ALIASES)
        assertEquals(["rewards"], CratesCommand.REWARDS_ALIASES)
        for ([label, aliases] in [
            CratesCommand.LABEL   to CratesCommand.ALIASES,
            CratesCommand.KEYS    to CratesCommand.KEYS_ALIASES,
            CratesCommand.REWARDS to CratesCommand.REWARDS_ALIASES,
        ]) {
            val names = aliases + label
            // The plugin's own command (`xalicrates`) has `crates` and `xcrates`; a standalone one is `x<name>` with `<name>` an alias.
            for (name in aliases) {
                val twin = if (name.startsWith("x")) name.removePrefix("x") else "x$name"
                assertTrue(twin in names, "/$name has no /$twin next to it")
            }
            assertEquals(names.size, names.toSet().size, "a name is registered twice for /$label")
        }
        assertEquals(["a", "ab", "xab"], withAndWithoutX(["a", "ab"]))
    }

    @Test
    fun `help lists only the sections a permission opens`() {
        val commands = MessageConfig().commands
        val player = commands.help(filler, "xalicrates")
        assertTrue("/xalicrates preview <crate>" in player.replace("&d", "").replace("&r", ""))
        assertFalse(["give <player", "take <player", "editor", "reload", "migrate"].any { it in player })

        assertTrue("migrate" !in commands.help(filler, "xalicrates", admin = true, give = true, edit = true))
        assertTrue("migrate specializedcrates" in commands.help(filler, "xalicrates", migrate = true))
        assertTrue("give <player|all> <crate>" in commands.help(filler, "xalicrates", give = true))
        assertTrue("take <player|all> <crate>" in commands.help(filler, "xalicrates", give = true))
        assertTrue("unset [all <crate>]" in commands.help(filler, "xalicrates", edit = true))
        // Every command a help line names is one the map has.
        val everyone = commands.help(filler, "xalicrates", admin = true, give = true, edit = true, migrate = true)
        for (word in ["list", "enable|disable <crate>", "keys <player>", "history view <player>", "open <crate>", "particles", "auto-reload", "edits"])
            assertTrue(word in everyone, "help does not mention $word")
        assertFalse(["givekey", "setcrate", "delall", "toggleparticles", "forceopen", "player <player"].any { it in everyone })
    }

    @Test
    fun `message pluralization and self phrasing`() {
        val cfg = MessageConfig()
        fun plain(s: String) = s.replace(Regex("""&[0-9a-fk-or]"""), "")
        assertEquals("Gave Notch 1x Starter virtual key.", plain(cfg.admin.gaveKey(filler, "Notch", 1, "Starter", "virtual")))
        assertEquals("Gave Notch 5x Starter virtual keys.", plain(cfg.admin.gaveKey(filler, "Notch", 5, "Starter", "virtual")))
        assertEquals("Gave Notch 1x Starter virtual key. (silent)", plain(cfg.admin.gaveKey(filler, "Notch", 1, "Starter", "virtual", silent = true)))
        assertEquals("Gave yourself 1x Starter virtual key.", plain(cfg.admin.gaveKeySelf(filler, 1, "Starter", "virtual")))
        assertEquals("Took 1x Starter virtual key from yourself.", plain(cfg.admin.tookKeySelf(filler, 1, "Starter", "virtual")))
        assertTrue(plain(cfg.admin.takenKey(filler, 1, "Starter", "virtual")).endsWith("1x Starter virtual key was taken from you."))
        assertTrue(plain(cfg.admin.takenKey(filler, 3, "Starter", "virtual")).endsWith("3x Starter virtual keys were taken from you."))
        assertEquals("Gave 1x Starter virtual key to 1 online player.", plain(cfg.admin.gaveAll(filler, 1, "Starter", "virtual", isCrate = false, players = 1)))
        assertEquals("Gave 2x Starter virtual crates to 4 online players.", plain(cfg.admin.gaveAll(filler, 2, "Starter", "virtual", isCrate = true, players = 4)))
        assertEquals("Configuration reloaded: 1 crate, 1 animation.", cfg.commands.reload(filler, 1, 1))
        assertEquals("Configuration reloaded: 3 crates, 2 animations.", cfg.commands.reload(filler, 3, 2))
    }

    @Test
    fun `migrate flags come in any order`() {
        assertEquals(MigrateOptions(), MigrateOptions.parse(""))
        assertEquals(MigrateOptions(dryRun = true), MigrateOptions.parse("--dry-run"))
        assertEquals(MigrateOptions(path = "/srv/old", dryRun = true, skipData = true), MigrateOptions.parse("--skip-data /srv/old --DRY-RUN"))
        assertEquals(MigrateOptions(path = "a", overwrite = true), MigrateOptions.parse("  a   --overwrite  b "))
        assertNull(MigrateOptions.parse("--overwrite").path)
    }

    @Test
    fun `test reward options parsing`() {
        assertEquals(TestRewardOptions.Result.Ok(TestRewardOptions()), TestRewardOptions.parse(""))
        assertEquals(TestRewardOptions.Result.Ok(TestRewardOptions(target = null, dry = true, silent = false)), TestRewardOptions.parse("dry"))
        assertEquals(TestRewardOptions.Result.Ok(TestRewardOptions(target = null, dry = true, silent = true)), TestRewardOptions.parse("--dry-run -s"))
        assertEquals(TestRewardOptions.Result.Ok(TestRewardOptions(target = "Notch", dry = true, silent = true)), TestRewardOptions.parse("-silent Notch dry"))
        assertTrue(TestRewardOptions.parse("Notch extra") is TestRewardOptions.Result.Invalid)

        assertEquals(listOf("Notch", "dry", "-s", "-silent"), TestRewardOptions.suggestions([], ["Notch"]))
        assertEquals(listOf("dry", "-s", "-silent"), TestRewardOptions.suggestions(["Notch"], ["Notch"]))
        assertEquals(listOf("-s", "-silent"), TestRewardOptions.suggestions(["Notch", "dry"], ["Notch"]))
        assertEquals(emptyList<String>(), TestRewardOptions.suggestions(["Notch", "dry", "-s"], ["Notch"]))
    }

    @Test
    fun `reward test inspection resolves fallback linked chances and effects`() {
        val crate = CrateConfig(
            tiers = mapOf(
                "legendary" to TierConfig(
                    displayName = "&6Legendary",
                    actions = [CrateActionConfig(type = CrateActionType.BROADCAST, value = "Won {reward} ({chance}%)")],
                ),
            ),
            rewards = mapOf(
                "vip" to RewardConfig(
                    weight = 20.0,
                    rarity = "legendary",
                    maxWins = 2,
                    displayItem = CrateItem(material = "diamond_sword", name = "&6VIP ({chance}%)"),
                    giveItem = GiveItemConfig(enabled = true),
                    commands = ["lp user {player} parent add vip"],
                    linkedRewards = ["bonus"],
                    fallback = FallbackRewardConfig(permission = "group.vip", reward = "coins", bypassPermission = ""),
                ),
                "coins" to RewardConfig(
                    weight = 80.0,
                    fallbackOnly = true,
                    displayItem = CrateItem(material = "gold_ingot", name = "&eFallback Coins"),
                    giveItem = GiveItemConfig(enabled = false),
                    commands = ["eco give {player} 500 ({chance}%)"],
                    linkedRewards = ["bonus"],
                ),
                "bonus" to RewardConfig(
                    weight = 10.0,
                    displayItem = CrateItem(material = "emerald", name = "&aBonus"),
                    giveItem = GiveItemConfig(enabled = true),
                    items = [CrateItem(material = "apple")],
                    linkedRewards = ["vip"], // cycle guard test
                ),
            ),
        )

        val direct = CrateOpenService.inspectReward(
            crateId = "starter",
            crate = crate,
            crateDisplayName = "&dStarter",
            rewardId = "vip",
            rollCtx = RollContext(playerWins = mapOf("vip" to 1)),
            hasPermission = { false },
            dry = true,
        )!!
        assertEquals("vip", direct.resolvedId)
        assertFalse(direct.fallbackTriggered)
        assertEquals("&6Legendary", direct.rarity)
        assertEquals("66.67", direct.chance)
        assertEquals(1, direct.wins)
        assertEquals(2, direct.maxWins)
        assertTrue(direct.obtainable)
        assertEquals(3, direct.itemCount) // vip display + bonus display + bonus extra apple
        assertEquals(["bonus"], direct.linkedRewards)
        assertEquals(["lp user {player} parent add vip"], direct.consoleCommands)
        assertTrue(direct.hasEffects)

        val fallback = CrateOpenService.inspectReward(
            crateId = "starter",
            crate = crate,
            crateDisplayName = "&dStarter",
            rewardId = "vip",
            hasPermission = { it == "group.vip" },
            dry = true,
        )!!
        assertEquals("coins", fallback.resolvedId)
        assertTrue(fallback.fallbackTriggered)
        assertEquals("group.vip", fallback.fallbackPermission)
        assertEquals(["eco give {player} 500 (0%)"], fallback.consoleCommands)
        assertEquals(["bonus"], fallback.linkedRewards)
        assertEquals(2, fallback.itemCount) // bonus display + bonus apple (coins has giveItem=false)
    }
}
