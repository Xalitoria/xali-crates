// Reactive document store holding crates, custom animations, active selection,
// baseline-derived dirty tracking, and per-document undo/redo history.

import { isPlainObject, isSafeKey, ownPlain } from './shared/util.js'

const UNDO_LIMIT = 80

export class EditorStore {
  constructor() {
    this.crates = {}
    this.animations = {}
    /** Dirty document keys (`kind:id`), kept in sync with `savedSnapshots`. */
    this.dirty = new Set()
    /** Serialized JSON of the last saved/loaded baseline per `kind:id`. */
    this.savedSnapshots = new Map()
    this.active = { kind: 'crate', id: null }
    /** Monotonic counter incremented when documents are bulk-replaced, restored, imported, or undone/redone. */
    this.docGeneration = 0
    /** Monotonic counter incremented on every document mutation (used to detect edits made during async switches). */
    this.editRevision = 0
    /** @type {Array<{kind: string, id: string, before: any, after: any, activeBefore: {kind: string, id: string|null}, activeAfter: {kind: string, id: string|null}}>} */
    this.undoStack = []
    this.redoStack = []
    this.listeners = new Set()
  }

  static dirtyKey(kind, id) {
    return `${kind}:${id}`
  }

  static snapshotText(doc) {
    return doc === undefined ? null : JSON.stringify(doc)
  }

  subscribe(fn) {
    this.listeners.add(fn)
    return () => this.listeners.delete(fn)
  }

  emit(meta = { source: 'store', docChanged: false }) {
    for (const fn of this.listeners) fn(this, meta)
  }

  _bucket(kind) {
    return kind === 'crate' ? this.crates : this.animations
  }

  _syncDirty(kind, id) {
    const key = EditorStore.dirtyKey(kind, id)
    const bucket = this._bucket(kind)
    if (!Object.hasOwn(bucket, id)) {
      this.dirty.delete(key)
      return
    }
    const baseline = this.savedSnapshots.get(key)
    const current = EditorStore.snapshotText(bucket[id])
    if (baseline === undefined || baseline !== current) this.dirty.add(key)
    else this.dirty.delete(key)
  }

  _record(kind, id, before, after, activeBefore, activeAfter) {
    this.undoStack.push({
      kind,
      id,
      before: before === undefined ? undefined : structuredClone(before),
      after: after === undefined ? undefined : structuredClone(after),
      activeBefore: { ...activeBefore },
      activeAfter: { ...activeAfter },
    })
    if (this.undoStack.length > UNDO_LIMIT) this.undoStack.shift()
    this.redoStack.length = 0
  }

  reset() {
    this.crates = {}
    this.animations = {}
    this.dirty.clear()
    this.savedSnapshots.clear()
    this.undoStack.length = 0
    this.redoStack.length = 0
    this.active = { kind: 'crate', id: null }
  }

  /** Atomically replaces the entire workspace snapshot (with optional dirty overlays) and emits a single store notification. */
  replaceAll(cratesEntries, animationEntries, active = { kind: 'crate', id: null }, { source = 'connect', dirtyOverlays = null } = {}) {
    for (const entry of [...(cratesEntries ?? []), ...(animationEntries ?? []), ...(dirtyOverlays?.crates ?? []), ...(dirtyOverlays?.animations ?? [])]) {
      if (!isSafeKey(entry?.[0])) throw new Error('Invalid document ID.')
      if (!isPlainObject(entry?.[1])) throw new Error('Document must be an object.')
    }
    this.reset()
    for (const [id, data] of cratesEntries ?? []) {
      const next = structuredClone(data)
      this.crates[id] = next
      this.savedSnapshots.set(EditorStore.dirtyKey('crate', id), EditorStore.snapshotText(next))
    }
    for (const [id, data] of animationEntries ?? []) {
      const next = structuredClone(data)
      this.animations[id] = next
      this.savedSnapshots.set(EditorStore.dirtyKey('animation', id), EditorStore.snapshotText(next))
    }
    for (const [id, data] of dirtyOverlays?.crates ?? []) {
      this.crates[id] = structuredClone(data)
      this._syncDirty('crate', id)
    }
    for (const [id, data] of dirtyOverlays?.animations ?? []) {
      this.animations[id] = structuredClone(data)
      this._syncDirty('animation', id)
    }
    this.active = { kind: active?.kind ?? 'crate', id: active?.id && isSafeKey(active.id) ? active.id : null }
    this.docGeneration++
    this.editRevision++
    this.emit({ source, docChanged: true, bulk: true })
  }

  canUndo() { return this.undoStack.length > 0 }
  canRedo() { return this.redoStack.length > 0 }

  undo() {
    if (!this.canUndo()) return false
    const entry = this.undoStack.pop()
    const bucket = this._bucket(entry.kind)
    if (entry.before === undefined) delete bucket[entry.id]
    else bucket[entry.id] = structuredClone(entry.before)
    this.active = { ...entry.activeBefore }
    this._syncDirty(entry.kind, entry.id)
    this.redoStack.push(entry)
    this.docGeneration++
    this.editRevision++
    this.emit({ source: 'undo', docChanged: true, kind: entry.kind, id: entry.id })
    return true
  }

  redo() {
    if (!this.canRedo()) return false
    const entry = this.redoStack.pop()
    const bucket = this._bucket(entry.kind)
    if (entry.after === undefined) delete bucket[entry.id]
    else bucket[entry.id] = structuredClone(entry.after)
    this.active = { ...entry.activeAfter }
    this._syncDirty(entry.kind, entry.id)
    this.undoStack.push(entry)
    this.docGeneration++
    this.editRevision++
    this.emit({ source: 'redo', docChanged: true, kind: entry.kind, id: entry.id })
    return true
  }

  markActiveDirty() {
    if (!this.active.id) return
    this.dirty.add(EditorStore.dirtyKey(this.active.kind, this.active.id))
  }

  setCrate(id, data, { markDirty = true, recordUndo = true, source = 'store' } = {}) {
    if (!isSafeKey(id)) throw new Error('Invalid document ID.')
    if (!isPlainObject(data)) throw new Error('Document must be an object.')
    const bucket = this.crates
    const key = EditorStore.dirtyKey('crate', id)
    const before = Object.hasOwn(bucket, id) ? bucket[id] : undefined
    const next = structuredClone(data)
    if (recordUndo) this._record('crate', id, before, next, this.active, this.active)
    bucket[id] = next
    if (!markDirty) this.savedSnapshots.set(key, EditorStore.snapshotText(next))
    this._syncDirty('crate', id)
    this.editRevision++
    if (source === 'draft-restore' || source === 'import' || source === 'raw') this.docGeneration++
    this.emit({ source, docChanged: true, kind: 'crate', id })
  }

  setAnimation(id, data, { markDirty = true, recordUndo = true, source = 'store' } = {}) {
    if (!isSafeKey(id)) throw new Error('Invalid document ID.')
    if (!isPlainObject(data)) throw new Error('Document must be an object.')
    const bucket = this.animations
    const key = EditorStore.dirtyKey('animation', id)
    const before = Object.hasOwn(bucket, id) ? bucket[id] : undefined
    const next = structuredClone(data)
    if (recordUndo) this._record('animation', id, before, next, this.active, this.active)
    bucket[id] = next
    if (!markDirty) this.savedSnapshots.set(key, EditorStore.snapshotText(next))
    this._syncDirty('animation', id)
    this.editRevision++
    if (source === 'draft-restore' || source === 'import' || source === 'raw') this.docGeneration++
    this.emit({ source, docChanged: true, kind: 'animation', id })
  }

  deleteCrate(id) {
    if (!isSafeKey(id)) throw new Error('Invalid document ID.')
    const before = Object.hasOwn(this.crates, id) ? this.crates[id] : undefined
    const activeBefore = { ...this.active }
    delete this.crates[id]
    this.savedSnapshots.delete(EditorStore.dirtyKey('crate', id))
    this.dirty.delete(EditorStore.dirtyKey('crate', id))
    if (this.active.kind === 'crate' && this.active.id === id) {
      this.active.id = Object.keys(this.crates)[0] ?? null
    }
    this.editRevision++
    this._record('crate', id, before, undefined, activeBefore, this.active)
    this.emit({ source: 'store', docChanged: true, kind: 'crate', id })
  }

  deleteAnimation(id) {
    if (!isSafeKey(id)) throw new Error('Invalid document ID.')
    const before = Object.hasOwn(this.animations, id) ? this.animations[id] : undefined
    const activeBefore = { ...this.active }
    delete this.animations[id]
    this.savedSnapshots.delete(EditorStore.dirtyKey('animation', id))
    this.dirty.delete(EditorStore.dirtyKey('animation', id))
    if (this.active.kind === 'animation' && this.active.id === id) {
      this.active.id = Object.keys(this.animations)[0] ?? null
    }
    this.editRevision++
    this._record('animation', id, before, undefined, activeBefore, this.active)
    this.emit({ source: 'store', docChanged: true, kind: 'animation', id })
  }

  select(kind, id) {
    this.active = { kind, id: isSafeKey(id) ? id : null }
    this.emit({ source: 'select', docChanged: false, kind, id: this.active.id })
  }

  getDocument(kind, id) {
    if (!isSafeKey(id)) return null
    return ownPlain(this._bucket(kind), id)
  }

  activeDocument() {
    return this.getDocument(this.active.kind, this.active.id)
  }

  mutateActive(mutator, { source = 'store' } = {}) {
    const { kind, id } = this.active
    if (!id) return
    const current = this.activeDocument()
    if (!current) return
    const copy = structuredClone(current)
    mutator(copy)
    if (EditorStore.snapshotText(current) === EditorStore.snapshotText(copy)) return
    if (kind === 'crate') this.setCrate(id, copy, { markDirty: true, recordUndo: true, source })
    else this.setAnimation(id, copy, { markDirty: true, recordUndo: true, source })
  }

  isDirty(kind, id) {
    return this.dirty.has(EditorStore.dirtyKey(kind, id))
  }

  /**
   * Records the saved baseline for `(kind, id)` and clears its dirty bit only if the document
   * still matches [expectedSnapshot] (preventing an in-flight save from hiding newer edits).
   */
  clearDirty(kind, id, expectedSnapshot = null) {
    const key = EditorStore.dirtyKey(kind, id)
    const bucket = this._bucket(kind)
    const current = Object.hasOwn(bucket, id) ? EditorStore.snapshotText(bucket[id]) : null
    if (current === null) {
      this.dirty.delete(key)
      this.savedSnapshots.delete(key)
      return false
    }
    if (expectedSnapshot !== null) {
      this.savedSnapshots.set(key, expectedSnapshot)
      if (current !== expectedSnapshot) {
        this.dirty.add(key)
        this.emit({ source: 'save', docChanged: false, kind, id })
        return false
      }
    } else if (current !== null) {
      this.savedSnapshots.set(key, current)
    }
    this.dirty.delete(key)
    this.emit({ source: 'save', docChanged: false, kind, id })
    return true
  }
}
