// Pure metadata, symbol-role, grid-normalization, and title-preview helpers for XaliCrates animations.

import { isPlainObject, safeText } from './shared/util.js'

export const BUILTIN_ENGINE_META = {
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

export const BUILTIN_SECTION_KEYS = ['extension', 'settings', 'open-chest', 'roulette', 'csgo', 'slot-machine', 'match', 'choose', 'menu', 'enclose', 'discover']

const ROLE_COLORS = {
  air: '#555a66',
  'random-reward': '#e2b453',
  'random-filler': '#607d8b',
  'select-reward': '#5fc27b',
  'open-selected-reward': '#4dd0e1',
  'reveal-reward': '#ff9800',
  'selected-reveal-reward': '#f06292',
  'next-stage': '#5b9dff',
}

const ROLE_PREVIEW_ITEMS = {
  'random-reward': { material: 'diamond' },
  'select-reward': { material: 'ender_chest' },
  'open-selected-reward': { material: 'chest' },
  'reveal-reward': { material: 'nether_star' },
  'selected-reveal-reward': { material: 'emerald' },
  'next-stage': { material: 'arrow' },
}

function cleanSymbol(value, fallback) {
  return typeof value === 'string' && value.trim() ? value.trim() : fallback
}

export function stageRows(anim) {
  const size = anim?.['inventory-size']
  const count = typeof size === 'number' && Number.isFinite(size) ? size : 27
  return Math.max(1, Math.min(6, Math.floor(count / 9)))
}

export function repeatStageOf(stage) {
  const raw = stage?.['repeat-stage']
  return typeof raw === 'number' && Number.isFinite(raw) ? raw : 0
}

export function symbolRoles(anim) {
  const s = isPlainObject(anim?.symbols) ? anim.symbols : {}
  return {
    air: cleanSymbol(s.air, 'A'),
    'random-reward': cleanSymbol(s['random-reward'], 'R'),
    'random-filler': cleanSymbol(s['random-filler'], 'RF'),
    'select-reward': cleanSymbol(s['select-reward'], 'RS'),
    'open-selected-reward': cleanSymbol(s['open-selected-reward'], 'OS'),
    'reveal-reward': cleanSymbol(s['reveal-reward'], 'RR'),
    'selected-reveal-reward': cleanSymbol(s['selected-reveal-reward'], 'SR'),
    'next-stage': cleanSymbol(s['next-stage'], 'NS'),
  }
}

export function isPersistentRewardSymbol(sym, anim) {
  if (typeof sym !== 'string' || !sym) return false
  const list = anim?.symbols?.['reward-symbols']
  if (Array.isArray(list) && list.includes(sym)) return true
  const rewardSym = symbolRoles(anim)['random-reward']
  return sym.startsWith(rewardSym) && sym.length > rewardSym.length
}

export function roleForSymbol(sym, anim) {
  if (typeof sym !== 'string') return null
  const roles = symbolRoles(anim)
  for (const [role, code] of Object.entries(roles)) {
    if (sym === code) return role
  }
  return null
}

export function colorForSymbol(sym, anim) {
  const role = roleForSymbol(sym, anim)
  if (role && Object.hasOwn(ROLE_COLORS, role)) return ROLE_COLORS[role]
  if (isPersistentRewardSymbol(sym, anim)) return '#c89bff'
  const filler = isPlainObject(anim?.fillers) && Object.hasOwn(anim.fillers, sym) ? anim.fillers[sym] : null
  const mat = safeText(filler?.material).toLowerCase()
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

export function previewItemForSymbol(sym, anim) {
  if (typeof sym === 'string' && isPlainObject(anim?.fillers) && Object.hasOwn(anim.fillers, sym) && isPlainObject(anim.fillers[sym])) {
    return anim.fillers[sym]
  }
  const role = roleForSymbol(sym, anim)
  if (role === 'select-reward') {
    if (isPlainObject(anim?.['closed-select-item'])) return anim['closed-select-item']
    if (isPlainObject(anim?.['selected-item'])) return anim['selected-item']
  }
  if (role === 'open-selected-reward' && isPlainObject(anim?.['opened-selected-item']?.item) && typeof anim['opened-selected-item'].item.material === 'string' && anim['opened-selected-item'].item.material) {
    return anim['opened-selected-item'].item
  }
  if (role === 'reveal-reward' && isPlainObject(anim?.['reveal-item'])) return anim['reveal-item']
  if (role === 'selected-reveal-reward' && isPlainObject(anim?.['selected-item'])) return anim['selected-item']
  if (role === 'next-stage' && isPlainObject(anim?.['next-stage-item'])) return anim['next-stage-item']
  if (role && Object.hasOwn(ROLE_PREVIEW_ITEMS, role)) return ROLE_PREVIEW_ITEMS[role]
  if (isPersistentRewardSymbol(sym, anim)) return { material: 'gold_ingot' }
  return null
}

export function normalizeStageGrid(stage, rows, air) {
  const rawGrid = Array.isArray(stage?.grid) ? stage.grid : []
  const blankLine = Array(9).fill(air).join(',')
  return Array.from({ length: rows }, (_, r) => {
    const line = typeof rawGrid[r] === 'string' ? rawGrid[r] : blankLine
    const cols = line.split(',').map((s) => s.trim())
    while (cols.length < 9) cols.push(air)
    return cols.slice(0, 9)
  })
}

export function previewInventoryTitle(stage, repeatTarget, anim, activeId, stageIndex, totalStages) {
  const custom = typeof stage?.['inventory-title'] === 'string'
    ? stage['inventory-title']
    : typeof repeatTarget?.['inventory-title'] === 'string'
      ? repeatTarget['inventory-title']
      : typeof anim?.['inventory-title'] === 'string'
        ? anim['inventory-title']
        : null
  if (custom === null) {
    const rep = repeatStageOf(stage)
    return rep > 0
      ? `Stage ${stageIndex + 1} (↺#${rep}) · ${activeId}`
      : `Stage ${stageIndex + 1} · ${activeId}`
  }
  return custom
    .replaceAll('%crate%', activeId)
    .replaceAll('%cratename%', activeId)
    .replaceAll('%crate_id%', activeId)
    .replaceAll('%player%', 'Player')
    .replaceAll('%name%', 'Player')
    .replaceAll('%stage%', String(stageIndex + 1))
    .replaceAll('%stages%', String(totalStages))
}
