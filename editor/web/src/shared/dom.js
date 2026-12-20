// A small helper for building elements, so the views read as the structure they produce.

import { safeText } from './util.js'

let nextFieldId = 1

/**
 * Creates an element. [attrs] sets properties and attributes (`class`, `title`, `onclick`/`onClick`, `value`...);
 * strings, numbers and nodes in [children] are appended, and false, null and undefined are skipped.
 * @returns {HTMLElement}
 */
export function h(tag, attrs, ...children) {
  const element = document.createElement(tag)
  const upperTag = element.tagName?.toUpperCase()
  const isTextControl = upperTag === 'INPUT' || upperTag === 'TEXTAREA'
  for (const [name, value] of Object.entries(attrs ?? {})) {
    if (value === false || value === null || value === undefined) continue
    if (name === 'class' || name === 'className') element.className = safeText(value)
    else if (name.startsWith('on') && typeof value === 'function') element.addEventListener(name.slice(2).toLowerCase(), value)
    else if (name === 'style' && typeof value === 'object') Object.assign(element.style, value)
    else if (name === 'value' && isTextControl) {
      const text = safeText(value)
      element.value = text
      if (attrs?.type !== 'checkbox' && attrs?.type !== 'radio') {
        element.defaultValue = text
        if (attrs?.['data-initial-value'] === undefined && typeof element.setAttribute === 'function') {
          element.setAttribute('data-initial-value', text)
        }
      }
    } else if (name in element && name !== 'list' && name !== 'style') element[name] = value
    else element.setAttribute(name, value === true ? '' : safeText(value))
  }
  append(element, children)
  return element
}

/**
 * Associates a `<label>` with [control] by assigning a stable `id` (if missing) and matching `htmlFor`.
 * Accepts a combobox wrapper (`control.input`) or any form control element.
 */
export function linkLabel(label, control) {
  const target = control?.input ?? control
  if (!label || !target) return label
  const tag = target.tagName?.toUpperCase()
  if (tag !== 'INPUT' && tag !== 'SELECT' && tag !== 'TEXTAREA') return label
  if (!target.id) target.id = `xali-field-${nextFieldId++}`
  label.htmlFor = target.id
  if (typeof label.setAttribute === 'function') label.setAttribute('for', target.id)
  return label
}

function append(element, children) {
  for (const child of children.flat(Infinity)) {
    if (child === false || child === null || child === undefined) continue
    element.append(child instanceof Node ? child : document.createTextNode(safeText(child)))
  }
}

/** Replaces the content of [element] with [children]. */
export function fill(element, ...children) {
  element.replaceChildren()
  append(element, children)
  return element
}

/** Text with `backticks` shown as code, for the comments of the schema. */
export function doc(text) {
  const span = document.createElement('span')
  safeText(text).split(/(`[^`]+`)/).forEach((part) => {
    if (part.startsWith('`') && part.length > 2) span.append(h('code', null, part.slice(1, -1)))
    else span.append(part)
  })
  return span
}
