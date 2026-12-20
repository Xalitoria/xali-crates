// Clean, dependency-free, fail-closed YAML serializer & parser covering the subset used by XaliCrates configs
// (nested mappings, lists of scalars/objects, inline [] / {}, block scalars | / >, quoted strings,
// numbers, booleans, nulls, document markers --- / ..., and comments).

import { isSafeKey, ParseError, underflowsToZero, UNSAFE_KEYS } from './shared/util.js'

const NEEDS_QUOTE = /(?:^[\s&*!|>'"%@`?,\-#{\[\]}]|[\s:#]$|:\s|\s#|[\x00-\x1f\x7f-\x9f\u2028\u2029]|^\.\.\.$|^$)/
const YAML_BOOL_OR_NULL = /^(?:true|false|yes|no|on|off|null|~)$/i
const YAML_INT_DEC = /^[+-]?(?:0|[1-9](?:_?\d)*)$/
const YAML_INT_HEX = /^[+-]?0x[0-9a-fA-F](?:_?[0-9a-fA-F])*$/i
const YAML_INT_OCT = /^[+-]?0o[0-7](?:_?[0-7])*$/i
const YAML_FLOAT = /^[+-]?(?:(?:\d(?:_?\d)*\.(?:\d(?:_?\d)*)?|\.\d(?:_?\d)*)(?:[eE][+-]?\d(?:_?\d)*)?|\d(?:_?\d)*[eE][+-]?\d(?:_?\d)*)$/
const YAML_NON_FINITE = /^[+-]?\.(?:inf|nan)$/i
// Quotes any bare string that YAML 1.1 or 1.2 loaders could parse as a number (including 010, 0x10, 1_000, .5, +5, 1., .inf, .nan).
const YAML_NUMBER_LIKE = /^(?:[-+]?(?:0[xXoObB][0-9a-fA-F_]+|0\d+|(?:\d[\d_]*\.[\d_]*|\.\d[\d_]*)(?:[eE][+-]?[\d_]+)?|\d[\d_]*(?:[eE][+-]?[\d_]+)?)|[-+]?\.(?:inf|nan))$/i
const MAX_SAFE_BIG = BigInt(Number.MAX_SAFE_INTEGER)
const MIN_SAFE_BIG = BigInt(Number.MIN_SAFE_INTEGER)

const SIMPLE_ESCAPES = {
  '0': '\0',
  a: '\x07',
  b: '\b',
  t: '\t',
  '\t': '\t',
  n: '\n',
  v: '\v',
  f: '\f',
  r: '\r',
  e: '\x1b',
  ' ': ' ',
  '"': '"',
  '/': '/',
  '\\': '\\',
  N: '\u0085',
  _: '\u00a0',
  L: '\u2028',
  P: '\u2029',
}

function unescapeDoubleQuoted(raw, lineNo) {
  let out = ''
  let i = 1
  while (i < raw.length) {
    const ch = raw[i]
    if (ch === '"') {
      if (i !== raw.length - 1) throw new ParseError('unexpected trailing characters after double-quoted string', lineNo)
      return out
    }
    if (ch === '\\') {
      i++
      if (i >= raw.length) throw new ParseError('unterminated escape in double-quoted string', lineNo)
      const esc = raw[i]
      if (Object.hasOwn(SIMPLE_ESCAPES, esc)) {
        out += SIMPLE_ESCAPES[esc]
        i++
      } else if (esc === 'x' || esc === 'u' || esc === 'U') {
        const len = esc === 'x' ? 2 : esc === 'u' ? 4 : 8
        const hex = raw.slice(i + 1, i + 1 + len)
        if (hex.length !== len || !/^[0-9a-fA-F]+$/.test(hex)) {
          throw new ParseError(`invalid \\${esc} escape in double-quoted string`, lineNo)
        }
        const cp = Number.parseInt(hex, 16)
        if (cp > 0x10ffff) throw new ParseError(`Unicode code point out of range in \\${esc}${hex}`, lineNo)
        out += esc === 'U' ? String.fromCodePoint(cp) : String.fromCharCode(cp)
        i += 1 + len
      } else {
        throw new ParseError(`invalid escape sequence '\\${esc}' in double-quoted string`, lineNo)
      }
      continue
    }
    out += ch
    i++
  }
  throw new ParseError('unterminated double-quoted string', lineNo)
}

function unescapeSingleQuoted(raw, lineNo) {
  let out = ''
  let i = 1
  while (i < raw.length) {
    const ch = raw[i]
    if (ch === "'") {
      if (raw[i + 1] === "'") {
        out += "'"
        i += 2
        continue
      }
      if (i !== raw.length - 1) throw new ParseError('unexpected trailing characters after single-quoted string', lineNo)
      return out
    }
    out += ch
    i++
  }
  throw new ParseError('unterminated single-quoted string', lineNo)
}

function parseYamlNumber(s, lineNo) {
  const isHex = YAML_INT_HEX.test(s)
  const isOct = !isHex && YAML_INT_OCT.test(s)
  if (isHex || isOct || YAML_INT_DEC.test(s)) {
    const clean = s.replaceAll('_', '').replace(/^\+/, '')
    const neg = clean.startsWith('-')
    const mag = neg ? clean.slice(1) : clean
    const big = neg ? -BigInt(mag) : BigInt(mag)
    if (big > MAX_SAFE_BIG || big < MIN_SAFE_BIG) {
      throw new ParseError(`integer '${s}' exceeds safe precision (±2^53 - 1); quote it as a string`, lineNo)
    }
    return Number(big)
  }
  if (YAML_NON_FINITE.test(s)) {
    throw new ParseError(`non-finite YAML literal '${s}' is not supported; quote it as a string`, lineNo)
  }
  if (YAML_FLOAT.test(s)) {
    const clean = s.replaceAll('_', '')
    const n = Number(clean)
    if (!Number.isFinite(n)) throw new ParseError(`non-finite YAML number '${s}'`, lineNo)
    if (underflowsToZero(clean, n)) {
      throw new ParseError(`number '${s}' underflows to zero; quote it as a string`, lineNo)
    }
    if (Number.isInteger(n) && !Number.isSafeInteger(n)) {
      throw new ParseError(`number '${s}' exceeds safe integer precision (±2^53 - 1); quote it as a string`, lineNo)
    }
    return n
  }
  return undefined
}

function safeSet(obj, key, value, lineNo = null) {
  if (UNSAFE_KEYS.has(key)) throw new ParseError(`Forbidden YAML key: ${key}`, lineNo)
  if (Object.hasOwn(obj, key)) throw new ParseError(`Duplicate YAML key '${key}'`, lineNo)
  Object.defineProperty(obj, key, { value, enumerable: true, writable: true, configurable: true })
}

const quoteYamlString = (s) => JSON.stringify(s).replace(
  /[\x7f-\x9f\u2028\u2029]/g,
  (ch) => `\\u${ch.charCodeAt(0).toString(16).padStart(4, '0')}`,
)

export function formatScalar(value) {
  if (value === null || value === undefined) return 'null'
  if (typeof value === 'boolean') return value ? 'true' : 'false'
  if (typeof value === 'number') {
    if (!Number.isFinite(value)) throw new RangeError(`Cannot serialize non-finite YAML number: ${value}`)
    if (Number.isInteger(value) && !Number.isSafeInteger(value)) {
      throw new RangeError(`Cannot serialize unsafe integer YAML number: ${value}`)
    }
    return String(value)
  }
  const str = String(value)
  if (str.length === 0 || NEEDS_QUOTE.test(str) || YAML_BOOL_OR_NULL.test(str) || YAML_NUMBER_LIKE.test(str)) {
    return quoteYamlString(str)
  }
  return str
}

/** Serializes a JS value (CrateConfig or AnimationConfig object) into clean 2-space indented YAML. */
export function dumpYaml(value, indent = 0) {
  const pad = ' '.repeat(indent)
  if (value === null || value === undefined || typeof value !== 'object') {
    return formatScalar(value)
  }
  if (Array.isArray(value)) {
    if (value.length === 0) return '[]'
    return value.map((item) => {
      if (item !== null && typeof item === 'object' && !Array.isArray(item)) {
        const keys = Object.keys(item).filter((k) => item[k] !== undefined)
        if (keys.length === 0) return `${pad}- {}`
        const firstKey = keys[0]
        const firstVal = item[firstKey]
        const lines = []
        if (isCompoundNonEmpty(firstVal)) {
          lines.push(`${pad}- ${formatKey(firstKey)}:`)
          lines.push(dumpYaml(firstVal, indent + 4))
        } else {
          lines.push(`${pad}- ${formatKey(firstKey)}: ${dumpYaml(firstVal, indent + 4)}`)
        }
        for (let i = 1; i < keys.length; i++) {
          const k = keys[i]
          const v = item[k]
          if (isCompoundNonEmpty(v)) {
            lines.push(`${pad}  ${formatKey(k)}:`)
            lines.push(dumpYaml(v, indent + 4))
          } else {
            lines.push(`${pad}  ${formatKey(k)}: ${dumpYaml(v, indent + 4)}`)
          }
        }
        return lines.join('\n')
      }
      if (Array.isArray(item)) {
        return item.length === 0 ? `${pad}- []` : `${pad}-\n${dumpYaml(item, indent + 2)}`
      }
      return `${pad}- ${formatScalar(item)}`
    }).join('\n')
  }

  const keys = Object.keys(value).filter((k) => value[k] !== undefined)
  if (keys.length === 0) return '{}'
  return keys.map((k) => {
    const v = value[k]
    if (isCompoundNonEmpty(v)) {
      return `${pad}${formatKey(k)}:\n${dumpYaml(v, indent + 2)}`
    }
    return `${pad}${formatKey(k)}: ${dumpYaml(v, indent + 2)}`
  }).join('\n')
}

function isCompoundNonEmpty(v) {
  if (v === null || typeof v !== 'object') return false
  if (Array.isArray(v)) return v.length > 0
  return Object.keys(v).some((k) => v[k] !== undefined)
}

function formatKey(key) {
  if (/^[a-zA-Z0-9_-]+$/.test(key) && isSafeKey(key) && !YAML_BOOL_OR_NULL.test(key) && !YAML_NUMBER_LIKE.test(key)) return key
  return quoteYamlString(key)
}

// ---- Parser

function stripComment(line) {
  let inSingle = false
  let inDouble = false
  let canStartQuote = true
  let flowDepth = 0
  for (let i = 0; i < line.length; i++) {
    const ch = line[i]
    if (inDouble) {
      if (ch === '\\') i++
      else if (ch === '"') inDouble = false
    } else if (inSingle) {
      if (ch === "'" && line[i + 1] === "'") i++
      else if (ch === "'") inSingle = false
    } else if (ch === ' ' || ch === '\t') {
      continue
    } else if (canStartQuote && ch === '"') {
      inDouble = true
      canStartQuote = false
    } else if (canStartQuote && ch === "'") {
      inSingle = true
      canStartQuote = false
    } else if (ch === '#' && (i === 0 || /\s/.test(line[i - 1]))) {
      return line.slice(0, i)
    } else if (ch === '[' || ch === '{') {
      flowDepth++
      canStartQuote = true
    } else if (ch === ']' || ch === '}') {
      flowDepth = Math.max(0, flowDepth - 1)
      canStartQuote = false
    } else if (ch === ',') {
      canStartQuote = flowDepth > 0
    } else if (ch === ':' && (flowDepth > 0 || i + 1 === line.length || /\s/.test(line[i + 1]))) {
      canStartQuote = true
    } else if (ch === '-' && canStartQuote && (i + 1 === line.length || /\s/.test(line[i + 1]))) {
      canStartQuote = true
    } else {
      canStartQuote = false
    }
  }
  return line
}

function parseScalar(raw, lineNo = null) {
  const s = raw.trim()
  // YAML 1.2 Core Schema (matching kaml on the server): exact-case null/bool literals only.
  if (s === '' || s === 'null' || s === 'Null' || s === 'NULL' || s === '~') return null
  if (s === 'true' || s === 'True' || s === 'TRUE') return true
  if (s === 'false' || s === 'False' || s === 'FALSE') return false
  if (s === '[]') return []
  if (s === '{}') return {}
  if (s.startsWith('&') || s.startsWith('*') || s.startsWith('!')) {
    throw new ParseError(`YAML anchors, aliases, and explicit tags are not supported ('${s.split(/\s/)[0]}')`, lineNo)
  }
  if (s.startsWith('"')) {
    if (s.length < 2) throw new ParseError('unterminated double-quoted string', lineNo)
    return unescapeDoubleQuoted(s, lineNo)
  }
  if (s.startsWith("'")) {
    if (s.length < 2) throw new ParseError('unterminated single-quoted string', lineNo)
    return unescapeSingleQuoted(s, lineNo)
  }
  if (s.startsWith('[')) {
    if (!s.endsWith(']')) throw new ParseError('unterminated flow list (multi-line flow collections are not supported)', lineNo)
    const inner = s.slice(1, -1).trim()
    if (!inner) return []
    return splitFlow(inner, lineNo).map((part) => parseScalar(part, lineNo))
  }
  if (s.startsWith('{')) {
    if (!s.endsWith('}')) throw new ParseError('unterminated flow mapping (multi-line flow collections are not supported)', lineNo)
    const inner = s.slice(1, -1).trim()
    if (!inner) return {}
    const obj = {}
    for (const part of splitFlow(inner, lineNo)) {
      const idx = findColon(part, true)
      if (idx < 0) throw new ParseError(`invalid flow mapping entry '${part.trim()}'`, lineNo)
      const k = parseKey(part.slice(0, idx), lineNo)
      safeSet(obj, k, parseScalar(part.slice(idx + 1), lineNo), lineNo)
    }
    return obj
  }
  const num = parseYamlNumber(s, lineNo)
  if (num !== undefined) return num
  return s
}

function splitFlow(text, lineNo = null) {
  const out = []
  let cur = ''
  let depth = 0
  let q = null
  let canStartQuote = true
  let afterClosingQuote = false
  for (let i = 0; i < text.length; i++) {
    const ch = text[i]
    if (q) {
      cur += ch
      if (q === '"' && ch === '\\') { cur += text[++i] ?? '' }
      else if (q === "'" && ch === "'" && text[i + 1] === "'") { cur += text[++i] }
      else if (ch === q) { q = null; afterClosingQuote = true }
    } else if (ch === ' ' || ch === '\t') {
      cur += ch
    } else if (canStartQuote && (ch === '"' || ch === "'")) {
      q = ch
      canStartQuote = false
      afterClosingQuote = false
      cur += ch
    } else if (ch === '[' || ch === '{') {
      depth++
      canStartQuote = true
      afterClosingQuote = false
      cur += ch
    } else if (ch === ']' || ch === '}') {
      depth--
      if (depth < 0) throw new ParseError(`unexpected '${ch}' in flow collection`, lineNo)
      canStartQuote = false
      afterClosingQuote = false
      cur += ch
    } else if (ch === ',' && depth === 0) {
      if (!cur.trim()) throw new ParseError('empty entry in flow collection', lineNo)
      out.push(cur)
      cur = ''
      canStartQuote = true
      afterClosingQuote = false
    } else if (ch === ',') {
      canStartQuote = true
      afterClosingQuote = false
      cur += ch
    } else if (ch === ':' && (afterClosingQuote || i + 1 === text.length || /\s/.test(text[i + 1]))) {
      canStartQuote = true
      afterClosingQuote = false
      cur += ch
    } else {
      canStartQuote = false
      afterClosingQuote = false
      cur += ch
    }
  }
  if (q) throw new ParseError('unterminated quoted string in flow collection', lineNo)
  if (depth !== 0) throw new ParseError('unbalanced brackets in flow collection', lineNo)
  if (cur.trim()) out.push(cur)
  return out
}

function findColon(text, inFlow = false) {
  let q = null
  let canStartQuote = true
  let flowDepth = 0
  let afterClosingQuote = false
  for (let i = 0; i < text.length; i++) {
    const ch = text[i]
    if (q) {
      if (q === '"' && ch === '\\') i++
      else if (q === "'" && ch === "'" && text[i + 1] === "'") i++
      else if (ch === q) { q = null; afterClosingQuote = true }
    } else if (ch === ' ' || ch === '\t') {
      continue
    } else if (canStartQuote && (ch === '"' || ch === "'")) {
      q = ch
      canStartQuote = false
      afterClosingQuote = false
    } else if (ch === '[' || ch === '{') {
      flowDepth++
      canStartQuote = true
      afterClosingQuote = false
    } else if (ch === ']' || ch === '}') {
      flowDepth = Math.max(0, flowDepth - 1)
      canStartQuote = false
      afterClosingQuote = false
    } else if (ch === ',' && flowDepth > 0) {
      canStartQuote = true
      afterClosingQuote = false
    } else if (ch === ':' && flowDepth === 0 && ((inFlow && afterClosingQuote) || i === text.length - 1 || /\s/.test(text[i + 1]))) {
      return i
    } else if (ch === ':' && flowDepth > 0) {
      canStartQuote = true
      afterClosingQuote = false
    } else {
      canStartQuote = false
      afterClosingQuote = false
    }
  }
  return -1
}

function parseKey(raw, lineNo = null) {
  const s = raw.trim()
  if ((s.startsWith('"') && s.endsWith('"')) || (s.startsWith("'") && s.endsWith("'"))) {
    return String(parseScalar(s, lineNo))
  }
  if (s.startsWith('"') || s.startsWith("'")) {
    throw new ParseError('unterminated quoted key', lineNo)
  }
  return s
}

function isBlockScalarHeader(val) {
  return /^[|>](?:[+-][1-9]?|[1-9][+-]?)?$/.test(val)
}

/**
 * Parses a YAML string into plain JS objects, arrays, and primitives.
 * Fails closed: throws `ParseError` on unexpected indentation, trailing unconsumed lines,
 * duplicate keys, anchors/aliases/tags, or unterminated strings/flow collections.
 */
export function parseYaml(text) {
  const normalized = String(text ?? '').replace(/\r\n?/g, '\n')
  const hasFinalNewline = normalized.endsWith('\n')
  const rawLines = hasFinalNewline ? normalized.slice(0, -1).split('\n') : normalized.split('\n')
  const totalLines = rawLines.length
  let rawIdx = 0

  function peekNext() {
    while (rawIdx < totalLines) {
      const line = rawLines[rawIdx]
      if (/^[ \t]*#/.test(line) || !line.trim()) { rawIdx++; continue }
      const cleaned = stripComment(line)
      const trimmed = cleaned.trim()
      if (!trimmed) { rawIdx++; continue }
      if (/^ *\t/.test(line)) {
        throw new ParseError('YAML indentation cannot use tabs (use spaces)', rawIdx + 1)
      }
      const indent = cleaned.length - cleaned.trimStart().length
      if (indent === 0 && (trimmed === '---' || trimmed === '...')) {
        return { lineNo: rawIdx + 1, indent: 0, text: trimmed, marker: true, raw: line }
      }
      return { lineNo: rawIdx + 1, indent, text: trimmed, marker: false, raw: line }
    }
    return null
  }

  function consume() {
    const entry = peekNext()
    if (entry) rawIdx++
    return entry
  }

  // Consume optional leading `---` document start marker.
  const first = peekNext()
  if (!first) return {}
  if (first.marker && first.text === '---') {
    rawIdx++
  } else if (first.marker && first.text === '...') {
    rawIdx++
    const afterEnd = peekNext()
    if (afterEnd) throw new ParseError(`unexpected trailing content after '...': '${afterEnd.text}'`, afterEnd.lineNo)
    return {}
  }

  function readBlockScalar(parentIndent, header) {
    const folded = header.startsWith('>')
    const chomp = header.includes('-') ? 'strip' : header.includes('+') ? 'keep' : 'clip'
    const explicitMatch = /\d+/.exec(header)
    let blockIndent = explicitMatch ? parentIndent + Number(explicitMatch[0]) : null
    const collected = []

    while (rawIdx < totalLines) {
      const line = rawLines[rawIdx]
      const hasBreak = rawIdx + 1 < totalLines || hasFinalNewline
      if (line.trim() === '') {
        collected.push({ blank: true, raw: line, hasBreak })
        rawIdx++
        continue
      }
      const indent = line.length - line.trimStart().length
      if (indent <= parentIndent) break
      if (blockIndent === null) blockIndent = indent
      if (indent < blockIndent) break
      // Preserve raw content (including `#` and relative indentation beyond `blockIndent`).
      collected.push({ blank: false, text: line.slice(blockIndent), hasBreak })
      rawIdx++
    }

    // Resolve whitespace-only lines against `blockIndent`: whitespace past the block indent is content.
    const resolved = collected.map((entry) => {
      if (!entry.blank) return entry
      if (blockIndent !== null && entry.raw.length > blockIndent) {
        return { blank: false, text: entry.raw.slice(blockIndent), hasBreak: entry.hasBreak }
      }
      return { blank: true, text: '', hasBreak: entry.hasBreak }
    })

    let trailingBreaks = 0
    while (resolved.length > 0 && resolved[resolved.length - 1].blank) {
      const popped = resolved.pop()
      if (popped.hasBreak) trailingBreaks++
    }
    if (resolved.length === 0) return chomp === 'keep' ? '\n'.repeat(trailingBreaks) : ''

    let body
    if (!folded) {
      body = resolved.map((c) => (c.blank ? '' : c.text)).join('\n')
    } else {
      const parts = []
      let prevMore = false
      let blanks = 0
      let seenContent = false
      for (const cur of resolved) {
        if (cur.blank) {
          blanks++
          continue
        }
        const curMore = cur.text.startsWith(' ') || cur.text.startsWith('\t')
        if (!seenContent) {
          parts.push('\n'.repeat(blanks), cur.text)
          seenContent = true
        } else if (prevMore || curMore) {
          parts.push('\n'.repeat(blanks + 1), cur.text)
        } else {
          parts.push(blanks === 0 ? ' ' : '\n'.repeat(blanks), cur.text)
        }
        prevMore = curMore
        blanks = 0
      }
      body = parts.join('')
    }
    const lastContent = resolved[resolved.length - 1]
    const totalTrailingBreaks = (lastContent.hasBreak ? 1 : 0) + trailingBreaks
    if (chomp === 'strip' || totalTrailingBreaks === 0) return body
    if (chomp === 'keep') return body + '\n'.repeat(totalTrailingBreaks)
    return `${body}\n`
  }

  function parseValue(valPart, keyIndent, lineNo) {
    if (valPart === '') {
      const next = peekNext()
      if (next && !next.marker && next.indent > keyIndent) return parseBlock(next.indent)
      if (next && !next.marker && next.indent === keyIndent && (next.text === '-' || next.text.startsWith('- '))) {
        return parseList(keyIndent)
      }
      return null
    }
    if (isBlockScalarHeader(valPart)) return readBlockScalar(keyIndent, valPart)
    const value = parseScalar(valPart, lineNo)
    const next = peekNext()
    if (next && !next.marker && next.indent > keyIndent) {
      throw new ParseError(`unexpected indentation (got ${next.indent} spaces after scalar value)`, next.lineNo)
    }
    return value
  }

  function parseBlock(minIndent) {
    const next = peekNext()
    if (!next || next.marker || next.indent < minIndent) return null
    if (next.text.startsWith('{') || next.text.startsWith('[')) {
      consume()
      return parseScalar(next.text, next.lineNo)
    }
    if (next.text === '-' || next.text.startsWith('- ')) return parseList(next.indent)
    return parseMap(next.indent)
  }

  function parseList(listIndent) {
    const arr = []
    while (true) {
      const entry = peekNext()
      if (!entry || entry.marker || entry.indent !== listIndent) break
      if (entry.text !== '-' && !entry.text.startsWith('- ')) break
      consume()
      const afterDash = entry.text.slice(1)
      const rest = afterDash.trim()
      const keyIndent = listIndent + 1 + (afterDash.length - afterDash.trimStart().length)
      if (!rest) {
        const next = peekNext()
        arr.push(next && !next.marker && next.indent > listIndent ? parseBlock(next.indent) : null)
        continue
      }
      const colon = findColon(rest)
      if (colon >= 0 && !rest.startsWith('[') && !rest.startsWith('{')) {
        const obj = {}
        const k = parseKey(rest.slice(0, colon), entry.lineNo)
        const valPart = rest.slice(colon + 1).trim()
        safeSet(obj, k, parseValue(valPart, keyIndent, entry.lineNo), entry.lineNo)

        const peekSub = peekNext()
        const subIndent = peekSub && !peekSub.marker && peekSub.indent > listIndent ? peekSub.indent : keyIndent
        while (true) {
          const sub = peekNext()
          if (!sub || sub.marker || sub.indent !== subIndent) break
          if (sub.text === '-' || sub.text.startsWith('- ')) break
          consume()
          const c = findColon(sub.text)
          if (c < 0) throw new ParseError(`expected 'key: value', got '${sub.text}'`, sub.lineNo)
          const sk = parseKey(sub.text.slice(0, c), sub.lineNo)
          const sv = sub.text.slice(c + 1).trim()
          safeSet(obj, sk, parseValue(sv, subIndent, sub.lineNo), sub.lineNo)
        }
        arr.push(obj)
      } else if (isBlockScalarHeader(rest)) {
        arr.push(readBlockScalar(listIndent, rest))
      } else {
        arr.push(parseScalar(rest, entry.lineNo))
        const next = peekNext()
        if (next && !next.marker && next.indent > listIndent) {
          throw new ParseError('unexpected indentation after list item', next.lineNo)
        }
      }
    }
    return arr
  }

  function parseMap(mapIndent) {
    const obj = {}
    while (true) {
      const entry = peekNext()
      if (!entry || entry.marker || entry.indent !== mapIndent) break
      if (entry.text === '-' || entry.text.startsWith('- ')) break
      consume()
      const colon = findColon(entry.text)
      if (colon < 0) throw new ParseError(`expected 'key: value', got '${entry.text}'`, entry.lineNo)
      const key = parseKey(entry.text.slice(0, colon), entry.lineNo)
      const valPart = entry.text.slice(colon + 1).trim()
      safeSet(obj, key, parseValue(valPart, mapIndent, entry.lineNo), entry.lineNo)
    }
    return obj
  }

  const start = peekNext()
  if (!start) return {}
  if (start.marker && start.text === '...') {
    rawIdx++
    const afterEnd = peekNext()
    if (afterEnd) throw new ParseError(`unexpected trailing content after '...': '${afterEnd.text}'`, afterEnd.lineNo)
    return {}
  }
  const result = parseBlock(start.indent)

  // Fail closed if any non-comment lines remain unconsumed (including content after an optional `...`).
  const trailing = peekNext()
  if (trailing) {
    if (trailing.marker && trailing.text === '...') {
      rawIdx++
      const afterEnd = peekNext()
      if (afterEnd) throw new ParseError(`unexpected trailing content after '...': '${afterEnd.text}'`, afterEnd.lineNo)
    } else {
      throw new ParseError(`unexpected indentation or trailing content '${trailing.text}'`, trailing.lineNo)
    }
  }
  return result
}
