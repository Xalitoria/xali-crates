# Troubleshooting

Quick answers and fixes for common XaliCrates problems on Paper and Folia.

> [!TIP]
> For database, key, or Folia issues, run `/xalicrates debug on` briefly (or set `debug: true` in `plugins/XaliCrates/config.yml`) before checking `logs/latest.log` or opening a ticket on [GitHub Issues](https://github.com/Xalitoria/xali-crates/issues).

## XaliMenu

### Plugin Fails to Start or Menus Do Not Open

**Why this happens:** XaliMenu is missing or older than `0.8.0`.

**How to fix it:** Install [XaliMenu](https://wiki.xalitoria.com/xali-menu/) `0.8.0` or newer into `plugins/` and restart your server. See [Installation](Installation).

### `/xalicrates` Prints a Usage Line Instead of Opening

**Why this happens:** The menu configured at `menus.crates` (default `xalicrates:crates`) asks for `args = [...]`. Because `/xalicrates` passes no arguments, XaliMenu refuses to open it.

**How to fix it:** Remove `args` from your crates hub `.conf` file, or restore the default menu:

```text
/xalicrates menus reset crates
```

### Legacy Menus Warning on Startup

**Why this happens:** An older version of XaliCrates generated `crates.conf`, `crates-multi.conf`, `crates-preview.conf`, `crates-keys.conf`, and `crates-history.conf` in `plugins/XaliMenu/menus/` using an older layout format.

**How to fix it:** Delete those old files from `plugins/XaliMenu/menus/` — XaliCrates now keeps its menus in `plugins/XaliCrates/menus/` under `xalicrates:*`. If you use a custom menu, update it to XaliMenu's `matrix` format and point `menus.*` in `config.yml` to it.

## Physical Keys, Anti-Dupe, and Overflow

### Physical Keys Do Not Stack

**Why this happens:** This is intentional. Each physical key stores its own unique tracked ID so players cannot dupe or reuse rolled-back keys.

**How to fix it:** Give virtual keys (`virtual`) for bulk rewards, or let players convert between virtual and physical keys:

```text
/xalicrates deposit
/xalicrates claim mythic 1
```

### "Copied / Forged / Revoked Key" Alerts or Keys Rejected

**Why this happens:** The key's serial ID was already used, canceled with `/xalicrates revoke`, or middle-click cloned in Creative mode. It can also happen for display-only items or old keys created before serial tracking existed (`keys.accept-untracked: false`).

**How to fix it:**

1. Inspect the key in your hand or look up its 8-character ID prefix:

   ```text
   /xalicrates lookup
   /xalicrates lookup key a1b2c3d4
   ```

2. Never give players items created by `XaliCratesApi.createKeyItem(...)` or XaliMenu's `xalicrates:key/<id>` item source — those are display-only. Always use `/xalicrates give` or `XaliCratesApi.givePhysicalKeys(...)`.
3. If you upgraded from `0.8` or earlier with old tagged keys still in player chests, turn on `accept-untracked` briefly, then turn it back off once those keys are spent:

   **File:** `plugins/XaliCrates/config.yml`
   ```yaml
   keys:
     accept-untracked: true
   ```

### Inventory Full When Receiving Keys or Rewards

**Why this happens:** The player does not have enough empty inventory slots for physical keys or reward items.

**How to fix it:**

- **For keys**: Keep `keys.virtual-on-full-inventory: true` (the default) so extra keys automatically become virtual keys.
- **For rewards**: Install [XaliRedeem](https://wiki.xalitoria.com/xali-redeem/) and enable overflow storage in `config.yml` (or per crate under `opening.full-inventory`):

  **File:** `plugins/XaliCrates/config.yml`
  ```yaml
  crates:
    full-inventory: REDEEM # REDEEM, DROP, or DENY
    required-slots: 1
  redeem:
    enabled: true
  ```

### Dropped Protected Keys Still Disappear

**Why this happens:** Ground-clearing plugins (such as ClearLag) remove dropped items directly without firing damage or despawn events.

**How to fix it:** Exclude crate key and crate item materials (or tagged items) inside that cleaner plugin's config.

## Holograms and Custom Furniture

### Holograms Are Too High/Low or Do Not Update per Player

**Why this happens:** Different hologram plugins space lines differently from Paper's built-in text displays. Also, only packet-based hologram providers (`PACKETEVENTS` and `PROTOCOLLIB`) show different `{player_...}` and PlaceholderAPI values for each viewer.

**How to fix it:** Adjust `holograms.offset` in `config.yml` or `hologram.offset` per crate. For per-player placeholders, switch to a packet provider:

**File:** `plugins/XaliCrates/config.yml`
```yaml
holograms:
  provider: PACKETEVENTS # or PROTOCOLLIB
  offset: 0.0
  refresh-ticks: 20
```

*(CMI saves holograms to disk; XaliCrates automatically cleans up old `xalicrates_*` holograms on startup and clean shutdown.)*

### Nexo / ItemsAdder Furniture Crate Stops Responding or Turns Into a Vanilla Chest

**Why this happens:** Nexo or ItemsAdder was not enabled when XaliCrates loaded, or a vanilla chest was placed manually on top of custom furniture.

**How to fix it:**

1. Run `/xalicrates errors` and make sure there are no `plugin is off` warnings.
2. Look at any hitbox on the placed furniture and run `/xalicrates set <crate>`. XaliCrates links to the base furniture so every hitbox opens or previews the crate.
3. Keep `crates.keep-block-consistent: true` — it restores vanilla crate blocks without overwriting custom furniture, custom blocks, or custom player heads.

## Web Editor and Relay

### Web Editor Saves Go to `/xalicrates edits` Instead of Applying Directly

**Why this happens:** The link came from `/xalicrates share` (which always holds edits for approval), or your browser IP did not match `editor.verify-ip` (`admin` or `owner`). A VPN, a reverse proxy, or an internet provider sharing one IP across many homes (CGNAT) can change your IP. Under `admin` or `owner`, saves are also held if any online non-admin shares that IP — and `owner` always holds sessions started from console.

**How to fix it:**

- Review and apply held edits in-game:

  ```text
  /xalicrates edits
  /xalicrates edits inspect <id>
  /xalicrates edits apply <id>
  ```

- If you use direct HTTP mode (`editor.enabled: true`) behind Caddy or Nginx, enable `trust-proxy: true`. The proxy must connect from a loopback address such as `127.0.0.1` (a non-loopback Docker bridge will not match). If your proxy also sits behind Cloudflare, enable **both** `trust-proxy: true` and `trust-cloudflare: true`:

  **File:** `plugins/XaliCrates/config.yml`
  ```yaml
  editor:
    enabled: true
    trust-proxy: true
    # Requires trust-proxy: true as well when behind Cloudflare
    trust-cloudflare: true
  ```

- If you use the default encrypted relay, make sure `editor.relay.trust-ip: true` is still enabled.

### Encrypted Relay Fails to Connect

**Why this happens:** Your server's firewall or container network is blocking outbound HTTPS connections to `https://crate.xali.to/relay`.

**How to fix it:** Allow outbound HTTPS to `crate.xali.to`, or switch to direct HTTP mode (`editor.enabled: true` with `editor.public-url`) behind Caddy or Nginx. See [Web Editor and Migration](Web-Editor-and-Migration).

## Migration

### Old Physical Keys Stop Working After Migrating

**Why this happens:** Keys from SpecializedCrates, CrazyCrates, or ExcellentCrates do not carry XaliCrates' hidden item tag (PDC) or tracked serial IDs.

**How to fix it:** Temporarily turn off hidden-tag checks in `config.yml` while players spend their old keys (or swap them with `/xalicrates give`). Once done, set `require-pdc-tag: true` again to restore anti-dupe protection:

**File:** `plugins/XaliCrates/config.yml`
```yaml
keys:
  require-pdc-tag: false
  require-lore: true
  require-enchants: false
```

### Migrated Crate Shows an `item.nbt` Warning

**Why this happens:** Old raw item data (NBT) strings from your previous plugin are kept under `item.nbt` as a reminder only. XaliCrates does not apply old raw NBT directly.

**How to fix it:** Rebuild the item in-game, assign it to the reward in `/xalicrates editor`, and delete the leftover `nbt:` line.

## Extensions

### Extension Stays `waiting` in `/xalicrates extensions`

**Why this happens:** One or more plugins listed in the extension's required-plugins list (`CrateExtension.requiredPlugins`) are not enabled yet.

**How to fix it:** Install and enable the missing plugin. The extension registers automatically once it loads.

### Extension Fails with `NoClassDefFoundError` or `LinkageError`

**Why this happens:** The extension jar bundled a duplicate copy of `xali-crates-api`, Paper/Folia, or the Kotlin standard library (causing a class conflict). It can also happen if the extension's main class uses classes from an uninstalled plugin directly.

**How to fix it:** Mark `net.xalitoria.crates:api`, Paper/Folia, and Kotlin as `compileOnly` / `provided`, and keep optional plugin classes inside helper classes created only inside `register()`. See [Extensions](Extensions).

### Extension Jar Says "No Class That Extends CrateExtension"

**Why this happens:** The extension class is abstract, lacks a public no-arg constructor, or `META-INF/services/net.xalitoria.crates.CrateExtension` has a typo.

**How to fix it:** Fix the class or service file, rebuild the jar, and run:

```text
/xalicrates extensions reload
```

## Configuration Errors and Reload Safety

### A Broken Crate File Fails to Load on `/xalicrates reload`

**Why this happens:** A YAML syntax error, invalid key name, or missing required value stopped the file from loading. To protect players, XaliCrates keeps the last working version of a broken **crate** active in memory until you fix it (broken **animations** are dropped until fixed).

**How to fix it:** Inspect exact file and line errors with:

```text
/xalicrates errors
/xalicrates info <crate>
```

See [Configuration](Configuration) for the full list of validation warnings.
