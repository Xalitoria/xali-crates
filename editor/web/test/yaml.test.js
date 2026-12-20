import test from 'node:test'
import assert from 'node:assert/strict'
import { dumpYaml, formatScalar, parseYaml } from '../src/yaml.js'
import { starterAnimation, starterCrate } from '../src/schema.js'

test('round-trips starterCrate cleanly through dumpYaml and parseYaml', () => {
  const crate = starterCrate()
  const text = dumpYaml(crate)
  const parsed = parseYaml(text)
  assert.deepEqual(parsed, crate)
})

test('round-trips starterAnimation cleanly through dumpYaml and parseYaml', () => {
  const anim = starterAnimation()
  const text = dumpYaml(anim)
  const parsed = parseYaml(text)
  assert.deepEqual(parsed, anim)
})

test('parses comments, quoted strings, booleans, numbers, and flow arrays', () => {
  const input = `
# crate config
enabled: true
display-name: "&dMagic: #1 Crate"
weight: 12.5
empty-list: []
tags: [a, "b: c", 42]
nested:
  null-val: null
  single: 'it''s fine'
`
  const parsed = parseYaml(input)
  assert.equal(parsed.enabled, true)
  assert.equal(parsed['display-name'], '&dMagic: #1 Crate')
  assert.equal(parsed.weight, 12.5)
  assert.deepEqual(parsed['empty-list'], [])
  assert.deepEqual(parsed.tags, ['a', 'b: c', 42])
  assert.equal(parsed.nested['null-val'], null)
  assert.equal(parsed.nested.single, "it's fine")
})

test('round-trips tricky scalar strings including ` #` comments, empty strings, and keywords', () => {
  const cases = [
    'Rank #1',
    'a #b',
    'plain',
    '',
    ' ',
    ' leading',
    'trailing ',
    'true',
    'false',
    'null',
    '~',
    'yes',
    'no',
    'on',
    'off',
    '0',
    '42',
    '-3.14',
    'a: b',
    'ends:',
    'ends#',
    '#starts',
    '&amp',
    '*star',
    '[VIP]',
    '{#58e4f0}',
    'quote "here"',
    "single 'here'",
    'line1\nline2',
    'tab\there',
  ]
  for (const value of cases) {
    const dumped = dumpYaml({ k: value })
    const parsed = parseYaml(dumped)
    assert.deepEqual(parsed, { k: value }, `failed round-trip for ${JSON.stringify(value)} -> ${dumped}`)
  }
})

test('parseYaml fails closed on bad indentation, trailing lines, anchors, tags, unterminated flow, bad escapes, and duplicates', () => {
  assert.throws(() => parseYaml('a: 1\n  b: 2\n'), /line 2.*indentation/i)
  assert.throws(() => parseYaml('a:\n  b: 1\n c: 2\n'), /line 3/i)
  assert.throws(() => parseYaml('- a\nb: 1\n'), /line 2/i)
  assert.throws(() => parseYaml('b: [x,\n y]\n'), /line 1.*unterminated/i)
  assert.throws(() => parseYaml('b: {a: 1\n'), /line 1.*unterminated/i)
  assert.throws(() => parseYaml('a: *ref\n'), /line 1.*anchor/i)
  assert.throws(() => parseYaml('a: &x 1\n'), /line 1.*anchor/i)
  assert.throws(() => parseYaml('a: !custom foo\n'), /line 1.*tag/i)
  assert.throws(() => parseYaml('a: "\\q"\n'), /line 1/i)
  assert.throws(() => parseYaml('\ta: 1\n'), /line 1.*tab/i)
  assert.throws(() => parseYaml('a:\n \tb: 1\n'), /line 2.*tab/i)
  assert.throws(() => parseYaml('a: "one" "two"\n'), /line 1.*trailing/i)
  assert.throws(() => parseYaml('a: 1\na: 2\n'), /line 2.*Duplicate/i)
  assert.throws(() => parseYaml('a: {x: 1, x: 2}\n'), /line 1.*Duplicate/i)
})

test('parseYaml supports document markers, preserves block scalars, and rejects content after ...', () => {
  const input = [
    '---',
    'title: "Crate"',
    'desc: |',
    '  line 1 # keep #58e4f0',
    '',
    '    indented # also kept',
    '...',
    '# trailing comment is allowed',
  ].join('\n')
  const parsed = parseYaml(input)
  assert.equal(parsed.title, 'Crate')
  assert.equal(parsed.desc, 'line 1 # keep #58e4f0\n\n  indented # also kept\n')

  assert.throws(() => parseYaml('a: 1\n...\nb: 2\n'), /line 3/i)
  assert.throws(() => parseYaml('...\nb: 2\n'), /line 2/i)
  assert.deepEqual(parseYaml('---\n...\n'), {})
})

test('parseYaml handles folding/chomping, apostrophes, flow roots, quoted list keys, nested arrays, and rejects non-finite numbers', () => {
  assert.equal(parseYaml('a: |-\n  hello\n\n').a, 'hello')
  assert.equal(parseYaml('a: |\n  hello\n\n').a, 'hello\n')
  assert.equal(parseYaml('a: |+\n  hello\n').a, 'hello\n')
  assert.equal(parseYaml('a: |+\n  hello\n\n').a, 'hello\n\n')
  assert.equal(parseYaml('a: >-\n  one\n  two\n\n  three\n').a, 'one two\nthree')
  assert.equal(parseYaml('a: >-\n  one\n\n  two\n').a, 'one\ntwo')
  assert.equal(parseYaml('a: >-\n  one\n    code\n  two\n').a, 'one\n  code\ntwo')

  assert.equal(parseYaml("title: Player's Crate # comment").title, "Player's Crate")
  assert.equal(parseYaml("title: 'Player''s #1' # comment").title, "Player's #1")
  assert.throws(() => parseYaml('weight: 1e400'), /non-finite/i)

  assert.deepEqual(parseYaml(dumpYaml({})), {})
  assert.deepEqual(parseYaml(dumpYaml([])), [])
  assert.deepEqual(parseYaml(dumpYaml({ x: [[]] })), { x: [[]] })
  assert.deepEqual(parseYaml('- "material": diamond\n  amount: 2\n'), [{ material: 'diamond', amount: 2 }])
  assert.deepEqual(parseYaml(dumpYaml({ items: [{ 'a:b': 'c', d: 1 }] })), { items: [{ 'a:b': 'c', d: 1 }] })
  assert.deepEqual(parseYaml('- "not: a map"\n'), ['not: a map'])

  // Flow collections: apostrophes inside plain scalars, compact quoted-key JSON mappings, empty entries rejected.
  assert.deepEqual(parseYaml("lines: [Player's Crate]"), { lines: ["Player's Crate"] })
  assert.deepEqual(parseYaml("lines: [King's Crate, Queen's Crate]"), { lines: ["King's Crate", "Queen's Crate"] })
  assert.deepEqual(parseYaml("meta: {a: King's, b: Queen's}"), { meta: { a: "King's", b: "Queen's" } })
  assert.deepEqual(parseYaml('{"enabled":true,"name":"x"}'), { enabled: true, name: 'x' })
  assert.throws(() => parseYaml('a: [first,,second]'), /empty entry/i)
  assert.throws(() => parseYaml('a: [,first]'), /empty entry/i)

  // Block scalar indicator ordering and EOF without trailing newline.
  assert.equal(parseYaml('a: |2-\n  hi\n').a, 'hi')
  assert.equal(parseYaml('a: >2-\n  one\n  two\n').a, 'one two')
  assert.equal(parseYaml('a: |\n  end').a, 'end')
  assert.equal(parseYaml('a: |+\n  end').a, 'end')

  // Block scalar whitespace-only lines and physical EOF line breaks (matching YAML 1.2 / PyYAML).
  assert.equal(parseYaml('lore: |+\n  end\n  ').lore, 'end\n')
  assert.equal(parseYaml('lore: |+\n  end\n  \n').lore, 'end\n\n')
  assert.equal(parseYaml('lore: |+\n  body\n   ').lore, 'body\n ')
  assert.equal(parseYaml('lore: |2-\n  a\n     \n  b').lore, 'a\n   \nb')
  assert.equal(parseYaml('lore: |-\n  body\n   ').lore, 'body\n ')
  assert.equal(parseYaml('lore: |+\n  body\n   \n').lore, 'body\n \n')
  assert.equal(parseYaml('lore: |+\n  \n').lore, '\n')
  assert.equal(parseYaml('lore: |+\n  ').lore, '')
  assert.equal(parseYaml('lore: >2-\n  a\n     \n  b').lore, 'a\n   \nb')

  // YAML 1.2 double-quoted escapes and literal tab inside double-quoted strings.
  assert.equal(parseYaml('a: "\\e[0m"').a, '\x1b[0m')
  assert.equal(parseYaml('a: "\\x41\\0\\a\\v\\ \\/\\N\\_\\L\\P"').a, 'A\0\x07\v /\u0085\u00a0\u2028\u2029')
  assert.equal(parseYaml('a: "\\u0042\\U0001F600"').a, 'B😀')
  assert.equal(parseYaml('a: "col1\tcol2"').a, 'col1\tcol2')
  assert.throws(() => parseYaml('a: "\\U00110000"'), /out of range/i)

  // kaml numeric forms, unsafe integer rejection, and YAML 1.1/1.2 numeric-looking string quoting.
  assert.equal(parseYaml('n: .5').n, 0.5)
  assert.equal(parseYaml('n: +1').n, 1)
  assert.equal(parseYaml('n: 0x1F').n, 31)
  assert.equal(parseYaml('n: 0o10').n, 8)
  assert.equal(parseYaml('n: 1.').n, 1)
  assert.equal(parseYaml('n: 1_000').n, 1000)
  assert.equal(parseYaml('n: 9007199254740991').n, 9007199254740991)
  assert.throws(() => parseYaml('n: 9007199254740993'), /safe precision/i)
  assert.throws(() => parseYaml('n: 12345678901234567890'), /safe precision/i)
  assert.throws(() => parseYaml('n: 0x20000000000001'), /safe precision/i)
  assert.throws(() => formatScalar(NaN), RangeError)
  assert.throws(() => formatScalar(Infinity), RangeError)
  for (const numLike of ['0x10', '010', '1_000', '.5', '+5', '1.', '.inf', '-.Inf', '.nan']) {
    const dumped = formatScalar(numLike)
    assert.ok(dumped.startsWith('"') && dumped.endsWith('"'), `expected ${numLike} to be quoted, got ${dumped}`)
    assert.equal(parseYaml(`v: ${dumped}`).v, numLike)
  }
  assert.equal(formatScalar('30s'), '30s')

  // Control chars (C0/DEL/C1) and Unicode line breaks must be escaped, never emitted raw; '...' must round-trip.
  const ctrl = 'a\0b\x07c\x1b[31md\x7fe\u0085f\x9fg\u2028h\u2029i'
  const dumpedCtrl = dumpYaml({ msg: ctrl, [ctrl]: 'k' })
  assert.equal(/[\x00-\x08\x0b\x0c\x0e-\x1f\x7f-\x9f\u2028\u2029]/.test(dumpedCtrl), false, `raw control char emitted: ${JSON.stringify(dumpedCtrl)}`)
  assert.deepEqual(parseYaml(dumpedCtrl), { msg: ctrl, [ctrl]: 'k' })
  assert.equal(dumpYaml('...'), '"..."')
  assert.throws(() => parseYaml(dumpYaml('...')), /expected 'key: value'/i)
  assert.deepEqual(parseYaml(dumpYaml({ '...': '...' })), { '...': '...' })
  assert.deepEqual(parseYaml(dumpYaml(['...'])), ['...'])
  assert.deepEqual(parseYaml(dumpYaml({ k: '---' })), { k: '---' })

  // YAML_FLOAT rejects trailing/consecutive/adjacent underscores while keeping valid digit-grouped floats.
  assert.equal(parseYaml('n: 1_000.5_0').n, 1000.5)
  assert.equal(parseYaml('n: 1e1_0').n, 1e10)
  for (const expStr of ['1e1_0', '1_0e1_0', '1.5e1_0', '1.5e+1_0', '1.5e-1_0', '.5e1_0']) {
    const dumped = formatScalar(expStr)
    assert.ok(dumped.startsWith('"') && dumped.endsWith('"'), `expected ${expStr} to be quoted, got ${dumped}`)
    assert.deepEqual(parseYaml(dumpYaml({ v: expStr, list: [expStr], [expStr]: 'ok' })), { v: expStr, list: [expStr], [expStr]: 'ok' })
  }
  for (const badFloat of ['1.21_', '1__0.5', '1_.5', '1._5', '._5', '1._', '1e1_', '1_e5']) {
    assert.equal(parseYaml(`v: ${badFloat}`).v, badFloat, `expected ${badFloat} to stay a string`)
    assert.equal(parseYaml(`v: ${formatScalar(badFloat)}`).v, badFloat)
  }

  // Float/scientific unsafe integers, bare non-finite literals, and invalid single-quoted strings fail closed.
  for (const bad of ['a: 9007199254740993.0', 'a: -9007199254740992.0', 'a: 1e18']) {
    assert.throws(() => parseYaml(bad), (e) => e.name === 'ParseError' && /safe/.test(e.message))
  }
  assert.throws(() => formatScalar(9007199254740992), RangeError)
  assert.throws(() => dumpYaml({ n: 1e18 }), RangeError)
  for (const lit of ['.inf', '+.inf', '-.inf', '.Inf', '.INF', '.nan', '.NaN', '-.nan']) {
    assert.throws(() => parseYaml(`name: ${lit}`), (e) => e.name === 'ParseError' && /non-finite/.test(e.message))
    assert.equal(parseYaml(`name: ${formatScalar(lit)}`).name, lit)
  }
  assert.throws(() => parseYaml("name: 'a' 'b'"), (e) => e.name === 'ParseError' && /trailing/.test(e.message))
  assert.throws(() => parseYaml("'a' 'b': 1"), (e) => e.name === 'ParseError' && /trailing/.test(e.message))
  assert.throws(() => parseYaml("items: ['a' 'b']"), (e) => e.name === 'ParseError' && /trailing/.test(e.message))
  assert.equal(parseYaml("name: 'it''s'").name, "it's")
  for (const bad of ['a: 1e-400', 'a: 1e-999', 'a: -5e-325', 'a: 0.001e-325']) {
    assert.throws(() => parseYaml(bad), (e) => e.name === 'ParseError' && /underflows/.test(e.message))
  }
  assert.deepEqual(parseYaml('a: 0\nb: 0.0\nc: 0e999\nd: 0.0e-999'), { a: 0, b: 0, c: 0, d: 0 })

  // YAML 1.2 Core Schema (matching kaml): exact-case bool/null literals only; yes/no/on/off and mixed-case stay strings.
  assert.deepEqual(
    parseYaml('a: Yes\nb: NO\nc: on\nd: Off\ne: true\nf: True\ng: TRUE\nh: false\ni: False\nj: FALSE\nk: tRuE\nl: FaLsE\nm: Null\nn: nUlL\n'),
    { a: 'Yes', b: 'NO', c: 'on', d: 'Off', e: true, f: true, g: true, h: false, i: false, j: false, k: 'tRuE', l: 'FaLsE', m: null, n: 'nUlL' },
  )
  for (const word of ['yes', 'Yes', 'no', 'NO', 'on', 'off']) {
    assert.ok(formatScalar(word).startsWith('"'), `formatScalar(${word}) stays defensively quoted`)
  }
})

test('parseYaml deterministic seeded mutations throw only ParseError and preserve untouched sentinel keys', () => {
  const seeds = [
    'enabled: true\nweight: 10\nname: "Rank #1"\n',
    'rewards:\n  a:\n    weight: 5\n  b:\n    weight: 15\n',
    'items:\n  - material: diamond\n    amount: 3\n',
  ]
  for (const seed of seeds) {
    const parsed = parseYaml(seed)
    assert.deepEqual(parseYaml(dumpYaml(parsed)), parsed)
  }

  let state = 0x13579bdf
  const nextRand = () => { state = (Math.imul(state, 1664525) + 1013904223) >>> 0; return state }
  const alphabet = [' ', '  ', '\n', '#', ':', '"', "'", '[', ']', '{', '}', '-', '&', '*', '!', 'x', '1']

  for (let i = 0; i < 120; i++) {
    const base = seeds[i % seeds.length]
    const at = nextRand() % (base.length + 1)
    const token = alphabet[nextRand() % alphabet.length]
    const mutated = `sentinel_key: keep_me\n${base.slice(0, at)}${token}${base.slice(at)}`
    try {
      const res = parseYaml(mutated)
      assert.equal(typeof res, 'object')
      assert.notEqual(res, null)
      assert.equal(res.sentinel_key, 'keep_me')
    } catch (err) {
      assert.equal(err.name, 'ParseError', `unexpected error ${err.name}: ${err.message}`)
    }
  }
})
