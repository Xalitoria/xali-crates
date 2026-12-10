# Troubleshooting

Common XaliCrates issues and their fixes on Paper and Folia.

---

## XaliMenu

### Plugin fails to start or menus do not open
- **Cause**: XaliMenu is missing or older than `0.8.0`.
- **Fix**: Install XaliMenu `0.8.0` or newer into `plugins/` and restart. See [Installation](Installation).

### `/xalicrates` prints a usage line instead of opening
- **Cause**: The menu configured at `menus.crates` (default `xalicrates:crates`) declares `args = [...]`. `/xalicrates` passes no arguments, so XaliMenu rejects it.
- **Fix**: Remove `args` from the crates hub `.conf` file, or restore the default menu:
  ```text
  /xalicrates menus reset crates
  ```

### Legacy menus warning on startup
- **Cause**: An earlier version generated `crates.conf`, `crates-multi.conf`, `crates-preview.conf`, `crates-keys.conf`, and `crates-history.conf` in `plugins/XaliMenu/menus/` using the old `layout`/`legend` syntax.
- **Fix**: Delete those files from `plugins/XaliMenu/menus/` (XaliCrates now uses `plugins/XaliCrates/menus/` under `xalicrates:*`), or convert any customized menu to XaliMenu's `matrix` syntax and point `config.yml` `menus.*` to it.

---

## Physical Keys, Anti-Dupe, and Overflow

### Physical keys do not stack
- **Cause**: Expected behavior. Each physical key stores a unique database serial (`max-stack-size = 1`) to block duplication and rollback reuse.
- **Fix**: Issue virtual keys (`virtual`), or let players store and withdraw keys via:
  ```text
  /xalicrates deposit
  /xalicrates claim mythic 1
  ```

### "Copied / Forged / Revoked Key" alerts or keys rejected
- **Cause**: The serial was already spent, revoked via `/xalicrates revoke`, cloned in Creative mode, generated as a display-only item, or issued before serial tracking (`keys.accept-untracked: false`).
- **Fix**:
  1. Inspect the key in your hand or by its 8-character serial prefix:
     ```text
     /xalicrates lookup
     /xalicrates lookup key a1b2c3d4
     ```
  2. Never use `XaliCratesApi.createKeyItem(...)` or XaliMenu's `xalicrates:key/<id>` item source for usable keys — both create display-only items without serials. Use `/xalicrates give` or `XaliCratesApi.givePhysicalKeys(...)`.
  3. When upgrading from `0.8` or earlier with old PDC-tagged keys in circulation, temporarily enable untracked keys in `config.yml`, then disable again once spent:

     **File:** `plugins/XaliCrates/config.yml`
     ```yaml
     keys:
       accept-untracked: true
     ```

### Inventory full when receiving keys or rewards
- **Cause**: Insufficient free inventory slots for physical keys or reward items.
- **Fix**:
  - **Keys**: Keep `keys.virtual-on-full-inventory: true` (default) so overflow keys become virtual keys.
  - **Rewards**: Install **XaliRedeem** and configure overflow handling in `config.yml` (or per crate under `opening.full-inventory`):

    **File:** `plugins/XaliCrates/config.yml`
    ```yaml
    crates:
      full-inventory: REDEEM # REDEEM, DROP, or DENY
      required-slots: 1
    redeem:
      enabled: true
    ```

### Dropped protected keys still disappear
- **Cause**: Third-party entity-clearing plugins (such as ClearLag) remove ground items directly without firing damage or despawn events.
- **Fix**: Exclude crate key and crate item materials (or PDC/NBT items) in that plugin's configuration.

---

## Holograms and Custom Furniture

### Holograms are misaligned or do not update per player
- **Cause**: Hologram plugins space lines differently from Paper's `TextDisplay`. Only packet-based providers (`PACKETEVENTS`, `PROTOCOLLIB`) render `{player_...}` and PlaceholderAPI values per viewer.
- **Fix**: Adjust `holograms.offset` in `config.yml` or `hologram.offset` per crate. For per-viewer placeholders, select a packet provider:

  **File:** `plugins/XaliCrates/config.yml`
  ```yaml
  holograms:
    provider: PACKETEVENTS # or PROTOCOLLIB
    offset: 0.0
    refresh-ticks: 20
  ```
  *(CMI persists holograms to disk; XaliCrates removes stale `xalicrates_*` holograms on startup and clean shutdown.)*

### Nexo / ItemsAdder furniture crate does not respond or reverts to a vanilla chest
- **Cause**: The furniture plugin was not enabled when XaliCrates loaded, or a vanilla chest was placed manually over custom furniture.
- **Fix**:
  1. Run `/xalicrates errors` and confirm there are no `plugin is off` warnings.
  2. Look at any barrier or entity hitbox of the placed furniture and run `/xalicrates set <crate>`. XaliCrates anchors to the base entity so every hitbox opens or previews the crate.
  3. Keep `crates.keep-block-consistent: true` — it restores vanilla crate blocks without overwriting custom furniture, custom blocks, or custom player heads.

---

## Web Editor and Relay

### Web editor saves go to `/xalicrates edits` instead of applying directly
- **Cause**: The session was created with `/xalicrates share` (which always holds edits), or the browser IP does not match `editor.verify-ip` (`admin` or `owner`) due to a VPN, CGNAT, or reverse proxy.
- **Fix**:
  - Inspect and apply held edits in-game:
    ```text
    /xalicrates edits
    /xalicrates edits inspect <id>
    /xalicrates edits apply <id>
    ```
  - For direct HTTP (`editor.enabled: true`) behind Nginx/Caddy or Cloudflare, enable IP forwarding:

    **File:** `plugins/XaliCrates/config.yml`
    ```yaml
    editor:
      enabled: true
      trust-proxy: true # Or trust-cloudflare: true behind Cloudflare
    ```
  - For the encrypted relay, ensure `editor.relay.trust-ip: true` (default).

### Encrypted relay fails to connect
- **Cause**: Outbound HTTPS from the Minecraft server to `https://crate.xali.to/relay` is blocked by a firewall or container network policy.
- **Fix**: Allow outbound HTTPS to `crate.xali.to`, or enable direct HTTP mode (`editor.enabled: true` with `editor.public-url`) behind a reverse proxy. See [Web Editor and Migration](Web-Editor-and-Migration).

---

## Migration

### Old physical keys do not work after migrating
- **Cause**: Keys from SpecializedCrates, CrazyCrates, or ExcellentCrates lack XaliCrates PDC tags and database serials.
- **Fix**: Temporarily disable PDC checks in `config.yml` during transition (or exchange old keys via `/xalicrates give`), then set `require-pdc-tag: true` again to restore anti-dupe protection:

  **File:** `plugins/XaliCrates/config.yml`
  ```yaml
  keys:
    require-pdc-tag: false
    require-lore: true
    require-enchants: false
  ```

### Migrated crate reports an `item.nbt` warning
- **Cause**: Legacy NBT strings are preserved under `item.nbt` for reference only; XaliCrates does not apply raw legacy NBT directly.
- **Fix**: Recreate the item in-game, assign it to the reward via `/xalicrates editor` (storing Paper `data` Base64 item bytes), and remove the `nbt:` line.

---

## Extensions

### Extension stays `Waiting` in `/xalicrates extensions`
- **Cause**: One or more plugins listed in `CrateExtension.requiredPlugins` are not enabled.
- **Fix**: Install and enable the missing plugin; the extension registers automatically once enabled.

### Extension fails with `NoClassDefFoundError` or `LinkageError`
- **Cause**: The jar shaded `xali-crates-api`, Paper/Folia, or Kotlin stdlib, or the `CrateExtension` subclass references uninstalled third-party plugin types in its fields or method signatures.
- **Fix**: Mark `net.xalitoria.crates:api`, Paper/Folia, and Kotlin as `compileOnly`, and isolate third-party plugin references inside helper classes instantiated only in `register()`. See [Extensions](Extensions).

### Extension jar reports "no class that extends CrateExtension"
- **Cause**: The class is abstract, lacks a public no-arg constructor (or Kotlin `object`), or `META-INF/services/net.xalitoria.crates.CrateExtension` contains a misspelled class name.
- **Fix**: Fix the class declaration or service file, rebuild the jar, and run:
  ```text
  /xalicrates extensions reload
  ```

---

## Configuration Errors and Reload Safety

On `/xalicrates reload`, XaliCrates keeps the previous valid version of any broken crate or animation active in memory so players are not disrupted. Inspect problems with:

```text
/xalicrates errors
/xalicrates info <crate>
```

For database or Folia threading issues, enable debug logging temporarily before reviewing `logs/latest.log` and filing a report at [GitHub Issues](https://github.com/Xalitoria/xali-crates/issues):

```text
/xalicrates debug on
```

See [Configuration](Configuration) for the full list of validation checks.
