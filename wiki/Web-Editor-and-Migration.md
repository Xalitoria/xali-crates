# Web Editor and Migration

XaliCrates lets you edit crates in your web browser, inside Minecraft with an admin GUI, or by importing files from SpecializedCrates, CrazyCrates, and ExcellentCrates.

## Live Web Editor

The [XaliCrates Web Editor](https://crate.xali.to) edits `crates/<id>.yml` and `animations/<id>.yml` in your browser with live error checking, reward chance bars, and hologram previews. It also shows Minecraft `1.8.9`–`26.4.1` item previews, Nexo/ItemsAdder/resource-pack textures, and a visual 9-column `STAGES` grid painter.

### Admin Sessions (`/xalicrates web`)

Requires `xalicrates.admin.edit`:

```text
/xalicrates web [crate] [auto-reload]
/xalicrates web stop
```

- `[crate]` and `[auto-reload]` work in either order.
- `auto-reload` reloads XaliCrates right after each save.
- When `editor.enabled: true` and the local HTTP server is running, new sessions use direct HTTP. Otherwise (including the default `editor.enabled: false`), XaliCrates falls back to an outbound **end-to-end encrypted relay** at `editor.relay.url` (`https://crate.xali.to/relay`). You do not need open ports or a reverse proxy. The secret `#<code>` at the end of the URL stays in your browser and never gets sent to the relay.

### Direct HTTP Behind a Reverse Proxy

If you want to host the editor API on your own domain instead of using the relay, enable direct HTTP mode in `config.yml`:

**File:** `plugins/XaliCrates/config.yml`
```yaml
editor:
  enabled: true
  # Listen locally and expose through Caddy or Nginx
  host: "127.0.0.1"
  port: 8124
  public-url: "https://crates-api.example.com"
  verify-ip: admin
  # Reads the real browser IP from X-Forwarded-For (only for same-computer/loopback proxies)
  trust-proxy: true
  # Set true as well (alongside trust-proxy: true) if behind Cloudflare
  trust-cloudflare: false
```

Forward HTTPS traffic to `127.0.0.1:8124` using Caddy or Nginx:

**File:** `Caddyfile`
```caddyfile
crates-api.example.com {
    reverse_proxy 127.0.0.1:8124
}
```

**File:** `/etc/nginx/sites-available/xalicrates`
```nginx
server {
    listen 443 ssl http2;
    server_name crates-api.example.com;

    ssl_certificate     /etc/letsencrypt/live/crates-api.example.com/fullchain.pem;
    ssl_certificate_key /etc/letsencrypt/live/crates-api.example.com/privkey.pem;

    location / {
        proxy_pass http://127.0.0.1:8124;
        proxy_set_header Host $host;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
    }
}
```

> [!WARNING]
> **How `trust-proxy` checks your reverse proxy (Local vs. Docker):**
> - `X-Forwarded-For` is the web header a reverse proxy adds so XaliCrates knows the visitor's real browser IP instead of the proxy's own IP.
> - **Same computer (local Caddy or Nginx):** Your proxy connects from a **loopback** address (`127.0.0.1` or `::1` — connections from the same computer), so `editor.trust-proxy: true` works normally. If your proxy also sits behind Cloudflare, enable **both** `editor.trust-proxy: true` and `editor.trust-cloudflare: true` (`trust-cloudflare: true` alone does not read `CF-Connecting-IP`).
> - **Docker or container bridge networks:** Connections from a container bridge IP (such as `172.18.0.1`) are **not** loopback addresses, so `trust-proxy` ignores their headers. Use the default encrypted relay (`editor.enabled: false`), or run the proxy in the same network namespace so it connects over `127.0.0.1`.

### Shared Links and Approval Queue (`/xalicrates share` and `/xalicrates edits`)

Share links let helpers or builders suggest edits without giving them direct file access:

```text
/xalicrates share [readonly] [crate]
/xalicrates share stop
```

- `readonly` turns off the Save button in the browser.
- Without `readonly`, submitted saves (and saves from unverified IPs under `editor.verify-ip`) wait in memory for an admin to review:
  - `/xalicrates edits` — lists waiting edits with clickable `[Inspect]`, `[Apply]`, and `[Drop]` buttons.
  - `/xalicrates edits inspect <id>` — checks the submitter's IP, warnings, admin commands, and custom item data.
  - `/xalicrates edits apply <id>` — saves the file (keeping a `.bak` backup) and reloads XaliCrates.
  - `/xalicrates edits drop <id>` — deletes the waiting edit without saving.

**What you see in-game when reviewing held edits:**

```text
XALICRATES > Shared edit #1 for crate/vote from Alex. Use /xcrates edits apply 1.
> /xalicrates edits
XALICRATES > Pending Edits
#1 crate/vote from Alex (203.0.113.42) (shared link, 0 issues) [Inspect] [Apply] [Drop]
> /xalicrates edits apply 1
Applied shared edit #1 (crate/vote).
```

### Save IP Policy (`editor.verify-ip`)

| Value | Behavior |
|---|---|
| `admin` *(default)* | Saves apply right away if they come from the session creator's IP or any online admin with `xalicrates.admin.edit`. Other IPs — or any IP shared with an online non-admin player — wait in `/xalicrates edits`. |
| `owner` | Saves apply right away only from the IP of the admin who ran `/xalicrates web` (as long as no online non-admin shares it). Sessions started from console always wait in `/xalicrates edits` because console has no IP. |
| `off` | Skips IP checks on `/xalicrates web` sessions (not recommended if you share links). |

> [!TIP]
> To preview custom resource-pack items and glyphs inside the web editor, set `editor.pack` (local `.zip` path) or `editor.pack-url` (public URL) in `config.yml`. Leave `editor.pack` blank to auto-detect Nexo, Oraxen, or ItemsAdder. See [Configuration](Configuration).

## In-Game Admin Editor (`/xalicrates editor`)

Run `/xalicrates editor [crate]` (requires `xalicrates.admin.edit`) to edit crates inside Minecraft without touching YAML files.

Every change is checked before saving. It updates placed crates and holograms right away, backs up `<id>.yml.bak`, and refuses edits that would break the file. When prompted in chat, type `cancel` to back out or click the current value to paste it into your chat box.

| Screen | What You Can Edit |
|---|---|
| **Crate list** | Open any crate or create a new one. Broken crates appear as barriers showing their errors. |
| **Crate** | Enable/disable, crate type, key and money rules, cooldown, animation, crate/key items from your hand, display name, permission, full-inventory policy and slots, hologram lines, ground-item protection, give key/crate (`xalicrates.admin.give`), preview, test open (`xalicrates.admin`), duplicate, and delete (with confirmation + `.bak`). |
| **Ground-item protection** | Toggle per-crate `invulnerable`, `no-despawn`, and `void-rescue` overrides (inherit / ON / OFF) for keys and crate items. |
| **Rewards** | Edit rewards, shift-click to reorder them, or create a reward directly from the item on your cursor. |
| **Reward** | Weight and chance, rarity, amount, name, lore, display item, extra items, console/player commands, linked rewards, fallback, XaliRedeem mode, duplicate, delete, or grant to yourself (`xalicrates.admin.give`). |
| **Placed crates** | View, teleport to, or remove placed crate blocks. |

> [!NOTE]
> Importing an item from your hand saves its full item data (custom heads, filled shulkers, attributes, and plugin tags) inside the reward's `data` field. It still applies `amount`, `name`, and `lore`. Edit `tiers`, `sounds`, `particles`, and `fireworks` in the web editor or YAML.

## Migrating from Other Crate Plugins

Requires `xalicrates.admin.migrate`. XaliCrates can import **SpecializedCrates**, **CrazyCrates**, and **ExcellentCrates**.

### Syntax

```text
/xalicrates migrate <specializedcrates|crazycrates|excellentcrates> [path] [--dry-run] [--overwrite] [--skip-data]
```

`[path]` and flags can appear in any order:

| Argument / Flag | What It Does |
|---|---|
| `[path]` | Source folder inside `plugins/`. Defaults to `plugins/SpecializedCrates`, `plugins/CrazyCrates`, or `plugins/ExcellentCrates`. |
| `--dry-run` | Reads files and prints counts and warnings without writing any files or database records. |
| `--overwrite` | Replaces existing crate, animation, and menu files instead of skipping them. |
| `--skip-data` | Imports configs only and skips placed crates and player key/history data. |

### Migration Steps

1. **Back up first.** Copy your `plugins/XaliCrates/` folder and your old crate plugin's folder (plus your database, if using MariaDB/MySQL) before importing anything.
2. Run a dry run to preview what will be imported without changing any files:

   ```text
   /xalicrates migrate crazycrates --dry-run
   ```

   **What you see in-game:**

   ```text
   XALICRATES > Migrating from CrazyCrates at /srv/minecraft/plugins/CrazyCrates...
   XALICRATES > Migration complete (dry-run): 4 crates, 0 animations, 0 menus, 6 placed crates, 128 player records.
   2 warnings were logged (see console for full details).
   ```

3. Run the real migration. XaliCrates skips existing files by default and reloads automatically when finished:

   ```text
   /xalicrates migrate crazycrates
   ```

   *(Only add `--overwrite` if you want to replace existing crate, animation, or menu files with the same names — for example, replacing starter crates: `/xalicrates migrate crazycrates --overwrite`.)*

4. Check for warnings (and run `/xmenu reload` if menus were generated):

   ```text
   /xalicrates errors
   /xmenu reload
   ```

5. Check reward odds and test a reward safely without giving items:

   ```text
   /xalicrates odds <crate>
   /xalicrates test <crate> <reward> dry
   ```

### What Gets Imported

| Source Plugin | Configs and Menus | World and Player Data *(unless `--skip-data`)* |
|---|---|---|
| **[SpecializedCrates](https://www.spigotmc.org/resources/specialized-crates.9047/)** | `Crates/*.crate`, `Crates/*.multicrate`, legacy `Rewards.yml`, `animations/*.yml` -> `animations/<id>.yml`, plus [XaliMenu](https://wiki.xalitoria.com/xali-menu/) `.conf` menus in `plugins/XaliMenu/menus/` for custom preview and multi-crate layouts. | `ActiveCrates.db` -> placed crates; `PlayerData.db`, `PlayerData/*.db`, or MySQL `scPlayerStats` (`SQL.yml`) -> virtual keys/crates, active cooldowns, and history. |
| **[CrazyCrates](https://modrinth.com/plugin/crazycrates)** | `crates/*.yml` (`CrateOnTheGo` -> `DYNAMIC`, animations, physical keys, holograms, prizes, inline `Items:`, `Commands`, `Max-Pulls` -> `max-wins`, `Alternative-Prize` + `BlackListed-Permissions` -> `fallback` + `fallback-only`). | `locations.yml` -> placed crates; `data.yml` -> virtual key balances. |
| **[ExcellentCrates](https://modrinth.com/plugin/excellentcrates)** | `crates/*.yml`, `keys/*.yml` (extra keys mapped to `key.accepted-keys`, creating disabled stub crates for unowned shared keys), `rarities.yml` / `config.yml` rarities, `Open_Cost`, `Open_Cooldown`, animations, `Block.Hologram`, `Block.Effect` ambient particles, rewards, and `Limits`. | `Block.Locations` -> placed crates *(player virtual key balances are not migrated)*. |

> [!WARNING]
> Old physical keys from other plugins do not have XaliCrates' tracked serial IDs or hidden item tags. To accept old keys temporarily during your switch, set `keys.require-pdc-tag: false` in `config.yml` (remember anti-dupe checks stay off while this is `false`), or swap them with `/xalicrates give`. See [Troubleshooting](Troubleshooting#migration).
