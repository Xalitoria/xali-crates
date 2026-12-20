// Interactive 9xN custom stage-based animation editor with live Minecraft item icons,
// drag-painting, right-click erasing, stage reordering, quick grid tools, and live playback preview.

import {
  BUILTIN_ENGINE_META,
  BUILTIN_SECTION_KEYS,
  colorForSymbol,
  normalizeStageGrid,
  previewInventoryTitle,
  previewItemForSymbol,
  repeatStageOf,
  stageRows,
  symbolRoles,
} from './animationHelpers.js'
import { buildChestGrid, buildEngineCards } from './animationViews.js'
import { isSafeId } from './check.js'
import { el, renderObjectForm } from './form.js'
import { renderEnv, renderItemCanvas, renderItemIcon } from './renderer.js'
import { defaultObject, starterAnimation } from './schema.js'
import { confirmModal, promptModal } from './shared/modal.js'
import { renderMcTextCanvas } from './shared/textpreview.js'
import { isPlainObject, isSafeKey, ownPlain, safeText } from './shared/util.js'

const getAnim = (store, id) => (id && isSafeKey(id) ? ownPlain(store.animations, id) : null)

export class AnimationsTab {
  constructor({ schema, store, getInfo, onDeleteRemote, onToast, onCommitFields = null, getSessionToken = null, isSessionCurrent = null, isReservedId = null }) {
    this.schema = schema
    this.store = store
    this.getInfo = getInfo
    this.onDeleteRemote = onDeleteRemote
    this.onToast = onToast
    this.onCommitFields = onCommitFields
    this.getSessionToken = getSessionToken
    this.isSessionCurrent = isSessionCurrent
    this.isReservedId = isReservedId
    this.stageIndex = 0
    this.brush = 'R'
    this.paintSym = null
    this.playing = false
    this.playTimer = null
    this.live = null

    window.addEventListener('pointerup', () => { this.paintSym = null })
    window.addEventListener('pointercancel', () => { this.paintSym = null })
  }

  jumpToPath(path) {
    this.onCommitFields?.()
    this.stopPlayback()
    const m = String(path ?? '').match(/^stages\[(\d+)\]/)
    if (m) {
      const idx = Number(m[1])
      const rawStages = this.store.activeDocument()?.stages
      const stages = Array.isArray(rawStages) ? rawStages : []
      if (idx >= 0 && idx < stages.length) this.stageIndex = idx
    }
    this.store.emit()
  }

  stopPlayback() {
    this.playing = false
    if (this.playTimer) {
      clearTimeout(this.playTimer)
      this.playTimer = null
    }
  }

  selectStage(index) {
    this.stopPlayback()
    this.onCommitFields?.()
    const animId = this.live?.activeId ?? (this.store.active.kind === 'animation' ? this.store.active.id : null)
    const rawStages = getAnim(this.store, animId)?.stages
    const stages = Array.isArray(rawStages) ? rawStages : []
    if (stages.length === 0) return
    this.stageIndex = Math.max(0, Math.min(index, stages.length - 1))
    this.syncLiveView({ syncForm: true })
  }

  selectBrush(sym) {
    this.brush = sym
    if (!this.live) return
    for (const item of this.live.paletteButtons ?? []) {
      item.el.classList.toggle('active', item.sym === sym)
    }
    if (this.live.brushLabel) {
      this.live.brushLabel.textContent = `Brush: "${this.brush}" · Left-drag paint · Right-click erase · Shift+click winning slot`
    }
  }

  paintSlot(activeId, r, c, sym, shiftKey, readOnly) {
    if (readOnly) return
    const anim = getAnim(this.store, activeId)
    const stage = Array.isArray(anim?.stages) ? anim.stages[this.stageIndex] : null
    if (!anim || !isPlainObject(stage) || repeatStageOf(stage) > 0) return
    const rows = stageRows(anim)
    const air = symbolRoles(anim).air
    const normalizedGrid = normalizeStageGrid(stage, rows, air)
    if (this.playing) {
      this.stopPlayback()
      if (!shiftKey && normalizedGrid[r][c] === sym) {
        this.syncLiveView({ syncForm: true })
        return
      }
    } else if (!shiftKey && normalizedGrid[r][c] === sym) {
      return
    }
    const coord = `${r + 1},${c + 1}`
    const targetIdx = this.stageIndex
    this.store.mutateActive((a) => {
      const st = a.stages?.[targetIdx]
      if (!st) return
      if (shiftKey) {
        const list = new Set(Array.isArray(st['reward-slots']) ? st['reward-slots'] : [])
        if (list.has(coord)) list.delete(coord)
        else list.add(coord)
        st['reward-slots'] = [...list]
      } else {
        const g = normalizedGrid.map((row) => row.slice())
        g[r][c] = sym
        st.grid = g.map((row) => row.join(','))
      }
    })
  }

  render() {
    const info = this.getInfo()
    const readOnly = Boolean(info?.readOnly)
    const ids = Object.keys(this.store.animations).sort()
    const activeId = this.store.active.kind === 'animation' ? this.store.active.id : ids[0]
    const anim = getAnim(this.store, activeId)
    const animType = safeText(anim?.type, 'STAGES').toUpperCase()
    const engineMeta = Object.hasOwn(BUILTIN_ENGINE_META, animType) ? BUILTIN_ENGINE_META[animType] : null
    const root = el('div', { class: engineMeta ? 'workspace' : 'workspace three-col' })
    const paletteButtons = []

    // Left sidebar: animation list (+ symbol palette when editing a STAGES animation)
    const left = el('aside', { class: 'sidebar' })
    const head = el('div', { class: 'side-head' }, el('h2', {}, 'Animations'))
    if (!readOnly) {
      head.append(el('button', { class: 'small primary', onClick: () => this.createAnimation() }, '+ New'))
    }
    left.append(head)

    const body = el('div', { class: 'side-body', 'data-scroll-key': 'anims-sidebar' })
    for (const id of ids) {
      const a = this.store.animations[id]
      const active = this.store.active.kind === 'animation' && this.store.active.id === id
      const dirty = this.store.isDirty('animation', id)
      const t = safeText(a?.type, 'STAGES').toUpperCase()
      const metaText = t === 'STAGES'
        ? `${safeText(a?.['inventory-size'], '27')} slots · ${(Array.isArray(a?.stages) ? a.stages : []).length} stages`
        : t === 'EXTENSION'
          ? (safeText(a?.extension) ? `ext: ${safeText(a.extension)}` : 'extension animation')
          : `${t.toLowerCase().replaceAll('_', '-')} engine`
      const tagLabel = t === 'STAGES' ? 'STAGES' : (t === 'EXTENSION' ? 'EXT' : 'ENGINE')
      body.append(el('button', {
        class: `doc-row${active ? ' active' : ''}`,
        onClick: () => { this.onCommitFields?.(); this.stopPlayback(); this.stageIndex = 0; this.store.select('animation', id) },
      },
        el('div', { style: 'min-width:0;flex:1' },
          el('div', { style: 'font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap' }, id, dirty ? el('span', { class: 'dirty' }, ' •') : ''),
          el('div', { class: 'meta' }, metaText),
        ),
        el('span', { class: `tag${t === 'STAGES' ? ' accent' : ''}` }, tagLabel),
      ))
    }

    if (anim) {
      if (!engineMeta) {
        body.append(el('div', { class: 'side-head', style: 'margin:8px -8px 4px;border-top:1px solid var(--line)' }, el('h3', {}, 'Symbol Brush')))
        const palette = el('div', { class: 'palette' })
        const syms = isPlainObject(anim.symbols) ? anim.symbols : {}
        const roles = symbolRoles(anim)
        const rewardSyms = Array.isArray(syms['reward-symbols'])
          ? syms['reward-symbols'].filter((s) => typeof s === 'string' && s.trim()).map((s) => s.trim())
          : ['R1']
        const builtins = [
          [roles.air, 'Empty (Air)'],
          [roles['random-reward'], 'Random Reward'],
          ...rewardSyms.map((s) => [s, 'Persistent Reward']),
          [roles['random-filler'], 'Random Filler'],
          [roles['select-reward'], 'Select Mystery'],
          [roles['open-selected-reward'], 'Open Selected'],
          [roles['reveal-reward'], 'Reveal Click'],
          [roles['selected-reveal-reward'], 'Revealed Slot'],
          [roles['next-stage'], 'Next Stage Button'],
        ]
        for (const [sym, label] of builtins) {
          const btn = this.paletteButton(sym, label, anim)
          paletteButtons.push({ sym, el: btn })
          palette.append(btn)
        }
        const fillers = isPlainObject(anim.fillers) ? anim.fillers : {}
        for (const [sym, item] of Object.entries(fillers)) {
          const btn = this.paletteButton(sym, safeText(item?.material) || 'filler', anim)
          paletteButtons.push({ sym, el: btn })
          palette.append(btn)
        }
        body.append(palette)
      }
    }

    left.append(body)
    root.append(left)

    // Center: built-in engine form OR interactive 9xN grid + stage timeline
    const center = el('section', { class: 'content', 'data-scroll-key': 'anims-content' })
    if (!anim) {
      this.live = null
      center.append(el('div', { class: 'card' },
        el('h3', {}, 'No animation selected'),
        el('p', { class: 'muted' }, 'Create an animation from the sidebar or import a YAML file.'),
      ))
      root.append(center)
      root.append(el('aside', { class: 'sidebar right' }))
      return root
    }

    const mutate = (fn) => this.store.mutateActive(fn)
    const animCtx = { store: this.store, info, schema: this.schema, activeAnimationId: activeId }

    const deleteBtn = !readOnly
      ? el('button', {
          class: 'small danger',
          onClick: async () => {
            this.onCommitFields?.()
            if (!getAnim(this.store, activeId)) return
            const curInfo = this.getInfo?.()
            if (curInfo?.readOnly) return
            const localOnly = Boolean(curInfo?.shared || curInfo?.ipVerified === false)
            const session = this.getSessionToken?.() ?? null
            const ok = await confirmModal({
              title: `Delete animation '${activeId}'?`,
              message: localOnly
                ? `This removes animations/${activeId}.yml from your browser view only. Shared/unverified sessions cannot delete files on the server.`
                : `This removes animations/${activeId}.yml (provided engine ids fall back to config.yml defaults and can be restored with /xalicrates animations reset).`,
              confirmText: localOnly ? 'Remove Locally' : 'Delete Animation',
              danger: true,
            })
            if (!ok) return
            if (session && this.isSessionCurrent && !this.isSessionCurrent(session)) return
            this.stopPlayback()
            const outcome = this.onDeleteRemote ? await this.onDeleteRemote('animation', activeId, session) : 'standalone'
            if (outcome === false) return
            if (session && this.isSessionCurrent && !this.isSessionCurrent(session)) return
            if (!Object.hasOwn(this.store.animations, activeId)) return
            this.store.deleteAnimation(activeId)
            this.onToast?.(outcome === 'local' ? `Removed animation '${activeId}' locally (server file unchanged)` : `Deleted animation '${activeId}'`)
          },
        }, 'Delete')
      : null
    const duplicateBtn = !readOnly
      ? el('button', { class: 'small', onClick: () => this.duplicateAnimation(activeId, anim) }, 'Duplicate')
      : null

    if (engineMeta) {
      this.live = null
      center.append(...buildEngineCards({ schema: this.schema, anim, animType, activeId, engineMeta, animCtx, readOnly, duplicateBtn, deleteBtn, mutate }))
      root.append(center)
      return root
    }

    const stages = Array.isArray(anim.stages) ? anim.stages : []
    if (this.stageIndex >= stages.length) this.stageIndex = Math.max(0, stages.length - 1)
    const rows = stageRows(anim)

    // Header bar with playback controls
    const playBtn = el('button', {
      class: `small${this.playing ? ' danger' : ' primary'}`,
      disabled: stages.length === 0,
      onClick: () => this.togglePlay(activeId),
    }, this.playing ? '■ Stop Preview' : '▶ Play Preview')

    const header = el('div', { style: 'display:flex;align-items:center;gap:10px;flex-wrap:wrap' },
      el('div', {},
        el('div', { style: 'font-size:18px;font-weight:700' }, activeId),
        el('div', { class: 'muted mono', style: 'font-size:12px' }, `animations/${activeId}.yml`),
      ),
      el('div', { style: 'flex:1' }),
      playBtn,
      duplicateBtn,
      deleteBtn,
    )
    center.append(header)

    // Stage strip
    const stageCard = el('div', { class: 'card' })
    const strip = el('div', { class: 'stage-strip' })
    const stagePills = []
    stages.forEach((st, i) => {
      if (!isPlainObject(st)) return
      const repNum = repeatStageOf(st)
      const rep = repNum > 0 ? ` ↺${repNum}×${safeText(st['repeat-times'], '1')}` : ''
      const pill = el('button', {
        class: `stage-pill${i === this.stageIndex ? ' active' : ''}`,
        onClick: () => this.selectStage(i),
      }, `Stage ${i + 1}${rep}`)
      stagePills.push({ index: i, el: pill })
      strip.append(pill)
    })

    let moveLeftBtn = null
    let moveRightBtn = null
    if (!readOnly) {
      strip.append(el('button', {
        class: 'small',
        onClick: () => {
          this.stopPlayback()
          this.onCommitFields?.()
          const currentAnim = getAnim(this.store, activeId)
          if (!currentAnim) return
          const currentRows = stageRows(currentAnim)
          const air = symbolRoles(currentAnim).air
          const blankRow = Array(9).fill(air).join(',')
          const curStages = Array.isArray(currentAnim.stages) ? currentAnim.stages : []
          this.stageIndex = curStages.length
          mutate((a) => {
            a.stages = Array.isArray(a.stages) ? a.stages : []
            a.stages.push({ grid: Array(currentRows).fill(blankRow), 'stay-ticks': a['default-frame-ticks'] ?? 4, 'reset-rewards': [], 'reward-slots': [] })
          })
        },
      }, '+ Add Stage'))
      if (stages.length > 0) {
        moveLeftBtn = el('button', {
          class: 'small',
          title: 'Move stage earlier',
          disabled: this.stageIndex <= 0,
          onClick: () => {
            this.stopPlayback()
            this.onCommitFields?.()
            const idx = this.stageIndex
            if (idx <= 0) return
            this.stageIndex = idx - 1
            mutate((a) => { ;[a.stages[idx - 1], a.stages[idx]] = [a.stages[idx], a.stages[idx - 1]] })
          },
        }, '◀')
        strip.append(moveLeftBtn)
        moveRightBtn = el('button', {
          class: 'small',
          title: 'Move stage later',
          disabled: this.stageIndex >= stages.length - 1,
          onClick: () => {
            this.stopPlayback()
            this.onCommitFields?.()
            const idx = this.stageIndex
            const count = getAnim(this.store, activeId)?.stages?.length ?? 0
            if (idx >= count - 1) return
            this.stageIndex = idx + 1
            mutate((a) => { ;[a.stages[idx + 1], a.stages[idx]] = [a.stages[idx], a.stages[idx + 1]] })
          },
        }, '▶')
        strip.append(moveRightBtn)
        strip.append(el('button', {
          class: 'small',
          onClick: () => {
            this.stopPlayback()
            this.onCommitFields?.()
            const idx = this.stageIndex
            const curStage = getAnim(this.store, activeId)?.stages?.[idx]
            if (!curStage) return
            this.stageIndex = idx + 1
            mutate((a) => { a.stages.splice(idx + 1, 0, structuredClone(curStage)) })
          },
        }, 'Duplicate'))
        if (stages.length > 1) {
          strip.append(el('button', {
            class: 'small danger',
            onClick: () => {
              this.stopPlayback()
              this.onCommitFields?.()
              const idx = this.stageIndex
              const count = getAnim(this.store, activeId)?.stages?.length ?? 0
              if (count <= 1) return
              this.stageIndex = Math.max(0, idx - 1)
              mutate((a) => { a.stages.splice(idx, 1) })
            },
          }, 'Remove'))
        }
      }
    }
    stageCard.append(strip)

    // Interactive Minecraft chest slot grid (updated in-place during playback/stage switching)
    let repeatNotice = null
    let gridTools = null
    let brushLabel = null
    let chest = null
    let chestTitleWrap = null
    let slotCells = null
    let stageFormHost = null

    if (stages.length > 0) {
      repeatNotice = el('div', { class: 'muted', hidden: true })
      stageCard.append(repeatNotice)

      if (!readOnly) {
        brushLabel = el('span', { class: 'muted', style: 'font-size:12px' }, `Brush: "${this.brush}" · Left-drag paint · Right-click erase · Shift+click winning slot`)
        gridTools = el('div', { class: 'row-inline' },
          brushLabel,
          el('div', { style: 'flex:1' }),
          el('button', {
            class: 'small',
            onClick: () => {
              this.stopPlayback()
              const currentAnim = getAnim(this.store, activeId)
              const st = Array.isArray(currentAnim?.stages) ? currentAnim.stages[this.stageIndex] : null
              if (!currentAnim || !isPlainObject(st)) return
              const currentRows = stageRows(currentAnim)
              const air = symbolRoles(currentAnim).air
              const g = normalizeStageGrid(st, currentRows, air)
              for (let r = 0; r < currentRows; r++) {
                for (let c = 0; c < 9; c++) {
                  if (r === 0 || r === currentRows - 1 || c === 0 || c === 8) g[r][c] = this.brush
                }
              }
              const targetIdx = this.stageIndex
              mutate((a) => { if (a.stages?.[targetIdx]) a.stages[targetIdx].grid = g.map((row) => row.join(',')) })
            },
          }, 'Fill Border'),
          el('button', {
            class: 'small',
            onClick: () => {
              this.stopPlayback()
              const currentAnim = getAnim(this.store, activeId)
              if (!Array.isArray(currentAnim?.stages) || !isPlainObject(currentAnim.stages[this.stageIndex])) return
              const currentRows = stageRows(currentAnim)
              const air = symbolRoles(currentAnim).air
              const targetIdx = this.stageIndex
              mutate((a) => {
                if (a.stages?.[targetIdx]) {
                  a.stages[targetIdx].grid = Array.from({ length: currentRows }, () => Array(9).fill(air).join(','))
                }
              })
            },
          }, 'Clear Grid'),
        )
        stageCard.append(gridTools)
      }

      ;({ chest, chestTitleWrap, slotCells } = buildChestGrid({
        rows,
        getCurrentAnim: () => getAnim(this.store, activeId),
        getBrush: () => this.brush,
        getPaintSym: () => this.paintSym,
        setPaintSym: (sym) => { this.paintSym = sym },
        onPaint: (r, c, sym, shiftKey) => this.paintSlot(activeId, r, c, sym, shiftKey, readOnly),
      }))
      stageCard.append(chest)

      stageFormHost = el('div', { class: 'stage-form-host' })
      stageCard.append(stageFormHost)
    }

    center.append(stageCard)
    root.append(center)

    // Right sidebar: Animation global settings & fillers
    const right = el('aside', { class: 'sidebar right' })
    right.append(el('div', { class: 'side-head' }, el('h2', {}, 'Animation Settings')))
    const rBody = el('div', { class: 'side-body', style: 'padding:12px', 'data-scroll-key': 'anims-right' })
    rBody.append(renderObjectForm({
      schema: this.schema,
      typeName: 'AnimationConfig',
      value: anim,
      readOnly,
      ctx: animCtx,
      excludeKeys: ['stages', ...BUILTIN_SECTION_KEYS],
      onChange: (next) => mutate((a) => {
        const keepStages = a.stages
        Object.assign(a, next, { stages: keepStages })
        const nextType = safeText(a.type, 'STAGES').toUpperCase()
        const m = Object.hasOwn(BUILTIN_ENGINE_META, nextType) ? BUILTIN_ENGINE_META[nextType] : null
        if (m?.key && !a[m.key]) a[m.key] = defaultObject(this.schema, m.typeName)
      }),
    }))
    right.append(rBody)
    root.append(right)

    this.live = {
      root,
      activeId,
      readOnly,
      rows,
      playBtn,
      paletteButtons,
      brushLabel,
      stagePills,
      moveLeftBtn,
      moveRightBtn,
      repeatNotice,
      gridTools,
      chest,
      chestTitleWrap,
      slotCells,
      stageFormHost,
      iconCache: new Map(),
      formStageIndex: -1,
      lastTitle: null,
    }
    this.warmSymbolIcons(this.live, anim)
    this.syncLiveView({ syncForm: true })

    return root
  }

  warmSymbolIcons(live, anim) {
    if (!live || !anim) return
    const air = symbolRoles(anim).air
    const seen = new Set()
    for (const st of Array.isArray(anim.stages) ? anim.stages : []) {
      if (!isPlainObject(st)) continue
      for (const line of Array.isArray(st.grid) ? st.grid : []) {
        if (typeof line !== 'string') continue
        for (const raw of line.split(',')) {
          const sym = raw.trim()
          if (sym && sym !== air) seen.add(sym)
        }
      }
    }
    for (const sym of seen) {
      const item = previewItemForSymbol(sym, anim)
      if (item) this.ensureSymbolIcon(live, sym, item)
    }
  }

  ensureSymbolIcon(live, sym, previewItem) {
    if (!live || live.iconCache.has(sym)) return
    live.iconCache.set(sym, { status: 'pending', canvas: null })
    renderItemCanvas(previewItem, 2).then((canvas) => {
      if (this.live !== live) return
      const entry = canvas ? { status: 'ready', canvas } : { status: 'fallback', canvas: null }
      live.iconCache.set(sym, entry)
      for (const cell of live.slotCells ?? []) {
        if (cell.sym === sym && cell.hasIcon) {
          this.applySlotIcon(live, cell, sym, previewItem)
        }
      }
    }).catch(() => {
      if (this.live !== live) return
      live.iconCache.set(sym, { status: 'fallback', canvas: null })
    })
  }

  applySlotIcon(live, cell, sym, previewItem) {
    const entry = live.iconCache.get(sym)
    if (entry?.status === 'ready' && entry.canvas && cell.ctx) {
      cell.fallbackHost.hidden = true
      cell.iconCanvas.hidden = false
      cell.ctx.imageSmoothingEnabled = false
      cell.ctx.clearRect(0, 0, 32, 32)
      cell.ctx.drawImage(entry.canvas, 0, 0, 32, 32)
      return
    }
    if (!entry) {
      this.ensureSymbolIcon(live, sym, previewItem)
    }
    if (entry?.status === 'fallback' || !cell.ctx) {
      cell.iconCanvas.hidden = true
      cell.fallbackHost.hidden = false
      cell.fallbackHost.replaceChildren(renderItemIcon(previewItem, 2, { contain: true }))
    }
  }

  syncLiveView({ syncForm = false } = {}) {
    const live = this.live
    if (!live) return
    const anim = getAnim(this.store, live.activeId)
    if (!anim) return
    const stages = Array.isArray(anim.stages) ? anim.stages : []
    if (stages.length === 0) {
      if (live.playBtn) {
        live.playBtn.className = 'small primary'
        live.playBtn.textContent = '▶ Play Preview'
        live.playBtn.disabled = true
      }
      return
    }
    if (this.stageIndex >= stages.length) this.stageIndex = Math.max(0, stages.length - 1)
    const stage = stages[this.stageIndex]

    if (live.playBtn) {
      live.playBtn.className = `small${this.playing ? ' danger' : ' primary'}`
      live.playBtn.textContent = this.playing ? '■ Stop Preview' : '▶ Play Preview'
      live.playBtn.disabled = false
    }

    for (const item of live.stagePills) {
      item.el.classList.toggle('active', item.index === this.stageIndex)
    }
    if (live.moveLeftBtn) live.moveLeftBtn.disabled = this.stageIndex <= 0
    if (live.moveRightBtn) live.moveRightBtn.disabled = this.stageIndex >= stages.length - 1

    const rep = repeatStageOf(stage)
    const repTarget = rep > 0 ? stages[rep - 1] : null
    const displayStage = rep > 0
      ? (this.playing && isPlainObject(repTarget) && !(repeatStageOf(repTarget) > 0) ? repTarget : null)
      : stage

    if (live.repeatNotice) {
      if (rep > 0 && (!this.playing || !displayStage)) {
        live.repeatNotice.hidden = false
        live.repeatNotice.textContent = `Repeats Stage #${rep} (${safeText(stage?.['repeat-times'], '1')}×). Clear repeat-stage to edit a custom grid.`
      } else {
        live.repeatNotice.hidden = true
      }
    }
    if (live.gridTools) {
      live.gridTools.hidden = rep > 0 && !this.playing
    }
    if (live.chest) {
      live.chest.hidden = !displayStage
    }

    if (isPlainObject(displayStage) && live.slotCells) {
      const air = symbolRoles(anim).air
      const normalizedGrid = normalizeStageGrid(displayStage, live.rows, air)
      const winSet = new Set(Array.isArray(displayStage['reward-slots']) ? displayStage['reward-slots'] : [])
      const chestTitle = previewInventoryTitle(
        stage,
        rep > 0 ? displayStage : null,
        anim,
        live.activeId,
        this.stageIndex,
        stages.length,
      )

      if (live.chestTitleWrap && live.lastTitle !== chestTitle) {
        live.lastTitle = chestTitle
        renderMcTextCanvas(live.chestTitleWrap, renderEnv.text, chestTitle, { scale: 2, color: '#3f3f3f', shadow: false })
      }

      for (let i = 0; i < live.slotCells.length; i++) {
        const cell = live.slotCells[i]
        const sym = normalizedGrid[cell.r][cell.c]
        const coord = `${cell.r + 1},${cell.c + 1}`
        const isWin = winSet.has(coord)
        const previewItem = sym === air ? null : previewItemForSymbol(sym, anim)
        const bg = sym === air ? '#8b8b8b' : (previewItem ? '#8b8b8b' : colorForSymbol(sym, anim))
        const hasIcon = Boolean(previewItem)

        if (cell.isWin !== isWin) {
          cell.el.classList.toggle('win-slot', isWin)
          cell.isWin = isWin
        }
        if (cell.bg !== bg) {
          cell.el.style.background = bg
          cell.bg = bg
        }
        if (cell.sym !== sym || cell.hasIcon !== hasIcon) {
          cell.sym = sym
          cell.hasIcon = hasIcon
          if (sym === air) {
            cell.iconHost.hidden = true
            cell.symEl.hidden = true
          } else if (!previewItem) {
            cell.iconHost.hidden = true
            cell.symEl.hidden = false
            cell.symEl.className = ''
            cell.symEl.textContent = sym
          } else {
            cell.iconHost.hidden = false
            cell.symEl.hidden = false
            cell.symEl.className = 'mc-slot-sym'
            cell.symEl.textContent = sym
            this.applySlotIcon(live, cell, sym, previewItem)
          }
        }
        const title = `Row ${cell.r + 1}, Col ${cell.c + 1} (${sym})${isWin ? ' [WINNING SLOT]' : ''}`
        if (cell.title !== title) {
          cell.el.title = title
          cell.title = title
        }
      }
    }

    if (syncForm && live.stageFormHost && live.formStageIndex !== this.stageIndex) {
      live.formStageIndex = this.stageIndex
      const targetIdx = this.stageIndex
      live.stageFormHost.replaceChildren(renderObjectForm({
        schema: this.schema,
        typeName: 'AnimationStage',
        value: stage,
        readOnly: live.readOnly,
        ctx: { store: this.store, info: this.getInfo(), schema: this.schema, activeAnimationId: live.activeId },
        pathPrefix: `animation.stages[${targetIdx}]`,
        excludeKeys: ['grid'],
        onChange: (nextStage) => {
          this.stopPlayback()
          this.stageIndex = targetIdx
          this.store.mutateActive((a) => {
            if (!Array.isArray(a.stages) || !isPlainObject(a.stages[targetIdx])) return
            a.stages[targetIdx] = { ...nextStage, grid: a.stages[targetIdx].grid }
          })
        },
      }))
    }
  }

  paletteButton(sym, label, anim) {
    const cleanSym = safeText(sym)
    const cleanLabel = safeText(label)
    const item = previewItemForSymbol(cleanSym, anim)
    return el('button', {
      class: `palette-btn${this.brush === cleanSym ? ' active' : ''}`,
      onClick: () => this.selectBrush(cleanSym),
    },
      item
        ? el('span', { class: 'palette-chip', style: 'background:#313643' }, renderItemIcon(item, 1.25, { contain: true }))
        : el('span', { class: 'palette-chip', style: `background:${colorForSymbol(cleanSym, anim)}` }, cleanSym),
      el('span', { style: 'font-size:12px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap' }, `${cleanSym} · ${cleanLabel}`),
    )
  }

  togglePlay(animOrId) {
    if (this.playing) {
      this.stopPlayback()
      this.syncLiveView({ syncForm: true })
      return
    }
    const animId = typeof animOrId === 'string'
      ? animOrId
      : (this.store.active.kind === 'animation' ? this.store.active.id : null)
    const fallbackAnim = typeof animOrId === 'object' ? animOrId : null
    const anim = getAnim(this.store, animId) || fallbackAnim
    const stages = Array.isArray(anim?.stages) ? anim.stages : []
    if (stages.length === 0) return

    this.playing = true
    const step = () => {
      if (!this.playing) return
      if (this.live?.root && this.live.root.isConnected === false) {
        this.stopPlayback()
        return
      }
      const currentAnim = getAnim(this.store, animId) || anim
      const currentStages = Array.isArray(currentAnim?.stages) ? currentAnim.stages : []
      if (currentStages.length === 0) {
        this.stopPlayback()
        this.syncLiveView({ syncForm: true })
        return
      }
      if (this.stageIndex >= currentStages.length) this.stageIndex = 0
      const st = currentStages[this.stageIndex]
      const stay = st?.['stay-ticks']
      const defTicks = currentAnim['default-frame-ticks']
      const ticks = Math.max(2, typeof stay === 'number' && Number.isFinite(stay) && stay > 0 ? stay : (typeof defTicks === 'number' && Number.isFinite(defTicks) ? defTicks : 4))
      this.syncLiveView({ syncForm: false })
      this.playTimer = setTimeout(() => {
        if (!this.playing) return
        const rawLatest = (getAnim(this.store, animId) || currentAnim)?.stages
        const latestStages = Array.isArray(rawLatest) ? rawLatest : currentStages
        this.stageIndex = latestStages.length > 0 ? (this.stageIndex + 1) % latestStages.length : 0
        step()
      }, ticks * 50)
    }
    step()
  }

  async createAnimation() {
    this.onCommitFields?.()
    const session = this.getSessionToken?.() ?? null
    const raw = await promptModal({
      title: 'Create New Animation',
      message: 'Choose a lowercase animation ID (letters, digits, - or _).',
      initialValue: 'my-anim',
      placeholder: 'my-anim',
      confirmText: 'Create',
      validate: (v) => {
        const id = v.toLowerCase()
        if (!isSafeId(id)) return 'Invalid animation ID. Use lowercase letters, digits, - or _ (reserved names are not allowed).'
        if (Object.hasOwn(this.store.animations, id)) return `Animation '${id}' already exists.`
        if (this.isReservedId?.('animation', id)) return `Animation '${id}' exists on the server but failed to load.`
        return null
      },
    })
    if (!raw) return
    if (session && this.isSessionCurrent && !this.isSessionCurrent(session)) return
    const id = raw.toLowerCase()
    if (!isSafeId(id) || Object.hasOwn(this.store.animations, id) || this.isReservedId?.('animation', id)) return
    this.stopPlayback()
    this.stageIndex = 0
    this.store.setAnimation(id, starterAnimation(), { source: 'create' })
    this.store.select('animation', id)
    this.onToast?.(`Created animation '${id}'`)
  }

  async duplicateAnimation(id) {
    this.onCommitFields?.()
    const session = this.getSessionToken?.() ?? null
    const raw = await promptModal({
      title: `Duplicate '${id}'`,
      message: 'Choose a lowercase ID for the duplicated animation (great for custom per-crate variants like vip-csgo).',
      initialValue: `${id}_copy`,
      placeholder: `${id}_copy`,
      confirmText: 'Duplicate',
      validate: (v) => {
        const nextId = v.toLowerCase()
        if (!isSafeId(nextId)) return 'Invalid animation ID. Use lowercase letters, digits, - or _ (reserved names are not allowed).'
        if (Object.hasOwn(this.store.animations, nextId)) return `Animation '${nextId}' already exists.`
        if (this.isReservedId?.('animation', nextId)) return `Animation '${nextId}' exists on the server but failed to load.`
        return null
      },
    })
    if (!raw) return
    if (session && this.isSessionCurrent && !this.isSessionCurrent(session)) return
    const nextId = raw.toLowerCase()
    if (!isSafeId(nextId) || Object.hasOwn(this.store.animations, nextId) || this.isReservedId?.('animation', nextId)) return
    if (!isSafeKey(id) || !Object.hasOwn(this.store.animations, id)) return
    this.stopPlayback()
    this.stageIndex = 0
    this.store.setAnimation(nextId, structuredClone(this.store.animations[id]), { source: 'duplicate' })
    this.store.select('animation', nextId)
    this.onToast?.(`Duplicated animation as '${nextId}'`)
  }
}
