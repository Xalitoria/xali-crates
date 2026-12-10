# Web Editor and Migration

XaliCrates provides a browser-based web editor, an in-game admin GUI, and migrators for SpecializedCrates, CrazyCrates, and ExcellentCrates.

---

## Live Web Editor

The [XaliCrates web editor](https://crate.xali.to) (see [editor/README.md](https://github.com/Xalitoria/xali-crates/blob/main/editor/README.md)) edits `crates/<id>.yml` and `animations/<id>.yml` with real-time validation, reward probability bars, hologram previews, Minecraft `1.8.9`–`26.3` item rendering, Nexo/ItemsAdder/resource-pack texture and glyph support, and a 9×N `STAGES` animation grid.

### Admin Sessions (`/xalicrates web`)

Requires `xalicrates.admin.edit`:

```text
/xalicrates web [crate] [auto-reload]
/xalicrates web stop
```

- `[crate]` and `[auto-reload]` may be passed in either order.
- `auto-reload` reloads XaliCrates automatically after each save.
- By default (`editor.enabled: false`), XaliCrates uses an outbound **end-to-end encrypted relay** at `editor.relay.url` (`https://crate.xali.to/relay`) — no open ports or reverse proxy are required. The `#<code>` URL fragment (12 characters, never sent to the relay) derives a 22-character session ID and 256-bit AES-GCM key via PBKDF2.
- To serve directly behind a reverse proxy instead, enable direct HTTP mode in `config.yml`:

**File:** `plugins/XaliCrates/config.yml`
```yaml
editor:
  enabled: true
  host: "127.0.0.1"
  port: 8124
  public-url: "https://crates-api.example.com"
  verify-ip: admin
  trust-proxy: true # Or trust-cloudflare: true behind Cloudflare
```

### Shared Links and Approval Queue (`/xalicrates share` & `/xalicrates edits`)

Create restricted sessions for staff or builders without granting direct disk writes:

```text
/xalicrates share [readonly] [crate]
/xalicrates share stop
```

- `readonly` disables saving in the browser.
- Without `readonly`, submitted saves (as well as saves from unverified IPs under `editor.verify-ip`) are held in memory.
- Review held edits in-game:
  - `/xalicrates edits` — list pending edits with clickable `[Inspect]`, `[Apply]`, and `[Drop]` buttons.
  - `/xalicrates edits inspect <id>` — inspect client IP, validation warnings, privileged commands, and raw Base64 `item.data` blobs.
  - `/xalicrates edits apply <id>` — write the file (backing up `.bak`) and reload XaliCrates.
  - `/xalicrates edits drop <id>` — discard the pending edit.

### Save IP Policy (`editor.verify-ip`)

| Value | Behavior |
|---|---|
| `admin` *(default)* | Direct saves allowed from the session creator's IP or any online player with `xalicrates.admin.edit`. Other IPs go to `/xalicrates edits`. |
| `owner` | Direct saves allowed only from the IP of the player who ran `/xalicrates web`. |
| `off` | Disables IP verification for admin sessions (not recommended for shared links). |

> [!TIP]
> To render custom resource-pack models and glyphs in the web editor, set `editor.pack` (local `.zip` path) or `editor.pack-url` (public URL) in `config.yml`. See [Configuration](Configuration).

---

## In-Game Admin Editor (`/xalicrates editor`)

Run `/xalicrates editor [crate]` (requires `xalicrates.admin.edit`) to open the non-editable Bukkit admin GUI.

Each change validates against the file on disk, applies immediately (updating placed crates and holograms), writes a `<id>.yml.bak` backup, and rejects edits that would leave the file invalid. Chat prompts accept `cancel` to abort, and clicking the prompt fills the current value into chat.

| Screen | Capabilities |
|---|---|
| **Crate list** | Open crates or create a new crate. Broken crates appear as barriers showing validation errors. |
| **Crate** | Toggles, obtain type, key/economy rules, cooldown, animation, crate/key items from hand, display name, permission, full-inventory policy & required slots, hologram lines, ground-item protection, give key/crate item (`xalicrates.admin.give`), preview, test open (`xalicrates.admin`), duplicate, and delete (with confirmation + `.bak`). |
| **Ground-item protection** | Cycle per-crate `invulnerable`, `no-despawn`, and `void-rescue` overrides (inherit / ON / OFF) for keys and crate items. |
| **Rewards** | Edit rewards, shift-click to reorder, or create a reward from the item on the cursor. |
| **Reward** | Weight/chance, rarity, amount, name, lore, display item, extra items, console/player commands, linked rewards, fallback, XaliRedeem mode, duplicate, delete, or self-grant (`xalicrates.admin.give`). |
| **Placed crates** | Inspect, teleport to, or remove placed crate instances. |

> [!NOTE]
> Importing an item from your hand preserves all item data: fields outside standard `CrateItem` keys (custom player heads, filled shulkers, attributes, plugin PDC tags) are stored in `data` (Base64 bytes) while still honoring `amount`, `name`, and `lore`. Edit `tiers`, `sounds`, `particles`, and `fireworks` via the web editor or YAML.

---

## Migrating from Other Crate Plugins

Requires `xalicrates.admin.migrate`. Supports **SpecializedCrates**, **CrazyCrates**, and **ExcellentCrates**.

### Syntax

```text
/xalicrates migrate <specializedcrates|crazycrates|excellentcrates> [path] [--dry-run] [--overwrite] [--skip-data]
```

`[path]` and flags may appear in any order:

| Argument / Flag | Behavior |
|---|---|
| `[path]` | Source folder relative to `plugins/` (restricted to inside `plugins/`). Defaults to `plugins/SpecializedCrates`, `plugins/CrazyCrates`, or `plugins/ExcellentCrates`. |
| `--dry-run` | Parses files and prints counts and warnings without writing files or database rows. |
| `--overwrite` | Replaces existing crate, animation, and menu files instead of skipping them. |
| `--skip-data` | Skips placed crate locations and player database records (virtual keys/crates, cooldowns, history). |

### Procedure

1. Run a dry run first:
   ```text
   /xalicrates migrate specializedcrates --dry-run
   ```
2. Run the migration (add `--overwrite` when replacing existing/starter files):
   ```text
   /xalicrates migrate specializedcrates --overwrite
   ```
3. Reload and inspect validation output:
   ```text
   /xalicrates reload
   /xalicrates errors
   /xmenu reload
   ```
4. Verify odds and dry-run a reward:
   ```text
   /xalicrates odds <crate>
   /xalicrates test <crate> <reward> dry
   ```

### Converted Data

| Source Plugin | Configs & Menus | World & Player Data *(unless `--skip-data`)* |
|---|---|---|
| **[SpecializedCrates](https://www.spigotmc.org/resources/specialized-crates.9047/)** | `Crates/*.crate`, `Crates/*.multicrate`, legacy `Rewards.yml`, `animations/*.yml` -> `animations/<id>.yml`, plus [XaliMenu](https://wiki.xalitoria.com/xali-menu/) `.conf` menus in `plugins/XaliMenu/menus/` for custom preview and multi-crate layouts. | `ActiveCrates.db` -> placed crates; `PlayerData.db`, `PlayerData/*.db`, or MySQL `scPlayerStats` (`SQL.yml`) -> virtual keys/crates, active cooldowns, and history. |
| **[CrazyCrates](https://modrinth.com/plugin/crazycrates)** | `crates/*.yml` (`CrateOnTheGo` -> `DYNAMIC`, animations, physical keys, holograms, prizes, inline `Items:`, `Commands`, `Max-Pulls` -> `max-wins`, `Alternative-Prize` + `BlackListed-Permissions` -> `fallback` + `fallback-only`). | `locations.yml` -> placed crates; `data.yml` -> virtual key balances. |
| **[ExcellentCrates](https://modrinth.com/plugin/excellentcrates)** | `crates/*.yml`, `keys/*.yml` (extra keys mapped to `key.accepted-keys`, creating disabled stub crates for unowned shared keys), `rarities.yml` / `config.yml` rarities, `Open_Cost`, `Open_Cooldown`, animations, `Block.Hologram`, `Block.Effect` ambient particles, rewards, and `Limits`. | `Block.Locations` -> placed crates *(player virtual key balances are not migrated)*. |

> [!WARNING]
> Existing physical keys from other plugins lack XaliCrates serials and PDC tags. To accept them temporarily during transition, set `keys.require-pdc-tag: false` in `config.yml` (disables copy protection while `false`), or exchange them via `/xalicrates give`. See [Troubleshooting](Troubleshooting#migration).
