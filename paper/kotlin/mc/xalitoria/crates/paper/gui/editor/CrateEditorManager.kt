package mc.xalitoria.crates.paper.gui.editor

import com.xalitoria.util.bukkit.runTask
import com.xalitoria.util.bukkit.runTaskLater
import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.message.fail
import com.xalitoria.util.message.pass
import com.xalitoria.util.message.send
import com.xalitoria.util.message.toComponent
import com.xalitoria.util.message.verbatim
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.constants.Permissions
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.FallbackRewardConfig
import mc.xalitoria.crates.paper.data.model.FullInventoryPolicy
import mc.xalitoria.crates.paper.data.model.GiveItemConfig
import mc.xalitoria.crates.paper.data.model.KeySource
import mc.xalitoria.crates.paper.data.model.LuckyChestConfig
import mc.xalitoria.crates.paper.data.model.ObtainMethod
import mc.xalitoria.crates.paper.data.model.PhysicalKeyLocation
import mc.xalitoria.crates.paper.data.model.RedeemDeliveryMode
import mc.xalitoria.crates.paper.data.model.RewardConfig
import mc.xalitoria.crates.paper.data.model.Validation
import mc.xalitoria.crates.paper.gui.GuiGuard
import mc.xalitoria.crates.paper.service.CrateRegistry
import mc.xalitoria.crates.paper.service.CrateSave
import mc.xalitoria.crates.paper.service.ItemProtectionRules
import mc.xalitoria.crates.paper.service.RewardRoller
import net.xalitoria.crates.CrateRemoveReason
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.event.ClickEvent
import net.kyori.adventure.text.format.TextDecoration
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.Material
import org.bukkit.entity.Player
import org.bukkit.event.inventory.ClickType
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.inventory.Inventory
import org.bukkit.inventory.InventoryHolder
import org.bukkit.inventory.ItemStack
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Hardcoded, **non-editable** in-game admin crate editor GUI.
 *
 * Unlike player-facing menus (which live in customizable XaliMenu `.conf` files), admin crate editor menus are fixed
 * programmatic inventories owned directly by XaliCrates so they cannot be altered or broken by menu configurations.
 *
 * Each screen is a set of buttons made together with what they do, so what a click does is what the button under it said,
 * even if the crates changed since. Every change goes through `CrateStore`, which applies it to the file as it is at that
 * moment and refuses one that would leave a crate that does not load.
 */
class CrateEditorManager(private val plugin: XaliCrates) {
    private val chatPrompts = ConcurrentHashMap<UUID, (String) -> Unit>()

    /** What a click on a button does. [cursor] is a copy of the item on the cursor on screens that take one, else null. */
    private fun interface Button {
        fun click(player: Player, click: ClickType, cursor: ItemStack?)
    }

    private class Screen(
        /** Whether items of the player's own inventory can be picked up, to be put on a button. */
        val takesItems: Boolean,
    ) : InventoryHolder {
        lateinit var inv: Inventory
        val buttons = HashMap<Int, Button>()
        override fun getInventory(): Inventory = inv

        fun put(slot: Int, stack: ItemStack, button: Button? = null) {
            inv.setItem(slot, stack)
            if (button != null) buttons[slot] = button
        }
    }

    fun isEditorInventory(inventory: Inventory?): Boolean = inventory?.getHolder(false) is Screen

    fun takesItems(inventory: Inventory?): Boolean = (inventory?.getHolder(false) as? Screen)?.takesItems == true

    fun hasChatPrompt(playerId: UUID): Boolean = chatPrompts.containsKey(playerId)

    fun handleChat(player: Player, message: String): Boolean {
        val handler = chatPrompts.remove(player.uniqueId) ?: return false
        player.runTask(plugin) {
            if (!player.hasPermission(Permissions.ADMIN_EDIT)) {
                player fail plugin.messageConfig.data.commands.noPermission
                return@runTask
            }
            if (message.equals("cancel", ignoreCase = true)) {
                player send plugin.messageConfig.data.editor.promptCancelled
            } else {
                handler(message)
            }
        }
        return true
    }

    fun forget(playerId: UUID) {
        chatPrompts.remove(playerId)
    }

    fun handleClick(event: InventoryClickEvent) {
        val screen = event.inventory.getHolder(false) as? Screen ?: return
        val resultBefore = event.result
        event.isCancelled = true
        val player = event.whoClicked as? Player ?: return
        if (!player.isOnline || player.isDead) return
        if (!player.hasPermission(Permissions.ADMIN_EDIT)) {
            player.runTask(plugin) { player.closeInventory() }
            player fail plugin.messageConfig.data.commands.noPermission
            return
        }

        // Picking up an item in the player's own inventory is let through on screens that take one (LEFT/RIGHT safe actions only).
        if (event.clickedInventory !== event.view.topInventory) {
            if (event.clickedInventory === player.inventory &&
                GuiGuard.allowBottomPassThrough(screen.takesItems, event.click, event.action) &&
                !GuiGuard.hasMarkedInClick(event)
            ) {
                event.result = resultBefore
            }
            return
        }
        if (!GuiGuard.isHandledClick(event.click)) return

        val button = screen.buttons[event.slot] ?: return
        val click = event.click
        val cursor = if (screen.takesItems) {
            player.itemOnCursor.takeUnless { it.isEmpty || GuiGuard.isGuiItem(it) }?.clone()
        } else null

        // Defer screen transitions and inventory closes out of InventoryClickEvent so Paper finishes cancelling the click first.
        player.runTask(plugin) {
            if (!player.isOnline || player.isDead || player.openInventory.topInventory.getHolder(false) !== screen) return@runTask
            button.click(player, click, cursor)
        }
    }

    // ---- The crate list

    fun openCrateList(player: Player, page: Int = 0) {
        val screen = screen(54, "&8Crate Editor &7(Page ${page + 1})")
        val broken = plugin.problems.keys.filter { it.startsWith("crates/") }.map { it.removePrefix("crates/") }.filter { it !in plugin.crates }
        val ids = (plugin.crates.keys + broken).sorted()

        for ([index, id] in ids.drop(page * PAGE).take(PAGE).withIndex()) {
            val crate = plugin.crates[id]
            if (crate == null) {
                screen.put(contentSlot(index), button(Material.BARRIER, "&c$id &8(not loaded)", problemLines(id))) { p, _, _ ->
                    p fail plugin.messageConfig.data.editor.brokenCrate(plugin.filler, id)
                }
                continue
            }
            val lore = mutableListOf(
                "&7Display: &r${plugin.displayNameOf(id, crate)}",
                "&7Obtain: &f${crate.obtain.name}",
                "&7Animation: &f${crate.opening.animation}",
                "&7Rewards: &f${crate.rewards.size}",
                "&7Placed: &f${plugin.placed.countOf(id)}",
            )
            val warnings = plugin.problems["crates/$id"].orEmpty().size
            if (warnings > 0) lore.add("&e$warnings configuration warning(s)")
            lore.add("")
            lore.add("&eClick to edit this crate")
            val icon = decorated(plugin.items.build(crate.crateItem, amountOverride = 1), "&d$id &8(${if (crate.enabled) "&aON" else "&cOFF"}&8)", lore)
            screen.put(contentSlot(index), icon) { p, _, _ -> openCrateDetail(p, id) }
        }

        if (page > 0) screen.put(45, button(Material.ARROW, "&aPrevious Page")) { p, _, _ -> openCrateList(p, page - 1) }
        screen.put(47, button(Material.EMERALD, "&a+ Create New Crate", ["&7Prompts for a new crate id in chat"])) { p, _, _ ->
            prompt(p, "the new crate id (lowercase letters, digits, _ or -)") { input ->
                val id = input.trim().lowercase()
                if (report(p, plugin.crateStore.create(id, CrateConfig(displayName = "&d$id")))) openCrateDetail(p, id)
            }
        }
        screen.put(49, button(Material.BARRIER, "&cClose")) { p, _, _ -> p.closeInventory() }
        screen.put(51, button(Material.COMPASS, "&bOpen Web Editor", ["&7Starts a /xcrates web session"])) { p, _, _ ->
            p.closeInventory()
            plugin.startWebEditor(p, initialCrate = null, autoReload = true)
        }
        if ((page + 1) * PAGE < ids.size) screen.put(53, button(Material.ARROW, "&aNext Page")) { p, _, _ -> openCrateList(p, page + 1) }

        player.openInventory(screen.inv)
    }

    // ---- One crate

    fun openCrateDetail(player: Player, crateId: String) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: run { openCrateList(player); return }
        val screen = screen(54, "&8Editing Crate: &d$id")
        val reopen = { p: Player -> openCrateDetail(p, id) }
        fun change(p: Player, change: (CrateConfig) -> CrateConfig) = edit(p, id, reopen, change)
        fun ask(p: Player, what: String, current: String?, change: (CrateConfig, String) -> CrateConfig?) = prompt(p, what, current) { input ->
            if (change(crate, input.trim()) == null) refuse(p, input, reopen)
            else edit(p, id, reopen) { latest -> change(latest, input.trim()) ?: latest }
        }

        screen.put(10, toggle("Enabled", crate.enabled)) { p, _, _ -> change(p) { it.copy(enabled = !it.enabled) } }
        screen.put(11, button(Material.CHEST, "&eObtain Method: &f${crate.obtain.name}", ["&7Click to cycle STATIC / DYNAMIC / LUCKY_CHEST"])) { p, _, _ ->
            change(p) {
                val next = ObtainMethod.entries[(it.obtain.ordinal + 1) % ObtainMethod.entries.size]
                it.copy(obtain = next, luckyChest = it.luckyChest ?: LuckyChestConfig().takeIf { next == ObtainMethod.LUCKY_CHEST })
            }
        }
        screen.put(12, toggle("Require Key", crate.key.required, Material.TRIPWIRE_HOOK)) { p, _, _ ->
            change(p) { it.copy(key = it.key.copy(required = !it.key.required)) }
        }
        screen.put(13, button(Material.NETHER_STAR, "&eAnimation: &f${crate.opening.animation}", ["&7Left-click to cycle provided and custom ones", "&7Right-click to type an id"])) { p, click, _ ->
            if (click.isRightClick) {
                ask(p, "the animation id (instant, provided, or a file in animations/)", crate.opening.animation) { c, input ->
                    val name = input.lowercase()
                    c.copy(opening = c.opening.copy(animation = name)).takeIf { name in animationIds() }
                }
            } else {
                change(p) {
                    val all = animationIds()
                    it.copy(opening = it.opening.copy(animation = all[(all.indexOf(it.opening.animation.lowercase()) + 1) % all.size]))
                }
            }
        }
        screen.put(14, button(Material.CLOCK, "&eCooldown: &f${crate.cooldown.duration}", ["&7Click to type a duration (0s, 30s, 5m, 1h 30m)"])) { p, _, _ ->
            ask(p, "the cooldown duration (e.g. 0s, 30s, 5m, 1h)", crate.cooldown.duration) { c, input -> c.copy(cooldown = c.cooldown.copy(duration = input)) }
        }
        screen.put(15, button(Material.GOLD_INGOT, "&eCost: &f${crate.cost.amount}", ["&7Click to type a Vault cost (0 = free)"])) { p, _, _ ->
            ask(p, "the Vault cost number (0 for free)", crate.cost.amount.toString()) { c, input ->
                number(input)?.let { c.copy(cost = c.cost.copy(amount = it)) }
            }
        }
        screen.put(16, toggle("Allow Skip Animation", crate.opening.allowSkip, Material.FEATHER)) { p, _, _ ->
            change(p) { it.copy(opening = it.opening.copy(allowSkip = !it.opening.allowSkip)) }
        }

        screen.put(19, button(Material.ITEM_FRAME, "&eSet Crate Item from Main Hand", ["&7Current: &f${crate.crateItem.material}", "&7Hold an item and click to apply"])) { p, _, _ ->
            held(p)?.let { item -> change(p) { it.copy(crateItem = plugin.items.fromItemStack(item)) } }
        }
        screen.put(20, button(Material.NAME_TAG, "&eSet Key Item from Main Hand", ["&7Current: &f${crate.key.item.material}", "&7Keys already handed out keep their look"])) { p, _, _ ->
            held(p)?.let { item -> change(p) { it.copy(key = it.key.copy(item = plugin.items.fromItemStack(item))) } }
        }
        screen.put(21, button(Material.DIAMOND, "&bEdit Rewards &7(${crate.rewards.size})", ["&7View, edit, reorder or add rewards"])) { p, _, _ -> openRewardsList(p, id, 0) }
        screen.put(22, button(Material.PAPER, "&eDisplay Name", ["&7Current: &r${plugin.displayNameOf(id, crate)}", "&7Click to type a new one"])) { p, _, _ ->
            ask(p, "the new display name", crate.displayName) { c, input -> c.copy(displayName = input) }
        }
        screen.put(23, button(Material.SHIELD, "&ePermission", ["&7Current: &f${crate.permission ?: "none"}", "&7Click to type one ('none' clears)"])) { p, _, _ ->
            ask(p, "the permission node (or 'none' to clear)", crate.permission) { c, input -> c.copy(permission = optional(input)) }
        }
        screen.put(24, toggle("Cooldown per Placed Crate", crate.cooldown.perLocation, Material.RECOVERY_COMPASS)) { p, _, _ ->
            change(p) { it.copy(cooldown = it.cooldown.copy(perLocation = !it.cooldown.perLocation)) }
        }
        screen.put(25, toggle("Key OR Money", crate.cost.keyOrEconomy, Material.EMERALD, "&7Yes: either pays. No: both are needed.")) { p, _, _ ->
            change(p) { it.copy(cost = it.cost.copy(keyOrEconomy = !it.cost.keyOrEconomy)) }
        }

        screen.put(28, button(Material.HOPPER, "&eFull Inventory: &f${crate.opening.fullInventory?.name ?: "from config.yml"}", ["&7Click to cycle"])) { p, _, _ ->
            change(p) {
                val choices: List<FullInventoryPolicy?> = listOf(null) + FullInventoryPolicy.entries
                it.copy(opening = it.opening.copy(fullInventory = choices[(choices.indexOf(it.opening.fullInventory) + 1) % choices.size]))
            }
        }
        val slots = crate.opening.requiredSlots
        screen.put(29, button(Material.BUNDLE, "&eRequired Free Slots: &f${if (slots < 0) "from config.yml" else slots}", ["&7Left-click +1 | Right-click -1"])) { p, click, _ ->
            change(p) { it.copy(opening = it.opening.copy(requiredSlots = (it.opening.requiredSlots + if (click.isRightClick) -1 else 1).coerceIn(-1, 36))) }
        }
        screen.put(30, toggle("Hologram", crate.hologram.enabled, Material.ARMOR_STAND)) { p, _, _ ->
            change(p) { it.copy(hologram = it.hologram.copy(enabled = !it.hologram.enabled)) }
        }
        screen.put(31, listButton(Material.OAK_SIGN, "Hologram Lines", crate.hologram.lines)) { p, click, _ ->
            editList(p, id, reopen, click, "the hologram line to add", { it.hologram.lines }) { c, lines -> c.copy(hologram = c.hologram.copy(lines = lines)) }
        }
        screen.put(32, button(Material.COMPARATOR, "&eKey Source: &f${crate.key.source?.name ?: "from config.yml"}", [
            "&7Effective: &f${plugin.keys.effectiveKeySource(crate).name}",
            "&7Click to cycle PHYSICAL_FIRST / VIRTUAL_FIRST / PHYSICAL_ONLY / VIRTUAL_ONLY",
        ])) { p, _, _ ->
            change(p) {
                val choices: List<KeySource?> = listOf(null) + KeySource.entries
                it.copy(key = it.key.copy(source = choices[(choices.indexOf(it.key.source) + 1) % choices.size]))
            }
        }
        if (!crate.isMultiCrate) {
            screen.put(33, button(Material.TRIAL_KEY, "&aGive Yourself a Key", ["&7Left-click 1 | Shift-click 10", "&7Needs ${Permissions.ADMIN_GIVE}"])) { p, click, _ ->
                if (!allowed(p, Permissions.ADMIN_GIVE)) return@put
                val amount = if (click.isShiftClick) 10 else 1
                plugin.keys.givePhysicalKeys(p, id, amount, "editor:${p.name}")
                p send plugin.messageConfig.data.admin.gaveKeySelf(plugin.filler, amount, plugin.displayNameOf(id, crate), "physical")
            }
        }
        screen.put(34, button(Material.ENDER_CHEST, "&aGive Yourself the Crate Item", ["&7Needs ${Permissions.ADMIN_GIVE}"])) { p, _, _ ->
            if (!allowed(p, Permissions.ADMIN_GIVE)) return@put
            plugin.keys.givePhysicalCrates(p, id, 1)
            p send plugin.messageConfig.data.admin.gaveCrateSelf(plugin.filler, 1, plugin.displayNameOf(id, crate), "physical")
        }

        if (!crate.isMultiCrate) {
            screen.put(37, button(Material.SPYGLASS, "&bPreview Rewards")) { p, _, _ ->
                p.closeInventory()
                if (!plugin.menuHook.openPreview(p, id)) p fail plugin.messageConfig.data.commands.previewMenuMissing
            }
            screen.put(38, button(Material.FIREWORK_ROCKET, "&bTest Open", ["&7Opens it for you without a key, cost or cooldown.", "&cThe rewards are real.", "&7Needs ${Permissions.ADMIN}"])) { p, _, _ ->
                if (!allowed(p, Permissions.ADMIN)) return@put
                p.closeInventory()
                plugin.openService.open(p, id, null, force = true, virtual = true, silent = true)
            }
        }
        screen.put(39, button(Material.LODESTONE, "&ePlaced Crates &7(${plugin.placed.countOf(id)})", ["&7Teleport to them or remove them"])) { p, _, _ -> openPlaced(p, id, 0) }
        screen.put(40, button(Material.WRITABLE_BOOK, "&eDuplicate Crate", ["&7Prompts for the copy's id"])) { p, _, _ ->
            prompt(p, "the id of the copy") { input ->
                val copy = input.trim().lowercase()
                if (report(p, plugin.crateStore.copy(id, copy))) openCrateDetail(p, copy)
            }
        }
        val problems = plugin.problems["crates/$id"].orEmpty()
        if (problems.isNotEmpty()) screen.put(41, button(Material.REDSTONE_TORCH, "&eProblems &7(${problems.size})", problemLines(id)))
        screen.put(42, button(Material.GLOW_ITEM_FRAME, "&ePhysical Key Location: &f${crate.key.physicalLocation?.name ?: "from config.yml"}", [
            "&7Effective: &f${plugin.keys.effectivePhysicalLocation(crate).name}",
            "&7Click to cycle INVENTORY / EITHER_HAND / MAIN_HAND",
        ])) { p, _, _ ->
            change(p) {
                val choices: List<PhysicalKeyLocation?> = listOf(null) + PhysicalKeyLocation.entries
                it.copy(key = it.key.copy(physicalLocation = choices[(choices.indexOf(it.key.physicalLocation) + 1) % choices.size]))
            }
        }
        screen.put(43, button(Material.TNT, "&cDelete Crate", ["&7Asks first"])) { p, _, _ ->
            confirm(p, "&cDelete crate $id?", ["&7Removes its file (kept as .bak)", "&7and its ${plugin.placed.countOf(id)} placed crate(s).", "&7Blocks stay in the world."], reopen) { q ->
                if (plugin.crateStore.delete(id)) {
                    plugin.placed.removeAllOf(id, clearBlock = false)
                    q pass plugin.messageConfig.data.editor.deleted(plugin.filler, id)
                }
                openCrateList(q)
            }
        }

        screen.put(45, button(Material.ARROW, "&eBack to Crates")) { p, _, _ -> openCrateList(p) }
        val keyProt = plugin.itemProtection.effectiveKeyProtection(crate)
        val crateProt = plugin.itemProtection.effectiveCrateProtection(crate)
        screen.put(
            47,
            button(
                Material.TOTEM_OF_UNDYING,
                "&eGround Item Protection",
                [
                    "&7Key: &f${ItemProtectionRules.describe(keyProt)}",
                    "&7Crate item: &f${ItemProtectionRules.describe(crateProt)}",
                    "&7Click to configure invulnerable, no-despawn & void-rescue",
                ],
            ),
        ) { p, _, _ -> openProtection(p, id) }
        screen.put(49, button(Material.BARRIER, "&cClose")) { p, _, _ -> p.closeInventory() }
        screen.put(53, button(Material.COMPASS, "&bEdit in Web Editor", ["&7Starts a /xcrates web $id session"])) { p, _, _ ->
            p.closeInventory()
            plugin.startWebEditor(p, initialCrate = id, autoReload = true)
        }

        player.openInventory(screen.inv)
    }

    /** Per-crate ground-item protection screen (cycles each flag through inherit / ON / OFF). */
    fun openProtection(player: Player, crateId: String) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: run { openCrateList(player); return }
        val screen = screen(36, "&8Item Protection: &d$id")
        val reopen = { p: Player -> openProtection(p, id) }
        fun change(p: Player, change: (CrateConfig) -> CrateConfig) = edit(p, id, reopen, change)
        fun cycle(current: Boolean?): Boolean? = when (current) {
            null -> true
            true -> false
            false -> null
        }
        fun protButton(material: Material, label: String, override: Boolean?, effective: Boolean, note: String): ItemStack {
            val raw = when (override) {
                null -> "&7from config.yml"
                true -> "&aON"
                false -> "&cOFF"
            }
            val eff = if (effective) "&aON" else "&cOFF"
            return button(material, "&e$label: $raw", ["&7Effective: $eff", note, "&7Click to cycle inherit / ON / OFF"])
        }

        val keyEff = plugin.itemProtection.effectiveKeyProtection(crate)
        val crateEff = plugin.itemProtection.effectiveCrateProtection(crate)

        // Row 1: Physical key protection
        screen.put(10, button(Material.TRIPWIRE_HOOK, "&dPhysical Key Protection", ["&7Overrides keys.protection in config.yml"]))
        screen.put(
            12,
            protButton(Material.LAVA_BUCKET, "Key Invulnerable", crate.key.protection.invulnerable, keyEff.invulnerable, "&7Blocks lava, fire, cactus, explosions, lightning & mob pickup"),
        ) { p, _, _ ->
            change(p) { it.copy(key = it.key.copy(protection = it.key.protection.copy(invulnerable = cycle(it.key.protection.invulnerable)))) }
        }
        screen.put(
            14,
            protButton(Material.CLOCK, "Key No Despawn", crate.key.protection.noDespawn, keyEff.noDespawn, "&7Prevents dropped keys from despawning"),
        ) { p, _, _ ->
            change(p) { it.copy(key = it.key.copy(protection = it.key.protection.copy(noDespawn = cycle(it.key.protection.noDespawn)))) }
        }
        screen.put(
            16,
            protButton(Material.ENDER_PEARL, "Key Void Rescue", crate.key.protection.voidRescue, keyEff.voidRescue, "&7Teleports out of the void or converts to a virtual key"),
        ) { p, _, _ ->
            change(p) { it.copy(key = it.key.copy(protection = it.key.protection.copy(voidRescue = cycle(it.key.protection.voidRescue)))) }
        }

        // Row 2: Physical crate item protection
        screen.put(19, button(Material.CHEST, "&dPhysical Crate Item Protection", ["&7Overrides crates.protection in config.yml"]))
        screen.put(
            21,
            protButton(Material.LAVA_BUCKET, "Crate Invulnerable", crate.crateProtection.invulnerable, crateEff.invulnerable, "&7Blocks lava, fire, cactus, explosions, lightning & mob pickup"),
        ) { p, _, _ ->
            change(p) { it.copy(crateProtection = it.crateProtection.copy(invulnerable = cycle(it.crateProtection.invulnerable))) }
        }
        screen.put(
            23,
            protButton(Material.CLOCK, "Crate No Despawn", crate.crateProtection.noDespawn, crateEff.noDespawn, "&7Prevents dropped crate items from despawning"),
        ) { p, _, _ ->
            change(p) { it.copy(crateProtection = it.crateProtection.copy(noDespawn = cycle(it.crateProtection.noDespawn))) }
        }
        screen.put(
            25,
            protButton(Material.ENDER_PEARL, "Crate Void Rescue", crate.crateProtection.voidRescue, crateEff.voidRescue, "&7Teleports out of the void or converts to a virtual crate"),
        ) { p, _, _ ->
            change(p) { it.copy(crateProtection = it.crateProtection.copy(voidRescue = cycle(it.crateProtection.voidRescue))) }
        }

        screen.put(27, button(Material.ARROW, "&eBack to Crate")) { p, _, _ -> openCrateDetail(p, id) }
        screen.put(31, button(Material.BARRIER, "&cClose")) { p, _, _ -> p.closeInventory() }

        player.openInventory(screen.inv)
    }

    // ---- Rewards

    fun openRewardsList(player: Player, crateId: String, page: Int = 0) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: run { openCrateList(player); return }
        val screen = screen(54, "&8Rewards: &d$id &7(Page ${page + 1})", takesItems = true)
        val reopen = { p: Player -> openRewardsList(p, id, page) }

        for ([index, rewardId] in crate.rewards.keys.drop(page * PAGE).take(PAGE).withIndex()) {
            val reward = crate.rewards.getValue(rewardId)
            val percent = RewardRoller.formatPercent(RewardRoller.probabilityPercent(crate, rewardId))
            val stack = plugin.items.buildRewardPreviewItem(id, rewardId) ?: ItemStack(Material.DIAMOND)
            stack.editMeta { meta ->
                meta.lore(
                    meta.lore().orEmpty() + lines(
                        listOf(
                            "",
                            "&8ID: &7$rewardId &8| Weight: &f${reward.weight} &8(&e$percent%&8)",
                            "&eClick to edit",
                            "&7Shift-left: earlier | Shift-right: later",
                        ),
                    ),
                )
            }
            screen.put(contentSlot(index), GuiGuard.mark(stack)) { p, click, _ ->
                if (click.isShiftClick) edit(p, id, reopen) { move(it, rewardId, if (click.isLeftClick) -1 else 1) }
                else openRewardDetail(p, id, rewardId)
            }
        }

        if (page > 0) screen.put(45, button(Material.ARROW, "&aPrevious Page")) { p, _, _ -> openRewardsList(p, id, page - 1) }
        screen.put(48, button(Material.ARROW, "&eBack to Crate")) { p, _, _ -> openCrateDetail(p, id) }
        screen.put(49, button(Material.HOPPER, "&aDrop Item Here to Add Reward", ["&7Pick up an item and click here", "&7to make a reward that gives it"])) { p, _, cursor ->
            if (cursor != null) {
                val spec = plugin.items.fromItemStack(cursor)
                var added = ""
                edit(p, id, reopen) { latest ->
                    added = freeRewardId(latest, cursor.type.key.key)
                    latest.copy(rewards = latest.rewards + (added to RewardConfig(weight = 10.0, displayItem = spec, giveItem = GiveItemConfig(enabled = true))))
                }
            }
        }
        screen.put(50, button(Material.BARRIER, "&cClose")) { p, _, _ -> p.closeInventory() }
        if ((page + 1) * PAGE < crate.rewards.size) screen.put(53, button(Material.ARROW, "&aNext Page")) { p, _, _ -> openRewardsList(p, id, page + 1) }

        player.openInventory(screen.inv)
    }

    fun openRewardDetail(player: Player, crateId: String, rewardId: String) {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: run { openCrateList(player); return }
        val reward = crate.rewards[rewardId] ?: run { openRewardsList(player, id); return }
        val screen = screen(54, "&8Reward: &d$rewardId")
        val reopen = { p: Player -> openRewardDetail(p, id, rewardId) }
        fun withReward(c: CrateConfig, change: (RewardConfig) -> RewardConfig): CrateConfig {
            val latest = c.rewards[rewardId] ?: return c
            return c.copy(rewards = c.rewards + (rewardId to change(latest)))
        }
        fun change(p: Player, change: (RewardConfig) -> RewardConfig) = edit(p, id, reopen) { withReward(it, change) }
        fun ask(p: Player, what: String, current: String?, change: (RewardConfig, String) -> RewardConfig?) = prompt(p, what, current) { input ->
            if (change(reward, input.trim()) == null) refuse(p, input, reopen)
            else change(p) { latest -> change(latest, input.trim()) ?: latest }
        }

        screen.put(4, GuiGuard.mark(plugin.items.buildRewardPreviewItem(id, rewardId) ?: ItemStack(Material.DIAMOND)))

        val percent = RewardRoller.formatPercent(RewardRoller.probabilityPercent(crate, rewardId))
        screen.put(10, button(Material.PAPER, "&eWeight: &f${reward.weight} &7($percent%)", ["&7Left-click +5 | Right-click -5 | Shift-click to type"])) { p, click, _ ->
            if (click.isShiftClick) ask(p, "the new weight", reward.weight.toString()) { r, input -> number(input)?.let { r.copy(weight = it) } }
            else change(p) { it.copy(weight = (it.weight + if (click.isLeftClick) 5.0 else -5.0).coerceAtLeast(0.0)) }
        }
        screen.put(11, button(Material.AMETHYST_SHARD, "&eRarity: &f${reward.rarity}", ["&7Left-click to cycle the crate's tiers", "&7Right-click to type one"])) { p, click, _ ->
            if (click.isRightClick) ask(p, "the rarity tier id", reward.rarity) { r, input -> r.copy(rarity = input.lowercase().ifEmpty { "default" }) }
            else {
                val tiers = (listOf("default") + crate.tiers.keys).distinct()
                change(p) { it.copy(rarity = tiers[(tiers.indexOf(it.rarity) + 1) % tiers.size]) }
            }
        }
        screen.put(12, toggle("Give Display Item", reward.giveItem.enabled)) { p, _, _ -> change(p) { it.copy(giveItem = it.giveItem.copy(enabled = !it.giveItem.enabled)) } }
        screen.put(13, toggle("Guaranteed", reward.guaranteed, note = "&7Always given besides what is rolled")) { p, _, _ -> change(p) { it.copy(guaranteed = !it.guaranteed) } }
        screen.put(14, toggle("Fallback Only", reward.fallbackOnly, note = "&7Left out of random rolls")) { p, _, _ -> change(p) { it.copy(fallbackOnly = !it.fallbackOnly) } }
        screen.put(15, button(Material.CHEST_MINECART, "&eXaliRedeem Mode: &f${reward.redeem.mode.name}", ["&7Click to cycle AUTO / ALWAYS / NEVER"])) { p, _, _ ->
            change(p) { it.copy(redeem = it.redeem.copy(mode = RedeemDeliveryMode.entries[(it.redeem.mode.ordinal + 1) % RedeemDeliveryMode.entries.size])) }
        }
        screen.put(16, button(Material.COMPARATOR, "&eDisplay Amount: &f${reward.displayItem.amount}", ["&7Left-click +1 | Right-click -1 | Shift-click to type"])) { p, click, _ ->
            if (click.isShiftClick) {
                ask(p, "the amount (1 to 99)", reward.displayItem.amount.toString()) { r, input ->
                    input.toIntOrNull()?.takeIf { it in 1..99 }?.let { r.copy(displayItem = r.displayItem.copy(amount = it)) }
                }
            } else {
                change(p) { it.copy(displayItem = it.displayItem.copy(amount = (it.displayItem.amount + if (click.isLeftClick) 1 else -1).coerceIn(1, 99))) }
            }
        }

        screen.put(19, button(Material.ITEM_FRAME, "&eSet Display Item from Main Hand", ["&7Hold an item and click to apply"])) { p, _, _ ->
            held(p)?.let { item -> change(p) { it.copy(displayItem = plugin.items.fromItemStack(item)) } }
        }
        screen.put(20, button(Material.NAME_TAG, "&eDisplay Name", ["&7Current: &r${reward.displayItem.name ?: "the item's own"}", "&7Click to type one ('none' clears)"])) { p, _, _ ->
            ask(p, "the reward's name (or 'none')", reward.displayItem.name) { r, input -> r.copy(displayItem = r.displayItem.copy(name = optional(input))) }
        }
        screen.put(21, listButton(Material.WRITABLE_BOOK, "Lore", reward.displayItem.lore)) { p, click, _ ->
            editList(p, id, reopen, click, "the lore line to add", { it.rewards[rewardId]?.displayItem?.lore.orEmpty() }) { c, lore ->
                withReward(c) { it.copy(displayItem = it.displayItem.copy(lore = lore)) }
            }
        }
        screen.put(22, button(
            Material.CHEST,
            "&eExtra Items &7(${reward.items.size})",
            reward.items.take(LIST_SHOWN).map { "&7- &f${it.amount}x ${describe(it)}" } + listOf("", "&aLeft-click: add the item in your main hand", "&cRight-click: remove the last | Shift-right: all"),
        )) { p, click, _ ->
            if (click.isRightClick) change(p) { it.copy(items = if (click.isShiftClick) [] else it.items.dropLast(1)) }
            else held(p)?.let { item -> change(p) { it.copy(items = it.items + plugin.items.fromItemStack(item)) } }
        }
        screen.put(23, listButton(Material.COMMAND_BLOCK, "Console Commands", reward.commands)) { p, click, _ ->
            editList(p, id, reopen, click, "the console command to add (without /)", { it.rewards[rewardId]?.commands.orEmpty() }, { it.removePrefix("/") }) { c, commands ->
                withReward(c) { it.copy(commands = commands) }
            }
        }
        screen.put(24, listButton(Material.REPEATING_COMMAND_BLOCK, "Player Commands", reward.playerCommands)) { p, click, _ ->
            editList(p, id, reopen, click, "the command the winner runs (without /)", { it.rewards[rewardId]?.playerCommands.orEmpty() }, { it.removePrefix("/") }) { c, commands ->
                withReward(c) { it.copy(playerCommands = commands) }
            }
        }
        screen.put(25, listButton(Material.LEAD, "Linked Rewards", reward.linkedRewards)) { p, click, _ ->
            editList(p, id, reopen, click, "the id of a reward that is won with this one", { it.rewards[rewardId]?.linkedRewards.orEmpty() }, accept = { it != rewardId && it in crate.rewards }) { c, linked ->
                withReward(c) { it.copy(linkedRewards = linked) }
            }
        }

        val fallback = reward.fallback
        screen.put(28, button(
            Material.TOTEM_OF_UNDYING,
            "&eFallback: &f${fallback?.let { "${it.reward} when the winner has ${it.permission}" } ?: "none"}",
            ["&7Click to type: &f<permission> <reward id>", "&7or 'none'"],
        )) { p, _, _ ->
            ask(p, "'<permission> <reward id>' or 'none'", fallback?.let { "${it.permission} ${it.reward}" }) { r, input ->
                val parts = input.split(' ').filter { it.isNotEmpty() }
                when {
                    optional(input) == null -> r.copy(fallback = null)
                    parts.size == 2 && parts[1] in crate.rewards && parts[1] != rewardId ->
                        r.copy(fallback = FallbackRewardConfig(permission = parts[0], reward = parts[1]))
                    else -> null
                }
            }
        }
        screen.put(30, button(Material.FIREWORK_ROCKET, "&bGive Yourself This Reward", ["&cThe reward is real.", "&7Needs ${Permissions.ADMIN_GIVE}"])) { p, _, _ ->
            if (!allowed(p, Permissions.ADMIN_GIVE)) return@put
            plugin.openService.grant(p, id, rewardId)
        }
        screen.put(32, button(Material.SLIME_BALL, "&eDuplicate Reward")) { p, _, _ ->
            var copy = rewardId
            edit(p, id, { q -> openRewardDetail(q, id, copy) }) { latest ->
                val source = latest.rewards[rewardId] ?: return@edit latest
                copy = freeRewardId(latest, rewardId)
                latest.copy(rewards = latest.rewards + (copy to source))
            }
        }
        screen.put(34, button(Material.TNT, "&cDelete Reward", ["&cShift-right-click to delete this reward"])) { p, click, _ ->
            if (click == ClickType.SHIFT_RIGHT) edit(p, id, { q -> openRewardsList(q, id) }) { it.copy(rewards = it.rewards - rewardId) }
        }

        screen.put(45, button(Material.ARROW, "&eBack to Rewards")) { p, _, _ -> openRewardsList(p, id) }
        screen.put(49, button(Material.BARRIER, "&cClose")) { p, _, _ -> p.closeInventory() }

        player.openInventory(screen.inv)
    }

    // ---- Placed crates and confirmation

    private fun openPlaced(player: Player, id: String, page: Int) {
        val screen = screen(54, "&8Placed: &d$id &7(Page ${page + 1})")
        val placed = plugin.placed.all().filter { it.crateId == id }.sortedWith(compareBy({ it.world }, { it.x }, { it.z }, { it.y }))
        for ([index, record] in placed.drop(page * PAGE).take(PAGE).withIndex()) {
            val worldLoaded = Bukkit.getWorld(record.world) != null
            val lore = if (worldLoaded) {
                ["&eLeft-click to teleport", "&cShift-right-click to remove the crate"]
            } else {
                ["&7World is not currently loaded", "&cShift-right-click to remove the crate"]
            }
            screen.put(contentSlot(index), button(Material.LODESTONE, "&d${record.world} &f${record.x}, ${record.y}, ${record.z}", lore)) { p, click, _ ->
                if (click == ClickType.SHIFT_RIGHT) {
                    plugin.placed.removeAt(record.blockKey, clearBlock = false, player = p, reason = CrateRemoveReason.COMMAND)
                    openPlaced(p, id, page)
                } else if (click.isLeftClick) {
                    val world = Bukkit.getWorld(record.world)
                    if (world == null) {
                        p fail plugin.messageConfig.data.commands.unknownWorld(plugin.filler, record.world)
                        return@put
                    }
                    val block = Location(world, record.x.toDouble(), record.y.toDouble(), record.z.toDouble())
                    p.closeInventory()
                    p.teleportAsync(block.add(0.5, 1.0, 0.5))
                }
            }
        }
        if (page > 0) screen.put(45, button(Material.ARROW, "&aPrevious Page")) { p, _, _ -> openPlaced(p, id, page - 1) }
        screen.put(48, button(Material.ARROW, "&eBack to Crate")) { p, _, _ -> openCrateDetail(p, id) }
        screen.put(50, button(Material.BARRIER, "&cClose")) { p, _, _ -> p.closeInventory() }
        if ((page + 1) * PAGE < placed.size) screen.put(53, button(Material.ARROW, "&aNext Page")) { p, _, _ -> openPlaced(p, id, page + 1) }
        player.openInventory(screen.inv)
    }

    private fun confirm(player: Player, title: String, lore: List<String>, no: (Player) -> Unit, yes: (Player) -> Unit) {
        val screen = screen(27, title)
        screen.put(11, button(Material.LIME_CONCRETE, "&aKeep It")) { p, _, _ -> no(p) }
        screen.put(15, button(Material.RED_CONCRETE, "&cYes, Delete", lore)) { p, _, _ -> yes(p) }
        player.openInventory(screen.inv)
    }

    // ---- Changes

    /** Applies [change] to the crate's file, says what came of it, and shows [then] again. */
    private fun edit(player: Player, id: String, then: (Player) -> Unit, change: (CrateConfig) -> CrateConfig) {
        report(player, plugin.crateStore.modify(id, change))
        then(player)
    }

    private fun report(player: Player, result: CrateSave): Boolean {
        val msg = plugin.messageConfig.data.editor
        when (result) {
            is CrateSave.Saved -> player send msg.ingameSaved(plugin.filler, result.id)
            CrateSave.Missing -> player fail msg.noFile
            CrateSave.Exists -> player fail msg.exists
            is CrateSave.BadId -> player fail msg.badInput(plugin.filler, result.id)
            is CrateSave.Unreadable -> player fail msg.unreadable(plugin.filler, result.reason)
            is CrateSave.Rejected -> player fail msg.rejected(plugin.filler, result.problems.joinToString("; "))
            is CrateSave.Failed -> player fail msg.notSaved(plugin.filler, result.reason)
        }
        return result is CrateSave.Saved
    }

    /** The buttons of a list of texts: left-click adds one, right-click removes the last, shift-right-click all. */
    private fun editList(
        player: Player,
        id: String,
        then: (Player) -> Unit,
        click: ClickType,
        what: String,
        read: (CrateConfig) -> List<String>,
        clean: (String) -> String = { it },
        accept: (String) -> Boolean = { it.isNotEmpty() },
        write: (CrateConfig, List<String>) -> CrateConfig,
    ) {
        if (click.isRightClick) {
            edit(player, id, then) { write(it, if (click.isShiftClick) [] else read(it).dropLast(1)) }
        } else {
            prompt(player, what) { input ->
                val entry = clean(input.trim())
                if (!accept(entry)) refuse(player, input, then)
                else edit(player, id, then) { write(it, read(it) + entry) }
            }
        }
    }

    private fun refuse(player: Player, input: String, then: (Player) -> Unit) {
        player fail plugin.messageConfig.data.editor.badInput(plugin.filler, input)
        then(player)
    }

    private fun prompt(player: Player, what: String, current: String? = null, onAnswer: (String) -> Unit) {
        player.closeInventory()
        val id = player.uniqueId
        chatPrompts[id] = onAnswer
        player send plugin.messageConfig.data.editor.promptChat(plugin.filler, what)
        if (!current.isNullOrEmpty()) {
            player.sendMessage(
                plugin.messageConfig.data.editor.promptCurrent(plugin.filler, current).toComponent()
                    .clickEvent(ClickEvent.suggestCommand(current.take(256))),
            )
        }
        player.runTaskLater(plugin, 20L * 60L) {
            if (chatPrompts.remove(id, onAnswer) && player.isOnline) {
                player send plugin.messageConfig.data.editor.promptCancelled
            }
        }
    }

    private fun allowed(player: Player, node: String): Boolean {
        if (player.hasPermission(node)) return true
        player fail plugin.messageConfig.data.commands.noPermission
        return false
    }

    private fun held(player: Player): ItemStack? {
        val stack = player.inventory.itemInMainHand
        if (!stack.type.isAir && !GuiGuard.isGuiItem(stack)) return stack.clone()
        player fail plugin.messageConfig.data.editor.holdItem
        return null
    }

    private fun animationIds(): List<String> = (Validation.BUILTIN_ANIMATIONS + plugin.animationConfigs.keys + plugin.extensionRegistry.animationIds).toList()

    private fun problemLines(id: String): List<String> =
        plugin.problems["crates/$id"].orEmpty().take(LIST_SHOWN).map { "&7${it.toString().take(80).verbatim()}" } +
            "&8/xalicrates errors shows them in full"

    // ---- Items

    private fun screen(size: Int, title: String, takesItems: Boolean = false): Screen {
        val screen = Screen(takesItems)
        screen.inv = Bukkit.createInventory(screen, size, title.toComponent())
        val pane = button(Material.GRAY_STAINED_GLASS_PANE, " ")
        val rows = size / 9
        for (slot in 0 until size) {
            if (slot / 9 == 0 || slot / 9 == rows - 1 || slot % 9 == 0 || slot % 9 == 8) screen.inv.setItem(slot, pane)
        }
        return screen
    }

    private fun contentSlot(index: Int): Int = ((index / 7) + 1) * 9 + (index % 7) + 1

    private fun lines(text: List<String>): List<Component> =
        text.map { it.toComponent().decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE) }

    private fun decorated(stack: ItemStack, name: String, lore: List<String>): ItemStack {
        stack.editMeta { meta ->
            meta.customName(name.toComponent().decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
            if (lore.isNotEmpty()) meta.lore(lines(lore))
        }
        return GuiGuard.mark(stack)
    }

    private fun button(material: Material, name: String, lore: List<String> = []): ItemStack = decorated(ItemStack(material), name, lore)

    private fun toggle(name: String, on: Boolean, material: Material? = null, note: String? = null): ItemStack = button(
        material ?: if (on) Material.LIME_DYE else Material.GRAY_DYE,
        "&e$name: ${if (on) "&aYES" else "&cNO"}",
        listOfNotNull(note, "&7Click to toggle"),
    )

    /** A button listing [entries] as they are written, color codes and all. */
    private fun listButton(material: Material, name: String, entries: List<String>): ItemStack = button(
        material,
        "&e$name &7(${entries.size})",
        entries.takeLast(LIST_SHOWN).map { "&7- &f${it.take(60).verbatim()}" } +
            listOf("", "&aLeft-click: add | &cRight-click: remove last", "&cShift-right-click: remove all"),
    )

    private fun describe(item: CrateItem): String = (item.name ?: item.material).take(40)

    internal companion object {
        /** Content slots of a 54 slot screen. */
        const val PAGE = 28
        const val LIST_SHOWN = 8

        fun number(input: String): Double? = input.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }

        fun optional(input: String): String? = input.takeUnless { it.equals("none", ignoreCase = true) || it.isEmpty() }

        /** [base], or `base_2`, `base_3` and so on: a reward id [crate] does not use. */
        fun freeRewardId(crate: CrateConfig, base: String): String {
            var id = base
            var suffix = 2
            while (id in crate.rewards) id = "${base}_${suffix++}"
            return id
        }

        /** [crate] with the reward moved [by] places among its rewards. */
        fun move(crate: CrateConfig, rewardId: String, by: Int): CrateConfig {
            val order = crate.rewards.keys.toMutableList()
            val from = order.indexOf(rewardId)
            if (from < 0) return crate
            order.removeAt(from)
            order.add((from + by).coerceIn(0, order.size), rewardId)
            return crate.copy(rewards = order.associateWith { crate.rewards.getValue(it) })
        }
    }
}
