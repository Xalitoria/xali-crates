import test from 'node:test'
import assert from 'node:assert/strict'
import { EditorStore } from '../src/store.js'
import { starterCrate } from '../src/schema.js'

test('store tracks dirty state and supports undo/redo', () => {
  const store = new EditorStore()
  store.setCrate('starter', starterCrate(), { markDirty: false, recordUndo: false })
  store.select('crate', 'starter')
  assert.equal(store.isDirty('crate', 'starter'), false)

  store.mutateActive((c) => { c['display-name'] = '&bUpdated' })
  assert.equal(store.crates.starter['display-name'], '&bUpdated')
  assert.equal(store.isDirty('crate', 'starter'), true)
  assert.equal(store.dirty.size, 1)
  assert.deepEqual([...store.dirty], ['crate:starter'])
  assert.equal(store.canUndo(), true)

  store.undo()
  assert.equal(store.crates.starter['display-name'], '&dStarter Crate')
  assert.equal(store.canRedo(), true)

  store.redo()
  assert.equal(store.crates.starter['display-name'], '&bUpdated')

  store.clearDirty('crate', 'starter')
  assert.equal(store.dirty.size, 0)
  assert.equal(store.isDirty('crate', 'starter'), false)
})

test('undo/redo derives dirty from saved baseline and clearDirty guards against in-flight save races', () => {
  const store = new EditorStore()
  store.setCrate('c', { v: 0 }, { markDirty: false, recordUndo: false })
  store.select('crate', 'c')

  store.mutateActive((d) => { d.v = 1 })
  const savedV1 = EditorStore.snapshotText(store.crates.c)
  store.clearDirty('crate', 'c', savedV1)
  assert.equal(store.isDirty('crate', 'c'), false)

  store.mutateActive((d) => { d.v = 2 })
  assert.equal(store.isDirty('crate', 'c'), true)

  // Undo back to v=1 (matches saved baseline -> clean)
  store.undo()
  assert.equal(store.crates.c.v, 1)
  assert.equal(store.isDirty('crate', 'c'), false)

  // Undo back to v=0 (differs from saved v=1 -> MUST be dirty!)
  store.undo()
  assert.equal(store.crates.c.v, 0)
  assert.equal(store.isDirty('crate', 'c'), true)

  // In-flight save race: snapshot v=0 started saving, user edited to v=3 before save resolved
  const inflight = EditorStore.snapshotText(store.crates.c)
  store.mutateActive((d) => { d.v = 3 })
  const cleared = store.clearDirty('crate', 'c', inflight)
  assert.equal(cleared, false)
  assert.equal(store.isDirty('crate', 'c'), true)
})
