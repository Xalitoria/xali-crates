# Web Editor and Migration

XaliCrates includes three ways to build and import crates: a live browser-based **web editor**, a **non-editable in-game admin GUI**, and built-in **migrators** for SpecializedCrates, CrazyCrates, and ExcellentCrates.

---

## Live Web Editor (`https://crate.xali.to`)

The [XaliCrates web editor](https://crate.xali.to) (documentation in [editor/README.md](https://github.com/Xalitoria/xali-crates/blob/main/editor/README.md)) edits both `crates/<id>.yml` and `animations/<id>.yml` with real-time validation, a reward probability bar, live hologram preview, Minecraft `1.8.9`–`26.3` item rendering, Nexo/ItemsAdder/resource-pack texture & glyph support, and an interactive 9×N `STAGES` animation grid with live playback.

### Starting an Admin Session (`/xalicrates web`)

Run in-game (requires `xalicrates.admin.edit`):

```text
/xalicrates web [crate] [auto-reload]
/xalicrates web stop
```

- `[crate]` and `[auto-reload]` may be passed in either order.
- When `auto-reload` is included, saving a crate or animation automatically reloads XaliCrates.
- By default (`editor.enabled: false`), XaliCrates opens an outbound **end-to-end encrypted relay** session to `editor.relay.url` (`https://crate.xali.to/relay`) — no open firewall ports or reverse proxies are required. The generated link uses a short 12-character `#<code>` URL fragment (never sent to the relay server) from which a 22-character session ID and 256-bit AES-GCM key are derived via PBKDF2.
- If you prefer direct local/proxied HTTP, set `editor.enabled: true` in `config.yml` and configure `editor.host`, `editor.port` (default `8124`), `editor.public-url`, and `editor.trust-proxy` / `editor.trust-cloudflare` as needed.

### Sharing Links and Approval Queue (`/xalicrates share` & `/xalicrates edits`)

Let builders, staff, or helpers propose edits without granting direct file-write access:

```text
/xalicrates share [readonly] [crate]
/xalicrates share stop
```

- With `readonly`, saving is completely disabled in the browser.
- Without `readonly`, edits submitted through the shared link (or from an unverified IP under `editor.verify-ip`) are **held** in memory instead of writing to disk.
- Admins review held edits with:
  - `/xalicrates edits` — lists all pending edits with clickable `[Inspect]`, `[Apply]`, and `[Drop]` buttons.
  - `/xalicrates edits inspect <id>` — shows client IP, validation warnings, and flags any privileged commands or raw Base64 `item.data` blobs.
  - `/xalicrates edits apply <id>` — writes the edited file (keeping `.bak`) and reloads XaliCrates.
  - `/xalicrates edits drop <id>` — discards the pending edit.

### Save Security (`editor.verify-ip`)

| Value | Behavior |
|---|---|
| `admin` *(default)* | Allows direct saves from the session creator's IP or any currently online player with `xalicrates.admin.edit`. Other IPs are held in `/xalicrates edits`. |
| `owner` | Allows direct saves only from the IP of whoever ran `/xalicrates web`. |
| `off` | Disables IP verification for admin web sessions (not recommended on public links). |

> [!TIP]
> To display custom server resource-pack models, items, and glyphs in the web editor, set `editor.pack` (path to a local `.zip`) or `editor.pack-url` (public URL) in `config.yml`.

---

## In-Game Admin Editor (`/xalicrates editor`)

Run `/xalicrates editor [crate]` (requires `xalicrates.admin.edit`) to open the hardcoded, non-editable Bukkit admin inventory GUI.

Every change validates against the current file on disk, applies immediately (including updating placed crate blocks and holograms), backs up the previous YAML as `<id>.yml.bak`, and refuses any edit that would leave a crate unreadable or invalid. Chat prompts accept `cancel` to abort, and clicking the prompt inserts the current value into your chat box.

| Screen | Capabilities |
|---|---|
| **Crate list** | Open existing crates or create a new crate. Broken crates appear as barriers showing their validation errors. |
| **Crate** | Toggle switches, obtain method, key and economy rules, cooldown, animation, crate/key items from hand, display name, permission, full-inventory policy & required slots, hologram lines, ground-item protection, give key/crate item (`xalicrates.admin.give`), preview, test open (`xalicrates.admin`), duplicate, and delete (with confirmation + `.bak`). |
| **Ground-item protection** | Cycle per-crate `invulnerable`, `no-despawn`, and `void-rescue` overrides (inherit / ON / OFF) for keys and crate items. |
| **Rewards** | Edit rewards, reorder via shift-click, or create a reward directly from the item on your cursor. |
| **Reward** | Edit weight/chance, rarity, amount, name, lore, display item, extra items, console/player commands, linked rewards, fallback, XaliRedeem mode, duplicate, delete, or grant to yourself (`xalicrates.admin.give`). |
| **Placed crates** | Inspect, teleport to, or remove individual placed crate instances. |

> [!NOTE]
> Taking an item from your hand preserves all item data: anything standard `CrateItem` fields cannot represent (custom player head textures, filled shulker boxes, attributes, third-party plugin PDC data) is stored in `data` (Base64 item bytes) while still allowing `amount`, `name`, and `lore` overrides. Advanced sections (`tiers`, `sounds`, `particles`, `fireworks`) are edited in the web editor or YAML directly.

---

## Migrating from Other Crate Plugins

XaliCrates includes built-in migrators for **SpecializedCrates**, **CrazyCrates**, and **ExcellentCrates**. All migrators require `xalicrates.admin.migrate`.

### Command Syntax

```text
/xalicrates migrate <specializedcrates|crazycrates|excellentcrates> [path] [--dry-run] [--overwrite] [--skip-data]
```

Path and flags can appear in any order:

| Flag / Argument | Behavior |
|---|---|
| `[path]` | Optional source directory path relative to `plugins/` (restricted to inside `plugins/`). Defaults to `plugins/SpecializedCrates`, `plugins/CrazyCrates`, or `plugins/ExcellentCrates`. |
| `--dry-run` | Parses source files and reports counts/warnings without writing any YAML files or database rows. |
| `--overwrite` | Replaces existing XaliCrates crate, animation, and menu files instead of skipping them with a warning. |
| `--skip-data` | Skips migrating placed crate locations and player database records (virtual keys/crates, cooldowns, history). |

### Recommended Workflow

1. Run a dry run first to review counts and warnings:
   ```text
   /xalicrates migrate specializedcrates --dry-run
   ```
2. Run the real migration (adding `--overwrite` if re-running over starter or previous files):
   ```text
   /xalicrates migrate specializedcrates --overwrite
   ```
3. Run `/xalicrates reload`, `/xalicrates errors`, and (if custom menus were generated) `/xmenu reload`.
4. Verify reward odds with `/xalicrates odds <crate>` and test a reward with `/xalicrates test <crate> <reward> dry`.

### What Each Migrator Converts

| Source Plugin | Converted Configs & Menus | Converted World & Player Data *(unless `--skip-data`)* |
|---|---|---|
| **SpecializedCrates** | `Crates/*.crate`, `Crates/*.multicrate`, legacy `Rewards.yml`, `animations/*.yml` -> `animations/<id>.yml`, plus XaliMenu `.conf` menus generated in `plugins/XaliMenu/menus/` for custom preview and multi-crate layouts. | `ActiveCrates.db` -> placed crates; `PlayerData.db`, `PlayerData/*.db`, or MySQL `scPlayerStats` (`SQL.yml`) -> virtual keys/crates, active cooldowns, and opening history. |
| **CrazyCrates** | `crates/*.yml` (crate types including `CrateOnTheGo` -> `DYNAMIC`, animations, physical keys, holograms, prizes, inline `Items:` specs, `Commands`, `Max-Pulls` -> `max-wins`, `Alternative-Prize` + `BlackListed-Permissions` -> `fallback` + `fallback-only` rewards). | `locations.yml` -> placed crates; `data.yml` -> virtual key balances. |
| **ExcellentCrates** | `crates/*.yml`, `keys/*.yml` (extra key IDs mapped into `key.accepted-keys`, auto-creating disabled key-holder stub crates for unowned shared keys), `rarities.yml` / `config.yml` rarities, `Open_Cost`, `Open_Cooldown`, animations, `Block.Hologram`, `Block.Effect` ambient particles, rewards, and `Limits`. | `Block.Locations` -> placed crates *(player virtual key data is not migrated)*. |

> [!WARNING]
> Physical keys players already hold from another plugin have no XaliCrates serial or PDC tag. To honor old physical keys temporarily during a transition period, set `keys.require-pdc-tag: false` in `config.yml` (note that copy protection is disabled while this is `false`), or have staff exchange old keys with `/xalicrates give`.
