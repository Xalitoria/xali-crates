// Reads a zip file in the browser without unpacking it all: the list of entries comes from the directory at the end, and an
// entry is only read (and inflated) when asked for. A resource pack can be a hundred megabytes; this keeps it on the disk.

const EOCD = 0x06054b50
const CENTRAL = 0x02014b50
const LOCAL = 0x04034b50
const MAX_UNCOMPRESSED_ENTRY = 64 * 1024 * 1024
const MAX_DIRECTORY_BYTES = 16 * 1024 * 1024

async function inflateBounded(stored, maxBytes) {
  const stream = new Blob([stored]).stream().pipeThrough(new DecompressionStream('deflate-raw'))
  const reader = stream.getReader()
  const chunks = []
  let total = 0
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      total += value.byteLength
      if (total > maxBytes) {
        await reader.cancel().catch(() => {})
        throw new Error('Zip entry exceeds the maximum decompressed size')
      }
      chunks.push(value)
    }
  } finally {
    reader.releaseLock?.()
  }
  const out = new Uint8Array(total)
  let offset = 0
  for (const chunk of chunks) {
    out.set(chunk, offset)
    offset += chunk.byteLength
  }
  return out
}

export class Zip {
  /** @param {Blob|import('./remote.js').RangeFile} blob anything with a size and `slice(start, end).arrayBuffer()` */
  constructor(blob, entries) {
    this.blob = blob
    this.entries = entries
  }

  /** @param {Blob} blob @returns {Promise<Zip>} */
  static async open(blob) {
    const tail = new DataView(await blob.slice(Math.max(0, blob.size - 65557)).arrayBuffer())
    let at = tail.byteLength - 22
    while (at >= 0) {
      if (tail.getUint32(at, true) === EOCD && at + 22 + tail.getUint16(at + 20, true) === tail.byteLength) break
      at--
    }
    if (at < 0) throw new Error('This is not a zip file')
    const count = tail.getUint16(at + 10, true)
    const size = tail.getUint32(at + 12, true)
    const offset = tail.getUint32(at + 16, true)
    if (count === 0xffff || size === 0xffffffff || offset === 0xffffffff) throw new Error('ZIP64 archives are not supported')
    if (size > MAX_DIRECTORY_BYTES) throw new Error('The zip directory exceeds the maximum allowed size')
    if (offset + size > blob.size) throw new Error('The zip directory is damaged')
    const directory = new DataView(await blob.slice(offset, offset + size).arrayBuffer())
    const decoder = new TextDecoder()
    const entries = new Map()
    let position = 0
    for (let i = 0; i < count; i++) {
      if (position + 46 > directory.byteLength) throw new Error('The zip directory is damaged')
      if (directory.getUint32(position, true) !== CENTRAL) throw new Error('The zip directory is damaged')
      const method = directory.getUint16(position + 10, true)
      const compressed = directory.getUint32(position + 20, true)
      const uncompressed = directory.getUint32(position + 24, true)
      const nameLength = directory.getUint16(position + 28, true)
      const extraLength = directory.getUint16(position + 30, true)
      const commentLength = directory.getUint16(position + 32, true)
      const local = directory.getUint32(position + 42, true)
      const nextPos = position + 46 + nameLength + extraLength + commentLength
      if (position + 46 + nameLength > directory.byteLength || nextPos > directory.byteLength) {
        throw new Error('The zip directory is damaged')
      }
      const name = decoder.decode(new Uint8Array(directory.buffer, directory.byteOffset + position + 46, nameLength))
      if (!name.endsWith('/')) entries.set(name, { method, compressed, uncompressed, local })
      position = nextPos
    }
    return new Zip(blob, entries)
  }

  has(path) { return this.entries.has(path) }

  /** The paths in the zip. */
  list() { return [...this.entries.keys()] }

  /** @returns {Promise<Uint8Array>} */
  async bytes(path) {
    const entry = this.entries.get(path)
    if (!entry) throw new Error(`${path} is not in the zip`)
    if (entry.local + 30 > this.blob.size) throw new Error('The zip is damaged')
    const header = new DataView(await this.blob.slice(entry.local, entry.local + 30).arrayBuffer())
    if (header.byteLength < 30 || header.getUint32(0, true) !== LOCAL) throw new Error('The zip is damaged')
    const start = entry.local + 30 + header.getUint16(26, true) + header.getUint16(28, true)
    if (start + entry.compressed > this.blob.size) throw new Error('The zip is damaged')
    if (entry.compressed > MAX_UNCOMPRESSED_ENTRY || entry.uncompressed > MAX_UNCOMPRESSED_ENTRY) {
      throw new Error(`${path} exceeds the maximum entry size`)
    }
    const raw = this.blob.slice(start, start + entry.compressed)
    const stored = new Uint8Array(await raw.arrayBuffer())
    if (entry.method === 0) return stored
    if (entry.method !== 8) throw new Error(`${path} uses a compression this editor cannot read`)
    return inflateBounded(stored, MAX_UNCOMPRESSED_ENTRY)
  }

  async text(path) { return new TextDecoder().decode(await this.bytes(path)) }

  async json(path) {
    const raw = await this.text(path)
    try { return JSON.parse(raw) } catch { return JSON.parse(raw.replace(/,\s*([}\]])/g, '$1')) }
  }
}
