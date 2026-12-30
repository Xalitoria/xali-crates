package mc.xalitoria.crates.paper.data.config

import com.charleskorn.kaml.YamlComment
import com.xalitoria.util.config.DatabaseConfig
import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.time.PeriodClock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import mc.xalitoria.crates.paper.data.model.ChooseConfig
import mc.xalitoria.crates.paper.data.model.ConfigProblem
import mc.xalitoria.crates.paper.data.model.ConfigProblem.Severity
import mc.xalitoria.crates.paper.data.model.CsgoConfig
import mc.xalitoria.crates.paper.data.model.DiscoverConfig
import mc.xalitoria.crates.paper.data.model.EncloseConfig
import mc.xalitoria.crates.paper.data.model.FullInventoryPolicy
import mc.xalitoria.crates.paper.data.model.ItemProtectionConfig
import mc.xalitoria.crates.paper.data.model.KeySource
import mc.xalitoria.crates.paper.data.model.MatchConfig
import mc.xalitoria.crates.paper.data.model.MenuAnimConfig
import mc.xalitoria.crates.paper.data.model.OpenChestConfig
import mc.xalitoria.crates.paper.data.model.PhysicalKeyLocation
import mc.xalitoria.crates.paper.data.model.RouletteConfig
import mc.xalitoria.crates.paper.data.model.SlotMachineConfig
import mc.xalitoria.crates.paper.data.model.SoundConfig
import mc.xalitoria.crates.paper.hologram.HologramProvider

/**
 * Main plugin configuration (`plugins/XaliCrates/config.yml`).
 * Consolidates global crate, key, lucky chest, animation, menu, redeem, hologram and web editor settings cleanly.
 */
@Serializable
data class MainConfig(
    val debug: Boolean = false,
    val language: String = "en-us",
    @YamlComment("Database for placed crates, virtual keys/crates, cooldowns and opening history.")
    val database: DatabaseConfig = DatabaseConfig(
        tablePrefix = "xalicrates_",
        sqlite = DatabaseConfig.Sqlite("xalicrates.db"),
        remote = DatabaseConfig.Remote(database = "xalicrates"),
    ),
    val keys: KeysSettings = KeysSettings(),
    val crates: CratesSettings = CratesSettings(),
    @SerialName("lucky-chest")
    val luckyChest: LuckyChestSettings = LuckyChestSettings(),
    val virtual: VirtualSettings = VirtualSettings(),
    val menus: MenusSettings = MenusSettings(),
    val redeem: RedeemSettings = RedeemSettings(),
    val holograms: HologramSettings = HologramSettings(),
    val particles: ParticleSettings = ParticleSettings(),
    val history: HistorySettings = HistorySettings(),
    @YamlComment("Permission-based reward weight multipliers (highest matching priority wins). Leave rarities empty to boost all rewards, or name rarity tiers like [rare, mythic].")
    val luck: List<LuckMultiplier> = [],
    val animations: BuiltInAnimationsConfig = BuiltInAnimationsConfig(),
    val editor: EditorSettings = EditorSettings(),
) {
    /** Physical key verification, spending rules, shift-open-all, and anti-dupe alerts. */
    @Serializable
    data class KeysSettings(
        @YamlComment("Which key types may open a crate and in what order: PHYSICAL_FIRST, VIRTUAL_FIRST, PHYSICAL_ONLY, or VIRTUAL_ONLY. Can be overridden per crate under key.source.")
        val source: KeySource = KeySource.PHYSICAL_FIRST,
        @SerialName("physical-location")
        @YamlComment("Where a physical key must be to open a crate: INVENTORY (anywhere), EITHER_HAND (main hand or off-hand), or MAIN_HAND. Can be overridden per crate under key.physical-location.")
        val physicalLocation: PhysicalKeyLocation = PhysicalKeyLocation.INVENTORY,
        @SerialName("require-pdc-tag")
        @YamlComment("Require the xalicrates:key PDC tag on physical keys. Disable only when migrating legacy untracked keys.")
        val requirePdcTag: Boolean = true,
        @SerialName("require-lore")
        val requireLore: Boolean = true,
        @SerialName("require-enchants")
        val requireEnchants: Boolean = false,
        @SerialName("shift-click-open-all")
        @YamlComment("Allow shift-right-clicking a static crate to instantly open multiple keys.")
        val shiftClickOpenAll: Boolean = true,
        @SerialName("shift-click-confirm")
        @YamlComment("Warn and require a second shift-right-click within crates.confirm-timeout before opening all keys at once.")
        val shiftClickConfirm: Boolean = true,
        @SerialName("max-shift-click-opening")
        val maxShiftClickOpening: Int = 100,
        @SerialName("virtual-on-full-inventory")
        @YamlComment("Physical keys do not stack. Give those that do not fit as virtual keys (true), or follow crates.full-inventory and store them in XaliRedeem or drop them (false).")
        val virtualOnFullInventory: Boolean = true,
        @SerialName("accept-untracked")
        @YamlComment("Accept key items without a serial (made before keys had one). Whoever can copy such an item can use every copy, so turn it off once the old keys are gone.")
        val acceptUntracked: Boolean = false,
        @SerialName("use-in-creative")
        @YamlComment("Whether players in creative mode may use physical keys. Creative can copy any item it sees, and the first use of a serial wins. Staff with xalicrates.admin always may.")
        val useInCreative: Boolean = false,
        @SerialName("alert-staff")
        @YamlComment("Tell online staff with xalicrates.alerts when a copied, forged or revoked key is used. It is logged either way.")
        val alertStaff: Boolean = true,
        @SerialName("on-invalid-commands")
        @YamlComment("Console commands run when a copied, forged or revoked key is used. {player}, {uuid}, {crate}, {serial}, {type}")
        val onInvalidCommands: List<String> = [],
        @SerialName("allow-left-click-interaction")
        val allowLeftClickInteraction: Boolean = false,
        @SerialName("allow-key-sending")
        val allowKeySending: Boolean = true,
        @YamlComment("Protects dropped physical keys (including inside shulker boxes and bundles). Overridable per crate under key.protection.")
        val protection: ItemProtectionConfig = ItemProtectionConfig(),
    )

    /** Global crate opening, confirmation, full-inventory, knockback, and title timing settings. */
    @Serializable
    data class CratesSettings(
        @SerialName("open-in-hand")
        @YamlComment("Allow opening a physical crate item by right-clicking air.")
        val openInHand: Boolean = true,
        @SerialName("sneak-for-open-in-hand")
        val sneakForOpenInHand: Boolean = true,
        @SerialName("required-slots")
        @YamlComment("Default empty inventory slots required to open a crate when full-inventory is DENY.")
        val requiredSlots: Int = 1,
        @SerialName("full-inventory")
        @YamlComment("Default full-inventory handling: DENY, DROP, or REDEEM (stores overflow in XaliRedeem when installed).")
        val fullInventory: FullInventoryPolicy = FullInventoryPolicy.REDEEM,
        @SerialName("explosions-destroy-dynamic")
        val explosionsDestroyDynamic: Boolean = true,
        @SerialName("push-back")
        val pushBack: Boolean = true,
        @SerialName("push-back-sound")
        val pushBackSound: SoundConfig = SoundConfig("entity.villager.no", 1.0f, 1.0f),
        @SerialName("place-creative")
        val placeCreative: Boolean = true,
        @SerialName("open-creative")
        val openCreative: Boolean = true,
        @SerialName("place-effect")
        val placeEffect: Boolean = true,
        @SerialName("confirm-open")
        val confirmOpen: Boolean = false,
        @SerialName("confirm-timeout")
        val confirmTimeout: String = "3s",
        @SerialName("keep-block-consistent")
        val keepBlockConsistent: Boolean = true,
        @SerialName("max-concurrent-openings")
        val maxConcurrentOpenings: Int = 1000,
        @SerialName("title-fade-in")
        val titleFadeIn: String = "0s",
        @SerialName("title-stay")
        val titleStay: String = "4s",
        @SerialName("title-fade-out")
        val titleFadeOut: String = "1s",
        @YamlComment("Protects dropped physical crate items (including inside shulker boxes and bundles). Overridable per crate under crate-protection.")
        val protection: ItemProtectionConfig = ItemProtectionConfig(),
    )

    /** Block-break lucky chest spawning and despawn settings. */
    @Serializable
    data class LuckyChestSettings(
        @SerialName("allow-creative")
        val allowCreative: Boolean = false,
        @SerialName("allow-placed-blocks")
        val allowPlacedBlocks: Boolean = false,
        @SerialName("despawn-after")
        @YamlComment("Duration after which un-opened lucky chests despawn (0s = never).")
        val despawnAfter: String = "0s",
        @SerialName("give-item-instead")
        val giveItemInstead: Boolean = false,
    )

    /** Virtual key/crate requirement and deposit settings. */
    @Serializable
    data class VirtualSettings(
        @SerialName("require-virtual-crate-and-key")
        val requireVirtualCrateAndKey: Boolean = false,
        @SerialName("allow-key-deposit")
        val allowKeyDeposit: Boolean = true,
    )

    /** XaliMenu menu identifiers and shipped-menu installation settings. */
    @Serializable
    data class MenusSettings(
        @SerialName("write-defaults")
        @YamlComment("Writes the default menus that are missing from plugins/XaliCrates/menus (XaliMenu reads them as xalicrates:crates, xalicrates:history and so on). A file that is there is never changed: edit it and run /xmenu reload. /xalicrates menus reset [menu] puts the shipped one back and keeps yours as .conf.bak.")
        val writeDefaults: Boolean = true,
        @YamlComment("The XaliMenu menu opened by /crates: an id such as xalicrates:crates, or the name of a menu of your own.")
        val crates: String = "xalicrates:crates",
        @YamlComment("XaliMenu menu opened for a placed multi-crate (receives the multi-crate id as arg 0).")
        val multi: String = "xalicrates:multi",
        @YamlComment("Default XaliMenu menu opened for reward previews (receives crate id as arg 0).")
        val preview: String = "xalicrates:preview",
        @YamlComment("XaliMenu menu opened by /keys.")
        val keys: String = "xalicrates:keys",
        @YamlComment("XaliMenu menu opened for crate history.")
        val history: String = "xalicrates:history",
    )

    /** XaliRedeem overflow reward storage settings. */
    @Serializable
    data class RedeemSettings(
        @YamlComment("Use XaliRedeem (when installed) to store overflow items and rewards that aren't static vouchers.")
        val enabled: Boolean = true,
        @SerialName("overflow-title")
        val overflowTitle: String = "&d%crate% &7Overflow: &f%reward%",
        @SerialName("overflow-description")
        val overflowDescription: List<String> = ["&7Your inventory was full while opening &d%crate%&7."],
        @SerialName("notify-player")
        val notifyPlayer: Boolean = true,
    )

    /** Crate hologram provider selection, offset, view range, and refresh settings. */
    @Serializable
    data class HologramSettings(
        @YamlComment(
            "Where crate holograms are drawn. AUTO takes the first installed of DecentHolograms, CMI, HolographicDisplays, " +
                "PacketEvents, ProtocolLib, and then Paper's own TextDisplay entities (NATIVE). Name one of " +
                "DECENTHOLOGRAMS, CMI, HOLOGRAPHICDISPLAYS, PACKETEVENTS, PROTOCOLLIB or NATIVE to force it " +
                "(AUTO is used when that one is not installed)."
        )
        val provider: HologramProvider = HologramProvider.AUTO,
        @YamlComment("Global vertical offset in blocks added to every crate hologram.")
        val offset: Double = 0.0,
        @SerialName("view-range")
        @YamlComment("Blocks from which a hologram is shown. A hosted hologram (DecentHolograms, CMI, HolographicDisplays) uses its own range.")
        val viewRange: Float = 32.0f,
        @SerialName("refresh-ticks")
        @YamlComment("PacketEvents and ProtocolLib only: ticks between checks of who is close enough to see a hologram.")
        val refreshTicks: Int = 20,
    )

    /** Idle crate particle effect distance and tick-interval settings. */
    @Serializable
    data class ParticleSettings(
        val enabled: Boolean = true,
        @SerialName("view-distance")
        val viewDistance: Double = 25.0,
        @SerialName("tick-interval")
        val tickInterval: Int = 2,
    )

    /** Crate opening history retention and leaderboard clock settings. */
    @Serializable
    data class HistorySettings(
        val enabled: Boolean = true,
        @SerialName("max-per-player")
        val maxPerPlayer: Int = 500,
        @SerialName("time-zone")
        @YamlComment("IANA time zone for calendar leaderboard periods (day, week, month, year).")
        val timeZone: String = "UTC",
        @SerialName("week-starts-on")
        @YamlComment("First day of the week for calendar week leaderboards (MONDAY, SUNDAY, etc.).")
        val weekStartsOn: String = "MONDAY",
        @SerialName("top-refresh")
        @YamlComment("How often crate leaderboards refresh from the database.")
        val topRefresh: String = "60s",
        @SerialName("top-size")
        val topSize: Int = 50,
    ) {
        fun clock(): PeriodClock = PeriodClock.of(timeZone, weekStartsOn, "history")
    }

    /** Permission-based reward weight multiplier applied during rolling and preview probability display. */
    @Serializable
    data class LuckMultiplier(
        val permission: String,
        val multiplier: Double = 1.0,
        val priority: Int = 0,
        val rarities: List<String> = [],
    )

    /** Default animation seeding and fallback tuning parameters for built-in crate opening animations. */
    @Serializable
    data class BuiltInAnimationsConfig(
        @SerialName("write-defaults")
        @YamlComment("Write missing editable default animation files into animations/ on startup (never overwrites existing files).")
        val writeDefaults: Boolean = true,
        @SerialName("open-chest")
        val openChest: OpenChestConfig = OpenChestConfig(),
        val roulette: RouletteConfig = RouletteConfig(),
        val csgo: CsgoConfig = CsgoConfig(),
        @SerialName("slot-machine")
        val slotMachine: SlotMachineConfig = SlotMachineConfig(),
        val match: MatchConfig = MatchConfig(),
        val choose: ChooseConfig = ChooseConfig(),
        val menu: MenuAnimConfig = MenuAnimConfig(),
        val enclose: EncloseConfig = EncloseConfig(),
        val discover: DiscoverConfig = DiscoverConfig(),
    )

    /** IP verification policy enforced on saves from `/xcrates web`. */
    @Serializable
    enum class VerifyIp {
        @SerialName("admin") ADMIN,
        @SerialName("owner") OWNER,
        @SerialName("off") OFF,
    }

    /** Direct HTTP and encrypted-relay web editor settings. */
    @Serializable
    data class EditorSettings(
        @YamlComment("Run a direct HTTP endpoint on this server for /xcrates web.")
        val enabled: Boolean = false,
        val host: String = "127.0.0.1",
        val port: Int = 8124,
        @SerialName("public-url")
        val publicUrl: String = "",
        val site: String = "https://crate.xali.to",
        @SerialName("session-minutes")
        val sessionMinutes: Int = 60,
        @SerialName("verify-ip")
        @YamlComment("IP check for admin saves: admin (match link creator or any online admin), owner (creator IP only), or off.")
        val verifyIp: VerifyIp = VerifyIp.ADMIN,
        @SerialName("trust-proxy")
        @YamlComment("Honor X-Forwarded-For on direct HTTP requests from loopback (reverse proxy).")
        val trustProxy: Boolean = false,
        @SerialName("trust-cloudflare")
        @YamlComment("Also honor CF-Connecting-IP when trust-proxy is true. Only enable behind Cloudflare.")
        val trustCloudflare: Boolean = false,
        @YamlComment("Optional local resource pack zip path (auto-detects Nexo/Oraxen/ItemsAdder when empty).")
        val pack: String = "",
        @SerialName("pack-url")
        @YamlComment("Optional CORS-enabled public URL of the server's resource pack zip.")
        val packUrl: String = "",
        val relay: RelaySettings = RelaySettings(),
    ) {
        /** Outbound encrypted relay endpoint and optional authentication token. */
        @Serializable
        data class RelaySettings(
            val url: String = "https://crate.xali.to/relay",
            val token: String = "",
            @SerialName("trust-ip")
            @YamlComment("Trust the browser IP reported by an https:// or loopback relay for verify-ip checks (disable if using an untrusted third-party relay).")
            val trustIp: Boolean = true,
        )
    }

    /** Values that are read but cannot mean what they say: the plugin starts, uses its default for each, and lists them in `/xalicrates errors`. */
    fun warnings(): List<ConfigProblem> = buildList {
        fun duration(path: String, text: String) {
            runCatching { parseDuration(path, text) }.onFailure {
                add(ConfigProblem(path, it.message?.removePrefix("$path: ") ?: "invalid duration '$text'", Severity.WARNING))
            }
        }
        duration("crates.confirm-timeout", crates.confirmTimeout)
        duration("crates.title-fade-in", crates.titleFadeIn)
        duration("crates.title-stay", crates.titleStay)
        duration("crates.title-fade-out", crates.titleFadeOut)
        duration("lucky-chest.despawn-after", luckyChest.despawnAfter)
        fun check(wrong: Boolean, path: String, message: String) {
            if (wrong) add(ConfigProblem(path, message, Severity.WARNING))
        }
        check(history.maxPerPlayer < 0, "history.max-per-player", "must not be negative")
        check(holograms.viewRange <= 0f, "holograms.view-range", "must be greater than 0")
        check(holograms.refreshTicks !in 1..1200, "holograms.refresh-ticks", "must be between 1 and 1200")
        check(particles.viewDistance < 0.0, "particles.view-distance", "must not be negative")
        check(keys.acceptUntracked, "keys.accept-untracked", "is on: every copy of a key without a serial works")
        check(!keys.requirePdcTag, "keys.require-pdc-tag", "is off: any item that looks like a key opens a crate, and copies cannot be told apart")
    }

    fun validate() {
        require(keys.maxShiftClickOpening >= 1) { "keys.max-shift-click-opening must be at least 1" }
        require(crates.requiredSlots in 0..36) { "crates.required-slots must be between 0 and 36" }
        require(crates.maxConcurrentOpenings >= 1) { "crates.max-concurrent-openings must be at least 1" }
        require(particles.tickInterval >= 1) { "particles.tick-interval must be at least 1" }
        require(editor.port in 1..65535) { "editor.port must be between 1 and 65535" }
        require(editor.sessionMinutes >= 1) { "editor.session-minutes must be at least 1" }
    }
}
