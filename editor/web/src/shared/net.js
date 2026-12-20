// Shared endpoint validation, private-host-screened pack URL checking, encrypted relay transport,
// and IndexedDB-cached HTTP range pack loading for Xali web editors.

import { base64, bytesOf } from './relayCore.js'
import { BlockCache, RangeFile } from './remote.js'

/** Pattern of a short 12-character URL-safe base64 relay session code (`#<code>`). */
export const SESSION_CODE_RE = /^[A-Za-z0-9_-]{12}$/

/** Loopback hostnames permitted over plain HTTP — kept aligned with `connect-src` in `index.html`. */
const LOOPBACK_HOSTS = new Set(['localhost', '127.0.0.1'])

/** Default maximum size accepted for a non-ranged external resource-pack download (128 MiB). */
export const MAX_PACK_BYTES = 128 * 1024 * 1024

/** Default timeout for direct external resource-pack fetches (60 s). */
export const PACK_FETCH_TIMEOUT_MS = 60_000

const decoder = new TextDecoder()

/**
 * Validates an editor server or relay endpoint URL: allows only `https:` (with a non-empty hostname)
 * or loopback `http:` (`localhost` / `127.0.0.1`, matching `connect-src` CSP), with no embedded credentials.
 */
export function isSafeEndpoint(raw) {
  try {
    const uri = new URL(String(raw ?? '').trim())
    if (uri.username || uri.password) return false
    if (uri.protocol === 'https:') return Boolean(uri.hostname)
    if (uri.protocol === 'http:') return LOOPBACK_HOSTS.has(uri.hostname.toLowerCase())
    return false
  } catch {
    return false
  }
}

function isPrivateIpv4(a, b, c, d) {
  if (a === 0 || a === 10 || a === 127) return true
  if (a === 100 && b >= 64 && b <= 127) return true
  if (a === 169 && b === 254) return true
  if (a === 172 && b >= 16 && b <= 31) return true
  if (a === 192 && b === 0 && (c === 0 || c === 2)) return true
  if (a === 192 && b === 168) return true
  if (a === 198 && (b === 18 || b === 19)) return true
  if (a === 198 && b === 51 && c === 100) return true
  if (a === 203 && b === 0 && c === 113) return true
  return a >= 224 && d >= 0
}

function parseIpv4(host) {
  const parts = host.split('.')
  if (parts.length !== 4) return null
  const octets = []
  for (const part of parts) {
    if (!/^(?:0|[1-9]\d{0,2})$/.test(part)) return null
    const n = Number(part)
    if (n > 255) return null
    octets.push(n)
  }
  return octets
}

function parseIpv6(raw) {
  let host = raw
  const lastColon = host.lastIndexOf(':')
  let tailGroups = []
  if (lastColon >= 0 && host.slice(lastColon + 1).includes('.')) {
    const v4 = parseIpv4(host.slice(lastColon + 1))
    if (!v4) return null
    tailGroups = [(v4[0] << 8) | v4[1], (v4[2] << 8) | v4[3]]
    host = host.slice(0, lastColon)
    if (host.endsWith(':')) host += ':'
  }
  const halves = host.split('::')
  if (halves.length > 2) return null
  const parseSide = (side) => {
    if (!side) return []
    const items = side.split(':')
    const out = []
    for (const item of items) {
      if (!/^[0-9a-f]{1,4}$/i.test(item)) return null
      out.push(Number.parseInt(item, 16))
    }
    return out
  }
  const left = parseSide(halves[0])
  const right = halves.length === 2 ? parseSide(halves[1]) : []
  if (!left || !right) return null
  const used = left.length + right.length + tailGroups.length
  if (halves.length === 2) {
    const fill = 8 - used
    if (fill < 1) return null
    return [...left, ...Array(fill).fill(0), ...right, ...tailGroups]
  }
  return used === 8 ? [...left, ...tailGroups] : null
}

/**
 * Returns true when [rawHost] refers to a loopback, link-local, RFC 1918, CGNAT, unspecified,
 * local-suffix (`.localhost`, `.local`, `.internal`), or IPv4-mapped/NAT64/6to4 private address.
 */
export function isPrivateHost(rawHost) {
  let host = String(rawHost ?? '').trim().toLowerCase()
  if (host.startsWith('[') && host.endsWith(']')) host = host.slice(1, -1)
  if (host.includes(':')) {
    const zoneIdx = host.indexOf('%')
    if (zoneIdx >= 0) host = host.slice(0, zoneIdx)
  }
  host = host.replace(/\.+$/, '')
  if (!host) return true
  try {
    const parsed = new URL(`http://${host.includes(':') ? `[${host}]` : host}/`)
    if (parsed.username || parsed.password || parsed.port || parsed.pathname !== '/' || parsed.search || parsed.hash) return true
    host = parsed.hostname.replace(/^\[|\]$/g, '').replace(/\.+$/, '')
  } catch {
    return true
  }
  if (!host) return true
  if (host === 'localhost' || host === 'home.arpa' || host.endsWith('.localhost') || host.endsWith('.local') || host.endsWith('.internal') || host.endsWith('.home.arpa')) {
    return true
  }
  const v4 = parseIpv4(host)
  if (v4) return isPrivateIpv4(v4[0], v4[1], v4[2], v4[3])
  if (!host.includes('.') && !host.includes(':')) return true
  if (host.includes(':')) {
    const g = parseIpv6(host)
    if (!g) return true
    const allZero6 = g[0] === 0 && g[1] === 0 && g[2] === 0 && g[3] === 0 && g[4] === 0 && g[5] === 0
    if (allZero6 && g[6] === 0 && (g[7] === 0 || g[7] === 1)) return true
    if ((g[0] & 0xfe00) === 0xfc00) return true // fc00::/7 ULA
    if ((g[0] & 0xffc0) === 0xfe80) return true // fe80::/10 link-local
    if ((g[0] & 0xffc0) === 0xfec0) return true // fec0::/10 deprecated site-local
    if ((g[0] & 0xff00) === 0xff00) return true // ff00::/8 multicast
    if (g[0] === 0x2001 && g[1] === 0x0db8) return true // 2001:db8::/32 docs
    // NAT64 local-use prefix 64:ff9b:1::/48.
    if (g[0] === 0x0064 && g[1] === 0xff9b && g[2] === 0x0001) return true
    const checkEmbedded = (hi, lo) => isPrivateIpv4(hi >> 8, hi & 0xff, lo >> 8, lo & 0xff)
    // IPv4-mapped ::ffff:0:0/96, IPv4-translated ::ffff:0:0:0/96, IPv4-compatible ::/96, NAT64 64:ff9b::/96.
    const v4Mapped = g[0] === 0 && g[1] === 0 && g[2] === 0 && g[3] === 0 && g[4] === 0 && g[5] === 0xffff
    const v4Translated = g[0] === 0 && g[1] === 0 && g[2] === 0 && g[3] === 0 && g[4] === 0xffff && g[5] === 0
    const nat64 = g[0] === 0x0064 && g[1] === 0xff9b && g[2] === 0 && g[3] === 0 && g[4] === 0 && g[5] === 0
    if ((v4Mapped || v4Translated || allZero6 || nat64) && checkEmbedded(g[6], g[7])) return true
    // 6to4 2002::/16.
    if (g[0] === 0x2002 && checkEmbedded(g[1], g[2])) return true
    // Teredo 2001::/32 (embedded server IPv4 in g[2..3], obfuscated client IPv4 in ~g[6..7]).
    if (g[0] === 0x2001 && g[1] === 0 && (checkEmbedded(g[2], g[3]) || checkEmbedded(g[6] ^ 0xffff, g[7] ^ 0xffff))) return true
    return false
  }
  return false
}

/**
 * Validates that [url] is an allowed `http(s)` resource-pack URL with no embedded credentials
 * and no loopback/private-network host (unless the editor page itself is served from localhost).
 */
export function validatePackUrl(url, location = globalThis.location) {
  const target = new URL(String(url ?? '').trim())
  if (target.protocol !== 'https:' && (target.protocol !== 'http:' || location?.protocol === 'https:')) {
    throw new Error('Only https:// pack URLs are allowed')
  }
  if (!target.hostname) throw new Error('Pack URL must include a hostname')
  if (target.username || target.password) throw new Error('Pack URL must not contain credentials')
  const pageHost = String(location?.hostname ?? '').toLowerCase().replace(/\.+$/, '')
  const localPage = pageHost === 'localhost' || pageHost === '127.0.0.1'
  if (!localPage && isPrivateHost(target.hostname)) {
    throw new Error('Private network pack URLs are not allowed')
  }
  return target
}

/**
 * Creates a request timeout controller that composes an optional [callerSignal] without requiring
 * `AbortSignal.any`, keeping the timeout active across both `fetch()` and subsequent response-body reads.
 */
export function createRequestTimeout(callerSignal, timeoutMs) {
  const hasTimeout = Number.isFinite(timeoutMs) && timeoutMs > 0
  if (typeof AbortController !== 'function' || (!hasTimeout && !callerSignal)) {
    return {
      signal: callerSignal,
      isTimedOut: () => false,
      isCallerAborted: () => Boolean(callerSignal?.aborted),
      race: (promise) => promise,
      cleanup: () => {},
    }
  }
  const controller = new AbortController()
  let timedOut = false
  let timer = null
  let cleaned = false
  let activeRaces = 0
  const onCallerAbort = () => {
    if (timer) { clearTimeout(timer); timer = null }
    controller.abort(callerSignal.reason)
  }
  if (callerSignal) {
    if (callerSignal.aborted) controller.abort(callerSignal.reason)
    else callerSignal.addEventListener?.('abort', onCallerAbort, { once: true })
  }
  if (hasTimeout && !controller.signal.aborted) {
    timer = setTimeout(() => {
      timer = null
      if (controller.signal.aborted) return
      callerSignal?.removeEventListener?.('abort', onCallerAbort)
      timedOut = true
      controller.abort(new Error('Request timed out'))
    }, timeoutMs)
    // Start unref'd in Node so an abandoned unconsumed request cannot hang the process,
    // and ref() while a race() caller is actively awaiting settlement (Node 22 exits early otherwise).
    timer?.unref?.()
  }
  const cleanup = () => {
    if (cleaned) return
    cleaned = true
    if (timer) { clearTimeout(timer); timer = null }
    callerSignal?.removeEventListener?.('abort', onCallerAbort)
  }
  const race = (promise) => {
    if (controller.signal.aborted) {
      Promise.resolve(promise).catch(() => {})
      return Promise.reject(controller.signal.reason ?? new Error(timedOut ? 'Request timed out' : 'Aborted'))
    }
    activeRaces++
    timer?.ref?.()
    let settled = false
    const release = () => {
      if (settled) return
      settled = true
      activeRaces = Math.max(0, activeRaces - 1)
      if (activeRaces === 0) timer?.unref?.()
    }
    return new Promise((resolve, reject) => {
      const onAbort = () => {
        release()
        reject(controller.signal.reason ?? new Error(timedOut ? 'Request timed out' : 'Aborted'))
      }
      controller.signal.addEventListener('abort', onAbort, { once: true })
      Promise.resolve(promise).then(
        (val) => { controller.signal.removeEventListener('abort', onAbort); release(); resolve(val) },
        (err) => { controller.signal.removeEventListener('abort', onAbort); release(); reject(err) },
      )
    })
  }
  return {
    signal: controller.signal,
    isTimedOut: () => timedOut,
    isCallerAborted: () => Boolean(callerSignal?.aborted && !timedOut),
    race,
    cleanup,
  }
}

/**
 * Wraps a Fetch [response] so reading its body (`text`, `json`, `blob`, `arrayBuffer`) remains bounded
 * by [timeout], cleans up the timer once consumed, and maps timeout errors through [mapTimeoutError].
 */
export function wrapTimedResponse(response, timeout, mapTimeoutError) {
  const read = (method) => async (...args) => {
    try {
      return await timeout.race(response[method](...args))
    } catch (error) {
      if (timeout.isCallerAborted()) throw error
      if (timeout.isTimedOut()) throw mapTimeoutError(error)
      throw error
    } finally {
      timeout.cleanup()
    }
  }
  const wrapped = {
    ok: response.ok,
    status: response.status,
    statusText: response.statusText,
    headers: response.headers,
    url: response.url,
    body: response.body,
    cleanup: () => timeout.cleanup(),
  }
  for (const method of ['text', 'json', 'blob', 'arrayBuffer']) {
    if (typeof response[method] === 'function') wrapped[method] = read(method)
  }
  return wrapped
}

/**
 * Builds a standardized offline timeout `Error` for direct editor HTTP requests,
 * noting that timed-out `PUT`/`POST` writes may still have been applied server-side.
 */
export function createTimeoutError(url, method, timeoutMs, status = null) {
  const secs = Math.max(1, Math.round(timeoutMs / 1000))
  const upper = String(method ?? 'GET').toUpperCase()
  const hint = upper === 'PUT' || upper === 'POST'
    ? 'Your change may still have been saved — reload to check.'
    : 'The server may be offline.'
  const err = new Error(`Request to ${url} timed out after ${secs}s. ${hint}`)
  err.offline = true
  err.timeout = true
  if (status != null) err.status = status
  return err
}

/**
 * Downloads an external resource-pack URL safely (`validatePackUrl`, `credentials: 'omit'`,
 * composable caller `signal` + timeout, and streaming size cap). Also re-validates `response.url`
 * after cross-origin redirects; note that browsers follow CORS redirects before exposing `response.url`,
 * so this check is defense-in-depth alongside browser CORS/CSP and `redirect: 'manual'` would break opaque CDN redirects.
 */
export async function fetchSafePackBlob(url, {
  maxBytes = MAX_PACK_BYTES,
  timeoutMs = PACK_FETCH_TIMEOUT_MS,
  expectedSize = null,
  signal = null,
  fetchFn = null,
  location = globalThis.location,
} = {}) {
  const target = validatePackUrl(url, location)
  const timeout = createRequestTimeout(signal, timeoutMs)
  const packTimeoutError = () => {
    const secs = Math.max(1, Math.round(timeoutMs / 1000))
    const err = new Error(`Resource pack download timed out after ${secs}s.`)
    err.timeout = true
    return err
  }
  try {
    let response
    try {
      response = await timeout.race((fetchFn ?? globalThis.fetch)(target.href, {
        credentials: 'omit',
        ...(timeout.signal ? { signal: timeout.signal } : {}),
      }))
    } catch (error) {
      if (timeout.isCallerAborted()) throw error
      if (timeout.isTimedOut()) throw packTimeoutError()
      throw error
    }
    if (response.url && response.url !== target.href) {
      try {
        validatePackUrl(response.url, location)
      } catch (err) {
        try { await response.body?.cancel?.() } catch { /* ignore */ }
        throw err
      }
    }
    if (!response.ok) {
      try { await response.body?.cancel?.() } catch { /* ignore */ }
      throw new Error(`HTTP ${response.status}`)
    }
    const sizeLimitError = () => new Error(
      maxBytes >= 1024 * 1024
        ? `Resource pack exceeds maximum size (${Math.round(maxBytes / (1024 * 1024))} MiB)`
        : `Resource pack exceeds maximum size (${maxBytes} bytes)`,
    )
    const declared = Number(response.headers?.get?.('content-length') ?? 0)
    if (Number.isFinite(declared) && declared > maxBytes) {
      try { await response.body?.cancel?.() } catch { /* ignore */ }
      throw sizeLimitError()
    }
    let blob
    if (response.body && typeof response.body.getReader === 'function') {
      const reader = response.body.getReader()
      const chunks = []
      let total = 0
      try {
        while (true) {
          let step
          try {
            step = await timeout.race(reader.read())
          } catch (error) {
            try { await reader.cancel() } catch { /* ignore */ }
            if (timeout.isCallerAborted()) throw error
            if (timeout.isTimedOut()) throw packTimeoutError()
            throw error
          }
          const { done, value } = step
          if (done) break
          if (!value || value.byteLength === 0) continue
          total += value.byteLength
          if (total > maxBytes) {
            try { await reader.cancel() } catch { /* ignore */ }
            throw sizeLimitError()
          }
          chunks.push(value)
        }
      } finally {
        try { reader.releaseLock?.() } catch { /* ignore */ }
      }
      blob = new Blob(chunks, { type: response.headers?.get?.('content-type') || '' })
    } else {
      try {
        blob = await timeout.race(response.blob())
      } catch (error) {
        if (timeout.isCallerAborted()) throw error
        if (timeout.isTimedOut()) throw packTimeoutError()
        throw error
      }
      if (blob.size > maxBytes) throw sizeLimitError()
    }
    if (expectedSize && blob.size !== expectedSize) {
      throw new Error(`Resource pack size mismatch (expected ${expectedSize} bytes, got ${blob.size})`)
    }
    return blob
  } finally {
    timeout.cleanup()
  }
}

function offlineError(message) {
  const err = new Error(message)
  err.offline = true
  return err
}

/** Parses an HTTP JSON error body safely, returning `{}` for non-JSON, `null`, or primitive payloads. */
export function parseJsonError(text) {
  try {
    const parsed = JSON.parse(text)
    return parsed && typeof parsed === 'object' ? parsed : {}
  } catch {
    return {}
  }
}

/** Default client-side timeout for encrypted relay calls (45 s, above relay 504 timeout). */
export const RELAY_TIMEOUT_MS = 45_000

/**
 * Creates an encrypted `/s/<session>/call` transport shared by XaliMenu and XaliCrates relay clients.
 * Handles sealing, client-side timeout & caller abort propagation, HTTP 404/503/504/401 offline classification,
 * `rid` verification, and JSON errors.
 */
export function createRelayTransport({ seal, open, messages = {}, fetchFn = null, timeoutMs = RELAY_TIMEOUT_MS }) {
  const msg = {
    unreachable: (url, detail) => `Cannot reach relay at ${url}: ${detail}`,
    expired: 'This editor link has expired or the server restarted.',
    disconnected: 'The Minecraft server disconnected.',
    timeout: 'The Minecraft server did not respond in time.',
    relayStatus: (status) => `Relay returned HTTP ${status}`,
    decrypt: 'Could not decrypt server answer (invalid link code).',
    ridMismatch: 'Mismatched response id from relay.',
    ended: 'This editor link has ended.',
    serverStatus: (status) => `Server returned HTTP ${status}`,
    ...messages,
  }

  return async function sendRelay({ url, session, key, from = '', path, options = {} }) {
    const rid = base64(globalThis.crypto.getRandomValues(new Uint8Array(12)))
    const payload = {
      rid,
      t: Date.now(),
      from,
      method: options.method ?? 'GET',
      path: path.startsWith('/') ? path : `/${path}`,
      body: options.body ?? null,
      range: options.headers?.Range ?? null,
    }
    const reqTimeoutMs = options.timeoutMs ?? timeoutMs
    const timeout = createRequestTimeout(options.signal, reqTimeoutMs)
    const makeTimeoutError = () => {
      const err = offlineError(msg.timeout)
      err.timeout = true
      return err
    }
    let rawBytes
    try {
      const sealed = await seal(key, session, 'q', payload)
      let response
      try {
        response = await timeout.race((fetchFn ?? globalThis.fetch)(`${url}/s/${session}/call`, {
          method: 'POST',
          body: sealed,
          ...(timeout.signal ? { signal: timeout.signal } : {}),
        }))
      } catch (error) {
        if (timeout.isCallerAborted()) throw error
        if (timeout.isTimedOut()) throw makeTimeoutError()
        throw offlineError(msg.unreachable(url, error.message))
      }
      if (response.status === 404) {
        try { await response.body?.cancel?.() } catch { /* ignore */ }
        throw offlineError(msg.expired)
      }
      if (response.status === 503) {
        let parsed = {}
        try {
          parsed = await timeout.race(response.json())
        } catch (error) {
          if (timeout.isCallerAborted()) throw error
          if (timeout.isTimedOut()) throw makeTimeoutError()
        }
        throw offlineError(parsed?.error ?? msg.disconnected)
      }
      if (response.status === 504) {
        try { await response.body?.cancel?.() } catch { /* ignore */ }
        throw makeTimeoutError()
      }
      if (!response.ok) {
        try { await response.body?.cancel?.() } catch { /* ignore */ }
        throw new Error(msg.relayStatus(response.status))
      }
      try {
        rawBytes = new Uint8Array(await timeout.race(response.arrayBuffer()))
      } catch (error) {
        if (timeout.isCallerAborted()) throw error
        if (timeout.isTimedOut()) throw makeTimeoutError()
        throw offlineError(msg.unreachable(url, error.message))
      }
    } finally {
      timeout.cleanup()
    }

    let answer
    try {
      answer = await open(key, session, 'a', rawBytes)
    } catch {
      throw new Error(msg.decrypt)
    }
    if (answer.rid !== rid) throw new Error(msg.ridMismatch)
    const body = bytesOf(answer.body ?? '')
    if (answer.status === 401) {
      const err = offlineError(msg.ended)
      err.status = 401
      throw err
    }
    if (answer.status >= 400) {
      const parsed = parseJsonError(decoder.decode(body))
      const err = new Error(parsed?.error ?? msg.serverStatus(answer.status))
      err.status = answer.status
      if (answer.status === 503 || answer.status === 504) err.offline = true
      if (answer.status === 504) err.timeout = true
      throw err
    }
    const nullBody = answer.status === 204 || answer.status === 205 || answer.status === 304
    return {
      status: answer.status,
      type: answer.type ?? 'application/json',
      body: nullBody ? new Uint8Array(0) : body,
      nullBody,
    }
  }
}

/**
 * Wraps a ranged `/pack` fetcher in a 1 MiB `RangeFile` backed by IndexedDB `BlockCache` keyed by [hash].
 * @param {number} size total pack size in bytes
 * @param {string|null} hash SHA-256 hash of the pack for persistent block caching
 * @param {(rangeHeader: string) => Promise<Uint8Array>} readRange fetches an inclusive HTTP byte range
 */
export function createRangePackFile(size, hash, readRange, blockSize = 1024 * 1024) {
  const cache = BlockCache.forHash(hash)
  return new RangeFile(size, (start, end) => readRange(`bytes=${start}-${end - 1}`), blockSize, cache)
}
