# Extensions

XaliCrates can load standalone, hot-reloadable extension jars from `plugins/XaliCrates/extensions/*.jar`. Extensions do not need a `plugin.yml` or `paper-plugin.yml`. They can add custom animations, opening effects, ambient world effects, crate behaviors, and Bukkit event listeners.

## Project Setup

Depend on `net.xalitoria.crates:api:0.10.2` and Paper or Folia as `compileOnly` / `provided`. Never shade `net.xalitoria.crates:api`, Paper/Folia, or the Kotlin standard library into your extension jar.

### Gradle (Kotlin DSL)

**File:** `build.gradle.kts`
```kotlin
plugins {
    kotlin("jvm") version "2.5.0"
}

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://maven.xali.host/releases")
}

dependencies {
    compileOnly("net.xalitoria.crates:api:0.10.2")
    compileOnly("dev.folia:folia-api:26.3.build.31-stable") // or io.papermc.paper:paper-api
}
```

### Maven

**File:** `pom.xml`
```xml
<repositories>
    <repository>
        <id>papermc</id>
        <url>https://repo.papermc.io/repository/maven-public/</url>
    </repository>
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
    <dependency>
        <groupId>dev.folia</groupId>
        <artifactId>folia-api</artifactId>
        <version>26.3.build.31-stable</version>
        <scope>provided</scope>
    </dependency>
</dependencies>
```

## Subclassing `CrateExtension`

Extend `net.xalitoria.crates.CrateExtension` with a public no-arg constructor (or a Kotlin `object`).

### Kotlin

```kotlin
package com.example.cinematic

import net.xalitoria.crates.AmbientEffectContext
import net.xalitoria.crates.CrateExtension
import net.xalitoria.crates.CrateExtensionContext
import net.xalitoria.crates.CrateOpenEvent
import net.xalitoria.crates.EffectContext
import org.bukkit.Bukkit
import org.bukkit.Particle
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener

class CinematicExtension : CrateExtension() {
    override val identifier = "cinematic"
    override val author = "YourName"
    override val version = "1.0.0"

    override val requiredPlugins = listOf("PlaceholderAPI")
    override fun canRegister(): Boolean = true

    override fun register(context: CrateExtensionContext) {
        context.registerAnimation("meteor") { ctx -> MeteorAnimation(ctx) }
        context.registerEffect("beam") { ctx -> playBeam(ctx) }
        context.registerAmbientEffect("halo") { ctx -> tickHalo(ctx) }
        context.registerBehavior("pity", PityBehavior())
        context.registerListener(CinematicListener(context))
    }

    private fun playBeam(ctx: EffectContext) {
        if (ctx.isSilent) return
        val loc = ctx.getLocation().add(0.5, 1.0, 0.5)
        val count = ctx.settings["count"]?.toIntOrNull() ?: 30
        Bukkit.getRegionScheduler().run(ctx.plugin, loc) { _ ->
            loc.world?.spawnParticle(Particle.FIREWORK, loc, count, 0.3, 1.0, 0.3, 0.08)
        }
    }

    private fun tickHalo(ctx: AmbientEffectContext) {
        val radius = ctx.settings["radius"]?.toDoubleOrNull() ?: 1.1
        val angle = (ctx.step % 36) * (Math.PI / 18.0)
        val loc = ctx.getLocation().add(0.5 + Math.cos(angle) * radius, 1.3, 0.5 + Math.sin(angle) * radius)
        loc.world?.spawnParticle(Particle.END_ROD, loc, 1, 0.0, 0.0, 0.0, 0.0)
    }

    override fun onReload() {
        // Called during /xalicrates reload
    }

    override fun unregister() {
        // Clean up tasks, caches, or spawned entities
    }
}

class CinematicListener(private val context: CrateExtensionContext) : Listener {
    @EventHandler
    fun onOpen(event: CrateOpenEvent) {
        context.logger.info("${event.player.name} opened ${event.crateId}")
    }
}
```

### Java

```java
package com.example.cinematic;

import net.xalitoria.crates.AmbientEffectContext;
import net.xalitoria.crates.CrateExtension;
import net.xalitoria.crates.CrateExtensionContext;
import net.xalitoria.crates.CrateOpenEvent;
import net.xalitoria.crates.EffectContext;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

import java.util.List;

public final class CinematicExtension extends CrateExtension {
    @Override
    public String getIdentifier() {
        return "cinematic";
    }

    @Override
    public String getAuthor() {
        return "YourName";
    }

    @Override
    public String getVersion() {
        return "1.0.0";
    }

    @Override
    public List<String> getRequiredPlugins() {
        return List.of("PlaceholderAPI");
    }

    @Override
    public boolean canRegister() {
        return true;
    }

    @Override
    public void register(CrateExtensionContext context) {
        context.registerAnimation("meteor", MeteorAnimation::new);
        context.registerEffect("beam", this::playBeam);
        context.registerAmbientEffect("halo", this::tickHalo);
        context.registerBehavior("pity", new PityBehavior());
        context.registerListener(new CinematicListener(context));
    }

    private void playBeam(EffectContext ctx) {
        if (ctx.isSilent()) return;
        Location loc = ctx.getLocation().add(0.5, 1.0, 0.5);
        int count = Integer.parseInt(ctx.getSettings().getOrDefault("count", "30"));
        Bukkit.getRegionScheduler().run(ctx.getPlugin(), loc, task -> {
            if (loc.getWorld() != null) {
                loc.getWorld().spawnParticle(Particle.FIREWORK, loc, count, 0.3, 1.0, 0.3, 0.08);
            }
        });
    }

    private void tickHalo(AmbientEffectContext ctx) {
        double radius = Double.parseDouble(ctx.getSettings().getOrDefault("radius", "1.1"));
        double angle = (ctx.getStep() % 36) * (Math.PI / 18.0);
        Location loc = ctx.getLocation().add(
            0.5 + Math.cos(angle) * radius, 1.3, 0.5 + Math.sin(angle) * radius
        );
        if (loc.getWorld() != null) {
            loc.getWorld().spawnParticle(Particle.END_ROD, loc, 1, 0.0, 0.0, 0.0, 0.0);
        }
    }

    @Override
    public void onReload() {
        // Called during /xalicrates reload
    }

    @Override
    public void unregister() {
        // Clean up tasks, caches, or spawned entities
    }

    private record CinematicListener(CrateExtensionContext context) implements Listener {
        @EventHandler
        public void onOpen(CrateOpenEvent event) {
            context.getLogger().info(event.getPlayer().getName() + " opened " + event.getCrateId());
        }
    }
}
```

### Service File and Discovery Rules

You can list your extension class in a service file so XaliCrates finds it right away, or skip the file and let XaliCrates scan your jar automatically:

**File:** `src/main/resources/META-INF/services/net.xalitoria.crates.CrateExtension`
```text
com.example.cinematic.CinematicExtension
```

Key lifecycle rules:

- **Identifier format**: Must match `[a-z0-9][a-z0-9_-]*(?:\.[a-z0-9_-]+)*`. Duplicate identifiers across jars are rejected.
- **Namespacing**: Hooks registered through `CrateExtensionContext` become `<identifier>:<name>` (`<name>` allows lowercase letters, digits, `_`, `-`, `.`, and `/`).
- **Logger**: `context.logger` is named after your extension's identifier and forwards log lines to XaliCrates' logger.
- **Data directory**: `context.dataFolder` points to `plugins/XaliCrates/extensions/<identifier>/`.
- **Plugin dependencies**: If a plugin listed in `requiredPlugins` is not enabled yet, the extension stays `waiting for <plugins>` and registers automatically once it turns on. If that plugin later disables, the extension unregisters cleanly.
- **Class isolation**: Keep third-party plugin types out of your `CrateExtension` subclass's fields and method signatures (put them in helper classes created inside `register()`) so missing optional plugins never cause `NoClassDefFoundError`.

## Hook Implementations

### 1. Custom Animations (`CrateAnimationFactory` and `CrateAnimationSession`)

**Kotlin:**

```kotlin
import net.xalitoria.crates.AnimationContext
import net.xalitoria.crates.CrateAnimationSession
import org.bukkit.Bukkit
import org.bukkit.Particle
import org.bukkit.entity.Display
import org.bukkit.entity.ItemDisplay
import java.util.concurrent.atomic.AtomicReference

class MeteorAnimation(private val ctx: AnimationContext) : CrateAnimationSession() {
    private val display = AtomicReference<ItemDisplay?>(null)

    override fun start() {
        val rewards = ctx.rollOpening()
        val rewardIds = rewards.map { it.id }
        val primaryItem = rewards.firstOrNull()?.let { ctx.getRewardItem(it.id) }
        val loc = ctx.getLocation().add(0.5, 2.0, 0.5)
        val world = loc.world ?: return ctx.complete(rewardIds)

        val regions = Bukkit.getRegionScheduler()
        // Spawn and animate on the crate location's owning Folia region thread
        regions.run(ctx.plugin, loc) { _ ->
            if (ctx.isFinished()) return@run
            val spawned = world.spawn(loc, ItemDisplay::class.java) { d ->
                primaryItem?.let { d.setItemStack(it) }
                d.billboard = Display.Billboard.CENTER
                ctx.tagTemporaryEntity(d)
            }
            display.set(spawned)
            if (ctx.isFinished() && display.compareAndSet(spawned, null) && spawned.isValid) {
                spawned.remove()
            }
        }

        regions.runDelayed(ctx.plugin, loc, { _ ->
            if (!ctx.isFinished()) {
                world.spawnParticle(Particle.EXPLOSION, loc, 1)
                // Safe to call from any Folia region thread; delivery runs on the player's thread
                ctx.complete(rewardIds)
            }
        }, 40L)
    }

    override fun keepsPlacedBlockUntilComplete(): Boolean = true

    override fun onFinish(immediate: Boolean, deferred: Boolean) {
        val entity = display.getAndSet(null) ?: return
        entity.scheduler.run(ctx.plugin, { _ ->
            if (entity.isValid) entity.remove()
        }, null)
    }
}
```

**Java:**

```java
import net.xalitoria.crates.AnimationContext;
import net.xalitoria.crates.CrateAnimationSession;
import net.xalitoria.crates.RewardInfo;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

public final class MeteorAnimation extends CrateAnimationSession {
    private final AnimationContext ctx;
    private final AtomicReference<ItemDisplay> display = new AtomicReference<>();

    public MeteorAnimation(AnimationContext ctx) {
        this.ctx = ctx;
    }

    @Override
    public void start() {
        List<RewardInfo> rewards = ctx.rollOpening();
        List<String> rewardIds = rewards.stream().map(RewardInfo::getId).toList();
        ItemStack primaryItem = rewards.isEmpty() ? null : ctx.getRewardItem(rewards.getFirst().getId());
        Location loc = ctx.getLocation().add(0.5, 2.0, 0.5);
        World world = loc.getWorld();
        if (world == null) {
            ctx.complete(rewardIds);
            return;
        }

        // Spawn and animate on the crate location's owning Folia region thread
        Bukkit.getRegionScheduler().run(ctx.getPlugin(), loc, task -> {
            if (ctx.isFinished()) return;
            ItemDisplay spawned = world.spawn(loc, ItemDisplay.class, d -> {
                if (primaryItem != null) d.setItemStack(primaryItem);
                d.setBillboard(Display.Billboard.CENTER);
                ctx.tagTemporaryEntity(d);
            });
            display.set(spawned);
            if (ctx.isFinished() && display.compareAndSet(spawned, null) && spawned.isValid()) {
                spawned.remove();
            }
        });

        Bukkit.getRegionScheduler().runDelayed(ctx.getPlugin(), loc, task -> {
            if (!ctx.isFinished()) {
                world.spawnParticle(Particle.EXPLOSION, loc, 1);
                // Safe to call from any Folia region thread; delivery runs on the player's thread
                ctx.complete(rewardIds);
            }
        }, 40L);
    }

    @Override
    public boolean keepsPlacedBlockUntilComplete() {
        return true;
    }

    @Override
    public void onFinish(boolean immediate, boolean deferred) {
        ItemDisplay entity = display.getAndSet(null);
        if (entity == null) return;
        entity.getScheduler().run(ctx.getPlugin(), task -> {
            if (entity.isValid()) entity.remove();
        }, null);
    }
}
```

> [!NOTE]
> `start()` runs on the player's region thread, which may differ from the placed crate's region on Folia (or the player may walk away or teleport mid-animation). Always build player-specific display items (`getRewardItem`) on the player's thread, spawn or edit world blocks/particles through `Bukkit.getRegionScheduler()`, and remove spawned entities on their own `entity.getScheduler()`.

Useful `AnimationContext` methods:

- **Rolling**: `rollReward()`, `rollReward(excludeIds)`, `rollOpening()`, `getEligibleRewards()`, `getRewardItem(rewardId)`.
- **Guarded GUIs**: `createGuardedInventory(size, title)`, `markGuiItem(item)`, `updateInventoryTitle(title)` (in-place update), plus session callbacks `onInventoryClick(slot)` and `onInventoryClose(player)` (return `true` to allow closing or skipping).
- **Crash cleanup**: Call `tagTemporaryEntity(entity)` on every temporary entity so leftover entities are swept automatically after a crash or restart.

#### Animation Completion Rules

Always guard delayed tasks with `isFinished()` and clean up spawned entities or tasks in `onFinish(immediate, deferred)`. How XaliCrates handles rewards when an animation finishes depends on how you rolled and completed it:

| How You Rolled and Completed | What XaliCrates Awards |
|---|---|
| Called `ctx.rollOpening()` and passed non-empty reward IDs to `ctx.complete(rewardIds)` | Awards those exact rewards once. XaliCrates does **not** re-roll base/bonus chances or add guaranteed rewards a second time (prevents double-granting). |
| Called `ctx.rollReward()` (or passed an empty list to `ctx.complete(...)`) | Tops up any remaining base rolls, bonus rolls, and guaranteed rewards automatically. |
| Called `ctx.completeWithRolled()` | Uses whatever rewards XaliCrates rolled for the opening. |
| Animation interrupted early (player disconnects, skips, or server stops) | Calls `onFinish(...)` and tops up any missing base, bonus, and guaranteed rewards safely. |

### 2. Custom Effects (`CrateEffect`)

Triggered from `effects.custom` or `tiers.<rarity>.custom` (`PRE_OPEN` or `OPEN`). Because `play(...)` runs on the player's region thread, schedule world particles on the crate location's Folia region thread:

**Kotlin:**

```kotlin
context.registerEffect("beam") { ctx ->
    if (ctx.isSilent) return@registerEffect
    val loc = ctx.getLocation().add(0.5, 1.0, 0.5)
    val count = ctx.settings["count"]?.toIntOrNull() ?: 30
    org.bukkit.Bukkit.getRegionScheduler().run(ctx.plugin, loc) { _ ->
        loc.world?.spawnParticle(org.bukkit.Particle.FIREWORK, loc, count, 0.3, 1.0, 0.3, 0.08)
    }
}
```

**Java:**

```java
context.registerEffect("beam", ctx -> {
    if (ctx.isSilent()) return;
    org.bukkit.Location loc = ctx.getLocation().add(0.5, 1.0, 0.5);
    int count = Integer.parseInt(ctx.getSettings().getOrDefault("count", "30"));
    org.bukkit.Bukkit.getRegionScheduler().run(ctx.getPlugin(), loc, task -> {
        if (loc.getWorld() != null) {
            loc.getWorld().spawnParticle(org.bukkit.Particle.FIREWORK, loc, count, 0.3, 1.0, 0.3, 0.08);
        }
    });
});
```

### 3. Ambient World Effects (`AmbientCrateEffect`)

Runs on the placed crate's owning region thread every `particles.tick-interval` ticks while players are nearby:

**Kotlin:**

```kotlin
context.registerAmbientEffect("halo") { ctx ->
    val radius = ctx.settings["radius"]?.toDoubleOrNull() ?: 1.1
    val angle = (ctx.step % 36) * (Math.PI / 18.0)
    val loc = ctx.getLocation().add(0.5 + Math.cos(angle) * radius, 1.3, 0.5 + Math.sin(angle) * radius)
    loc.world?.spawnParticle(org.bukkit.Particle.END_ROD, loc, 1, 0.0, 0.0, 0.0, 0.0)
}
```

**Java:**

```java
context.registerAmbientEffect("halo", ctx -> {
    double radius = Double.parseDouble(ctx.getSettings().getOrDefault("radius", "1.1"));
    double angle = (ctx.getStep() % 36) * (Math.PI / 18.0);
    org.bukkit.Location loc = ctx.getLocation().add(
        0.5 + Math.cos(angle) * radius, 1.3, 0.5 + Math.sin(angle) * radius
    );
    if (loc.getWorld() != null) {
        loc.getWorld().spawnParticle(org.bukkit.Particle.END_ROD, loc, 1, 0.0, 0.0, 0.0, 0.0);
    }
});
```

### 4. Custom Crate Behaviors (`CrateBehavior`)

**Kotlin:**

```kotlin
import net.xalitoria.crates.BehaviorCompleteContext
import net.xalitoria.crates.BehaviorOpenContext
import net.xalitoria.crates.BehaviorResult
import net.xalitoria.crates.BehaviorRollContext
import net.xalitoria.crates.CrateBehavior
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class PityBehavior : CrateBehavior() {
    private val misses = ConcurrentHashMap<UUID, Int>()

    override fun checkOpen(context: BehaviorOpenContext): BehaviorResult {
        val minLevel = context.settings["min-level"]?.toIntOrNull() ?: 0
        if (context.player.level < minLevel && !context.isForce) {
            return BehaviorResult.deny("&cLevel $minLevel is required to open this crate.")
        }
        return BehaviorResult.allow()
    }

    override fun modifyWeight(context: BehaviorRollContext): Double {
        val targetRarity = context.settings["target-rarity"] ?: return context.currentWeight
        if (!context.rarity.equals(targetRarity, ignoreCase = true)) return context.currentWeight
        val playerId = context.playerId ?: return context.currentWeight
        val threshold = context.settings["threshold"]?.toIntOrNull() ?: 25
        val count = misses[playerId] ?: 0
        return if (count >= threshold) context.currentWeight * 5.0 else context.currentWeight
    }

    override fun onOpenComplete(context: BehaviorCompleteContext) {
        val targetRarity = context.settings["target-rarity"] ?: return
        val wonTarget = context.rewards.any { it.rarity.equals(targetRarity, ignoreCase = true) }
        val id = context.player.uniqueId
        if (wonTarget) misses.remove(id) else misses.merge(id, context.openedCount, Int::plus)
    }
}
```

**Java:**

```java
import net.xalitoria.crates.BehaviorCompleteContext;
import net.xalitoria.crates.BehaviorOpenContext;
import net.xalitoria.crates.BehaviorResult;
import net.xalitoria.crates.BehaviorRollContext;
import net.xalitoria.crates.CrateBehavior;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class PityBehavior extends CrateBehavior {
    private final ConcurrentHashMap<UUID, Integer> misses = new ConcurrentHashMap<>();

    @Override
    public BehaviorResult checkOpen(BehaviorOpenContext context) {
        int minLevel = Integer.parseInt(context.getSettings().getOrDefault("min-level", "0"));
        if (context.getPlayer().getLevel() < minLevel && !context.isForce()) {
            return BehaviorResult.deny("&cLevel " + minLevel + " is required to open this crate.");
        }
        return BehaviorResult.allow();
    }

    @Override
    public double modifyWeight(BehaviorRollContext context) {
        String targetRarity = context.getSettings().get("target-rarity");
        if (targetRarity == null || !context.getRarity().equalsIgnoreCase(targetRarity)) {
            return context.getCurrentWeight();
        }
        UUID playerId = context.getPlayerId();
        if (playerId == null) return context.getCurrentWeight();
        int threshold = Integer.parseInt(context.getSettings().getOrDefault("threshold", "25"));
        int count = misses.getOrDefault(playerId, 0);
        return count >= threshold ? context.getCurrentWeight() * 5.0 : context.getCurrentWeight();
    }

    @Override
    public void onOpenComplete(BehaviorCompleteContext context) {
        String targetRarity = context.getSettings().get("target-rarity");
        if (targetRarity == null) return;
        boolean wonTarget = context.getRewards().stream()
            .anyMatch(r -> r.getRarity().equalsIgnoreCase(targetRarity));
        UUID id = context.getPlayer().getUniqueId();
        if (wonTarget) {
            misses.remove(id);
        } else {
            misses.merge(id, context.getOpenedCount(), Integer::sum);
        }
    }
}
```

All `CrateBehavior` callbacks: `checkOpen`, `onInteract` (return `true` to handle the click yourself), `modifyWeight`, `onPreOpen`, `onRewardDeliver` (return `true` to replace default delivery), `onOpenComplete`, `onPlace`, and `onRemove`.

## Wiring Extensions in YAML

**File:** `plugins/XaliCrates/crates/mythic.yml`
```yaml
opening:
  # Use directly or point to an animations/<preset>.yml (type: EXTENSION)
  animation: "cinematic:meteor"
  animation-settings:
    height: "14"

effects:
  custom:
    - type: "cinematic:beam"
      phase: PRE_OPEN
      settings:
        count: "40"

ambient:
  custom:
    - type: "cinematic:halo"
      settings:
        radius: "1.2"

behaviors:
  - type: "cinematic:pity"
    settings:
      min-level: "10"
      target-rarity: "mythic"
      threshold: "25"
```

See [Extension Animation Presets](Animations-and-Effects#extension-animation-presets) for reusable presets, or [Public API](Public-API) to register hooks from a normal Bukkit plugin.

## Managing Extensions In-Game

Requires `xalicrates.admin`:

| Command | What It Does |
|---|---|
| `/xalicrates extensions` or `/xalicrates extensions list` | Lists every extension jar with its state (`registered`, `waiting for ...`, `skipped`, `failed: ...`) and any load error. |
| `/xalicrates extensions info <id>` | Shows version, author, state, and all animations, effects, ambient effects, and behaviors registered by that extension. |
| `/xalicrates extensions reload` | Unloads all extensions, rescans `plugins/XaliCrates/extensions/*.jar`, and reloads them without restarting the server. |
