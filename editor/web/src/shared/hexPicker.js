// Non-intrusive floating hex color picker for editable text fields (`#RRGGBB` and `#RGB`).
// Appears near a hex code when the user hovers over it or places/selects the text cursor on it,
// selects the matched hex token on interaction, and live-updates the field value.

import { t } from './i18n.js'

// Matches:
// 1. Minecraft legacy hex (`&#RRGGBB` / `§#RRGGBB`), even when immediately followed by text starting with A–F (`&#58e4f0Diamond`)
// 2. Standalone 6-digit `#RRGGBB` not followed by another hex digit (excludes 8-digit `#RRGGBBAA`)
// 3. Standalone 3-digit `#RGB` not followed by a word character (excludes `#bad_key`, `#header`, `#12345`)
const HEX_RE = /(?<=[&§])#[0-9a-fA-F]{6}|#[0-9a-fA-F]{6}(?![0-9a-fA-F])|#[0-9a-fA-F]{3}(?![0-9a-zA-Z_])/g
const WORD_CHAR_RE = /[0-9a-zA-Z_]/
const EDITABLE_INPUT_TYPES = new Set(['', 'text', 'search', 'url'])

const MIRROR_PROPS = [
  'direction',
  'boxSizing',
  'fontFamily',
  'fontSize',
  'fontStyle',
  'fontVariant',
  'fontWeight',
  'letterSpacing',
  'lineHeight',
  'paddingTop',
  'paddingRight',
  'paddingBottom',
  'paddingLeft',
  'borderTopWidth',
  'borderRightWidth',
  'borderBottomWidth',
  'borderLeftWidth',
  'borderStyle',
  'tabSize',
  'textIndent',
  'textTransform',
  'wordSpacing',
]

/** Expands `#RGB` to lowercase `#rrggbb`, or lowercases `#RRGGBB`. Returns `null` if invalid. */
export function normalizeHex(raw) {
  if (typeof raw !== 'string') return null
  const m = /^#([0-9a-fA-F]{3}|[0-9a-fA-F]{6})$/.exec(raw.trim())
  if (!m) return null
  const digits = m[1].toLowerCase()
  if (digits.length === 3) {
    return `#${digits[0]}${digits[0]}${digits[1]}${digits[1]}${digits[2]}${digits[2]}`
  }
  return `#${digits}`
}

/**
 * Formats a chosen `#rrggbb` color to match the original token's letter case (and keeps 3-digit
 * shorthand when the original was `#RGB` and the chosen color is lossless in 3 digits).
 */
export function formatHexReplacement(nextHex6, originalRaw = '#000000') {
  const norm = normalizeHex(nextHex6)
  if (!norm) return originalRaw
  const hex = norm.slice(1)
  const origDigits = String(originalRaw || '').replace(/^#/, '')
  const letters = origDigits.replace(/[^a-fA-F]/g, '')
  const preferUpper = letters.length > 0 && letters === letters.toUpperCase()
  let out = hex
  if (origDigits.length === 3 && hex[0] === hex[1] && hex[2] === hex[3] && hex[4] === hex[5]) {
    out = `${hex[0]}${hex[2]}${hex[4]}`
  }
  return `#${preferUpper ? out.toUpperCase() : out.toLowerCase()}`
}

/**
 * Returns the column index where a YAML/HOCON line comment (`#` or `//`) begins on [line],
 * or `-1` if the line has no unquoted comment.
 */
function commentStartInLine(line, allowSlash = false) {
  let quote = ''
  for (let i = 0; i < line.length; i++) {
    const ch = line[i]
    if (quote) {
      if (ch === '\\' && quote === '"') i++
      else if (ch === quote) quote = ''
      continue
    }
    if (ch === '"' || ch === "'") { quote = ch; continue }
    if (ch === '#' && (i === 0 || /\s/.test(line[i - 1]))) return i
    if (allowSlash && ch === '/' && line[i + 1] === '/' && (i === 0 || line[i - 1] !== ':')) return i
  }
  return -1
}

/** Finds all valid standalone `#RRGGBB` and `#RGB` tokens in `text`. */
export function findAllHex(text, { skipComments = false, allowSlashComments = false } = {}) {
  if (typeof text !== 'string' || !text.includes('#')) return []
  const matches = []
  let lineStart = 0
  let lineEnd = -1
  let lineCommentAt = -1

  HEX_RE.lastIndex = 0
  let m
  while ((m = HEX_RE.exec(text)) !== null) {
    const start = m.index
    if (start > 0 && WORD_CHAR_RE.test(text[start - 1])) continue
    const raw = m[0]
    if (skipComments) {
      if (start > lineEnd) {
        const prevNl = text.lastIndexOf('\n', start - 1)
        lineStart = prevNl + 1
        const nextNl = text.indexOf('\n', start)
        lineEnd = nextNl < 0 ? text.length : nextNl
        const col = commentStartInLine(text.slice(lineStart, lineEnd), allowSlashComments)
        lineCommentAt = col < 0 ? -1 : lineStart + col
      }
      if (lineCommentAt >= 0 && start >= lineCommentAt) continue
    }
    matches.push({
      raw,
      hex6: normalizeHex(raw),
      start,
      end: start + raw.length,
    })
  }
  return matches
}

/**
 * Finds the `#RRGGBB` or `#RGB` token at a caret position or text selection.
 * Scans only the single line containing the caret/selection so `selectionchange` stays O(line length).
 */
export function findHexAtSelection(text, selectionStart, selectionEnd = selectionStart, options = undefined) {
  if (typeof text !== 'string' || !text.includes('#')) return null
  if (!Number.isInteger(selectionStart) || !Number.isInteger(selectionEnd)) return null
  const lo = Math.min(selectionStart, selectionEnd)
  const hi = Math.max(selectionStart, selectionEnd)

  let s = lo
  let e = hi
  if (lo !== hi) {
    while (s < e && /\s/.test(text[s])) s++
    while (e > s && /\s/.test(text[e - 1])) e--
    if (s === e) return null
  }
  // A single hex token cannot span multiple lines.
  const lineStart = text.lastIndexOf('\n', s - 1) + 1
  const nextNl = text.indexOf('\n', s)
  const lineEnd = nextNl < 0 ? text.length : nextNl
  if (e > lineEnd) return null

  const line = text.slice(lineStart, lineEnd)
  const all = findAllHex(line, options)
  if (all.length === 0) return null

  const relS = s - lineStart
  const relE = e - lineStart
  for (const m of all) {
    if (m.start <= relS && relE <= m.end) {
      return { raw: m.raw, hex6: m.hex6, start: lineStart + m.start, end: lineStart + m.end }
    }
  }
  return null
}

/** Returns true if `el` is an editable text input or textarea where hex editing makes sense. */
export function isEditableTextField(el) {
  if (!el || el.disabled || el.readOnly) return false
  const tag = el.tagName?.toUpperCase()
  if (tag === 'TEXTAREA') return true
  if (tag === 'INPUT') {
    const type = String(el.type || 'text').toLowerCase()
    return EDITABLE_INPUT_TYPES.has(type)
  }
  return false
}

/**
 * Replaces `match` inside `field` with the formatted color, selects the updated hex token,
 * and dispatches `input` (and optionally `change`) so listeners and Prism re-highlighting update.
 */
export function applyHexChange(field, match, nextHex6, { dispatchChange = false } = {}) {
  if (!field || !match) return null
  const formatted = formatHexReplacement(nextHex6, match.raw)
  const value = String(field.value ?? '')
  if (match.start < 0 || match.end > value.length) return null

  if (typeof field.setRangeText === 'function') {
    field.setRangeText(formatted, match.start, match.end, 'select')
  } else {
    field.value = value.slice(0, match.start) + formatted + value.slice(match.end)
    if (typeof field.setSelectionRange === 'function') {
      field.setSelectionRange(match.start, match.start + formatted.length)
    }
  }

  const EventCtor = globalThis.Event
  if (typeof field.dispatchEvent === 'function' && EventCtor) {
    field.dispatchEvent(new EventCtor('input', { bubbles: true }))
    if (dispatchChange) field.dispatchEvent(new EventCtor('change', { bubbles: true }))
  }

  return {
    raw: formatted,
    hex6: normalizeHex(formatted),
    start: match.start,
    end: match.start + formatted.length,
  }
}

/**
 * Installs a single lightweight, non-intrusive floating hex color picker on `doc` (default `document`).
 * Triggers on hover over `#RRGGBB`/`#RGB` tokens and on caret/selection inside editable fields.
 * Returns `{ dispose }` to remove all listeners and DOM nodes.
 */
export function installHexColorPicker({ doc = globalThis.document, win = globalThis.window } = {}) {
  if (!doc || !doc.body || !win) return { dispose() {} }

  const pill = doc.createElement('div')
  pill.className = 'hex-picker'
  pill.setAttribute('role', 'group')
  pill.setAttribute('aria-label', t('hex.groupLabel'))
  pill.hidden = true

  const trigger = doc.createElement('label')
  trigger.className = 'hex-picker-trigger'
  trigger.title = t('hex.triggerTitle')

  const swatch = doc.createElement('span')
  swatch.className = 'hex-picker-swatch'
  swatch.setAttribute('aria-hidden', 'true')

  const label = doc.createElement('span')
  label.className = 'hex-picker-label'

  const colorInput = doc.createElement('input')
  colorInput.className = 'hex-picker-input'
  colorInput.type = 'color'
  colorInput.setAttribute('aria-label', t('hex.inputLabel'))

  trigger.append(swatch, label, colorInput)
  pill.append(trigger)
  doc.body.append(pill)

  // Shared offscreen mirror div for exact token bounding-box measurement inside <textarea>/<input>.
  let mirror = null
  function ensureMirror() {
    if (mirror && mirror.isConnected) return mirror
    mirror = doc.createElement('div')
    mirror.setAttribute('aria-hidden', 'true')
    mirror.style.position = 'fixed'
    mirror.style.top = '-9999px'
    mirror.style.left = '-9999px'
    mirror.style.visibility = 'hidden'
    mirror.style.pointerEvents = 'none'
    mirror.style.overflow = 'hidden'
    doc.body.append(mirror)
    return mirror
  }

  function scanOptionsFor(field) {
    const isRaw = field?.classList?.contains?.('code-editor-input')
    if (!isRaw) return undefined
    const isHocon = field.classList.contains('raw') && !field.classList.contains('raw-yaml')
    return { skipComments: true, allowSlashComments: isHocon }
  }

  // Cache measured token rects (including empty results) before scanning so 60 Hz mousemove
  // over comment-heavy raw files without hex colors performs zero regex scans or reflows.
  let rectCache = null
  function measureAllHexRects(field) {
    const value = field.value
    const scrollTop = field.scrollTop || 0
    const scrollLeft = field.scrollLeft || 0
    if (
      rectCache &&
      rectCache.field === field &&
      rectCache.value === value &&
      rectCache.scrollTop === scrollTop &&
      rectCache.scrollLeft === scrollLeft
    ) {
      return rectCache.entries
    }

    const matches = findAllHex(value, scanOptionsFor(field))
    if (matches.length === 0) {
      rectCache = { field, value, scrollTop, scrollLeft, entries: [] }
      return []
    }

    const fieldRect = field.getBoundingClientRect()
    const m = ensureMirror()
    const cs = win.getComputedStyle(field)
    for (const prop of MIRROR_PROPS) m.style[prop] = cs[prop]

    const isInput = field.tagName.toUpperCase() === 'INPUT'
    const noWrap = isInput || field.getAttribute('wrap') === 'off' || cs.whiteSpace === 'pre'
    m.style.whiteSpace = noWrap ? 'pre' : 'pre-wrap'
    m.style.overflowWrap = noWrap ? 'normal' : cs.overflowWrap
    m.style.wordBreak = noWrap ? 'normal' : cs.wordBreak
    m.style.width = noWrap ? 'auto' : `${field.clientWidth}px`

    const frag = doc.createDocumentFragment()
    let cursor = 0
    const spans = []
    for (let i = 0; i < matches.length; i++) {
      const hit = matches[i]
      if (hit.start > cursor) frag.append(doc.createTextNode(value.slice(cursor, hit.start)))
      const span = doc.createElement('span')
      span.textContent = hit.raw
      frag.append(span)
      spans.push(span)
      cursor = hit.end
    }
    if (cursor < value.length) frag.append(doc.createTextNode(value.slice(cursor)))
    if (value.endsWith('\n')) frag.append(doc.createTextNode(' '))
    m.replaceChildren(frag)

    const mRect = m.getBoundingClientRect()
    const entries = []
    for (let i = 0; i < matches.length; i++) {
      const r = spans[i].getBoundingClientRect()
      const left = fieldRect.left + (r.left - mRect.left) - scrollLeft
      const top = fieldRect.top + (r.top - mRect.top) - scrollTop
      const right = left + r.width
      const bottom = top + r.height
      if (right < fieldRect.left || left > fieldRect.right || bottom < fieldRect.top || top > fieldRect.bottom) {
        continue
      }
      entries.push({
        match: matches[i],
        rect: { left, top, right, bottom, width: r.width, height: r.height },
      })
    }

    rectCache = { field, value, scrollTop, scrollLeft, entries }
    return entries
  }

  let activeField = null
  let activeMatch = null
  let activeSource = null // 'selection' | 'hover'
  let pointerInPill = false
  let pickerInteracting = false
  let applying = false
  let hideTimer = 0
  let hoverRaf = 0
  let pendingHover = null

  function clearHideTimer() {
    if (hideTimer) {
      win.clearTimeout(hideTimer)
      hideTimer = 0
    }
  }

  function hide() {
    clearHideTimer()
    activeField = null
    activeMatch = null
    activeSource = null
    pickerInteracting = false
    pill.hidden = true
  }

  function scheduleHide(delay = 220) {
    clearHideTimer()
    hideTimer = win.setTimeout(() => {
      hideTimer = 0
      if (!pointerInPill && !pickerInteracting) hide()
    }, delay)
  }

  function positionNear(rect) {
    const gap = 6
    const margin = 8
    pill.hidden = false
    const pillRect = pill.getBoundingClientRect()
    const vw = win.innerWidth || 1024
    const vh = win.innerHeight || 768

    let top = rect.top - pillRect.height - gap
    if (top < margin) top = rect.bottom + gap
    if (top + pillRect.height > vh - margin) top = Math.max(margin, vh - pillRect.height - margin)

    let left = rect.left + (rect.width - pillRect.width) / 2
    if (left < margin) left = margin
    if (left + pillRect.width > vw - margin) left = Math.max(margin, vw - pillRect.width - margin)

    pill.style.left = `${Math.round(left)}px`
    pill.style.top = `${Math.round(top)}px`
  }

  function show(field, match, rect, source) {
    clearHideTimer()
    activeField = field
    activeMatch = match
    activeSource = source
    swatch.style.background = match.hex6
    label.textContent = match.raw
    if (colorInput.value.toLowerCase() !== match.hex6) colorInput.value = match.hex6
    positionNear(rect)
  }

  function syncFromSelection(field) {
    if (!isEditableTextField(field)) {
      if (activeSource === 'selection') hide()
      return
    }
    const match = findHexAtSelection(field.value, field.selectionStart, field.selectionEnd, scanOptionsFor(field))
    if (!match) {
      if (activeSource === 'selection' && !pickerInteracting) hide()
      return
    }
    const entries = measureAllHexRects(field)
    const found = entries.find((e) => e.match.start === match.start && e.match.end === match.end)
    if (!found) {
      if (activeSource === 'selection' && !pickerInteracting) hide()
      return
    }
    show(field, match, found.rect, 'selection')
  }

  function processHover() {
    hoverRaf = 0
    if (!pendingHover || pickerInteracting) return
    const { target, x, y } = pendingHover
    pendingHover = null

    if (pointerInPill) return
    if (!isEditableTextField(target) || !target.value.includes('#')) {
      if (activeSource === 'hover') scheduleHide(220)
      return
    }

    const entries = measureAllHexRects(target)
    const pad = 2
    let hit = null
    for (const entry of entries) {
      const r = entry.rect
      if (x >= r.left - pad && x <= r.right + pad && y >= r.top - pad && y <= r.bottom + pad) {
        hit = entry
        break
      }
    }

    if (hit) {
      show(target, hit.match, hit.rect, 'hover')
    } else if (activeSource === 'hover') {
      scheduleHide(220)
    }
  }

  // Hovering over the pill keeps it alive while gliding from text to swatch.
  pill.addEventListener('pointerenter', () => {
    pointerInPill = true
    clearHideTimer()
  })
  pill.addEventListener('pointerleave', () => {
    pointerInPill = false
    if (!pickerInteracting && activeSource === 'hover') scheduleHide(180)
  })

  // Clicking the pill immediately selects the matched hex token in the field before opening the native picker.
  colorInput.addEventListener('pointerdown', () => {
    pickerInteracting = true
    clearHideTimer()
    if (activeField && activeField.isConnected && activeMatch && typeof activeField.setSelectionRange === 'function') {
      activeField.setSelectionRange(activeMatch.start, activeMatch.end)
    }
  })
  colorInput.addEventListener('focus', () => {
    pickerInteracting = true
    clearHideTimer()
  })
  colorInput.addEventListener('blur', () => {
    pickerInteracting = false
    if (!pointerInPill && activeSource === 'hover') scheduleHide(180)
  })

  function handleColorPick(commit) {
    if (!activeField || !activeField.isConnected || !activeMatch) {
      hide()
      return
    }
    applying = true
    let updated = null
    try {
      updated = applyHexChange(activeField, activeMatch, colorInput.value, { dispatchChange: commit })
    } finally {
      applying = false
    }
    if (!updated) {
      hide()
      return
    }
    activeMatch = updated
    rectCache = null
    swatch.style.background = updated.hex6
    label.textContent = updated.raw
    if (commit) {
      pickerInteracting = false
      if (activeField.isConnected) {
        try {
          activeField.focus({ preventScroll: true })
          activeField.setSelectionRange(updated.start, updated.end)
        } catch { /* ignore focus restrictions */ }
      }
      if (!activeField.isConnected) hide()
    }
  }

  colorInput.addEventListener('input', () => handleColorPick(false))
  colorInput.addEventListener('change', () => handleColorPick(true))

  const onMouseMove = (event) => {
    pendingHover = { target: event.target, x: event.clientX, y: event.clientY }
    if (!hoverRaf) hoverRaf = win.requestAnimationFrame(processHover)
  }

  const onSelectionEvent = (event) => {
    if (applying || pickerInteracting) return
    const target = event.target === doc ? doc.activeElement : event.target
    if (target === colorInput || pill.contains(target)) return
    syncFromSelection(target)
  }

  const onInput = (event) => {
    rectCache = null
    if (applying || event.target === colorInput) return
    if (isEditableTextField(event.target)) syncFromSelection(event.target)
  }

  const onPointerDownDoc = (event) => {
    if (pill.contains(event.target)) return
    if (activeField && event.target !== activeField) hide()
  }

  const onKeyDown = (event) => {
    if (pill.hidden) return
    if (event.key === 'Escape') {
      const returnTo = activeField
      const wasFocused = doc.activeElement === colorInput
      hide()
      if (wasFocused) {
        event.preventDefault()
        if (returnTo && returnTo.isConnected) {
          try { returnTo.focus({ preventScroll: true }) } catch { /* ignore */ }
        }
      }
    } else if (event.altKey && event.shiftKey && !event.ctrlKey && !event.metaKey && (event.code === 'KeyC' || event.key?.toLowerCase() === 'c')) {
      // Keyboard shortcut (Alt+Shift+C, avoiding DevTools Ctrl+Shift+C) to open the visible floating color picker.
      event.preventDefault()
      pickerInteracting = true
      if (activeField && activeField.isConnected && activeMatch && typeof activeField.setSelectionRange === 'function') {
        activeField.setSelectionRange(activeMatch.start, activeMatch.end)
      }
      colorInput.focus()
      if (typeof colorInput.showPicker === 'function') {
        try { colorInput.showPicker() } catch { /* user gesture / headless restriction */ }
      } else {
        colorInput.click?.()
      }
    }
  }

  const onScrollOrResize = () => {
    rectCache = null
    if (!pill.hidden && !pickerInteracting) hide()
  }

  doc.addEventListener('mousemove', onMouseMove, { passive: true })
  doc.addEventListener('mouseup', onSelectionEvent, true)
  doc.addEventListener('keyup', onSelectionEvent, true)
  doc.addEventListener('focusin', onSelectionEvent, true)
  doc.addEventListener('selectionchange', onSelectionEvent)
  doc.addEventListener('input', onInput, true)
  doc.addEventListener('pointerdown', onPointerDownDoc, true)
  doc.addEventListener('keydown', onKeyDown, true)
  doc.addEventListener('scroll', onScrollOrResize, true)
  win.addEventListener('resize', onScrollOrResize, { passive: true })

  return {
    element: pill,
    hide,
    dispose() {
      clearHideTimer()
      if (hoverRaf) win.cancelAnimationFrame(hoverRaf)
      doc.removeEventListener('mousemove', onMouseMove)
      doc.removeEventListener('mouseup', onSelectionEvent, true)
      doc.removeEventListener('keyup', onSelectionEvent, true)
      doc.removeEventListener('focusin', onSelectionEvent, true)
      doc.removeEventListener('selectionchange', onSelectionEvent)
      doc.removeEventListener('input', onInput, true)
      doc.removeEventListener('pointerdown', onPointerDownDoc, true)
      doc.removeEventListener('keydown', onKeyDown, true)
      doc.removeEventListener('scroll', onScrollOrResize, true)
      win.removeEventListener('resize', onScrollOrResize)
      pill.remove()
      if (mirror) mirror.remove()
    },
  }
}
