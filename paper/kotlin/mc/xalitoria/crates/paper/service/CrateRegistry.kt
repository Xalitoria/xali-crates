package mc.xalitoria.crates.paper.service

import com.charleskorn.kaml.UnknownPropertyException
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import mc.xalitoria.crates.paper.data.config.MainConfig
import mc.xalitoria.crates.paper.data.model.AmbientEffectsConfig
import mc.xalitoria.crates.paper.data.model.AnimationConfig
import mc.xalitoria.crates.paper.data.model.AnimationItem
import mc.xalitoria.crates.paper.data.model.AnimationSounds
import mc.xalitoria.crates.paper.data.model.AnimationStage
import mc.xalitoria.crates.paper.data.model.AnimationType
import mc.xalitoria.crates.paper.data.model.ChooseConfig
import mc.xalitoria.crates.paper.data.model.ConfigProblem
import mc.xalitoria.crates.paper.data.model.CrateActionConfig
import mc.xalitoria.crates.paper.data.model.CrateActionType
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.CsgoConfig
import mc.xalitoria.crates.paper.data.model.DiscoverConfig
import mc.xalitoria.crates.paper.data.model.EncloseConfig
import mc.xalitoria.crates.paper.data.model.FireworkConfig
import mc.xalitoria.crates.paper.data.model.GameNames
import mc.xalitoria.crates.paper.data.model.GiveItemConfig
import mc.xalitoria.crates.paper.data.model.HologramConfig
import mc.xalitoria.crates.paper.data.model.KeyConfig
import mc.xalitoria.crates.paper.data.model.KnownExtensions
import mc.xalitoria.crates.paper.data.model.MatchConfig
import mc.xalitoria.crates.paper.data.model.MenuAnimConfig
import mc.xalitoria.crates.paper.data.model.MultiCrateConfig
import mc.xalitoria.crates.paper.data.model.ObtainMethod
import mc.xalitoria.crates.paper.data.model.OpenChestConfig
import mc.xalitoria.crates.paper.data.model.OpenEffectsConfig
import mc.xalitoria.crates.paper.data.model.OpeningConfig
import mc.xalitoria.crates.paper.data.model.ParticleAnimation
import mc.xalitoria.crates.paper.data.model.ParticleConfig
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.data.model.RouletteConfig
import mc.xalitoria.crates.paper.data.model.SlotMachineConfig
import mc.xalitoria.crates.paper.data.model.SoundConfig
import mc.xalitoria.crates.paper.data.model.TierConfig
import mc.xalitoria.crates.paper.data.model.Validation
import kotlinx.serialization.KSerializer
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.nameWithoutExtension
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** Result of loading all crates and custom animations from disk. */
data class LoadedCatalog(
    val crates: Map<String, CrateConfig>,
    val animations: Map<String, AnimationConfig>,
    val problems: Map<String, List<ConfigProblem>>,
)

/**
 * Reads, validates, and atomically writes `crates/<id>.yml` and `animations/<id>.yml` using kaml.
 */
object CrateRegistry {
    val yaml = Yaml(
        configuration = YamlConfiguration(
            strictMode = false,
            encodeDefaults = true,
            breakScalarsAt = 120,
        ),
    )

    private val strictYaml = Yaml(configuration = YamlConfiguration(strictMode = true))

    /**
     * A warning for a setting in [text] that nothing reads, which the lenient [yaml] passes over: usually a typo whose
     * setting is silently at its default. Only the first one is found.
     */
    fun <T> unknownSetting(serializer: KSerializer<T>, text: String): ConfigProblem? {
        val failure = runCatching { strictYaml.decodeFromString(serializer, text) }.exceptionOrNull()
        val unknown = failure as? UnknownPropertyException ?: return null
        return ConfigProblem(
            unknown.path.toHumanReadableString(),
            "unknown setting '${unknown.propertyName}' on line ${unknown.line} is ignored",
            ConfigProblem.Severity.WARNING,
        )
    }

    /** All shipped default animation ids written into `animations/` when missing. */
    val DEFAULT_ANIMATION_NAMES: List<String> = [
        "open-chest",
        "roulette",
        "csgo",
        "slot-machine",
        "match",
        "choose",
        "menu",
        "enclose",
        "discover",
        "discover-eula",
        "starburst",
    ]

    private val NULL_ENGINE_SECTION_LINE = Regex("""^(extension|open-chest|roulette|csgo|slot-machine|match|choose|menu|enclose|discover): null$""")

    /** Builds the shipped default animation configs, seeding built-in engines from [base]. */
    fun defaultAnimations(base: MainConfig.BuiltInAnimationsConfig = MainConfig.BuiltInAnimationsConfig()): Map<String, AnimationConfig> = linkedMapOf(
        "open-chest"    to AnimationConfig(type = AnimationType.OPEN_CHEST, openChest = base.openChest),
        "roulette"      to AnimationConfig(type = AnimationType.ROULETTE, roulette = base.roulette),
        "csgo"          to AnimationConfig(type = AnimationType.CSGO, csgo = base.csgo),
        "slot-machine"  to AnimationConfig(type = AnimationType.SLOT_MACHINE, slotMachine = base.slotMachine),
        "match"         to AnimationConfig(type = AnimationType.MATCH, match = base.match),
        "choose"        to AnimationConfig(type = AnimationType.CHOOSE, choose = base.choose),
        "menu"          to AnimationConfig(type = AnimationType.MENU, menu = base.menu),
        "enclose"       to AnimationConfig(type = AnimationType.ENCLOSE, enclose = base.enclose),
        "discover"      to AnimationConfig(type = AnimationType.DISCOVER, discover = base.discover),
        "discover-eula" to AnimationConfig(type = AnimationType.DISCOVER_EULA, discover = base.discover),
        "starburst"     to starterAnimation(),
    )

    fun writeDefaultsIfEmpty(dataDir: Path, animDefaults: MainConfig.BuiltInAnimationsConfig = MainConfig.BuiltInAnimationsConfig()) {
        val cratesDir = dataDir.resolve("crates")
        val animsDir = dataDir.resolve("animations")
        if (!cratesDir.exists()) {
            cratesDir.createDirectories()
            saveCrate(cratesDir, "starter", starterCrate())
            saveCrate(cratesDir, "all-crates", starterMultiCrate())
        }
        if (animDefaults.writeDefaults) {
            writeDefaultAnimations(animsDir, animDefaults, replace = false)
        } else if (!animsDir.exists()) {
            animsDir.createDirectories()
            saveAnimation(animsDir, "starburst", starterAnimation())
        }
    }

    /**
     * Writes editable default animation files into [animsDir].
     *
     * When [replace] is `false`, existing files (`.yml` or `.yaml`) are never overwritten.
     * When [replace] is `true` (`/xalicrates animations reset [id]`), existing files whose content differs are replaced
     * atomically with the previous copy preserved as `<id>.yml.bak`. Returns the animation ids written.
     */
    fun writeDefaultAnimations(
        animsDir: Path,
        base: MainConfig.BuiltInAnimationsConfig = MainConfig.BuiltInAnimationsConfig(),
        only: String? = null,
        replace: Boolean = false,
    ): List<String> {
        animsDir.createDirectories()
        val catalog = defaultAnimations(base)
        val targets = if (only != null) {
            val clean = only.lowercase()
            val cfg = catalog[clean] ?: return []
            mapOf(clean to cfg)
        } else {
            catalog
        }
        val written = mutableListOf<String>()
        for ([id, anim] in targets) {
            val existing = crateFile(animsDir, id)
            if (existing != null && !replace) continue
            val header = "# Default animation '$id' (edit freely; run '/xalicrates animations reset $id' to restore defaults)."
            val text = encodeAnimation(anim, headerComment = header)
            if (existing != null && runCatching { existing.readText() }.getOrNull() == text) continue
            atomicWrite(existing ?: animsDir.resolve("$id.yml"), text)
            written.add(id)
        }
        return written
    }

    /**
     * Encodes [anim] cleanly as YAML: stage-grid animations omit null built-in engine blocks, and built-in engine
     * animations (`type != STAGES`) emit only `type`, `inventory-title`, and their matching engine settings block so
     * files in `animations/` stay concise and readable.
     */
    fun encodeAnimation(anim: AnimationConfig, headerComment: String? = null): String {
        val prefix = if (headerComment.isNullOrBlank()) "" else "$headerComment\n"
        if (anim.type == AnimationType.STAGES) {
            val raw = yaml.encodeToString(AnimationConfig.serializer(), anim)
            val cleaned = raw.lineSequence()
                .filterNot { NULL_ENGINE_SECTION_LINE.matches(it) || it == "settings: {}" }
                .joinToString("\n")
            return "$prefix$cleaned\n"
        }
        val sb = StringBuilder(prefix)
        sb.append("type: ").append(anim.type.name).append('\n')
        sb.append("inventory-title: ").append(if (anim.inventoryTitle != null) "\"${yamlQuote(anim.inventoryTitle)}\"" else "null").append('\n')
        if (anim.type == AnimationType.EXTENSION) {
            sb.append("extension: \"").append(yamlQuote(anim.extension.orEmpty())).append("\"\n")
            if (anim.settings.isEmpty()) {
                sb.append("settings: {}\n")
            } else {
                sb.append("settings:\n")
                for ([k, v] in anim.settings) {
                    val keyOut = if (SAFE_UNQUOTED_KEY.matches(k) && k.lowercase() !in RESERVED_YAML_WORDS) k else "\"${yamlQuote(k)}\""
                    sb.append("  ").append(keyOut).append(": \"").append(yamlQuote(v)).append("\"\n")
                }
            }
            return sb.toString()
        }
        val section: Pair<String, String> = when (anim.type) {
            AnimationType.STAGES, AnimationType.EXTENSION -> "" to ""
            AnimationType.OPEN_CHEST -> "open-chest" to yaml.encodeToString(OpenChestConfig.serializer(), anim.openChest ?: OpenChestConfig())
            AnimationType.ROULETTE -> "roulette" to yaml.encodeToString(RouletteConfig.serializer(), anim.roulette ?: RouletteConfig())
            AnimationType.CSGO -> "csgo" to yaml.encodeToString(CsgoConfig.serializer(), anim.csgo ?: CsgoConfig())
            AnimationType.SLOT_MACHINE -> "slot-machine" to yaml.encodeToString(SlotMachineConfig.serializer(), anim.slotMachine ?: SlotMachineConfig())
            AnimationType.MATCH -> "match" to yaml.encodeToString(MatchConfig.serializer(), anim.match ?: MatchConfig())
            AnimationType.CHOOSE -> "choose" to yaml.encodeToString(ChooseConfig.serializer(), anim.choose ?: ChooseConfig())
            AnimationType.MENU -> "menu" to yaml.encodeToString(MenuAnimConfig.serializer(), anim.menu ?: MenuAnimConfig())
            AnimationType.ENCLOSE -> "enclose" to yaml.encodeToString(EncloseConfig.serializer(), anim.enclose ?: EncloseConfig())
            AnimationType.DISCOVER, AnimationType.DISCOVER_EULA -> "discover" to yaml.encodeToString(DiscoverConfig.serializer(), anim.discover ?: DiscoverConfig())
        }
        if (section.first.isNotEmpty()) {
            sb.append(section.first).append(":\n")
            for (line in section.second.lineSequence()) if (line.isNotEmpty()) sb.append("  ").append(line).append('\n')
        }
        return sb.toString()
    }

    fun loadAll(
        dataDir: Path,
        names: GameNames = GameNames.Unchecked,
        extensions: KnownExtensions = KnownExtensions.Unchecked,
    ): LoadedCatalog {
        val cratesDir = dataDir.resolve("crates").also { it.createDirectories() }
        val animsDir = dataDir.resolve("animations").also { it.createDirectories() }

        val animations = linkedMapOf<String, AnimationConfig>()
        val problems = linkedMapOf<String, MutableList<ConfigProblem>>()

        listYamlFiles(animsDir).forEach { file ->
            val id = file.nameWithoutExtension.lowercase()
            try {
                val text = file.readText()
                val anim = yaml.decodeFromString(AnimationConfig.serializer(), text)
                val issues = Validation.validateAnimation(id, anim, names, extensions) + listOfNotNull(unknownSetting(AnimationConfig.serializer(), text))
                if (issues.isNotEmpty()) problems.getOrPut("animations/$id") { mutableListOf() }.addAll(issues)
                if (issues.none { it.severity == ConfigProblem.Severity.ERROR }) {
                    animations[id] = anim
                }
            } catch (e: Exception) {
                problems.getOrPut("animations/$id") { mutableListOf() }
                    .add(ConfigProblem("file", e.message ?: e::class.simpleName.orEmpty()))
            }
        }

        val rawCrates = linkedMapOf<String, CrateConfig>()
        listYamlFiles(cratesDir).forEach { file ->
            val id = file.nameWithoutExtension.lowercase()
            try {
                if (id in rawCrates) {
                    problems.getOrPut("crates/$id") { mutableListOf() }
                        .add(ConfigProblem("file", "there is more than one file for this crate; ${file.fileName} is used", ConfigProblem.Severity.WARNING))
                }
                val text = file.readText()
                rawCrates[id] = yaml.decodeFromString(CrateConfig.serializer(), text)
                unknownSetting(CrateConfig.serializer(), text)?.let { problems.getOrPut("crates/$id") { mutableListOf() }.add(it) }
            } catch (e: Exception) {
                problems.getOrPut("crates/$id") { mutableListOf() }
                    .add(ConfigProblem("file", e.message ?: e::class.simpleName.orEmpty()))
            }
        }

        val crates = linkedMapOf<String, CrateConfig>()
        val allIds = rawCrates.keys
        for ([id, crate] in rawCrates) {
            val issues = Validation.validateCrate(id, crate, animations.keys, allIds, names, extensions)
            if (issues.isNotEmpty()) problems.getOrPut("crates/$id") { mutableListOf() }.addAll(issues)
            if (issues.none { it.severity == ConfigProblem.Severity.ERROR }) {
                crates[id] = crate
            }
        }

        return LoadedCatalog(crates, animations, problems)
    }

    fun saveCrate(cratesDir: Path, id: String, crate: CrateConfig) {
        val cleanId = id.lowercase()
        require(Validation.ID_PATTERN.matches(cleanId)) { "Invalid crate id '$id'" }
        cratesDir.createDirectories()
        val target = crateFile(cratesDir, cleanId) ?: cratesDir.resolve("$cleanId.yml")
        atomicWrite(target, yaml.encodeToString(CrateConfig.serializer(), crate) + "\n")
    }

    fun saveAnimation(animsDir: Path, id: String, anim: AnimationConfig) {
        val cleanId = id.lowercase()
        require(Validation.ID_PATTERN.matches(cleanId)) { "Invalid animation id '$id'" }
        animsDir.createDirectories()
        val target = crateFile(animsDir, cleanId) ?: animsDir.resolve("$cleanId.yml")
        atomicWrite(target, encodeAnimation(anim))
    }

    /** The file [id] is read from, or null when there is none. With both endings there, `.yml` is the one that counts. */
    fun crateFile(cratesDir: Path, id: String): Path? {
        val clean = id.lowercase()
        if (!Validation.ID_PATTERN.matches(clean)) return null
        return ["yml", "yaml"].map { cratesDir.resolve("$clean.$it") }.firstOrNull { it.exists() }
    }

    /** Removes the files of crate [id], keeping each beside itself as `.bak`. */
    fun deleteCrateFile(cratesDir: Path, id: String): Boolean {
        var deleted = false
        while (true) {
            val file = crateFile(cratesDir, id) ?: return deleted
            Files.move(file, file.resolveSibling("${file.fileName}.bak"), StandardCopyOption.REPLACE_EXISTING)
            deleted = true
        }
    }

    fun deleteAnimationFile(animsDir: Path, id: String): Boolean {
        val clean = id.lowercase()
        if (!Validation.ID_PATTERN.matches(clean)) return false
        var deleted = false
        for (ext in ["yml", "yaml"]) {
            val file = animsDir.resolve("$clean.$ext")
            if (file.exists()) {
                Files.move(file, file.resolveSibling("${file.fileName}.bak"), StandardCopyOption.REPLACE_EXISTING)
                deleted = true
            }
        }
        return deleted
    }

    private val writeLock = Any()

    private fun atomicWrite(target: Path, content: String) = synchronized(writeLock) {
        if (target.exists()) Files.copy(target, target.resolveSibling("${target.fileName}.bak"), StandardCopyOption.REPLACE_EXISTING)
        val tmp = Files.createTempFile(target.parent, ".${target.fileName}.", ".tmp")
        try {
            tmp.writeText(content)
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(tmp)
        }
    }

    private fun listYamlFiles(dir: Path): List<Path> =
        Files.list(dir).use { stream ->
            stream.filter { it.isRegularFile() && it.extension.lowercase() in setOf("yml", "yaml") }
                .sorted()
                .toList()
        }

    fun starterCrate(): CrateConfig = CrateConfig(
        enabled = true,
        displayName = "&dStarter Crate",
        obtain = ObtainMethod.STATIC,
        crateItem = CrateItem(
            material = "chest",
            name = "&d&lStarter Crate",
            lore = ["&7Right-click to open", "&7Left-click to preview rewards"],
            glow = true,
        ),
        key = KeyConfig(
            required = true,
            item = CrateItem(
                material = "tripwire_hook",
                name = "&d&lStarter Crate Key",
                lore = ["&7Use on a &dStarter Crate&7."],
                glow = true,
            ),
        ),
        opening = OpeningConfig(animation = "csgo", inventoryTitle = "&8&l> &dStarter Crate"),
        hologram = HologramConfig(
            enabled = true,
            lines = ["&d&lStarter Crate", "&7Right-click with a key to open", "&7Left-click to preview"],
            rewardLine = "&a+ &f%reward% &a+",
        ),
        ambient = AmbientEffectsConfig(
            particles = [
                ParticleConfig(type = "enchant", animation = ParticleAnimation.SPIRAL, amount = 2, rangeX = 0.8, rangeY = 1.2, rangeZ = 0.8),
            ],
        ),
        effects = OpenEffectsConfig(
            actions = [
                CrateActionConfig(CrateActionType.MESSAGE, "&dCrates &7> &fYou won %reward%&f!"),
                CrateActionConfig(CrateActionType.ACTIONBAR, "&aWon: &f%reward%"),
            ],
            sounds = [SoundConfig("entity.player.levelup", 1.0f, 1.2f)],
            particles = [ParticleConfig(type = "happy_villager", amount = 15, rangeX = 1.0, rangeY = 1.0, rangeZ = 1.0, speed = 0.2)],
        ),
        tiers = mapOf(
            "rare" to TierConfig(
                displayName = "&bRare",
                overrideDefaults = true,
                actions = [
                    CrateActionConfig(CrateActionType.MESSAGE, "&dCrates &7> &bYou won a Rare reward: %reward%&b!"),
                    CrateActionConfig(CrateActionType.BROADCAST, "&dCrates &7> &f%player% &7won a &bRare &7reward: %reward%&7!"),
                ],
                sounds = [SoundConfig("ui.toast.challenge_complete", 1.0f, 1.0f)],
                fireworks = [FireworkConfig(colors = ["AQUA", "WHITE"], shape = "STAR", trail = true)],
            ),
        ),
        rewards = linkedMapOf(
            "diamonds" to RewardConfig(
                weight = 30.0,
                rarity = "default",
                displayItem = CrateItem(
                    material = "diamond",
                    amount = 3,
                    name = "&b3x Diamonds",
                    lore = ["&7Chance: &f{chance}%"],
                    glow = true,
                ),
                giveItem = GiveItemConfig(enabled = true, keepName = false, keepLore = false),
            ),
            "golden_apples" to RewardConfig(
                weight = 45.0,
                rarity = "default",
                displayItem = CrateItem(
                    material = "golden_apple",
                    amount = 4,
                    name = "&e4x Golden Apples",
                    lore = ["&7Chance: &f{chance}%"],
                ),
                giveItem = GiveItemConfig(enabled = true, keepName = false, keepLore = false),
            ),
            "hero_blade" to RewardConfig(
                weight = 10.0,
                rarity = "rare",
                displayItem = CrateItem(
                    material = "diamond_sword",
                    name = "&b&lHero Blade",
                    lore = ["&7A rare crate blade", "&7Chance: &b{chance}%"],
                    enchantments = mapOf("sharpness" to 5, "unbreaking" to 3),
                ),
                giveItem = GiveItemConfig(enabled = true, keepName = true, keepLore = true),
            ),
        ),
    )

    fun starterMultiCrate(): CrateConfig = CrateConfig(
        enabled = true,
        displayName = "&5&lAll Crates",
        obtain = ObtainMethod.STATIC,
        crateItem = CrateItem(
            material = "ender_chest",
            name = "&5&lAll Crates",
            lore = ["&7Open to browse all crates"],
            glow = true,
        ),
        hologram = HologramConfig(
            enabled = true,
            lines = ["&5&lCrate Hub", "&7Click to browse crates"],
        ),
        multiCrate = MultiCrateConfig(enabled = true, crates = ["starter"]),
    )

    fun starterAnimation(): AnimationConfig = AnimationConfig(
        inventorySize = 27,
        defaultFrameTicks = 4,
        autoCloseTicks = 40,
        fillers = mapOf(
            "F" to AnimationItem(material = "gray_stained_glass_pane", name = " "),
            "P" to AnimationItem(material = "magenta_stained_glass_pane", name = " ", glow = true),
        ),
        stages = [
            AnimationStage(
                grid = [
                    "F,F,F,P,P,P,F,F,F",
                    "F,F,RF,RF,R,RF,RF,F,F",
                    "F,F,F,P,P,P,F,F,F",
                ],
                stayTicks = 3,
            ),
            AnimationStage(repeatStage = 1, repeatTimes = 12, stayTicks = 3),
            AnimationStage(
                grid = [
                    "P,P,P,P,P,P,P,P,P",
                    "P,A,A,A,R1,A,A,A,P",
                    "P,P,P,P,P,P,P,P,P",
                ],
                rewardSlots = ["2,5"],
                sound = SoundConfig("entity.player.levelup", 0.8f, 1.2f),
            ),
        ],
        sounds = AnimationSounds(
            stage = SoundConfig("ui.button.click", 0.5f, 1.2f),
            end = SoundConfig("entity.player.levelup", 1.0f, 1.0f),
        ),
    )

    private val SAFE_UNQUOTED_KEY = Regex("^[A-Za-z_][A-Za-z0-9_-]*$")
    private val RESERVED_YAML_WORDS = setOf("true", "false", "null", "yes", "no", "on", "off", "y", "n")

    private fun yamlQuote(text: String): String = buildString(text.length + 8) {
        for (ch in text) {
            when {
                ch == '\\' -> append("\\\\")
                ch == '"' -> append("\\\"")
                ch == '\n' -> append("\\n")
                ch == '\r' -> append("\\r")
                ch == '\t' -> append("\\t")
                ch.isISOControl() -> append("\\u%04x".format(ch.code))
                else -> append(ch)
            }
        }
    }
}
