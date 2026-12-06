# XaliCrates Public API

`crates/api` (`net.xalitoria.crates`) exposes only JDK and Bukkit types via Bukkit's `ServicesManager`.

```kotlin
val crates = XaliCratesApi.find() ?: return

// Grant virtual keys asynchronously
crates.giveVirtualKeys(player.uniqueId, "vote", 2).thenAccept { newBalance ->
    // updated balance
}

// Issue serialized physical keys (overflow converts according to config)
crates.givePhysicalKeys(player, "rare", 1)

// Open a crate programmatically
crates.openCrate(player, "rare", force = false, skipAnimation = false)
```

## Events

- `CratePreOpenEvent` (cancellable)
- `CrateOpenEvent`
- `KeyGiveEvent`
- `KeyUseEvent` (cancellable)
- `LuckyChestSpawnEvent` (cancellable)
