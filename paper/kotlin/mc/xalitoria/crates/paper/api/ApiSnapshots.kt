package mc.xalitoria.crates.paper.api

import com.xalitoria.util.kotlin.parseDuration
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.db.repository.PlacedCrateRecord
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.service.NamedReward
import mc.xalitoria.crates.paper.service.PlayerPlaceholders
import mc.xalitoria.crates.paper.service.RewardRoller
import net.xalitoria.crates.CrateInfo
import net.xalitoria.crates.PlacedCrateInfo
import net.xalitoria.crates.RewardInfo
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.entity.Player

/** Shared builders turning internal plugin records into immutable public API snapshots. */
internal object ApiSnapshots {
    fun rewardInfo(
        plugin: XaliCrates,
        crateId: String,
        crate: CrateConfig,
        reward: NamedReward,
        player: Player? = null,
        includeItem: Boolean = true,
    ): RewardInfo = RewardInfo(
        id = reward.id,
        displayName = if (player != null) {
            PlayerPlaceholders.apply(player, reward.config.displayItem.name ?: reward.id)
        } else {
            reward.config.displayItem.name ?: reward.id
        },
        weight = reward.config.weight,
        probabilityPercent = RewardRoller.probabilityPercent(crate, reward.id),
        rarity = reward.config.rarity,
        guaranteed = reward.config.guaranteed,
        fallbackOnly = reward.config.fallbackOnly,
        displayStack = if (includeItem) plugin.items.buildRewardPreviewItem(crateId, reward.id, player) else null,
    )

    fun crateInfo(plugin: XaliCrates, crateId: String, crate: CrateConfig, player: Player? = null, includeItems: Boolean = true): CrateInfo {
        val id = crateId.lowercase()
        val rewards = crate.rewards.entries.map { [rId, r] ->
            rewardInfo(plugin, id, crate, NamedReward(rId, r), player, includeItems)
        }
        val cdSec = runCatching { parseDuration("cooldown", crate.cooldown.duration).inWholeSeconds }.getOrDefault(0L)
        return CrateInfo(
            id = id,
            displayName = plugin.displayNameOf(id, crate),
            enabled = crate.enabled,
            multiCrate = crate.isMultiCrate,
            requireKey = crate.key.required,
            animation = crate.opening.animation,
            cost = crate.cost.amount,
            cooldownSeconds = cdSec,
            rewards = rewards,
        )
    }

    fun placedInfo(record: PlacedCrateRecord, knownLocation: Location? = null): PlacedCrateInfo {
        val loc = knownLocation ?: Bukkit.getWorld(record.world)?.let {
            Location(it, record.x.toDouble(), record.y.toDouble(), record.z.toDouble())
        }
        return PlacedCrateInfo(
            id = record.id,
            crateId = record.crateId,
            worldName = record.world,
            x = record.x,
            y = record.y,
            z = record.z,
            placedAt = record.placedAt,
            expiresAt = record.expiresAt,
            loc = loc,
        )
    }
}
