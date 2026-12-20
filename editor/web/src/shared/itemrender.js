// Version-aware software item renderer shared by XaliMenu and XaliCrates web editors.
// Renders modern 1.21.4+ (`pack_format >= 46`) `items/*.json` definitions AND legacy 1.8 – 1.21.3
// `models/item/*.json` + `overrides` predicates, without clipping oversized `display.gui` models!

import { numberOf, flagOf } from './dynamic.js'
import { colorOf } from './mctext.js'
import { isPlainObject, safeText } from './util.js'
import { Assets, split } from './assets.js'
import { Model, loadModel, bakeElements, bakeLayers, transformQuads } from './bake.js'
import { chooseModels, matchLegacyOverrides } from './itemdef.js'
import { renderItem, addGlint, downsample } from './raster.js'
import { specialQuads, bannerLayers, shieldLayers } from './special.js'

export const SCALE = 3

const PLAYER_NAME = /^[A-Za-z0-9_]{1,16}$/
const TEXTURE_URL = /^https?:\/\/textures\.minecraft\.net\/texture\/[0-9a-f]{16,128}$/i

function decodeTextureBase64(b64) {
  try {
    const json = JSON.parse(atob(safeText(b64).trim()))
    const url = json?.textures?.SKIN?.url
    return typeof url === 'string' ? url.replace(/^http:/, 'https:') : null
  } catch {
    return null
  }
}

export function skinUrl(material) {
  const text = safeText(material)
  if (!text.startsWith('texture:')) return null
  return decodeTextureBase64(text.slice(8))
}

export function skinSpec(item) {
  if (!isPlainObject(item)) return null
  const fromValue = (raw) => {
    const text = safeText(raw).trim()
    if (!text || /[%{]/.test(text)) return null
    if (TEXTURE_URL.test(text)) return `url:${text.replace(/^http:/, 'https:')}`
    if (text.startsWith('texture:')) {
      const url = decodeTextureBase64(text.slice(8))
      return url ? `url:${url}` : null
    }
    if (text.startsWith('head:')) {
      const name = text.slice(5).trim()
      return PLAYER_NAME.test(name) ? `player:${name}` : null
    }
    if (text.length >= 40) {
      const url = decodeTextureBase64(text)
      if (url) return `url:${url}`
    }
    return PLAYER_NAME.test(text) ? `player:${text}` : null
  }

  if (typeof item?.skull === 'string' && item.skull.trim()) {
    const found = fromValue(item.skull)
    if (found) return found
  }
  const mat = safeText(item.material).trim()
  if (mat.startsWith('texture:') || mat.startsWith('head:')) {
    const found = fromValue(mat)
    if (found) return found
  }
  const cleanMat = mat.replace(/^minecraft:/, '').toLowerCase()
  if ((cleanMat === 'player_head' || mat.startsWith('head:') || mat.startsWith('texture:')) && typeof item?.nbt === 'string' && item.nbt.trim()) {
    const nbt = item.nbt
    const urlMatch = nbt.match(/https?:\/\/textures\.minecraft\.net\/texture\/[0-9a-f]{16,128}/i)
    if (urlMatch) return `url:${urlMatch[0].replace(/^http:/, 'https:')}`
    const valueMatch = nbt.match(/\bvalue\s*[:=]\s*["']([A-Za-z0-9+/=]{40,})["']/)
    if (valueMatch) {
      const url = decodeTextureBase64(valueMatch[1])
      if (url) return `url:${url}`
    }
    const nameMatch = nbt.match(/profile\s*[:=]\s*\{[^}]*\bname\s*[:=]\s*["']?([A-Za-z0-9_]{1,16})["']?/i)
    if (nameMatch) return `player:${nameMatch[1]}`
  }
  return null
}

export function fireworkColor(item) {
  if (!isPlainObject(item)) return null
  const rawColors = Array.isArray(item.firework?.effects?.[0]?.colors)
    ? item.firework.effects[0].colors
    : (Array.isArray(item.firework?.colors) ? item.firework.colors : [])
  const colors = rawColors
    .map((c) => colorOf(safeText(c)))
    .filter((hex) => typeof hex === 'string' && /^#[0-9a-f]{6}$/i.test(hex))
    .map((hex) => parseInt(hex.slice(1), 16))
  if (colors.length === 0) return null
  const mean = (shift) => Math.trunc(colors.reduce((sum, c) => sum + ((c >> shift) & 255), 0) / colors.length)
  return (mean(16) << 16) | (mean(8) << 8) | mean(0)
}

export function stateOf(item, known = {}) {
  const safeItem = isPlainObject(item) ? item : {}
  const safeKnown = isPlainObject(known) ? known : {}
  const color = typeof safeItem.color === 'string' && /^#[0-9a-f]{6}$/i.test(safeItem.color) ? parseInt(safeItem.color.slice(1), 16) : null
  const model = numberOf(safeItem.model ?? safeItem['custom-model-data'], null)
  const floats = model !== null && model !== 0 ? [model] : safeKnown.customModelData
  const text = safeText(safeItem.material)
  const head = text.startsWith('head:') || text.startsWith('texture:')
  const enchants = isPlainObject(safeItem.enchants) ? safeItem.enchants : (isPlainObject(safeItem.enchantments) ? safeItem.enchantments : {})
  const storedEnchants = isPlainObject(safeItem['stored-enchants']) ? safeItem['stored-enchants'] : {}
  return {
    material: head ? 'player_head' : (typeof safeKnown.material === 'string' ? safeKnown.material : text.replace(/^minecraft:/, '')),
    skin: skinSpec(safeItem),
    banner: Array.isArray(safeItem.banner) ? safeItem.banner : (Array.isArray(safeItem.patterns) ? safeItem.patterns : []),
    baseColor: typeof safeItem['base-color'] === 'string' ? safeItem['base-color'] : null,
    glint: flagOf(safeItem.glow, null) === true || (flagOf(safeItem.glow, null) !== false && (Object.keys(enchants).length > 0 || Object.keys(storedEnchants).length > 0)),
    itemModel: typeof safeItem['item-model'] === 'string' ? safeItem['item-model'] : (typeof safeKnown.itemModel === 'string' ? safeKnown.itemModel : null),
    state: {
      customModelData: floats ? { floats } : undefined,
      damage: numberOf(safeItem.damage, 0),
      maxDamage: safeKnown.maxDamage ?? 0,
      count: numberOf(safeItem.amount, 1),
      dyedColor: color,
      potionColor: safeKnown.potionColor ?? null,
      fireworkColor: fireworkColor(safeItem),
      trimMaterial: typeof safeItem.trim?.material === 'string' && safeItem.trim.material ? safeItem.trim.material.replace(/^minecraft:/, '').toLowerCase() : null,
      components: safeItem.trim ? ['trim'] : [],
    },
  }
}

export class ItemRenderer {
  /** @param {Assets} assets */
  constructor(assets) {
    this.assets = assets
    this.cache = new Map()
  }

  render(item, known = {}, scale = SCALE, smooth = true) {
    const described = stateOf(item, known)
    const key = JSON.stringify([described, scale, smooth])
    if (this.cache.has(key)) {
      const hit = this.cache.get(key)
      this.cache.delete(key)
      this.cache.set(key, hit)
      return hit
    }
    const pending = this.draw(described, scale, smooth).catch(() => null)
    this.cache.set(key, pending)
    if (this.cache.size > 512) {
      const oldest = this.cache.keys().next().value
      if (oldest !== undefined) this.cache.delete(oldest)
    }
    return pending
  }

  async draw({ material, itemModel, state, glint, skin, banner, baseColor }, scale, smooth) {
    const { entries, hasDefinition, oversizedInGui } = await this.resolveEntries(material, itemModel, state)
    const layers = []
    const needed = new Set()
    for (const entry of entries) {
      const made = await this.layer(entry, skin, banner, baseColor)
      for (const layer of [made].flat()) {
        if (!layer) continue
        layers.push(layer)
        for (const quad of layer.quads) if (quad.texture) needed.add(quad.texture)
      }
    }
    if (layers.length === 0) return null
    const allFlat2d = layers.every((l) => l.flat2d === true)
    const oversample = (smooth && !allFlat2d) ? 4 : 1
    const textures = new Map()
    await Promise.all([...needed].map(async (key) => {
      if (key.startsWith('url:')) { textures.set(key, await this.assets.fromUrl(key.slice(4))); return }
      if (key.startsWith('player:')) { textures.set(key, await this.assets.fromPlayer(key.slice(7))); return }
      const { ns, path } = split(key)
      textures.set(key, await this.assets.texture(ns, path))
    }))
    for (const layer of layers) for (const quad of layer.quads) if ((quad.texture?.startsWith('url:') || quad.texture?.startsWith('player:')) && !textures.get(quad.texture)) quad.texture = 'minecraft:entity/player/wide/steve'
    if (layers.some((l) => l.quads.some((q) => q.texture === 'minecraft:entity/player/wide/steve')) && !textures.has('minecraft:entity/player/wide/steve')) {
      textures.set('minecraft:entity/player/wide/steve', await this.assets.texture('minecraft', 'entity/player/wide/steve'))
    }
    // Minecraft 1.21.6+ (pack_format >= 63) clips items in GUIs unless the item definition sets `oversized_in_gui: true`.
    // Pass `oversample` as alignment so unclipped bounds divide cleanly in `downsample`.
    const clipToSlot = Boolean(this.assets.versionInfo?.clipsNonOversizedInGui && hasDefinition && !oversizedInGui)
    const image = renderItem(layers, (key) => textures.get(key) ?? null, scale * oversample, oversample, clipToSlot)
    if (glint) {
      const sheen = await this.assets.texture('minecraft', 'misc/enchanted_glint_item')
      if (sheen) addGlint(image, sheen)
    }
    return downsample(image, oversample)
  }

  /**
   * Resolves item model entries according to the active Minecraft version & pack format:
   *   - Modern (`packFormat >= 46` / MC >= 1.21.4): checks `assets/<ns>/items/<path>.json` first, then falls back to `models/item/<path>.json` + legacy overrides.
   *   - Legacy (`packFormat < 46` / MC 1.8 – 1.21.3): checks `assets/<ns>/models/item/<path>.json` + legacy `overrides` first, with fallback to `items/<path>.json`.
   */
  async resolveEntries(material, itemModel, state) {
    const preferModern = this.assets.versionInfo ? this.assets.versionInfo.hasItemDefinitions : true
    const targetKey = itemModel ?? material
    if (typeof targetKey !== 'string' || !targetKey) return { entries: [], hasDefinition: false, oversizedInGui: false }
    const { ns, path } = split(targetKey)

    const tryModern = async () => {
      const definition = await this.assets.json(ns, 'items', path)
      if (!definition) return null
      const text = JSON.stringify(definition)
      const colormaps = {}
      if (text.includes('minecraft:grass')) colormaps.grass = await this.assets.texture('minecraft', 'colormap/grass')
      if (text.includes('minecraft:foliage')) colormaps.foliage = await this.assets.texture('minecraft', 'colormap/foliage')
      const entries = chooseModels(definition, { ...state, colormaps })
      return { entries, hasDefinition: true, oversizedInGui: definition.oversized_in_gui === true }
    }

    const tryLegacy = async () => {
      const baseKey = itemModel && !this.assets.versionInfo?.hasItemModelComponent ? material : (itemModel ?? material)
      const target = split(baseKey)
      const asItem = await this.assets.json(target.ns, 'models', `item/${target.path}`)
      if (asItem) {
        const overridden = matchLegacyOverrides(asItem, state)
        const chosen = overridden ?? `${target.ns}:item/${target.path}`
        return { entries: [{ model: chosen, tints: legacyTints(target.path, state) }], hasDefinition: false, oversizedInGui: false }
      }
      // Special built-in entities on legacy versions (player_head, chest, shulker_box, shield, banner)
      const special = legacySpecial(target.path)
      if (special) return { entries: [special], hasDefinition: false, oversizedInGui: false }
      return { entries: [{ model: `${target.ns}:block/${target.path}`, tints: legacyTints(target.path, state) }], hasDefinition: false, oversizedInGui: false }
    }

    if (preferModern) {
      const modern = await tryModern()
      if (modern && modern.entries.length > 0) return modern
      return tryLegacy()
    }
    const legacy = await tryLegacy()
    if (legacy && legacy.entries.length > 0) return legacy
    return (await tryModern()) ?? { entries: [], hasDefinition: false, oversizedInGui: false }
  }

  async entries(material, itemModel, state) {
    return (await this.resolveEntries(material, itemModel, state)).entries
  }

  async layer(entry, skin = null, banner = [], baseColor = null) {
    const key = entry.model ?? entry.base
    if (!key) return null
    const model = await loadModel(this.assets, key)
    if (!model) return null
    if (entry.special && safeText(entry.special.type).replace(/^minecraft:/, '') === 'banner') {
      const built = bannerLayers(entry.special.color, banner)
      return built.layers.map((l) => ({ quads: l.quads, display: model.display.gui, guiLight: model.guiLight ?? 'side', tints: l.tints, brightness: 0.766 }))
    }
    if (entry.special && safeText(entry.special.type).replace(/^minecraft:/, '') === 'shield') {
      const built = shieldLayers(baseColor, banner)
      const display = { ...model.display.gui, translation: [-1, 0, 0] }
      return built.layers.map((l) => ({ quads: l.quads, display, guiLight: model.guiLight ?? 'side', tints: l.tints }))
    }
    if (entry.special) {
      const built = specialQuads(entry.special, skin || null)
      if (!built) return null
      return { quads: built.quads, display: model.display.gui, guiLight: model.guiLight ?? 'side', tints: [], alpha: undefined }
    }
    return this.plain(model, entry, key)
  }

  plain(model, entry, key) {
    let quads = []
    if (model.builtin === 'generated') quads = bakeLayers(model)
    else if (model.builtin === 'entity') return null
    else quads = bakeElements(model)
    if (quads.length === 0) return null
    if (entry.transformation) quads = transformQuads(quads, entry.transformation)
    const flat2d = model.builtin === 'generated' && !entry.transformation && isFlatAxisAlignedDisplay(model.display.gui)
    return { quads, display: model.display.gui, guiLight: model.guiLight ?? 'side', tints: entry.tints, alpha: translucent(key) ? 'translucent' : undefined, flat2d }
  }
}

function isFlatAxisAlignedDisplay(gui) {
  if (!gui) return true
  const rot = gui.rotation
  if (rot && (rot[0] !== 0 || rot[1] !== 0 || rot[2] !== 0)) return false
  const tr = gui.translation
  if (tr && (tr[0] !== 0 || tr[1] !== 0)) return false
  const sc = gui.scale
  if (sc && (sc[0] !== 1 || sc[1] !== 1)) return false
  return true
}

function legacyTints(itemName, state) {
  const n = itemName.toLowerCase()
  if (n.startsWith('leather_') && state.dyedColor != null) return [state.dyedColor]
  if (n.includes('potion') && state.potionColor != null) return [state.potionColor]
  if (n === 'firework_star' && state.fireworkColor != null) return [null, state.fireworkColor]
  return []
}

function legacySpecial(itemName) {
  const n = itemName.toLowerCase()
  if (n === 'player_head' || n === 'skull') return { special: { type: 'minecraft:head', kind: 'player' }, base: 'minecraft:item/template_skull', tints: [] }
  if (n === 'chest') return { special: { type: 'minecraft:chest', texture: 'minecraft:normal' }, base: 'minecraft:item/chest', tints: [] }
  if (n === 'ender_chest') return { special: { type: 'minecraft:chest', texture: 'minecraft:ender' }, base: 'minecraft:item/chest', tints: [] }
  if (n === 'shield') return { special: { type: 'minecraft:shield' }, base: 'minecraft:item/shield', tints: [] }
  return null
}

function translucent(modelKey) {
  const name = modelKey.replace(/^minecraft:/, '').replace(/^block\//, '')
  return /(^|_)glass(_pane)?($|_)|^ice$|^frosted_ice$|slime_block|honey_block|tinted_glass/.test(name) && !name.includes('bottle')
}

export { Assets, Model }
