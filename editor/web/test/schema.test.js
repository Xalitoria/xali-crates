import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { defaultObject, loadSchema } from '../src/schema.js'
import { runs, plain } from '../src/shared/mctext.js'

const schema = JSON.parse(readFileSync(new URL('../schema.json', import.meta.url), 'utf8'))

test('schema.json defines CrateConfig and AnimationConfig with defaults', () => {
  assert.equal(schema.crateRoot, 'CrateConfig')
  assert.equal(schema.animationRoot, 'AnimationConfig')
  assert.ok(schema.types.CrateConfig)
  assert.ok(schema.types.ItemProtectionOverride)
  assert.ok(schema.types.RewardConfig)
  assert.ok(schema.types.AnimationConfig)
  assert.ok(schema.types.AnimationStage)

  const crate = defaultObject(schema, 'CrateConfig')
  assert.deepEqual(crate['crate-protection'], { invulnerable: null, 'no-despawn': null, 'void-rescue': null })
  assert.deepEqual(crate.key.protection, { invulnerable: null, 'no-despawn': null, 'void-rescue': null })

  const reward = defaultObject(schema, 'RewardConfig')
  assert.equal(reward.weight, 10)
  assert.equal(reward.rarity, 'default')
  assert.equal(reward.redeem.mode, 'AUTO')
})

test('mctext renders legacy colors, hex, and Xali gradients', () => {
  assert.equal(plain('{#a0a>}&lXALI{#fff<}&f&lCRATES'), 'XALICRATES')
  const parsed = runs('&d&lStarter &#55ff55Crate')
  assert.ok(parsed.some((r) => r.color === '#ff55ff' && r.bold && r.text.includes('Starter')))
  assert.ok(parsed.some((r) => r.color === '#55ff55' && r.text.includes('Crate')))
})

test('loadSchema accepts plain and ?v= cache-busted schema paths and rejects traversal', async () => {
  const prevFetch = globalThis.fetch
  const requested = []
  globalThis.fetch = async (target) => {
    requested.push(target)
    return { ok: true, status: 200, json: async () => ({ crateRoot: 'CrateConfig', types: {} }) }
  }
  try {
    await loadSchema('./schema.json')
    await loadSchema('./schema.json?v=3a07698f')
    assert.deepEqual(requested, ['./schema.json', './schema.json?v=3a07698f'])

    await assert.rejects(() => loadSchema('../secret.json'), /Invalid schema path/)
    await assert.rejects(() => loadSchema('./schema.json?foo=bar'), /Invalid schema path/)
    await assert.rejects(() => loadSchema('https://evil.example/schema.json'), /Invalid schema path/)
  } finally {
    globalThis.fetch = prevFetch
  }
})
