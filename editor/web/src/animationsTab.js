// Interactive 9xN custom stage-based animation editor with live Minecraft item icons,
// drag-painting, right-click erasing, stage reordering, quick grid tools, and live playback preview.

import { el, renderObjectForm } from './form.js'
import { confirmModal, promptModal } from './modal.js'
import { renderEnv, renderItemCanvas, renderItemIcon } from './renderer.js'
import { defaultObject, starterAnimation } from './schema.js'
import { renderMcTextCanvas } from './shared/textpreview.js'

const ID_RE = /^[a-z0-9_-]{1,64}$/

const BUILTIN_ENGINE_META = {
  OPEN_CHEST: { key: 'open-chest', typeName: 'OpenChestConfig', title: 'Open Chest Settings', desc: 'World-space chest lid opening with rising floating reward items.' },
  ROULETTE: { key: 'roulette', typeName: 'RouletteConfig', title: 'Roulette Settings', desc: 'Cycling border panes with a spinning reward in the center slot.' },
  CSGO: { key: 'csgo', typeName: 'CsgoConfig', title: 'CS:GO Reel Settings', desc: 'Horizontal scrolling reward reel across row 2 with winner indicators.' },
  SLOT_MACHINE: { key: 'slot-machine', typeName: 'SlotMachineConfig', title: 'Slot Machine Settings', desc: 'Three-reel vertical spinner locking in sequentially.' },
  MATCH: { key: 'match', typeName: 'MatchConfig', title: 'Match Scratch-Card Settings', desc: 'Interactive tile-matching grid where matching tiles wins.' },
  CHOOSE: { key: 'choose', typeName: 'ChooseConfig', title: 'Choose Reward Settings', desc: 'Pick-your-own reward GUI displaying eligible rewards directly.' },
  MENU: { key: 'menu', typeName: 'MenuAnimConfig', title: 'Menu Reveal Settings', desc: 'Instant chest menu revealing rolled rewards at once.' },
  ENCLOSE: { key: 'enclose', typeName: 'EncloseConfig', title: 'Enclose Settings', desc: 'Progressively closes outer slots inward until final reward(s) remain.' },
  DISCOVER: { key: 'discover', typeName: 'DiscoverConfig', title: 'Discover Settings', desc: 'Interactive pick-your-chests animation revealing selected rewards.' },
  DISCOVER_EULA: { key: 'discover', typeName: 'DiscoverConfig', title: 'Discover (EULA) Settings', desc: 'Interactive pick-your-chests animation hiding unselected slots on reveal.' },
  EXTENSION: { key: null, typeName: null, title: 'Extension Animation', desc: 'Delegates to a code extension animation (namespace:name) with optional settings.' },
}
const BUILTIN_SECTION_KEYS = ['extension', 'settings', 'open-chest', 'roulette', 'csgo', 'slot-machine', 'match', 'choose', 'menu', 'enclose', 'discover']

const ROLE_COLORS = {
  air: '#555a66',
  reward: '#e2b453',
  'random-filler': '#607d8b',
  'closed-select': '#5fc27b',
  'open-select': '#4dd0e1',
  'reveal-reward': '#ff9800',
  'selected-reward': '#f06292',
  'next-stage': '#5b9dff',
}

const ROLE_PREVIEW_ITEMS = {
  reward: { material: 'diamond' },
  'closed-select': { material: 'ender_chest' },
  'open-select': { material: 'chest' },
  'reveal-reward': { material: 'nether_star' },
  'selected-reward': { material: 'emerald' },
  'next-stage': { material: 'arrow' },
}

function symbolRoles(anim) {
  const s = anim?.symbols ?? {}
  return {
    air: s.air ?? 'A',
    reward: s.reward ?? 'R',
    'random-filler': s['random-filler'] ?? 'RF',
    'closed-select': s['closed-select'] ?? 'RS',
    'open-select': s['open-select'] ?? 'OS',
    'reveal-reward': s['reveal-reward'] ?? 'RR',
    'selected-reward': s['selected-reward'] ?? 'SR',
    'next-stage': s['next-stage'] ?? 'NS',
  }
}

function roleForSymbol(sym, anim) {
  const roles = symbolRoles(anim)
  for (const [role, code] of Object.entries(roles)) {
    if (sym === code) return role
  }
  return null
}

function colorForSymbol(sym, anim) {
  const role = roleForSymbol(sym, anim)
  if (role && ROLE_COLORS[role]) return ROLE_COLORS[role]
  const rewardSym = symbolRoles(anim).reward
  if (sym.startsWith(rewardSym) && sym.length > rewardSym.length) return '#c89bff'
  const mat = String(anim?.fillers?.[sym]?.material ?? '').toLowerCase()
  if (mat.includes('purple')) return '#8e44ad'
  if (mat.includes('magenta')) return '#c2185b'
  if (mat.includes('red')) return '#c62828'
  if (mat.includes('blue') || mat.includes('cyan')) return '#1976d2'
  if (mat.includes('lime') || mat.includes('green')) return '#2e7d32'
  if (mat.includes('yellow') || mat.includes('gold')) return '#f9a825'
  if (mat.includes('orange')) return '#ef6c00'
  if (mat.includes('black')) return '#22252c'
  if (mat.includes('white')) return '#cfd8dc'
  return '#5c6bc0'
}

function previewItemForSymbol(sym, anim) {
  if (anim?.fillers?.[sym]) return anim.fillers[sym]
  const role = roleForSymbol(sym, anim)
  if (role === 'closed-select' && anim?.['closed-select-item']) return anim['closed-select-item']
  if (role === 'reveal-reward' && anim?.['reveal-item']) return anim['reveal-item']
  if (role === 'next-stage' && anim?.['next-stage-item']) return anim['next-stage-item']
  if (role && ROLE_PREVIEW_ITEMS[role]) return ROLE_PREVIEW_ITEMS[role]
  const rewardSym = symbolRoles(anim).reward
  if (sym.startsWith(rewardSym) && sym.length > rewardSym.length) return { material: 'gold_ingot' }
  return null
}

function normalizeStageGrid(stage, rows, air) {
  return Array.from({ length: rows }, (_, r) => {
    const line = stage?.grid?.[r] ?? Array(9).fill(air).join(',')
    const cols = String(line).split(',').map((s) => s.trim())
    while (cols.length < 9) cols.push(air)
    return cols.slice(0, 9)
  })
}

function previewInventoryTitle(stage, repeatTarget, anim, activeId, stageIndex, totalStages) {
  const custom = stage?.['inventory-title']
    ?? (repeatTarget ? repeatTarget['inventory-title'] : null)
    ?? anim?.['inventory-title']
    ?? null
  if (custom === null || custom === undefined) {
    const rep = Number(stage?.['repeat-stage'] ?? 0)
    return rep > 0
      ? `Stage ${stageIndex + 1} (↺#${rep}) · ${activeId}`
      : `Stage ${stageIndex + 1} · ${activeId}`
  }
  return String(custom)
    .replaceAll('%crate%', activeId)
    .replaceAll('%cratename%', activeId)
    .replaceAll('%crate_id%', activeId)
    .replaceAll('%player%', 'Player')
    .replaceAll('%name%', 'Player')
    .replaceAll('%stage%', String(stageIndex + 1))
    .replaceAll('%stages%', String(totalStages))
}

export class AnimationsTab {
  constructor({ schema, store, getInfo, onDeleteRemote, onToast }) {
    this.schema = schema
    this.store = store
    this.getInfo = getInfo
    this.onDeleteRemote = onDeleteRemote
    this.onToast = onToast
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
    this.stopPlayback()
    const m = String(path ?? '').match(/^stages\[(\d+)\]/)
    if (m) {
      const idx = Number(m[1])
      const stages = this.store.activeDocument()?.stages ?? []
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
    const animId = this.live?.activeId ?? (this.store.active.kind === 'animation' ? this.store.active.id : null)
    const stages = animId ? (this.store.animations[animId]?.stages ?? []) : []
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
    const anim = this.store.animations[activeId]
    const stage = anim?.stages?.[this.stageIndex]
    if (!anim || !stage || Number(stage['repeat-stage'] ?? 0) > 0) return
    const rows = Math.max(1, Math.min(6, Math.floor((anim['inventory-size'] ?? 27) / 9)))
    const air = anim.symbols?.air || 'A'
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
        const list = new Set(st['reward-slots'] ?? [])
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
    const anim = activeId ? this.store.animations[activeId] : null
    const animType = String(anim?.type ?? 'STAGES').toUpperCase()
    const engineMeta = BUILTIN_ENGINE_META[animType] ?? null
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
      const t = String(a?.type ?? 'STAGES').toUpperCase()
      const metaText = t === 'STAGES'
        ? `${a?.['inventory-size'] ?? 27} slots · ${(a?.stages ?? []).length} stages`
        : t === 'EXTENSION'
          ? (a?.extension ? `ext: ${a.extension}` : 'extension animation')
          : `${t.toLowerCase().replaceAll('_', '-')} engine`
      const tagLabel = t === 'STAGES' ? 'STAGES' : (t === 'EXTENSION' ? 'EXT' : 'ENGINE')
      body.append(el('button', {
        class: `doc-row${active ? ' active' : ''}`,
        onClick: () => { this.stopPlayback(); this.stageIndex = 0; this.store.select('animation', id) },
      },
        el('div', { style: 'min-width:0;flex:1' },
          el('div', { style: 'font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap' }, id, dirty ? el('span', { class: 'dirty' }, ' •') : ''),
          el('div', { class: 'meta' }, metaText),
        ),
        el('span', { class: `tag${t === 'STAGES' ? ' accent' : ''}` }, tagLabel),
      ))
    }

    if (anim) {
      if (this.store.active.kind !== 'animation' || this.store.active.id !== activeId) {
        this.store.active = { kind: 'animation', id: activeId }
      }
      if (!engineMeta) {
        body.append(el('div', { class: 'side-head', style: 'margin:8px -8px 4px;border-top:1px solid var(--line)' }, el('h3', {}, 'Symbol Brush')))
        const palette = el('div', { class: 'palette' })
        const syms = anim.symbols ?? {}
        const builtins = [
          [syms.air || 'A', 'Empty (Air)'],
          [syms['random-reward'] || 'R', 'Random Reward'],
          ...(syms['reward-symbols'] ?? ['R1']).map((s) => [s, 'Persistent Reward']),
          [syms['random-filler'] || 'RF', 'Random Filler'],
          [syms['select-reward'] || 'RS', 'Select Mystery'],
          [syms['open-selected-reward'] || 'OS', 'Open Selected'],
          [syms['reveal-reward'] || 'RR', 'Reveal Click'],
          [syms['selected-reveal-reward'] || 'SR', 'Revealed Slot'],
          [syms['next-stage'] || 'NS', 'Next Stage Button'],
        ]
        for (const [sym, label] of builtins) {
          const btn = this.paletteButton(sym, label, anim)
          paletteButtons.push({ sym, el: btn })
          palette.append(btn)
        }
        for (const [sym, item] of Object.entries(anim.fillers ?? {})) {
          const btn = this.paletteButton(sym, item?.material || 'filler', anim)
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
            const ok = await confirmModal({
              title: `Delete animation '${activeId}'?`,
              message: `This removes animations/${activeId}.yml (provided engine ids fall back to config.yml defaults and can be restored with /xalicrates animations reset).`,
              confirmText: 'Delete Animation',
              danger: true,
            })
            if (!ok) return
            this.stopPlayback()
            await this.onDeleteRemote?.('animation', activeId)
            this.store.deleteAnimation(activeId)
            this.onToast?.(`Deleted animation '${activeId}'`)
          },
        }, 'Delete')
      : null
    const duplicateBtn = !readOnly
      ? el('button', { class: 'small', onClick: () => this.duplicateAnimation(activeId, anim) }, 'Duplicate')
      : null

    if (engineMeta) {
      this.live = null
      center.append(el('div', { style: 'display:flex;align-items:center;gap:10px;flex-wrap:wrap' },
        el('div', {},
          el('div', { style: 'font-size:18px;font-weight:700' }, activeId),
          el('div', { class: 'muted mono', style: 'font-size:12px' }, `animations/${activeId}.yml · ${engineMeta.desc}`),
        ),
        el('div', { style: 'flex:1' }),
        duplicateBtn,
        deleteBtn,
      ))

      const headerKeys = animType === 'EXTENSION' ? ['type', 'inventory-title', 'extension', 'settings'] : ['type', 'inventory-title']
      center.append(el('div', { class: 'card' },
        el('div', { class: 'card-head' }, el('h3', {}, animType === 'EXTENSION' ? 'Extension Animation' : 'Animation Engine & Title')),
        renderObjectForm({
          schema: this.schema,
          typeName: 'AnimationConfig',
          value: anim,
          readOnly,
          ctx: animCtx,
          onlyKeys: headerKeys,
          onChange: (next) => mutate((a) => {
            const nextType = String(next.type ?? 'STAGES').toUpperCase()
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
            } else if (BUILTIN_ENGINE_META[nextType]?.key) {
              const m = BUILTIN_ENGINE_META[nextType]
              if (!a[m.key]) a[m.key] = defaultObject(this.schema, m.typeName)
            }
          }),
        }),
      ))

      if (engineMeta.key && engineMeta.typeName) {
        center.append(el('div', { class: 'card' },
          el('div', { class: 'card-head' }, el('h3', {}, engineMeta.title)),
          renderObjectForm({
            schema: this.schema,
            typeName: engineMeta.typeName,
            value: anim[engineMeta.key] ?? defaultObject(this.schema, engineMeta.typeName),
            readOnly,
            ctx: animCtx,
            onChange: (nextCfg) => mutate((a) => { a[engineMeta.key] = nextCfg }),
          }),
        ))
      }

      root.append(center)
      return root
    }

    const stages = anim.stages ?? []
    if (this.stageIndex >= stages.length) this.stageIndex = Math.max(0, stages.length - 1)
    const rows = Math.max(1, Math.min(6, Math.floor((anim['inventory-size'] ?? 27) / 9)))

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
      const rep = st?.['repeat-stage'] > 0 ? ` ↺${st['repeat-stage']}×${st['repeat-times'] ?? 1}` : ''
      const pill = el('button', {
        class: `stage-pill${i === this.stageIndex ? ' active' : ''}`,
        onClick: () => this.selectStage(i),
      }, `Stage ${i + 1}${rep}`)
      stagePills.push(pill)
      strip.append(pill)
    })

    let moveLeftBtn = null
    let moveRightBtn = null
    if (!readOnly) {
      strip.append(el('button', {
        class: 'small',
        onClick: () => {
          this.stopPlayback()
          const currentAnim = this.store.animations[activeId]
          if (!currentAnim) return
          const currentRows = Math.max(1, Math.floor((currentAnim['inventory-size'] ?? 27) / 9))
          const air = currentAnim.symbols?.air || 'A'
          const blankRow = Array(9).fill(air).join(',')
          this.stageIndex = (currentAnim.stages ?? []).length
          mutate((a) => {
            a.stages = a.stages ?? []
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
            const idx = this.stageIndex
            const count = this.store.animations[activeId]?.stages?.length ?? 0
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
            const idx = this.stageIndex
            const curStage = this.store.animations[activeId]?.stages?.[idx]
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
              const idx = this.stageIndex
              const count = this.store.animations[activeId]?.stages?.length ?? 0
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
              const currentAnim = this.store.animations[activeId]
              const st = currentAnim?.stages?.[this.stageIndex]
              if (!currentAnim || !st) return
              const currentRows = Math.max(1, Math.min(6, Math.floor((currentAnim['inventory-size'] ?? 27) / 9)))
              const air = currentAnim.symbols?.air || 'A'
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
              const currentAnim = this.store.animations[activeId]
              if (!currentAnim?.stages?.[this.stageIndex]) return
              const currentRows = Math.max(1, Math.min(6, Math.floor((currentAnim['inventory-size'] ?? 27) / 9)))
              const air = currentAnim.symbols?.air || 'A'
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

      chestTitleWrap = el('span', { class: 'mc-canvas-wrap' })
      chest = el('div', { class: 'mc-chest' },
        el('div', { class: 'mc-chest-title' }, chestTitleWrap),
      )
      const gridEl = el('div', { class: 'mc-grid' })
      slotCells = []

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
              const currentAnim = this.store.animations[activeId]
              if (!currentAnim) return
              const air = currentAnim.symbols?.air || 'A'
              const chosen = e.button === 2 ? air : this.brush
              if (!e.shiftKey) this.paintSym = chosen
              this.paintSlot(activeId, r, c, chosen, e.shiftKey, readOnly)
            },
            onPointerenter: () => {
              if (this.paintSym !== null) this.paintSlot(activeId, r, c, this.paintSym, false, readOnly)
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
        const nextType = String(a.type ?? 'STAGES').toUpperCase()
        const m = BUILTIN_ENGINE_META[nextType]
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
    const air = anim.symbols?.air || 'A'
    const seen = new Set()
    for (const st of anim.stages ?? []) {
      for (const line of st?.grid ?? []) {
        for (const raw of String(line).split(',')) {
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
    const anim = this.store.animations[live.activeId]
    if (!anim) return
    const stages = anim.stages ?? []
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

    for (let i = 0; i < live.stagePills.length; i++) {
      live.stagePills[i].classList.toggle('active', i === this.stageIndex)
    }
    if (live.moveLeftBtn) live.moveLeftBtn.disabled = this.stageIndex <= 0
    if (live.moveRightBtn) live.moveRightBtn.disabled = this.stageIndex >= stages.length - 1

    const rep = Number(stage?.['repeat-stage'] ?? 0)
    const repTarget = rep > 0 ? stages[rep - 1] : null
    const displayStage = rep > 0
      ? (this.playing && repTarget && !(Number(repTarget?.['repeat-stage'] ?? 0) > 0) ? repTarget : null)
      : stage

    if (live.repeatNotice) {
      if (rep > 0 && (!this.playing || !displayStage)) {
        live.repeatNotice.hidden = false
        live.repeatNotice.textContent = `Repeats Stage #${rep} (${stage['repeat-times'] ?? 1}×). Clear repeat-stage to edit a custom grid.`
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

    if (displayStage && live.slotCells) {
      const air = anim.symbols?.air || 'A'
      const normalizedGrid = normalizeStageGrid(displayStage, live.rows, air)
      const winSet = new Set(displayStage['reward-slots'] ?? [])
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
        excludeKeys: ['grid'],
        onChange: (nextStage) => {
          this.stopPlayback()
          this.stageIndex = targetIdx
          this.store.mutateActive((a) => {
            if (!a.stages?.[targetIdx]) return
            a.stages[targetIdx] = { ...nextStage, grid: a.stages[targetIdx].grid }
          })
        },
      }))
    }
  }

  paletteButton(sym, label, anim) {
    const item = previewItemForSymbol(sym, anim)
    return el('button', {
      class: `palette-btn${this.brush === sym ? ' active' : ''}`,
      onClick: () => this.selectBrush(sym),
    },
      item
        ? el('span', { class: 'palette-chip', style: 'background:#313643' }, renderItemIcon(item, 1.25, { contain: true }))
        : el('span', { class: 'palette-chip', style: `background:${colorForSymbol(sym, anim)}` }, sym),
      el('span', { style: 'font-size:12px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap' }, `${sym} · ${label}`),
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
    const anim = (animId && this.store.animations[animId]) || fallbackAnim
    const stages = anim?.stages ?? []
    if (stages.length === 0) return

    this.playing = true
    const step = () => {
      if (!this.playing) return
      if (this.live?.root && this.live.root.isConnected === false) {
        this.stopPlayback()
        return
      }
      const currentAnim = (animId && this.store.animations[animId]) || anim
      const currentStages = currentAnim?.stages ?? []
      if (currentStages.length === 0) {
        this.stopPlayback()
        this.syncLiveView({ syncForm: true })
        return
      }
      if (this.stageIndex >= currentStages.length) this.stageIndex = 0
      const st = currentStages[this.stageIndex]
      const ticks = Math.max(2, st?.['stay-ticks'] > 0 ? st['stay-ticks'] : (currentAnim['default-frame-ticks'] ?? 4))
      this.syncLiveView({ syncForm: false })
      this.playTimer = setTimeout(() => {
        if (!this.playing) return
        const latestStages = ((animId && this.store.animations[animId]) || currentAnim)?.stages ?? currentStages
        this.stageIndex = latestStages.length > 0 ? (this.stageIndex + 1) % latestStages.length : 0
        step()
      }, ticks * 50)
    }
    step()
  }

  async createAnimation() {
    const raw = await promptModal({
      title: 'Create New Animation',
      message: 'Choose a lowercase animation ID (letters, digits, - or _).',
      initialValue: 'my-anim',
      placeholder: 'my-anim',
      confirmText: 'Create',
      validate: (v) => {
        const id = v.toLowerCase()
        if (!ID_RE.test(id)) return 'Invalid animation ID. Use lowercase letters, digits, - or _.'
        if (this.store.animations[id]) return `Animation '${id}' already exists.`
        return null
      },
    })
    if (!raw) return
    const id = raw.toLowerCase()
    this.stopPlayback()
    this.stageIndex = 0
    this.store.setAnimation(id, starterAnimation())
    this.store.select('animation', id)
    this.onToast?.(`Created animation '${id}'`)
  }

  async duplicateAnimation(id, anim) {
    const raw = await promptModal({
      title: `Duplicate '${id}'`,
      message: 'Choose a lowercase ID for the duplicated animation (great for custom per-crate variants like vip-csgo).',
      initialValue: `${id}_copy`,
      placeholder: `${id}_copy`,
      confirmText: 'Duplicate',
      validate: (v) => {
        const nextId = v.toLowerCase()
        if (!ID_RE.test(nextId)) return 'Invalid animation ID. Use lowercase letters, digits, - or _.'
        if (this.store.animations[nextId]) return `Animation '${nextId}' already exists.`
        return null
      },
    })
    if (!raw) return
    const nextId = raw.toLowerCase()
    this.stopPlayback()
    this.stageIndex = 0
    this.store.setAnimation(nextId, structuredClone(anim))
    this.store.select('animation', nextId)
    this.onToast?.(`Duplicated animation as '${nextId}'`)
  }
}
