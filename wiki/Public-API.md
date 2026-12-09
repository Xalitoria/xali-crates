# Public API

`crates/api` (`net.xalitoria.crates`) exposes a pure Java/Bukkit API — containing zero Kotlin runtime types or interface `$DefaultImpls` — through Bukkit's `ServicesManager`. Other plugins compile against the API (`compileOnly`) and never shade it.

## Maven and Gradle Setup

Add the Xalitoria Maven repository (`https://maven.xali.host/releases`) and declare `net.xalitoria.crates:api:0.10.1` as `compileOnly` / `provided`.

### Gradle (Kotlin DSL)

```kotlin
repositories {
    maven("https://maven.xali.host/releases")
}

dependencies {
    compileOnly("net.xalitoria.crates:api:0.10.1")
}
```

### Maven

```xml
<repositories>
    <repository>
        <id>xalitoria</id>
        <url>https://maven.xali.host/releases</url>
    </repository>
</repositories>

<dependencies>
    <dependency>
        <groupId>net.xalitoria.crates</groupId>
        <artifactId>api</artifactId>
        <version>0.10.1</version>
        <scope>provided</scope>
    </dependency>
</dependencies>
```

Declare `XaliCrates` in your `paper-plugin.yml` (or `plugin.yml` `depend`/`softdepend`):

```yaml
dependencies:
  server:
    XaliCrates:
      load: BEFORE
      required: false
```

---

## Obtaining `XaliCratesApi`

```kotlin
val api: XaliCratesApi = XaliCratesApi.find() ?: return
// Or XaliCratesApi.get(), which throws IllegalStateException if XaliCrates is not loaded.
```

```java
XaliCratesApi api = XaliCratesApi.find();
if (api == null) return;
```

---

## `XaliCratesApi` Method Reference

### Crates and Placed Instances

| Method | Return Type | Description |
|---|---|---|
| `getCrateIds()` | `Set<String>` | All loaded crate IDs. |
| `getCrate(crateId)` | `CrateInfo?` | Immutable snapshot of a crate and its rewards, or `null`. |
| `getPlacedCrates()` | `List<PlacedCrateInfo>` | All currently placed crates across loaded and unloaded worlds. |
| `getPlacedCrateAt(location)` | `PlacedCrateInfo?` | Placed crate at a block/furniture location, or `null`. |
| `isInAnimation(playerId)` | `Boolean` | Whether the player is currently inside an active crate animation. |
| `reload()` | `Int` | Reloads XaliCrates configuration and returns the loaded crate count. |

### Virtual and Physical Keys / Crates

| Method | Return Type | Description |
|---|---|---|
| `getVirtualKeys(playerUuid, crateId)` | `CompletableFuture<Int>` | Reads virtual key balance asynchronously. |
| `giveVirtualKeys(playerUuid, crateId, amount)` | `CompletableFuture<Int>` | Adds virtual keys and completes with the new balance. |
| `takeVirtualKeys(playerUuid, crateId, amount)` | `CompletableFuture<Int>` | Removes virtual keys and completes with the amount actually removed. |
| `getVirtualCrates(playerUuid, crateId)` | `CompletableFuture<Int>` | Reads virtual crate balance asynchronously. |
| `giveVirtualCrates(playerUuid, crateId, amount)` | `CompletableFuture<Int>` | Adds virtual crates and completes with the new balance. |
| `takeVirtualCrates(playerUuid, crateId, amount)` | `CompletableFuture<Int>` | Removes virtual crates and completes with the amount actually removed. |
| `createKeyItem(crateId, amount)` | `ItemStack?` | Builds a **display-only** key item (carries no serial; cannot open crates unless `keys.accept-untracked: true`). |
| `createCrateItem(crateId, amount)` | `ItemStack?` | Builds a physical crate item. |
| `givePhysicalKeys(player, crateId, amount)` | `Boolean` | Issues serialized physical keys to an online player (overflow follows config). |
| `givePhysicalCrates(player, crateId, amount)` | `Boolean` | Gives physical crate items to an online player. |

### Opening and Previewing

| Method | Return Type | Description |
|---|---|---|
| `openCrate(player, crateId, force, skipAnimation)` | `Boolean` | Opens a crate programmatically. `force = true` bypasses keys, cost, and cooldown. |
| `openPreview(player, crateId)` | `Boolean` | Opens the crate's XaliMenu reward preview for the player. |

### Plugin-Owned Extension Hooks

Hooks registered by another plugin are automatically namespaced as `<pluginNameLower>:<name>` and automatically unregistered when the owning plugin disables (or manually via `unregisterAll(owner)`):

| Method | Description |
|---|---|
| `registerAnimation(owner, name, factory)` | Registers a `CrateAnimationFactory`. |
| `registerEffect(owner, name, effect)` | Registers a `CrateEffect` for `effects.custom` / `tiers.<rarity>.custom`. |
| `registerAmbientEffect(owner, name, effect)` | Registers an `AmbientCrateEffect` for `ambient.custom`. |
| `registerBehavior(owner, name, behavior)` | Registers a `CrateBehavior` for `behaviors:`. |
| `unregisterAll(owner)` | Unregisters every hook registered by `owner`. |
| `getRegisteredAnimations()` / `getRegisteredEffects()` / `getRegisteredAmbientEffects()` / `getRegisteredBehaviors()` | Returns all currently registered namespaced IDs (`Set<String>`). |

---

## Immutable Snapshot Models

- **`CrateInfo`**: `id`, `displayName`, `enabled`, `multiCrate`, `requireKey`, `animation`, `cost`, `cooldownSeconds`, `rewards` (unmodifiable `List<RewardInfo>`).
- **`RewardInfo`**: `id`, `displayName`, `weight`, `probabilityPercent`, `rarity`, `guaranteed`, `fallbackOnly`, `getDisplayItem()` (defensive clone).
- **`PlacedCrateInfo`**: `id`, `crateId`, `worldName`, `x`, `y`, `z`, `placedAt`, `expiresAt`, `getLocation()` (defensive clone, `null` if world is unloaded).
- **`CrateRemoveReason`** (Java enum): `ADMIN_BREAK`, `SINGLE_USE`, `EXPIRED`, `COMMAND`, `API`, `OTHER`.

---

## Bukkit Events Reference (15 Events)

All events live in `net.xalitoria.crates` and expose standard Bukkit `getHandlers()` and `getHandlerList()`.

| Event | Cancellable | Properties and Mutators |
|---|---|---|
| `CratePreOpenEvent` | **Yes** | `player`, `crateId`, `getLocation()`, `placedCrate`, `virtual`, `force`, `batch`. Mutable: `animation`, `skipAnimation`, `silent`, `cancelMessage`. Fires before key/cost spending. |
| `KeyUseEvent` | **Yes** | `player`, `crateId`, `keyCrateId` (actual key ID when using `accepted-keys`), `amount` (batch count), `virtual`. Fires right before spending keys. |
| `CrateAnimationStartEvent` | No | `player`, `crateId`, `getLocation()`, `placedCrate`, `virtual`. Mutable: `animationId`, `skipAnimation`. Fires after payment, immediately before animation starts. |
| `CrateRewardRollEvent` | No | `player`, `crateId`, `getLocation()`, `placedCrate`, `virtual`, `batch`, `reroll`, `initialRewards` (unmodifiable). Mutators: `getRewardIds()` (mutable list) and `setRewardIds(List<String>)`. |
| `CrateRerollEvent` | **Yes** | `player`, `crateId`, `attempt`, `maxRerolls`, `currency`, `currentRewards` (unmodifiable). Mutable: `cost`. Fires when clicking Reroll in the Claim/Reroll GUI. |
| `CrateRewardDeliverEvent` | **Yes** | `player`, `crateId`, `reward`, `wasFallback`, `linked`. Mutable: `suppressItems`, `suppressCommands`. Cancel to take over delivery completely. |
| `CrateEffectsPlayEvent` | **Yes** | `player`, `crateId`, `getLocation()`, `placedCrate`, `rewards` (unmodifiable), `rarity`, `preOpen`. Mutable: `silent`. Fires before `PRE_OPEN` or `OPEN` effects run. |
| `CrateOpenEvent` | No | `player`, `crateId`, `rewards` (unmodifiable), `openedCount`, `virtual`, `getLocation()`, `placedCrate`, `silent`, `deferred`. Fires after rewards are granted or queued pending. |
| `KeyGiveEvent` | No | `playerUuid`, `crateId`, `amount`, `virtual`. Fires when physical or virtual keys are given. |
| `KeyTakeEvent` | No | `playerUuid`, `crateId`, `amount`, `virtual`. Fires when physical or virtual keys are taken. |
| `CratePlaceEvent` | **Yes** | `player` (`null` for non-player placement), `crateId`, `getLocation()`. Mutable: `expiresAt` (epoch millis; `0` = never). |
| `CrateRemoveEvent` | No | `player` (`null` if automated), `placedCrate`, `crateId`, `reason` (`CrateRemoveReason`). Fires after a placed crate is removed. |
| `CratePreviewOpenEvent` | **Yes** | `player`, `crateId`, `placedCrate`. Fires before opening a reward preview menu. |
| `LuckyChestSpawnEvent` | **Yes** | `player`, `crateId`, `block`, `getLocation()`. Fires before spawning a mining lucky chest. |
| `CrateReloadEvent` | No | `crateCount`, `animationCount`, `extensionCount`. Fires after `/xalicrates reload` finishes. |

---

## Code Examples

### Kotlin Example

```kotlin
import net.xalitoria.crates.CratePreOpenEvent
import net.xalitoria.crates.CrateRewardRollEvent
import net.xalitoria.crates.XaliCratesApi
import org.bukkit.entity.Player
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.plugin.java.JavaPlugin

class MyCratesAddon : JavaPlugin(), Listener {
    override fun onEnable() {
        server.pluginManager.registerEvents(this, this)
        val crates = XaliCratesApi.find() ?: return

        crates.registerEffect(this, "sparkle") { ctx ->
            val loc = ctx.getLocation().add(0.5, 1.2, 0.5)
            loc.world?.spawnParticle(org.bukkit.Particle.END_ROD, loc, 25, 0.4, 0.4, 0.4, 0.05)
        }
    }

    fun awardVoteKeys(player: Player) {
        val crates = XaliCratesApi.find() ?: return
        crates.giveVirtualKeys(player.uniqueId, "vote", 2).thenAccept { newBalance ->
            // CompletableFuture completes off the player's region thread — hop back before touching player APIs!
            player.scheduler.run(this, { _ ->
                player.sendMessage("You now have $newBalance vote keys.")
            }, null)
        }
    }

    @EventHandler
    fun onPreOpen(event: CratePreOpenEvent) {
        if (event.crateId == "vip" && !event.player.hasPermission("myplugin.vip")) {
            event.isCancelled = true
            event.cancelMessage = "&cUnlock VIP rank to open this crate!"
        }
    }

    @EventHandler
    fun onRewardRoll(event: CrateRewardRollEvent) {
        // Inject a bonus reward ID on top of rolled rewards
        if (!event.reroll && event.crateId == "mythic") {
            event.getRewardIds().add("bonus_tokens")
        }
    }
}
```

### Java Example

```java
import net.xalitoria.crates.CrateRerollEvent;
import net.xalitoria.crates.XaliCratesApi;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;

public final class MyJavaAddon extends JavaPlugin implements Listener {
    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
    }

    public void openForPlayer(Player player) {
        XaliCratesApi api = XaliCratesApi.find();
        if (api != null) {
            api.givePhysicalKeys(player, "rare", 1);
            api.openCrate(player, "rare", false, false);
        }
    }

    @EventHandler
    public void onReroll(CrateRerollEvent event) {
        if (event.getPlayer().hasPermission("myplugin.half_reroll")) {
            event.setCost(event.getCost() * 0.5);
        }
    }
}
```

---

## Folia Thread-Safety Notes

XaliCrates is built for both Paper and Folia:

- `getVirtualKeys`, `giveVirtualKeys`, `takeVirtualKeys`, `getVirtualCrates`, `giveVirtualCrates`, and `takeVirtualCrates` return `CompletableFuture<Int>` that complete on database/async threads. Never touch players, inventories, entities, or blocks directly inside `thenAccept` — schedule back onto `player.scheduler.run(...)` (or `Bukkit.getRegionScheduler().run(...)`).
- `givePhysicalKeys`, `givePhysicalCrates`, `openCrate`, and `openPreview` interact with the player and should be invoked from the player's owning region thread.
- `AmbientCrateEffect.tick` runs on the placed crate's owning region thread; never touch entities or blocks in distant chunks without scheduling on their region.
