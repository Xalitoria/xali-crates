// Shared rendering bridge for XaliCrates web editor: configures editor-core Assets, Pack, ItemRenderer,
// Minecraft Font Text renderer, Tooltip renderer, and Nexo/Oraxen/ItemsAdder glyph & shift expansion.

import { Assets, setMinecraftVersion, settings as assetSettings } from './shared/assets.js'
import { Pack } from './shared/pack.js'
import { Text } from './shared/text.js'
import { ItemRenderer } from './shared/itemrender.js'
import { icon, settings as iconSettings } from './shared/icons.js'
import { expandPlaceholders } from './shared/placeholders.js'
import { drawTooltip, tooltipLines } from './shared/tooltip.js'
import { LATEST_VERSION, PACK_FORMATS } from './shared/versions.js'

export const renderEnv = {
  pack: null,
  packLabel: '',
  packSummary: null,
  version: null,
  assets: null,
  text: null,
  renderer: null,
  lang: {},
  glyphCatalog: [],
  fontIndex: null,
}

export function configureRenderer({ pack = renderEnv.pack, version = renderEnv.version } = {}) {
  const prevPack = renderEnv.pack
  const versionChanged = Boolean(version && version !== renderEnv.version)
  if (version) {
    renderEnv.version = version
    setMinecraftVersion(version)
  }
  if (prevPack && prevPack !== pack) {
    try { prevPack.dispose?.() } catch { /* ignore */ }
  }
  renderEnv.pack = pack
  renderEnv.assets = new Assets({ pack, version: renderEnv.version })
  if (pack && versionChanged && typeof pack.setPackFormat === 'function') {
    pack.setPackFormat(renderEnv.assets.packFormat).then(async () => {
      if (renderEnv.pack !== pack) return
      renderEnv.fontIndex = await pack.glyphFontIndex()
      renderEnv.packSummary = await pack.summary()
    }).catch(() => {})
  }
  renderEnv.text = new Text(renderEnv.assets, () => renderEnv.pack)
  renderEnv.text.preprocess = (t) => expandPlaceholders(t, renderEnv.glyphCatalog, renderEnv.fontIndex)
  renderEnv.renderer = new ItemRenderer(renderEnv.assets)
  iconSettings.pack = pack
  iconSettings.renderer = renderEnv.renderer
  const assets = renderEnv.assets
  if (typeof document !== 'undefined') {
    assets.json('minecraft', 'lang', 'en_us').then((map) => {
      if (renderEnv.assets === assets && map) renderEnv.lang = map
    }).catch(() => {})
  }
}

export async function loadResourcePack(source, label = 'server pack') {
  const targetFormat = renderEnv.assets?.packFormat ?? null
  const pack = await Pack.load(source, label, targetFormat)
  configureRenderer({ pack })
  renderEnv.fontIndex = typeof pack.glyphFontIndex === 'function' ? await pack.glyphFontIndex() : new Map()
  renderEnv.packLabel = label
  renderEnv.packSummary = await pack.summary()
  return pack
}

export function clearResolvedItems() {
  iconSettings.resolved.clear()
  iconSettings.potionColors.clear()
}

export function registerResolvedItems(resolvedMap) {
  for (const [k, v] of Object.entries(resolvedMap ?? {})) {
    iconSettings.resolved.set(k, v)
  }
}

/** Adapts XaliCrates `CrateItem` keys (`custom-model-data`, `enchantments`, `flags`, `potion-effects`) to editor-core item shape. */
export function normalizeCrateItem(item) {
  const src = item && typeof item === 'object' ? item : { material: 'chest' }
  const normalized = { ...src, material: src.material || 'chest' }
  if (normalized.model === undefined && typeof src['custom-model-data'] === 'number' && src['custom-model-data'] > 0) {
    normalized.model = src['custom-model-data']
  }
  if (!normalized.enchants && src.enchantments && typeof src.enchantments === 'object') {
    normalized.enchants = src.enchantments
  }
  if (!normalized.hide && Array.isArray(src.flags)) {
    normalized.hide = src.flags.map((f) => {
      const stripped = String(f).toLowerCase().replace(/^hide_/, '')
      return stripped === 'enchants' ? 'enchantments' : stripped
    })
  }
  if (!normalized.potion && Array.isArray(src['potion-effects'])) {
    normalized.potion = src['potion-effects'].map((p) => ({ type: p.effect, amplifier: p.amplifier ?? 0 }))
  }
  return normalized
}

export function renderItemIcon(item, scale = 2, { contain = true } = {}) {
  return icon(normalizeCrateItem(item), scale, 1, { contain })
}

export function renderItemTooltip(item, scale = 2) {
  const host = document.createElement('div')
  host.className = 'mc-tooltip-host'
  if (!renderEnv.text || !renderEnv.assets) return host
  const normalized = normalizeCrateItem(item)
  const known = iconSettings.resolved.get(String(normalized.material ?? '')) ?? {}
  const lines = tooltipLines(normalized, renderEnv.lang ?? {}, known)
  if (lines.length === 0) return host
  const ratio = (typeof window !== 'undefined' && window.devicePixelRatio) ? window.devicePixelRatio : 1
  const deviceScale = Math.max(1, Math.round(scale * ratio))
  drawTooltip(lines, renderEnv.text, renderEnv.assets, deviceScale, ratio).then((canvas) => {
    if (canvas) host.replaceChildren(canvas)
  }).catch(() => {})
  return host
}

export { PACK_FORMATS, LATEST_VERSION, assetSettings }

configureRenderer()
