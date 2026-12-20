// DOM builders for the XaliCrates built-in animation engine form and interactive 9xN chest slot grid.

import { BUILTIN_ENGINE_META, symbolRoles } from './animationHelpers.js'
import { el, renderObjectForm } from './form.js'
import { defaultObject, starterAnimation } from './schema.js'
import { safeText } from './shared/util.js'

/** Builds the engine-type selector and engine-specific settings cards for non-STAGES animations. */
export function buildEngineCards({ schema, anim, animType, activeId, engineMeta, animCtx, readOnly, duplicateBtn, deleteBtn, mutate }) {
  const nodes = []
  nodes.push(el('div', { style: 'display:flex;align-items:center;gap:10px;flex-wrap:wrap' },
    el('div', {},
      el('div', { style: 'font-size:18px;font-weight:700' }, activeId),
      el('div', { class: 'muted mono', style: 'font-size:12px' }, `animations/${activeId}.yml · ${engineMeta.desc}`),
    ),
    el('div', { style: 'flex:1' }),
    duplicateBtn,
    deleteBtn,
  ))

  const headerKeys = animType === 'EXTENSION' ? ['type', 'inventory-title', 'extension', 'settings'] : ['type', 'inventory-title']
  nodes.push(el('div', { class: 'card' },
    el('div', { class: 'card-head' }, el('h3', {}, animType === 'EXTENSION' ? 'Extension Animation' : 'Animation Engine & Title')),
    renderObjectForm({
      schema,
      typeName: 'AnimationConfig',
      value: anim,
      readOnly,
      ctx: animCtx,
      onlyKeys: headerKeys,
      onChange: (next) => mutate((a) => {
        const nextType = safeText(next.type, 'STAGES').toUpperCase()
        a.type = nextType
        a['inventory-title'] = next['inventory-title']
        if (nextType === 'EXTENSION') {
          a.extension = next.extension ?? a.extension ?? ''
          a.settings = next.settings ?? a.settings ?? {}
        } else if (nextType === 'STAGES' && (!Array.isArray(a.stages) || a.stages.length === 0)) {
          const seed = starterAnimation()
          a['inventory-size'] = a['inventory-size'] ?? seed['inventory-size']
          a.fillers = a.fillers ?? seed.fillers
          a.stages = seed.stages
        } else if (Object.hasOwn(BUILTIN_ENGINE_META, nextType) && BUILTIN_ENGINE_META[nextType]?.key) {
          const m = BUILTIN_ENGINE_META[nextType]
          if (!a[m.key]) a[m.key] = defaultObject(schema, m.typeName)
        }
      }),
    }),
  ))

  if (engineMeta.key && engineMeta.typeName) {
    nodes.push(el('div', { class: 'card' },
      el('div', { class: 'card-head' }, el('h3', {}, engineMeta.title)),
      renderObjectForm({
        schema,
        typeName: engineMeta.typeName,
        value: anim[engineMeta.key] ?? defaultObject(schema, engineMeta.typeName),
        readOnly,
        ctx: animCtx,
        onChange: (nextCfg) => mutate((a) => { a[engineMeta.key] = nextCfg }),
      }),
    ))
  }
  return nodes
}

/** Builds the interactive 9x[rows] Minecraft chest frame and per-cell DOM descriptor list. */
export function buildChestGrid({ rows, getCurrentAnim, getBrush, getPaintSym, setPaintSym, onPaint }) {
  const chestTitleWrap = el('span', { class: 'mc-canvas-wrap' })
  const chest = el('div', { class: 'mc-chest' },
    el('div', { class: 'mc-chest-title' }, chestTitleWrap),
  )
  const gridEl = el('div', { class: 'mc-grid' })
  const slotCells = []

  for (let r = 0; r < rows; r++) {
    for (let c = 0; c < 9; c++) {
      const idxEl = el('span', { class: 'slot-idx' }, String(r * 9 + c))
      const iconCanvas = el('canvas', { class: 'pixel', width: 32, height: 32, style: 'width:32px;height:32px;image-rendering:pixelated' })
      const fallbackHost = el('div', { hidden: true })
      const iconHost = el('div', { class: 'mc-slot-icon', hidden: true }, iconCanvas, fallbackHost)
      const symEl = el('span', { hidden: true })
      const slot = el('div', {
        class: 'mc-slot',
        onContextmenu: (e) => e.preventDefault(),
        onPointerdown: (e) => {
          e.preventDefault()
          const currentAnim = getCurrentAnim()
          if (!currentAnim) return
          const air = symbolRoles(currentAnim).air
          const chosen = e.button === 2 ? air : getBrush()
          if (!e.shiftKey) setPaintSym(chosen)
          onPaint(r, c, chosen, e.shiftKey)
        },
        onPointerenter: () => {
          const sym = getPaintSym()
          if (sym !== null) onPaint(r, c, sym, false)
        },
      }, idxEl, iconHost, symEl)
      const ctx = typeof iconCanvas.getContext === 'function' ? iconCanvas.getContext('2d') : null
      slotCells.push({
        el: slot,
        idxEl,
        iconHost,
        iconCanvas,
        ctx,
        fallbackHost,
        symEl,
        r,
        c,
        sym: null,
        isWin: null,
        bg: null,
        hasIcon: null,
        title: null,
      })
      gridEl.append(slot)
    }
  }
  chest.append(gridEl)
  return { chest, chestTitleWrap, slotCells }
}
