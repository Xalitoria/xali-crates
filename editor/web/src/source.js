// Connection sources: direct HTTP (#api=...&token=...), encrypted relay (#<code>), or standalone local mode.

import { RelaySource } from './relay.js'
import { starterAnimation, starterCrate } from './schema.js'
import { createRangePackFile, createRequestTimeout, createTimeoutError, isSafeEndpoint, PACK_FETCH_TIMEOUT_MS, parseJsonError, SESSION_CODE_RE, wrapTimedResponse } from './shared/net.js'
import { isSafeKey, parseSafeJson, stringifySafeJson } from './shared/util.js'

export { isSafeEndpoint }

const CODE_RE = SESSION_CODE_RE

export function defaultRelay() {
  const origin = globalThis.location?.origin
  if (origin && /^https?:\/\//.test(origin)) {
    return `${origin}/relay`
  }
  return 'https://crate.xali.to/relay'
}

/** Parses a pasted editor link (`https://crate.xali.to/#<code>`), raw fragment (`#<code>`), or bare 12-char code. */
export function parseLinkInput(raw) {
  const text = String(raw ?? '').trim()
  if (!text) return { mode: 'local' }
  if (CODE_RE.test(text)) return parseHash(`#${text}`)
  let fallbackRelay = null
  if (/^https?:\/\//i.test(text)) {
    try {
      const uri = new URL(text)
      if (isSafeEndpoint(uri.origin)) fallbackRelay = `${uri.origin}/relay`
    } catch { /* fall back to defaultRelay() */ }
  }
  const hashIdx = text.indexOf('#')
  if (hashIdx >= 0) return parseHash(text.slice(hashIdx), fallbackRelay)
  return parseHash(text, fallbackRelay)
}

export function parseHash(hashStr, fallbackRelay = null) {
  const raw = String(hashStr ?? '').replace(/^#/, '').trim()
  if (!raw) return { mode: 'local' }
  const firstPart = raw.split('&')[0]
  if (CODE_RE.test(firstPart)) {
    const params = new URLSearchParams(raw.includes('&') ? raw.slice(firstPart.length + 1) : '')
    const rawRelay = params.get('relay')
    if (rawRelay && !isSafeEndpoint(rawRelay)) {
      return { mode: 'invalid', error: 'Refused unsafe relay URL (must use https:// or localhost).' }
    }
    return {
      mode: 'relay',
      code: firstPart,
      relay: (rawRelay || fallbackRelay || defaultRelay()).replace(/\/+$/, ''),
      crate: params.get('crate') || null,
    }
  }
  const params = new URLSearchParams(raw)
  if (params.get('api') && params.get('token')) {
    const rawApi = params.get('api').replace(/\/+$/, '')
    if (!isSafeEndpoint(rawApi)) {
      return { mode: 'invalid', error: 'Refused unsafe server API URL (must use https:// or localhost).' }
    }
    return {
      mode: 'direct',
      api: rawApi,
      token: params.get('token'),
      crate: params.get('crate') || null,
    }
  }
  return { mode: 'local' }
}

export const DIRECT_TIMEOUT_MS = 30_000

export class DirectSource {
  constructor(apiUrl, token, from = '', { timeoutMs = DIRECT_TIMEOUT_MS } = {}) {
    this.mode = 'direct'
    this.apiUrl = apiUrl.replace(/\/+$/, '')
    this.token = token
    this.from = from
    this.timeoutMs = timeoutMs
    this.infoData = null
  }

  async requestRaw(path, options = {}) {
    const method = (options.method ?? 'GET').toUpperCase()
    const headers = {
      Authorization: `Bearer ${this.token}`,
      ...(options.body ? { 'Content-Type': 'application/json' } : {}),
      ...(this.from ? { 'X-Editor-From': this.from } : {}),
      ...(options.headers ?? {}),
    }
    const timeoutMs = options.timeoutMs ?? this.timeoutMs ?? DIRECT_TIMEOUT_MS
    const timeout = createRequestTimeout(options.signal, timeoutMs)
    const makeTimeoutError = (status = null) => createTimeoutError(this.apiUrl, method, timeoutMs, status)
    let res
    try {
      res = await timeout.race(fetch(`${this.apiUrl}/v1${path}`, {
        method,
        headers,
        body: options.body,
        ...(timeout.signal ? { signal: timeout.signal } : {}),
      }))
    } catch (error) {
      timeout.cleanup()
      if (timeout.isCallerAborted()) throw error
      if (timeout.isTimedOut()) throw makeTimeoutError()
      const err = new Error(`Cannot reach ${this.apiUrl}. The server may be offline (${error.message}).`)
      err.offline = true
      throw err
    }
    if (res.status === 401) {
      timeout.cleanup()
      try { await res.body?.cancel?.() } catch { /* ignore */ }
      const err = new Error('This editor link has expired. Run /xcrates web again.')
      err.status = 401
      err.offline = true
      throw err
    }
    if (!res.ok) {
      let text = ''
      try {
        text = await timeout.race(res.text())
      } catch (error) {
        if (timeout.isCallerAborted()) throw error
        if (timeout.isTimedOut()) throw makeTimeoutError(res.status)
      } finally {
        timeout.cleanup()
      }
      const parsed = parseJsonError(text)
      const err = new Error(parsed?.error ?? `HTTP ${res.status}`)
      err.status = res.status
      if (res.status === 503 || res.status === 504) err.offline = true
      if (res.status === 504) err.timeout = true
      throw err
    }
    if (res.status === 204) timeout.cleanup()
    return wrapTimedResponse(res, timeout, () => makeTimeoutError())
  }

  async request(path, options = {}, { safeJson = false } = {}) {
    const res = await this.requestRaw(path, options)
    const text = await res.text()
    return text ? (safeJson ? parseSafeJson(text) : JSON.parse(text)) : {}
  }

  async info() {
    this.infoData = await this.request('/info')
    return this.infoData
  }
  async registries() { return (await this.request('/registries')).registries ?? {} }
  async glyphs() { return (await this.request('/glyphs')).glyphs ?? [] }
  async items(materials) { return (await this.request('/items', { method: 'POST', body: JSON.stringify({ materials }) })).items ?? {} }
  async packFile(size = null, hash = null) {
    if (size) {
      return createRangePackFile(
        size,
        hash,
        async (Range) => new Uint8Array(await (await this.requestRaw('/pack', { headers: { Range } })).arrayBuffer()),
      )
    }
    const res = await this.requestRaw('/pack', { timeoutMs: PACK_FETCH_TIMEOUT_MS })
    return res.blob()
  }
  async skin(url) {
    const res = await this.requestRaw(`/skin?url=${encodeURIComponent(url)}`, { timeoutMs: PACK_FETCH_TIMEOUT_MS })
    return res.blob()
  }
  async loadCrate(id) { return (await this.request(`/crates/${encodeURIComponent(id)}`, {}, { safeJson: true })).crate }
  async saveCrate(id, crate) {
    return this.request(`/crates/${encodeURIComponent(id)}`, { method: 'PUT', body: stringifySafeJson({ crate }) })
  }
  async deleteCrate(id) {
    return this.request(`/crates/${encodeURIComponent(id)}`, { method: 'DELETE' })
  }
  async loadAnimation(id) { return (await this.request(`/animations/${encodeURIComponent(id)}`, {}, { safeJson: true })).animation }
  async saveAnimation(id, animation) {
    return this.request(`/animations/${encodeURIComponent(id)}`, { method: 'PUT', body: stringifySafeJson({ animation }) })
  }
  async deleteAnimation(id) {
    return this.request(`/animations/${encodeURIComponent(id)}`, { method: 'DELETE' })
  }
}

export class LocalSource {
  constructor() {
    this.mode = 'local'
    this.crates = { starter: starterCrate() }
    this.animations = {
      csgo: {
        type: 'CSGO',
        'inventory-title': null,
        csgo: {
          'tick-sound': { sound: 'block.chest.locked', volume: 0.5, pitch: 1.5 },
          'indicator-material': 'redstone_torch',
          'tile-update-ticks': 2,
          'steps-per-speed': 3,
          'final-tick-length': 11,
          'close-delay-ticks': 40,
          'filler-blocks': ['black_stained_glass_pane', 'white_stained_glass_pane', 'gray_stained_glass_pane'],
        },
      },
      starburst: starterAnimation(),
    }
  }

  async info() {
    return {
      plugin: 'XaliCrates (Standalone)',
      version: 'local',
      owner: 'local',
      shared: false,
      readOnly: false,
      autoReload: false,
      initialCrate: 'starter',
      crates: Object.keys(this.crates),
      animations: Object.keys(this.animations),
      builtinAnimations: ['choose', 'csgo', 'discover', 'discover-eula', 'enclose', 'instant', 'match', 'menu', 'open-chest', 'roulette', 'slot-machine'],
      providedAnimations: ['choose', 'csgo', 'discover', 'discover-eula', 'enclose', 'match', 'menu', 'open-chest', 'roulette', 'slot-machine', 'starburst'],
      redeemAvailable: true,
      economyAvailable: true,
      ipVerified: true,
    }
  }
  async registries() { return {} }
  async glyphs() { return [] }
  async items() { return {} }
  async packFile() { return null }
  async skin() { return null }
  async loadCrate(id) { return isSafeKey(id) && Object.hasOwn(this.crates, id) ? structuredClone(this.crates[id]) : null }
  async saveCrate(id, crate) {
    if (!isSafeKey(id)) throw new Error('Invalid document ID.')
    stringifySafeJson({ crate })
    this.crates[id] = structuredClone(crate)
    return { problems: [], reloaded: false }
  }
  async deleteCrate(id) {
    if (isSafeKey(id) && Object.hasOwn(this.crates, id)) delete this.crates[id]
    return { problems: [], reloaded: false }
  }
  async loadAnimation(id) { return isSafeKey(id) && Object.hasOwn(this.animations, id) ? structuredClone(this.animations[id]) : null }
  async saveAnimation(id, anim) {
    if (!isSafeKey(id)) throw new Error('Invalid document ID.')
    stringifySafeJson({ animation: anim })
    this.animations[id] = structuredClone(anim)
    return { problems: [], reloaded: false }
  }
  async deleteAnimation(id) {
    if (isSafeKey(id) && Object.hasOwn(this.animations, id)) delete this.animations[id]
    return { problems: [], reloaded: false }
  }
}

export function createSource(hashStr) {
  const parsed = parseHash(hashStr)
  if (parsed.mode === 'invalid') return { source: new LocalSource(), initialCrate: 'starter', error: parsed.error }
  if (parsed.mode === 'relay') return { source: new RelaySource(parsed.relay, parsed.code), initialCrate: parsed.crate, error: null }
  if (parsed.mode === 'direct') return { source: new DirectSource(parsed.api, parsed.token), initialCrate: parsed.crate, error: null }
  return { source: new LocalSource(), initialCrate: 'starter', error: null }
}
