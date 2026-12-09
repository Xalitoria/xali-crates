# Troubleshooting

Common issues and solutions when running XaliCrates on Paper and Folia.

---

## XaliMenu Issues

### Plugin Fails to Start or Menus Do Not Open
- **Cause**: XaliMenu is missing or older than `0.8.0`.
- **Fix**: Install XaliMenu `0.8.0` or newer in `plugins/` and restart the server.

### `/xalicrates` Refuses to Open with a Usage Line
- **Cause**: The menu configured at `menus.crates` (default `xalicrates:crates`) declares `args = [...]` in its `.conf` file. `/xalicrates` opens the hub with no arguments, and XaliMenu rejects menus missing required arguments.
- **Fix**: Remove `args` from your crates hub menu, or run `/xalicrates menus reset crates` to restore the shipped `crates.conf`.

### Legacy Menus Warning on Startup
- **Cause**: An earlier version of XaliCrates generated `crates.conf`, `crates-multi.conf`, `crates-preview.conf`, `crates-keys.conf`, and `crates-history.conf` inside `plugins/XaliMenu/menus/` using the old `layout`/`legend` syntax.
- **Fix**: Delete those unused files from `plugins/XaliMenu/menus/` (XaliCrates now uses `plugins/XaliCrates/menus/` under the `xalicrates:` namespace), or update any custom menu you want to keep to XaliMenu's `matrix` syntax and point `config.yml` `menus.*` to it.

---

## Physical Keys, Anti-Dupe, and Overflow

### Physical Keys Do Not Stack
- **Explanation**: Expected behavior. Every physical key stores a unique database serial (`max-stack-size = 1`) so duplicated or rolled-back keys cannot be reused.
- **Workaround**: Give players virtual keys (`virtual`), or let players store physical keys with `/xalicrates deposit` and withdraw as needed with `/xalicrates claim`.

### "Copied / Forged / Revoked Key" Alerts or Keys Rejected
- **Cause**: The key's serial was already consumed, manually revoked (`/xalicrates revoke`), edited/cloned in Creative mode, or generated before serial tracking (`keys.accept-untracked: false`).
- **Fix**:
  - Run `/xalicrates lookup` while holding the key (or `/xalicrates lookup key <8-char-serial>`) to see who it was issued to and who used it.
  - Note that `XaliCratesApi.createKeyItem(...)` and the `xalicrates:key/<id>` XaliMenu item source create **display-only** items without serials. Always use `/xalicrates give` or `XaliCratesApi.givePhysicalKeys(...)` to issue usable keys.
  - If upgrading from `0.8` or earlier with old PDC-tagged keys still in circulation, temporarily set `keys.accept-untracked: true` until they are used, then turn it back off.

### Inventory Full When Receiving Keys or Rewards
- **Keys**: Set `keys.virtual-on-full-inventory: true` (default) so excess physical keys automatically become virtual keys.
- **Rewards**: Install **XaliRedeem**, verify `redeem.enabled: true`, and set `crates.full-inventory: REDEEM` (or per crate under `opening.full-inventory`). If XaliRedeem is not installed, `DROP` drops overflow at the player's feet and `DENY` requires `required-slots` empty slots before opening.

### Dropped Protected Keys Still Disappear
- **Cause**: A third-party entity-clearing plugin (such as ClearLag) removes ground item entities directly without firing damage or despawn events.
- **Fix**: Exclude your key and crate item materials (or NBT/PDC items) from that plugin's clear task.

---

## Holograms and Custom Furniture

### Holograms Sit Too High, Too Low, or Do Not Update Per Player
- **Height**: Hologram plugins (`DecentHolograms`, `CMI`, `HolographicDisplays`) space lines differently from `TextDisplay` entities. Adjust `holograms.offset` globally in `config.yml` or `hologram.offset` per crate.
- **Per-player placeholders**: Only packet-based providers (`PACKETEVENTS` and `PROTOCOLLIB`) render per-viewer `{player_...}` and PlaceholderAPI values individually. Set `holograms.provider: PACKETEVENTS` (or `PROTOCOLLIB`) if you want per-viewer key counts on holograms.
- **Stale CMI holograms**: CMI persists holograms to disk; XaliCrates removes leftover `xalicrates_*` holograms on startup and clean shutdown.

### Nexo / ItemsAdder Furniture Crate Does Not Respond or Turns Into a Vanilla Chest
- **Fix**:
  - Look at any barrier or entity hitbox of the placed furniture and run `/xalicrates set <crate>`. XaliCrates anchors to the furniture's base entity so every hitbox opens or previews the crate.
  - Confirm the Nexo or ItemsAdder plugin is enabled before XaliCrates (check `/xalicrates errors` for `plugin is off` warnings).
  - Never manually place vanilla chests over custom furniture IDs; `crates.keep-block-consistent: true` respects custom furniture, custom blocks, and custom player heads without overwriting them.

---

## Web Editor and Relay

### Web Editor Saves Go to `/xalicrates edits` Instead of Applying Directly
- **Cause**: Either you used `/xalicrates share` (which always holds edits for approval), or your browser's IP does not match `editor.verify-ip` (`admin` or `owner`) — common behind a VPN, residential CGNAT, or reverse proxy.
- **Fix**:
  - Inspect and apply pending saves via `/xalicrates edits`, `/xalicrates edits inspect <id>`, and `/xalicrates edits apply <id>`.
  - When using direct HTTP (`editor.enabled: true`) behind Nginx/Caddy or Cloudflare, enable `editor.trust-proxy: true` or `editor.trust-cloudflare: true`.
  - When using the encrypted relay, ensure `editor.relay.trust-ip: true` (default).

### Encrypted Relay Fails to Connect
- **Cause**: Outbound HTTPS connections from the Minecraft server to `editor.relay.url` (`https://crate.xali.to/relay`) are blocked by a firewall or container network policy.
- **Fix**: Allow outbound HTTPS to `crate.xali.to`, or switch to direct HTTP mode (`editor.enabled: true`) with your own reverse proxy and `editor.public-url`.

---

## Migration Issues

### Old Physical Keys Do Not Work After Migrating
- **Cause**: Keys created by SpecializedCrates, CrazyCrates, or ExcellentCrates lack XaliCrates PDC tags and database serials.
- **Fix**: Temporarily set `keys.require-pdc-tag: false` in `config.yml` (adjusting `keys.require-lore` and `keys.require-enchants` to match your old keys) during your transition window, or have staff swap old keys with `/xalicrates give`. Re-enable `keys.require-pdc-tag: true` afterward to restore anti-dupe protection.

### Migrated Crate Has `item.nbt` Warning
- **Cause**: Legacy NBT strings from another plugin are preserved in `item.nbt` for reference during migration, but XaliCrates does not apply raw legacy NBT directly.
- **Fix**: Recreate the special item in-game and replace it on the reward via `/xalicrates editor` (which stores modern Paper `data` Base64 item bytes cleanly), then delete the `nbt:` line.

---

## Extension Loading Issues

### Extension Shows `Waiting` in `/xalicrates extensions`
- **Cause**: One or more plugins declared in `CrateExtension.requiredPlugins` are not currently enabled.
- **Fix**: Install and enable the missing plugin; the extension registers automatically as soon as that plugin enables.

### Extension Fails with `NoClassDefFoundError` or `LinkageError`
- **Cause**: Either the extension shaded `xali-crates-api`, Paper/Folia, or the Kotlin stdlib into its jar, or the `CrateExtension` subclass directly references classes from an uninstalled plugin in its fields/method signatures.
- **Fix**: Mark `net.xalitoria.crates:api`, Paper/Folia, and Kotlin as `compileOnly`, and isolate third-party plugin references inside separate helper classes instantiated only inside `register()`.

### Extension Jar Has "no class that extends CrateExtension"
- **Cause**: The class is abstract, lacks a public no-arg constructor (or Kotlin `object`), or `META-INF/services/net.xalitoria.crates.CrateExtension` points to a misspelled class name.
- **Fix**: Verify the exact class name and constructor visibility, rebuild the jar, and run `/xalicrates extensions reload`.

---

## Configuration Errors and Reload Safety

If a crate or animation fails to load after manual editing, run `/xalicrates errors` and `/xalicrates info <crate>`. On `/xalicrates reload`, XaliCrates keeps the previous valid version of any broken crate active in memory so players are not disrupted while you fix the typo. For database or Folia thread issues, enable `/xalicrates debug on` temporarily and check `logs/latest.log` before opening an issue at [GitHub Issues](https://github.com/Xalitoria/xali-crates/issues).
