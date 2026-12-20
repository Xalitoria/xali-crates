import test from 'node:test'
import assert from 'node:assert/strict'
import { normalizeCrateItem, renderEnv } from '../src/renderer.js'
import { boot } from '../src/app.js'
import { CratesTab } from '../src/cratesTab.js'
import { AnimationsTab } from '../src/animationsTab.js'
import { RawTab } from '../src/rawTab.js'
import { PackTab } from '../src/packTab.js'
import { dumpYaml, parseYaml } from '../src/yaml.js'

test('all web editor entry and tab modules load without broken imports', () => {
  assert.equal(typeof boot, 'function')
  assert.equal(typeof CratesTab, 'function')
  assert.equal(typeof AnimationsTab, 'function')
  assert.equal(typeof RawTab, 'function')
  assert.equal(typeof PackTab, 'function')
  assert.ok(renderEnv.assets)
  assert.ok(renderEnv.text)
  assert.ok(renderEnv.renderer)
})

test('normalizeCrateItem adapts CrateItem fields to shared editor icon and tooltip shape', () => {
  const item = normalizeCrateItem({
    material: 'diamond_sword',
    'custom-model-data': 42,
    enchantments: { sharpness: 5 },
    flags: ['HIDE_ENCHANTS'],
    'potion-effects': [{ effect: 'speed', amplifier: 1, duration: 200 }],
  })
  assert.equal(item.material, 'diamond_sword')
  assert.equal(item.model, 42)
  assert.deepEqual(item.enchants, { sharpness: 5 })
  assert.deepEqual(item.hide, ['enchantments'])
  assert.deepEqual(item.potion, [{ type: 'speed', amplifier: 1 }])
})

test('yaml.js quotes hex colors, CMI gradients, and bracketed names and rejects prototype keys', () => {
  const sample = {
    'display-name': '{#a0a>}&lVote Crate{#fff<}',
    color: '#ff5500',
    tag: '[VIP] Sword',
  }
  const dumped = dumpYaml(sample)
  const parsed = parseYaml(dumped)
  assert.deepEqual(parsed, sample)
  assert.throws(() => parseYaml('__proto__:\n  polluted: true\n'), /Forbidden YAML key/)
})
