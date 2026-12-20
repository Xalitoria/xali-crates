// Shared rendering bridge for XaliCrates web editor: configures shared web/editor Assets, Pack, ItemRenderer,
// Minecraft Font Text renderer, Tooltip renderer, and Nexo/Oraxen/ItemsAdder glyph & shift expansion.

import { Assets, setMinecraftVersion, settings as assetSettings } from './shared/assets.js'
import { Pack } from './shared/pack.js'
import { Text } from './shared/text.js'
import { ItemRenderer } from './shared/itemrender.js'
import { icon, potionKey, potionSpec, settings as iconSettings } from './shared/icons.js'
import { potionColor } from './shared/potions.js'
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
  onPackMetaChange: null,
  onPackMetaError: null,
}

let packLoadGen = 0
let packAbortController = null
let versionGen = 0
let packMetaFormat = null

/** Returns the current pack-load generation counter (used to cancel superseded async fetches). */
export function currentPackGen() { return packLoadGen }

/** Returns the `AbortSignal` tied to the current pack-load generation (aborted on `bumpPackGen()` or pack change). */
export function packLoadSignal() {
  if (!packAbortController && typeof AbortController === 'function') packAbortController = new AbortController()
  return packAbortController?.signal ?? null
}

/** Advances the pack-load generation counter and aborts any in-flight pack download from an earlier generation. */
export function bumpPackGen() {
  try { packAbortController?.abort() } catch { /* ignore */ }
  packAbortController = typeof AbortController === 'function' ? new AbortController() : null
  return ++packLoadGen
}

export function configureRenderer({ pack = renderEnv.pack, version = renderEnv.version, preservePackGen = false } = {}) {
  const prevPack = renderEnv.pack
  const versionChanged = Boolean(version && version !== renderEnv.version)
  if (!preservePackGen && pack !== prevPack) bumpPackGen()
  if (versionChanged) versionGen++
  if (version) {
    renderEnv.version = version
    setMinecraftVersion(version)
  }
  if (prevPack && prevPack !== pack) {
    try { prevPack.dispose?.() } catch { /* ignore */ }
  }
  renderEnv.pack = pack
  if (!pack || pack !== prevPack) {
    renderEnv.packSummary = null
    renderEnv.fontIndex = null
    packMetaFormat = null
    if (!pack) renderEnv.packLabel = ''
  }
  renderEnv.assets = new Assets({ pack, version: renderEnv.version })
  if (pack && versionChanged && typeof pack.setPackFormat === 'function') {
    const verGen = versionGen
    const targetFormat = renderEnv.assets.packFormat
    ;(async () => {
      const stale = () => renderEnv.pack !== pack || verGen !== versionGen || renderEnv.assets?.packFormat !== targetFormat
      try {
        const changed = await pack.setPackFormat(targetFormat)
        if (stale()) return
        if (changed) {
          const prevPreprocess = renderEnv.text?.preprocess
          renderEnv.text = new Text(renderEnv.assets, () => renderEnv.pack)
          if (prevPreprocess) renderEnv.text.preprocess = prevPreprocess
        }
        if (!changed && renderEnv.packSummary !== null && packMetaFormat === targetFormat) return
        const fontIndex = typeof pack.glyphFontIndex === 'function' ? await pack.glyphFontIndex() : new Map()
        if (stale()) return
        const summary = await pack.summary()
        if (stale()) return
        renderEnv.fontIndex = fontIndex
        renderEnv.packSummary = summary
        packMetaFormat = targetFormat
      } catch (err) {
        if (stale()) return
        if (renderEnv.onPackMetaError) renderEnv.onPackMetaError(err)
        else renderEnv.onPackMetaChange?.()
        return
      }
      renderEnv.onPackMetaChange?.()
    })().catch(() => {})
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

export async function loadResourcePack(source, label = 'server pack', { isCurrent = () => true } = {}) {
  const gen = bumpPackGen()
  let verGen = versionGen
  const targetFormat = renderEnv.assets?.packFormat ?? null
  const pack = await Pack.load(source, label, targetFormat)
  const isStale = () => gen !== packLoadGen || !isCurrent()
  const disposePack = () => { try { pack?.dispose?.() } catch { /* ignore */ } }
  if (isStale()) {
    disposePack()
    return null
  }
  const canRefresh = typeof pack.setPackFormat === 'function'
  let fontIndex
  let summary
  let stagedFormat
  try {
    for (;;) {
      verGen = versionGen
      const latestFormat = renderEnv.assets?.packFormat ?? null
      if (canRefresh && latestFormat !== null && pack.packFormat !== latestFormat) {
        await pack.setPackFormat(latestFormat)
        if (isStale()) { disposePack(); return null }
      }
      try {
        fontIndex = typeof pack.glyphFontIndex === 'function' ? await pack.glyphFontIndex() : new Map()
        if (isStale()) { disposePack(); return null }
        summary = await pack.summary()
        if (isStale()) { disposePack(); return null }
        if (versionGen !== verGen && canRefresh) continue
        stagedFormat = renderEnv.assets?.packFormat ?? pack.packFormat ?? null
        break
      } catch (err) {
        if (isStale()) { disposePack(); return null }
        if (versionGen !== verGen && canRefresh) continue
        throw err
      }
    }
  } catch (err) {
    disposePack()
    if (isStale()) return null
    throw err
  }
  configureRenderer({ pack, preservePackGen: true })
  renderEnv.packLabel = label
  renderEnv.fontIndex = fontIndex
  renderEnv.packSummary = summary
  packMetaFormat = stagedFormat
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

/** Adapts XaliCrates `CrateItem` keys (`custom-model-data`, `enchantments`, `flags`, `potion-effects`) to `web/editor` item shape. */
export function normalizeCrateItem(item) {
  const src = item && typeof item === 'object' && !Array.isArray(item) ? item : { material: 'chest' }
  const normalized = { ...src, material: typeof src.material === 'string' && src.material ? src.material : 'chest' }
  if (normalized.name !== undefined && typeof normalized.name !== 'string') delete normalized.name
  if (normalized['item-name'] !== undefined && typeof normalized['item-name'] !== 'string') delete normalized['item-name']
  if (normalized.lore !== undefined) {
    normalized.lore = Array.isArray(src.lore) ? src.lore.filter((l) => typeof l === 'string') : []
  }
  if (normalized.rarity !== undefined && typeof normalized.rarity !== 'string') delete normalized.rarity
  if (normalized.enchants !== undefined && (!src.enchants || typeof src.enchants !== 'object' || Array.isArray(src.enchants))) {
    delete normalized.enchants
  }
  if (normalized.hide !== undefined) {
    normalized.hide = Array.isArray(src.hide) ? src.hide.filter((h) => typeof h === 'string') : undefined
  }
  if (normalized.model === undefined && typeof src['custom-model-data'] === 'number' && src['custom-model-data'] > 0) {
    normalized.model = src['custom-model-data']
  }
  if (!normalized.enchants && src.enchantments && typeof src.enchantments === 'object' && !Array.isArray(src.enchantments)) {
    normalized.enchants = src.enchantments
  }
  if (!normalized.hide && Array.isArray(src.flags)) {
    normalized.hide = src.flags
      .filter((f) => typeof f === 'string')
      .map((f) => {
        const stripped = f.toLowerCase().replace(/^hide_/, '')
        return stripped === 'enchants' ? 'enchantments' : stripped
      })
  }
  if (!normalized.potion && Array.isArray(src['potion-effects'])) {
    normalized.potion = src['potion-effects']
      .filter((p) => p && typeof p === 'object' && !Array.isArray(p) && typeof p.effect === 'string')
      .map((p) => ({ type: p.effect, amplifier: typeof p.amplifier === 'number' ? p.amplifier : 0 }))
  }
  return normalized
}

export function renderItemIcon(item, scale = 2, { contain = true } = {}) {
  return icon(normalizeCrateItem(item), scale, 1, { contain })
}

/**
 * Renders an item once into a pre-fitted square `<canvas>` (`16 * scale` px) for synchronous zero-flicker blitting
 * during fast animation frame playback. Returns `null` if unavailable (caller can fall back to `renderItemIcon`).
 */
export async function renderItemCanvas(item, scale = 2) {
  if (!renderEnv.renderer || typeof document === 'undefined' || typeof ImageData === 'undefined') return null
  const normalized = normalizeCrateItem(item)
  const material = String(normalized.material ?? '')
  if (!material || material.includes('%')) return null
  const spec = potionSpec(normalized)
  const color = spec ? (iconSettings.potionColors.get(potionKey(spec)) ?? potionColor(spec.type, spec.effects)) : null
  const known = { ...(iconSettings.resolved.get(material) ?? {}), ...(color !== null ? { potionColor: color } : {}) }
  const image = await renderEnv.renderer.render(normalized, known, scale)
  if (!image) return null

  const slotPx = 16 * scale
  const src = document.createElement('canvas')
  src.width = image.width
  src.height = image.height
  const sctx = src.getContext?.('2d')
  if (!sctx) return null
  sctx.putImageData(new ImageData(image.data, image.width, image.height), 0, 0)

  const out = document.createElement('canvas')
  out.width = slotPx
  out.height = slotPx
  const octx = out.getContext?.('2d')
  if (!octx) return null
  octx.imageSmoothingEnabled = false
  const ox = image.offsetX ?? 0
  const oy = image.offsetY ?? 0
  if (image.width > slotPx || image.height > slotPx || ox !== 0 || oy !== 0) {
    const fit = Math.min(slotPx / image.width, slotPx / image.height)
    const w = image.width * fit
    const h = image.height * fit
    octx.drawImage(src, (slotPx - w) / 2, (slotPx - h) / 2, w, h)
  } else {
    octx.drawImage(src, ox, oy, image.width, image.height)
  }
  return out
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
