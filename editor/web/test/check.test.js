import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { rewardProbabilities, validateAnimation, validateCrate } from '../src/check.js'
import { starterAnimation, starterCrate } from '../src/schema.js'

const schema = JSON.parse(readFileSync(new URL('../schema.json', import.meta.url), 'utf8'))

test('starter crate and animation pass validation with zero errors', () => {
  const crate = starterCrate()
  const anim = starterAnimation()
  const crateProblems = validateCrate('starter', crate, {
    builtinAnimations: ['csgo', 'roulette'],
    knownAnimations: ['starburst'],
    knownCrates: ['starter'],
  })
  assert.equal(crateProblems.filter((p) => p.severity === 'ERROR').length, 0)

  const animProblems = validateAnimation('starburst', anim)
  assert.equal(animProblems.filter((p) => p.severity === 'ERROR').length, 0)
})

test('rewardProbabilities excludes fallback-only and guaranteed rewards from weight pool', () => {
  const { totalWeight, percentages } = rewardProbabilities({
    rewards: {
      a: { weight: 30 },
      b: { weight: 70 },
      fb: { weight: 50, 'fallback-only': true },
      g: { weight: 10, guaranteed: true },
    },
  })
  assert.equal(totalWeight, 100)
  assert.equal(percentages.a, 30)
  assert.equal(percentages.b, 70)
  assert.equal(percentages.fb, 0)
  assert.equal(percentages.g, 100)
})

test('validateCrate flags bad durations, missing fallback rewards, and self-referencing multi-crates', () => {
  const problems = validateCrate('bad', {
    cooldown: { duration: 'not-a-duration' },
    display: { kind: 'ENTITY', entity: null },
    opening: { animation: 'unknown_anim', 'required-slots': 99 },
    rewards: {
      r1: { weight: -1, fallback: { permission: 'p', reward: 'missing' } },
    },
  }, { builtinAnimations: ['csgo'] })
  const paths = new Set(problems.map((p) => p.path))
  assert.ok(paths.has('cooldown.duration'))
  assert.ok(paths.has('display.entity'))
  assert.ok(paths.has('opening.required-slots'))
  assert.ok(paths.has('rewards.r1.weight'))
  assert.ok(paths.has('rewards.r1.fallback.reward'))

  const multi = validateCrate('hub', { 'multi-crate': { enabled: true, crates: ['hub'] } })
  assert.ok(multi.some((p) => p.path === 'multi-crate.crates[0]' && p.severity === 'ERROR'))
})

test('validateAnimation checks 9-column grids and repeat loops', () => {
  const problems = validateAnimation('bad', {
    'inventory-size': 27,
    stages: [
      { grid: ['A,A,A'] },
      { 'repeat-stage': 2, 'repeat-times': 1 },
    ],
  })
  assert.ok(problems.some((p) => p.path === 'stages[0].grid[0]' && p.severity === 'ERROR'))
  assert.ok(problems.some((p) => p.path === 'stages[1].repeat-stage' && p.severity === 'ERROR'))
})

test('validateAnimation accepts built-in engine types without stages and validates engine bounds', () => {
  assert.deepEqual(
    validateAnimation('csgo', { type: 'CSGO', 'inventory-title': null, csgo: { 'tile-update-ticks': 2, 'final-tick-length': 11 } }),
    [],
  )
  const bad = validateAnimation('bad-csgo', { type: 'CSGO', csgo: { 'tile-update-ticks': 0, 'final-tick-length': 1 } })
  assert.ok(bad.some((p) => p.path === 'csgo.tile-update-ticks' && p.severity === 'ERROR'))
  assert.ok(bad.some((p) => p.path === 'csgo.final-tick-length' && p.severity === 'ERROR'))
})

test('validateAnimation validates EXTENSION presets and validateCrate accepts namespaced extension animation ids', () => {
  assert.deepEqual(
    validateAnimation('meteor', { type: 'EXTENSION', extension: 'cinematic:meteor', settings: { height: '14' } }),
    [],
  )
  const missing = validateAnimation('meteor', { type: 'EXTENSION', extension: '' })
  assert.ok(missing.some((p) => p.path === 'extension' && p.severity === 'ERROR'))

  const crateProblems = validateCrate('vip', {
    enabled: true,
    obtain: 'STATIC',
    key: { required: true },
    opening: { animation: 'cinematic:meteor' },
    rewards: { gem: { weight: 10, 'display-item': { material: 'diamond' } } },
  }, { builtinAnimations: ['csgo'] })
  assert.ok(!crateProblems.some((p) => p.path === 'opening.animation'))
})

test('validateAnimation rejects unknown AnimationConfig.type and honors AnimationSymbols schema keys', () => {
  const badType = validateAnimation('typo', { type: 'ROULETE' })
  assert.ok(badType.some((p) => p.path === 'type' && p.severity === 'ERROR' && p.message.includes('ROULETTE')))

  const anim = {
    type: 'STAGES',
    'inventory-size': 9,
    symbols: {
      air: 'X',
      'random-reward': 'Q',
      'reward-symbols': ['Z1', 'Z2'],
      'random-filler': 'F',
      'select-reward': 'C',
      'open-selected-reward': 'O',
      'reveal-reward': 'V',
      'selected-reveal-reward': 'S',
      'next-stage': 'N',
    },
    stages: [{ grid: ['X,Q,Z1,Z2,F,C,O,V,S'] }],
  }
  const problems = validateAnimation('custom-syms', anim, { schema })
  assert.deepEqual(problems, [])

  // Confirm all expected AnimationSymbols keys exist in schema.json
  const symKeys = new Set(schema.types.AnimationSymbols.fields.map((f) => f.key))
  for (const k of ['air', 'random-reward', 'reward-symbols', 'random-filler', 'select-reward', 'open-selected-reward', 'reveal-reward', 'selected-reveal-reward', 'next-stage']) {
    assert.ok(symKeys.has(k), `AnimationSymbols missing ${k}`)
  }
})

test('validateCrate and validateAnimation report unknown keys with hints and enforce schema min/max bounds', () => {
  const crateProbs = validateCrate('typo', {
    enabled: true,
    obtain: 'STATIC',
    display_name: 'oops',
    rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } },
  }, { schema })
  assert.ok(crateProbs.some((p) => p.path === 'display_name' && p.severity === 'WARNING' && p.message.includes('display-name')))

  // Verify ParticleConfig bounds (including range-x and speed, previously unvalidated without schema)
  const pMin = validateCrate('bounds', {
    enabled: true,
    obtain: 'STATIC',
    effects: { particles: [{ type: 'flame', 'range-x': -1, speed: 99 }] },
    rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } },
  }, { schema })
  assert.ok(pMin.some((p) => p.path === 'effects.particles[0].range-x' && p.severity === 'ERROR'))
  assert.ok(pMin.some((p) => p.path === 'effects.particles[0].speed' && p.severity === 'ERROR'))

  // Walk every bounded numeric field reachable from CrateConfig / AnimationConfig and confirm out-of-range triggers ERROR
  function buildAt(rootType, targetType, targetField, badValue, seen = new Set()) {
    if (seen.has(rootType)) return null
    seen.add(rootType)
    const def = schema.types[rootType]
    if (!def?.fields) return null
    if (rootType === targetType) return { [targetField]: badValue }
    for (const f of def.fields) {
      if (f.type.kind === 'object') {
        const sub = buildAt(f.type.type, targetType, targetField, badValue, new Set(seen))
        if (sub) return { [f.key]: sub }
      } else if (f.type.kind === 'list' && f.type.of.kind === 'object') {
        const sub = buildAt(f.type.of.type, targetType, targetField, badValue, new Set(seen))
        if (sub) return { [f.key]: [sub] }
      } else if (f.type.kind === 'map' && f.type.of.kind === 'object') {
        const sub = buildAt(f.type.of.type, targetType, targetField, badValue, new Set(seen))
        if (sub) return { [f.key]: { k: sub } }
      }
    }
    return null
  }
  let checked = 0
  for (const [tName, def] of Object.entries(schema.types)) {
    for (const f of def.fields ?? []) {
      if (f.type.kind !== 'int' && f.type.kind !== 'number') continue
      if (f.min === undefined && f.max === undefined) continue
      const bad = f.min !== undefined ? f.min - 1 : f.max + 1
      const crateDoc = buildAt('CrateConfig', tName, f.key, bad)
      const animDoc = crateDoc ? null : buildAt('AnimationConfig', tName, f.key, bad)
      const probs = crateDoc
        ? validateCrate('b', crateDoc, { schema })
        : animDoc ? validateAnimation('b', animDoc, { schema }) : []
      assert.ok(probs.some((p) => p.severity === 'ERROR' && p.path.endsWith(f.key)), `Expected ERROR for ${tName}.${f.key}=${bad}`)
      checked++
    }
  }
  assert.ok(checked >= 50, `Expected at least 50 bounded schema fields checked, got ${checked}`)
})

test('validateCrate still runs schema checks on multi-crate configs', () => {
  const probs = validateCrate('bundle', {
    enabled: true,
    'multi-crate': { enabled: true, crates: ['a'] },
    'bogus-key': 1,
    effects: { particles: [{ type: 'flame', speed: 99 }] },
  }, { schema, knownCrates: ['a'] })
  assert.equal(probs.some((p) => p.path === 'rewards'), false, 'multi-crate should take early-return path and skip rewards warning')
  assert.ok(probs.some((p) => p.path === 'bogus-key' && p.severity === 'WARNING'))
  assert.ok(probs.some((p) => p.path === 'effects.particles[0].speed' && p.severity === 'ERROR'))
})

test('validators are total over wrong-shaped values and enforce strict schema types, nullability, and required fields', () => {
  const badCrate = validateCrate('bad', {
    enabled: null,
    'display-name': ['hello'],
    opening: { 'bonus-chances': 'nope', 'reward-count': true },
    ambient: 'wrong',
    tiers: [],
    rewards: 'not-a-map',
    effects: { particles: 5, actions: [{}] },
  }, { schema })
  assert.ok(badCrate.some((p) => p.path === 'enabled' && p.severity === 'ERROR'))
  assert.ok(badCrate.some((p) => p.path === 'display-name' && p.severity === 'ERROR'))
  assert.ok(badCrate.some((p) => p.path === 'opening.bonus-chances' && p.severity === 'ERROR'))
  assert.ok(badCrate.some((p) => p.path === 'opening.reward-count' && p.severity === 'ERROR'))
  assert.ok(badCrate.some((p) => p.path === 'rewards' && p.severity === 'ERROR'))
  assert.ok(badCrate.some((p) => p.path === 'effects.actions[0].type' && p.severity === 'ERROR'))
  assert.ok(badCrate.some((p) => p.path === 'effects.actions[0].value' && p.severity === 'ERROR'))

  const badAnim = validateAnimation('bad', {
    type: 'STAGES',
    symbols: 123,
    fillers: [],
    stages: [{ grid: 42, 'reward-slots': '1,1' }],
  }, { schema })
  assert.ok(badAnim.some((p) => p.path === 'stages[0].grid' && p.severity === 'ERROR'))
  assert.ok(badAnim.some((p) => p.path === 'stages[0].reward-slots' && p.severity === 'ERROR'))

  // Warnings must not mask schema ERRORs; null collection elements, lowercase enums, and `{toString: 1}` are rejected safely.
  const hostile = { toString: 1 }
  const hostileProbs = validateCrate('hostile', {
    enabled: true,
    obtain: 'dynamic',
    'crate-item': { material: hostile, color: hostile },
    opening: { animation: 123 },
    rewards: {
      bad: null,
      r: { weight: hostile, rarity: hostile, commands: [null], 'display-item': { material: 'diamond' } },
    },
  }, { schema, builtinAnimations: ['csgo'] })
  assert.ok(hostileProbs.some((p) => p.path === 'opening.animation' && p.severity === 'ERROR'))
  assert.ok(hostileProbs.some((p) => p.path === 'obtain' && p.severity === 'ERROR' && /DYNAMIC/.test(p.message)))
  assert.ok(hostileProbs.some((p) => p.path === 'rewards.bad' && p.severity === 'ERROR'))
  assert.ok(hostileProbs.some((p) => p.path === 'rewards.r.commands[0]' && p.severity === 'ERROR'))
  assert.deepEqual(
    validateCrate('nullrew', { enabled: true, rewards: null }, { schema }).filter((p) => p.path === 'rewards' && p.severity === 'ERROR').length >= 1,
    true,
  )
  const hostileAnim = validateCrate('ha', { enabled: true, opening: { animation: hostile } }, { schema, builtinAnimations: ['csgo'] })
  assert.ok(hostileAnim.some((p) => p.path === 'opening.animation' && p.severity === 'ERROR'))
  const lowerAnim = validateAnimation('la', { type: 'csgo' }, { schema })
  assert.ok(lowerAnim.some((p) => p.path === 'type' && p.severity === 'ERROR' && /CSGO/.test(p.message)))
})
