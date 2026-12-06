package mc.xalitoria.crates.paper.migrate

import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRepository
import mc.xalitoria.crates.paper.data.model.AmbientEffectsConfig
import mc.xalitoria.crates.paper.data.model.CooldownConfig
import mc.xalitoria.crates.paper.data.model.CostConfig
import mc.xalitoria.crates.paper.data.model.CrateActionConfig
import mc.xalitoria.crates.paper.data.model.CrateActionType
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.GiveItemConfig
import mc.xalitoria.crates.paper.data.model.HologramConfig
import mc.xalitoria.crates.paper.data.model.KeyConfig
import mc.xalitoria.crates.paper.data.model.OpeningConfig
import mc.xalitoria.crates.paper.data.model.ParticleAnimation
import mc.xalitoria.crates.paper.data.model.ParticleConfig
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.data.model.TierConfig
import mc.xalitoria.crates.paper.service.CrateRegistry
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.nameWithoutExtension

/**
 * Pure, unit-testable migrator converting an ExcellentCrates data directory (`plugins/ExcellentCrates`) into
 * XaliCrates crate configs (including shared `key.accepted-keys` and rarity tiers) and placed crate locations.
 */
object ExcellentCratesMigrator {
    /** Parsed ExcellentCrates key definition from `keys/<id>.yml`. */
    data class ParsedKey(val id: String, val name: String, val item: CrateItem, val virtual: Boolean)

    suspend fun migrate(
        sourceDir: Path,
        targetDataDir: Path,
        dryRun: Boolean = false,
        overwrite: Boolean = false,
        skipData: Boolean = false,
    ): MigrationReport {
        val warnings = mutableListOf<String>()
        var cratesCount = 0
        var placedCount = 0

        val cratesOutDir = targetDataDir.resolve("crates")

        // 1. Load keys/*.yml
        val keysMap = linkedMapOf<String, ParsedKey>()
        val keysDir = sourceDir.resolve("keys")
        if (keysDir.exists() && keysDir.isDirectory()) {
            Files.list(keysDir).use { stream ->
                stream.filter { it.isRegularFile() && it.extension.lowercase() in setOf("yml", "yaml") }.forEach { file ->
                    val keyId = sanitizeId(file.nameWithoutExtension)
                    runCatching {
                        val yml = YamlConfiguration.loadConfiguration(file.toFile())
                        keysMap[keyId] = parseKey(keyId, yml)
                    }.onFailure { warnings.add("Failed to parse ExcellentCrates key ${file.fileName}: ${it.message}") }
                }
            }
        }

        // 2. Load rarities from config.yml or rarities.yml
        val rarities = loadRarities(sourceDir)

        // 3. Migrate crates/*.yml
        val cratesDir = sourceDir.resolve("crates")
        val placedToSave = mutableListOf<MigratedPlacedCrate>()
        val referencedSharedKeys = linkedSetOf<String>()
        val migratedCrateIds = hashSetOf<String>()

        if (cratesDir.exists() && cratesDir.isDirectory()) {
            Files.list(cratesDir).use { stream ->
                stream.filter { it.isRegularFile() && it.extension.lowercase() in setOf("yml", "yaml") }.forEach { file ->
                    val id = sanitizeId(file.nameWithoutExtension)
                    try {
                        val yml = YamlConfiguration.loadConfiguration(file.toFile())
                        val [crate, locations] = parseCrate(id, yml, keysMap, rarities, warnings)
                        migratedCrateIds.add(id)
                        referencedSharedKeys.addAll(crate.key.acceptedKeys)
                        placedToSave.addAll(locations)
                        val outFile = cratesOutDir.resolve("$id.yml")
                        if (!outFile.exists() || overwrite) {
                            if (!dryRun) CrateRegistry.saveCrate(cratesOutDir, id, crate)
                            cratesCount++
                        } else {
                            warnings.add("Skipped existing crate '$id' (use --overwrite to replace)")
                        }
                    } catch (e: Exception) {
                        warnings.add("Failed to migrate ExcellentCrates crate ${file.fileName}: ${e.message}")
                    }
                }
            }
        } else {
            warnings.add("No crates/ directory found under ${sourceDir.toAbsolutePath()}")
        }

        // Create key-holder crate stubs for shared keys that did not correspond to their own crate file so accepted-keys resolves cleanly.
        for (sharedId in referencedSharedKeys) {
            if (sharedId in migratedCrateIds) continue
            val parsedKey = keysMap[sharedId] ?: continue
            val holder = CrateConfig(
                enabled = false,
                displayName = parsedKey.name,
                key = KeyConfig(required = true, item = parsedKey.item),
            )
            val outFile = cratesOutDir.resolve("$sharedId.yml")
            if (!outFile.exists() || overwrite) {
                if (!dryRun) CrateRegistry.saveCrate(cratesOutDir, sharedId, holder)
                cratesCount++
            }
        }

        if (!skipData) {
            val now = System.currentTimeMillis()
            for (rec in placedToSave) {
                if (!dryRun) {
                    PlacedCrateRepository.put(rec.world, rec.x, rec.y, rec.z, rec.crateId, now, 0L)
                }
                placedCount++
            }
        }

        return MigrationReport(
            dryRun = dryRun,
            cratesMigrated = cratesCount,
            animationsMigrated = 0,
            menusGenerated = 0,
            placedCratesMigrated = placedCount,
            playersMigrated = 0,
            warnings = warnings,
        )
    }

    internal fun parseKey(id: String, yml: YamlConfiguration): ParsedKey {
        val name = yml.getString("Name") ?: id
        val virtual = yml.getBoolean("Virtual", false)
        val itemSec = yml.getConfigurationSection("Item") ?: yml.getConfigurationSection("ItemStack")
        val item = if (itemSec != null) parseItem(itemSec, fallbackMaterial = "tripwire_hook", fallbackName = name)
        else CrateItem(material = "tripwire_hook", name = name, glow = true)
        return ParsedKey(id = id, name = name, item = item, virtual = virtual)
    }

    /** Parses one ExcellentCrates crate YAML file into a [CrateConfig] and its parsed placed locations. */
    fun parseCrate(
        id: String,
        yml: YamlConfiguration,
        keysMap: Map<String, ParsedKey> = emptyMap(),
        rarities: Map<String, String> = emptyMap(),
        warnings: MutableList<String> = mutableListOf(),
    ): Pair<CrateConfig, List<MigratedPlacedCrate>> {
        val displayName = yml.getString("Name") ?: id
        val permission = if (yml.getBoolean("Permission_Required", false)) "xalicrates.open.$id" else null

        val itemSec = yml.getConfigurationSection("Item") ?: yml.getConfigurationSection("ItemStack")
        val crateItem = if (itemSec != null) parseItem(itemSec, fallbackMaterial = "chest", fallbackName = displayName)
        else CrateItem(material = "chest", name = displayName, glow = true)

        val keyRequired = yml.getBoolean("Key.Required", yml.getBoolean("Key_Required", true))
        val rawKeyIds = yml.getStringList("Key.Ids").ifEmpty { yml.getStringList("Key_Ids") }.map(::sanitizeId)
        val primaryKey = rawKeyIds.firstOrNull()?.let { keysMap[it] } ?: keysMap[id]
        val extraKeys = rawKeyIds.filter { it != id }.let { others ->
            // If the crate uses a differently-named key id (e.g. `master`), include it in accepted-keys.
            if (primaryKey != null && rawKeyIds.size == 1 && rawKeyIds.first() == id) emptyList() else others
        }
        val keyItem = primaryKey?.item ?: CrateItem(material = "tripwire_hook", name = "&e$displayName Key", glow = true)

        // Economy cost
        var costAmount = 0.0
        var costCurrency = ""
        val costSec = yml.getConfigurationSection("Open_Cost") ?: yml.getConfigurationSection("Cost")
        if (costSec != null) {
            for (k in costSec.getKeys(false)) {
                val amt = costSec.getDouble(k, 0.0)
                if (amt.isFinite() && amt > 0.0) {
                    costAmount = amt
                    if (!k.equals("vault", ignoreCase = true) && !k.equals("amount", ignoreCase = true)) {
                        costCurrency = k
                    }
                    break
                }
            }
        }

        val cooldownSec = yml.getInt("Open_Cooldown", 0).coerceAtLeast(0)
        val rawAnim = yml.getString("Animation.ID")
            ?: yml.getString("Opening.Config")
            ?: yml.getString("Animation_Config")
            ?: "csgo"
        val animId = mapAnimation(rawAnim)

        val holoSec = yml.getConfigurationSection("Block.Hologram") ?: yml.getConfigurationSection("Hologram")
        val hologram = if (holoSec != null) {
            HologramConfig(
                enabled = holoSec.getBoolean("Enabled", true),
                lines = holoSec.getStringList("Text").ifEmpty { [displayName] },
                offset = holoSec.getDouble("Y_Offset", 0.0),
            )
        } else {
            HologramConfig(enabled = true, lines = [displayName])
        }

        val effectSec = yml.getConfigurationSection("Block.Effect")
        val ambientParticles = if (effectSec != null) {
            val model = effectSec.getString("Model", "NONE").orEmpty()
            val pType = effectSec.getString("Particle.Name", "flame").orEmpty().lowercase()
            if (model.equals("NONE", ignoreCase = true)) emptyList()
            else listOf(ParticleConfig(type = pType, animation = mapParticleModel(model)))
        } else {
            emptyList()
        }

        val rewards = linkedMapOf<String, RewardConfig>()
        val usedRarities = linkedSetOf<String>()
        var anyBroadcast = false
        val rewardsRoot = yml.getConfigurationSection("Rewards.List") ?: yml.getConfigurationSection("Rewards")
        if (rewardsRoot != null) {
            for (rawKey in rewardsRoot.getKeys(false)) {
                val rSec = rewardsRoot.getConfigurationSection(rawKey) ?: continue
                val rewardId = sanitizeId(rawKey)
                val rarity = rSec.getString("Rarity", "default")?.lowercase()?.ifBlank { "default" } ?: "default"
                if (rarity != "default") usedRarities.add(rarity)
                val broadcast = rSec.getBoolean("Broadcast", false)
                if (broadcast) anyBroadcast = true
                val rawWeight = when {
                    rSec.contains("Weight") -> rSec.getDouble("Weight", 10.0)
                    rSec.contains("Chance") -> rSec.getDouble("Chance", 10.0)
                    else -> 10.0
                }
                val weight = rawWeight.takeIf { it.isFinite() && it >= 0.0 } ?: 10.0

                val rewardName = rSec.getString("Name") ?: rewardId
                val previewSec = rSec.getConfigurationSection("Preview")
                val displayItem = if (previewSec != null) {
                    parseItem(previewSec, fallbackMaterial = "diamond", fallbackName = rewardName)
                } else {
                    CrateItem(material = "diamond", name = rewardName)
                }

                val commands = rSec.getStringList("Commands").map(::normalizeCommand)
                val items = mutableListOf<CrateItem>()
                rSec.getConfigurationSection("Items")?.let { itemsSec ->
                    for (itemKey in itemsSec.getKeys(false)) {
                        val one = itemsSec.getConfigurationSection(itemKey) ?: continue
                        items.add(parseItem(one, fallbackMaterial = "stone", fallbackName = null))
                    }
                }

                val maxPlayerWins = rSec.getInt("Limits.Player.Amount", rSec.getInt("Win_Limits.Player.Amount", 0)).coerceAtLeast(0)
                val maxGlobalWins = rSec.getInt(
                    "Limits.Global.Amount",
                    rSec.getInt("Limits.Server.Amount", rSec.getInt("Win_Limits.Global.Amount", 0)),
                ).coerceAtLeast(0)

                rewards[rewardId] = RewardConfig(
                    weight = weight,
                    rarity = rarity,
                    displayItem = displayItem,
                    giveItem = GiveItemConfig(enabled = items.isEmpty() && commands.isEmpty()),
                    items = items,
                    commands = commands,
                    maxWins = maxPlayerWins,
                    globalMaxWins = maxGlobalWins,
                )
            }
        }

        val tiers = linkedMapOf<String, TierConfig>()
        for (r in usedRarities) {
            tiers[r] = TierConfig(
                displayName = rarities[r] ?: r,
                overrideDefaults = false,
                actions = if (anyBroadcast) {
                    [CrateActionConfig(CrateActionType.BROADCAST, "&d%player% &7won &f%reward% &7from &d%crate%&7!")]
                } else {
                    []
                },
            )
        }

        val placed = parseBlockLocations(id, yml.getStringList("Block.Locations"), warnings)

        val config = CrateConfig(
            enabled = true,
            displayName = displayName,
            permission = permission,
            crateItem = crateItem,
            key = KeyConfig(required = keyRequired, item = keyItem, acceptedKeys = extraKeys),
            cost = CostConfig(amount = costAmount, currency = costCurrency),
            cooldown = CooldownConfig(duration = "${cooldownSec}s"),
            opening = OpeningConfig(animation = animId),
            hologram = hologram,
            ambient = AmbientEffectsConfig(particles = ambientParticles),
            tiers = tiers,
            rewards = rewards,
        )
        return config to placed
    }

    private fun parseItem(sec: ConfigurationSection, fallbackMaterial: String, fallbackName: String?): CrateItem {
        val mat = (sec.getString("Material") ?: sec.getString("Type") ?: fallbackMaterial).lowercase()
        val amount = sec.getInt("Amount", 1).coerceIn(1, 99)
        val name = sec.getString("Name") ?: fallbackName
        val lore = sec.getStringList("Lore")
        val cmd = sec.getInt("Custom_Model_Data", sec.getInt("CustomModelData", 0)).coerceAtLeast(0)
        val enchants = linkedMapOf<String, Int>()
        sec.getConfigurationSection("Enchants")?.let { eSec ->
            for (k in eSec.getKeys(false)) {
                val lvl = eSec.getInt(k, 0)
                if (lvl > 0) enchants[k.lowercase()] = lvl
            }
        }
        val glow = sec.getBoolean("Glowing", false) || sec.getBoolean("Glint", false)
        val flags = sec.getStringList("Item_Flags")
        return CrateItem(
            material = mat,
            amount = amount,
            name = name,
            lore = lore,
            glow = glow,
            customModelData = cmd,
            enchantments = enchants,
            flags = flags,
        )
    }

    private fun loadRarities(sourceDir: Path): Map<String, String> {
        val out = linkedMapOf<String, String>()
        val candidates = listOf(sourceDir.resolve("rarities.yml"), sourceDir.resolve("config.yml"))
        for (file in candidates) {
            if (!file.exists()) continue
            val yml = YamlConfiguration.loadConfiguration(file.toFile())
            val sec = yml.getConfigurationSection("Rewards.Rarities")
                ?: yml.getConfigurationSection("Rarities")
                ?: continue
            for (key in sec.getKeys(false)) {
                val name = sec.getString("$key.Name") ?: key
                out[key.lowercase()] = name
            }
        }
        return out
    }

    internal fun parseBlockLocations(
        crateId: String,
        rawLocations: List<String>,
        warnings: MutableList<String>,
    ): List<MigratedPlacedCrate> {
        val out = mutableListOf<MigratedPlacedCrate>()
        val now = System.currentTimeMillis()
        for (raw in rawLocations) {
            val parts = raw.split(',').map { it.trim() }
            if (parts.size < 4) {
                warnings.add("Ignored invalid ExcellentCrates location '$raw' for crate '$crateId'")
                continue
            }
            // ExcellentCrates uses "x,y,z,pitch,yaw,world" or "x,y,z,world" or "world,x,y,z"
            val firstNum = parts[0].toDoubleOrNull()
            val rec = if (firstNum != null) {
                val x = firstNum.toInt()
                val y = parts[1].toDoubleOrNull()?.toInt()
                val z = parts[2].toDoubleOrNull()?.toInt()
                val world = parts.last()
                if (y != null && z != null && world.isNotBlank()) MigratedPlacedCrate(world, x, y, z, crateId, now) else null
            } else {
                val world = parts[0]
                val x = parts[1].toDoubleOrNull()?.toInt()
                val y = parts[2].toDoubleOrNull()?.toInt()
                val z = parts[3].toDoubleOrNull()?.toInt()
                if (x != null && y != null && z != null && world.isNotBlank()) MigratedPlacedCrate(world, x, y, z, crateId, now) else null
            }
            if (rec != null) out.add(rec) else warnings.add("Ignored unparseable ExcellentCrates location '$raw' for crate '$crateId'")
        }
        return out
    }

    private fun mapAnimation(raw: String): String = when {
        raw.contains("csgo", ignoreCase = true) -> "csgo"
        raw.contains("slot", ignoreCase = true) || raw.contains("casino", ignoreCase = true) -> "slot-machine"
        raw.contains("roulette", ignoreCase = true) || raw.contains("wheel", ignoreCase = true) -> "roulette"
        raw.contains("enclose", ignoreCase = true) -> "enclose"
        raw.contains("choose", ignoreCase = true) || raw.contains("select", ignoreCase = true) -> "choose"
        raw.contains("chest", ignoreCase = true) -> "open-chest"
        raw.contains("instant", ignoreCase = true) || raw.equals("none", ignoreCase = true) -> "instant"
        else -> "csgo"
    }

    private fun mapParticleModel(model: String): ParticleAnimation = when (model.uppercase()) {
        "HELIX" -> ParticleAnimation.DOUBLE_SPIRAL
        "SPIRAL", "TORNADO" -> ParticleAnimation.SPIRAL
        "SIMPLE", "PULSAR", "RING" -> ParticleAnimation.CIRCLE
        "BEACON" -> ParticleAnimation.GROWING_SPIRAL
        else -> ParticleAnimation.CIRCLE
    }

    private fun normalizeCommand(cmd: String): String =
        cmd.removePrefix("/")
            .replace("%player_name%", "%player%", ignoreCase = true)
            .replace("%player%", "%player%", ignoreCase = true)

    internal fun sanitizeId(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9_-]"), "_").trim('_').ifBlank { "crate" }.take(64)
}
