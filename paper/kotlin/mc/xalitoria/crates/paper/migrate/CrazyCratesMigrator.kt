package mc.xalitoria.crates.paper.migrate

import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRepository
import mc.xalitoria.crates.paper.data.db.repository.VirtualBalanceRepository
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.FallbackRewardConfig
import mc.xalitoria.crates.paper.data.model.GiveItemConfig
import mc.xalitoria.crates.paper.data.model.HologramConfig
import mc.xalitoria.crates.paper.data.model.KeyConfig
import mc.xalitoria.crates.paper.data.model.ObtainMethod
import mc.xalitoria.crates.paper.data.model.OpeningConfig
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.service.CrateRegistry
import org.bukkit.configuration.ConfigurationSection
import org.bukkit.configuration.file.YamlConfiguration
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.io.path.exists
import kotlin.io.path.extension
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.nameWithoutExtension

/**
 * Pure, unit-testable migrator converting a CrazyCrates data directory (`plugins/CrazyCrates`) into XaliCrates
 * crate configs, placed crate locations (`locations.yml`), and virtual keys (`data.yml`).
 */
object CrazyCratesMigrator {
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
        var playersCount = 0

        val cratesOutDir = targetDataDir.resolve("crates")
        val cratesInDir = sourceDir.resolve("crates").takeIf { it.exists() && it.isDirectory() }
            ?: sourceDir.resolve("Crates").takeIf { it.exists() && it.isDirectory() }

        val crateNameMap = HashMap<String, String>()
        if (cratesInDir != null) {
            Files.list(cratesInDir).use { stream ->
                stream.filter { it.isRegularFile() && it.extension.lowercase() in setOf("yml", "yaml") }.forEach { file ->
                    val rawName = file.nameWithoutExtension
                    val id = sanitizeId(rawName)
                    crateNameMap[rawName] = id
                    crateNameMap[rawName.lowercase()] = id
                    try {
                        val yml = YamlConfiguration.loadConfiguration(file.toFile())
                        val crate = parseCrate(id, yml, warnings)
                        val outFile = cratesOutDir.resolve("$id.yml")
                        if (!outFile.exists() || overwrite) {
                            if (!dryRun) CrateRegistry.saveCrate(cratesOutDir, id, crate)
                            cratesCount++
                        } else {
                            warnings.add("Skipped existing crate '$id' (use --overwrite to replace)")
                        }
                    } catch (e: Exception) {
                        warnings.add("Failed to migrate CrazyCrates file ${file.fileName}: ${e.message}")
                    }
                }
            }
        } else {
            warnings.add("No crates/ directory found under ${sourceDir.toAbsolutePath()}")
        }

        if (!skipData) {
            val locationsFile = sourceDir.resolve("locations.yml").takeIf { it.exists() }
                ?: sourceDir.resolve("Locations.yml").takeIf { it.exists() }
            if (locationsFile != null) {
                val now = System.currentTimeMillis()
                val placed = parseLocations(YamlConfiguration.loadConfiguration(locationsFile.toFile()), crateNameMap, warnings)
                for (rec in placed) {
                    if (!dryRun) {
                        PlacedCrateRepository.put(rec.world, rec.x, rec.y, rec.z, rec.crateId, now, 0L)
                    }
                    placedCount++
                }
            }

            val dataFile = sourceDir.resolve("data.yml").takeIf { it.exists() }
                ?: sourceDir.resolve("Data.yml").takeIf { it.exists() }
            if (dataFile != null) {
                val balances = parseVirtualKeys(YamlConfiguration.loadConfiguration(dataFile.toFile()), crateNameMap)
                for ([uuid, map] in balances) {
                    if (!dryRun) {
                        for ([crateId, keys] in map) {
                            if (keys > 0) VirtualBalanceRepository.giveKeys(uuid, crateId, keys)
                        }
                    }
                    playersCount++
                }
            }
        }

        return MigrationReport(
            dryRun = dryRun,
            cratesMigrated = cratesCount,
            animationsMigrated = 0,
            menusGenerated = 0,
            placedCratesMigrated = placedCount,
            playersMigrated = playersCount,
            warnings = warnings,
        )
    }

    /** Parses one CrazyCrates YAML file into a [CrateConfig]. */
    fun parseCrate(
        id: String,
        yml: YamlConfiguration,
        warnings: MutableList<String> = mutableListOf(),
    ): CrateConfig {
        val root = yml.getConfigurationSection("Crate") ?: yml
        val crateType = root.getString("CrateType", "CSGO").orEmpty()
        val displayName = root.getString("CrateName") ?: root.getString("Preview-Name") ?: id
        val obtain = if (crateType.equals("CrateOnTheGo", ignoreCase = true)) ObtainMethod.DYNAMIC else ObtainMethod.STATIC
        val animation = mapAnimation(crateType)

        val crateMat = normalizeMaterial(root.getString("Item", "chest").orEmpty())
        val crateItem = CrateItem(material = crateMat, name = displayName, glow = true)

        val keySec = root.getConfigurationSection("PhysicalKey")
        val keyItem = if (keySec != null) {
            CrateItem(
                material = normalizeMaterial(keySec.getString("Item", "tripwire_hook").orEmpty()),
                name = keySec.getString("Name") ?: "&e$displayName Key",
                lore = keySec.getStringList("Lore"),
                glow = keySec.getBoolean("Glowing", true),
                customModelData = keySec.getInt("Custom-Model-Data", 0).coerceAtLeast(0),
            )
        } else {
            CrateItem(material = "tripwire_hook", name = "&e$displayName Key", glow = true)
        }

        val holoSec = root.getConfigurationSection("Hologram")
        val hologram = if (holoSec != null) {
            HologramConfig(
                enabled = holoSec.getBoolean("Toggle", true),
                lines = holoSec.getStringList("Message"),
                offset = holoSec.getDouble("Height", 1.5) - 1.5,
            )
        } else {
            HologramConfig(enabled = true, lines = [displayName])
        }

        val rewards = linkedMapOf<String, RewardConfig>()
        val prizesSec = root.getConfigurationSection("Prizes")
        if (prizesSec != null) {
            for (rawKey in prizesSec.getKeys(false)) {
                val pSec = prizesSec.getConfigurationSection(rawKey) ?: continue
                val rewardId = sanitizeId(rawKey)
                val [reward, fallbackPair] = parsePrize(rewardId, pSec, warnings)
                rewards[rewardId] = reward
                if (fallbackPair != null) {
                    rewards[fallbackPair.first] = fallbackPair.second
                }
            }
        }

        return CrateConfig(
            enabled = true,
            displayName = displayName,
            obtain = obtain,
            crateItem = crateItem,
            key = KeyConfig(required = obtain == ObtainMethod.STATIC, item = keyItem),
            opening = OpeningConfig(animation = animation),
            hologram = hologram,
            rewards = rewards,
        )
    }

    private fun parsePrize(
        rewardId: String,
        sec: ConfigurationSection,
        warnings: MutableList<String>,
    ): Pair<RewardConfig, Pair<String, RewardConfig>?> {
        val displayName = sec.getString("DisplayName") ?: rewardId
        val displayMat = normalizeMaterial(sec.getString("DisplayItem", "diamond").orEmpty())
        val displayAmount = sec.getInt("DisplayAmount", 1).coerceIn(1, 99)
        val displayLore = sec.getStringList("DisplayLore")
        val glowing = sec.getBoolean("Glowing", false)
        val cmdData = sec.getInt("Custom-Model-Data", sec.getInt("Settings.Custom-Model-Data", 0)).coerceAtLeast(0)
        val enchants = parseEnchantments(sec)

        val displayItem = CrateItem(
            material = displayMat,
            amount = displayAmount,
            name = displayName,
            lore = displayLore,
            glow = glowing,
            customModelData = cmdData,
            enchantments = enchants,
        )

        val rawWeight = when {
            sec.contains("Weight") -> sec.getDouble("Weight", 10.0)
            sec.contains("Chance") -> sec.getDouble("Chance", 10.0)
            else -> 10.0
        }
        val weight = rawWeight.takeIf { it.isFinite() && it >= 0.0 } ?: 10.0

        val commands = sec.getStringList("Commands").map(::normalizeCommand)
        val items = sec.getStringList("Items").mapNotNull { parseItemString(it, warnings) }
        val maxPulls = sec.getInt("Max-Pulls", 0).coerceAtLeast(0)

        val altSec = sec.getConfigurationSection("Alternative-Prize")
        val blacklisted = sec.getStringList("BlackListed-Permissions")
        var fallback: FallbackRewardConfig? = null
        var fallbackEntry: Pair<String, RewardConfig>? = null
        if (altSec != null && altSec.getBoolean("Toggle", false) && blacklisted.isNotEmpty()) {
            val fbId = "${rewardId}_fallback"
            val fbCmds = altSec.getStringList("Commands").map(::normalizeCommand)
            val fbItems = altSec.getStringList("Items").mapNotNull { parseItemString(it, warnings) }
            fallback = FallbackRewardConfig(permission = blacklisted.first(), reward = fbId)
            fallbackEntry = fbId to RewardConfig(
                weight = 0.0,
                fallbackOnly = true,
                displayItem = displayItem,
                items = fbItems,
                commands = fbCmds,
            )
        }

        val giveDisplay = items.isEmpty() && commands.isEmpty()
        val reward = RewardConfig(
            weight = weight,
            displayItem = displayItem,
            giveItem = GiveItemConfig(enabled = giveDisplay),
            items = items,
            commands = commands,
            fallback = fallback,
            maxWins = maxPulls,
        )
        return reward to fallbackEntry
    }

    /** Parses CrazyCrates inline item syntax like `Item:DIAMOND_SWORD, Amount:1, Name:&bBlade, sharpness:5`. */
    internal fun parseItemString(raw: String, warnings: MutableList<String>): CrateItem? {
        if (raw.isBlank()) return null
        var material = "stone"
        var amount = 1
        var name: String? = null
        val lore = mutableListOf<String>()
        var glow = false
        var cmd = 0
        var unbreakable = false
        val enchants = linkedMapOf<String, Int>()
        for (part in raw.split(',')) {
            val trimmed = part.trim()
            val sep = trimmed.indexOf(':')
            if (sep <= 0) continue
            val key = trimmed.substring(0, sep).trim()
            val value = trimmed.substring(sep + 1).trim()
            when (key.lowercase()) {
                "item", "material" -> material = normalizeMaterial(value)
                "amount" -> amount = value.toIntOrNull()?.coerceIn(1, 99) ?: 1
                "name" -> name = value
                "lore" -> lore.addAll(value.split('|').map { it.trim() })
                "glowing" -> glow = value.equals("true", ignoreCase = true)
                "custom-model-data" -> cmd = value.toIntOrNull()?.coerceAtLeast(0) ?: 0
                "unbreakable" -> unbreakable = value.equals("true", ignoreCase = true)
                "player" -> material = "head:$value"
                else -> {
                    val lvl = value.toIntOrNull()
                    if (lvl != null && lvl > 0) enchants[key.lowercase()] = lvl
                }
            }
        }
        return CrateItem(
            material = material,
            amount = amount,
            name = name,
            lore = lore,
            glow = glow,
            customModelData = cmd,
            unbreakable = unbreakable,
            enchantments = enchants,
        )
    }

    private fun parseEnchantments(sec: ConfigurationSection): Map<String, Int> {
        val out = linkedMapOf<String, Int>()
        val list = sec.getStringList("DisplayEnchantments")
        for (entry in list) {
            val parts = entry.split(':')
            if (parts.size == 2) {
                val lvl = parts[1].trim().toIntOrNull() ?: continue
                out[parts[0].trim().lowercase()] = lvl
            }
        }
        sec.getConfigurationSection("DisplayEnchantments")?.let { mapSec ->
            for (k in mapSec.getKeys(false)) {
                val lvl = mapSec.getInt(k, 0)
                if (lvl > 0) out[k.lowercase()] = lvl
            }
        }
        return out
    }

    internal fun parseLocations(
        yml: YamlConfiguration,
        crateNameMap: Map<String, String>,
        warnings: MutableList<String>,
    ): List<MigratedPlacedCrate> {
        val sec = yml.getConfigurationSection("Locations") ?: return emptyList()
        val out = mutableListOf<MigratedPlacedCrate>()
        val now = System.currentTimeMillis()
        for (key in sec.getKeys(false)) {
            val entry = sec.getConfigurationSection(key) ?: continue
            val rawCrate = entry.getString("Crate") ?: continue
            val crateId = crateNameMap[rawCrate] ?: crateNameMap[rawCrate.lowercase()] ?: sanitizeId(rawCrate)
            val world = entry.getString("World") ?: continue
            val x = entry.getInt("X")
            val y = entry.getInt("Y")
            val z = entry.getInt("Z")
            out.add(MigratedPlacedCrate(world, x, y, z, crateId, now))
        }
        return out
    }

    internal fun parseVirtualKeys(
        yml: YamlConfiguration,
        crateNameMap: Map<String, String>,
    ): Map<UUID, Map<String, Int>> {
        val playersSec = yml.getConfigurationSection("Players") ?: return emptyMap()
        val out = linkedMapOf<UUID, Map<String, Int>>()
        for (uuidStr in playersSec.getKeys(false)) {
            val uuid = runCatching { UUID.fromString(uuidStr) }.getOrNull() ?: continue
            val pSec = playersSec.getConfigurationSection(uuidStr) ?: continue
            val balances = linkedMapOf<String, Int>()
            for (rawCrate in pSec.getKeys(false)) {
                if (rawCrate.equals("Name", ignoreCase = true)) continue
                val count = pSec.getInt(rawCrate, 0)
                if (count > 0) {
                    val crateId = crateNameMap[rawCrate] ?: crateNameMap[rawCrate.lowercase()] ?: sanitizeId(rawCrate)
                    balances[crateId] = (balances[crateId] ?: 0) + count
                }
            }
            if (balances.isNotEmpty()) out[uuid] = balances
        }
        return out
    }

    private fun mapAnimation(crateType: String): String = when (crateType.uppercase()) {
        "CSGO" -> "csgo"
        "WHEEL", "WONDER", "WAR" -> "roulette"
        "CASINO" -> "slot-machine"
        "COSMIC" -> "discover"
        "QUICKCRATE", "QUADCRATE", "FIRECRACKER" -> "open-chest"
        "CRATEONTHEGO" -> "instant"
        else -> "csgo"
    }

    private fun normalizeCommand(cmd: String): String =
        cmd.removePrefix("/")
            .replace("%Player%", "%player%", ignoreCase = true)
            .replace("{player}", "%player%", ignoreCase = true)

    private fun normalizeMaterial(raw: String): String =
        raw.trim().substringBefore(':').lowercase().ifBlank { "chest" }

    internal fun sanitizeId(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9_-]"), "_").trim('_').ifBlank { "crate" }.take(64)
}
