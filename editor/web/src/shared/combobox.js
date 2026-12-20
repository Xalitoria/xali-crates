// Accessible tab-completion combobox shared by the XaliMenu and XaliCrates web editors.
// Supports typing to filter, ArrowUp/ArrowDown navigation, Tab/Enter completion, click-to-pick,
// chevron toggle showing all choices, custom free-form values, and dynamic live option providers.

import { t } from './i18n.js'
import { safeText } from './util.js'

let nextListId = 1

/**
 * Normalizes a string, `[value, label]` tuple, or `{ value, label?, meta?, badge?, swatch? }` object
 * into a uniform option descriptor.
 */
export function normalizeOption(entry) {
  if (entry === null || entry === undefined) return null
  if (typeof entry === 'string') {
    return { value: entry, label: '', meta: '', badge: '', swatch: '' }
  }
  if (Array.isArray(entry)) {
    const value = safeText(entry[0])
    const rawLabel = entry[1] !== undefined && entry[1] !== null ? safeText(entry[1]) : ''
    const label = rawLabel && rawLabel !== value ? rawLabel : ''
    return { value, label, meta: '', badge: '', swatch: '' }
  }
  if (typeof entry === 'object' && entry.value !== undefined && entry.value !== null) {
    const value = safeText(entry.value)
    const rawLabel = entry.label !== undefined && entry.label !== null ? safeText(entry.label) : ''
    return {
      value,
      label: rawLabel && rawLabel !== value ? rawLabel : '',
      meta: entry.meta ? safeText(entry.meta) : '',
      badge: entry.badge ? safeText(entry.badge) : '',
      swatch: entry.swatch ? safeText(entry.swatch) : '',
    }
  }
  return null
}

function segmentMatch(text, query) {
  if (!text) return false
  const parts = text.split(/[_.:/\-\s]+/)
  for (let i = 1; i < parts.length; i++) {
    if (parts[i].startsWith(query)) return true
  }
  return false
}

/**
 * Deduplicates and ranks [options] against [query] (case-insensitive):
 *   0: exact match on value or label
 *   1: value starts with query
 *   2: label starts with query
 *   3: any word/segment boundary starts with query
 *   4: substring match in value, label, meta, or badge
 *
 * Returns `{ items, total, truncated }`.
 */
export function filterOptions(options, query = '', { max = 60 } = {}) {
  const seen = new Set()
  const normalized = []
  for (const raw of options ?? []) {
    const item = normalizeOption(raw)
    if (!item || !item.value || seen.has(item.value)) continue
    seen.add(item.value)
    normalized.push(item)
  }

  const q = safeText(query).trim().toLowerCase()
  if (!q) {
    return {
      items: normalized.slice(0, max),
      total: normalized.length,
      truncated: normalized.length > max,
    }
  }

  const ranked = []
  for (let i = 0; i < normalized.length; i++) {
    const item = normalized[i]
    const v = item.value.toLowerCase()
    const l = item.label.toLowerCase()
    const m = item.meta.toLowerCase()
    const b = item.badge.toLowerCase()
    let rank = -1
    if (v === q || (l && l === q)) rank = 0
    else if (v.startsWith(q)) rank = 1
    else if (l && l.startsWith(q)) rank = 2
    else if (segmentMatch(v, q) || segmentMatch(l, q)) rank = 3
    else if (v.includes(q) || l.includes(q) || m.includes(q) || b.includes(q)) rank = 4
    if (rank >= 0) ranked.push({ item, rank, index: i })
  }

  ranked.sort((a, b) => a.rank - b.rank || a.index - b.index)
  const items = ranked.slice(0, max).map((r) => r.item)
  return {
    items,
    total: ranked.length,
    truncated: ranked.length > max,
  }
}

/**
 * Creates an accessible, keyboard-navigable tab-completion combobox element.
 *
 * The returned root `<div class="combo-box">` exposes `.input` (the `<input type="text">`)
 * so callers can inspect `.value` or attach live previews.
 *
 * @param {object} config
 * @param {string} [config.value]
 * @param {string} [config.placeholder]
 * @param {boolean} [config.disabled]
 * @param {boolean} [config.compact]
 * @param {boolean} [config.spellcheck]
 * @param {Array|(() => Array)} config.options static array or live provider called on open/filter
 * @param {number} [config.maxShown]
 * @param {string} [config.emptyText]
 * @param {(value: string) => void} [config.onInput] called on keystroke
 * @param {(value: string) => boolean|void} [config.onCommit] called when an option is selected or on Enter/blur change; return false to reject latching the value
 * @param {string} [config.inputClass]
 * @param {string} [config.boxClass]
 * @param {string} [config.ariaLabel]
 */
export function createCombobox({
  value = '',
  placeholder = '',
  disabled = false,
  compact = false,
  spellcheck = false,
  options = [],
  maxShown = 60,
  emptyText = null,
  onInput = null,
  onCommit = null,
  inputClass = '',
  boxClass = '',
  ariaLabel = '',
} = {}) {
  const listId = `combo-list-${nextListId++}`
  const box = document.createElement('div')
  box.className = ['combo-box', compact ? 'compact' : '', boxClass].filter(Boolean).join(' ')

  const input = document.createElement('input')
  input.type = 'text'
  input.className = ['combo-input', inputClass].filter(Boolean).join(' ')
  const initialText = safeText(value)
  input.value = initialText
  input.defaultValue = initialText
  input.setAttribute('data-initial-value', initialText)
  if (placeholder) input.placeholder = placeholder
  input.disabled = Boolean(disabled)
  input.autocomplete = 'off'
  input.spellcheck = Boolean(spellcheck)
  input.setAttribute('role', 'combobox')
  input.setAttribute('aria-autocomplete', 'list')
  input.setAttribute('aria-expanded', 'false')
  input.setAttribute('aria-controls', listId)
  if (ariaLabel) input.setAttribute('aria-label', ariaLabel)

  const toggle = document.createElement('button')
  toggle.type = 'button'
  toggle.className = 'combo-toggle'
  toggle.tabIndex = -1
  toggle.disabled = Boolean(disabled)
  toggle.setAttribute('aria-label', t('combo.showSuggestions'))
  toggle.title = t('combo.showSuggestionsTitle')
  toggle.textContent = '▾'

  const list = document.createElement('div')
  list.className = 'combo-list'
  list.id = listId
  list.setAttribute('role', 'listbox')
  list.hidden = true

  box.append(input, toggle, list)
  box.input = input

  let shown = []
  let active = 0
  let isOpen = false
  let showAll = false
  let navigated = false
  let typedSinceOpen = false
  let lastCommitted = input.value

  const resolveOptions = () => {
    const raw = typeof options === 'function' ? options() : options
    return Array.isArray(raw) ? raw : []
  }

  function updateAriaActive() {
    const rows = list.querySelectorAll('.combo-row')
    rows.forEach((row, idx) => {
      const isAct = idx === active
      row.classList.toggle('active', isAct)
      row.setAttribute('aria-selected', isAct ? 'true' : 'false')
    })
    const activeRow = rows[active]
    if (activeRow) {
      input.setAttribute('aria-activedescendant', activeRow.id)
      activeRow.scrollIntoView?.({ block: 'nearest' })
    } else {
      input.removeAttribute('aria-activedescendant')
    }
  }

  function renderList() {
    const rawList = resolveOptions()
    const query = showAll ? '' : input.value
    const { items, total, truncated } = filterOptions(rawList, query, { max: maxShown })
    shown = items

    if (showAll && input.value.trim()) {
      const needle = input.value.trim().toLowerCase()
      const exactIdx = shown.findIndex((o) => o.value.toLowerCase() === needle)
      if (exactIdx >= 0) {
        active = exactIdx
      } else {
        const exactItem = rawList.map(normalizeOption).find((o) => o && o.value.toLowerCase() === needle)
        if (exactItem) {
          shown = [exactItem, ...shown.slice(0, Math.max(0, maxShown - 1))]
          active = 0
        } else {
          active = -1
        }
      }
    } else {
      active = Math.min(Math.max(0, active), Math.max(0, shown.length - 1))
    }

    const frag = document.createDocumentFragment()
    if (shown.length === 0) {
      const note = document.createElement('div')
      note.className = 'combo-note'
      note.textContent = emptyText ?? t('combo.empty')
      frag.append(note)
    } else {
      shown.forEach((opt, idx) => {
        const row = document.createElement('div')
        row.className = `combo-row${idx === active ? ' active' : ''}`
        row.id = `${listId}-opt-${idx}`
        row.setAttribute('role', 'option')
        row.setAttribute('aria-selected', idx === active ? 'true' : 'false')

        if (opt.swatch) {
          const sw = document.createElement('span')
          sw.className = 'combo-swatch'
          sw.style.background = opt.swatch
          row.append(sw)
        }

        const val = document.createElement('span')
        val.className = 'combo-value'
        val.textContent = opt.value
        row.append(val)

        if (opt.label) {
          const lbl = document.createElement('span')
          lbl.className = 'combo-label'
          lbl.textContent = opt.label
          row.append(lbl)
        }

        if (opt.meta) {
          const meta = document.createElement('span')
          meta.className = 'combo-meta'
          meta.textContent = opt.meta
          row.append(meta)
        }

        if (opt.badge) {
          const badge = document.createElement('span')
          badge.className = 'combo-badge'
          badge.textContent = opt.badge
          row.append(badge)
        }

        row.addEventListener('mousedown', (e) => {
          e.preventDefault()
          choose(opt.value)
        })
        row.addEventListener('mousemove', () => {
          if (active !== idx) {
            active = idx
            updateAriaActive()
          }
        })
        frag.append(row)
      })
      if (truncated) {
        const note = document.createElement('div')
        note.className = 'combo-note'
        note.textContent = `Showing ${shown.length} of ${total} — keep typing to narrow`
        frag.append(note)
      }
    }

    list.replaceChildren(frag)
    updateAriaActive()
  }

  function open({ forceAll = false } = {}) {
    if (input.disabled) return
    const allOpts = resolveOptions()
    const current = input.value.trim().toLowerCase()
    const isExactExisting = current !== '' && allOpts.some((raw) => {
      const n = normalizeOption(raw)
      return n && n.value.toLowerCase() === current
    })
    showAll = forceAll || current === '' || isExactExisting
    isOpen = true
    navigated = false
    typedSinceOpen = false
    list.hidden = false
    box.classList.add('open')
    input.setAttribute('aria-expanded', 'true')
    renderList()
  }

  function close() {
    if (!isOpen) return
    isOpen = false
    list.hidden = true
    box.classList.remove('open')
    input.setAttribute('aria-expanded', 'false')
    input.removeAttribute('aria-activedescendant')
  }

  function commitValue(nextVal) {
    if (onCommit?.(nextVal) !== false) lastCommitted = input.value
  }

  /** Re-syncs dropdown open state and filtered rows after a redraw calls `focus()` then restores `input.value`. */
  input._syncRestoredValue = (wantOpen = false) => {
    if (!wantOpen) {
      close()
      return
    }
    if (input.disabled) return
    if (input.value !== lastCommitted) {
      showAll = false
      isOpen = true
      navigated = false
      typedSinceOpen = true
      active = 0
      list.hidden = false
      box.classList.add('open')
      input.setAttribute('aria-expanded', 'true')
      renderList()
    } else {
      active = 0
      open()
    }
  }

  function choose(val) {
    input.value = val
    close()
    onInput?.(val)
    commitValue(val)
  }

  input.addEventListener('focus', () => {
    open()
  })

  input.addEventListener('input', () => {
    showAll = false
    typedSinceOpen = true
    navigated = false
    active = 0
    // Only auto-open the suggestion list when the user is actively focused in this input
    // (prevents synthetic `input` events from `hexPicker` dragging opening the dropdown).
    if (!isOpen && document.activeElement === input) {
      isOpen = true
      list.hidden = false
      box.classList.add('open')
      input.setAttribute('aria-expanded', 'true')
    }
    if (isOpen) renderList()
    onInput?.(input.value)
  })

  input.addEventListener('change', () => {
    if (input.value !== lastCommitted) {
      commitValue(input.value)
    }
  })

  input.addEventListener('blur', () => {
    close()
    if (input.value !== lastCommitted) {
      commitValue(input.value)
    }
  })

  input.addEventListener('keydown', (e) => {
    if (e.key === 'ArrowDown') {
      e.preventDefault()
      if (!isOpen) {
        open()
      } else if (shown.length > 0) {
        active = (active + 1) % shown.length
        navigated = true
        updateAriaActive()
      }
    } else if (e.key === 'ArrowUp') {
      e.preventDefault()
      if (!isOpen) {
        open()
      } else if (shown.length > 0) {
        active = active < 0 ? shown.length - 1 : (active - 1 + shown.length) % shown.length
        navigated = true
        updateAriaActive()
      }
    } else if (e.key === 'Tab') {
      const candidate = shown[active]
      // Only complete on Tab when the user explicitly arrowed to a suggestion, so Tab never traps focus.
      if (isOpen && candidate && navigated) {
        e.preventDefault()
        choose(candidate.value)
      } else {
        close()
      }
    } else if (e.key === 'Enter') {
      if (isOpen && shown[active]) {
        e.preventDefault()
        choose(shown[active].value)
      } else if (input.value !== lastCommitted) {
        commitValue(input.value)
      }
    } else if (e.key === 'Escape') {
      if (isOpen) {
        e.preventDefault()
        close()
      }
    }
  })

  toggle.addEventListener('mousedown', (e) => {
    e.preventDefault()
    if (input.disabled) return
    if (isOpen) {
      close()
    } else {
      input.focus()
      open({ forceAll: true })
    }
  })

  return box
}
