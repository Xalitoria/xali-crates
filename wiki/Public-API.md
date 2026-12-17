# Public API

The `net.xalitoria.crates` package gives other plugins a pure Java/Bukkit API through Bukkit's `ServicesManager`. It uses only standard Java and Bukkit types, so both Java and Kotlin plugins can use it cleanly without library clashes.

Add it as `compileOnly` (Gradle) or `provided` (Maven) and never shade it into your jar.

> [!NOTE]
> **Licensing:** The XaliCrates plugin is licensed under **GPL-3.0-or-later**, while this public API (`net.xalitoria.crates:api`) is licensed under **MPL-2.0**.

## Dependency Setup

Add `https://maven.xali.host/releases` and depend on `net.xalitoria.crates:api:0.10.2`.

### Gradle (Kotlin DSL)

**File:** `build.gradle.kts`
```kotlin
repositories {
    maven("https://maven.xali.host/releases")
}

dependencies {
    compileOnly("net.xalitoria.crates:api:0.10.2")
}
```

### Maven

**File:** `pom.xml`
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
        <version>0.10.2</version>
        <scope>provided</scope>
    </dependency>
</dependencies>
```

### Plugin Descriptor

If your plugin **always needs** XaliCrates (like the full examples below), mark it as `required: true` in `paper-plugin.yml` (or `depend: [XaliCrates]` in `plugin.yml`):

**File:** `paper-plugin.yml`
```yaml
dependencies:
  server:
    XaliCrates:
      load: BEFORE
      required: true
```

If XaliCrates is **optional** (`required: false` or `softdepend: [XaliCrates]`), keep all `net.xalitoria.crates.*` imports inside a separate hook class. Only create that hook class after checking `server.pluginManager.isPluginEnabled("XaliCrates")` so your plugin never crashes with `NoClassDefFoundError` when XaliCrates is not installed:

```kotlin
if (server.pluginManager.isPluginEnabled("XaliCrates")) {
    CratesHook(this).enable() // Separate class holding all XaliCrates imports
}
```

## Obtaining `XaliCratesApi`

`XaliCratesApi.find()` returns `null` when XaliCrates is not loaded. `XaliCratesApi.get()` throws an `IllegalStateException` instead.

```kotlin
val api: XaliCratesApi = XaliCratesApi.find() ?: return
```

```java
XaliCratesApi api = XaliCratesApi.find();
if (api == null) return;
```

## `XaliCratesApi` Reference

### Crates and Placed Instances

| Method | Return Type | Description |
|---|---|---|
| `getCrateIds()` | `Set<String>` | All loaded crate IDs. |
| `getCrate(crateId)` | `@Nullable CrateInfo` | Immutable crate and reward snapshot, or `null`. |
| `getPlacedCrates()` | `List<PlacedCrateInfo>` | All placed crates across loaded and unloaded worlds. |
| `getPlacedCrateAt(location)` | `@Nullable PlacedCrateInfo` | Placed crate at a block or furniture location, or `null`. |
| `isInAnimation(playerId)` | `boolean` | Whether the player is currently in a crate animation or reroll session. |
| `reload()` | `int` | Reloads XaliCrates and returns the number of loaded crates. |

### Virtual and Physical Keys / Crates

| Method | Return Type | Description |
|---|---|---|
| `getVirtualKeys(playerUuid, crateId)` | `CompletableFuture<Integer>` | Reads virtual key balance asynchronously. |
| `giveVirtualKeys(playerUuid, crateId, amount)` | `CompletableFuture<Integer>` | Adds virtual keys and completes with the new balance. |
| `takeVirtualKeys(playerUuid, crateId, amount)` | `CompletableFuture<Integer>` | Removes virtual keys and completes with the count removed. |
| `getVirtualCrates(playerUuid, crateId)` | `CompletableFuture<Integer>` | Reads virtual crate balance asynchronously. |
| `giveVirtualCrates(playerUuid, crateId, amount)` | `CompletableFuture<Integer>` | Adds virtual crates and completes with the new balance. |
| `takeVirtualCrates(playerUuid, crateId, amount)` | `CompletableFuture<Integer>` | Removes virtual crates and completes with the count removed. |
| `createKeyItem(crateId, amount)` | `@Nullable ItemStack` | Builds a **display-only** key item (no tracked serial; cannot open crates unless `keys.accept-untracked: true`). |
| `createCrateItem(crateId, amount)` | `@Nullable ItemStack` | Builds a physical crate item. |
| `givePhysicalKeys(player, crateId, amount)` | `boolean` | Gives tracked physical keys to an online player asynchronously (overflow follows config). Returns `true` right away before the database insert and inventory add finish. |
| `givePhysicalCrates(player, crateId, amount)` | `boolean` | Gives physical crate items to an online player (amounts beyond `2,304` convert to virtual crates). |

### Opening and Previewing

| Method | Return Type | Description |
|---|---|---|
| `openCrate(player, crateId, force, skipAnimation)` | `boolean` | Opens a crate for a player. When `force` is `true`, XaliCrates skips keys, costs, cooldowns, permissions, creative check, inventory check, `behavior.checkOpen`, concurrent-opening cap, and confirmation. When `force` is `false`, XaliCrates spends the player's virtual keys (and also checks `virtual.require-virtual-crate-and-key` when enabled). |
| `openPreview(player, crateId)` | `boolean` | Opens the crate's XaliMenu reward preview. |

### Plugin-Owned Extension Hooks

Hooks registered by another plugin are namespaced as `<pluginNameLower>:<name>` (if `name` already includes a namespace like `namespace:name`, that namespace is kept). They unregister automatically when your plugin disables, or when you call `unregisterAll(owner)`. For standalone extension jars that do not need a plugin wrapper, see [Extensions](Extensions).

| Method | Description |
|---|---|
| `registerAnimation(owner, name, factory)` | Registers a `CrateAnimationFactory`. |
| `registerEffect(owner, name, effect)` | Registers a `CrateEffect` for `effects.custom` and `tiers.<rarity>.custom`. |
| `registerAmbientEffect(owner, name, effect)` | Registers an `AmbientCrateEffect` for `ambient.custom`. |
| `registerBehavior(owner, name, behavior)` | Registers a `CrateBehavior` for `behaviors:`. |
| `unregisterAll(owner)` | Unregisters all hooks owned by `owner`. |
| `getRegisteredAnimations()` / `getRegisteredEffects()` / `getRegisteredAmbientEffects()` / `getRegisteredBehaviors()` | Returns registered namespaced IDs (`Set<String>`). |

## Immutable Snapshot Models

- **`CrateInfo`**: `id`, `displayName`, `enabled`, `multiCrate`, `requireKey`, `animation`, `cost`, `cooldownSeconds`, `rewards` (unmodifiable `List<RewardInfo>`).
- **`RewardInfo`**: `id`, `displayName`, `weight`, `probabilityPercent`, `rarity`, `guaranteed`, `fallbackOnly`, `getDisplayItem()` (returns a fresh copy).
- **`PlacedCrateInfo`**: `id`, `crateId`, `worldName`, `x`, `y`, `z`, `placedAt`, `expiresAt`, `getLocation()` (returns a fresh copy, or `null` if the world is unloaded).
- **`CrateRemoveReason`** (Java enum): `ADMIN_BREAK`, `SINGLE_USE`, `EXPIRED`, `COMMAND`, `API`, `OTHER`.

*(In Java, boolean properties use `get...()` getters — `getEnabled()`, `getMultiCrate()`, `getRequireKey()`, `getGuaranteed()`, and `getFallbackOnly()` — rather than `is...()`.)*

## Bukkit Events (15 Events)

All events live in `net.xalitoria.crates` and follow standard Bukkit listener rules.

| Event | Can Cancel? | Properties and Mutators |
|---|---|---|
| `CratePreOpenEvent` | **Yes** | `player`, `crateId`, `getLocation()`, `placedCrate`, `virtual`, `force`, `batch`. Mutable: `animation`, `skipAnimation`, `silent`, `cancelMessage`. Fires before key or money spending. |
| `KeyUseEvent` | **Yes** | `player`, `crateId`, `keyCrateId` (actual key ID for `accepted-keys`), `amount` (batch count), `virtual`. Fires right before keys are spent. |
| `CrateAnimationStartEvent` | No | `player`, `crateId`, `getLocation()`, `placedCrate`, `virtual`. Mutable: `animationId`, `skipAnimation`. Fires after payment, before the animation starts. |
| `CrateRewardRollEvent` | No | `player`, `crateId`, `getLocation()`, `placedCrate`, `virtual`, `batch`, `reroll`, `initialRewards` (unmodifiable). Mutators: `getRewardIds()` (mutable list), `setRewardIds(List<String>)`. |
| `CrateRerollEvent` | **Yes** | `player`, `crateId`, `attempt`, `maxRerolls`, `currency`, `currentRewards` (unmodifiable). Mutable: `cost`. Fires when clicking Reroll in the Claim/Reroll GUI. |
| `CrateRewardDeliverEvent` | **Yes** | `player`, `crateId`, `reward`, `wasFallback`, `linked`. Mutable: `suppressItems`, `suppressCommands`. Cancel to replace delivery completely. |
| `CrateEffectsPlayEvent` | **Yes** | `player`, `crateId`, `getLocation()`, `placedCrate`, `rewards` (unmodifiable), `rarity`, `preOpen`. Mutable: `silent`. Fires before `PRE_OPEN` or `OPEN` effects run. |
| `CrateOpenEvent` | No | `player`, `crateId`, `rewards` (unmodifiable), `openedCount`, `virtual`, `getLocation()`, `placedCrate`, `silent`, `deferred`. Fires after rewards are given or queued. |
| `KeyGiveEvent` | No | `playerUuid`, `crateId`, `amount`, `virtual`. Fires when physical or virtual keys are given. |
| `KeyTakeEvent` | No | `playerUuid`, `crateId`, `amount`, `virtual`. Fires when physical or virtual keys are taken. |
| `CratePlaceEvent` | **Yes** | `player` (`null` for non-player placement), `crateId`, `getLocation()`. Mutable: `expiresAt` (epoch millis; `0` = never). |
| `CrateRemoveEvent` | No | `player` (`null` if automated), `placedCrate`, `crateId`, `reason` (`CrateRemoveReason`). Fires after a placed crate is removed. |
| `CratePreviewOpenEvent` | **Yes** | `player`, `crateId`, `placedCrate`. Fires before opening a reward preview menu. |
| `LuckyChestSpawnEvent` | **Yes** | `player`, `crateId`, `block`, `getLocation()`. Fires before spawning a mining lucky chest. |
| `CrateReloadEvent` | No | `crateCount`, `animationCount`, `extensionCount`. Fires after `/xalicrates reload`. |

## Examples

### Kotlin

```kotlin
import net.xalitoria.crates.CratePreOpenEvent
import net.xalitoria.crates.CrateRewardRollEvent
import net.xalitoria.crates.XaliCratesApi
import org.bukkit.Bukkit
import org.bukkit.Particle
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
            // Schedule on the crate's region thread so particles are Folia-safe
            Bukkit.getRegionScheduler().run(this, loc) { _ ->
                loc.world?.spawnParticle(Particle.END_ROD, loc, 25, 0.4, 0.4, 0.4, 0.05)
            }
        }
    }

    fun awardVoteKeys(player: Player) {
        val crates = XaliCratesApi.find() ?: return
        crates.giveVirtualKeys(player.uniqueId, "vote", 2).thenAccept { newBalance ->
            player.scheduler.run(this, { _ ->
                player.sendMessage("You now have $newBalance vote keys.")
            }, null)
        }
    }

    @EventHandler
    fun onPreOpen(event: CratePreOpenEvent) {
        if (event.crateId == "vip" && !event.player.hasPermission("myplugin.vip")) {
            event.isCancelled = true
            event.cancelMessage = "&cVIP rank is required to open this crate."
        }
    }

    @EventHandler
    fun onRewardRoll(event: CrateRewardRollEvent) {
        if (!event.reroll && event.crateId == "mythic") {
            event.getRewardIds().add("bonus_tokens")
        }
    }
}
```

### Java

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

    public void awardVoteKeys(Player player) {
        XaliCratesApi api = XaliCratesApi.find();
        if (api == null) return;

        api.giveVirtualKeys(player.getUniqueId(), "vote", 2).thenAccept(newBalance ->
            player.getScheduler().run(this, task ->
                player.sendMessage("You now have " + newBalance + " vote keys."), null)
        );
    }

    public void openForPlayer(Player player) {
        XaliCratesApi api = XaliCratesApi.find();
        if (api == null) return;

        // Option 1: Open directly without requiring or spending a key (force = true)
        api.openCrate(player, "rare", true, false);
    }

    public void giveVirtualKeyAndOpen(Player player) {
        XaliCratesApi api = XaliCratesApi.find();
        if (api == null) return;

        // Option 2: Wait for a virtual key insert, then hop back to the player's Folia thread.
        // Do NOT call givePhysicalKeys(...) right before openCrate(..., false, false):
        // givePhysicalKeys runs asynchronously (the key won't exist yet), and when force is false
        // XaliCrates spends virtual keys (also checking virtual.require-virtual-crate-and-key).
        api.giveVirtualKeys(player.getUniqueId(), "rare", 1).thenAccept(newBalance ->
            player.getScheduler().run(this, task ->
                api.openCrate(player, "rare", false, false), null)
        );
    }

    @EventHandler
    public void onReroll(CrateRerollEvent event) {
        if (event.getPlayer().hasPermission("myplugin.half_reroll")) {
            event.setCost(event.getCost() * 0.5);
        }
    }
}
```

## Folia Thread Safety

- **Async database methods**: `getVirtualKeys`, `giveVirtualKeys`, `takeVirtualKeys`, `getVirtualCrates`, `giveVirtualCrates`, and `takeVirtualCrates` return `CompletableFuture<Integer>` that complete off the main thread. Hop back onto `player.getScheduler().run(...)` or `Bukkit.getRegionScheduler().run(...)` before touching players, inventories, entities, or blocks.
- **Player methods**: Call `givePhysicalKeys`, `givePhysicalCrates`, `openCrate`, and `openPreview` on the player's owning region thread.
- **Effects**: `CrateEffect.play` runs on the player's region thread, which can differ from the crate's region on Folia — schedule world particles or block edits via `Bukkit.getRegionScheduler().run(ctx.getPlugin(), loc, ...)`.
- **Ambient effects**: `AmbientCrateEffect.tick` runs on the placed crate's owning region thread. Schedule onto another region if you need to read distant chunks.
