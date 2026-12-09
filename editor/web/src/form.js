// Schema-driven form renderer for any TypeDef in schema.json, with live Minecraft bitmap text previews
// (updating in-place on keystrokes without losing focus) and tab-completion comboboxes for dynamic values.

import { defaultForType, defaultObject, typeDef } from './schema.js'
import { renderEnv } from './renderer.js'
import { createCombobox, normalizeOption } from './shared/combobox.js'
import { doc } from './shared/dom.js'
import { renderMcTextCanvas } from './shared/textpreview.js'
import { resolveSuggestions, setLiveRegistries } from './suggestions.js'

const MC_TEXT_KEYS = new Set(['name', 'display-name', 'inventory-title', 'entity-name', 'reward-line', 'value', 'lore', 'lines', 'prefixes'])

export function el(tag, attrs = {}, ...children) {
  const node = document.createElement(tag)
  for (const [k, v] of Object.entries(attrs)) {
    if (v === null || v === undefined || v === false) continue
    if (k === 'class') node.className = v
    else if (k.startsWith('on') && typeof v === 'function') node.addEventListener(k.slice(2).toLowerCase(), v)
    else if (k === 'checked' || k === 'disabled' || k === 'selected' || k === 'open') node[k] = Boolean(v)
    else if (k === 'value') node.value = v
    else node.setAttribute(k, String(v))
  }
  for (const child of children.flat()) {
    if (child === null || child === undefined || child === false) continue
    node.append(typeof child === 'string' || typeof child === 'number' ? document.createTextNode(String(child)) : child)
  }
  return node
}

/** Updates cached live server registries used by combobox suggestions. */
export function syncRegistryDatalists(registries) {
  setLiveRegistries(registries)
}

function attachLivePreview(input, initialValue, color) {
  const box = el('div', { class: 'mc-preview', hidden: !initialValue })
  const update = (text) => {
    const val = String(text ?? '')
    box.hidden = !val
    if (val) renderMcTextCanvas(box, renderEnv.text, val, { scale: 2, color, shadow: true })
    else box.replaceChildren()
  }
  if (initialValue) update(initialValue)
  input.addEventListener('input', () => update(input.value))
  return box
}

/**
 * Renders a schema-driven object form for `typeName`.
 * `onChange(nextObject)` is called whenever any field commits a change.
 */
export function renderObjectForm({ schema, typeName, value, onChange, readOnly = false, excludeKeys = [], onlyKeys = null, ctx = null }) {
  const def = typeDef(schema, typeName)
  const container = el('div', { class: 'form-object' })
  if (!def) return container
  const obj = value && typeof value === 'object' ? value : {}
  const skip = new Set(excludeKeys)
  const allow = onlyKeys ? new Set(onlyKeys) : null

  for (const field of def.fields) {
    if (skip.has(field.key)) continue
    if (allow && !allow.has(field.key)) continue
    const fieldVal = obj[field.key]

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
      row.append(
        el('label', { class: 'check-label' },
          el('input', {
            type: 'checkbox',
            checked: Boolean(fieldVal ?? field.default ?? false),
            disabled: readOnly,
            onChange: (e) => setField(e.target.checked),
          }),
          el('span', {}, field.key),
        ),
      )
      if (field.doc) row.append(el('div', { class: 'hint' }, doc(field.doc)))
      container.append(row)
      continue
    }

    const row = el('div', { class: 'field' })
    row.append(el('label', {}, field.key))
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
      ctrl.append(el('input', {
        type: 'number',
        step: field.type.kind === 'int' ? '1' : 'any',
        min: field.min ?? undefined,
        max: field.max ?? undefined,
        value: fieldVal ?? field.default ?? '',
        disabled: readOnly,
        onChange: (e) => {
          const raw = e.target.value.trim()
          if (raw === '' && field.nullable) {
            setField(null)
            return
          }
          if (raw === '') {
            setField(field.default ?? 0)
            return
          }
          const parsed = field.type.kind === 'int' ? parseInt(raw, 10) : parseFloat(raw)
          if (Number.isFinite(parsed)) setField(parsed)
        },
      }))
    } else if (field.type.kind === 'string') {
      const initial = fieldVal ?? (field.nullable ? '' : (field.default ?? ''))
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
        onChange: setField,
      }))
    } else if (field.type.kind === 'map') {
      ctrl.append(renderMapEditor({
        schema,
        typeName,
        fieldKey: field.key,
        valueType: field.type.of,
        map: fieldVal && typeof fieldVal === 'object' ? fieldVal : {},
        readOnly,
        ctx,
        onChange: setField,
      }))
    } else {
      ctrl.append(el('input', {
        type: 'text',
        value: fieldVal ?? '',
        disabled: readOnly,
        onChange: (e) => setField(e.target.value),
      }))
    }

    row.append(ctrl)
    if (field.doc) row.append(el('div', { class: 'hint' }, doc(field.doc)))
    container.append(row)
  }

  return container
}

function renderListEditor({ schema, typeName, fieldKey, itemType, min, max, items, readOnly, ctx, onChange }) {
  const box = el('div', { class: 'list-box' })
  const suggest = itemType.kind === 'string'
    ? resolveSuggestions({ typeName, fieldKey, kind: 'list', ctx })
    : null
  items.forEach((item, idx) => {
    const row = el('div', { class: 'list-row' })
    const updateAt = (next) => {
      const copy = items.slice()
      copy[idx] = next
      onChange(copy)
    }
    if (itemType.kind === 'object') {
      const card = el('details', { class: 'nested', open: items.length <= 3 })
      card.append(el('summary', {}, `#${idx + 1} ${item?.type ?? item?.sound ?? item?.material ?? item?.effect ?? item?.attribute ?? item?.pattern ?? itemType.type}`))
      const body = el('div', { class: 'nested-body' })
      body.append(renderObjectForm({ schema, typeName: itemType.type, value: item, readOnly, ctx, onChange: updateAt }))
      card.append(body)
      row.append(card)
    } else if (itemType.kind === 'int' || itemType.kind === 'number') {
      row.append(el('input', {
        type: 'number',
        step: itemType.kind === 'int' ? '1' : 'any',
        min: min ?? undefined,
        max: max ?? undefined,
        value: item ?? 0,
        disabled: readOnly,
        onChange: (e) => {
          const parsed = itemType.kind === 'int' ? parseInt(e.target.value, 10) : parseFloat(e.target.value)
          if (Number.isFinite(parsed)) updateAt(parsed)
        },
      }))
    } else {
      const wrap = el('div', { style: 'display:flex;flex-direction:column;gap:3px' })
      let input
      if (suggest) {
        const combo = createCombobox({
          value: item ?? '',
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
          value: item ?? '',
          disabled: readOnly,
          onChange: (e) => updateAt(e.target.value),
        })
        wrap.append(input)
      }
      if (MC_TEXT_KEYS.has(fieldKey)) {
        wrap.append(attachLivePreview(input, item ?? '', fieldKey === 'lore' ? '#aa00aa' : '#ffffff'))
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

function renderMapEditor({ schema, typeName, fieldKey, valueType, map, readOnly, ctx, onChange }) {
  const box = el('div', { class: 'map-box' })
  const keySuggest = resolveSuggestions({ typeName, fieldKey, kind: 'map-key', ctx })
  for (const [k, v] of Object.entries(map)) {
    const entry = el('div', { class: 'map-entry' })
    const head = el('div', { class: 'map-entry-head' })
    const renameKey = (raw, revert) => {
      const nk = String(raw ?? '').trim()
      if (!nk || nk === k || nk === '__proto__' || nk === 'constructor' || nk === 'prototype' || Object.hasOwn(map, nk)) {
        revert()
        return
      }
      const next = {}
      for (const [ek, ev] of Object.entries(map)) next[ek === k ? nk : ek] = ev
      onChange(next)
    }
    if (keySuggest) {
      const combo = createCombobox({
        value: k,
        disabled: readOnly,
        ariaLabel: `${fieldKey} key`,
        options: () => keySuggest().filter((opt) => {
          const val = normalizeOption(opt)?.value
          return val && (val === k || !Object.hasOwn(map, val))
        }),
        onCommit: (nk) => renameKey(nk, () => { combo.input.value = k }),
      })
      head.append(combo)
    } else {
      head.append(el('input', {
        type: 'text',
        value: k,
        disabled: readOnly,
        onChange: (e) => renameKey(e.target.value, () => { e.target.value = k }),
      }))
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
        onChange: (nextVal) => onChange({ ...map, [k]: nextVal }),
      }))
    } else {
      entry.append(el('input', {
        type: valueType.kind === 'int' || valueType.kind === 'number' ? 'number' : 'text',
        step: valueType.kind === 'int' ? '1' : valueType.kind === 'number' ? 'any' : undefined,
        value: v ?? '',
        disabled: readOnly,
        onChange: (e) => {
          if (valueType.kind === 'int' || valueType.kind === 'number') {
            const parsed = valueType.kind === 'int' ? parseInt(e.target.value, 10) : parseFloat(e.target.value)
            if (Number.isFinite(parsed)) onChange({ ...map, [k]: parsed })
            return
          }
          onChange({ ...map, [k]: e.target.value })
        },
      }))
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
            if (candidate && !Object.hasOwn(map, candidate)) {
              nextKey = candidate
              break
            }
          }
        }
        if (!nextKey) {
          let idx = Object.keys(map).length + 1
          while (map[`entry_${idx}`] !== undefined) idx++
          nextKey = `entry_${idx}`
        }
        onChange({ ...map, [nextKey]: defaultForType(schema, valueType) })
      },
    }, '+ Add Entry'))
  }
  return box
}
