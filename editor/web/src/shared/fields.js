// Shared tracking, committing, and redraw capture/restore for deferred-commit form controls.

import { safeText } from './util.js'

function hasInvalidMarker(node) {
  return Boolean(node.classList?.contains('bad') || node.getAttribute?.('aria-invalid') === 'true')
}

function indexFieldKeys(container) {
  const ordinals = new Map()
  const keyIndex = new Map()
  if (!container?.querySelectorAll) return keyIndex
  for (const node of container.querySelectorAll('[data-field-key]')) {
    const key = node.getAttribute?.('data-field-key')
    if (!key) continue
    const idx = ordinals.get(key) ?? 0
    ordinals.set(key, idx + 1)
    keyIndex.set(node, `${key}\0${idx}`)
  }
  return keyIndex
}

/** Returns true when [node] inside [container] holds an uncommitted edit (or invalid state when enabled). */
export function isFieldDirty(container, node, { allowSelect = false, includeInvalid = false } = {}) {
  if (!node || !container || !container.contains?.(node)) return false
  if (node.classList?.contains('code-editor-input')) return false
  if (node.getAttribute?.('data-transient') === 'true') return false
  const tag = node.tagName?.toUpperCase()
  if (tag !== 'INPUT' && tag !== 'TEXTAREA' && !(allowSelect && tag === 'SELECT')) return false
  if (node.type === 'checkbox') return false
  const tracked = node.getAttribute?.('data-dirty-track') === 'true'
  const invalid = includeInvalid && hasInvalidMarker(node)
  if (!tracked && !invalid) return false
  if (invalid || node._xaliDirty) return true
  const init = node.getAttribute?.('data-initial-value')
  return init !== null && init !== undefined && safeText(node.value ?? '') !== init
}

/** Attaches capture-phase `input`/`change` listeners marking tracked controls inside `getContainer()`. */
export function bindDirtyFieldTracking(doc, getContainer, { allowSelect = false } = {}) {
  if (!doc?.addEventListener) return
  doc.addEventListener('input', (e) => {
    const node = e.target
    const container = getContainer()
    if (!node || !container || !container.contains?.(node)) return
    if (node.classList?.contains('code-editor-input')) return
    if (node.getAttribute?.('data-dirty-track') !== 'true') return
    const tag = node.tagName?.toUpperCase()
    if (tag !== 'INPUT' && tag !== 'TEXTAREA' && !(allowSelect && tag === 'SELECT')) return
    const init = node.getAttribute?.('data-initial-value')
    node._xaliDirty = init === null || init === undefined ? true : safeText(node.value ?? '') !== init
  }, true)
  doc.addEventListener('change', (e) => {
    if (e.target?._xaliDirty) e.target._xaliDirty = false
  }, true)
}

/** Returns all invalid non-code-editor inputs/textareas inside [container]. */
export function findInvalidFields(container) {
  if (!container?.querySelectorAll) return []
  return [...container.querySelectorAll('input.bad, textarea.bad, input[aria-invalid="true"], textarea[aria-invalid="true"]')]
    .filter((n) => !n.classList?.contains('code-editor-input'))
}

/** Returns all dirty (and optionally invalid) tracked controls inside [container]. */
export function findDirtyFields(container, opts = {}) {
  if (!container?.querySelectorAll) return []
  const selector = opts.includeInvalid
    ? '[data-dirty-track="true"], input.bad, textarea.bad, input[aria-invalid="true"], textarea[aria-invalid="true"]'
    : '[data-dirty-track="true"]'
  const seen = new Set()
  const out = []
  for (const node of container.querySelectorAll(selector)) {
    if (seen.has(node)) continue
    seen.add(node)
    if (isFieldDirty(container, node, opts)) out.push(node)
  }
  return out
}

/**
 * Dispatches `change` on every dirty/invalid tracked control in [container] across redraws,
 * deduplicating by node and `(data-field-key, ordinal, value)` so untouched controls never materialize.
 * Returns `false` if the defensive iteration cap is reached with unattempted dirty controls remaining,
 * or (when `includeInvalid` is true) if any control remains invalid (focusing the first invalid field).
 */
export function commitActiveFields(container, opts = {}) {
  const attempted = new Set()
  const findNext = () => {
    const dirty = findDirtyFields(container, opts)
    if (dirty.length === 0) return null
    const keyIndex = indexFieldKeys(container)
    for (const node of dirty) {
      if (attempted.has(node)) continue
      const kIdx = keyIndex.get(node)
      const sig = kIdx ? `${kIdx}\0${safeText(node.value ?? '')}` : null
      if (sig && attempted.has(sig)) continue
      return { node, sig }
    }
    return null
  }
  const initialCount = findDirtyFields(container, opts).length
  const maxPasses = Math.max(32, initialCount * 4)
  let hitLimit = false
  for (let pass = 0; pass < maxPasses; pass++) {
    const next = findNext()
    if (!next) break
    attempted.add(next.node)
    if (next.sig) attempted.add(next.sig)
    next.node._xaliDirty = false
    if (typeof Event === 'function' && typeof next.node.dispatchEvent === 'function') {
      next.node.dispatchEvent(new Event('change', { bubbles: true }))
    }
    if (pass === maxPasses - 1) hitLimit = Boolean(findNext())
  }
  if (hitLimit) return false
  if (!opts.includeInvalid) return true
  const invalid = findInvalidFields(container)
  if (invalid.length > 0) {
    for (const node of invalid) node._xaliDirty = true
    invalid[0].focus?.()
    return false
  }
  return true
}

/** Captures focused, dirty, and (optionally) invalid tracked fields in [container] before a DOM rebuild. */
export function captureFields(container, activeEl, opts = {}) {
  const saved = []
  if (!container?.querySelectorAll) return saved
  const byKey = new Map()
  for (const node of container.querySelectorAll('[data-field-key]')) {
    const key = node.getAttribute?.('data-field-key')
    if (!key) continue
    const ordinal = byKey.get(key) ?? 0
    byKey.set(key, ordinal + 1)
    const focused = node === activeEl
    if (node.validity?.badInput) {
      // Raw badInput text on <input type="number"> is unreadable via `.value`; preserve focus without wedging an empty `.bad` clone.
      if (focused) {
        saved.push({
          key,
          ordinal,
          focused: true,
          dirty: false,
          expanded: false,
          bad: false,
          ariaInvalid: null,
          value: '',
          start: null,
          end: null,
        })
      }
      continue
    }
    const dirty = isFieldDirty(container, node, opts)
    const bad = Boolean(opts.includeInvalid && node.classList?.contains('bad'))
    const ariaInvalid = opts.includeInvalid ? (node.getAttribute?.('aria-invalid') ?? null) : null
    if (focused || dirty || bad || ariaInvalid === 'true') {
      saved.push({
        key,
        ordinal,
        focused,
        dirty,
        expanded: focused && node.getAttribute?.('aria-expanded') === 'true',
        bad,
        ariaInvalid,
        value: node.value,
        start: focused && typeof node.selectionStart === 'number' ? node.selectionStart : null,
        end: focused && typeof node.selectionEnd === 'number' ? node.selectionEnd : null,
      })
    }
  }
  return saved
}

/** Restores previously captured fields into [container] after a DOM rebuild (focusing before setting `.value`). */
export function restoreFields(container, savedFields, { includeInvalid = false } = {}) {
  if (!container?.querySelectorAll || !savedFields.length) return
  const byKey = new Map()
  for (const node of container.querySelectorAll('[data-field-key]')) {
    const key = node.getAttribute?.('data-field-key')
    if (!key) continue
    const list = byKey.get(key) ?? []
    list.push(node)
    byKey.set(key, list)
  }
  for (const saved of savedFields) {
    const target = byKey.get(saved.key)?.[saved.ordinal]
    if (!target) continue
    // Focus before restoring `.value` so the browser's focus-entry baseline stays at the committed initial value.
    if (saved.focused && typeof target.focus === 'function') {
      target.focus({ preventScroll: true })
    }
    if (saved.dirty || (includeInvalid && (saved.bad || saved.ariaInvalid === 'true'))) {
      target.value = saved.value
      target._xaliDirty = true
      if (includeInvalid) {
        if (saved.bad) target.classList?.add('bad')
        if (saved.ariaInvalid !== null) target.setAttribute?.('aria-invalid', saved.ariaInvalid)
      }
      target._syncPreview?.()
    }
    if (saved.focused) {
      target._syncRestoredValue?.(saved.expanded)
    }
    if (saved.focused && saved.start !== null && typeof target.setSelectionRange === 'function') {
      try { target.setSelectionRange(saved.start, saved.end) } catch { /* ignore */ }
    }
  }
}
