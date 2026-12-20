// Moving a picture glyph in a title: supports both raw space characters and Nexo `<shift:N>` tags.

import { shift, DEFAULT_FONT } from './fonts.js'
import { parseSafeNumber, safeText } from './util.js'

export function wrap(glyph, font) {
  return font && font !== DEFAULT_FONT ? `<font:${font}>${glyph}</font>` : glyph
}

const SHIFT_TAG_RE = /<(?:shift|s):(-?\d+)>/iy

/**
 * Reads the start of [text]: space characters or `<shift:N>` tags, the first picture glyph, and trailing shifts.
 */
export function parseHead(text, spaces, widthOf) {
  const src = safeText(text)
  const len = src.length
  let i = 0
  let offset = 0

  const peekCodePoint = () => {
    if (i >= len) return null
    const ch = String.fromCodePoint(src.codePointAt(i))
    return { ch, size: ch.length }
  }

  const readShiftTag = () => {
    if (i >= len || src.charCodeAt(i) !== 60 /* '<' */) return null
    SHIFT_TAG_RE.lastIndex = i
    const match = SHIFT_TAG_RE.exec(src)
    if (!match) return null
    const parsed = parseSafeNumber(match[1], true)
    if (parsed === null) return null
    i += match[0].length
    return parsed
  }

  while (i < len) {
    const cp = peekCodePoint()
    if (cp && spaces.has(cp.ch)) {
      const next = offset + spaces.get(cp.ch)
      if (!Number.isSafeInteger(next)) return null
      offset = next
      i += cp.size
      continue
    }
    const tagShift = readShiftTag()
    if (tagShift !== null) {
      if (!Number.isSafeInteger(offset + tagShift)) return null
      offset += tagShift
      continue
    }
    break
  }
  if (i >= len) return null
  let font = null
  if (src.startsWith('<font:', i)) {
    const close = src.indexOf('>', i + 6)
    if (close < 0) return null
    font = src.slice(i + 6, close)
    i = close + 1
  }
  const glyphCp = peekCodePoint()
  const glyph = glyphCp ? glyphCp.ch : undefined
  const width = glyph === undefined ? null : widthOf(glyph, font)
  if (width === null || width === undefined) return null
  i += glyphCp.size
  if (font !== null) {
    if (!src.startsWith('</font>', i)) return null
    i += 7
  }
  let net = offset + width
  if (!Number.isSafeInteger(net)) return null
  while (i < len) {
    const cp = peekCodePoint()
    if (cp && spaces.has(cp.ch)) {
      const next = net + spaces.get(cp.ch)
      if (!Number.isSafeInteger(next)) return null
      net = next
      i += cp.size
      continue
    }
    const tagShift = readShiftTag()
    if (tagShift !== null) {
      if (!Number.isSafeInteger(net + tagShift)) return null
      net += tagShift
      continue
    }
    break
  }
  return { glyph, font, offset, width, net, rest: src.slice(i) }
}

export function realign(head, offset, spaces) {
  const before = shift(offset, spaces)
  const after = shift(head.net - (offset + head.width), spaces)
  return { text: before.text + wrap(head.glyph, head.font) + after.text + head.rest, rest: before.rest + after.rest }
}

export function insert(glyph, font, width, offset, text, spaces) {
  return realign({ glyph, font, offset: 0, width, net: 0, rest: text }, offset, spaces)
}
