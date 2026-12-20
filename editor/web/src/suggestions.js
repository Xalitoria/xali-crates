// Contextual tab-completion suggestion provider for XaliCrates web editor fields.
// Combines live server registries (/v1/registries), live document state (crates, rewards, tiers,
// animations, fillers, persistent symbols), and built-in offline Minecraft fallbacks.

import { plain } from './shared/mctext.js'
import { isPlainObject, safeText } from './shared/util.js'

const liveRegistries = {
  materials: [],
  blocks: [],
  sounds: [],
  particles: [],
  enchantments: [],
  entities: [],
  potionEffects: [],
  attributes: [],
  bannerPatterns: [],
  worlds: [],
  menus: [],
  vouchers: [],
  currencies: [],
  extensionAnimations: [],
  extensionEffects: [],
  extensionAmbientEffects: [],
  extensionBehaviors: [],
}

/** Updates cached live registries received from `/v1/registries`. */
export function setLiveRegistries(registries = {}) {
  for (const key of Object.keys(liveRegistries)) {
    if (Array.isArray(registries?.[key])) {
      liveRegistries[key] = registries[key]
    }
  }
}

/** Resets cached live registries (used by tests or when switching to standalone mode). */
export function clearLiveRegistries() {
  for (const key of Object.keys(liveRegistries)) {
    liveRegistries[key] = []
  }
}

const DEFAULT_FALLBACK_ANIMATIONS = [
  'instant', 'open-chest', 'roulette', 'csgo', 'slot-machine', 'match',
  'choose', 'menu', 'enclose', 'discover', 'discover-eula',
]

const DEFAULT_PROVIDED_ANIMATIONS = [
  'open-chest', 'roulette', 'csgo', 'slot-machine', 'match',
  'choose', 'menu', 'enclose', 'discover', 'discover-eula', 'starburst',
]

const CUSTOM_ITEM_PREFIXES = [
  { value: 'head:', label: 'Player skull by name', badge: 'prefix' },
  { value: 'texture:', label: 'Custom base64 skull texture', badge: 'prefix' },
  { value: 'nexo:', label: 'Nexo custom item id', badge: 'prefix' },
  { value: 'itemsadder:', label: 'ItemsAdder namespace:id', badge: 'prefix' },
  { value: 'hdb:', label: 'HeadDatabase head id', badge: 'prefix' },
]

const COMMON_MATERIALS = [
  'chest', 'ender_chest', 'trapped_chest', 'barrel', 'shulker_box', 'tripwire_hook', 'trial_key', 'ominous_trial_key',
  'diamond', 'emerald', 'gold_ingot', 'iron_ingot', 'netherite_ingot', 'nether_star', 'amethyst_shard',
  'diamond_sword', 'netherite_sword', 'diamond_pickaxe', 'netherite_pickaxe', 'bow', 'crossbow', 'trident', 'mace',
  'diamond_helmet', 'diamond_chestplate', 'diamond_leggings', 'diamond_boots', 'elytra', 'totem_of_undying',
  'golden_apple', 'enchanted_golden_apple', 'experience_bottle', 'enchanted_book', 'name_tag', 'saddle',
  'player_head', 'beacon', 'dragon_egg', 'heavy_core', 'heart_of_the_sea',
  'gray_stained_glass_pane', 'black_stained_glass_pane', 'purple_stained_glass_pane', 'magenta_stained_glass_pane',
  'lime_stained_glass_pane', 'red_stained_glass_pane', 'yellow_stained_glass_pane', 'cyan_stained_glass_pane',
  'light_blue_stained_glass_pane', 'white_stained_glass_pane', 'orange_stained_glass_pane', 'pink_stained_glass_pane',
  'arrow', 'barrier', 'paper', 'book', 'compass', 'clock', 'spyglass', 'brush', 'firework_rocket',
]

const COMMON_BLOCKS = [
  'stone', 'deepslate', 'cobblestone', 'coal_ore', 'deepslate_coal_ore', 'iron_ore', 'deepslate_iron_ore',
  'copper_ore', 'deepslate_copper_ore', 'gold_ore', 'deepslate_gold_ore', 'redstone_ore', 'deepslate_redstone_ore',
  'lapis_ore', 'deepslate_lapis_ore', 'diamond_ore', 'deepslate_diamond_ore', 'emerald_ore', 'deepslate_emerald_ore',
  'nether_gold_ore', 'nether_quartz_ore', 'ancient_debris', 'netherrack', 'end_stone', 'obsidian',
  'oak_log', 'spruce_log', 'birch_log', 'jungle_log', 'acacia_log', 'dark_oak_log', 'cherry_log',
  'dirt', 'grass_block', 'sand', 'gravel', 'clay', 'amethyst_cluster',
]

const COMMON_SOUNDS = [
  'block.anvil.land', 'block.anvil.use', 'block.beacon.activate', 'block.chest.close', 'block.chest.open',
  'block.ender_chest.open', 'block.note_block.bass', 'block.note_block.bell', 'block.note_block.chime',
  'block.note_block.harp', 'block.note_block.pling', 'block.vault.open_shutter', 'block.vault.eject_item',
  'entity.ender_dragon.growl', 'entity.enderman.teleport', 'entity.experience_orb.pickup',
  'entity.firework_rocket.blast', 'entity.firework_rocket.launch', 'entity.firework_rocket.twinkle',
  'entity.item.pickup', 'entity.player.levelup', 'entity.villager.no', 'entity.villager.yes',
  'entity.wither.spawn', 'item.totem.use', 'ui.button.click', 'ui.toast.challenge_complete', 'ui.toast.in',
]

const COMMON_PARTICLES = [
  'angry_villager', 'ash', 'bubble', 'campfire_cosy_smoke', 'cherry_leaves', 'cloud', 'composter', 'crit',
  'damage_indicator', 'dragon_breath', 'dust', 'electric_spark', 'enchant', 'enchanted_hit', 'end_rod',
  'explosion', 'firework', 'flame', 'glow', 'happy_villager', 'heart', 'instant_effect', 'lava', 'note',
  'ominous_spawning', 'poof', 'portal', 'rain', 'scrape', 'smoke', 'snowflake', 'soul', 'soul_fire_flame',
  'spark', 'splash', 'totem_of_undying', 'trial_spawner_detection', 'wax_off', 'wax_on', 'witch',
]

const COMMON_ENTITIES = [
  'allay', 'armor_stand', 'axolotl', 'bee', 'blaze', 'breeze', 'cat', 'chicken', 'cow', 'creeper', 'dolphin',
  'end_crystal', 'enderman', 'evoker', 'fox', 'frog', 'ghast', 'goat', 'guardian', 'iron_golem', 'llama',
  'mooshroom', 'panda', 'parrot', 'pig', 'piglin', 'pillager', 'rabbit', 'sheep', 'shulker', 'skeleton',
  'slime', 'sniffer', 'snow_golem', 'spider', 'strider', 'turtle', 'vex', 'villager', 'vindicator',
  'wandering_trader', 'warden', 'witch', 'wither_skeleton', 'wolf', 'zombie',
]

const COMMON_ENCHANTMENTS = [
  'aqua_affinity', 'bane_of_arthropods', 'binding_curse', 'blast_protection', 'breach', 'channeling',
  'density', 'depth_strider', 'efficiency', 'feather_falling', 'fire_aspect', 'fire_protection', 'flame',
  'fortune', 'frost_walker', 'impaling', 'infinity', 'knockback', 'looting', 'loyalty', 'luck_of_the_sea',
  'lure', 'mending', 'multishot', 'piercing', 'power', 'projectile_protection', 'protection', 'punch',
  'quick_charge', 'respiration', 'riptide', 'sharpness', 'silk_touch', 'smite', 'soul_speed',
  'sweeping_edge', 'swift_sneak', 'thorns', 'unbreaking', 'vanishing_curse', 'wind_burst',
]

const COMMON_POTION_EFFECTS = [
  'absorption', 'bad_omen', 'blindness', 'conduit_power', 'darkness', 'dolphins_grace', 'fire_resistance',
  'glowing', 'haste', 'health_boost', 'hero_of_the_village', 'hunger', 'instant_damage', 'instant_health',
  'invisibility', 'jump_boost', 'levitation', 'luck', 'mining_fatigue', 'nausea', 'night_vision', 'poison',
  'regeneration', 'resistance', 'saturation', 'slow_falling', 'slowness', 'speed', 'strength', 'unluck',
  'water_breathing', 'weakness', 'wither',
]

const COMMON_ATTRIBUTES = [
  'armor', 'armor_toughness', 'attack_damage', 'attack_knockback', 'attack_speed',
  'block_break_speed', 'block_interaction_range', 'burning_time', 'entity_interaction_range',
  'explosion_knockback_resistance', 'fall_damage_multiplier', 'flying_speed', 'gravity',
  'jump_strength', 'knockback_resistance', 'luck', 'max_absorption', 'max_health', 'mining_efficiency',
  'movement_efficiency', 'movement_speed', 'oxygen_bonus', 'safe_fall_distance', 'scale',
  'sneaking_speed', 'step_height', 'submerged_mining_speed', 'sweeping_damage_ratio', 'water_movement_efficiency',
]

const COMMON_BANNER_PATTERNS = [
  'base', 'border', 'bricks', 'circle', 'creeper', 'cross', 'curly_border', 'diagonal_left',
  'diagonal_right', 'diagonal_up_left', 'diagonal_up_right', 'flow', 'flower', 'globe', 'gradient',
  'gradient_up', 'guster', 'half_horizontal', 'half_horizontal_bottom', 'half_vertical', 'half_vertical_right',
  'mojang', 'piglin', 'rhombus', 'skull', 'small_stripes', 'square_bottom_left', 'square_bottom_right',
  'square_top_left', 'square_top_right', 'straight_cross', 'stripe_bottom', 'stripe_center',
  'stripe_downleft', 'stripe_downright', 'stripe_left', 'stripe_middle', 'stripe_right', 'stripe_top',
  'triangle_bottom', 'triangle_top', 'triangles_bottom', 'triangles_top',
]

const ATTRIBUTE_OPERATIONS = [
  { value: 'ADD_NUMBER', label: 'Add flat amount (+N)' },
  { value: 'ADD_SCALAR', label: 'Add percentage of base (+N×base)' },
  { value: 'MULTIPLY_SCALAR_1', label: 'Multiply final value (×(1+N))' },
]

const ATTRIBUTE_SLOTS = [
  { value: 'ANY', label: 'Any slot' },
  { value: 'HAND', label: 'Either hand' },
  { value: 'MAINHAND', label: 'Main hand' },
  { value: 'OFF_HAND', label: 'Off hand' },
  { value: 'HEAD', label: 'Helmet slot' },
  { value: 'CHEST', label: 'Chestplate slot' },
  { value: 'LEGS', label: 'Leggings slot' },
  { value: 'FEET', label: 'Boots slot' },
  { value: 'ARMOR', label: 'Any armor slot' },
  { value: 'BODY', label: 'Body slot' },
]

const DYE_COLORS = [
  { value: 'WHITE', label: 'White', swatch: '#f9fffe' },
  { value: 'LIGHT_GRAY', label: 'Light Gray', swatch: '#9d9d97' },
  { value: 'GRAY', label: 'Gray', swatch: '#474f52' },
  { value: 'BLACK', label: 'Black', swatch: '#1d1d21' },
  { value: 'BROWN', label: 'Brown', swatch: '#835432' },
  { value: 'RED', label: 'Red', swatch: '#b02e26' },
  { value: 'ORANGE', label: 'Orange', swatch: '#f9801d' },
  { value: 'YELLOW', label: 'Yellow', swatch: '#fed83d' },
  { value: 'LIME', label: 'Lime', swatch: '#80c71f' },
  { value: 'GREEN', label: 'Green', swatch: '#5e7c16' },
  { value: 'CYAN', label: 'Cyan', swatch: '#169c9c' },
  { value: 'LIGHT_BLUE', label: 'Light Blue', swatch: '#3ab3da' },
  { value: 'BLUE', label: 'Blue', swatch: '#3c44aa' },
  { value: 'PURPLE', label: 'Purple', swatch: '#8932b8' },
  { value: 'MAGENTA', label: 'Magenta', swatch: '#c74ebd' },
  { value: 'PINK', label: 'Pink', swatch: '#f38baa' },
]

const FIREWORK_COLORS = [
  { value: 'WHITE', label: 'White', swatch: '#ffffff' },
  { value: 'SILVER', label: 'Silver', swatch: '#c0c0c0' },
  { value: 'GRAY', label: 'Gray', swatch: '#808080' },
  { value: 'BLACK', label: 'Black', swatch: '#1e1e1e' },
  { value: 'RED', label: 'Red', swatch: '#ff0000' },
  { value: 'MAROON', label: 'Maroon', swatch: '#800000' },
  { value: 'ORANGE', label: 'Orange', swatch: '#ffa500' },
  { value: 'YELLOW', label: 'Yellow', swatch: '#ffff00' },
  { value: 'OLIVE', label: 'Olive', swatch: '#808000' },
  { value: 'LIME', label: 'Lime', swatch: '#00ff00' },
  { value: 'GREEN', label: 'Green', swatch: '#008000' },
  { value: 'AQUA', label: 'Aqua', swatch: '#00ffff' },
  { value: 'TEAL', label: 'Teal', swatch: '#008080' },
  { value: 'BLUE', label: 'Blue', swatch: '#0000ff' },
  { value: 'NAVY', label: 'Navy', swatch: '#000080' },
  { value: 'FUCHSIA', label: 'Fuchsia', swatch: '#ff00ff' },
  { value: 'PURPLE', label: 'Purple', swatch: '#800080' },
]

const FIREWORK_SHAPES = [
  { value: 'BALL', label: 'Small ball' },
  { value: 'BALL_LARGE', label: 'Large ball' },
  { value: 'STAR', label: 'Star-shaped' },
  { value: 'BURST', label: 'Burst' },
  { value: 'CREEPER', label: 'Creeper face' },
]

const ITEM_FLAGS = [
  { value: 'HIDE_ENCHANTS', label: 'Hide enchantments' },
  { value: 'HIDE_ATTRIBUTES', label: 'Hide attribute modifiers' },
  { value: 'HIDE_UNBREAKABLE', label: 'Hide unbreakable line' },
  { value: 'HIDE_DESTROYS', label: 'Hide CanDestroy' },
  { value: 'HIDE_PLACED_ON', label: 'Hide CanPlaceOn' },
  { value: 'HIDE_ADDITIONAL_TOOLTIP', label: 'Hide potion/banner/book details' },
  { value: 'HIDE_DYE', label: 'Hide leather dye color' },
  { value: 'HIDE_ARMOR_TRIM', label: 'Hide armor trim' },
  { value: 'HIDE_STORED_ENCHANTS', label: 'Hide stored enchants' },
]

const DEFAULT_MENUS = [
  { value: 'xalicrates:preview', label: 'Provided reward preview', badge: 'provided' },
  { value: 'xalicrates:multi', label: 'Provided multi-crate selector', badge: 'provided' },
  { value: 'xalicrates:keys', label: 'Provided virtual keys menu', badge: 'provided' },
  { value: 'xalicrates:crates', label: 'Provided crates hub menu', badge: 'provided' },
  { value: 'xalicrates:history', label: 'Provided history menu', badge: 'provided' },
]

const DEFAULT_WORLDS = ['world', 'world_nether', 'world_the_end']

const COMMON_TIERS = ['common', 'uncommon', 'rare', 'epic', 'legendary', 'mythic']

const COMMON_DURATIONS = [
  { value: '0s', label: 'Disabled / none' },
  { value: '3s', label: '3 seconds' },
  { value: '5s', label: '5 seconds' },
  { value: '10s', label: '10 seconds' },
  { value: '30s', label: '30 seconds' },
  { value: '1m', label: '1 minute' },
  { value: '5m', label: '5 minutes' },
  { value: '10m', label: '10 minutes' },
  { value: '30m', label: '30 minutes' },
  { value: '1h', label: '1 hour' },
  { value: '12h', label: '12 hours' },
  { value: '1d', label: '1 day' },
]

function liveOr(key, fallback) {
  return liveRegistries[key]?.length ? liveRegistries[key] : fallback
}

function animationOptions(ctx) {
  const fallbacks = new Set(ctx?.info?.builtinAnimations ?? ctx?.schema?.builtinAnimations ?? DEFAULT_FALLBACK_ANIMATIONS)
  const providedFiles = new Set(ctx?.info?.providedAnimations ?? ctx?.schema?.providedAnimations ?? DEFAULT_PROVIDED_ANIMATIONS)
  const isProvided = (id) => providedFiles.has(id) || fallbacks.has(id)
  const fileIds = Object.keys(ctx?.store?.animations ?? {}).sort()
  const out = []
  const seen = new Set()
  for (const id of fileIds) {
    seen.add(id)
    const anim = ctx?.store?.animations?.[id]
    const type = safeText(anim?.type, 'STAGES').toUpperCase()
    const stages = Array.isArray(anim?.stages) ? anim.stages.length : 0
    const meta = type === 'STAGES' ? (stages ? `${stages} stages` : '') : type.toLowerCase().replaceAll('_', '-')
    out.push({ value: id, meta, badge: isProvided(id) ? 'provided' : 'custom' })
  }
  for (const id of [...fallbacks].sort()) {
    if (seen.has(id)) continue
    seen.add(id)
    if (id === 'instant') {
      out.push({ value: id, label: 'No animation', badge: 'built-in' })
    } else {
      out.push({ value: id, meta: 'default', badge: 'provided' })
    }
  }
  for (const id of liveRegistries.extensionAnimations) {
    if (seen.has(id)) continue
    seen.add(id)
    out.push({ value: id, badge: 'extension' })
  }
  return out
}

function activeCrate(ctx) {
  const id = ctx?.activeCrateId ?? (ctx?.store?.active?.kind === 'crate' ? ctx.store.active.id : null)
  return id ? { id, crate: ctx?.store?.crates?.[id] ?? null } : { id: null, crate: null }
}

function activeAnimation(ctx) {
  const id = ctx?.activeAnimationId ?? (ctx?.store?.active?.kind === 'animation' ? ctx.store.active.id : null)
  return id ? { id, anim: ctx?.store?.animations?.[id] ?? null } : { id: null, anim: null }
}

function crateRewardOptions(ctx, { excludeSelf = true } = {}) {
  const { crate } = activeCrate(ctx)
  if (!isPlainObject(crate?.rewards)) return []
  const selfId = excludeSelf ? ctx?.activeRewardId : null
  return Object.entries(crate.rewards)
    .filter(([rid]) => rid !== selfId)
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([rid, r]) => ({
      value: rid,
      label: plain(r?.['display-item']?.name ?? ''),
      badge: typeof r?.rarity === 'string' && r.rarity !== 'default' ? r.rarity : '',
    }))
}

function crateTierOptions(ctx) {
  const { crate } = activeCrate(ctx)
  const out = [{ value: 'default', label: 'Base crate effects', badge: 'built-in' }]
  if (!isPlainObject(crate?.tiers)) return out
  for (const [tid, tier] of Object.entries(crate.tiers).sort(([a], [b]) => a.localeCompare(b))) {
    if (tid === 'default') continue
    out.push({
      value: tid,
      label: plain(tier?.['display-name'] ?? ''),
      badge: 'tier',
    })
  }
  return out
}

function allCrateIdsOptions(ctx, { excludeMulti = false } = {}) {
  const { id: selfId } = activeCrate(ctx)
  const crates = ctx?.store?.crates ?? {}
  return Object.entries(crates)
    .filter(([cid, c]) => cid !== selfId && (!excludeMulti || c?.['multi-crate']?.enabled !== true))
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([cid, c]) => ({
      value: cid,
      label: plain(c?.['display-name'] ?? ''),
      badge: c?.enabled === false ? 'disabled' : '',
    }))
}

function allKnownRarityOptions(ctx) {
  const out = []
  const seen = new Set()
  const add = (value, label = '', badge = '') => {
    if (seen.has(value)) return
    seen.add(value)
    out.push({ value, label, badge })
  }
  add('default', 'Base crate effects', 'built-in')
  for (const crate of Object.values(ctx?.store?.crates ?? {})) {
    if (!isPlainObject(crate?.tiers)) continue
    for (const [tid, tier] of Object.entries(crate.tiers)) {
      add(tid, plain(tier?.['display-name'] ?? ''), 'crate tier')
    }
  }
  for (const preset of COMMON_TIERS) add(preset, '', 'preset')
  return out
}

function menuOptions() {
  if (liveRegistries.menus.length > 0) {
    return liveRegistries.menus.map((id) => ({
      value: id,
      badge: id.startsWith('xalicrates:') ? 'provided' : 'server',
    }))
  }
  return DEFAULT_MENUS
}

function materialOptions({ includeCustomPrefixes = true } = {}) {
  const mats = liveOr('materials', COMMON_MATERIALS)
  return includeCustomPrefixes ? [...mats, ...CUSTOM_ITEM_PREFIXES] : mats
}

/**
 * Returns a dynamic option provider `() => Option[]`, or `null` when the field has no tab-completion list.
 *
 * @param {{ typeName: string, fieldKey: string, kind?: 'field'|'list'|'map-key', ctx?: object }} params
 */
export function resolveSuggestions({ typeName, fieldKey, kind = 'field', ctx = null }) {
  if (kind === 'field') {
    if (typeName === 'OpeningConfig' && fieldKey === 'animation') return () => animationOptions(ctx)
    if (typeName === 'AnimationConfig' && fieldKey === 'extension') {
      return liveRegistries.extensionAnimations.length > 0
        ? () => liveRegistries.extensionAnimations.map((id) => ({ value: id, badge: 'extension' }))
        : null
    }
    if (typeName === 'CustomEffectConfig' && fieldKey === 'type') {
      const combined = [
        ...liveRegistries.extensionEffects.map((id) => ({ value: id, badge: 'effect' })),
        ...liveRegistries.extensionAmbientEffects.map((id) => ({ value: id, badge: 'ambient' })),
      ]
      return combined.length > 0 ? () => combined : null
    }
    if (typeName === 'CrateBehaviorConfig' && fieldKey === 'type') {
      return liveRegistries.extensionBehaviors.length > 0
        ? () => liveRegistries.extensionBehaviors.map((id) => ({ value: id, badge: 'behavior' }))
        : null
    }
    if (typeName === 'RewardConfig' && fieldKey === 'rarity') return () => crateTierOptions(ctx)
    if (typeName === 'FallbackRewardConfig' && fieldKey === 'reward') return () => crateRewardOptions(ctx)
    if (typeName === 'UnselectedItemConfig' && fieldKey === 'filler') {
      return () => {
        const { anim } = activeAnimation(ctx)
        const fillers = isPlainObject(anim?.fillers) ? anim.fillers : {}
        return Object.entries(fillers)
          .sort(([a], [b]) => a.localeCompare(b))
          .map(([sym, item]) => ({ value: sym, label: safeText(item?.material), badge: 'filler' }))
      }
    }
    if (fieldKey === 'material' || fieldKey === 'indicator-material' || fieldKey === 'cover-material' || fieldKey === 'picked-material' || fieldKey === 'fill-material' || fieldKey === 'filler-material') {
      const includeCustomPrefixes = typeName === 'CrateItem'
      return () => materialOptions({ includeCustomPrefixes })
    }
    if (typeName === 'SoundConfig' && fieldKey === 'sound') return () => liveOr('sounds', COMMON_SOUNDS)
    if (typeName === 'ParticleConfig' && fieldKey === 'type') return () => liveOr('particles', COMMON_PARTICLES)
    if (typeName === 'CrateDisplayConfig' && fieldKey === 'entity') return () => liveOr('entities', COMMON_ENTITIES)
    if (typeName === 'PotionEffectSpec' && fieldKey === 'effect') return () => liveOr('potionEffects', COMMON_POTION_EFFECTS)
    if (typeName === 'AttributeSpec' && fieldKey === 'attribute') return () => liveOr('attributes', COMMON_ATTRIBUTES)
    if (typeName === 'AttributeSpec' && fieldKey === 'operation') return () => ATTRIBUTE_OPERATIONS
    if (typeName === 'AttributeSpec' && fieldKey === 'slot') return () => ATTRIBUTE_SLOTS
    if (typeName === 'BannerPatternSpec' && fieldKey === 'pattern') return () => liveOr('bannerPatterns', COMMON_BANNER_PATTERNS)
    if ((typeName === 'BannerPatternSpec' && fieldKey === 'color') || (typeName === 'CrateItem' && fieldKey === 'base-color')) {
      return () => DYE_COLORS
    }
    if (typeName === 'FireworkConfig' && fieldKey === 'shape') return () => FIREWORK_SHAPES
    if (typeName === 'CrateMenusConfig' && (fieldKey === 'preview' || fieldKey === 'multi-crate')) return () => menuOptions()
    if ((typeName === 'CostConfig' || typeName === 'RerollConfig') && fieldKey === 'currency') {
      return liveRegistries.currencies.length > 0
        ? () => liveRegistries.currencies.map((c) => ({ value: c, badge: 'currency' }))
        : null
    }
    if (typeName === 'RewardRedeemConfig' && fieldKey === 'voucher') {
      return liveRegistries.vouchers.length > 0
        ? () => liveRegistries.vouchers.map((v) => ({ value: v, badge: 'voucher' }))
        : null
    }
    if (
      (typeName === 'CooldownConfig' && fieldKey === 'duration') ||
      (typeName === 'HologramConfig' && fieldKey === 'reward-duration') ||
      (typeName === 'LuckyChestConfig' && fieldKey === 'despawn-after')
    ) {
      return () => COMMON_DURATIONS
    }
    return null
  }

  if (kind === 'list') {
    if (typeName === 'LuckyChestConfig' && fieldKey === 'blocks') return () => liveOr('blocks', COMMON_BLOCKS)
    if (fieldKey === 'filler-blocks') return () => materialOptions({ includeCustomPrefixes: false })
    if (typeName === 'LuckyChestConfig' && fieldKey === 'worlds') return () => liveOr('worlds', DEFAULT_WORLDS)
    if (typeName === 'RewardConfig' && (fieldKey === 'linked-rewards' || fieldKey === 'shulker-contents')) {
      return () => crateRewardOptions(ctx)
    }
    if (typeName === 'KeyConfig' && fieldKey === 'accepted-keys') return () => allCrateIdsOptions(ctx)
    if (typeName === 'MultiCrateConfig' && fieldKey === 'crates') return () => allCrateIdsOptions(ctx, { excludeMulti: true })
    if (typeName === 'FireworkConfig' && (fieldKey === 'colors' || fieldKey === 'fade-colors')) return () => FIREWORK_COLORS
    if (typeName === 'CrateItem' && fieldKey === 'flags') return () => ITEM_FLAGS
    if (typeName === 'AnimationStage' && fieldKey === 'reset-rewards') {
      return () => {
        const { anim } = activeAnimation(ctx)
        const raw = anim?.symbols?.['reward-symbols']
        const syms = Array.isArray(raw) ? raw.filter((s) => typeof s === 'string' && s) : ['R1']
        return syms.map((s) => ({ value: s, label: 'Persistent reward symbol', badge: 'symbol' }))
      }
    }
    return null
  }

  if (kind === 'map-key') {
    if (typeName === 'CrateItem' && fieldKey === 'enchantments') return () => liveOr('enchantments', COMMON_ENCHANTMENTS)
    if (typeName === 'OpenedSelectedItemConfig' && fieldKey === 'by-rarity') return () => allKnownRarityOptions(ctx)
    if (typeName === 'CrateConfig' && fieldKey === 'tiers') return () => COMMON_TIERS.map((t) => ({ value: t, badge: 'preset' }))
    return null
  }

  return null
}
