package mc.xalitoria.crates.paper

import mc.xalitoria.crates.paper.data.config.MainConfig
import mc.xalitoria.crates.paper.data.model.AnimationConfig
import mc.xalitoria.crates.paper.data.model.AnimationStage
import mc.xalitoria.crates.paper.data.model.AnimationType
import mc.xalitoria.crates.paper.data.model.ConfigProblem
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateDisplayConfig
import mc.xalitoria.crates.paper.data.model.CrateDisplayKind
import mc.xalitoria.crates.paper.data.model.CsgoConfig
import mc.xalitoria.crates.paper.data.model.DiscoverConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.FallbackRewardConfig
import mc.xalitoria.crates.paper.data.model.GameNames
import mc.xalitoria.crates.paper.data.model.GiveItemConfig
import mc.xalitoria.crates.paper.data.model.MultiCrateConfig
import mc.xalitoria.crates.paper.data.model.OpenEffectsConfig
import mc.xalitoria.crates.paper.data.model.OpeningConfig
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.data.model.SoundConfig
import mc.xalitoria.crates.paper.data.model.Validation
import mc.xalitoria.crates.paper.service.CrateRegistry
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path

class ValidationAndRegistryTest {

    @Test
    fun starterDefaultsRoundTripCleanly(@TempDir dir: Path) {
        CrateRegistry.writeDefaultsIfEmpty(dir)
        val loaded = CrateRegistry.loadAll(dir)

        assertTrue("starter" in loaded.crates, "starter crate missing")
        assertTrue("all-crates" in loaded.crates, "all-crates multi-crate missing")
        assertTrue("starburst" in loaded.animations, "starburst animation missing")
        assertTrue(
            loaded.problems.values.flatten().none { it.severity == ConfigProblem.Severity.ERROR },
            "Unexpected validation errors: ${loaded.problems}",
        )
    }

    @Test
    fun crateValidationCatchesErrorsAndWarnings() {
        val bad = CrateConfig(
            display = CrateDisplayConfig(kind = CrateDisplayKind.ENTITY, entity = null),
            opening = OpeningConfig(animation = "nonexistent_anim", requiredSlots = 50),
            rewards = mapOf(
                "neg" to RewardConfig(
                    weight = -5.0,
                    displayItem = CrateItem("diamond"),
                    fallback = FallbackRewardConfig(permission = "vip.perk", reward = "missing_fallback"),
                ),
            ),
        )
        val problems = Validation.validateCrate("test", bad, knownAnimations = setOf("starburst"), knownCrates = setOf("test"))
        val paths = problems.map { it.path }.toSet()
        assertTrue("opening.required-slots" in paths)
        assertTrue("display.entity" in paths)
        assertTrue("opening.animation" in paths)
        assertTrue("rewards.neg.weight" in paths)
        assertTrue("rewards.neg.fallback.reward" in paths)
    }

    @Test
    fun multiCrateCannotReferenceItself() {
        val selfRef = CrateConfig(multiCrate = MultiCrateConfig(enabled = true, crates = ["hub", "starter"]))
        val problems = Validation.validateCrate("hub", selfRef, knownAnimations = emptySet(), knownCrates = setOf("hub", "starter"))
        assertTrue(problems.any { it.path == "multi-crate.crates[0]" && it.severity == ConfigProblem.Severity.ERROR })
    }

    @Test
    fun animationValidationChecksGridDimensions() {
        val bad = AnimationConfig(
            stages = listOf(
                AnimationStage(
                    stayTicks = 2,
                    grid = listOf("A,A,A"), // must be 9 columns
                ),
            ),
        )
        val problems = Validation.validateAnimation("broken", bad)
        assertTrue(problems.any { it.path.startsWith("stages[0].grid") })
        assertEquals(ConfigProblem.Severity.ERROR, problems.first().severity)
    }

    @Test
    fun namesTheGameDoesNotHaveAreWarnings() {
        val names = object : GameNames {
            override fun item(spec: String) = if (spec == "dimond") "there is no material '$spec'" else null
            override fun enchantment(name: String) = if (name == "sharpnes") "there is no enchantment '$name'" else null
            override fun sound(key: String) = "there is no sound '$key'"
        }
        val crate = CrateConfig(
            effects = OpenEffectsConfig(sounds = [SoundConfig("entity.nothing")]),
            rewards = mapOf(
                "typo" to RewardConfig(
                    rarity = "rarre",
                    displayItem = CrateItem("dimond", enchantments = mapOf("sharpnes" to 1)),
                    giveItem = GiveItemConfig(enabled = true),
                ),
            ),
        )

        val problems = Validation.validateCrate("test", crate, names = names)

        assertEquals(
            setOf("rewards.typo.display-item.material", "rewards.typo.display-item.enchantments.sharpnes", "rewards.typo.rarity", "effects.sounds[0].sound"),
            problems.map { it.path }.toSet(),
        )
        assertTrue(problems.none { it.severity == ConfigProblem.Severity.ERROR }, "a crate with a typo still loads")
    }

    @Test
    fun aSettingNothingReadsIsReported(@TempDir dir: Path) {
        CrateRegistry.writeDefaultsIfEmpty(dir)
        val file = dir.resolve("crates/starter.yml")
        Files.writeString(file, Files.readString(file) + "wieght: 3\n")

        val loaded = CrateRegistry.loadAll(dir)

        assertTrue("starter" in loaded.crates)
        assertTrue(loaded.problems.getValue("crates/starter").any { "wieght" in it.message })
        assertTrue(loaded.problems.keys == setOf("crates/starter"), "the shipped files have no unknown setting: ${loaded.problems}")
    }

    @Test
    fun aCrateIsSavedBackToItsOwnFileAndDeletingKeepsACopy(@TempDir dir: Path) {
        val crates = dir.resolve("crates")
        Files.createDirectories(crates)
        Files.writeString(crates.resolve("old.yaml"), "enabled: true\n")

        CrateRegistry.saveCrate(crates, "old", CrateConfig(enabled = false))

        assertTrue(Files.notExists(crates.resolve("old.yml")))
        assertTrue(CrateRegistry.deleteCrateFile(crates, "old"))
        assertTrue(Files.exists(crates.resolve("old.yaml.bak")))
        assertTrue(Files.notExists(crates.resolve("old.yaml")))
    }

    @Test
    fun badSettingsInTheMainConfigAreListed() {
        val config = MainConfig(crates = MainConfig.CratesSettings(confirmTimeout = "soon"))

        assertEquals(listOf("crates.confirm-timeout"), config.warnings().map { it.path })
        assertEquals(emptyList<ConfigProblem>(), MainConfig().warnings())
    }

    @Test
    fun defaultAnimationsSeedConciseYamlPreserveTweaksAndSupportReset(@TempDir tempDir: Path) {
        val customBase = MainConfig.BuiltInAnimationsConfig(
            csgo = CsgoConfig(indicatorMaterial = "diamond", closeDelayTicks = 60),
        )
        CrateRegistry.writeDefaultsIfEmpty(tempDir, customBase)

        val catalog = CrateRegistry.loadAll(tempDir)
        assertTrue(catalog.problems.isEmpty(), "Expected clean default catalog, got ${catalog.problems}")
        for (id in CrateRegistry.DEFAULT_ANIMATION_NAMES) {
            assertTrue(id in catalog.animations, "Missing seeded animation '$id'")
        }
        assertEquals(AnimationType.CSGO, catalog.animations["csgo"]?.type)
        assertEquals("diamond", catalog.animations["csgo"]?.csgo?.indicatorMaterial)
        assertEquals(60, catalog.animations["csgo"]?.csgo?.closeDelayTicks)
        assertEquals(AnimationType.STAGES, catalog.animations["starburst"]?.type)

        // Concise YAML: built-in engine files do not emit stages/symbols clutter, and STAGES files omit null engine blocks.
        val csgoYaml = Files.readString(tempDir.resolve("animations/csgo.yml"))
        assertTrue("type: CSGO" in csgoYaml)
        assertTrue("indicator-material: \"diamond\"" in csgoYaml)
        assertTrue("stages:" !in csgoYaml)
        val starburstYaml = Files.readString(tempDir.resolve("animations/starburst.yml"))
        assertTrue("csgo: null" !in starburstYaml)

        // Re-running without replace never overwrites admin edits.
        val edited = catalog.animations.getValue("csgo").copy(
            inventoryTitle = "&bVIP Spin",
            csgo = CsgoConfig(indicatorMaterial = "nether_star"),
        )
        CrateRegistry.saveAnimation(tempDir.resolve("animations"), "csgo", edited)
        val skipped = CrateRegistry.writeDefaultAnimations(tempDir.resolve("animations"), replace = false)
        assertEquals(emptyList<String>(), skipped)
        assertEquals("nether_star", CrateRegistry.loadAll(tempDir).animations["csgo"]?.csgo?.indicatorMaterial)
        assertEquals("&bVIP Spin", CrateRegistry.loadAll(tempDir).animations["csgo"]?.inventoryTitle)

        // Explicit reset restores stock defaults and keeps a .yml.bak backup.
        val reset = CrateRegistry.writeDefaultAnimations(tempDir.resolve("animations"), only = "csgo", replace = true)
        assertEquals(["csgo"], reset)
        assertTrue(Files.exists(tempDir.resolve("animations/csgo.yml.bak")))
        assertEquals("redstone_torch", CrateRegistry.loadAll(tempDir).animations["csgo"]?.csgo?.indicatorMaterial)
    }

    @Test
    fun builtInAnimationValidationChecksEngineBounds() {
        val valid = AnimationConfig(type = AnimationType.CSGO, csgo = CsgoConfig())
        assertEquals(emptyList<ConfigProblem>(), Validation.validateAnimation("vip-csgo", valid))

        val invalidCsgo = AnimationConfig(type = AnimationType.CSGO, csgo = CsgoConfig(tileUpdateTicks = 0, finalTickLength = 1))
        val csgoProblems = Validation.validateAnimation("bad-csgo", invalidCsgo).map { it.path }
        assertTrue("csgo.tile-update-ticks" in csgoProblems)
        assertTrue("csgo.final-tick-length" in csgoProblems)

        val invalidDiscover = AnimationConfig(type = AnimationType.DISCOVER, discover = DiscoverConfig(rows = 9, minRewards = 5, maxRewards = 2))
        val discProblems = Validation.validateAnimation("bad-disc", invalidDiscover).map { it.path }
        assertTrue("discover.rows" in discProblems)
        assertTrue("discover.max-rewards" in discProblems)
    }
}
