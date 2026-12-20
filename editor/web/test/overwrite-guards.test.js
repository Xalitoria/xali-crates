import test from 'node:test'
import assert from 'node:assert/strict'
import { createOverwriteGuards } from '../src/overwriteGuards.js'
import { EditorStore } from '../src/store.js'

function makeHarness({ loadedCrates = [['shop', { enabled: true, obtain: 'STATIC', permission: 'orig' }]], failedDocs = [], localMode = false } = {}) {
  const store = new EditorStore()
  const rawDrafts = new Set()
  let isLocal = localMode
  const guards = createOverwriteGuards({
    store,
    hasRawDraft: (k) => rawDrafts.has(k),
    isLocalMode: () => isLocal,
  })
  store.subscribe((_s, meta) => {
    const k = (meta?.kind && meta?.id) ? EditorStore.dirtyKey(meta.kind, meta.id) : null
    const pre = k ? guards.storeGuardFor(k) : null
    if (meta?.docChanged && meta.source !== 'raw' && k) rawDrafts.delete(k)
    guards.onStoreEvent(meta, pre)
  })
  const nextRawPrior = guards.prepareConnect({
    keepCurrent: false,
    prevSource: null,
    nextSource: { mode: isLocal ? 'local' : 'direct' },
    prevFp: null,
    nextFp: isLocal ? 'local' : 'https://srv-a.example.com',
    loadedCrates,
    loadedAnims: [],
    failedDocs,
    pendingRawDrafts: null,
  })
  store.replaceAll(loadedCrates, [], { kind: 'crate', id: loadedCrates[0]?.[0] ?? null }, { source: 'connect' })
  guards.finishConnect(nextRawPrior)
  return { store, rawDrafts, guards, setLocal: (v) => { isLocal = v } }
}

const orig = { enabled: true, obtain: 'STATIC', permission: 'orig' }
const v1 = { enabled: true, obtain: 'STATIC', permission: 'v1' }
const v2 = { enabled: true, obtain: 'STATIC', permission: 'v2' }
const key = 'crate:shop'

test('prepareConnect marks transfers from standalone and another server and preserves same-server raw prior guards', () => {
  const { store, rawDrafts, guards, setLocal } = makeHarness({ localMode: true })
  store.setCrate('shop', v1, { source: 'store' })

  // Standalone -> server transfer marks colliding dirty doc.
  const srvA = { mode: 'direct' }
  setLocal(false)
  let prior = guards.prepareConnect({
    keepCurrent: true,
    prevSource: { mode: 'local' },
    nextSource: srvA,
    prevFp: 'local',
    nextFp: 'https://srv-a.example.com',
    loadedCrates: [['shop', orig]],
    loadedAnims: [],
    failedDocs: [],
    pendingRawDrafts: null,
  })
  store.replaceAll([['shop', orig]], [], { kind: 'crate', id: 'shop' }, { source: 'connect', dirtyOverlays: { crates: [['shop', v1]], animations: [] } })
  guards.finishConnect(prior)
  assert.equal(guards.currentGuard(key)?.reason, 'transferred from standalone mode')

  // Server A -> Server B transfer updates reason to another server.
  const srvB = { mode: 'direct' }
  prior = guards.prepareConnect({
    keepCurrent: true,
    prevSource: srvA,
    nextSource: srvB,
    prevFp: 'https://srv-a.example.com',
    nextFp: 'https://srv-b.example.com',
    loadedCrates: [['shop', orig]],
    loadedAnims: [],
    failedDocs: [],
    pendingRawDrafts: null,
  })
  store.replaceAll([['shop', orig]], [], { kind: 'crate', id: 'shop' }, { source: 'connect', dirtyOverlays: { crates: [['shop', v1]], animations: [] } })
  guards.finishConnect(prior)
  assert.equal(guards.currentGuard(key)?.reason, 'transferred from another server')

  // Same-server reconnect preserves raw-draft prior guard across token rotation.
  guards.onRestoreRaw(key, { afterReason: null, restoredStore: false })
  rawDrafts.add(key)
  assert.equal(guards.currentGuard(key), null)
  prior = guards.prepareConnect({
    keepCurrent: true,
    prevSource: srvB,
    nextSource: { mode: 'direct' },
    prevFp: 'https://srv-b.example.com',
    nextFp: 'https://srv-b.example.com',
    loadedCrates: [['shop', orig]],
    loadedAnims: [],
    failedDocs: [],
    pendingRawDrafts: new Map([[key, 'permission: raw\n']]),
  })
  store.replaceAll([['shop', orig]], [], { kind: 'crate', id: 'shop' }, { source: 'connect', dirtyOverlays: { crates: [['shop', v1]], animations: [] } })
  rawDrafts.add(key)
  guards.finishConnect(prior)
  rawDrafts.delete(key)
  guards.onRawDraftChange(false)
  assert.equal(guards.currentGuard(key)?.reason, 'transferred from another server')
})

test('create and duplicate on server-known docs arm overwrite guard and revert cleanly on Undo/Redo', () => {
  const { store, guards } = makeHarness()
  guards.onDeleteRemote('crate', 'shop', 'local')
  store.deleteCrate('shop')
  assert.equal(guards.currentGuard(key), null)

  store.setCrate('shop', v1, { source: 'create' })
  assert.equal(guards.currentGuard(key)?.reason, 'created locally while an existing file remains on the server')
  const createEpoch = guards.currentGuard(key).epoch
  store.undo()
  assert.equal(guards.currentGuard(key), null)
  store.redo()
  assert.equal(guards.currentGuard(key)?.epoch, createEpoch)

  store.setCrate('shop', v2, { source: 'duplicate' })
  assert.equal(guards.currentGuard(key)?.reason, 'created locally while an existing file remains on the server')
  assert.ok(guards.currentGuard(key).epoch > createEpoch)
})

test('raw apply, raw-revert, and shouldForceApply enforce effective guard transitions without spurious undo', () => {
  const { store, rawDrafts, guards } = makeHarness()
  // Native dirty edit + foreign raw-only restore -> shouldForceApply is true.
  store.setCrate('shop', v1, { source: 'store' })
  guards.onRestoreRaw(key, { afterReason: 'imported from a local file', restoredStore: false })
  rawDrafts.add(key)
  assert.equal(guards.shouldForceApply(key), true)

  // Raw apply records undo metadata so Undo returns to unguarded native v1.
  rawDrafts.delete(key)
  store.setCrate('shop', v2, { source: 'raw' })
  assert.equal(guards.currentGuard(key)?.reason, 'imported from a local file')
  store.undo()
  assert.equal(guards.currentGuard(key), null)
  store.redo()
  assert.equal(guards.currentGuard(key)?.reason, 'imported from a local file')

  // Reverting raw draft when store already matches server baseline clears guard via raw-revert.
  store.setCrate('shop', orig, { source: 'store' })
  guards.onRestoreRaw(key, { afterReason: 'imported from a local file', restoredStore: false })
  rawDrafts.add(key)
  rawDrafts.delete(key)
  assert.equal(guards.onStoreEvent({ source: 'raw-revert', kind: 'crate', id: 'shop' }, null), true)
  assert.equal(guards.currentGuard(key), null)

  // Mid-save dirty+raw restore with identical effective guard -> shouldForceApply is false.
  const inFlight = guards.beginRemoteSave(key, () => true)
  const before = guards.storeGuardFor(key)
  const prevTop = store.undoStack.at(-1)
  store.setCrate('shop', v2, { source: 'draft-restore' })
  guards.onRestoreStore(key, { afterReason: 'restored from another source', before, prevUndoTop: prevTop })
  guards.onRestoreRaw(key, { afterReason: 'restored from another source', restoredStore: true })
  rawDrafts.add(key)
  assert.equal(guards.shouldForceApply(key), false)
  guards.onSaveAborted(key, { isCurrent: () => true, inFlight })
  assert.equal(guards.shouldForceApply(key), false)
})

test('onSaveSettled handles held saves and epochs advancing past submittedOverwriteEpoch', () => {
  const { store, guards } = makeHarness()
  guards.onImport(key, () => store.setCrate('shop', v1, { source: 'import' }))
  const conf1 = guards.saveConfirmation('crate', 'shop', 'direct')
  const heldFlight = guards.beginRemoteSave(key, () => true)

  // Held save keeps baseline at orig: guard on v1 remains armed, while reverting to orig clears it.
  guards.onSaveSettled(key, {
    savedSnapshot: EditorStore.snapshotText(v1),
    submittedOverwriteEpoch: conf1.submittedOverwriteEpoch,
    held: true,
    isRemote: true,
    inFlight: heldFlight,
  })
  assert.equal(guards.currentGuard(key)?.epoch, conf1.submittedOverwriteEpoch)
  store.setCrate('shop', orig, { source: 'store' })
  assert.equal(guards.currentGuard(key), null)

  // Non-held PUT #1 (v1, e1) resolves after a newer unconfirmed import (v2, e2 > e1): e2 stays armed.
  guards.onImport(key, () => store.setCrate('shop', v1, { source: 'import' }))
  const conf2 = guards.saveConfirmation('crate', 'shop', 'direct')
  const flight2 = guards.beginRemoteSave(key, () => true)
  guards.onImport(key, () => store.setCrate('shop', v2, { source: 'import' }))
  const newerEpoch = guards.currentGuard(key).epoch
  assert.ok(newerEpoch > conf2.submittedOverwriteEpoch)
  guards.onSaveSettled(key, {
    savedSnapshot: EditorStore.snapshotText(v1),
    submittedOverwriteEpoch: conf2.submittedOverwriteEpoch,
    held: false,
    isRemote: true,
    inFlight: flight2,
  })
  assert.equal(guards.currentGuard(key)?.epoch, newerEpoch)

  // Converging to the newly saved baseline v1 clears newerEpoch.
  store.setCrate('shop', v1, { source: 'store' })
  assert.equal(guards.currentGuard(key), null)
})

test('onDeleteRemote, overlapping refcounts, defensive overwriteConfirmDocs snapshot, and local mode work cleanly', () => {
  const { store, guards, setLocal } = makeHarness({ failedDocs: ['crate:broken'] })
  assert.equal(guards.isReservedId('crate', 'broken'), true)

  guards.onImport(key, () => store.setCrate('shop', v1, { source: 'import' }))
  const snapshot = guards.overwriteConfirmDocs
  snapshot.clear()
  assert.equal(guards.overwriteConfirmDocs.size, 1, 'overwriteConfirmDocs getter must return a defensive copy')

  // Overlapping PUT #1 (v1) + PUT #2 (v2) with mid-save import of v1.
  const conf1 = guards.saveConfirmation('crate', 'shop', 'direct')
  const inFlight1 = guards.beginRemoteSave(key, () => true)
  guards.onImport(key, () => store.setCrate('shop', v2, { source: 'import' }))
  const inFlight2 = guards.beginRemoteSave(key, () => true)
  guards.onImport(key, () => store.setCrate('shop', v1, { source: 'import' }))
  const e3 = guards.currentGuard(key).epoch
  guards.onSaveSettled(key, {
    savedSnapshot: EditorStore.snapshotText(v1),
    submittedOverwriteEpoch: conf1.submittedOverwriteEpoch,
    held: false,
    isRemote: true,
    inFlight: inFlight1,
  })
  assert.equal(guards.currentGuard(key)?.epoch, e3)
  assert.equal(guards.onSaveAborted(key, { isCurrent: () => true, inFlight: inFlight2 }), true)
  assert.equal(guards.currentGuard(key), null)

  // Local delete preserves unconfirmed guard across Undo; remote delete wipes server knowledge.
  guards.onImport(key, () => store.setCrate('shop', v2, { source: 'import' }))
  const e4 = guards.currentGuard(key).epoch
  guards.onDeleteRemote('crate', 'shop', 'local')
  store.deleteCrate('shop')
  assert.equal(guards.currentGuard(key), null)
  store.undo()
  assert.equal(guards.currentGuard(key)?.epoch, e4)
  guards.onDeleteRemote('crate', 'shop', 'remote')
  assert.equal(guards.isKnownServerDoc(key), false)
  assert.equal(guards.currentGuard(key), null)

  // Local mode never arms overwrite guards.
  setLocal(true)
  guards.onImport(key, () => store.setCrate('shop', v1, { source: 'import' }))
  assert.equal(guards.currentGuard(key), null)
})
