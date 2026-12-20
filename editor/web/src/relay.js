// End-to-end encrypted relay client for XaliCrates using the shared `web/editor` relay crypto & transport.
// Domain-separated from XaliMenu with salt `xalicrates:session:v1` and AAD prefix `xc1`.

import { createRangePackFile, createRelayTransport, PACK_FETCH_TIMEOUT_MS } from './shared/net.js'
import { createRelayCrypto } from './shared/relayCore.js'
import { parseSafeJson, stringifySafeJson } from './shared/util.js'

const { deriveCode, seal, open, importKey } = createRelayCrypto({
  salt: 'xalicrates:session:v1',
  aadPrefix: 'xc1',
})

export { deriveCode, seal, open, importKey }

const decoder = new TextDecoder()

export class RelaySource {
  constructor(relayUrl, code, from = '') {
    this.mode = 'relay'
    this.url = relayUrl.replace(/\/+$/, '')
    this.from = from
    this.credsPromise = deriveCode(code)
    this.infoData = null
    this.session = null
    this._send = createRelayTransport({
      seal,
      open,
      messages: {
        expired: 'This editor link has expired or the server restarted. Run /xcrates web again.',
        disconnected: 'The Minecraft server disconnected. Reconnect with a new /xcrates web link.',
      },
    })
  }

  async requestRaw(path, options = {}) {
    const { session, key } = await this.credsPromise
    this.session = session
    return this._send({ url: this.url, session, key, from: this.from, path, options })
  }

  async request(path, options = {}, { safeJson = false } = {}) {
    const { body, nullBody } = await this.requestRaw(path, options)
    if (nullBody) return {}
    const text = decoder.decode(body)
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
      return createRangePackFile(size, hash, async (Range) => (await this.requestRaw('/pack', { headers: { Range } })).body)
    }
    const { body } = await this.requestRaw('/pack', { timeoutMs: PACK_FETCH_TIMEOUT_MS })
    return new Blob([body], { type: 'application/zip' })
  }
  async skin(url) {
    const { body } = await this.requestRaw(`/skin?url=${encodeURIComponent(url)}`, { timeoutMs: PACK_FETCH_TIMEOUT_MS })
    return new Blob([body], { type: 'image/png' })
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
