import test from 'node:test'
import assert from 'node:assert/strict'
import { clearLiveRegistries, resolveSuggestions, setLiveRegistries } from '../src/suggestions.js'

const sampleCtx = () => ({
  info: {
    builtinAnimations: ['csgo', 'instant', 'roulette'],
    providedAnimations: ['csgo', 'roulette', 'starburst'],
  },
  schema: {
    builtinAnimations: ['csgo', 'instant', 'roulette'],
    providedAnimations: ['csgo', 'roulette', 'starburst'],
  },
  activeCrateId: 'starter',
  activeRewardId: 'hero_blade',
  activeAnimationId: 'starburst',
  store: {
    crates: {
      starter: {
        'display-name': '&dStarter Crate',
        enabled: true,
        tiers: {
          common: { 'display-name': '&aCommon' },
          legendary: { 'display-name': '&6Legendary' },
        },
        rewards: {
          hero_blade: { 'display-item': { name: '&bHero Blade' }, rarity: 'legendary' },
          emeralds: { 'display-item': { name: '&aEmerald Stack' }, rarity: 'common' },
          mystery: { 'display-item': { name: '&dMystery Box' }, rarity: 'default' },
        },
      },
      vote: { 'display-name': '&aVote Crate', enabled: true, tiers: { mythic: { 'display-name': '&5Mythic' } }, rewards: {} },
      hub: { 'display-name': '&eHub', enabled: true, 'multi-crate': { enabled: true }, rewards: {} },
    },
    animations: {
      csgo: { type: 'CSGO', csgo: { 'spin-steps': 30 } },
      starburst: {
        symbols: { 'reward-symbols': ['R1', 'R2'] },
        fillers: { F: { material: 'purple_stained_glass_pane' }, G: { material: 'gold_block' } },
        stages: [{}, {}, {}],
      },
      vip_spin: { type: 'CSGO', csgo: { 'spin-steps': 40 } },
    },
  },
})

test('resolveSuggestions distinguishes provided, custom, fallback, and instant animations', () => {
  const fn = resolveSuggestions({ typeName: 'OpeningConfig', fieldKey: 'animation', ctx: sampleCtx() })
  assert.ok(fn)
  const opts = fn()
  const starburst = opts.find((o) => o.value === 'starburst')
  const csgo = opts.find((o) => o.value === 'csgo')
  const roulette = opts.find((o) => o.value === 'roulette')
  const instant = opts.find((o) => o.value === 'instant')
  const custom = opts.find((o) => o.value === 'vip_spin')
  assert.equal(starburst?.badge, 'provided')
  assert.equal(starburst?.meta, '3 stages')
  assert.equal(csgo?.badge, 'provided')
  assert.equal(csgo?.meta, 'csgo')
  assert.equal(roulette?.badge, 'provided')
  assert.equal(roulette?.meta, 'default')
  assert.equal(instant?.badge, 'built-in')
  assert.equal(instant?.label, 'No animation')
  assert.equal(custom?.badge, 'custom')
  assert.equal(custom?.meta, 'csgo')
})

test('resolveSuggestions provides crate-scoped tiers, rewards, and other crates', () => {
  const ctx = sampleCtx()

  const rarities = resolveSuggestions({ typeName: 'RewardConfig', fieldKey: 'rarity', ctx })()
  assert.deepEqual(rarities.map((o) => o.value), ['default', 'common', 'legendary'])
  assert.equal(rarities.find((o) => o.value === 'legendary')?.label, 'Legendary')

  const fallbacks = resolveSuggestions({ typeName: 'FallbackRewardConfig', fieldKey: 'reward', ctx })()
  assert.deepEqual(fallbacks.map((o) => o.value), ['emeralds', 'mystery'])
  assert.equal(fallbacks.find((o) => o.value === 'emeralds')?.label, 'Emerald Stack')

  const linked = resolveSuggestions({ typeName: 'RewardConfig', fieldKey: 'linked-rewards', kind: 'list', ctx })()
  assert.deepEqual(linked.map((o) => o.value), ['emeralds', 'mystery'])

  const keys = resolveSuggestions({ typeName: 'KeyConfig', fieldKey: 'accepted-keys', kind: 'list', ctx })()
  assert.deepEqual(keys.map((o) => o.value), ['hub', 'vote'])

  const multi = resolveSuggestions({ typeName: 'MultiCrateConfig', fieldKey: 'crates', kind: 'list', ctx })()
  assert.deepEqual(multi.map((o) => o.value), ['vote'])
})

test('resolveSuggestions provides animation-scoped fillers, symbols, and cross-crate rarities', () => {
  const ctx = sampleCtx()

  const fillers = resolveSuggestions({ typeName: 'UnselectedItemConfig', fieldKey: 'filler', ctx })()
  assert.deepEqual(fillers.map((o) => o.value), ['F', 'G'])
  assert.equal(fillers[0].label, 'purple_stained_glass_pane')

  const reset = resolveSuggestions({ typeName: 'AnimationStage', fieldKey: 'reset-rewards', kind: 'list', ctx })()
  assert.deepEqual(reset.map((o) => o.value), ['R1', 'R2'])

  const byRarity = resolveSuggestions({ typeName: 'OpenedSelectedItemConfig', fieldKey: 'by-rarity', kind: 'map-key', ctx })()
  assert.ok(byRarity.some((o) => o.value === 'mythic' && o.badge === 'crate tier'))
  assert.ok(byRarity.some((o) => o.value === 'legendary' && o.label === 'Legendary'))
})

test('resolveSuggestions covers Minecraft enum-like strings and merges live server registries', () => {
  clearLiveRegistries()
  assert.equal(resolveSuggestions({ typeName: 'CostConfig', fieldKey: 'currency' }), null)
  assert.equal(resolveSuggestions({ typeName: 'RewardRedeemConfig', fieldKey: 'voucher' }), null)

  assert.ok(resolveSuggestions({ typeName: 'PotionEffectSpec', fieldKey: 'effect' })().includes('speed'))
  assert.ok(resolveSuggestions({ typeName: 'AttributeSpec', fieldKey: 'attribute' })().includes('attack_damage'))
  assert.ok(resolveSuggestions({ typeName: 'AttributeSpec', fieldKey: 'operation' })().some((o) => o.value === 'ADD_NUMBER'))
  assert.ok(resolveSuggestions({ typeName: 'AttributeSpec', fieldKey: 'slot' })().some((o) => o.value === 'MAINHAND'))
  assert.ok(resolveSuggestions({ typeName: 'BannerPatternSpec', fieldKey: 'pattern' })().includes('creeper'))
  assert.ok(resolveSuggestions({ typeName: 'BannerPatternSpec', fieldKey: 'color' })().some((o) => o.value === 'RED' && o.swatch))
  assert.ok(resolveSuggestions({ typeName: 'FireworkConfig', fieldKey: 'shape' })().some((o) => o.value === 'STAR'))
  assert.ok(resolveSuggestions({ typeName: 'FireworkConfig', fieldKey: 'colors', kind: 'list' })().some((o) => o.value === 'AQUA' && o.swatch))
  assert.ok(resolveSuggestions({ typeName: 'CrateItem', fieldKey: 'flags', kind: 'list' })().some((o) => o.value === 'HIDE_ENCHANTS'))
  assert.ok(resolveSuggestions({ typeName: 'CrateMenusConfig', fieldKey: 'preview' })().some((o) => o.value === 'xalicrates:preview' && o.badge === 'provided'))
  assert.ok(resolveSuggestions({ typeName: 'LuckyChestConfig', fieldKey: 'worlds', kind: 'list' })().includes('world'))

  setLiveRegistries({
    currencies: ['gems', 'coins'],
    vouchers: ['vip_rank'],
    worlds: ['survival', 'spawn'],
    menus: ['xalicrates:preview', 'custom:crates'],
    extensionAnimations: ['cinematic:meteor'],
    extensionEffects: ['cinematic:beam'],
    extensionAmbientEffects: ['cinematic:halo'],
    extensionBehaviors: ['cinematic:pity'],
  })

  assert.deepEqual(resolveSuggestions({ typeName: 'CostConfig', fieldKey: 'currency' })().map((o) => o.value), ['gems', 'coins'])
  assert.deepEqual(resolveSuggestions({ typeName: 'RewardRedeemConfig', fieldKey: 'voucher' })().map((o) => o.value), ['vip_rank'])
  assert.deepEqual(resolveSuggestions({ typeName: 'LuckyChestConfig', fieldKey: 'worlds', kind: 'list' })(), ['survival', 'spawn'])
  const liveMenus = resolveSuggestions({ typeName: 'CrateMenusConfig', fieldKey: 'preview' })()
  assert.deepEqual(liveMenus.map((o) => o.value), ['xalicrates:preview', 'custom:crates'])
  assert.equal(liveMenus.find((o) => o.value === 'xalicrates:preview')?.badge, 'provided')
  assert.equal(liveMenus.find((o) => o.value === 'custom:crates')?.badge, 'server')

  const openingAnims = resolveSuggestions({ typeName: 'OpeningConfig', fieldKey: 'animation', ctx: sampleCtx() })()
  assert.ok(openingAnims.some((o) => o.value === 'cinematic:meteor' && o.badge === 'extension'))
  assert.deepEqual(resolveSuggestions({ typeName: 'AnimationConfig', fieldKey: 'extension' })().map((o) => o.value), ['cinematic:meteor'])
  assert.deepEqual(resolveSuggestions({ typeName: 'CustomEffectConfig', fieldKey: 'type' })().map((o) => o.value), ['cinematic:beam', 'cinematic:halo'])
  assert.deepEqual(resolveSuggestions({ typeName: 'CrateBehaviorConfig', fieldKey: 'type' })().map((o) => o.value), ['cinematic:pity'])

  clearLiveRegistries()
})
