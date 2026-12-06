import { test } from 'node:test'
import assert from 'node:assert/strict'
import { loadModel } from '../src/shared/bake.js'
import { Pack, buildFont } from '../src/shared/pack.js'

test('loadModel caches resolved models and missing nulls per assets instance', async () => {
  const reads = []
  const assets = {
    async json(ns, kind, path) {
      reads.push(`${ns}:${kind}/${path}`)
      if (ns === 'minecraft' && path === 'item/generated') return { parent: 'minecraft:builtin/generated' }
      if (ns === 'minecraft' && path === 'item/diamond') return { parent: 'minecraft:item/generated', textures: { layer0: 'minecraft:item/diamond' } }
      return null
    },
  }

  const first = await loadModel(assets, 'minecraft:item/diamond')
  const second = await loadModel(assets, 'item/diamond')
  assert.equal(first, second, 'canonical key hits cache')
  assert.deepEqual(reads, ['minecraft:models/item/diamond', 'minecraft:models/item/generated'])

  const missing1 = await loadModel(assets, 'minecraft:item/does_not_exist')
  const missing2 = await loadModel(assets, 'minecraft:item/does_not_exist')
  assert.equal(missing1, null)
  assert.equal(missing2, null)
  assert.equal(reads.filter((r) => r.includes('does_not_exist')).length, 1, 'missing model cached as null')
})

test('Pack.glyphFontIndex indexes bitmap chars without decoding PNGs and prioritizes minecraft:default', () => {
  const fakeZip = { list: () => ['assets/minecraft/font/default.json', 'assets/nexo/font/icons.json'], has: () => false }
  const fonts = new Map([
    ['nexo:icons', [{ type: 'bitmap', file: 'nexo:icon.png', chars: ['\uE001\uE002'] }]],
    ['minecraft:default', [{ type: 'bitmap', file: 'minecraft:def.png', chars: ['\uE001\u0000'] }]],
  ])
  const pack = new Pack(fakeZip, fonts, 'crates-test-pack')
  const index = pack.glyphFontIndex()
  assert.equal(index.get('\uE001'), 'minecraft:default', 'minecraft:default wins when both define a char')
  assert.equal(index.get('\uE002'), 'nexo:icons')
  assert.equal(index.has('\u0000'), false, 'null placeholder chars are skipped')
  assert.equal(pack.fontCache.size, 0, 'no font PNGs decoded')
})

test('Pack.dispose closes shared glyph ImageBitmaps once and clears caches', async () => {
  let closedCount = 0
  const fakeImg = { close() { closedCount++ } }
  const fakeZip = { list: () => [], has: () => false }
  const pack = new Pack(fakeZip, new Map(), 'crates-test-pack')
  pack.fontCache.set('minecraft:default', Promise.resolve({
    glyphs: new Map([
      ['a', { image: fakeImg }],
      ['b', { image: fakeImg }],
    ]),
  }))
  pack.glyphFontIndex()
  pack.dispose()
  await new Promise((r) => setTimeout(r, 10))
  assert.equal(closedCount, 1, 'shared ImageBitmap closed once')
  assert.equal(pack.fontCache.size, 0)
  assert.equal(pack._glyphFontIndex, null)
})

test('buildFont preserves provider priority order under concurrent decoding', async () => {
  const delays = { 'first.png': 30, 'second.png': 5 }
  const fakeLoad = async (file) => {
    await new Promise((r) => setTimeout(r, delays[file] ?? 0))
    return {
      image: { width: 8, height: 8, source: file },
      pixels: new Uint8ClampedArray(8 * 8 * 4).fill(255),
    }
  }
  const font = await buildFont([
    { type: 'bitmap', file: 'first.png', chars: ['A'] },
    { type: 'bitmap', file: 'second.png', chars: ['AB'] },
  ], fakeLoad)
  assert.equal(font.glyphs.get('A').image.source, 'first.png')
  assert.equal(font.glyphs.get('B').image.source, 'second.png')
})
