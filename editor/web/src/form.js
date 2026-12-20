// Schema-driven form renderer for any TypeDef in schema.json, with live Minecraft bitmap text previews
// (updating in-place on keystrokes without losing focus) and tab-completion comboboxes for dynamic values.

import { defaultForType, defaultObject, typeDef } from './schema.js'
import { renderEnv } from './renderer.js'
import { createCombobox, normalizeOption } from './shared/combobox.js'
import { doc, h as el, linkLabel } from './shared/dom.js'
import { renderMcTextCanvas } from './shared/textpreview.js'
import { isPlainObject, isSafeKey, parseSafeNumber, safeText } from './shared/util.js'
import { resolveSuggestions, setLiveRegistries } from './suggestions.js'

export { el }

/** Assigns a stable path-based identity and initial value to an editable form control for redraw preservation. */
function tagControl(control, fieldKey) {
  const target = control?.input ?? control
  if (!target || typeof target.setAttribute !== 'function') return
  const tag = target.tagName?.toUpperCase()
  if (tag !== 'INPUT' && tag !== 'TEXTAREA' && tag !== 'SELECT') return
  target.setAttribute('data-field-key', fieldKey)
  target.setAttribute('data-dirty-track', 'true')
  if (target.type !== 'checkbox') {
    const init = safeText(target.value ?? '')
    target.setAttribute('data-initial-value', init)
    if (tag === 'INPUT' || tag === 'TEXTAREA') target.defaultValue = init
  }
}

const MC_TEXT_KEYS = new Set(['name', 'display-name', 'inventory-title', 'entity-name', 'reward-line', 'value', 'lore', 'lines', 'prefixes'])

/** Updates cached live server registries used by combobox suggestions. */
export function syncRegistryDatalists(registries) {
  setLiveRegistries(registries)
}

function attachLivePreview(input, initialValue, color) {
  const box = el('div', { class: 'mc-preview', hidden: !initialValue })
  const update = (text) => {
    const val = safeText(text)
    box.hidden = !val
    if (val) renderMcTextCanvas(box, renderEnv.text, val, { scale: 2, color, shadow: true })
    else box.replaceChildren()
  }
  if (initialValue) update(initialValue)
  input.addEventListener('input', () => update(input.value))
  input._syncPreview = () => update(input.value)
  return box
}

/** Normalizes a numeric input back to its committed value so no-op edits never leave it marked dirty. */
function normalizeNumberInput(input, committed) {
  const text = committed === null || committed === undefined ? '' : String(committed)
  input.value = text
  input.defaultValue = text
  input.setAttribute?.('data-initial-value', text)
  input._xaliDirty = false
}

/**
 * Renders a schema-driven object form for `typeName`.
 * `onChange(nextObject)` is called whenever any field commits a change.
 */
export function renderObjectForm({ schema, typeName, value, onChange, readOnly = false, excludeKeys = [], onlyKeys = null, ctx = null, pathPrefix = typeName }) {
  const def = typeDef(schema, typeName)
  const container = el('div', { class: 'form-object' })
  if (!def) return container
  const obj = isPlainObject(value) ? value : {}
  const skip = new Set(excludeKeys)
  const allow = onlyKeys ? new Set(onlyKeys) : null

  for (const field of def.fields) {
    if (skip.has(field.key)) continue
    if (allow && !allow.has(field.key)) continue
    const fieldVal = obj[field.key]
    const fieldPath = `${pathPrefix}.${field.key}`

    // Nested object -> collapsible details section
    if (field.type.kind === 'object') {
      const isNullable = field.nullable
      const isPresent = fieldVal !== null && fieldVal !== undefined
      const details = el('details', { class: 'nested', open: isPresent && !isNullable })
      const summary = el('summary', {}, field.key, isNullable && !isPresent ? el('span', { class: 'muted' }, ' (not set)') : '')
      details.append(summary)
      const body = el('div', { class: 'nested-body' })
      if (field.doc) body.append(el('div', { class: 'hint' }, doc(field.doc)))
      if (isNullable && !isPresent) {
        if (!readOnly) {
          body.append(el('button', {
            class: 'small',
            onClick: () => onChange({ ...obj, [field.key]: defaultObject(schema, field.type.type) }),
          }, `+ Configure ${field.key}`))
        }
      } else {
        if (isNullable && !readOnly) {
          body.append(el('button', {
            class: 'small danger',
            style: 'align-self:start',
            onClick: () => onChange({ ...obj, [field.key]: null }),
          }, `Clear ${field.key}`))
        }
        body.append(renderObjectForm({
          schema,
          typeName: field.type.type,
          value: fieldVal ?? defaultObject(schema, field.type.type),
          readOnly,
          ctx,
          pathPrefix: fieldPath,
          onChange: (nextSub) => onChange({ ...obj, [field.key]: nextSub }),
        }))
      }
      details.append(body)
      container.append(details)
      continue
    }

    const setField = (next) => onChange({ ...obj, [field.key]: next })

    if (field.type.kind === 'boolean' && !field.nullable) {
      const row = el('div', { class: 'field field-check' })
      const cb = el('input', {
        type: 'checkbox',
        checked: Boolean(fieldVal ?? field.default ?? false),
        disabled: readOnly,
        onChange: (e) => setField(e.target.checked),
      })
      tagControl(cb, fieldPath)
      row.append(
        el('label', { class: 'check-label' },
          cb,
          el('span', {}, field.key),
        ),
      )
      if (field.doc) row.append(el('div', { class: 'hint' }, doc(field.doc)))
      container.append(row)
      continue
    }

    const row = el('div', { class: 'field' })
    const label = el('label', {}, field.key)
    row.append(label)
    const ctrl = el('div', { class: 'control' })

    if (field.type.kind === 'boolean') {
      const sel = el('select', {
        disabled: readOnly,
        onChange: (e) => setField(e.target.value === '' ? null : e.target.value === 'true'),
      },
        el('option', { value: '', selected: fieldVal === null || fieldVal === undefined }, '(inherit / default)'),
        el('option', { value: 'true', selected: fieldVal === true }, 'true'),
        el('option', { value: 'false', selected: fieldVal === false }, 'false'),
      )
      ctrl.append(sel)
    } else if (field.type.kind === 'enum') {
      const sel = el('select', {
        disabled: readOnly,
        onChange: (e) => setField(e.target.value === '' ? null : e.target.value),
      })
      if (field.nullable) {
        sel.append(el('option', { value: '', selected: !fieldVal }, '(inherit / default)'))
      }
      for (const opt of field.type.values) {
        sel.append(el('option', { value: opt, selected: (fieldVal ?? field.default) === opt }, opt))
      }
      ctrl.append(sel)
    } else if (field.type.kind === 'int' || field.type.kind === 'number') {
      const numVal = typeof fieldVal === 'number' && Number.isFinite(fieldVal)
        ? fieldVal
        : (typeof field.default === 'number' && Number.isFinite(field.default) ? field.default : '')
      ctrl.append(el('input', {
        type: 'number',
        step: field.type.kind === 'int' ? '1' : 'any',
        min: field.min ?? undefined,
        max: field.max ?? undefined,
        value: numVal,
        disabled: readOnly,
        onChange: (e) => {
          if (e.target.validity?.badInput) {
            e.target.value = e.target.getAttribute?.('data-initial-value') ?? ''
            e.target._xaliDirty = false
            return
          }
          const raw = e.target.value.trim()
          if (raw === '' && field.nullable) {
            normalizeNumberInput(e.target, '')
            setField(null)
            return
          }
          if (raw === '') {
            const fallback = field.default ?? 0
            normalizeNumberInput(e.target, fallback)
            setField(fallback)
            return
          }
          const parsed = parseSafeNumber(raw, field.type.kind === 'int')
          if (parsed !== null) {
            normalizeNumberInput(e.target, parsed)
            setField(parsed)
          } else {
            e.target.value = e.target.getAttribute?.('data-initial-value') ?? ''
            e.target._xaliDirty = false
          }
        },
      }))
    } else if (field.type.kind === 'string') {
      const initial = typeof fieldVal === 'string' ? fieldVal : safeText(field.nullable ? '' : (field.default ?? ''))
      const suggest = resolveSuggestions({ typeName, fieldKey: field.key, kind: 'field', ctx })
      let input
      if (suggest) {
        const combo = createCombobox({
          value: initial,
          placeholder: field.nullable ? '(not set)' : '',
          disabled: readOnly,
          options: suggest,
          ariaLabel: field.key,
          onCommit: (v) => setField(field.nullable && v === '' ? null : v),
        })
        input = combo.input
        ctrl.append(combo)
      } else {
        input = el('input', {
          type: 'text',
          value: initial,
          placeholder: field.nullable ? '(not set)' : '',
          disabled: readOnly,
          onChange: (e) => {
            const v = e.target.value
            setField(field.nullable && v === '' ? null : v)
          },
        })
        ctrl.append(input)
      }
      const isActionCommand = typeName === 'CrateActionConfig' && field.key === 'value' && (obj.type === 'COMMAND' || obj.type === 'PLAYER_COMMAND')
      if (MC_TEXT_KEYS.has(field.key) && !isActionCommand) {
        ctrl.append(attachLivePreview(input, initial, field.key === 'lore' ? '#aa00aa' : '#ffffff'))
      }
    } else if (field.type.kind === 'list') {
      ctrl.append(renderListEditor({
        schema,
        typeName,
        fieldKey: field.key,
        itemType: field.type.of,
        min: field.min,
        max: field.max,
        items: Array.isArray(fieldVal) ? fieldVal : [],
        readOnly,
        ctx,
        pathPrefix: fieldPath,
        onChange: setField,
      }))
    } else if (field.type.kind === 'map') {
      ctrl.append(renderMapEditor({
        schema,
        typeName,
        fieldKey: field.key,
        valueType: field.type.of,
        map: isPlainObject(fieldVal) ? fieldVal : {},
        readOnly,
        ctx,
        pathPrefix: fieldPath,
        onChange: setField,
      }))
    } else {
      ctrl.append(el('input', {
        type: 'text',
        value: safeText(fieldVal),
        disabled: readOnly,
        onChange: (e) => setField(e.target.value),
      }))
    }

    tagControl(ctrl.firstElementChild, fieldPath)
    linkLabel(label, ctrl.firstElementChild)
    row.append(ctrl)
    if (field.doc) row.append(el('div', { class: 'hint' }, doc(field.doc)))
    container.append(row)
  }

  return container
}

function renderListEditor({ schema, typeName, fieldKey, itemType, min, max, items, readOnly, ctx, pathPrefix, onChange }) {
  const box = el('div', { class: 'list-box' })
  const suggest = itemType.kind === 'string'
    ? resolveSuggestions({ typeName, fieldKey, kind: 'list', ctx })
    : null
  items.forEach((item, idx) => {
    const row = el('div', { class: 'list-row' })
    const itemPath = `${pathPrefix}[${idx}]`
    const updateAt = (next) => {
      const copy = items.slice()
      copy[idx] = next
      onChange(copy)
    }
    if (itemType.kind === 'object') {
      const card = el('details', { class: 'nested', open: items.length <= 3 })
      const summaryLabel = safeText(item?.type) || safeText(item?.sound) || safeText(item?.material) || safeText(item?.effect) || safeText(item?.attribute) || safeText(item?.pattern) || itemType.type
      card.append(el('summary', {}, `#${idx + 1} ${summaryLabel}`))
      const body = el('div', { class: 'nested-body' })
      body.append(renderObjectForm({ schema, typeName: itemType.type, value: item, readOnly, ctx, pathPrefix: itemPath, onChange: updateAt }))
      card.append(body)
      row.append(card)
    } else if (itemType.kind === 'int' || itemType.kind === 'number') {
      const numInput = el('input', {
        type: 'number',
        step: itemType.kind === 'int' ? '1' : 'any',
        min: min ?? undefined,
        max: max ?? undefined,
        value: typeof item === 'number' && Number.isFinite(item) ? item : 0,
        disabled: readOnly,
        onChange: (e) => {
          const parsed = parseSafeNumber(e.target.value, itemType.kind === 'int')
          if (parsed !== null) {
            normalizeNumberInput(e.target, parsed)
            updateAt(parsed)
          } else {
            e.target.value = e.target.getAttribute?.('data-initial-value') ?? ''
            e.target._xaliDirty = false
          }
        },
      })
      tagControl(numInput, itemPath)
      row.append(numInput)
    } else {
      const wrap = el('div', { style: 'display:flex;flex-direction:column;gap:3px' })
      const itemText = safeText(item)
      let input
      if (suggest) {
        const combo = createCombobox({
          value: itemText,
          disabled: readOnly,
          options: suggest,
          ariaLabel: `${fieldKey} item ${idx + 1}`,
          onCommit: (v) => updateAt(v),
        })
        input = combo.input
        wrap.append(combo)
      } else {
        input = el('input', {
          type: 'text',
          value: itemText,
          disabled: readOnly,
          onChange: (e) => updateAt(e.target.value),
        })
        wrap.append(input)
      }
      tagControl(input, itemPath)
      if (MC_TEXT_KEYS.has(fieldKey)) {
        wrap.append(attachLivePreview(input, itemText, fieldKey === 'lore' ? '#aa00aa' : '#ffffff'))
      }
      row.append(wrap)
    }
    if (!readOnly) {
      if (idx > 0) {
        row.append(el('button', {
          class: 'icon',
          title: 'Move up',
          onClick: () => {
            const copy = items.slice()
            ;[copy[idx - 1], copy[idx]] = [copy[idx], copy[idx - 1]]
            onChange(copy)
          },
        }, '↑'))
      }
      row.append(el('button', {
        class: 'icon danger',
        title: 'Remove',
        onClick: () => onChange(items.filter((_, i) => i !== idx)),
      }, '×'))
    }
    box.append(row)
  })
  if (!readOnly) {
    box.append(el('button', {
      class: 'small',
      style: 'align-self:start',
      onClick: () => onChange([...items, defaultForType(schema, itemType)]),
    }, `+ Add ${fieldKey}`))
  }
  return box
}

function renderMapEditor({ schema, typeName, fieldKey, valueType, map, readOnly, ctx, pathPrefix, onChange }) {
  const box = el('div', { class: 'map-box' })
  const keySuggest = resolveSuggestions({ typeName, fieldKey, kind: 'map-key', ctx })
  for (const [k, v] of Object.entries(map)) {
    const entry = el('div', { class: 'map-entry' })
    const head = el('div', { class: 'map-entry-head' })
    const keyPath = `${pathPrefix}.__key:${k}`
    const valPath = `${pathPrefix}.${k}`
    const renameKey = (raw, inputEl) => {
      const nk = safeText(raw).trim()
      if (!nk || nk === k || !isSafeKey(nk) || Object.hasOwn(map, nk)) {
        if (inputEl) {
          inputEl.value = k
          inputEl.defaultValue = k
          inputEl.setAttribute?.('data-initial-value', k)
          inputEl._xaliDirty = false
        }
        return nk === k
      }
      if (inputEl) {
        inputEl.value = nk
        inputEl._xaliDirty = false
      }
      const next = Object.fromEntries(Object.entries(map).map(([ek, ev]) => [ek === k ? nk : ek, ev]))
      onChange(next)
      return true
    }
    if (keySuggest) {
      const combo = createCombobox({
        value: k,
        disabled: readOnly,
        ariaLabel: `${fieldKey} key`,
        options: () => keySuggest().filter((opt) => {
          const val = normalizeOption(opt)?.value
          return val && isSafeKey(val) && (val === k || !Object.hasOwn(map, val))
        }),
        onCommit: (nk) => renameKey(nk, combo.input),
      })
      tagControl(combo, keyPath)
      head.append(combo)
    } else {
      const keyInput = el('input', {
        type: 'text',
        value: k,
        disabled: readOnly,
        onChange: (e) => renameKey(e.target.value, e.target),
      })
      tagControl(keyInput, keyPath)
      head.append(keyInput)
    }
    if (!readOnly) {
      head.append(el('button', {
        class: 'small danger',
        onClick: () => {
          const next = { ...map }
          delete next[k]
          onChange(next)
        },
      }, 'Delete'))
    }
    entry.append(head)
    if (valueType.kind === 'object') {
      entry.append(renderObjectForm({
        schema,
        typeName: valueType.type,
        value: v,
        readOnly,
        ctx,
        pathPrefix: valPath,
        onChange: (nextVal) => onChange({ ...map, [k]: nextVal }),
      }))
    } else {
      const isNum = valueType.kind === 'int' || valueType.kind === 'number'
      const valInput = el('input', {
        type: isNum ? 'number' : 'text',
        step: valueType.kind === 'int' ? '1' : valueType.kind === 'number' ? 'any' : undefined,
        value: isNum ? (typeof v === 'number' && Number.isFinite(v) ? v : '') : safeText(v),
        disabled: readOnly,
        onChange: (e) => {
          if (isNum) {
            const parsed = parseSafeNumber(e.target.value, valueType.kind === 'int')
            if (parsed !== null) {
              normalizeNumberInput(e.target, parsed)
              onChange({ ...map, [k]: parsed })
            } else {
              e.target.value = e.target.getAttribute?.('data-initial-value') ?? ''
              e.target._xaliDirty = false
            }
            return
          }
          onChange({ ...map, [k]: e.target.value })
        },
      })
      tagControl(valInput, valPath)
      entry.append(valInput)
    }
    box.append(entry)
  }
  if (!readOnly) {
    box.append(el('button', {
      class: 'small',
      style: 'align-self:start',
      onClick: () => {
        let nextKey = null
        if (keySuggest) {
          for (const opt of keySuggest()) {
            const candidate = normalizeOption(opt)?.value
            if (candidate && isSafeKey(candidate) && !Object.hasOwn(map, candidate)) {
              nextKey = candidate
              break
            }
          }
        }
        if (!nextKey) {
          let idx = Object.keys(map).length + 1
          while (Object.hasOwn(map, `entry_${idx}`)) idx++
          nextKey = `entry_${idx}`
        }
        onChange({ ...map, [nextKey]: defaultForType(schema, valueType) })
      },
    }, '+ Add Entry'))
  }
  return box
}
