// Accessible shared modal primitives replacing blocking browser prompt()/confirm()/alert()
// across Xali web editors. Enforces focus trapping, focus restoration, `aria-labelledby`,
// `#app` inertness, single-active-modal cleanup (no leaked listeners), and `defaultPrevented`-aware Escape.

import { h } from './dom.js'

const FOCUSABLE_SELECTOR = [
  'a[href]',
  'button:not([disabled])',
  'input:not([disabled]):not([type="hidden"])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  '[tabindex]:not([tabindex="-1"])',
].join(', ')

let nextModalId = 1
/** @type {(() => void) | null} */
let activeClose = null

/** Returns true while any shared modal dialog is currently mounted. */
export function isModalOpen() {
  return activeClose !== null
}

/** Returns keyboard-focusable descendants currently visible inside [container]. */
export function focusablesIn(container) {
  if (!container || typeof container.querySelectorAll !== 'function') return []
  return [...container.querySelectorAll(FOCUSABLE_SELECTOR)].filter((el) => !el.hidden)
}

/** Cycles `Tab` / `Shift+Tab` focus within [container] when the event is a Tab keydown. */
export function trapTabKey(event, container, doc = globalThis.document) {
  if (event.key !== 'Tab') return
  const list = focusablesIn(container)
  if (list.length === 0) {
    event.preventDefault()
    return
  }
  const first = list[0]
  const last = list[list.length - 1]
  const current = doc?.activeElement
  if (event.shiftKey) {
    if (current === first || !container.contains?.(current)) {
      event.preventDefault()
      last.focus()
    }
  } else if (current === last || !container.contains?.(current)) {
    event.preventDefault()
    first.focus()
  }
}

/**
 * Mounts an accessible modal backdrop and card, replacing any currently open modal by calling its `close()`.
 * Returns `{ backdrop, close, titleId }`.
 */
export function openModal(card, {
  backdropClass = 'modal-backdrop',
  onEscape = null,
  closeOnBackdrop = true,
  onClose = null,
  doc = globalThis.document,
  initialFocus = null,
} = {}) {
  // Always invoke the previous modal's close() rather than removing its DOM node directly, preventing listener leaks.
  if (activeClose) {
    const prev = activeClose
    activeClose = null
    prev()
  }

  const returnFocusTo = doc?.activeElement ?? null
  const appRoot = doc?.getElementById?.('app') ?? null
  const prevInert = appRoot ? Boolean(appRoot.inert) : false
  if (appRoot) appRoot.inert = true

  const titleId = `xali-modal-title-${nextModalId++}`
  if (!card.getAttribute?.('role')) card.setAttribute?.('role', 'dialog')
  card.setAttribute?.('aria-modal', 'true')

  const backdrop = h('div', { class: backdropClass, role: 'presentation' }, card)

  let closed = false
  const close = () => {
    if (closed) return
    closed = true
    if (activeClose === close) activeClose = null
    doc.removeEventListener('keydown', onKey, false)
    backdrop.remove()
    if (appRoot) appRoot.inert = prevInert
    onClose?.()
    if (returnFocusTo && returnFocusTo.isConnected !== false && typeof returnFocusTo.focus === 'function') {
      try { returnFocusTo.focus({ preventScroll: true }) } catch { /* ignore */ }
    }
  }

  const onKey = (event) => {
    if (event.key === 'Tab') {
      trapTabKey(event, card, doc)
      return
    }
    if (event.key === 'Escape') {
      // Respect nested controls (such as an open combobox) that already handled Escape.
      if (event.defaultPrevented) return
      event.preventDefault()
      if (onEscape) onEscape(close)
      else close()
      return
    }
    if (event.ctrlKey || event.metaKey) {
      // Prevent modifier shortcuts (e.g. Ctrl+S, Ctrl+Z) from bubbling to window-level app handlers behind the dialog.
      event.stopPropagation?.()
    }
  }

  backdrop.addEventListener('click', (event) => {
    if (closeOnBackdrop && event.target === backdrop) {
      if (onEscape) onEscape(close)
      else close()
    }
  })

  activeClose = close
  doc.addEventListener('keydown', onKey, false)
  doc.body.append(backdrop)

  const focusTarget = typeof initialFocus === 'function' ? initialFocus(card) : initialFocus
  queueMicrotask(() => {
    if (closed) return
    const target = focusTarget ?? focusablesIn(card)[0]
    if (target && typeof target.focus === 'function') {
      target.focus()
      if (target.tagName === 'INPUT' && typeof target.select === 'function') target.select()
    }
  })

  return { backdrop, close, titleId }
}

/**
 * Prompts the user for a single text value with optional inline validation.
 * Resolves to the trimmed string (or raw string when `trim: false`), or `null` if cancelled.
 */
export function promptModal({
  title,
  message = '',
  initialValue = '',
  placeholder = '',
  confirmText = 'Confirm',
  cancelText = 'Cancel',
  readOnly = false,
  trim = true,
  validate = null,
}) {
  return new Promise((resolve) => {
    let settled = false
    const finish = (value, close) => {
      if (settled) return
      settled = true
      close()
      resolve(value)
    }

    const input = h('input', {
      type: 'text',
      class: 'modal-input',
      value: initialValue,
      placeholder,
      readOnly,
      'aria-label': title,
    })
    const errEl = h('div', { class: 'modal-error', role: 'alert', hidden: true })
    const heading = h('h3', null, title)

    let closeFn = () => {}
    const submit = () => {
      const value = trim ? input.value.trim() : input.value
      if (validate) {
        const problem = validate(value)
        if (problem) {
          errEl.textContent = problem
          errEl.hidden = false
          input.focus()
          return
        }
      }
      finish(value, closeFn)
    }

    input.addEventListener('keydown', (event) => {
      if (event.key === 'Enter') {
        event.preventDefault()
        submit()
      }
    })
    input.addEventListener('input', () => { errEl.hidden = true })

    const card = h('div', { class: 'modal-card' },
      heading,
      message && h('p', { class: 'muted' }, message),
      input,
      errEl,
      h('div', { class: 'modal-actions' },
        h('button', { type: 'button', class: 'small', onclick: () => finish(null, closeFn) }, cancelText),
        h('button', { type: 'button', class: 'small primary', onclick: submit }, confirmText),
      ),
    )

    const { close, titleId } = openModal(card, {
      onEscape: (c) => finish(null, c),
      onClose: () => { if (!settled) { settled = true; resolve(null) } },
      initialFocus: input,
    })
    closeFn = close
    heading.id = titleId
    card.setAttribute('aria-labelledby', titleId)
  })
}

/**
 * Displays a multi-action dialog and resolves to the chosen option's `value`,
 * or [cancelValue] when dismissed via Escape, backdrop click, or replacement.
 */
export function choiceModal({ title, message, choices, cancelValue = null }) {
  return new Promise((resolve) => {
    let settled = false
    const finish = (value, close) => {
      if (settled) return
      settled = true
      close()
      resolve(value)
    }

    let closeFn = () => {}
    const heading = h('h3', null, title)
    let initialFocus = null
    const buttons = choices.map((choice) => {
      const cls = choice.variant === 'primary'
        ? 'small primary'
        : choice.variant === 'danger'
          ? 'small danger-solid'
          : 'small'
      const btn = h('button', {
        type: 'button',
        class: cls,
        onclick: () => finish(choice.value, closeFn),
      }, choice.label)
      if (choice.autofocus && !initialFocus) initialFocus = btn
      return btn
    })
    if (!initialFocus) initialFocus = buttons[buttons.length - 1] ?? null

    const card = h('div', { class: 'modal-card' },
      heading,
      h('p', { class: 'muted' }, message),
      h('div', { class: 'modal-actions' }, ...buttons),
    )

    const { close, titleId } = openModal(card, {
      onEscape: (c) => finish(cancelValue, c),
      onClose: () => { if (!settled) { settled = true; resolve(cancelValue) } },
      initialFocus,
    })
    closeFn = close
    heading.id = titleId
    card.setAttribute('aria-labelledby', titleId)
  })
}

/** Displays a confirmation dialog and resolves to `true` (confirmed) or `false` (cancelled). */
export function confirmModal({
  title,
  message,
  confirmText = 'Confirm',
  cancelText = 'Cancel',
  danger = false,
}) {
  return choiceModal({
    title,
    message,
    choices: [
      { label: cancelText, value: false, autofocus: danger },
      { label: confirmText, value: true, variant: danger ? 'danger' : 'primary', autofocus: !danger },
    ],
    cancelValue: false,
  })
}
