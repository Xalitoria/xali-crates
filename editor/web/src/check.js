// Client-side validation mirroring mc.xalitoria.crates.paper.data.model.Validation.

export const ID_PATTERN = /^[a-z0-9_-]{1,64}$/
const DURATION_PART = /^\s*(?:\d+\s*(?:ms|s|m|h|d)\s*)+$/i
const HEX_COLOR = /^#?[0-9a-f]{6}$/i

export function isValidDuration(text) {
  if (!text || typeof text !== 'string') return false
  const t = text.trim()
  return t === '0' || DURATION_PART.test(t)
}

/** Computes probability percentage (0..100) for every reward in a crate. */
export function rewardProbabilities(crate) {
  const rewards = crate?.rewards ?? {}
  let totalWeight = 0
  for (const r of Object.values(rewards)) {
    const w = Number(r?.weight ?? 10)
    if (!r?.['fallback-only'] && !r?.guaranteed && Number.isFinite(w) && w > 0) {
      totalWeight += w
    }
  }
  const out = {}
  for (const [id, r] of Object.entries(rewards)) {
    const w = Number(r?.weight ?? 10)
    if (r?.guaranteed) out[id] = 100
    else if (r?.['fallback-only'] || !Number.isFinite(w) || w <= 0 || totalWeight <= 0) out[id] = 0
    else out[id] = (w / totalWeight) * 100
  }
  return { totalWeight, percentages: out }
}

function validateItem(path, item, err) {
  if (!item || typeof item !== 'object') return
  if (item.material !== undefined && !String(item.material ?? '').trim()) {
    err(`${path}.material`, 'Material cannot be blank')
  }
  if (item.amount !== undefined && (!Number.isInteger(Number(item.amount)) || Number(item.amount) < 1 || Number(item.amount) > 99)) {
    err(`${path}.amount`, 'Amount must be between 1 and 99')
  }
  if (item.damage !== undefined && item.damage !== null && (!Number.isInteger(Number(item.damage)) || Number(item.damage) < 0)) {
    err(`${path}.damage`, 'Damage must be >= 0')
  }
  if (item.color && !HEX_COLOR.test(String(item.color).trim())) {
    err(`${path}.color`, `Invalid hex color '${item.color}' (expected #RRGGBB)`)
  }
}

function validateParticle(path, p, err) {
  if (!p || typeof p !== 'object') return
  if (!String(p.type ?? '').trim()) err(`${path}.type`, 'Particle type cannot be blank')
  if (p.amount !== undefined && (!Number.isInteger(Number(p.amount)) || Number(p.amount) < 1 || Number(p.amount) > 500)) {
    err(`${path}.amount`, 'Particle amount must be between 1 and 500')
  }
  if (p.color && !HEX_COLOR.test(String(p.color).trim())) {
    err(`${path}.color`, `Invalid hex color '${p.color}' (expected #RRGGBB)`)
  }
}

function validateSound(path, s, err) {
  if (!s || typeof s !== 'object') return
  if (!String(s.sound ?? '').trim()) err(`${path}.sound`, 'Sound key cannot be blank')
  if (s.volume !== undefined && (!Number.isFinite(Number(s.volume)) || Number(s.volume) < 0)) {
    err(`${path}.volume`, 'Sound volume must be >= 0')
  }
  if (s.pitch !== undefined && (!Number.isFinite(Number(s.pitch)) || Number(s.pitch) < 0 || Number(s.pitch) > 2)) {
    err(`${path}.pitch`, 'Sound pitch must be between 0.0 and 2.0')
  }
}

/** Validates one CrateConfig object and returns `{ path, message, severity }[]`. */
export function validateCrate(id, crate, { builtinAnimations = [], knownAnimations = [], knownCrates = [] } = {}) {
  const problems = []
  const err = (path, message) => problems.push({ path, message, severity: 'ERROR' })
  const warn = (path, message) => problems.push({ path, message, severity: 'WARNING' })

  if (!ID_PATTERN.test(id)) err('id', 'Crate id must match [a-z0-9_-]{1,64}')
  if (!crate || typeof crate !== 'object') {
    err('root', 'Crate document must be an object')
    return problems
  }

  validateItem('crate-item', crate['crate-item'], err)
  if (crate.key?.item) validateItem('key.item', crate.key.item, err)

  const opening = crate.opening ?? {}
  if (opening['required-slots'] !== undefined && (opening['required-slots'] < -1 || opening['required-slots'] > 36)) {
    err('opening.required-slots', 'Must be between -1 and 36')
  }
  if (opening['reward-count'] !== undefined && (opening['reward-count'] < 1 || opening['reward-count'] > 54)) {
    err('opening.reward-count', 'Must be between 1 and 54')
  }
  ;(opening['bonus-chances'] ?? []).forEach((ch, idx) => {
    const v = Number(ch)
    if (!Number.isFinite(v) || v < 0 || v > 100) err(`opening.bonus-chances[${idx}]`, 'Must be between 0 and 100')
  })
  if (crate.cost?.amount !== undefined && (!Number.isFinite(Number(crate.cost.amount)) || Number(crate.cost.amount) < 0)) {
    err('cost.amount', 'Must be a finite number >= 0')
  }
  if (crate.reroll) {
    const rr = crate.reroll
    if (rr['max-rerolls'] !== undefined && (rr['max-rerolls'] < 1 || rr['max-rerolls'] > 50)) {
      err('reroll.max-rerolls', 'Must be between 1 and 50')
    }
    if (rr.cost !== undefined && (!Number.isFinite(Number(rr.cost)) || Number(rr.cost) < 0)) {
      err('reroll.cost', 'Must be a finite number >= 0')
    }
    if (rr['cost-scale'] !== undefined && (!Number.isFinite(Number(rr['cost-scale'])) || Number(rr['cost-scale']) < 0)) {
      err('reroll.cost-scale', 'Must be a finite number >= 0')
    }
    if (rr['cost-step'] !== undefined && (!Number.isFinite(Number(rr['cost-step'])) || Number(rr['cost-step']) < 0)) {
      err('reroll.cost-step', 'Must be a finite number >= 0')
    }
  }
  if (crate.cooldown?.duration && !isValidDuration(crate.cooldown.duration)) {
    err('cooldown.duration', `Invalid duration '${crate.cooldown.duration}' (expected e.g. 30s, 5m, 1h)`)
  }
  if (crate.hologram?.['reward-duration'] && !isValidDuration(crate.hologram['reward-duration'])) {
    err('hologram.reward-duration', `Invalid duration '${crate.hologram['reward-duration']}'`)
  }
  if (crate.hologram?.animation && crate.hologram.animation.type && crate.hologram.animation.type !== 'NONE') {
    if (!Array.isArray(crate.hologram.animation.prefixes) || crate.hologram.animation.prefixes.length === 0) {
      warn('hologram.animation.prefixes', 'Hologram animation is enabled without any prefixes')
    }
  }
  ;(crate.ambient?.particles ?? []).forEach((p, idx) => validateParticle(`ambient.particles[${idx}]`, p, err))
  ;(crate.effects?.particles ?? []).forEach((p, idx) => validateParticle(`effects.particles[${idx}]`, p, err))
  ;(crate.effects?.sounds ?? []).forEach((s, idx) => validateSound(`effects.sounds[${idx}]`, s, err))
  for (const [tid, tier] of Object.entries(crate.tiers ?? {})) {
    ;(tier?.particles ?? []).forEach((p, idx) => validateParticle(`tiers.${tid}.particles[${idx}]`, p, err))
    ;(tier?.sounds ?? []).forEach((s, idx) => validateSound(`tiers.${tid}.sounds[${idx}]`, s, err))
  }
  if (crate.display?.kind === 'ENTITY' && !crate.display?.entity) {
    err('display.entity', 'Entity type is required when display.kind is ENTITY')
  }
  if (crate.display?.['hide-radius'] !== undefined && (!Number.isFinite(Number(crate.display['hide-radius'])) || Number(crate.display['hide-radius']) < 0)) {
    err('display.hide-radius', 'Must be a finite number >= 0')
  }
  if (crate.obtain === 'LUCKY_CHEST') {
    const lc = crate['lucky-chest']
    if (!lc) {
      err('lucky-chest', 'lucky-chest section is required when obtain is LUCKY_CHEST')
    } else {
      if (lc.chance !== undefined && (!Number.isFinite(Number(lc.chance)) || Number(lc.chance) < 0 || Number(lc.chance) > 100)) {
        err('lucky-chest.chance', 'Must be between 0 and 100')
      }
      if (lc['despawn-after'] && !isValidDuration(lc['despawn-after'])) {
        err('lucky-chest.despawn-after', `Invalid duration '${lc['despawn-after']}'`)
      }
    }
  }

  const isMulti = crate['multi-crate']?.enabled === true
  if (!isMulti && Array.isArray(crate.key?.['accepted-keys'])) {
    crate.key['accepted-keys'].forEach((k, idx) => {
      const clean = String(k).toLowerCase()
      if (clean === id.toLowerCase()) warn(`key.accepted-keys[${idx}]`, `Already accepts its own key '${id}'`)
      else if (knownCrates.length > 0 && !knownCrates.includes(clean)) warn(`key.accepted-keys[${idx}]`, `References unknown key crate '${k}'`)
    })
  }
  if (isMulti) {
    const children = crate['multi-crate']?.crates ?? []
    if (children.length === 0) warn('multi-crate.crates', 'Multi-crate has no child crates configured')
    children.forEach((child, i) => {
      if (String(child).toLowerCase() === id.toLowerCase()) {
        err(`multi-crate.crates[${i}]`, 'A multi-crate cannot reference itself')
      } else if (knownCrates.length > 0 && !knownCrates.includes(String(child).toLowerCase())) {
        warn(`multi-crate.crates[${i}]`, `References unknown crate '${child}'`)
      }
    })
    return problems
  }

  if ((crate.obtain ?? 'STATIC') === 'STATIC' && crate.key?.required === false && Number(crate.cost?.amount ?? 0) <= 0 && !crate.permission && (!crate.cooldown?.duration || crate.cooldown.duration === '0s' || crate.cooldown.duration === '0')) {
    warn('key.required', 'STATIC crate has no key, cost, cooldown, or permission (players can open it infinitely for free)')
  }

  const anim = String(opening.animation ?? 'csgo').toLowerCase()
  const allAnims = new Set([...builtinAnimations, ...knownAnimations])
  if (allAnims.size > 0 && !allAnims.has(anim) && !anim.includes(':')) {
    warn('opening.animation', `Unknown animation '${opening.animation}'`)
  }

  const rewards = crate.rewards ?? {}
  const rewardIds = Object.keys(rewards)
  if (rewardIds.length === 0) {
    if (crate.enabled !== false) warn('rewards', 'Crate has no rewards configured')
  } else {
    let totalWeight = 0
    for (const [rid, reward] of Object.entries(rewards)) {
      const base = `rewards.${rid}`
      if (reward?.['display-item']) validateItem(`${base}.display-item`, reward['display-item'], err)
      ;(reward?.items ?? []).forEach((it, idx) => validateItem(`${base}.items[${idx}]`, it, err))
      const w = Number(reward?.weight ?? 10)
      if (!Number.isFinite(w) || w < 0) err(`${base}.weight`, 'Weight must be a finite number >= 0')
      else if (!reward?.['fallback-only'] && !reward?.guaranteed) totalWeight += w
      if (reward?.['max-wins'] !== undefined && (reward['max-wins'] < 0 || reward['max-wins'] > 1_000_000)) {
        err(`${base}.max-wins`, 'Must be between 0 and 1000000')
      }
      if (reward?.['global-max-wins'] !== undefined && (reward['global-max-wins'] < 0 || reward['global-max-wins'] > 1_000_000)) {
        err(`${base}.global-max-wins`, 'Must be between 0 and 1000000')
      }
      if (reward?.repeat) {
        const ch = Number(reward.repeat.chance ?? 0)
        if (!Number.isFinite(ch) || ch < 0 || ch > 100) err(`${base}.repeat.chance`, 'Must be between 0 and 100')
        if (reward.repeat.max !== undefined && reward.repeat.max < 0) err(`${base}.repeat.max`, 'Must not be negative')
      }

      if (reward?.fallback) {
        if (!String(reward.fallback.permission ?? '').trim()) {
          err(`${base}.fallback.permission`, 'Fallback requires a permission node')
        }
        const fbTarget = String(reward.fallback.reward ?? '').trim()
        if (!fbTarget) {
          err(`${base}.fallback.reward`, 'Fallback requires a target reward id')
        } else if (fbTarget === rid) {
          err(`${base}.fallback.reward`, 'Cannot fall back to itself')
        } else if (!Object.hasOwn(rewards, fbTarget)) {
          err(`${base}.fallback.reward`, `References unknown reward '${fbTarget}'`)
        }
      }
      for (const linked of reward?.['linked-rewards'] ?? []) {
        if (linked === rid) err(`${base}.linked-rewards`, 'Cannot link to itself')
        else if (!Object.hasOwn(rewards, linked)) warn(`${base}.linked-rewards`, `References unknown reward '${linked}'`)
      }
      for (const sh of reward?.['shulker-contents'] ?? []) {
        if (!Object.hasOwn(rewards, sh)) warn(`${base}.shulker-contents`, `References unknown reward '${sh}'`)
      }
      if (reward?.rarity && reward.rarity !== 'default' && crate.tiers && !crate.tiers[reward.rarity]) {
        warn(`${base}.rarity`, `Rarity '${reward.rarity}' is not defined in tiers`)
      }
      const grantsAnything = Boolean(reward?.['give-item']?.enabled)
        || (reward?.items?.length ?? 0) > 0
        || (reward?.commands?.length ?? 0) > 0
        || (reward?.['player-commands']?.length ?? 0) > 0
        || (reward?.['linked-rewards']?.length ?? 0) > 0
        || Boolean(reward?.redeem?.voucher)
      if (!grantsAnything) {
        warn(base, 'Reward grants no item, command, linked reward, or voucher (enable give-item or add items/commands)')
      }
    }
    if (totalWeight <= 0 && !Object.values(rewards).some((r) => r?.guaranteed)) {
      warn('rewards', 'Total weight of rollable rewards is 0 (no rollable rewards will be selected unless guaranteed rewards exist)')
    }
  }

  return problems
}

/** Validates one AnimationConfig object and returns `{ path, message, severity }[]`. */
export function validateAnimation(id, anim) {
  const problems = []
  const err = (path, message) => problems.push({ path, message, severity: 'ERROR' })
  const warn = (path, message) => problems.push({ path, message, severity: 'WARNING' })

  if (!ID_PATTERN.test(id)) err('id', 'Animation id must match [a-z0-9_-]{1,64}')
  if (!anim || typeof anim !== 'object') {
    err('root', 'Animation document must be an object')
    return problems
  }
  const type = String(anim.type ?? 'STAGES').toUpperCase()
  if (type !== 'STAGES') {
    if (type === 'OPEN_CHEST' && anim['open-chest']) {
      const cfg = anim['open-chest']
      if (Number(cfg['open-duration-ticks'] ?? 60) < 1) err('open-chest.open-duration-ticks', 'Must be at least 1')
      if (Number(cfg['reward-hologram-delay-ticks'] ?? 0) < 0) err('open-chest.reward-hologram-delay-ticks', 'Must not be negative')
    } else if (type === 'ROULETTE' && anim.roulette) {
      const cfg = anim.roulette
      if (Number(cfg['tile-update-ticks'] ?? 2) < 1) err('roulette.tile-update-ticks', 'Must be at least 1')
      if (Number(cfg['steps-per-speed'] ?? 3) < 1) err('roulette.steps-per-speed', 'Must be at least 1')
      if (Number(cfg['final-tick-length'] ?? 11) < 2) err('roulette.final-tick-length', 'Must be at least 2')
    } else if (type === 'CSGO' && anim.csgo) {
      const cfg = anim.csgo
      if (Number(cfg['tile-update-ticks'] ?? 2) < 1) err('csgo.tile-update-ticks', 'Must be at least 1')
      if (Number(cfg['steps-per-speed'] ?? 3) < 1) err('csgo.steps-per-speed', 'Must be at least 1')
      if (Number(cfg['final-tick-length'] ?? 11) < 2) err('csgo.final-tick-length', 'Must be at least 2')
      if (Number(cfg['close-delay-ticks'] ?? 40) < 0) err('csgo.close-delay-ticks', 'Must not be negative')
    } else if (type === 'SLOT_MACHINE' && anim['slot-machine']) {
      const cfg = anim['slot-machine']
      if (Number(cfg['spin-ticks'] ?? 2) < 1) err('slot-machine.spin-ticks', 'Must be at least 1')
      if (Number(cfg['reel-steps'] ?? 12) < 1) err('slot-machine.reel-steps', 'Must be at least 1')
      if (Number(cfg['reel-stagger'] ?? 6) < 1) err('slot-machine.reel-stagger', 'Must be at least 1')
      if (Number(cfg['close-delay-ticks'] ?? 40) < 0) err('slot-machine.close-delay-ticks', 'Must not be negative')
    } else if (type === 'MATCH' && anim.match) {
      const cfg = anim.match
      const rows = Number(cfg.rows ?? 3)
      if (rows < 1 || rows > 6) err('match.rows', 'Must be between 1 and 6')
      const mc = Number(cfg['match-count'] ?? 3)
      if (mc < 2 || mc > 9) err('match.match-count', 'Must be between 2 and 9')
      if (Number(cfg['close-delay-ticks'] ?? 40) < 0) err('match.close-delay-ticks', 'Must not be negative')
    } else if (type === 'MENU' && anim.menu) {
      const cfg = anim.menu
      const rows = Number(cfg.rows ?? 3)
      const minR = Number(cfg['min-rewards'] ?? 1)
      const maxR = Number(cfg['max-rewards'] ?? 5)
      if (rows < 1 || rows > 6) err('menu.rows', 'Must be between 1 and 6')
      if (minR < 1) err('menu.min-rewards', 'Must be at least 1')
      if (maxR < minR) err('menu.max-rewards', 'Must be at least min-rewards')
    } else if (type === 'ENCLOSE' && anim.enclose) {
      const cfg = anim.enclose
      const rows = Number(cfg.rows ?? 3)
      if (rows < 1 || rows > 6) err('enclose.rows', 'Must be between 1 and 6')
      if (Number(cfg['reward-amount'] ?? 1) < 1) err('enclose.reward-amount', 'Must be at least 1')
      if (Number(cfg['update-ticks'] ?? 2) < 1) err('enclose.update-ticks', 'Must be at least 1')
    } else if ((type === 'DISCOVER' || type === 'DISCOVER_EULA') && anim.discover) {
      const cfg = anim.discover
      const rows = Number(cfg.rows ?? 3)
      const minR = Number(cfg['min-rewards'] ?? 1)
      const maxR = Number(cfg['max-rewards'] ?? 4)
      if (rows < 1 || rows > 6) err('discover.rows', 'Must be between 1 and 6')
      if (minR < 1) err('discover.min-rewards', 'Must be at least 1')
      if (maxR < minR) err('discover.max-rewards', 'Must be at least min-rewards')
    } else if (type === 'EXTENSION') {
      if (!String(anim.extension ?? '').trim()) err('extension', 'Must name a registered extension animation (namespace:name)')
    }
    return problems
  }
  const size = Number(anim['inventory-size'] ?? 27)
  if (size < 9 || size > 54 || size % 9 !== 0) {
    err('inventory-size', 'Must be a multiple of 9 between 9 and 54')
  }
  if (anim['default-frame-ticks'] !== undefined && (!Number.isInteger(Number(anim['default-frame-ticks'])) || Number(anim['default-frame-ticks']) < 1)) {
    err('default-frame-ticks', 'Must be at least 1')
  }
  if (anim['auto-close-ticks'] !== undefined && (!Number.isInteger(Number(anim['auto-close-ticks'])) || Number(anim['auto-close-ticks']) < 0)) {
    err('auto-close-ticks', 'Must be >= 0')
  }
  const expectedRows = Math.floor(size / 9)
  const stages = anim.stages ?? []
  if (!Array.isArray(stages) || stages.length === 0) {
    err('stages', 'Animation must define at least one stage')
    return problems
  }

  const syms = anim.symbols ?? {}
  const knownSymbols = new Set([
    syms.air ?? 'A',
    syms.reward ?? 'R',
    syms['random-filler'] ?? 'RF',
    syms['closed-select'] ?? 'RS',
    syms['open-select'] ?? 'OS',
    syms['reveal-reward'] ?? 'RR',
    syms['selected-reward'] ?? 'SR',
    syms['next-stage'] ?? 'NS',
    ...Object.keys(anim.fillers ?? {}),
  ])
  const rewardPrefix = syms.reward ?? 'R'

  stages.forEach((stage, i) => {
    const base = `stages[${i}]`
    const stay = Number(stage?.['stay-ticks'] ?? 0)
    if (stay < -1 || stay > 12000) err(`${base}.stay-ticks`, 'Must be between -1 and 12000')
    const rep = Number(stage?.['repeat-stage'] ?? 0)
    if (rep < 0) {
      err(`${base}.repeat-stage`, 'Must be >= 0')
    } else if (rep > 0) {
      if (rep === i + 1) err(`${base}.repeat-stage`, 'A stage cannot repeat itself')
      else if (rep > stages.length) err(`${base}.repeat-stage`, `Stage #${rep} does not exist`)
      const times = Number(stage?.['repeat-times'] ?? 0)
      if (!Number.isFinite(times) || times < 1) err(`${base}.repeat-times`, 'Must be at least 1 when repeat-stage is set')
    } else {
      const grid = stage?.grid ?? []
      if (grid.length === 0) {
        warn(`${base}.grid`, 'Stage has an empty grid and does not repeat another stage')
      } else {
        if (grid.length !== expectedRows) {
          err(`${base}.grid`, `Grid has ${grid.length} rows but inventory-size (${size}) expects ${expectedRows}`)
        }
        grid.forEach((row, r) => {
          const cols = String(row).split(',').map((s) => s.trim())
          if (cols.length !== 9) {
            err(`${base}.grid[${r}]`, `Expected 9 comma-separated columns, found ${cols.length}`)
          } else {
            cols.forEach((sym, c) => {
              if (!sym) return
              const isRewardIndex = sym.startsWith(rewardPrefix) && sym.length > rewardPrefix.length && /^\d+$/.test(sym.slice(rewardPrefix.length))
              if (!knownSymbols.has(sym) && !isRewardIndex) {
                warn(`${base}.grid[${r}]`, `Unknown symbol '${sym}' at col ${c + 1} (not in fillers or symbols)`)
              }
            })
          }
        })
      }
    }
    ;(stage?.['reward-slots'] ?? []).forEach((coord, ci) => {
      const m = String(coord).trim().match(/^(\d+)\s*,\s*(\d+)$/)
      if (!m) {
        err(`${base}.reward-slots[${ci}]`, `Invalid coordinate '${coord}' (expected row,col)`)
      } else {
        const r = Number(m[1])
        const c = Number(m[2])
        if (r < 1 || r > expectedRows || c < 1 || c > 9) {
          err(`${base}.reward-slots[${ci}]`, `Coordinate '${coord}' is outside 1..${expectedRows},1..9`)
        }
      }
    })
  })

  return problems
}
