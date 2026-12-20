package mc.xalitoria.crates.paper

import mc.xalitoria.crates.paper.data.model.AmbientEffectsConfig
import mc.xalitoria.crates.paper.data.model.AnimationConfig
import mc.xalitoria.crates.paper.data.model.AnimationType
import mc.xalitoria.crates.paper.data.model.ConfigProblem
import mc.xalitoria.crates.paper.data.model.CrateBehaviorConfig
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.CustomEffectConfig
import mc.xalitoria.crates.paper.data.model.EffectPhase
import mc.xalitoria.crates.paper.data.model.KnownExtensions
import mc.xalitoria.crates.paper.data.model.OpenEffectsConfig
import mc.xalitoria.crates.paper.data.model.OpeningConfig
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.data.model.TierConfig
import mc.xalitoria.crates.paper.data.model.Validation
import mc.xalitoria.crates.paper.extension.CrateExtensions
import mc.xalitoria.crates.paper.extension.ExtensionRegistry
import mc.xalitoria.crates.paper.service.CrateRegistry
import net.xalitoria.crates.AmbientCrateEffect
import net.xalitoria.crates.AnimationContext
import net.xalitoria.crates.BehaviorResult
import net.xalitoria.crates.CrateAnimationFactory
import net.xalitoria.crates.CrateAnimationSession
import net.xalitoria.crates.CrateAnimationStartEvent
import net.xalitoria.crates.CrateBehavior
import net.xalitoria.crates.CrateEffect
import net.xalitoria.crates.CrateEffectsPlayEvent
import net.xalitoria.crates.CrateExtension
import net.xalitoria.crates.CrateExtensionContext
import net.xalitoria.crates.CrateOpenEvent
import net.xalitoria.crates.CratePlaceEvent
import net.xalitoria.crates.CratePreOpenEvent
import net.xalitoria.crates.CratePreviewOpenEvent
import net.xalitoria.crates.CrateReloadEvent
import net.xalitoria.crates.CrateRemoveEvent
import net.xalitoria.crates.CrateRemoveReason
import net.xalitoria.crates.CrateRerollEvent
import net.xalitoria.crates.CrateRewardDeliverEvent
import net.xalitoria.crates.CrateRewardRollEvent
import net.xalitoria.crates.KeyTakeEvent
import net.xalitoria.crates.KeyUseEvent
import net.xalitoria.crates.PlacedCrateInfo
import net.xalitoria.crates.RewardInfo
import net.xalitoria.crates.XaliCratesApi
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.event.Listener
import org.bukkit.plugin.Plugin
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.lang.reflect.Proxy
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.logging.Logger
import javax.tools.ToolProvider

class ExtensionsAndEventsTest {
    /** Compiles Java source for a test [CrateExtension] into a real jar file on disk (no server needed). */
    private fun buildExtensionJar(
        dir: Path,
        jarName: String,
        className: String,
        javaSource: String,
        withServiceFile: Boolean = true,
    ): Path {
        val work = Files.createTempDirectory("ext-compile")
        val srcFile = work.resolve("$className.java")
        Files.writeString(srcFile, javaSource)
        val compiler = ToolProvider.getSystemJavaCompiler() ?: error("No system javac available")
        val cp = System.getProperty("java.class.path")
        val rc = compiler.run(null, null, null, "-cp", cp, "-d", work.toString(), srcFile.toString())
        assertEquals(0, rc, "Test extension $className should compile cleanly")
        val jarPath = dir.resolve(jarName)
        JarOutputStream(Files.newOutputStream(jarPath)).use { out ->
            Files.walk(work).use { stream ->
                stream.filter { Files.isRegularFile(it) && it.toString().endsWith(".class") }.forEach { cls ->
                    val entryName = work.relativize(cls).toString().replace('\\', '/')
                    out.putNextEntry(JarEntry(entryName))
                    out.write(Files.readAllBytes(cls))
                    out.closeEntry()
                }
            }
            if (withServiceFile) {
                out.putNextEntry(JarEntry("META-INF/services/net.xalitoria.crates.CrateExtension"))
                out.write("$className\n".toByteArray())
                out.closeEntry()
            }
        }
        return jarPath
    }

    @Test
    fun `extension registry namespaces and enforces ownership`() {
        val registry = ExtensionRegistry()
        val ownerA = Any()
        val ownerB = Any()

        val anim = CrateAnimationFactory { object : CrateAnimationSession() { override fun start() {} } }
        val effect = CrateEffect { }
        val ambient = AmbientCrateEffect { }
        val behavior = object : CrateBehavior() {}

        registry.addAnimation(ownerA, "cinematic:meteor", anim)
        registry.addEffect(ownerA, "cinematic:beam", effect)
        registry.addAmbientEffect(ownerA, "cinematic:halo", ambient)
        registry.addBehavior(ownerA, "cinematic:pity", behavior)

        assertNotNull(registry.animation("CINEMATIC:METEOR"))
        assertNotNull(registry.effect("cinematic:beam"))
        assertNotNull(registry.ambientEffect("cinematic:halo"))
        assertNotNull(registry.behavior("cinematic:pity"))
        assertEquals(
            ["animation cinematic:meteor", "effect cinematic:beam", "ambient cinematic:halo", "behavior cinematic:pity"],
            registry.addedBy(ownerA),
        )

        // Different owner cannot overwrite an existing registration; same owner can replace.
        assertThrows(IllegalArgumentException::class.java) { registry.addAnimation(ownerB, "cinematic:meteor", anim) }
        registry.addAnimation(ownerA, "cinematic:meteor", anim)

        assertTrue(registry.removeAll(ownerA))
        assertNull(registry.animation("cinematic:meteor"))
        assertTrue(registry.addedBy(ownerA).isEmpty())

        assertEquals("myplugin:spin", ExtensionRegistry.qualifyForPlugin("MyPlugin", "spin"))
        assertEquals("custom:spin", ExtensionRegistry.qualifyForPlugin("MyPlugin", "custom:spin"))
        assertThrows(IllegalArgumentException::class.java) { ExtensionRegistry.qualifyForPlugin("MyPlugin", "Bad Name!") }
    }

    @Test
    fun `extension jar lifecycle waiting reload and unload`(@TempDir tempDir: Path) {
        val extDir = tempDir.resolve("extensions").also { Files.createDirectories(it) }
        val enabled = linkedMapOf<String, ClassLoader>()
        val listeners = mutableListOf<Listener>()
        val released = mutableListOf<AutoCloseable>()

        buildExtensionJar(
            dir = extDir,
            jarName = "cinematic.jar",
            className = "TestCinematicExtension",
            javaSource = """
                import net.xalitoria.crates.BehaviorOpenContext;
                import net.xalitoria.crates.BehaviorResult;
                import net.xalitoria.crates.CrateAnimationSession;
                import net.xalitoria.crates.CrateBehavior;
                import net.xalitoria.crates.CrateExtension;
                import net.xalitoria.crates.CrateExtensionContext;
                import org.bukkit.event.Listener;
                import java.util.List;

                public class TestCinematicExtension extends CrateExtension {
                    public static int reloads = 0;
                    public static int unregisters = 0;

                    @Override public String getIdentifier() { return "cinematic"; }
                    @Override public String getAuthor() { return "Xali"; }
                    @Override public String getVersion() { return "1.0.0"; }
                    @Override public List<String> getRequiredPlugins() { return List.of("MythicMobs"); }

                    @Override
                    public void register(CrateExtensionContext ctx) {
                        ctx.registerAnimation("meteor", animCtx -> new CrateAnimationSession() {
                            @Override public void start() { animCtx.completeWithRolled(); }
                            @Override public boolean keepsPlacedBlockUntilComplete() { return true; }
                        });
                        ctx.registerEffect("beam", effCtx -> {});
                        ctx.registerAmbientEffect("halo", ambCtx -> {});
                        ctx.registerBehavior("pity", new CrateBehavior() {
                            @Override public BehaviorResult checkOpen(BehaviorOpenContext c) { return BehaviorResult.allow(); }
                        });
                        ctx.registerListener(new Listener() {});
                    }

                    @Override public void onReload() { reloads++; }
                    @Override public void unregister() { unregisters++; }
                }
            """.trimIndent(),
        )

        // Also drop a jar with no CrateExtension to verify problem reporting.
        JarOutputStream(Files.newOutputStream(extDir.resolve("empty.jar"))).use { }

        val registry = ExtensionRegistry()
        val host = object : CrateExtensions.Host {
            override val plugin: Plugin = Proxy.newProxyInstance(Plugin::class.java.classLoader, arrayOf(Plugin::class.java)) { proxy, method, args ->
                when (method.name) {
                    "equals" -> proxy === args[0]
                    "hashCode" -> System.identityHashCode(proxy)
                    "getName" -> "XaliCrates"
                    else -> null
                }
            } as Plugin
            override val api: XaliCratesApi = Proxy.newProxyInstance(XaliCratesApi::class.java.classLoader, arrayOf(XaliCratesApi::class.java)) { _, _, _ -> null } as XaliCratesApi
            override val folder: Path = extDir
            override val logger: Logger = Logger.getLogger("ExtensionsTest")
            override val parent: ClassLoader = CrateExtension::class.java.classLoader
            override fun enabledPlugins(): Map<String, ClassLoader> = enabled
            override fun listen(listener: Listener) { listeners.add(listener) }
            override fun unlisten(listener: Listener) { listeners.remove(listener) }
            override fun release(loader: AutoCloseable) {
                released.add(loader)
                loader.close()
            }
        }

        val manager = CrateExtensions(host, registry)
        assertEquals(0, manager.load())
        assertEquals(1, manager.entries.size)
        assertEquals(1, manager.problems.size)
        assertTrue(manager.problems.containsKey("empty.jar"))
        val entry = manager.find("cinematic")!!
        assertEquals(CrateExtensions.State.Waiting(["MythicMobs"]), entry.state)
        assertNull(registry.animation("cinematic:meteor"))

        // Enabling required plugin transitions Waiting -> Registered and wires all 4 hook kinds + listener.
        enabled["mythicmobs"] = ClassLoader.getSystemClassLoader()
        assertTrue(manager.pluginEnabled("MythicMobs"))
        assertEquals(CrateExtensions.State.Registered, entry.state)
        assertNotNull(registry.animation("cinematic:meteor"))
        assertNotNull(registry.effect("cinematic:beam"))
        assertNotNull(registry.ambientEffect("cinematic:halo"))
        assertNotNull(registry.behavior("cinematic:pity"))
        assertEquals(1, listeners.size)

        // onReload propagates cleanly.
        manager.notifyReload()

        // Disabling required plugin unregisters hooks & listener and moves back to Waiting.
        enabled.remove("mythicmobs")
        assertTrue(manager.pluginDisabled("MythicMobs"))
        assertTrue(entry.state is CrateExtensions.State.Waiting)
        assertNull(registry.animation("cinematic:meteor"))
        assertEquals(0, listeners.size)

        // Full unload releases classloaders cleanly.
        manager.unload(closing = true)
        assertFalse(manager.isLoaded)
        assertEquals(1, released.size)
    }

    @Test
    fun `extension animation preset round-trip and validation`() {
        val preset = AnimationConfig(
            type = AnimationType.EXTENSION,
            inventoryTitle = "&6Meteor Drop",
            extension = "cinematic:meteor",
            settings = mapOf("height" to "14", "color" to "#ffaa00"),
        )
        val encoded = CrateRegistry.encodeAnimation(preset)
        assertTrue("type: EXTENSION" in encoded)
        assertTrue("extension: \"cinematic:meteor\"" in encoded)
        assertTrue("height: \"14\"" in encoded)
        assertFalse("stages:" in encoded)

        val decoded = CrateRegistry.yaml.decodeFromString(AnimationConfig.serializer(), encoded)
        assertEquals(AnimationType.EXTENSION, decoded.type)
        assertEquals("cinematic:meteor", decoded.extension)
        assertEquals(mapOf("height" to "14", "color" to "#ffaa00"), decoded.settings)

        // Missing extension id is an ERROR; unknown id after load is a WARNING; registered id has no issues.
        val missing = Validation.validateAnimation("bad", AnimationConfig(type = AnimationType.EXTENSION, extension = ""))
        assertTrue(missing.any { it.path == "extension" && it.severity == ConfigProblem.Severity.ERROR })

        val unknown = Validation.validateAnimation("meteor", preset, extensions = KnownExtensions(loaded = true))
        assertTrue(unknown.any { it.path == "extension" && it.severity == ConfigProblem.Severity.WARNING })

        val ok = Validation.validateAnimation(
            "meteor",
            preset,
            extensions = KnownExtensions(loaded = true, animations = setOf("cinematic:meteor")),
        )
        assertTrue(ok.isEmpty(), "Expected no issues, got $ok")

        // Crate validation with extension animation, custom open/pre-open/ambient effects, and behaviors.
        val crate = CrateConfig(
            opening = OpeningConfig(
                animation = "cinematic:meteor",
                animationSettings = mapOf("height" to "20"),
            ),
            ambient = AmbientEffectsConfig(custom = [CustomEffectConfig("cinematic:halo")]),
            effects = OpenEffectsConfig(custom = [CustomEffectConfig("cinematic:beam", phase = EffectPhase.PRE_OPEN)]),
            tiers = mapOf("epic" to TierConfig(custom = [CustomEffectConfig("cinematic:beam")])),
            behaviors = [CrateBehaviorConfig("cinematic:pity", mapOf("threshold" to "10"))],
            rewards = mapOf("gem" to RewardConfig(weight = 10.0, rarity = "epic", displayItem = CrateItem(material = "diamond"))),
        )
        val loadedExt = KnownExtensions(
            loaded = true,
            animations = setOf("cinematic:meteor"),
            effects = setOf("cinematic:beam"),
            ambientEffects = setOf("cinematic:halo"),
            behaviors = setOf("cinematic:pity"),
        )
        val crateIssues = Validation.validateCrate("vip", crate, knownAnimations = setOf("csgo"), extensions = loadedExt)
        assertTrue(crateIssues.none { it.severity == ConfigProblem.Severity.ERROR }, "Unexpected errors: $crateIssues")
        assertTrue(crateIssues.none { "unknown" in it.message }, "Unexpected unknown warnings: $crateIssues")

        val missingExtIssues = Validation.validateCrate("vip", crate, knownAnimations = setOf("csgo"), extensions = KnownExtensions(loaded = true))
        assertTrue(missingExtIssues.any { it.path == "opening.animation" })
        assertTrue(missingExtIssues.any { it.path == "ambient.custom[0].type" })
        assertTrue(missingExtIssues.any { it.path == "effects.custom[0].type" })
        assertTrue(missingExtIssues.any { it.path == "tiers.epic.custom[0].type" })
        assertTrue(missingExtIssues.any { it.path == "behaviors[0].type" })
    }

    @Test
    fun `enhanced and new API events preserve backwards compat and mutability`() {
        val loc = Location(null, 10.0, 64.0, -5.0)
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
            when (method.name) {
                "getLocation" -> loc.clone()
                "getUniqueId" -> UUID(0L, 1L)
                "getName" -> "Steve"
                else -> null
            }
        } as Player
        val placed = PlacedCrateInfo(1L, "starter", "world", 10, 64, -5, 1000L, 0L, loc)
        val r1 = RewardInfo("gem", "Gem", 10.0, 50.0, "epic", false, false, null)
        val r2 = RewardInfo("gold", "Gold", 10.0, 50.0, "common", false, false, null)

        // CratePreOpenEvent backwards-compat + new constructor
        val compatPre = CratePreOpenEvent(player, "starter", false, true)
        assertTrue(compatPre.skipAnimation)
        assertEquals("", compatPre.animation)
        val fullPre = CratePreOpenEvent(player, "starter", loc, placed, false, false, false, false, "csgo", false)
        fullPre.animation = "cinematic:meteor"
        fullPre.skipAnimation = true
        fullPre.silent = true
        fullPre.cancelMessage = "&cBlocked!"
        fullPre.isCancelled = true
        assertEquals("cinematic:meteor", fullPre.animation)
        assertEquals(10.0, fullPre.getLocation().x)
        assertEquals("&cBlocked!", fullPre.cancelMessage)

        // CrateAnimationStartEvent
        val animStart = CrateAnimationStartEvent(player, "starter", "csgo", loc, placed, false, false)
        animStart.animationId = "cinematic:meteor"
        animStart.skipAnimation = true
        assertEquals("cinematic:meteor", animStart.animationId)
        assertTrue(animStart.skipAnimation)

        // CrateRewardRollEvent keeps initialRewards immutable while rewardIds is mutable
        val rollEvent = CrateRewardRollEvent(player, "starter", loc, placed, false, false, false, [r1])
        assertEquals(["gem"], rollEvent.getRewardIds())
        rollEvent.setRewardIds(["gold", "gem"])
        assertEquals(["gold", "gem"], rollEvent.getRewardIds())
        assertEquals(1, rollEvent.initialRewards.size)
        assertEquals("gem", rollEvent.initialRewards[0].id)

        // CrateRerollEvent
        val reroll = CrateRerollEvent(player, "starter", 1, 3, 500.0, "coins", [r1])
        reroll.cost = 0.0
        reroll.isCancelled = true
        assertEquals(0.0, reroll.cost)
        assertTrue(reroll.isCancelled)

        // CrateRewardDeliverEvent
        val deliver = CrateRewardDeliverEvent(player, "starter", r1, wasFallback = true, linked = false)
        deliver.suppressItems = true
        deliver.suppressCommands = true
        assertTrue(deliver.suppressItems && deliver.suppressCommands)

        // CrateEffectsPlayEvent
        val fx = CrateEffectsPlayEvent(player, "starter", loc, placed, [r1, r2], "epic", false, false)
        fx.silent = true
        fx.isCancelled = true
        assertEquals("epic", fx.rarity)
        assertEquals(2, fx.rewards.size)

        // CrateOpenEvent (both constructors)
        val compatOpen = CrateOpenEvent(player, "starter", [r1], 1, true)
        assertFalse(compatOpen.deferred)
        val fullOpen = CrateOpenEvent(player, "starter", [r1], 2, false, loc, placed, silent = true, deferred = true)
        assertTrue(fullOpen.silent && fullOpen.deferred)
        assertEquals(placed, fullOpen.placedCrate)

        // KeyUseEvent (both constructors) & KeyTakeEvent
        val compatKey = KeyUseEvent(player, "starter", true)
        assertEquals("starter", compatKey.keyCrateId)
        assertEquals(1, compatKey.amount)
        val fullKey = KeyUseEvent(player, "starter", "universal", 5, false)
        assertEquals("universal", fullKey.keyCrateId)
        assertEquals(5, fullKey.amount)
        val takeEvent = KeyTakeEvent(UUID(0L, 1L), "starter", 3, true)
        assertEquals(3, takeEvent.amount)

        // Place / Remove / Preview / Reload events
        val placeEv = CratePlaceEvent(player, "starter", loc, 0L)
        placeEv.expiresAt = 9999L
        assertEquals(9999L, placeEv.expiresAt)
        val removeEv = CrateRemoveEvent(player, placed, CrateRemoveReason.ADMIN_BREAK)
        assertEquals("starter", removeEv.crateId)
        assertEquals(CrateRemoveReason.ADMIN_BREAK, removeEv.reason)
        val previewEv = CratePreviewOpenEvent(player, "starter", placed)
        previewEv.isCancelled = true
        assertTrue(previewEv.isCancelled)
        val reloadEv = CrateReloadEvent(5, 11, 2)
        assertEquals(2, reloadEv.extensionCount)
    }

    @Test
    fun `encode animation escapes newlines colons quotes and keys against YAML injection`() {
        val tricky = AnimationConfig(
            type = AnimationType.EXTENSION,
            inventoryTitle = "&6Line1\ninjected-top-level: true\n\"quoted\"\\slash\t!",
            extension = "cinematic:meteor\nextra: bad",
            settings = mapOf(
                "safe_key"           to "val1\ninjected: boom",
                "bad: key\ninjected" to "quote\"and\\slash",
            ),
        )
        val encoded = CrateRegistry.encodeAnimation(tricky)
        val decoded = CrateRegistry.yaml.decodeFromString(AnimationConfig.serializer(), encoded)
        assertEquals(tricky.type, decoded.type)
        assertEquals(tricky.inventoryTitle, decoded.inventoryTitle)
        assertEquals(tricky.extension, decoded.extension)
        assertEquals(tricky.settings, decoded.settings)
    }
}
