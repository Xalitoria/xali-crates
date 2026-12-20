// Client-side validation mirroring mc.xalitoria.crates.paper.data.model.Validation.

import { hint } from './shared/suggest.js'
import { isPlainObject, isSafeKey, isSupportedNumber } from './shared/util.js'

export const ID_PATTERN = /^[a-z0-9_-]{1,64}$/

/** Returns true when [id] matches `ID_PATTERN` and is not a forbidden prototype property name. */
export const isSafeId = (id) => typeof id === 'string' && ID_PATTERN.test(id) && isSafeKey(id)
const DURATION_PART = /^\s*(?:\d+\s*(?:ms|s|m|h|d)\s*)+$/i
const HEX_COLOR = /^#?[0-9a-f]{6}$/i
const KNOWN_ANIMATION_TYPES = new Set([
  'STAGES', 'OPEN_CHEST', 'ROULETTE', 'CSGO', 'SLOT_MACHINE',
  'MATCH', 'CHOOSE', 'MENU', 'ENCLOSE', 'DISCOVER', 'DISCOVER_EULA', 'EXTENSION',
])

const asArray = (v, path, err) => {
  if (v === undefined || v === null) return []
  if (!Array.isArray(v)) { err(path, 'Expected a list'); return [] }
  return v
}
const asObject = (v, path, err) => {
  if (v === undefined || v === null) return {}
  if (!isPlainObject(v)) { err(path, 'Expected an object'); return {} }
  return v
}
const typeLabel = (v) => (Array.isArray(v) ? 'list' : v === null ? 'null' : typeof v)

function scanUnsafeKeys(value, path, reportErr) {
  if (typeof value === 'number') {
    if (!isSupportedNumber(value)) {
      reportErr(path || 'root', `Unsupported number '${value}' (must be finite and, if an integer, within ±2^53 - 1)`)
    }
    return
  }
  if (Array.isArray(value)) {
    value.forEach((item, i) => scanUnsafeKeys(item, `${path}[${i}]`, reportErr))
  } else if (isPlainObject(value)) {
    for (const key of Object.keys(value)) {
      const childPath = path ? `${path}.${key}` : key
      if (!isSafeKey(key)) reportErr(childPath, `Forbidden key '${key}'`)
      scanUnsafeKeys(value[key], childPath, reportErr)
    }
  }
}

/**
 * Walks [value] against a `schema.json` type definition, reporting unknown keys (with typo hints),
 * missing required fields, nullability violations, strict primitive/collection type mismatches,
 * invalid enum values, and out-of-range numeric `min`/`max` bounds. Deduplicates paths already reported.
 */
function walkSchemaType(schema, typeRef, value, path, err, warn, seen, fieldMeta = null) {
  if (!schema || !typeRef || value === undefined) return
  const reportErr = (p, msg) => {
    if (!seen.err.has(p)) { seen.err.add(p); seen.warn.add(p); err(p, msg) }
  }
  if (value === null) {
    if (!fieldMeta?.nullable) reportErr(path, 'Value cannot be null')
    return
  }
  const kind = typeRef.kind
  if (kind === 'string') {
    if (typeof value !== 'string') reportErr(path, `Expected a string, got ${typeLabel(value)}`)
    return
  }
  if (kind === 'int' || kind === 'number') {
    if (typeof value === 'number' && !isSupportedNumber(value)) {
      reportErr(path, `Unsupported number '${value}' (must be finite and, if an integer, within ±2^53 - 1)`)
      return
    }
    if (typeof value !== 'number' || (kind === 'int' && !Number.isInteger(value))) {
      reportErr(path, `Expected ${kind === 'int' ? 'an integer' : 'a number'}, got ${typeLabel(value)}`)
      return
    }
    const min = fieldMeta?.min
    const max = fieldMeta?.max
    if (min !== undefined && min !== null && value < min) {
      reportErr(path, max !== undefined && max !== null ? `Must be between ${min} and ${max}` : `Must be at least ${min}`)
    } else if (max !== undefined && max !== null && value > max) {
      reportErr(path, min !== undefined && min !== null ? `Must be between ${min} and ${max}` : `Must be at most ${max}`)
    }
    return
  }
  if (kind === 'enum') {
    if (typeof value !== 'string') {
      reportErr(path, `Expected a string enum value, got ${typeLabel(value)}`)
      return
    }
    const allowed = typeRef.values ?? []
    if (allowed.length > 0 && !allowed.includes(value)) {
      const upper = value.toUpperCase()
      const caseHint = allowed.includes(upper) ? ` (expected uppercase '${upper}')` : hint(value, allowed)
      reportErr(path, `Unknown value '${value}'${caseHint} (expected one of ${allowed.join(', ')})`)
    }
    return
  }
  if (kind === 'boolean') {
    if (typeof value !== 'boolean') reportErr(path, `Expected true or false, got ${typeLabel(value)}`)
    return
  }
  if (kind === 'list') {
    if (!Array.isArray(value)) {
      reportErr(path, 'Expected a list')
      return
    }
    value.forEach((item, i) => walkSchemaType(schema, typeRef.of, item, `${path}[${i}]`, err, warn, seen))
    return
  }
  if (kind === 'map') {
    if (!isPlainObject(value)) {
      reportErr(path, 'Expected a mapping')
      return
    }
    for (const [k, v] of Object.entries(value)) {
      const childPath = path ? `${path}.${k}` : k
      if (!isSafeKey(k)) { reportErr(childPath, `Forbidden key '${k}'`); continue }
      walkSchemaType(schema, typeRef.of, v, childPath, err, warn, seen)
    }
    return
  }
  if (kind === 'object') {
    if (!isPlainObject(value)) {
      reportErr(path, 'Expected an object')
      return
    }
    const def = schema.types && Object.hasOwn(schema.types, typeRef.type) ? schema.types[typeRef.type] : null
    if (!def?.fields) { scanUnsafeKeys(value, path, reportErr); return }
    const byKey = new Map(def.fields.map((f) => [f.key, f]))
    const keys = [...byKey.keys()]
    for (const field of def.fields) {
      if (field.required && !Object.hasOwn(value, field.key)) {
        const childPath = path ? `${path}.${field.key}` : field.key
        reportErr(childPath, `Missing required field '${field.key}'`)
      }
    }
    for (const [k, v] of Object.entries(value)) {
      const childPath = path ? `${path}.${k}` : k
      if (!isSafeKey(k)) { reportErr(childPath, `Forbidden key '${k}'`); continue }
      const field = byKey.get(k)
      if (!field) {
        if (!seen.warn.has(childPath)) { seen.warn.add(childPath); warn(childPath, `Unknown key '${k}'${hint(k, keys)}`) }
        scanUnsafeKeys(v, childPath, reportErr)
        continue
      }
      walkSchemaType(schema, field.type, v, childPath, err, warn, seen, field)
    }
  }
}

export function isValidDuration(text) {
  if (!text || typeof text !== 'string') return false
  const t = text.trim()
  return t === '0' || DURATION_PART.test(t)
}

/** Computes probability percentage (0..100) for every reward in a crate. */
export function rewardProbabilities(crate) {
  const rewards = isPlainObject(crate?.rewards) ? crate.rewards : {}
  const weightOf = (r) => (r?.weight === undefined ? 10 : (typeof r.weight === 'number' ? r.weight : NaN))
  let totalWeight = 0
  for (const r of Object.values(rewards)) {
    if (!isPlainObject(r)) continue
    const w = weightOf(r)
    if (!r['fallback-only'] && !r.guaranteed && Number.isFinite(w) && w > 0) {
      totalWeight += w
    }
  }
  const out = {}
  for (const [id, r] of Object.entries(rewards)) {
    let pct = 0
    if (isPlainObject(r)) {
      const w = weightOf(r)
      if (r.guaranteed) pct = 100
      else if (!r['fallback-only'] && Number.isFinite(w) && w > 0 && totalWeight > 0) pct = (w / totalWeight) * 100
    }
    Object.defineProperty(out, id, { value: pct, enumerable: true, writable: true, configurable: true })
  }
  return { totalWeight, percentages: out }
}

function validateItem(path, item, err) {
  if (!isPlainObject(item)) return
  if (typeof item.material === 'string' && !item.material.trim()) {
    err(`${path}.material`, 'Material cannot be blank')
  }
  if (typeof item.amount === 'number' && (!Number.isInteger(item.amount) || item.amount < 1 || item.amount > 99)) {
    err(`${path}.amount`, 'Amount must be between 1 and 99')
  }
  if (typeof item.damage === 'number' && (!Number.isInteger(item.damage) || item.damage < 0)) {
    err(`${path}.damage`, 'Damage must be >= 0')
  }
  if (typeof item.color === 'string' && item.color && !HEX_COLOR.test(item.color.trim())) {
    err(`${path}.color`, `Invalid hex color '${item.color}' (expected #RRGGBB)`)
  }
}

function validateParticle(path, p, err) {
  if (!isPlainObject(p)) return
  if (typeof p.type === 'string' && !p.type.trim()) err(`${path}.type`, 'Particle type cannot be blank')
  if (typeof p.amount === 'number' && (!Number.isInteger(p.amount) || p.amount < 1 || p.amount > 500)) {
    err(`${path}.amount`, 'Particle amount must be between 1 and 500')
  }
  if (typeof p.color === 'string' && p.color && !HEX_COLOR.test(p.color.trim())) {
    err(`${path}.color`, `Invalid hex color '${p.color}' (expected #RRGGBB)`)
  }
}

function validateSound(path, s, err) {
  if (!isPlainObject(s)) return
  if (typeof s.sound === 'string' && !s.sound.trim()) err(`${path}.sound`, 'Sound key cannot be blank')
  if (typeof s.volume === 'number' && (!Number.isFinite(s.volume) || s.volume < 0)) {
    err(`${path}.volume`, 'Sound volume must be >= 0')
  }
  if (typeof s.pitch === 'number' && (!Number.isFinite(s.pitch) || s.pitch < 0 || s.pitch > 2)) {
    err(`${path}.pitch`, 'Sound pitch must be between 0.0 and 2.0')
  }
}

/** Validates one CrateConfig object and returns `{ path, message, severity }[]`. */
export function validateCrate(id, crate, { builtinAnimations = [], knownAnimations = [], knownCrates = [], schema = null } = {}) {
  const problems = []
  const err = (path, message) => problems.push({ path, message, severity: 'ERROR' })
  const warn = (path, message) => problems.push({ path, message, severity: 'WARNING' })

  if (!isSafeId(id)) err('id', 'Crate id must match [a-z0-9_-]{1,64} and cannot be a reserved name')
  if (!isPlainObject(crate)) {
    err('root', 'Crate document must be an object')
    return problems
  }

  validateItem('crate-item', crate['crate-item'], err)
  const keyCfg = asObject(crate.key, 'key', err)
  if (keyCfg.item) validateItem('key.item', keyCfg.item, err)

  const opening = asObject(crate.opening, 'opening', err)
  if (typeof opening['required-slots'] === 'number' && (opening['required-slots'] < -1 || opening['required-slots'] > 36)) {
    err('opening.required-slots', 'Must be between -1 and 36')
  }
  if (typeof opening['reward-count'] === 'number' && (opening['reward-count'] < 1 || opening['reward-count'] > 54)) {
    err('opening.reward-count', 'Must be between 1 and 54')
  }
  asArray(opening['bonus-chances'], 'opening.bonus-chances', err).forEach((ch, idx) => {
    if (typeof ch !== 'number' || !Number.isFinite(ch) || ch < 0 || ch > 100) err(`opening.bonus-chances[${idx}]`, 'Must be between 0 and 100')
  })
  const cost = asObject(crate.cost, 'cost', err)
  if (cost.amount !== undefined && (typeof cost.amount !== 'number' || !Number.isFinite(cost.amount) || cost.amount < 0)) {
    err('cost.amount', 'Must be a finite number >= 0')
  }
  if (isPlainObject(crate.reroll)) {
    const rr = crate.reroll
    if (typeof rr['max-rerolls'] === 'number' && (rr['max-rerolls'] < 1 || rr['max-rerolls'] > 50)) {
      err('reroll.max-rerolls', 'Must be between 1 and 50')
    }
    if (typeof rr.cost === 'number' && (!Number.isFinite(rr.cost) || rr.cost < 0)) {
      err('reroll.cost', 'Must be a finite number >= 0')
    }
    if (typeof rr['cost-scale'] === 'number' && (!Number.isFinite(rr['cost-scale']) || rr['cost-scale'] < 0)) {
      err('reroll.cost-scale', 'Must be a finite number >= 0')
    }
    if (typeof rr['cost-step'] === 'number' && (!Number.isFinite(rr['cost-step']) || rr['cost-step'] < 0)) {
      err('reroll.cost-step', 'Must be a finite number >= 0')
    }
  }
  const cooldown = asObject(crate.cooldown, 'cooldown', err)
  if (typeof cooldown.duration === 'string' && cooldown.duration && !isValidDuration(cooldown.duration)) {
    err('cooldown.duration', `Invalid duration '${cooldown.duration}' (expected e.g. 30s, 5m, 1h)`)
  }
  const hologram = asObject(crate.hologram, 'hologram', err)
  if (typeof hologram['reward-duration'] === 'string' && hologram['reward-duration'] && !isValidDuration(hologram['reward-duration'])) {
    err('hologram.reward-duration', `Invalid duration '${hologram['reward-duration']}'`)
  }
  if (isPlainObject(hologram.animation) && hologram.animation.type && hologram.animation.type !== 'NONE') {
    if (!Array.isArray(hologram.animation.prefixes) || hologram.animation.prefixes.length === 0) {
      warn('hologram.animation.prefixes', 'Hologram animation is enabled without any prefixes')
    }
  }
  const ambient = asObject(crate.ambient, 'ambient', err)
  const effects = asObject(crate.effects, 'effects', err)
  const tiers = asObject(crate.tiers, 'tiers', err)
  asArray(ambient.particles, 'ambient.particles', err).forEach((p, idx) => validateParticle(`ambient.particles[${idx}]`, p, err))
  asArray(effects.particles, 'effects.particles', err).forEach((p, idx) => validateParticle(`effects.particles[${idx}]`, p, err))
  asArray(effects.sounds, 'effects.sounds', err).forEach((s, idx) => validateSound(`effects.sounds[${idx}]`, s, err))
  for (const [tid, tier] of Object.entries(tiers)) {
    if (!isSafeKey(tid)) { err(`tiers.${tid}`, `Forbidden key '${tid}'`); continue }
    if (!isPlainObject(tier)) continue
    asArray(tier.particles, `tiers.${tid}.particles`, err).forEach((p, idx) => validateParticle(`tiers.${tid}.particles[${idx}]`, p, err))
    asArray(tier.sounds, `tiers.${tid}.sounds`, err).forEach((s, idx) => validateSound(`tiers.${tid}.sounds[${idx}]`, s, err))
  }
  const display = asObject(crate.display, 'display', err)
  if (display.kind === 'ENTITY' && !display.entity) {
    err('display.entity', 'Entity type is required when display.kind is ENTITY')
  }
  if (typeof display['hide-radius'] === 'number' && (!Number.isFinite(display['hide-radius']) || display['hide-radius'] < 0)) {
    err('display.hide-radius', 'Must be a finite number >= 0')
  }
  if (crate.obtain === 'LUCKY_CHEST') {
    const lc = crate['lucky-chest']
    if (!isPlainObject(lc)) {
      err('lucky-chest', 'lucky-chest section is required when obtain is LUCKY_CHEST')
    } else {
      if (typeof lc.chance === 'number' && (!Number.isFinite(lc.chance) || lc.chance < 0 || lc.chance > 100)) {
        err('lucky-chest.chance', 'Must be between 0 and 100')
      }
      if (typeof lc['despawn-after'] === 'string' && lc['despawn-after'] && !isValidDuration(lc['despawn-after'])) {
        err('lucky-chest.despawn-after', `Invalid duration '${lc['despawn-after']}'`)
      }
    }
  }

  const multiCrate = asObject(crate['multi-crate'], 'multi-crate', err)
  const isMulti = multiCrate.enabled === true
  if (!isMulti && keyCfg['accepted-keys'] !== undefined) {
    asArray(keyCfg['accepted-keys'], 'key.accepted-keys', err).forEach((k, idx) => {
      if (typeof k !== 'string') return
      const clean = k.toLowerCase()
      if (clean === id.toLowerCase()) warn(`key.accepted-keys[${idx}]`, `Already accepts its own key '${id}'`)
      else if (knownCrates.length > 0 && !knownCrates.includes(clean)) warn(`key.accepted-keys[${idx}]`, `References unknown key crate '${k}'`)
    })
  }
  const runSchemaCheck = () => {
    const seen = {
      err: new Set(problems.filter((p) => p.severity === 'ERROR').map((p) => p.path)),
      warn: new Set(problems.map((p) => p.path)),
    }
    if (schema) walkSchemaType(schema, { kind: 'object', type: 'CrateConfig' }, crate, '', err, warn, seen)
    scanUnsafeKeys(crate, '', (p, msg) => {
      if (!seen.err.has(p)) { seen.err.add(p); seen.warn.add(p); err(p, msg) }
    })
  }
  if (isMulti) {
    const children = asArray(multiCrate.crates, 'multi-crate.crates', err)
    if (Array.isArray(multiCrate.crates ?? []) && children.length === 0) warn('multi-crate.crates', 'Multi-crate has no child crates configured')
    children.forEach((child, i) => {
      if (typeof child !== 'string') return
      if (child.toLowerCase() === id.toLowerCase()) {
        err(`multi-crate.crates[${i}]`, 'A multi-crate cannot reference itself')
      } else if (knownCrates.length > 0 && !knownCrates.includes(child.toLowerCase())) {
        warn(`multi-crate.crates[${i}]`, `References unknown crate '${child}'`)
      }
    })
    runSchemaCheck()
    return problems
  }

  const costAmount = typeof cost.amount === 'number' ? cost.amount : 0
  if ((crate.obtain ?? 'STATIC') === 'STATIC' && keyCfg.required === false && costAmount <= 0 && !crate.permission && (!cooldown.duration || cooldown.duration === '0s' || cooldown.duration === '0')) {
    warn('key.required', 'STATIC crate has no key, cost, cooldown, or permission (players can open it infinitely for free)')
  }

  const rawAnim = opening.animation === undefined ? 'csgo' : opening.animation
  if (typeof rawAnim === 'string') {
    const anim = rawAnim.toLowerCase()
    const allAnims = new Set([...builtinAnimations, ...knownAnimations])
    if (allAnims.size > 0 && !allAnims.has(anim) && !anim.includes(':')) {
      warn('opening.animation', `Unknown animation '${rawAnim}'`)
    }
  }

  const rewards = asObject(crate.rewards, 'rewards', err)
  const rewardIds = Object.keys(rewards)
  if (isPlainObject(crate.rewards ?? {}) && rewardIds.length === 0) {
    if (crate.enabled !== false) warn('rewards', 'Crate has no rewards configured')
  } else {
    let totalWeight = 0
    for (const [rid, reward] of Object.entries(rewards)) {
      const base = `rewards.${rid}`
      if (!isSafeKey(rid)) { err(base, `Forbidden reward id '${rid}'`); continue }
      if (!isPlainObject(reward)) continue
      if (reward['display-item']) validateItem(`${base}.display-item`, reward['display-item'], err)
      asArray(reward.items, `${base}.items`, err).forEach((it, idx) => validateItem(`${base}.items[${idx}]`, it, err))
      const rawW = reward.weight === undefined ? 10 : reward.weight
      if (typeof rawW !== 'number' || !Number.isFinite(rawW) || rawW < 0) err(`${base}.weight`, 'Weight must be a finite number >= 0')
      else if (!reward['fallback-only'] && !reward.guaranteed) totalWeight += rawW
      if (typeof reward['max-wins'] === 'number' && (reward['max-wins'] < 0 || reward['max-wins'] > 1_000_000)) {
        err(`${base}.max-wins`, 'Must be between 0 and 1000000')
      }
      if (typeof reward['global-max-wins'] === 'number' && (reward['global-max-wins'] < 0 || reward['global-max-wins'] > 1_000_000)) {
        err(`${base}.global-max-wins`, 'Must be between 0 and 1000000')
      }
      if (isPlainObject(reward.repeat)) {
        const ch = reward.repeat.chance === undefined ? 0 : reward.repeat.chance
        if (typeof ch === 'number' && (!Number.isFinite(ch) || ch < 0 || ch > 100)) err(`${base}.repeat.chance`, 'Must be between 0 and 100')
        if (typeof reward.repeat.max === 'number' && reward.repeat.max < 0) err(`${base}.repeat.max`, 'Must not be negative')
      }

      if (isPlainObject(reward.fallback)) {
        if (typeof reward.fallback.permission !== 'string' || !reward.fallback.permission.trim()) {
          err(`${base}.fallback.permission`, 'Fallback requires a permission node')
        }
        const fbTarget = typeof reward.fallback.reward === 'string' ? reward.fallback.reward.trim() : ''
        if (!fbTarget) {
          err(`${base}.fallback.reward`, 'Fallback requires a target reward id')
        } else if (fbTarget === rid) {
          err(`${base}.fallback.reward`, 'Cannot fall back to itself')
        } else if (!Object.hasOwn(rewards, fbTarget)) {
          err(`${base}.fallback.reward`, `References unknown reward '${fbTarget}'`)
        }
      }
      for (const linked of asArray(reward['linked-rewards'], `${base}.linked-rewards`, err)) {
        if (typeof linked !== 'string') continue
        if (linked === rid) err(`${base}.linked-rewards`, 'Cannot link to itself')
        else if (!Object.hasOwn(rewards, linked)) warn(`${base}.linked-rewards`, `References unknown reward '${linked}'`)
      }
      for (const sh of asArray(reward['shulker-contents'], `${base}.shulker-contents`, err)) {
        if (typeof sh !== 'string') continue
        if (!Object.hasOwn(rewards, sh)) warn(`${base}.shulker-contents`, `References unknown reward '${sh}'`)
      }
      if (typeof reward.rarity === 'string' && reward.rarity && reward.rarity !== 'default' && isPlainObject(crate.tiers) && !Object.hasOwn(crate.tiers, reward.rarity)) {
        warn(`${base}.rarity`, `Rarity '${reward.rarity}' is not defined in tiers`)
      }
      const grantsAnything = Boolean(isPlainObject(reward['give-item']) && reward['give-item'].enabled)
        || (Array.isArray(reward.items) && reward.items.length > 0)
        || (Array.isArray(reward.commands) && reward.commands.length > 0)
        || (Array.isArray(reward['player-commands']) && reward['player-commands'].length > 0)
        || (Array.isArray(reward['linked-rewards']) && reward['linked-rewards'].length > 0)
        || Boolean(isPlainObject(reward.redeem) && reward.redeem.voucher)
      if (!grantsAnything) {
        warn(base, 'Reward grants no item, command, linked reward, or voucher (enable give-item or add items/commands)')
      }
    }
    if (totalWeight <= 0 && !Object.values(rewards).some((r) => isPlainObject(r) && r.guaranteed)) {
      warn('rewards', 'Total weight of rollable rewards is 0 (no rollable rewards will be selected unless guaranteed rewards exist)')
    }
  }

  runSchemaCheck()

  return problems
}

/** Validates one AnimationConfig object and returns `{ path, message, severity }[]`. */
export function validateAnimation(id, anim, { schema = null } = {}) {
  const problems = []
  const err = (path, message) => problems.push({ path, message, severity: 'ERROR' })
  const warn = (path, message) => problems.push({ path, message, severity: 'WARNING' })

  if (!isSafeId(id)) err('id', 'Animation id must match [a-z0-9_-]{1,64} and cannot be a reserved name')
  if (!isPlainObject(anim)) {
    err('root', 'Animation document must be an object')
    return problems
  }
  const runAnimSchemaCheck = () => {
    const seen = {
      err: new Set(problems.filter((p) => p.severity === 'ERROR').map((p) => p.path)),
      warn: new Set(problems.map((p) => p.path)),
    }
    if (schema) walkSchemaType(schema, { kind: 'object', type: 'AnimationConfig' }, anim, '', err, warn, seen)
    scanUnsafeKeys(anim, '', (p, msg) => {
      if (!seen.err.has(p)) { seen.err.add(p); seen.warn.add(p); err(p, msg) }
    })
  }
  const rawType = anim.type === undefined ? 'STAGES' : anim.type
  if (typeof rawType !== 'string') {
    err('type', `Expected a string enum value, got ${typeLabel(rawType)}`)
    runAnimSchemaCheck()
    return problems
  }
  if (!KNOWN_ANIMATION_TYPES.has(rawType)) {
    const upper = rawType.toUpperCase()
    const caseHint = KNOWN_ANIMATION_TYPES.has(upper) ? ` (expected uppercase '${upper}')` : hint(rawType, [...KNOWN_ANIMATION_TYPES])
    err('type', `Unknown animation type '${rawType}'${caseHint}`)
    runAnimSchemaCheck()
    return problems
  }
  const type = rawType
  if (type !== 'STAGES') {
    if (type === 'OPEN_CHEST' && isPlainObject(anim['open-chest'])) {
      const cfg = anim['open-chest']
      if (typeof cfg['open-duration-ticks'] === 'number' && cfg['open-duration-ticks'] < 1) err('open-chest.open-duration-ticks', 'Must be at least 1')
      if (typeof cfg['reward-hologram-delay-ticks'] === 'number' && cfg['reward-hologram-delay-ticks'] < 0) err('open-chest.reward-hologram-delay-ticks', 'Must not be negative')
    } else if (type === 'ROULETTE' && isPlainObject(anim.roulette)) {
      const cfg = anim.roulette
      if (typeof cfg['tile-update-ticks'] === 'number' && cfg['tile-update-ticks'] < 1) err('roulette.tile-update-ticks', 'Must be at least 1')
      if (typeof cfg['steps-per-speed'] === 'number' && cfg['steps-per-speed'] < 1) err('roulette.steps-per-speed', 'Must be at least 1')
      if (typeof cfg['final-tick-length'] === 'number' && cfg['final-tick-length'] < 2) err('roulette.final-tick-length', 'Must be at least 2')
    } else if (type === 'CSGO' && isPlainObject(anim.csgo)) {
      const cfg = anim.csgo
      if (typeof cfg['tile-update-ticks'] === 'number' && cfg['tile-update-ticks'] < 1) err('csgo.tile-update-ticks', 'Must be at least 1')
      if (typeof cfg['steps-per-speed'] === 'number' && cfg['steps-per-speed'] < 1) err('csgo.steps-per-speed', 'Must be at least 1')
      if (typeof cfg['final-tick-length'] === 'number' && cfg['final-tick-length'] < 2) err('csgo.final-tick-length', 'Must be at least 2')
      if (typeof cfg['close-delay-ticks'] === 'number' && cfg['close-delay-ticks'] < 0) err('csgo.close-delay-ticks', 'Must not be negative')
    } else if (type === 'SLOT_MACHINE' && isPlainObject(anim['slot-machine'])) {
      const cfg = anim['slot-machine']
      if (typeof cfg['spin-ticks'] === 'number' && cfg['spin-ticks'] < 1) err('slot-machine.spin-ticks', 'Must be at least 1')
      if (typeof cfg['reel-steps'] === 'number' && cfg['reel-steps'] < 1) err('slot-machine.reel-steps', 'Must be at least 1')
      if (typeof cfg['reel-stagger'] === 'number' && cfg['reel-stagger'] < 1) err('slot-machine.reel-stagger', 'Must be at least 1')
      if (typeof cfg['close-delay-ticks'] === 'number' && cfg['close-delay-ticks'] < 0) err('slot-machine.close-delay-ticks', 'Must not be negative')
    } else if (type === 'MATCH' && isPlainObject(anim.match)) {
      const cfg = anim.match
      if (typeof cfg.rows === 'number' && (cfg.rows < 1 || cfg.rows > 6)) err('match.rows', 'Must be between 1 and 6')
      if (typeof cfg['match-count'] === 'number' && (cfg['match-count'] < 2 || cfg['match-count'] > 9)) err('match.match-count', 'Must be between 2 and 9')
      if (typeof cfg['close-delay-ticks'] === 'number' && cfg['close-delay-ticks'] < 0) err('match.close-delay-ticks', 'Must not be negative')
    } else if (type === 'MENU' && isPlainObject(anim.menu)) {
      const cfg = anim.menu
      if (typeof cfg.rows === 'number' && (cfg.rows < 1 || cfg.rows > 6)) err('menu.rows', 'Must be between 1 and 6')
      const minR = typeof cfg['min-rewards'] === 'number' ? cfg['min-rewards'] : 1
      const maxR = typeof cfg['max-rewards'] === 'number' ? cfg['max-rewards'] : 5
      if (minR < 1) err('menu.min-rewards', 'Must be at least 1')
      if (maxR < minR) err('menu.max-rewards', 'Must be at least min-rewards')
    } else if (type === 'ENCLOSE' && isPlainObject(anim.enclose)) {
      const cfg = anim.enclose
      if (typeof cfg.rows === 'number' && (cfg.rows < 1 || cfg.rows > 6)) err('enclose.rows', 'Must be between 1 and 6')
      if (typeof cfg['reward-amount'] === 'number' && cfg['reward-amount'] < 1) err('enclose.reward-amount', 'Must be at least 1')
      if (typeof cfg['update-ticks'] === 'number' && cfg['update-ticks'] < 1) err('enclose.update-ticks', 'Must be at least 1')
    } else if ((type === 'DISCOVER' || type === 'DISCOVER_EULA') && isPlainObject(anim.discover)) {
      const cfg = anim.discover
      if (typeof cfg.rows === 'number' && (cfg.rows < 1 || cfg.rows > 6)) err('discover.rows', 'Must be between 1 and 6')
      const minR = typeof cfg['min-rewards'] === 'number' ? cfg['min-rewards'] : 1
      const maxR = typeof cfg['max-rewards'] === 'number' ? cfg['max-rewards'] : 4
      if (minR < 1) err('discover.min-rewards', 'Must be at least 1')
      if (maxR < minR) err('discover.max-rewards', 'Must be at least min-rewards')
    } else if (type === 'EXTENSION') {
      if (typeof anim.extension !== 'string' || !anim.extension.trim()) err('extension', 'Must name a registered extension animation (namespace:name)')
    } else if (!KNOWN_ANIMATION_TYPES.has(type)) {
      err('type', `Unknown animation type '${anim.type}'${hint(type, [...KNOWN_ANIMATION_TYPES])}`)
    }
    runAnimSchemaCheck()
    return problems
  }
  const size = typeof anim['inventory-size'] === 'number' ? anim['inventory-size'] : 27
  if (size < 9 || size > 54 || size % 9 !== 0) {
    err('inventory-size', 'Must be a multiple of 9 between 9 and 54')
  }
  if (typeof anim['default-frame-ticks'] === 'number' && (!Number.isInteger(anim['default-frame-ticks']) || anim['default-frame-ticks'] < 1)) {
    err('default-frame-ticks', 'Must be at least 1')
  }
  if (typeof anim['auto-close-ticks'] === 'number' && (!Number.isInteger(anim['auto-close-ticks']) || anim['auto-close-ticks'] < 0)) {
    err('auto-close-ticks', 'Must be >= 0')
  }
  const expectedRows = Math.floor(size / 9)
  const stages = anim.stages ?? []
  if (!Array.isArray(stages)) {
    err('stages', 'Expected a list')
    runAnimSchemaCheck()
    return problems
  }
  if (stages.length === 0) {
    err('stages', 'Animation must define at least one stage')
    runAnimSchemaCheck()
    return problems
  }

  const syms = asObject(anim.symbols, 'symbols', err)
  const fillers = asObject(anim.fillers, 'fillers', err)
  const randomReward = typeof syms['random-reward'] === 'string' ? syms['random-reward'] : 'R'
  const rewardSymbols = Array.isArray(syms['reward-symbols']) ? syms['reward-symbols'].filter((s) => typeof s === 'string') : ['R1']
  const knownSymbols = new Set([
    typeof syms.air === 'string' ? syms.air : 'A',
    randomReward,
    ...rewardSymbols,
    typeof syms['random-filler'] === 'string' ? syms['random-filler'] : 'RF',
    typeof syms['select-reward'] === 'string' ? syms['select-reward'] : 'RS',
    typeof syms['open-selected-reward'] === 'string' ? syms['open-selected-reward'] : 'OS',
    typeof syms['reveal-reward'] === 'string' ? syms['reveal-reward'] : 'RR',
    typeof syms['selected-reveal-reward'] === 'string' ? syms['selected-reveal-reward'] : 'SR',
    typeof syms['next-stage'] === 'string' ? syms['next-stage'] : 'NS',
    ...Object.keys(fillers),
  ])
  const rewardPrefix = randomReward

  stages.forEach((stage, i) => {
    const base = `stages[${i}]`
    if (!isPlainObject(stage)) {
      err(base, 'Expected a stage object')
      return
    }
    const stay = typeof stage['stay-ticks'] === 'number' ? stage['stay-ticks'] : 0
    if (stay < -1 || stay > 12000) err(`${base}.stay-ticks`, 'Must be between -1 and 12000')
    const rep = typeof stage['repeat-stage'] === 'number' ? stage['repeat-stage'] : 0
    if (rep < 0) {
      err(`${base}.repeat-stage`, 'Must be >= 0')
    } else if (rep > 0) {
      if (rep === i + 1) err(`${base}.repeat-stage`, 'A stage cannot repeat itself')
      else if (rep > stages.length) err(`${base}.repeat-stage`, `Stage #${rep} does not exist`)
      const times = typeof stage['repeat-times'] === 'number' ? stage['repeat-times'] : 0
      if (!Number.isFinite(times) || times < 1) err(`${base}.repeat-times`, 'Must be at least 1 when repeat-stage is set')
    } else {
      const grid = asArray(stage.grid, `${base}.grid`, err)
      if (Array.isArray(stage.grid ?? []) && grid.length === 0) {
        warn(`${base}.grid`, 'Stage has an empty grid and does not repeat another stage')
      } else if (grid.length > 0) {
        if (grid.length !== expectedRows) {
          err(`${base}.grid`, `Grid has ${grid.length} rows but inventory-size (${size}) expects ${expectedRows}`)
        }
        grid.forEach((row, r) => {
          if (typeof row !== 'string') {
            err(`${base}.grid[${r}]`, `Expected a string, got ${typeLabel(row)}`)
            return
          }
          const cols = row.split(',').map((s) => s.trim())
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
    asArray(stage['reward-slots'], `${base}.reward-slots`, err).forEach((coord, ci) => {
      if (typeof coord !== 'string') {
        err(`${base}.reward-slots[${ci}]`, `Expected a coordinate string, got ${typeLabel(coord)}`)
        return
      }
      const m = coord.trim().match(/^(\d+)\s*,\s*(\d+)$/)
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

  runAnimSchemaCheck()

  return problems
}
