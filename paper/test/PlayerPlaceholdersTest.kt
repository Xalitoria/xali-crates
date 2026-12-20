package mc.xalitoria.crates.paper

import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.MultiCrateConfig
import mc.xalitoria.crates.paper.external.crateExpansionPlaceholders
import mc.xalitoria.crates.paper.hologram.DataField
import mc.xalitoria.crates.paper.hologram.DisplayData
import mc.xalitoria.crates.paper.hologram.HologramProvider
import mc.xalitoria.crates.paper.hologram.HologramStyles
import mc.xalitoria.crates.paper.hologram.PacketHologram
import mc.xalitoria.crates.paper.hologram.PacketSender
import mc.xalitoria.crates.paper.service.PlayerPlaceholders
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.lang.reflect.Proxy
import java.util.UUID

class PlayerPlaceholdersTest {
    private val defaultResolver = PlayerPlaceholders.resolver

    @AfterEach
    fun restore() {
        PlayerPlaceholders.resolver = defaultResolver
    }

    private fun fakeWorld(name: String): World = Proxy.newProxyInstance(
        World::class.java.classLoader,
        [World::class.java],
    ) { proxy, method, args ->
        when (method.name) {
            "getName" -> name
            "getEnvironment" -> World.Environment.NORMAL
            "hashCode" -> name.hashCode()
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> name
            else -> null
        }
    } as World

    private class FakeState(
        val name: String,
        val id: UUID = UUID.nameUUIDFromBytes(name.toByteArray()),
        var level: Int = 10,
        var health: Double = 18.6,
        var ping: Int = 25,
        var displayName: Component = Component.text(name, NamedTextColor.GOLD),
        var perms: Set<String> = emptySet(),
        var op: Boolean = false,
        var x: Double = 1.0,
        var online: Boolean = true,
    )

    private fun fakePlayer(state: FakeState, world: World): Player = Proxy.newProxyInstance(
        Player::class.java.classLoader,
        [Player::class.java],
    ) { proxy, method, args ->
        when (method.name) {
            "getName" -> state.name
            "getUniqueId" -> state.id
            "isOnline" -> state.online
            "isOp" -> state.op
            "getLevel" -> state.level
            "getHealth" -> state.health
            "getPing" -> state.ping
            "getWorld" -> world
            "getLocation" -> Location(world, state.x, 64.0, 0.0)
            "getGameMode" -> GameMode.SURVIVAL
            "displayName" -> state.displayName
            "hasPermission" -> (args?.firstOrNull() as? String)?.let { it in state.perms } ?: false
            "hashCode" -> state.id.hashCode()
            "equals" -> proxy === args?.firstOrNull()
            "toString" -> state.name
            else -> null
        }
    } as Player

    @Test
    fun `resolves built-in util player placeholderable values`() {
        val world = fakeWorld("spawn")
        val steve = fakePlayer(
            FakeState(
                name = "Steve",
                id = UUID.fromString("12345678-1234-5678-9abc-def012345678"),
                level = 42,
                health = 17.6,
                ping = 20,
                perms = setOf("crates.vip"),
                op = true,
            ),
            world,
        )

        assertEquals(
            "Steve / 12345678-1234-5678-9abc-def012345678 / 42 / 18 / spawn / SURVIVAL / §a20 / true / true / false",
            PlayerPlaceholders.apply(
                steve,
                "{player_name} / {player_uuid_dashed} / {player_level} / {player_health_rounded} / {player_world} / {player_game_mode} / {player_colored_ping} / {player_has_permission_crates.vip} / {player_is_op} / {player_has_permission_nope}",
            ),
        )
        assertEquals("Keep {player_unknown_key}", PlayerPlaceholders.apply(steve, "Keep {player_unknown_key}"))
        assertEquals("Keep {player_name}", PlayerPlaceholders.apply(null, "Keep {player_name}"))
    }

    @Test
    fun `apply with PAPI shields percents from player values without blocking nested player names`() {
        val world = fakeWorld("world")
        val steve = fakePlayer(
            FakeState(name = "Steve", displayName = Component.text("50% %secret%")),
            world,
        )
        var papiCalls = 0
        val papi: (Player, String) -> String = { _, text ->
            papiCalls++
            text.replace("%secret%", "LEAKED").replace("%rank_Steve%", "VIP")
        }

        // Template has no `%`: PAPI is not called at all, so `%secret%` inside display name stays literal.
        assertEquals("50% %secret%", PlayerPlaceholders.applyWithPapi(steve, "{player_display_name}", papi))
        assertEquals(0, papiCalls)

        // Template has `%`: `%rank_{player_name}%` expands via PAPI while `%secret%` from `{player_display_name}` stays shielded.
        assertEquals("VIP - 50% %secret%", PlayerPlaceholders.applyWithPapi(steve, "%rank_{player_name}% - {player_display_name}", papi))
        assertEquals(1, papiCalls)
    }

    @Test
    fun `detects dynamic crate items for preview cache bypass`() {
        assertFalse(PlayerPlaceholders.hasDynamicPlaceholders(CrateItem(material = "diamond", name = "&bDiamond", lore = ["&7Chance: %chance%"])))
        assertTrue(PlayerPlaceholders.hasDynamicPlaceholders(CrateItem(material = "head:{player_name}")))
        assertTrue(PlayerPlaceholders.hasDynamicPlaceholders(CrateItem(material = "diamond", name = "&bFor {player_name}")))
        assertTrue(PlayerPlaceholders.hasDynamicPlaceholders(CrateItem(material = "diamond", lore = ["&7World: {player_world}"])))
    }

    @Test
    fun `packet hologram renders per-viewer player placeholders and deduplicates updates`() {
        val world = fakeWorld("hub")
        val plain = PlainTextComponentSerializer.plainText()
        val sent = mutableListOf<String>()
        val sender = object : PacketSender {
            override val provider = HologramProvider.PACKETEVENTS
            override fun spawn(viewer: Player, entityId: Int, uuid: UUID, at: Location, fields: List<DataField>) {
                val text = fields.first { it.index == DisplayData.TEXT }.value as Component
                sent += "spawn:${viewer.name}:${plain.serialize(text)}"
            }
            override fun update(viewer: Player, entityId: Int, fields: List<DataField>) {
                val text = fields.first { it.index == DisplayData.TEXT }.value as Component
                sent += "update:${viewer.name}:${plain.serialize(text)}"
            }
            override fun destroy(viewer: Player, entityId: Int) {
                sent += "destroy:${viewer.name}"
            }
        }

        val templates = ["&dWelcome &f{player_name}", "&7Level: &a{player_level}"]
        val holo = PacketHologram(
            sender = sender,
            entityId = 99,
            uuid = UUID.randomUUID(),
            at = Location(world, 0.0, 64.0, 0.0),
            range = 10.0,
            style = HologramStyles.default(32f),
            text = Component.text("fallback"),
            nearby = { _, _ -> [] },
            onRemove = {},
            rawTemplates = templates,
        )

        val anaState = FakeState("Ana", level = 5, x = 2.0)
        val bobState = FakeState("Bob", level = 12, x = 3.0)
        val ana = fakePlayer(anaState, world)
        val bob = fakePlayer(bobState, world)

        // Initial spawn renders per-viewer text.
        holo.update([ana, bob])
        assertEquals(
            ["spawn:Ana:Welcome Ana\nLevel: 5", "spawn:Bob:Welcome Bob\nLevel: 12"],
            sent,
        )

        // Refreshing with unchanged values sends no packets.
        sent.clear()
        holo.update([ana, bob])
        assertEquals(emptyList<String>(), sent)

        // Only Ana's level changes: only Ana receives an update packet.
        anaState.level = 6
        holo.update([ana, bob])
        assertEquals(["update:Ana:Welcome Ana\nLevel: 6"], sent)

        // Temporary static reward hologram followed by rawLines restore re-renders per-viewer text.
        sent.clear()
        holo.lines([Component.text("Won Diamond!")])
        assertEquals(setOf("update:Ana:Won Diamond!", "update:Bob:Won Diamond!"), sent.toSet())

        sent.clear()
        holo.rawLines(templates, [Component.text("fallback")])
        assertEquals(
            setOf("update:Ana:Welcome Ana\nLevel: 6", "update:Bob:Welcome Bob\nLevel: 12"),
            sent.toSet(),
        )
    }

    @Test
    fun `PlaceholderAPI expansion lists static and loaded crate suggestions`() {
        val base = crateExpansionPlaceholders()
        assertTrue(base.all { it.startsWith("%xcrates_") && it.endsWith("%") }, "all entries must be full %xcrates_...% tokens for /papi parse")
        assertTrue("%xcrates_placed%" in base)
        assertTrue("%xcrates_opens_all%" in base)
        assertTrue("%xcrates_opens_rolling_week%" in base)
        assertTrue("%xcrates_keys_<crate>%" in base)
        assertTrue("%xcrates_top_<crate>_<period>_<n>_player%" in base)

        val crates = mapOf(
            "common" to CrateConfig(),
            "hub" to CrateConfig(multiCrate = MultiCrateConfig(enabled = true, crates = ["common"])),
        )
        val live = crateExpansionPlaceholders(crates)
        assertTrue("%xcrates_crate_name_common%" in live)
        assertTrue("%xcrates_keys_common%" in live)
        assertTrue("%xcrates_total_keys_common%" in live)
        assertTrue("%xcrates_opens_common_all%" in live)
        assertTrue("%xcrates_crate_name_hub%" in live)
        assertFalse("%xcrates_keys_hub%" in live, "multi-crates should not suggest per-crate key placeholders")
    }
}
