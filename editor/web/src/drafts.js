// Local draft persistence and safe recovery for XaliCrates (dirty documents and unapplied raw YAML).

import { clearMatchingStorageDraft, dismissStorageDraft, draftStorageKey, endpointFingerprint, isPlainObject, isSafeKey, ownPlain, readLatestStorageDraft, writeStorageDraft } from './shared/util.js'

export const DRAFT_KEY = 'xc-editor-draft'
export const DRAFT_DEBOUNCE_MS = 300

/** Returns the per-writer (or immutable revision-scoped when [rev] is provided) `localStorage` key for [writer]. */
export function draftKeyFor(writer, rev = undefined) {
  return draftStorageKey(DRAFT_KEY, writer, rev)
}

/** Returns a stable non-secret fingerprint identifying the connected backend (including normalized path), or `'local'`. */
export function sourceFingerprint(source) {
  if (!source || source.mode === 'local') return 'local'
  if (source.mode === 'direct') return `direct:${endpointFingerprint(source.apiUrl)}`
  return `relay:${endpointFingerprint(source.url)}:${source.session ?? 'pending'}`
}

/** Parses a `kind:id` document key (`crate` or `animation`) with a safe ID, or returns `null`. */
export function parseDocKey(key) {
  if (typeof key !== 'string') return null
  const [kind, ...rest] = key.split(':')
  const id = rest.join(':')
  if ((kind !== 'crate' && kind !== 'animation') || !id || !isSafeKey(id)) return null
  return { kind, id }
}

/** Reads and validates the newest persisted draft from `localStorage`, returning `null` if absent or empty. */
export function readDraft() {
  return readLatestStorageDraft(DRAFT_KEY, (parsed) => {
    if (!isPlainObject(parsed)) return null
    const crates = isPlainObject(parsed.crates) ? parsed.crates : {}
    const animations = isPlainObject(parsed.animations) ? parsed.animations : {}
    const rawDirty = Array.isArray(parsed.dirty) ? parsed.dirty : []
    const validDirty = rawDirty.filter((k) => {
      const ref = parseDocKey(k)
      if (!ref) return false
      return ref.kind === 'crate' ? Boolean(ownPlain(crates, ref.id)) : Boolean(ownPlain(animations, ref.id))
    })
    const rawDrafts = {}
    if (isPlainObject(parsed.rawDrafts)) {
      for (const [k, text] of Object.entries(parsed.rawDrafts)) {
        if (parseDocKey(k) && typeof text === 'string') rawDrafts[k] = text
      }
    }
    const overwriteReasons = {}
    if (isPlainObject(parsed.overwriteReasons)) {
      for (const [k, reason] of Object.entries(parsed.overwriteReasons)) {
        if (parseDocKey(k) && typeof reason === 'string' && reason) overwriteReasons[k] = reason
      }
    }
    if (validDirty.length === 0 && Object.keys(rawDrafts).length === 0) return null
    return { ...parsed, crates, animations, dirty: validDirty, rawDrafts, overwriteReasons }
  })
}

/** Persists dirty documents and any unapplied raw YAML drafts under a per-writer `(writer, rev)` slot. Returns true if written. */
export function writeDraft(store, fingerprint, writer, rev, rawDraftMap = null, expected = null, overwriteMap = null) {
  const crates = {}
  const animations = {}
  const dirty = []
  for (const key of store.dirty) {
    const ref = parseDocKey(key)
    if (!ref) continue
    const doc = store.getDocument(ref.kind, ref.id)
    if (!doc) continue
    if (ref.kind === 'crate') crates[ref.id] = doc
    else animations[ref.id] = doc
    dirty.push(key)
  }
  const rawDrafts = {}
  if (rawDraftMap instanceof Map) {
    for (const [key, text] of rawDraftMap.entries()) {
      const ref = parseDocKey(key)
      if (!ref || typeof text !== 'string') continue
      rawDrafts[key] = text
      // Also snapshot the base document so raw-only drafts for IDs absent on the next load remain reachable.
      const bucket = ref.kind === 'crate' ? crates : animations
      if (!Object.hasOwn(bucket, ref.id)) {
        const doc = store.getDocument(ref.kind, ref.id)
        if (doc) bucket[ref.id] = doc
      }
    }
  }
  if (dirty.length === 0 && Object.keys(rawDrafts).length === 0) return false
  const payload = { source: fingerprint, writer, rev, crates, animations, dirty, at: Date.now() }
  if (Object.keys(rawDrafts).length > 0) payload.rawDrafts = rawDrafts
  if (overwriteMap instanceof Map && overwriteMap.size > 0) {
    const reasons = {}
    const activeKeys = new Set([...dirty, ...Object.keys(rawDrafts)])
    for (const [k, reason] of overwriteMap.entries()) {
      if (activeKeys.has(k) && parseDocKey(k) && typeof reason === 'string' && reason) reasons[k] = reason
    }
    if (Object.keys(reasons).length > 0) payload.overwriteReasons = reasons
  }
  return Boolean(writeStorageDraft(DRAFT_KEY, payload, expected))
}

/** Removes the stored draft matching [expected] when owned by [ownerWriter], or records a revision-specific dismissal otherwise. */
export function clearDraftMatching(expected, ownerWriter = null) {
  clearMatchingStorageDraft(DRAFT_KEY, expected, ownerWriter)
}

/**
 * Dismisses a recovered draft: removes an immutable revision-scoped slot directly (`${DRAFT_KEY}:${writer}:${rev}`),
 * or writes an independent tombstone key for a legacy mutable slot without deleting another writer's payload slot.
 */
export function dismissDraft(expected) {
  dismissStorageDraft(DRAFT_KEY, expected)
}
