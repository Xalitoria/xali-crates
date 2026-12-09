package mc.xalitoria.crates.paper.service

import com.destroystokyo.paper.profile.ProfileProperty
import com.xalitoria.util.message.Placeholderable
import com.xalitoria.util.message.toComponent
import io.papermc.paper.datacomponent.DataComponentTypes
import io.papermc.paper.datacomponent.item.CustomModelData
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.model.BannerPatternSpec
import mc.xalitoria.crates.paper.data.model.CrateItem
import mc.xalitoria.crates.paper.data.model.FireworkConfig
import mc.xalitoria.crates.paper.data.model.PotionEffectSpec
import mc.xalitoria.crates.paper.external.CratesExpansion
import mc.xalitoria.crates.paper.external.CustomItemHook
import mc.xalitoria.crates.paper.gui.GuiGuard
import net.kyori.adventure.text.format.TextDecoration
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer
import org.bukkit.Bukkit
import org.bukkit.Color
import org.bukkit.DyeColor
import org.bukkit.FireworkEffect
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.attribute.AttributeModifier
import org.bukkit.block.ShulkerBox
import org.bukkit.block.banner.Pattern
import org.bukkit.entity.Player
import org.bukkit.inventory.EquipmentSlotGroup
import org.bukkit.inventory.ItemFlag
import org.bukkit.inventory.ItemStack
import org.bukkit.inventory.meta.BannerMeta
import org.bukkit.inventory.meta.BlockStateMeta
import org.bukkit.inventory.meta.Damageable
import org.bukkit.inventory.meta.FireworkEffectMeta
import org.bukkit.inventory.meta.FireworkMeta
import org.bukkit.inventory.meta.LeatherArmorMeta
import org.bukkit.inventory.meta.PotionMeta
import org.bukkit.inventory.meta.SkullMeta
import org.bukkit.persistence.PersistentDataType
import org.bukkit.potion.PotionEffect
import java.util.Base64
import java.util.EnumMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Builds Bukkit [ItemStack]s from [CrateItem] definitions and converts existing stacks back into [CrateItem]
 * (for drag-and-drop editing in the in-game crate editor). Tags crate and key items with PDC markers.
 */
class ItemFactory(private val plugin: XaliCrates) {
    val crateTagKey = NamespacedKey(plugin, "crate")
    val keyTagKey = NamespacedKey(plugin, "key")
    val keySerialTagKey = NamespacedKey(plugin, "key_serial")
    val rewardTagKey = NamespacedKey(plugin, "reward")

    private class LegacyKeyMatcher(
        val crateId: String,
        val customName: net.kyori.adventure.text.Component?,
        val lore: List<net.kyori.adventure.text.Component>?,
        val enchants: Map<org.bukkit.enchantments.Enchantment, Int>,
    )

    private class LegacyKeyIndex(
        val cratesRef: Map<String, mc.xalitoria.crates.paper.data.model.CrateConfig>,
        val byMaterial: Map<Material, List<LegacyKeyMatcher>>,
    )

    private class PreviewCache(
        val cratesRef: Map<String, mc.xalitoria.crates.paper.data.model.CrateConfig>,
        val items: ConcurrentHashMap<String, ItemStack> = ConcurrentHashMap(),
    )

    @Volatile
    private var legacyKeyIndex: LegacyKeyIndex? = null

    @Volatile
    private var previewCache: PreviewCache? = null

    private fun legacyKeysByMaterial(): Map<Material, List<LegacyKeyMatcher>> {
        val current = plugin.crates
        legacyKeyIndex?.let { if (it.cratesRef === current) return it.byMaterial }
        val map = EnumMap<Material, MutableList<LegacyKeyMatcher>>(Material::class.java)
        for ([id, crate] in current) {
            if (crate.isMultiCrate || !crate.enabled) continue
            val expected = buildKeyItem(id, 1) ?: continue
            val expectedMeta = expected.itemMeta ?: continue
            map.getOrPut(expected.type) { ArrayList(2) }.add(
                LegacyKeyMatcher(id, expectedMeta.customName(), expectedMeta.lore(), expectedMeta.enchants),
            )
        }
        legacyKeyIndex = LegacyKeyIndex(current, map)
        return map
    }

    fun build(
        spec: CrateItem,
        amountOverride: Int? = null,
        placeholders: Map<String, String> = emptyMap(),
        placeholderable: Placeholderable? = null,
        keepName: Boolean = true,
        keepLore: Boolean = true,
        player: Player? = null,
        expandPapi: Boolean = false,
    ): ItemStack {
        val papi = if (expandPapi && player != null && plugin.hasPlaceholders) CratesExpansion::parse else null
        fun expandText(raw: String, isName: Boolean): String {
            val withPlaceholders = when (placeholderable) {
                is RewardPlaceholderValues -> placeholderable.setPlaceholders(raw, includeDisplayName = !isName)
                null -> raw
                else -> placeholderable.setPlaceholders(raw)
            }
            val withVars = applyVars(withPlaceholders, placeholders)
            return if (papi != null) PlayerPlaceholders.applyWithPapi(player, withVars, papi) else PlayerPlaceholders.apply(player, withVars)
        }
        val decoded = spec.data?.let(::decodeItem)
        val stack = if (decoded != null) {
            decoded.editMeta { meta ->
                val pdc = meta.persistentDataContainer
                pdc.remove(crateTagKey)
                pdc.remove(keyTagKey)
                pdc.remove(keySerialTagKey)
                pdc.remove(rewardTagKey)
                pdc.remove(GuiGuard.GUI_ITEM_MARK)
            }
            decoded
        } else {
            resolveBaseStack(PlayerPlaceholders.apply(player, spec.material)).clone()
        }
        stack.amount = (amountOverride ?: spec.amount).coerceIn(1, 99)

        stack.editMeta { meta ->
            if (keepName && spec.name != null) {
                val renderedName = expandText(spec.name, isName = true)
                meta.customName(renderedName.toComponent().decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE))
            } else if (!keepName) {
                meta.customName(null)
            }
            if (keepLore && spec.lore.isNotEmpty()) {
                meta.lore(
                    spec.lore.map {
                        val renderedLine = expandText(it, isName = false)
                        renderedLine.toComponent().decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)
                    },
                )
            } else if (!keepLore) {
                meta.lore(null)
            }
            if (spec.unbreakable) meta.isUnbreakable = true
            if (spec.glow) meta.setEnchantmentGlintOverride(true)
            if (spec.damage > 0 && meta is Damageable) meta.damage = spec.damage
            if (!spec.itemModel.isNullOrBlank()) {
                NamespacedKey.fromString(spec.itemModel)?.let { meta.itemModel = it }
            }

            if (spec.enchantments.isNotEmpty()) {
                val enchRegistry = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT)
                for ([name, level] in spec.enchantments) {
                    val key = NamespacedKey.fromString(normalizeKey(name)) ?: continue
                    val ench = enchRegistry.get(key) ?: continue
                    meta.addEnchant(ench, level, true)
                }
            }

            for (flagName in spec.flags) {
                runCatching { ItemFlag.valueOf(flagName.uppercase()) }.getOrNull()?.let { meta.addItemFlags(it) }
            }

            if (spec.color != null) {
                parseColor(spec.color)?.let { color ->
                    when (meta) {
                        is LeatherArmorMeta -> meta.setColor(color)
                        is PotionMeta -> meta.color = color
                    }
                }
            }

            if (spec.potionEffects.isNotEmpty() && meta is PotionMeta) {
                val potRegistry = RegistryAccess.registryAccess().getRegistry(RegistryKey.MOB_EFFECT)
                for (eff in spec.potionEffects) {
                    val type = potRegistry.get(NamespacedKey.fromString(normalizeKey(eff.effect)) ?: continue) ?: continue
                    meta.addCustomEffect(PotionEffect(type, eff.duration, eff.amplifier), true)
                }
            }

            if (spec.patterns.isNotEmpty() && meta is BannerMeta) {
                val patRegistry = RegistryAccess.registryAccess().getRegistry(RegistryKey.BANNER_PATTERN)
                for (pat in spec.patterns) {
                    val patternType = patRegistry.get(NamespacedKey.fromString(normalizeKey(pat.pattern)) ?: continue) ?: continue
                    val dye = runCatching { DyeColor.valueOf(pat.color.uppercase()) }.getOrDefault(DyeColor.WHITE)
                    meta.addPattern(Pattern(dye, patternType))
                }
            }

            if (spec.firework != null) {
                val effect = buildFireworkEffect(spec.firework)
                when (meta) {
                    is FireworkMeta -> {
                        meta.power = spec.firework.power.coerceIn(0, 4)
                        meta.addEffect(effect)
                    }
                    is FireworkEffectMeta -> meta.effect = effect
                }
            }

            if (spec.attributes.isNotEmpty()) {
                val attrRegistry = RegistryAccess.registryAccess().getRegistry(RegistryKey.ATTRIBUTE)
                for ([idx, attrSpec] in spec.attributes.withIndex()) {
                    val attr = attrRegistry.get(NamespacedKey.fromString(normalizeKey(attrSpec.attribute)) ?: continue) ?: continue
                    val op = runCatching { AttributeModifier.Operation.valueOf(attrSpec.operation.uppercase()) }
                        .getOrDefault(AttributeModifier.Operation.ADD_NUMBER)
                    val slot = attrSpec.slot?.let { parseSlotGroup(it) } ?: EquipmentSlotGroup.ANY
                    val mod = AttributeModifier(NamespacedKey(plugin, "attr_${idx}_${attr.key.key}"), attrSpec.amount, op, slot)
                    meta.addAttributeModifier(attr, mod)
                }
            }
        }
        if (spec.customModelData > 0) {
            stack.setData(
                DataComponentTypes.CUSTOM_MODEL_DATA,
                CustomModelData.customModelData().addFloat(spec.customModelData.toFloat()).build(),
            )
        }
        return stack
    }

    fun buildCrateItem(crateId: String, amount: Int = 1, player: Player? = null): ItemStack? {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return null
        val stack = build(crate.crateItem, amountOverride = amount, player = player)
        stack.editMeta { it.persistentDataContainer.set(crateTagKey, PersistentDataType.STRING, id) }
        return stack
    }

    /**
     * What the key of [crateId] looks like. It carries no serial, so it opens nothing (unless `keys.accept-untracked`):
     * it is for menus and for comparing. A key to hand out comes from [buildIssuedKey].
     */
    fun buildKeyItem(crateId: String, amount: Int = 1, player: Player? = null): ItemStack? = buildKey(crateId, amount, NO_SERIAL, player)

    /** The item of the one key recorded as [serial]. It never stacks: one item is one use. */
    fun buildIssuedKey(crateId: String, serial: UUID, player: Player? = null): ItemStack? {
        val stack = buildKey(crateId, 1, serial.toString().take(8), player) ?: return null
        stack.editMeta { it.persistentDataContainer.set(keySerialTagKey, PersistentDataType.STRING, serial.toString()) }
        stack.setData(DataComponentTypes.MAX_STACK_SIZE, 1)
        return stack
    }

    private fun buildKey(crateId: String, amount: Int, shortSerial: String, player: Player? = null): ItemStack? {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return null
        val stack = build(crate.key.item, amountOverride = amount, placeholders = mapOf("%serial%" to shortSerial), player = player)
        stack.editMeta { it.persistentDataContainer.set(keyTagKey, PersistentDataType.STRING, id) }
        return stack
    }

    /**
     * The serial written on a key item, or null when it has none. Item data can be written by anyone in creative mode: a
     * serial that cannot be read is the all-zero one, which was never made.
     */
    fun keySerialOf(stack: ItemStack?): UUID? {
        if (stack == null || stack.type.isAir) return null
        val data = stack.persistentDataContainer
        if (!data.has(keySerialTagKey)) return null
        val raw = if (data.has(keySerialTagKey, PersistentDataType.STRING)) data.get(keySerialTagKey, PersistentDataType.STRING) else null
        return raw?.takeIf { it.length == 36 }?.let { runCatching { UUID.fromString(it) }.getOrNull() } ?: FORGED_SERIAL
    }

    /** Whether the item says it is a key because XaliCrates tagged it, not because it looks like one. */
    fun hasKeyTag(stack: ItemStack): Boolean = stack.persistentDataContainer.has(keyTagKey)

    fun buildRewardPreviewItem(crateId: String, rewardId: String, player: Player? = null): ItemStack? {
        val id = crateId.lowercase()
        val currentCrates = plugin.crates
        val crate = currentCrates[id] ?: return null
        val reward = crate.rewards[rewardId] ?: return null
        val rollCtx = if (player != null) plugin.openService.rollContextFor(player, id) else RollContext.DEFAULT
        val dynamic = player != null && (
            PlayerPlaceholders.hasDynamicPlaceholders(reward.displayItem) ||
                RewardPlaceholders.hasPerPlayerTokens(reward.displayItem, plugin.hasPlaceholders) ||
                (rollCtx !== RollContext.DEFAULT && RewardPlaceholders.hasChanceTokens(reward.displayItem))
            )
        val cache = if (dynamic) {
            null
        } else {
            previewCache?.takeIf { it.cratesRef === currentCrates }
                ?: PreviewCache(currentCrates).also { previewCache = it }
        }
        val cacheKey = "$id/$rewardId"
        cache?.items?.get(cacheKey)?.let { return it.clone() }
        val values = RewardPlaceholders.compute(
            crateId = id,
            crate = crate,
            crateDisplayName = plugin.displayNameOf(id, crate),
            rewardId = rewardId,
            reward = reward,
            rollCtx = if (dynamic) rollCtx else RollContext.DEFAULT,
        )
        val stack = build(
            spec = reward.displayItem,
            placeholderable = values,
            player = if (dynamic) player else null,
            expandPapi = dynamic && plugin.hasPlaceholders,
        )
        stack.editMeta { it.persistentDataContainer.set(rewardTagKey, PersistentDataType.STRING, rewardId) }
        if (cache != null) {
            cache.items[cacheKey] = stack
            return stack.clone()
        }
        return stack
    }

    fun buildRewardGrantItem(crateId: String, rewardId: String, player: Player? = null): ItemStack? {
        val id = crateId.lowercase()
        val crate = plugin.crates[id] ?: return null
        val reward = crate.rewards[rewardId] ?: return null
        val rollCtx = if (player != null) plugin.openService.rollContextFor(player, id) else RollContext.DEFAULT
        val crateDisplay = plugin.displayNameOf(id, crate)
        val values = RewardPlaceholders.compute(id, crate, crateDisplay, rewardId, reward, rollCtx)
        val expandPapi = player != null && plugin.hasPlaceholders
        val stack = build(
            spec = reward.displayItem,
            placeholderable = values,
            keepName = reward.giveItem.keepName,
            keepLore = reward.giveItem.keepLore,
            player = player,
            expandPapi = expandPapi,
        )
        if (reward.shulkerContents.isNotEmpty() && stack.itemMeta is BlockStateMeta) {
            val meta = stack.itemMeta as BlockStateMeta
            val state = meta.blockState
            if (state is ShulkerBox) {
                for (childId in reward.shulkerContents) {
                    val child = crate.rewards[childId] ?: continue
                    val childValues = RewardPlaceholders.compute(id, crate, crateDisplay, childId, child, rollCtx)
                    state.inventory.addItem(
                        build(
                            spec = child.displayItem,
                            placeholderable = childValues,
                            keepName = child.giveItem.keepName,
                            keepLore = child.giveItem.keepLore,
                            player = player,
                            expandPapi = expandPapi,
                        ),
                    )
                }
                meta.blockState = state
                stack.itemMeta = meta
            }
        }
        return stack
    }

    fun crateIdOf(stack: ItemStack?): String? {
        if (stack == null || stack.type.isAir) return null
        return stack.persistentDataContainer.get(crateTagKey, PersistentDataType.STRING)
    }

    fun keyCrateIdOf(stack: ItemStack?): String? {
        if (stack == null || stack.type.isAir) return null
        val tagged = stack.persistentDataContainer.get(keyTagKey, PersistentDataType.STRING)
        if (tagged != null) return tagged
        if (plugin.config.data.keys.requirePdcTag) return null
        // Legacy fallback: match by material + display name (+ optional lore/enchants) using cached matchers
        val candidates = legacyKeysByMaterial()[stack.type] ?: return null
        if (!stack.hasItemMeta()) return null
        val actualMeta = stack.itemMeta ?: return null
        val actualName = actualMeta.customName()
        val requireLore = plugin.config.data.keys.requireLore
        val requireEnchants = plugin.config.data.keys.requireEnchants
        val actualLore = if (requireLore) actualMeta.lore() else null
        val actualEnchants = if (requireEnchants) actualMeta.enchants else null
        for (matcher in candidates) {
            if (actualName != matcher.customName) continue
            if (requireLore && actualLore != matcher.lore) continue
            if (requireEnchants && actualEnchants != matcher.enchants) continue
            return matcher.crateId
        }
        return null
    }

    /**
     * Captures a live item as a [CrateItem], for the in-game editor. What the fields can say is written in them; an item
     * with anything else (a head's skin, a filled shulker box, attributes, another plugin's data) is also saved whole as
     * `data`, so the copy is the item that was held. A crate or key mark on it is not copied.
     */
    fun fromItemStack(held: ItemStack): CrateItem {
        val customId = CustomItemHook.identify(held)
        val stack = withoutMarks(held)
        val meta = stack.itemMeta
        val name = meta?.customName()?.let { LEGACY.serialize(it) }
        val amount = stack.amount.coerceIn(1, 99)
        val material = customId ?: stack.type.key.key
        val lore = meta?.lore()?.map { LEGACY.serialize(it) } ?: []
        if (customId != null) return CrateItem(material = material, amount = amount, name = name, lore = lore)
        if (!describedByFields(stack)) {
            val whole = stack.clone().also { it.amount = 1 }
            return CrateItem(material = material, amount = amount, name = name, data = Base64.getEncoder().encodeToString(whole.serializeAsBytes()))
        }
        return CrateItem(
            material = material,
            amount = amount,
            name = name,
            lore = lore,
            glow = meta?.hasEnchantmentGlintOverride() == true && meta.enchantmentGlintOverride,
            damage = (meta as? Damageable)?.damage ?: 0,
            customModelData = stack.getData(DataComponentTypes.CUSTOM_MODEL_DATA)?.floats()?.firstOrNull()?.toInt() ?: 0,
            itemModel = meta?.itemModel?.asString(),
            unbreakable = meta?.isUnbreakable == true,
            enchantments = meta?.enchants?.entries?.associate { it.key.key.asString().removePrefix("minecraft:") to it.value } ?: emptyMap(),
        )
    }

    private fun withoutMarks(held: ItemStack): ItemStack {
        val stack = held.clone()
        val serial = keySerialOf(stack) != null
        stack.editMeta { meta ->
            for (key in listOf(crateTagKey, keyTagKey, keySerialTagKey, rewardTagKey)) meta.persistentDataContainer.remove(key)
        }
        if (serial) stack.resetData(DataComponentTypes.MAX_STACK_SIZE)
        return stack
    }

    /** Whether nothing of [stack] is left once the components [CrateItem]'s fields write are put back to the material's own. */
    private fun describedByFields(stack: ItemStack): Boolean {
        val rest = stack.clone().also { it.amount = 1 }
        for (type in DESCRIBED) rest.resetData(type)
        val model = rest.getData(DataComponentTypes.CUSTOM_MODEL_DATA)
        if (model != null && model.floats().size == 1 && model.floats()[0] % 1f == 0f && model.floats()[0] > 0f &&
            model.flags().isEmpty() && model.strings().isEmpty() && model.colors().isEmpty()
        ) {
            rest.resetData(DataComponentTypes.CUSTOM_MODEL_DATA)
        }
        return rest.isSimilar(ItemStack(rest.type))
    }

    private fun resolveBaseStack(spec: String): ItemStack {
        CustomItemHook.resolve(spec)?.let { return it }
        val lower = spec.lowercase()
        if (lower.startsWith("head:")) {
            val owner = spec.substringAfter(':').trim()
            return ItemStack(Material.PLAYER_HEAD).apply {
                editMeta(SkullMeta::class.java) { meta ->
                    val online = Bukkit.getPlayerExact(owner)
                    if (online != null) {
                        meta.playerProfile = online.playerProfile
                    } else {
                        val cached = Bukkit.getOfflinePlayerIfCached(owner)
                        if (cached != null) meta.owningPlayer = cached
                        else meta.playerProfile = Bukkit.createProfile(owner)
                    }
                }
            }
        }
        if (lower.startsWith("texture:")) {
            val base64 = spec.substringAfter(':')
            return ItemStack(Material.PLAYER_HEAD).apply {
                editMeta(SkullMeta::class.java) { meta ->
                    val profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(base64.toByteArray()), "")
                    profile.setProperty(ProfileProperty("textures", base64))
                    meta.playerProfile = profile
                }
            }
        }
        val cleaned = spec.substringBefore(';').trim()
        val mat = Material.matchMaterial(cleaned) ?: Material.matchMaterial(cleaned.removePrefix("minecraft:")) ?: Material.CHEST
        return ItemStack(if (mat.isItem) mat else Material.CHEST)
    }

    private fun applyVars(text: String, vars: Map<String, String>): String {
        var out = text
        for ([k, v] in vars) out = out.replace(k, v)
        return out
    }

    companion object {
        private val LEGACY = LegacyComponentSerializer.builder().character('&').hexColors().build()

        private val DESCRIBED by lazy {
            listOf(
                DataComponentTypes.CUSTOM_NAME,
                DataComponentTypes.LORE,
                DataComponentTypes.ENCHANTMENTS,
                DataComponentTypes.DAMAGE,
                DataComponentTypes.UNBREAKABLE,
                DataComponentTypes.ITEM_MODEL,
                DataComponentTypes.ENCHANTMENT_GLINT_OVERRIDE,
            )
        }

        /** Upper bound on decoded `item.data` byte blobs to prevent NBT deserialization DoS. */
        private const val MAX_ITEM_DATA_BYTES = 65_536
        private const val MAX_ITEM_DATA_BASE64 = (MAX_ITEM_DATA_BYTES / 3 + 2) * 4

        /** The item saved as [data] (Base64 of the server's own item bytes), or null when it cannot be read or exceeds [MAX_ITEM_DATA_BYTES]. */
        fun decodeItem(data: String): ItemStack? {
            if (data.length > MAX_ITEM_DATA_BASE64) return null
            return runCatching {
                val raw = Base64.getDecoder().decode(data)
                if (raw.size > MAX_ITEM_DATA_BYTES) return null
                ItemStack.deserializeBytes(raw)
            }.getOrNull()
        }

        /** What `%serial%` reads on a key item that has none. */
        private const val NO_SERIAL = "--------"

        /** Sentinel serial returned when a key item has a malformed/forged serial tag. */
        val FORGED_SERIAL = UUID(0L, 0L)

        fun normalizeKey(raw: String): String =
            raw.trim().lowercase().removePrefix("minecraft:").replace(' ', '_')

        fun parseColor(text: String): Color? {
            val clean = text.trim()
            if (clean.startsWith("#") && clean.length == 7) {
                val rgb = clean.substring(1).toIntOrNull(16) ?: return null
                return Color.fromRGB(rgb)
            }
            if (clean.length == 6 && clean.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
                return Color.fromRGB(clean.toInt(16))
            }
            return when (clean.uppercase()) {
                "WHITE" -> Color.WHITE
                "SILVER" -> Color.SILVER
                "GRAY", "GREY" -> Color.GRAY
                "BLACK" -> Color.BLACK
                "RED" -> Color.RED
                "MAROON" -> Color.MAROON
                "YELLOW" -> Color.YELLOW
                "OLIVE" -> Color.OLIVE
                "LIME" -> Color.LIME
                "GREEN" -> Color.GREEN
                "AQUA", "CYAN" -> Color.AQUA
                "TEAL" -> Color.TEAL
                "BLUE" -> Color.BLUE
                "NAVY" -> Color.NAVY
                "FUCHSIA", "MAGENTA" -> Color.FUCHSIA
                "PURPLE" -> Color.PURPLE
                "ORANGE" -> Color.ORANGE
                else -> runCatching { DyeColor.valueOf(clean.uppercase()).color }.getOrNull()
            }
        }

        fun buildFireworkEffect(cfg: FireworkConfig): FireworkEffect {
            val type = runCatching { FireworkEffect.Type.valueOf(cfg.shape.uppercase()) }.getOrDefault(FireworkEffect.Type.STAR)
            val colors = cfg.colors.mapNotNull(::parseColor).ifEmpty { listOf(Color.WHITE) }
            val fades = cfg.fadeColors.mapNotNull(::parseColor)
            return FireworkEffect.builder()
                .with(type)
                .withColor(colors)
                .withFade(fades)
                .flicker(cfg.flicker)
                .trail(cfg.trail)
                .build()
        }

        private fun parseSlotGroup(name: String): EquipmentSlotGroup = when (name.uppercase()) {
            "HAND", "MAINHAND" -> EquipmentSlotGroup.MAINHAND
            "OFF_HAND", "OFFHAND" -> EquipmentSlotGroup.OFFHAND
            "HEAD" -> EquipmentSlotGroup.HEAD
            "CHEST" -> EquipmentSlotGroup.CHEST
            "LEGS" -> EquipmentSlotGroup.LEGS
            "FEET" -> EquipmentSlotGroup.FEET
            "ARMOR" -> EquipmentSlotGroup.ARMOR
            else -> EquipmentSlotGroup.ANY
        }
    }
}
