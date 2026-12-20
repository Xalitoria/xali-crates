// Shared small safety, parsing, DOM-selector, and file-download helpers for Xali web editors.

/** Property names that must never be assigned onto plain objects from untrusted input. */
export const UNSAFE_KEYS = Object.freeze(new Set(['__proto__', 'constructor', 'prototype']))

const MAX_SAFE_BIG = BigInt(Number.MAX_SAFE_INTEGER)
const MIN_SAFE_BIG = BigInt(Number.MIN_SAFE_INTEGER)
const INT_STR_RE = /^[+-]?\d+$/
const NUM_STR_RE = /^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?$/

/** Returns true when [value] is a finite JS number that is not an unsafe integer. */
export function isSupportedNumber(value) {
  return typeof value === 'number' && Number.isFinite(value) && (!Number.isInteger(value) || Number.isSafeInteger(value))
}

/** Returns true when numeric literal text [text] rounded to `0` despite having a nonzero digit in its significand. */
export function underflowsToZero(text, value) {
  return value === 0 && typeof text === 'string' && /[1-9]/.test(text.split(/[eE]/, 1)[0])
}

/**
 * Parses decimal text [text] into a supported JS number (finite, safe when integral, no silent underflow to zero),
 * returning `null` when invalid or out of safe range. When [integerOnly] is true, requires an integer literal.
 */
export function parseSafeNumber(text, integerOnly = false) {
  if (typeof text !== 'string') return null
  const trimmed = text.trim()
  if (!trimmed) return null
  if (INT_STR_RE.test(trimmed)) {
    const big = BigInt(trimmed)
    if (big > MAX_SAFE_BIG || big < MIN_SAFE_BIG) return null
    return Number(big)
  }
  if (integerOnly || !NUM_STR_RE.test(trimmed)) return null
  const n = Number(trimmed)
  if (!isSupportedNumber(n) || underflowsToZero(trimmed, n)) return null
  return n
}

const JSON_NUM_RE = /-?(?:0|[1-9]\d*)(?:\.\d+)?(?:[eE][+-]?\d+)?/y

/** Like `JSON.stringify`, throwing `RangeError` if [value] contains any non-finite number or unsafe integer. */
export function stringifySafeJson(value) {
  return JSON.stringify(value, (_key, v) => {
    if (typeof v === 'number' && !isSupportedNumber(v)) {
      throw new RangeError(`Cannot serialize unsupported number: ${v}`)
    }
    return v
  })
}

/**
 * Like `JSON.parse`, throwing `RangeError` if any numeric literal overflows to infinity, underflows a nonzero
 * significand to zero, or represents an unsafe integer (outside `±(2^53 - 1)`).
 */
export function parseSafeJson(text) {
  const src = typeof text === 'string' ? text : String(text)
  const parsed = JSON.parse(src)
  let i = 0
  while (i < src.length) {
    const ch = src[i]
    if (ch === '"') {
      i++
      while (i < src.length && src[i] !== '"') {
        if (src[i] === '\\') i++
        i++
      }
      i++
      continue
    }
    if (ch === '-' || (ch >= '0' && ch <= '9')) {
      JSON_NUM_RE.lastIndex = i
      const match = JSON_NUM_RE.exec(src)
      if (match) {
        if (parseSafeNumber(match[0]) === null) {
          throw new RangeError(`Unsupported JSON number: ${match[0]}`)
        }
        i += match[0].length
        continue
      }
    }
    i++
  }
  return parsed
}

/** Returns a normalized, non-secret `origin + pathname` endpoint string (no credentials, query, or fragment). */
export function endpointFingerprint(url) {
  try {
    const parsed = new URL(String(url ?? ''))
    const path = parsed.pathname.replace(/\/+$/, '')
    return `${parsed.origin}${path}`
  } catch {
    return String(url ?? '').replace(/\/+$/, '')
  }
}

/** Returns true when [value] is a non-null, non-array object. */
export function isPlainObject(value) {
  return typeof value === 'object' && value !== null && !Array.isArray(value)
}

/**
 * Safely converts a primitive scalar (string, finite number, or boolean) to text without invoking
 * user-defined `toString()` / `valueOf()` methods on arbitrary parsed objects (e.g. `{ toString: 1 }`).
 */
export function safeText(value, fallback = '') {
  if (typeof value === 'string') return value
  if (typeof value === 'number') return Number.isFinite(value) ? String(value) : fallback
  if (typeof value === 'boolean') return value ? 'true' : 'false'
  return fallback
}

/** Returns true when [key] is safe to assign as a plain-object property. */
export function isSafeKey(key) {
  return typeof key === 'string' && !UNSAFE_KEYS.has(key)
}

/** Returns `obj[key]` when [obj] is a plain object owning plain-object property [key], otherwise `null`. */
export function ownPlain(obj, key) {
  if (!isPlainObject(obj) || typeof key !== 'string' || !Object.hasOwn(obj, key)) return null
  const val = obj[key]
  return isPlainObject(val) ? val : null
}

/** Generates a compact random identifier for draft-writer / presence correlation. */
export function makeClientId() {
  if (globalThis.crypto?.randomUUID) return globalThis.crypto.randomUUID().replace(/-/g, '').slice(0, 16)
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`
}

const memorySession = new Map()

/** Reads [key] from `sessionStorage`, falling back to an in-memory map when site storage is blocked. */
export function safeSessionGet(key, fallback = '') {
  try {
    const val = globalThis.sessionStorage?.getItem?.(key)
    if (val !== null && val !== undefined) return val
  } catch { /* SecurityError in restricted/private browsing contexts */ }
  return memorySession.has(key) ? memorySession.get(key) : fallback
}

/** Writes [value] to `sessionStorage`, always mirroring in memory so blocked storage degrades gracefully. */
export function safeSessionSet(key, value) {
  const text = String(value ?? '')
  memorySession.set(key, text)
  try {
    globalThis.sessionStorage?.setItem?.(key, text)
  } catch { /* SecurityError or quota error in restricted browsing contexts */ }
}

const DISMISSED_WRITER_PREFIX = '~dw:'
const DISMISSED_HASH_PREFIX = '~dh:'
const REV_KEY_RE = /^([^:]+):(-?(?:0|[1-9]\d*))$/

function isPrimitiveWriter(writer) {
  if (typeof writer === 'number') return Number.isFinite(writer)
  if (typeof writer !== 'string' || writer.length === 0) return false
  try { encodeURIComponent(writer); return true } catch { return false }
}

function hasWriterRev(value) {
  return Boolean(
    value
    && typeof value === 'object'
    && isPrimitiveWriter(value.writer)
    && typeof value.rev === 'number'
    && Number.isSafeInteger(value.rev),
  )
}

function encodeWriter(writer) {
  return encodeURIComponent(String(writer))
}

function decodeWriter(encoded) {
  try { return decodeURIComponent(encoded) } catch { return null }
}

function rawFingerprint(raw) {
  let h1 = 0x811c9dc5
  let h2 = 0x01000193
  for (let i = 0; i < raw.length; i++) {
    const c = raw.charCodeAt(i)
    h1 = Math.imul(h1 ^ c, 0x01000193) >>> 0
    h2 = Math.imul(h2 ^ (c + i), 0x85ebca6b) >>> 0
  }
  return `${raw.length}:${h1.toString(16)}:${h2.toString(16)}`
}

function storageKeys(ls) {
  const keys = []
  if (typeof ls?.length === 'number' && typeof ls?.key === 'function') {
    for (let i = 0; i < ls.length; i++) {
      const k = ls.key(i)
      if (typeof k === 'string') keys.push(k)
    }
  }
  return keys
}

function parseWriterRevSuffix(suffix) {
  const match = REV_KEY_RE.exec(suffix)
  if (!match) return null
  const writer = decodeWriter(match[1])
  if (!writer) return null
  const rev = Number(match[2])
  if (!Number.isSafeInteger(rev)) return null
  return { writer, rev }
}

function readDismissed(ls, baseKey) {
  const byWriter = new Map()
  const byHash = new Set()
  const dwPrefix = `${baseKey}${DISMISSED_WRITER_PREFIX}`
  const dhPrefix = `${baseKey}${DISMISSED_HASH_PREFIX}`
  for (const k of storageKeys(ls)) {
    if (k.startsWith(dwPrefix)) {
      const parsed = parseWriterRevSuffix(k.slice(dwPrefix.length))
      if (!parsed) continue
      const prev = byWriter.get(parsed.writer)
      if (prev === undefined || parsed.rev > prev) byWriter.set(parsed.writer, parsed.rev)
    } else if (k.startsWith(dhPrefix)) {
      byHash.add(k.slice(dhPrefix.length))
    }
  }
  return { byWriter, byHash }
}

function isDraftDismissed(dismissed, parsed, raw) {
  if (hasWriterRev(parsed)) {
    const maxRev = dismissed.byWriter.get(String(parsed.writer))
    return maxRev !== undefined && parsed.rev <= maxRev
  }
  if (dismissed.byHash.size === 0) return false
  return dismissed.byHash.has(rawFingerprint(raw))
}

function pruneOrphanTombstones(ls, baseKey) {
  if (typeof ls?.length !== 'number' || typeof ls?.key !== 'function' || !ls?.removeItem) return
  const keys = storageKeys(ls)
  const slotPrefix = `${baseKey}:`
  const dwPrefix = `${baseKey}${DISMISSED_WRITER_PREFIX}`
  const dhPrefix = `${baseKey}${DISMISSED_HASH_PREFIX}`
  const liveWriters = new Set()
  const liveHashes = new Set()
  const maxTombstoneByWriter = new Map()
  for (const k of keys) {
    if (k === baseKey || k.startsWith(slotPrefix)) {
      const raw = ls.getItem(k)
      if (!raw) continue
      try {
        const parsed = JSON.parse(raw)
        if (hasWriterRev(parsed)) liveWriters.add(String(parsed.writer))
        else liveHashes.add(rawFingerprint(raw))
      } catch { /* ignore unreadable slot */ }
    } else if (k.startsWith(dwPrefix)) {
      const parsed = parseWriterRevSuffix(k.slice(dwPrefix.length))
      if (parsed) {
        const prev = maxTombstoneByWriter.get(parsed.writer)
        if (prev === undefined || parsed.rev > prev) maxTombstoneByWriter.set(parsed.writer, parsed.rev)
      }
    }
  }
  for (const k of keys) {
    if (k.startsWith(dwPrefix)) {
      const parsed = parseWriterRevSuffix(k.slice(dwPrefix.length))
      if (!parsed || !liveWriters.has(parsed.writer) || parsed.rev < (maxTombstoneByWriter.get(parsed.writer) ?? -Infinity)) {
        ls.removeItem(k)
      }
    } else if (k.startsWith(dhPrefix)) {
      if (!liveHashes.has(k.slice(dhPrefix.length))) ls.removeItem(k)
    }
  }
}

const MAX_FOREIGN_IMMUTABLE_SLOTS = 3
const FOREIGN_SLOT_MIN_AGE_MS = 10 * 60 * 1000

function listImmutableSlots(ls, baseKey) {
  if (typeof ls?.length !== 'number' || typeof ls?.key !== 'function') return []
  const slotPrefix = `${baseKey}:`
  const out = []
  for (const k of storageKeys(ls)) {
    if (!k.startsWith(slotPrefix)) continue
    const suffix = parseWriterRevSuffix(k.slice(slotPrefix.length))
    if (!suffix) continue
    let at = 0
    try {
      const parsed = JSON.parse(ls.getItem(k) ?? '')
      if (typeof parsed?.at === 'number' && Number.isFinite(parsed.at)) at = parsed.at
    } catch { /* treat unreadable slot as oldest */ }
    out.push({ key: k, writer: suffix.writer, rev: suffix.rev, at })
  }
  return out
}

function pruneExcessForeignImmutableSlots(ls, baseKey, currentWriter, nowAt) {
  if (!ls?.removeItem) return
  const refTime = typeof nowAt === 'number' && Number.isFinite(nowAt) ? nowAt : Date.now()
  const foreign = listImmutableSlots(ls, baseKey)
    .filter((s) => s.writer !== currentWriter)
    .sort((a, b) => (b.at - a.at) || (b.rev - a.rev) || (b.key > a.key ? 1 : b.key < a.key ? -1 : 0))
  for (let i = MAX_FOREIGN_IMMUTABLE_SLOTS; i < foreign.length; i++) {
    // Only evict excess foreign slots older than the liveness window so concurrently open tabs keep their drafts.
    if (refTime - foreign[i].at >= FOREIGN_SLOT_MIN_AGE_MS) {
      ls.removeItem(foreign[i].key)
    }
  }
}

/**
 * Dismisses a persisted draft [expected]:
 * - For immutable revision-scoped slots (`${baseKey}:${writer}:${rev}`), removes that single revision key directly
 *   (no newer revision can share the key, so removal is wait-free and reclaims storage immediately), removes older
 *   revisions of the same writer (`rev < expected.rev`), and prunes stale slots from other writers that are at least
 *   `FOREIGN_SLOT_MIN_AGE_MS` older (`dismissedAt - slot.at >= 10 min`) while preserving live concurrent tabs.
 * - For legacy mutable slots (`${baseKey}` or `${baseKey}:${writer}`), writes an independent tombstone key without
 *   deleting the payload slot, preventing both cross-tab read-then-remove and concurrent-dismissal races.
 */
export function dismissStorageDraft(baseKey, expected) {
  if (!expected) return
  try {
    const ls = globalThis.localStorage
    if (!ls?.getItem || !ls?.setItem) return
    const explicitKey = expected.key ?? expected._key
    if (hasWriterRev(expected)) {
      const immutableKey = draftStorageKey(baseKey, expected.writer, expected.rev)
      if (ls.removeItem && (explicitKey === immutableKey || (!explicitKey && ls.getItem(immutableKey) !== null))) {
        const rawAt = expected._at ?? expected.at
        let dismissedAt = typeof rawAt === 'number' && Number.isFinite(rawAt) ? rawAt : null
        if (dismissedAt === null) {
          try {
            const parsed = JSON.parse(ls.getItem(immutableKey) ?? '')
            if (typeof parsed?.at === 'number' && Number.isFinite(parsed.at)) dismissedAt = parsed.at
          } catch { /* ignore */ }
        }
        ls.removeItem(immutableKey)
        if (dismissedAt !== null) {
          const expWriter = String(expected.writer)
          for (const slot of listImmutableSlots(ls, baseKey)) {
            if (
              (slot.writer !== expWriter && slot.at < dismissedAt && dismissedAt - slot.at >= FOREIGN_SLOT_MIN_AGE_MS)
              || (slot.writer === expWriter && slot.rev < expected.rev)
            ) {
              ls.removeItem(slot.key)
            }
          }
        }
        pruneOrphanTombstones(ls, baseKey)
        return
      }
      ls.setItem(`${baseKey}${DISMISSED_WRITER_PREFIX}${encodeWriter(expected.writer)}:${expected.rev}`, String(Date.now()))
      pruneOrphanTombstones(ls, baseKey)
    } else if (typeof expected._raw === 'string') {
      ls.setItem(`${baseKey}${DISMISSED_HASH_PREFIX}${rawFingerprint(expected._raw)}`, String(Date.now()))
      pruneOrphanTombstones(ls, baseKey)
    }
  } catch { /* ignore storage errors */ }
}

/** Returns the per-writer (and optional immutable revision-scoped) `localStorage` key for [baseKey]. */
export function draftStorageKey(baseKey, writer, rev = undefined) {
  if (!isPrimitiveWriter(writer)) return baseKey
  const enc = encodeWriter(writer)
  if (typeof rev === 'number' && Number.isSafeInteger(rev)) return `${baseKey}:${enc}:${rev}`
  return `${baseKey}:${enc}`
}

/** Returns true when serialized [raw] draft JSON matches [expected] by `(writer, rev)` or exact legacy raw JSON. */
export function storageDraftMatches(raw, expected) {
  if (!raw || !expected) return false
  if (hasWriterRev(expected)) {
    try {
      const parsed = JSON.parse(raw)
      return hasWriterRev(parsed) && String(parsed.writer) === String(expected.writer) && parsed.rev === expected.rev
    } catch { return false }
  }
  return typeof expected._raw === 'string' && raw === expected._raw
}

/** Builds a compact ownership token from a persisted draft returned by `readLatestStorageDraft`. */
export function draftToken(draft) {
  if (!draft) return null
  const key = draft.key ?? draft._key
  if (hasWriterRev(draft)) {
    const tok = key ? { key, writer: draft.writer, rev: draft.rev } : { writer: draft.writer, rev: draft.rev }
    if (typeof draft.at === 'number' && Number.isFinite(draft.at)) Object.defineProperty(tok, '_at', { value: draft.at, configurable: true })
    if (typeof draft._raw === 'string') Object.defineProperty(tok, '_raw', { value: draft._raw, configurable: true })
    return tok
  }
  if (typeof draft._raw === 'string') {
    return key ? { key, _raw: draft._raw } : { _raw: draft._raw }
  }
  return null
}

/** Returns the newest valid, non-dismissed persisted draft under [baseKey] or `${baseKey}:*`, tagging non-enumerable `_key` and `_raw`. */
export function readLatestStorageDraft(baseKey, parseValid) {
  try {
    const ls = globalThis.localStorage
    if (!ls?.getItem) return null
    const dismissed = readDismissed(ls, baseKey)
    const keys = []
    if (typeof ls.length === 'number' && typeof ls.key === 'function') {
      const prefix = `${baseKey}:`
      for (const k of storageKeys(ls)) {
        if (k === baseKey || k.startsWith(prefix)) keys.push(k)
      }
    } else {
      keys.push(baseKey)
    }
    let best = null
    let bestAt = -Infinity
    let bestRev = -Infinity
    let bestKey = ''
    for (const k of keys) {
      try {
        const raw = ls.getItem(k)
        if (!raw) continue
        const parsed = JSON.parse(raw)
        if (isDraftDismissed(dismissed, parsed, raw)) continue
        const valid = parseValid(parsed, raw, k)
        if (!valid) continue
        const at = typeof parsed?.at === 'number' && Number.isFinite(parsed.at) ? parsed.at : 0
        const rev = typeof parsed?.rev === 'number' && Number.isFinite(parsed.rev) ? parsed.rev : 0
        if (!best || at > bestAt || (at === bestAt && rev > bestRev) || (at === bestAt && rev === bestRev && k > bestKey)) {
          Object.defineProperty(valid, '_raw', { value: raw, configurable: true })
          Object.defineProperty(valid, '_key', { value: k, configurable: true })
          best = valid
          bestAt = at
          bestRev = rev
          bestKey = k
        }
      } catch { /* isolate malformed storage records so valid drafts remain recoverable */ }
    }
    return best
  } catch { /* ignore storage errors */ }
  return null
}

/**
 * Writes [payload] using `stringifySafeJson` to an immutable revision-scoped slot (`${baseKey}:${writer}:${rev}`)
 * when `(writer, rev)` is present, refusing stale revisions or unexpected concurrent changes at [expected].
 * Removes older revision slots belonging to the same writer only after the new slot is written durably.
 * Returns the written ownership token `{ key, writer, rev }` or `null` on rejection / storage / numeric error.
 */
export function writeStorageDraft(baseKey, payload, expected = null) {
  try {
    const ls = globalThis.localStorage
    if (!ls?.getItem || !ls?.setItem) return null
    const serialized = stringifySafeJson(payload)
    if (hasWriterRev(payload)) {
      const writer = String(payload.writer)
      const rev = payload.rev
      const enc = encodeWriter(writer)
      const key = `${baseKey}:${enc}:${rev}`
      if (expected) {
        if (hasWriterRev(expected) && (String(expected.writer) !== writer || rev <= expected.rev)) return null
        const expKey = expected.key ?? expected._key
        if (expKey) {
          const expRaw = ls.getItem(expKey)
          if (expRaw !== null && !storageDraftMatches(expRaw, expected)) return null
        }
      }
      const writerPrefix = `${baseKey}:${enc}:`
      const legacyWriterKey = `${baseKey}:${enc}`
      const staleKeys = []
      if (typeof ls.length === 'number' && typeof ls.key === 'function') {
        for (const k of storageKeys(ls)) {
          if (k.startsWith(writerPrefix)) {
            const parsedRev = Number(k.slice(writerPrefix.length))
            if (Number.isSafeInteger(parsedRev)) {
              if (parsedRev >= rev) return null
              staleKeys.push(k)
            }
          } else if (k === legacyWriterKey) {
            const raw = ls.getItem(k)
            if (raw) {
              try {
                const cur = JSON.parse(raw)
                if (hasWriterRev(cur) && String(cur.writer) === writer) {
                  if (cur.rev >= rev) return null
                  staleKeys.push(k)
                }
              } catch { /* ignore */ }
            }
          }
        }
      } else if (ls.getItem(key) !== null) {
        return null
      }
      ls.setItem(key, serialized)
      if (ls.removeItem) {
        for (const oldKey of staleKeys) ls.removeItem(oldKey)
        const expKey = expected?.key ?? expected?._key
        if (expKey && expKey !== key && expKey.startsWith(writerPrefix)) ls.removeItem(expKey)
        pruneExcessForeignImmutableSlots(ls, baseKey, writer, payload?.at)
      }
      return { key, writer: payload.writer, rev }
    }
    const key = draftStorageKey(baseKey, payload?.writer)
    const existing = ls.getItem(key)
    if (existing && expected && !storageDraftMatches(existing, expected)) return null
    ls.setItem(key, serialized)
    return { key, writer: payload?.writer, rev: payload?.rev }
  } catch { /* ignore quota, storage, or unsupported-number errors */ return null }
}

/**
 * Removes the stored draft matching [expected] when owned by [ownerWriter] (or when [ownerWriter] is omitted).
 * When [ownerWriter] is provided and does not own [expected], delegates to `dismissStorageDraft` so legacy mutable
 * foreign slots are never deleted directly while immutable revision-scoped slots are reclaimed wait-free.
 */
export function clearMatchingStorageDraft(key, expected, ownerWriter = null) {
  if (!expected) return
  if (ownerWriter && (!hasWriterRev(expected) || String(expected.writer) !== String(ownerWriter))) {
    dismissStorageDraft(key, expected)
    return
  }
  try {
    const ls = globalThis.localStorage
    if (!ls?.getItem || !ls?.removeItem) return
    const explicitKey = expected.key ?? expected._key
    const candidates = explicitKey
      ? [explicitKey]
      : [...new Set([
          ...(hasWriterRev(expected) ? [draftStorageKey(key, expected.writer, expected.rev)] : []),
          draftStorageKey(key, expected.writer),
          key,
        ])]
    for (const candidate of candidates) {
      const raw = ls.getItem(candidate)
      if (storageDraftMatches(raw, expected)) ls.removeItem(candidate)
    }
    pruneOrphanTombstones(ls, key)
  } catch { /* ignore storage errors */ }
}

/** Unified syntax error for configuration parsers (`yaml.js`, `hocon.js`). */
export class ParseError extends Error {
  /**
   * @param {string} message human-readable description of the syntax problem
   * @param {number|null} [line] 1-based line number
   * @param {number|null} [column] 1-based column number
   */
  constructor(message, line = null, column = null) {
    const loc = line != null ? (column != null ? `line ${line}, column ${column}: ` : `line ${line}: `) : ''
    super(`${loc}${message}`)
    this.name = 'ParseError'
    this.line = line
    this.column = column
  }
}

/** Offers [content] as a browser file download named [filename]. */
export function downloadBlob(filename, content, type = 'text/plain;charset=utf-8') {
  const blob = content instanceof Blob ? content : new Blob([content], { type })
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}

/** Escapes [value] for safe interpolation inside a CSS attribute selector. */
export function escapeSelector(value) {
  const text = safeText(value)
  if (typeof globalThis.CSS?.escape === 'function') return globalThis.CSS.escape(text)
  return text.replace(/["\\]/g, '\\$&')
}
