// A resource pack loaded in the page: reads pack.mcmeta (pack_format & version overlays),
// fonts (to draw titles with glyphs), and item models/textures. Everything stays in the browser.

import { Zip } from './zip.js'
import { DEFAULT_FONT, readFonts, flatten, cells, spaces, validProviders } from './fonts.js'
import { split, pickModel, modelTexture } from './models.js'
import { UnihexSet } from './unihex.js'
import { isPlainObject } from './util.js'
import { activeOverlays, parsePackMeta } from './versions.js'

/** Renderable bounds for bitmap font provider metrics (prevents Infinity advances and oversized tint canvases). */
const MAX_BITMAP_HEIGHT = 512
const MAX_BITMAP_ASCENT = 512
const MAX_BITMAP_CANVAS = 4096

function isBitmapProvider(provider) {
  return Boolean(provider && provider.type === 'bitmap' && typeof provider.file === 'string' && provider.file && Array.isArray(provider.chars) && provider.chars.length > 0)
}

/** Classic 16x16 `ascii.png` character table used by Minecraft 1.8 – 1.12.2 before `font/default.json` existed. */
export const CLASSIC_ASCII_PROVIDER = {
  type: 'bitmap',
  file: 'minecraft:font/ascii.png',
  ascent: 7,
  height: 8,
  chars: [
    '\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000',
    '\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000\u0000',
    ' !"#$%&\'()*+,-./',
    '0123456789:;<=>?',
    '@ABCDEFGHIJKLMNO',
    'PQRSTUVWXYZ[\\]^_',
    '`abcdefghijklmno',
    'pqrstuvwxyz{|}~\u0000',
  ],
}

/** One character of a font that is a picture. [advance] is how far it moves the text on, in pixels of the game's font (8 high). */
export class Glyph {
  constructor(image, sx, sy, sw, sh, ascent, height, advance) {
    Object.assign(this, { image, sx, sy, sw, sh, ascent, height, advance })
    this.scale = height / sh
  }
}

export class Font {
  /** @param {Map<string, Glyph>} glyphs @param {Map<string, number>} spaces */
  constructor(glyphs, spaces, late = null) {
    this.glyphs = glyphs
    this.spaces = spaces
    this.late = late
  }

  loadLate() { return this.late ? this.late.load() : Promise.resolve() }

  glyphOf(character) { return this.glyphs.get(character) ?? this.late?.get(character) ?? null }

  advance(character) {
    return this.spaces.get(character) ?? this.glyphOf(character)?.advance ?? null
  }

  draw(ctx, character, x, lineTop, scale, color) {
    const space = this.spaces.get(character)
    if (space !== undefined) return space
    const glyph = this.glyphOf(character)
    if (!glyph) return null
    const width = glyph.sw * glyph.scale * scale
    const height = glyph.sh * glyph.scale * scale
    if (!Number.isFinite(width) || !Number.isFinite(height) || width <= 0 || height <= 0) return null
    const top = lineTop + (7 - glyph.ascent) * scale
    if (!color || color.toLowerCase() === '#ffffff') {
      ctx.imageSmoothingEnabled = false
      ctx.drawImage(glyph.image, glyph.sx, glyph.sy, glyph.sw, glyph.sh, x, top, width, height)
      return glyph.advance
    }
    const cw = Math.max(1, Math.min(MAX_BITMAP_CANVAS, Math.ceil(width)))
    const ch = Math.max(1, Math.min(MAX_BITMAP_CANVAS, Math.ceil(height)))
    if (!this._scratch) this._scratch = new OffscreenCanvas(cw, ch)
    const layer = this._scratch
    if (layer.width < cw) layer.width = cw
    if (layer.height < ch) layer.height = ch
    const l = layer.getContext('2d')
    l.globalCompositeOperation = 'source-over'
    l.clearRect(0, 0, cw, ch)
    l.imageSmoothingEnabled = false
    l.drawImage(glyph.image, glyph.sx, glyph.sy, glyph.sw, glyph.sh, 0, 0, width, height)
    l.globalCompositeOperation = 'multiply'
    l.fillStyle = color
    l.fillRect(0, 0, cw, ch)
    l.globalCompositeOperation = 'destination-in'
    l.drawImage(glyph.image, glyph.sx, glyph.sy, glyph.sw, glyph.sh, 0, 0, width, height)
    ctx.imageSmoothingEnabled = false
    ctx.drawImage(layer, 0, 0, cw, ch, x, top, cw, ch)
    return glyph.advance
  }
}

export class Pack {
  /** @param {Zip} zip @param {Map<string, any[]>} fonts @param {string} label @param {object} [meta] @param {number|null} [targetPackFormat] */
  constructor(zip, fonts, label, meta = null, targetPackFormat = null) {
    this.zip = zip
    this.fontProviders = fonts
    this.label = label
    this.meta = meta ?? parsePackMeta(null)
    this.packFormat = targetPackFormat ?? this.meta.packFormat
    this.fontCache = new Map()
    this.urlCache = new Map()
    this._overlayCache = new Map()
    this._glyphFontIndex = null
    this._disposed = false
    this._formatSeq = 0
    this.formatGen = 0
    this.namespaces = [...new Set(zip.list().map((p) => p.match(/^(?:[^/]+\/)?assets\/([^/]+)\//)?.[1]).filter(Boolean))].sort()
  }

  /** Re-evaluates version overlays and font providers for a new [targetPackFormat], releasing previous cached bitmaps/URLs. */
  async setPackFormat(targetPackFormat) {
    if (this._disposed) return false
    const seq = ++this._formatSeq
    const effectiveFormat = targetPackFormat ?? this.meta.packFormat
    if (effectiveFormat === this.packFormat) return false
    const overlays = activeOverlays(this.meta, effectiveFormat)
    const fonts = await readFontsWithOverlays(this.zip, overlays)
    if (this._disposed || seq !== this._formatSeq) return false
    this._releaseCaches()
    this.packFormat = effectiveFormat
    this.fontProviders = fonts
    return true
  }

  static async load(blob, label = 'resource pack', targetPackFormat = null) {
    const zip = await Zip.open(blob)
    let meta = parsePackMeta(null)
    if (zip.has('pack.mcmeta')) {
      try { meta = parsePackMeta(await zip.json('pack.mcmeta')) } catch { /* ignore invalid mcmeta */ }
    }
    const effectiveFormat = targetPackFormat ?? meta.packFormat
    const overlays = activeOverlays(meta, effectiveFormat)
    const fonts = await readFontsWithOverlays(zip, overlays)
    return new Pack(zip, fonts, label, meta, effectiveFormat)
  }

  /** Resolves [assetPath] (`assets/...`) through active overlays matching [targetPackFormat], then pack root. */
  resolvePath(assetPath, targetPackFormat = this.packFormat) {
    let overlays = this._overlayCache.get(targetPackFormat)
    if (!overlays) {
      overlays = activeOverlays(this.meta, targetPackFormat)
      this._overlayCache.set(targetPackFormat, overlays)
    }
    for (const dir of overlays) {
      const candidate = `${dir}/${assetPath}`
      if (this.zip.has(candidate)) return candidate
    }
    return this.zip.has(assetPath) ? assetPath : null
  }

  has(assetPath, targetPackFormat = this.packFormat) {
    return this.resolvePath(assetPath, targetPackFormat) !== null
  }

  async readJson(assetPath, targetPackFormat = this.packFormat) {
    const resolved = this.resolvePath(assetPath, targetPackFormat)
    return resolved ? this.zip.json(resolved) : null
  }

  async readBytes(assetPath, targetPackFormat = this.packFormat) {
    const resolved = this.resolvePath(assetPath, targetPackFormat)
    return resolved ? this.zip.bytes(resolved) : null
  }

  fontKeys() { return [...this.fontProviders.keys()].sort() }

  /**
   * Maps each bitmap character defined in the pack's font JSONs to its font key (with `minecraft:default` first),
   * without decoding any PNG spritesheets.
   * @returns {Map<string, string>}
   */
  glyphFontIndex() {
    if (this._glyphFontIndex) return this._glyphFontIndex
    const found = new Map()
    const keys = [...this.fontProviders.keys()].sort((a, b) => (b === DEFAULT_FONT) - (a === DEFAULT_FONT) || (a < b ? -1 : a > b ? 1 : 0))
    for (const key of keys) {
      for (const provider of flatten(this.fontProviders, key)) {
        if (!isBitmapProvider(provider)) continue
        for (const row of provider.chars) {
          if (typeof row !== 'string') continue
          for (const ch of cells(row)) {
            if (ch !== '\u0000' && !found.has(ch)) found.set(ch, key)
          }
        }
      }
    }
    this._glyphFontIndex = found
    return found
  }

  font(fontKey = DEFAULT_FONT) {
    if (this._disposed) return Promise.resolve(new Font(new Map(), new Map(), null))
    if (!this.fontCache.has(fontKey)) {
      const pending = this.buildFont(fontKey).catch((err) => {
        if (this.fontCache.get(fontKey) === pending) this.fontCache.delete(fontKey)
        throw err
      })
      this.fontCache.set(fontKey, pending)
    }
    return this.fontCache.get(fontKey)
  }

  async buildFont(fontKey) {
    const providers = flatten(this.fontProviders, fontKey)
    return buildFont(providers, async (file) => {
      const { ns, path } = split(file)
      const image = await this.image(`assets/${ns}/textures/${path}`)
      return image ? { image, width: image.width, height: image.height, pixels: readPixels(image) } : null
    }, async (file) => {
      const { ns, path } = split(file)
      return this.readBytes(`assets/${ns}/${path}`)
    })
  }

  async image(path) {
    if (this._disposed) return null
    const resolved = this.resolvePath(path)
    if (!resolved) return null
    try {
      const img = await createImageBitmap(new Blob([await this.zip.bytes(resolved)], { type: 'image/png' }))
      if (this._disposed) {
        try { img.close() } catch { /* already closed */ }
        return null
      }
      return img
    } catch { return null }
  }

  async url(path) {
    if (this._disposed) return null
    const resolved = this.resolvePath(path)
    if (!resolved) return null
    if (!this.urlCache.has(resolved)) {
      const pending = this.zip.bytes(resolved).then((b) => {
        if (this._disposed) return null
        return URL.createObjectURL(new Blob([b], { type: 'image/png' }))
      }).catch((err) => {
        if (this.urlCache.get(resolved) === pending) this.urlCache.delete(resolved)
        throw err
      })
      this.urlCache.set(resolved, pending)
    }
    return this.urlCache.get(resolved)
  }

  itemTextures(id, extra = {}) {
    const base = extra.material ?? id
    const candidates = []
    if (extra.itemModel) candidates.push(this.fromDefinition(extra.itemModel, extra))
    candidates.push(this.fromDefinition(`minecraft:${base}`, extra))
    candidates.push(this.url(`assets/minecraft/textures/item/${base}.png`))
    candidates.push(this.url(`assets/minecraft/textures/items/${base}.png`))
    return candidates
  }

  async fromDefinition(itemKey, extra) {
    const { ns, path } = split(itemKey)
    const def = await this.readJson(`assets/${ns}/items/${path}.json`)
    if (!def) return null
    const model = pickModel(def, { customModelData: extra.customModelData })
    if (!model) return null
    const read = async (modelNs, modelPath) => this.readJson(`assets/${modelNs}/models/${modelPath}.json`)
    const texture = await modelTexture(read, model)
    if (!texture) return null
    const found = split(texture)
    return (await this.url(`assets/${found.ns}/textures/${found.path}.png`)) ?? this.url(`assets/${found.ns}/textures/${found.path.replace(/^item\//, 'items/').replace(/^block\//, 'blocks/')}.png`)
  }

  async summary() {
    const providers = [...this.fontProviders.keys()].map((k) => flatten(this.fontProviders, k)).flat()
    return {
      namespaces: this.namespaces,
      fonts: this.fontProviders.size,
      bitmaps: providers.filter(isBitmapProvider).length,
      packFormat: this.packFormat,
      overlays: this.meta.overlays.length,
    }
  }

  _releaseCaches() {
    for (const pending of this.urlCache.values()) {
      Promise.resolve(pending).then((url) => { if (url) URL.revokeObjectURL(url) }).catch(() => {})
    }
    const closed = new Set()
    for (const pending of this.fontCache.values()) {
      Promise.resolve(pending).then((font) => {
        if (!font?.glyphs) return
        for (const glyph of font.glyphs.values()) {
          const img = glyph?.image
          if (img && typeof img.close === 'function' && !closed.has(img)) {
            closed.add(img)
            try { img.close() } catch { /* already closed */ }
          }
        }
      }).catch(() => {})
    }
    this.urlCache.clear()
    this.fontCache.clear()
    this._overlayCache.clear()
    this._glyphFontIndex = null
    this.formatGen++
  }

  dispose() {
    this._disposed = true
    this._releaseCaches()
  }
}

/** Reads fonts from the pack root plus any active version overlays (overlay providers take priority). */
async function readFontsWithOverlays(zip, overlays) {
  const base = await readFonts(zip)
  if (!overlays || overlays.length === 0) return base
  const merged = new Map()
  // Overlays are ordered highest-priority first; prepend overlay providers before base providers.
  for (const dir of overlays) {
    const prefix = `${dir}/assets/`
    for (const path of zip.list()) {
      if (!path.startsWith(prefix)) continue
      const match = path.slice(dir.length + 1).match(/^assets\/([^/]+)\/font\/(.+)\.json$/)
      if (!match) continue
      try {
        const data = await zip.json(path)
        if (!isPlainObject(data)) continue
        const key = `${match[1]}:${match[2]}`
        const providers = validProviders(data.providers)
        merged.set(key, [...(merged.get(key) ?? []), ...providers])
      } catch { /* ignore invalid font json */ }
    }
  }
  for (const [key, providers] of base.entries()) {
    merged.set(key, [...(merged.get(key) ?? []), ...providers])
  }
  return merged
}

export async function buildFont(providers, load, loadBytes = null) {
  const list = Array.isArray(providers) ? providers : []
  const bitmapProviders = list.filter(isBitmapProvider)
  const loadedByIndex = new Array(bitmapProviders.length)
  // Decode bitmap sheets concurrently (bounded to 8 in-flight) while applying glyphs in exact provider priority order.
  const concurrency = Math.min(8, bitmapProviders.length)
  let next = 0
  await Promise.all(Array.from({ length: concurrency }, async () => {
    while (true) {
      const idx = next++
      if (idx >= bitmapProviders.length) break
      loadedByIndex[idx] = await load(bitmapProviders[idx].file)
    }
  }))
  const glyphs = new Map()
  const usedImages = new Set()
  for (let i = 0; i < bitmapProviders.length; i++) {
    const provider = bitmapProviders[i]
    const loaded = loadedByIndex[i]
    if (!loaded) continue
    const rows = provider.chars.map((row) => (typeof row === 'string' ? cells(row) : []))
    const columns = Math.max(0, ...rows.map((r) => r.length))
    if (columns <= 0 || rows.length <= 0) continue
    const imgWidth = loaded.width ?? loaded.image?.width
    const imgHeight = loaded.height ?? loaded.image?.height
    const sw = Math.floor(imgWidth / columns)
    const sh = Math.floor(imgHeight / rows.length)
    if (!Number.isFinite(sw) || !Number.isFinite(sh) || sw <= 0 || sh <= 0) continue
    const height = typeof provider.height === 'number' && Number.isFinite(provider.height) && provider.height > 0 && provider.height <= MAX_BITMAP_HEIGHT ? provider.height : 8
    const ascent = typeof provider.ascent === 'number' && Number.isFinite(provider.ascent) && Math.abs(provider.ascent) <= MAX_BITMAP_ASCENT ? provider.ascent : 0
    const scale = height / sh
    if (!Number.isFinite(scale) || scale <= 0) continue
    rows.forEach((row, r) => row.forEach((character, c) => {
      if (character === '\u0000' || glyphs.has(character)) return
      const width = visibleWidth(loaded.pixels, imgWidth, c * sw, r * sh, sw, sh)
      const advance = Math.round(width * scale) + 1
      if (!Number.isFinite(advance) || advance < 0) return
      glyphs.set(character, new Glyph(loaded.image, c * sw, r * sh, sw, sh, ascent, height, advance))
      usedImages.add(loaded.image)
    }))
  }
  // Close any decoded spritesheet whose characters were all shadowed or skipped so GPU bitmaps do not leak.
  for (const loaded of loadedByIndex) {
    const img = loaded?.image
    if (img && !usedImages.has(img) && typeof img.close === 'function') {
      try { img.close() } catch { /* already closed */ }
    }
  }
  const hex = list.filter((p) => p && p.type === 'unihex' && typeof p.hex_file === 'string' && p.hex_file)
  const late = hex.length && loadBytes ? new UnihexSet(hex, loadBytes, (picture, advance) => {
    const canvas = new OffscreenCanvas(picture.width, picture.height)
    canvas.getContext('2d').putImageData(new ImageData(picture.data, picture.width, picture.height), 0, 0)
    return new Glyph(canvas, 0, 0, picture.width, picture.height, 7, 8, advance)
  }) : null
  return new Font(glyphs, spaces(list), late)
}

let _pixelCanvas = null
let _pixelCtx = null

function readPixels(image) {
  if (!_pixelCanvas) {
    _pixelCanvas = new OffscreenCanvas(image.width, image.height)
    _pixelCtx = _pixelCanvas.getContext('2d', { willReadFrequently: true })
  } else {
    if (_pixelCanvas.width < image.width) _pixelCanvas.width = image.width
    if (_pixelCanvas.height < image.height) _pixelCanvas.height = image.height
  }
  _pixelCtx.clearRect(0, 0, image.width, image.height)
  _pixelCtx.drawImage(image, 0, 0)
  return _pixelCtx.getImageData(0, 0, image.width, image.height).data
}

function visibleWidth(pixels, stride, x0, y0, width, height) {
  for (let x = width - 1; x >= 0; x--) {
    for (let y = 0; y < height; y++) if (pixels[((y0 + y) * stride + x0 + x) * 4 + 3] > 0) return x + 1
  }
  return 0
}
