// Overwrite-confirmation provenance state machine for XaliCrates.
// Tracks server-known documents, confirmed baselines, monotonic overwrite epochs, in-flight
// remote save refcounts, raw-draft prior guards, and WeakMap-keyed undo/redo metadata.

import { parseDocKey } from './drafts.js'
import { EditorStore } from './store.js'

/**
 * Creates a self-contained overwrite-guard state machine bound to [store], [hasRawDraft], and [isLocalMode].
 */
export function createOverwriteGuards({ store, hasRawDraft, isLocalMode }) {
  let unloadedServerDocs = new Set()
  let knownServerDocs = new Set()
  let serverBaselines = new Map()
  let overwriteConfirmDocs = new Map()
  let overwriteEpochs = new Map()
  let overwriteEpoch = 0
  let maxConfirmedOverwriteEpoch = new Map()
  let inFlightRemoteSaves = new Map()
  const undoOverwriteMeta = new WeakMap()
  let pendingLocalDeleteGuard = new Map()
  let rawDraftPriorGuards = new Map()

  const currentGuard = (key) => (
    overwriteConfirmDocs.has(key)
      ? { reason: overwriteConfirmDocs.get(key), epoch: overwriteEpochs.get(key) ?? 0 }
      : null
  )
  const storeGuardFor = (key) => (rawDraftPriorGuards.has(key) ? rawDraftPriorGuards.get(key) : currentGuard(key))
  const isUnconfirmedGuard = (key, guard) => Boolean(
    guard && guard.reason !== null && guard.epoch > (maxConfirmedOverwriteEpoch.get(key) ?? 0),
  )

  function markOverwriteConfirm(key, reason, epoch = ++overwriteEpoch) {
    overwriteConfirmDocs.set(key, reason)
    overwriteEpochs.set(key, epoch)
  }

  function clearOverwriteConfirm(key) {
    const had = overwriteConfirmDocs.delete(key)
    overwriteEpochs.delete(key)
    return had
  }

  function storeMatchesServerBaseline(key) {
    if ((inFlightRemoteSaves.get(key) ?? 0) > 0 || !serverBaselines.has(key)) return false
    const ref = parseDocKey(key)
    if (!ref) return false
    const doc = store.getDocument(ref.kind, ref.id)
    if (!doc) return false
    try {
      return EditorStore.snapshotText(doc) === serverBaselines.get(key)
    } catch {
      return false
    }
  }

  const matchesServerBaseline = (key) => !hasRawDraft(key) && storeMatchesServerBaseline(key)

  function reconcileBaselineOverwrite(key) {
    return matchesServerBaseline(key) ? clearOverwriteConfirm(key) : false
  }

  function applyGuard(key, guard) {
    if (isUnconfirmedGuard(key, guard) && !isLocalMode() && knownServerDocs.has(key) && !matchesServerBaseline(key)) {
      markOverwriteConfirm(key, guard.reason, guard.epoch)
      return true
    }
    clearOverwriteConfirm(key)
    return false
  }

  function onCreate(k, preClearGuard) {
    if (isLocalMode() || !knownServerDocs.has(k)) return
    markOverwriteConfirm(k, 'created locally while an existing file remains on the server')
    const after = reconcileBaselineOverwrite(k) ? null : currentGuard(k)
    const top = store.undoStack.at(-1)
    if (top && !undoOverwriteMeta.has(top) && (preClearGuard !== null || after !== null)) {
      undoOverwriteMeta.set(top, { before: preClearGuard, after })
    }
  }

  function onLocalDelete(k) {
    const before = pendingLocalDeleteGuard.get(k)
    pendingLocalDeleteGuard.delete(k)
    const top = store.undoStack.at(-1)
    if (top && !undoOverwriteMeta.has(top)) undoOverwriteMeta.set(top, { before, after: null })
  }

  function onRawApply(k) {
    const prior = rawDraftPriorGuards.get(k)
    rawDraftPriorGuards.delete(k)
    let after = currentGuard(k)
    if (after !== null && reconcileBaselineOverwrite(k)) after = null
    const top = store.undoStack.at(-1)
    if (top && !undoOverwriteMeta.has(top) && (prior !== null || after !== null)) {
      undoOverwriteMeta.set(top, { before: prior, after })
    }
  }

  function onEdit(k, preClearGuard) {
    if (overwriteConfirmDocs.has(k)) reconcileBaselineOverwrite(k)
    if (preClearGuard !== null && ((!overwriteConfirmDocs.has(k) && matchesServerBaseline(k)) || (inFlightRemoteSaves.get(k) ?? 0) > 0)) {
      const top = store.undoStack.at(-1)
      if (top && !undoOverwriteMeta.has(top)) undoOverwriteMeta.set(top, { before: preClearGuard, after: currentGuard(k) })
    }
  }

  function onUndo(k) {
    const entry = store.redoStack.at(-1)
    const reasonMeta = entry ? undoOverwriteMeta.get(entry) : null
    if (reasonMeta) applyGuard(k, reasonMeta.before)
    else reconcileBaselineOverwrite(k)
  }

  function onRedo(k) {
    const entry = store.undoStack.at(-1)
    const reasonMeta = entry ? undoOverwriteMeta.get(entry) : null
    if (reasonMeta) applyGuard(k, reasonMeta.after)
    else reconcileBaselineOverwrite(k)
  }

  return {
    get overwriteConfirmDocs() { return new Map(overwriteConfirmDocs) },

    isReservedId(kind, id) {
      return Boolean(id && !isLocalMode() && unloadedServerDocs.has(EditorStore.dirtyKey(kind, id)))
    },

    isKnownServerDoc(key) {
      return knownServerDocs.has(key)
    },

    currentGuard,
    storeGuardFor,
    isUnconfirmedGuard,
    storeMatchesServerBaseline,
    matchesServerBaseline,

    /** Returns true when applying an unchanged-snapshot raw draft changes the effective unconfirmed guard. */
    shouldForceApply(k) {
      if (!rawDraftPriorGuards.has(k) || storeMatchesServerBaseline(k)) return false
      const prior = rawDraftPriorGuards.get(k)
      const cur = currentGuard(k)
      const effPrior = isUnconfirmedGuard(k, prior) ? prior : null
      const effCur = isUnconfirmedGuard(k, cur) ? cur : null
      return effPrior?.reason !== effCur?.reason || effPrior?.epoch !== effCur?.epoch
    },

    /** Computes and installs per-connection baselines and carried-over overwrite guards before `store.replaceAll`. */
    prepareConnect({ keepCurrent, prevSource, nextSource, prevFp, nextFp, loadedCrates, loadedAnims, failedDocs, pendingRawDrafts }) {
      const nextKnown = nextSource.mode === 'local'
        ? new Set()
        : new Set([
          ...loadedCrates.map(([id]) => EditorStore.dirtyKey('crate', id)),
          ...loadedAnims.map(([id]) => EditorStore.dirtyKey('animation', id)),
          ...failedDocs,
        ])
      const nextBaselines = new Map()
      if (nextSource.mode !== 'local') {
        for (const [id, data] of loadedCrates) {
          try { nextBaselines.set(EditorStore.dirtyKey('crate', id), EditorStore.snapshotText(data)) } catch { /* ignore */ }
        }
        for (const [id, data] of loadedAnims) {
          try { nextBaselines.set(EditorStore.dirtyKey('animation', id), EditorStore.snapshotText(data)) } catch { /* ignore */ }
        }
      }
      const nextOverwrite = new Map()
      const nextRawPrior = new Map()
      if (keepCurrent && nextSource.mode !== 'local') {
        const isTransfer = prevSource !== nextSource && prevFp !== nextFp
        const keepKeys = new Set([...store.dirty, ...(pendingRawDrafts?.keys() ?? [])])
        const reason = prevSource?.mode === 'local' ? 'transferred from standalone mode' : 'transferred from another server'
        for (const key of keepKeys) {
          if (!nextKnown.has(key)) continue
          if (isTransfer) nextOverwrite.set(key, reason)
          else if (overwriteConfirmDocs.has(key)) nextOverwrite.set(key, overwriteConfirmDocs.get(key))
        }
        if (!isTransfer && pendingRawDrafts) {
          for (const [key, prior] of rawDraftPriorGuards.entries()) {
            if (nextKnown.has(key) && pendingRawDrafts.has(key)) {
              nextRawPrior.set(key, isUnconfirmedGuard(key, prior) ? prior.reason : null)
            }
          }
        }
      }
      knownServerDocs = nextKnown
      serverBaselines = nextBaselines
      unloadedServerDocs = nextSource.mode === 'local' ? new Set() : new Set(failedDocs)
      overwriteConfirmDocs = new Map()
      overwriteEpochs = new Map()
      maxConfirmedOverwriteEpoch = new Map()
      inFlightRemoteSaves = new Map()
      pendingLocalDeleteGuard = new Map()
      rawDraftPriorGuards = new Map()
      for (const [k, reason] of nextOverwrite.entries()) markOverwriteConfirm(k, reason)
      return nextRawPrior
    },

    /** Reconciles carried-over overwrite guards and restores `rawDraftPriorGuards` after `store.replaceAll`. */
    finishConnect(nextRawPrior) {
      for (const k of [...overwriteConfirmDocs.keys()]) {
        if (!reconcileBaselineOverwrite(k) && hasRawDraft(k) && storeMatchesServerBaseline(k)) {
          rawDraftPriorGuards.set(k, null)
        }
      }
      for (const [k, priorReason] of nextRawPrior.entries()) {
        if (!hasRawDraft(k)) continue
        const effectivePrior = storeMatchesServerBaseline(k) ? null : priorReason
        const curReason = overwriteConfirmDocs.get(k) ?? null
        if (effectivePrior !== curReason) {
          rawDraftPriorGuards.set(k, effectivePrior !== null ? { reason: effectivePrior, epoch: ++overwriteEpoch } : null)
        }
      }
    },

    /** Updates overwrite/baseline state after a remote or local-only document removal. */
    onDeleteRemote(kind, id, outcome) {
      const delKey = EditorStore.dirtyKey(kind, id)
      if (outcome === 'remote') {
        knownServerDocs.delete(delKey)
        serverBaselines.delete(delKey)
        unloadedServerDocs.delete(delKey)
        clearOverwriteConfirm(delKey)
        pendingLocalDeleteGuard.delete(delKey)
        rawDraftPriorGuards.delete(delKey)
      } else if (outcome === 'local') {
        const prevGuard = storeGuardFor(delKey)
        rawDraftPriorGuards.delete(delKey)
        if (isUnconfirmedGuard(delKey, prevGuard) && store.getDocument(kind, id)) pendingLocalDeleteGuard.set(delKey, prevGuard)
        clearOverwriteConfirm(delKey)
      }
    },

    /** Reconciles guards when raw-tab drafts are added, modified, or reverted. */
    onRawDraftChange(isConnecting) {
      if (isConnecting) return
      for (const [k, prior] of [...rawDraftPriorGuards.entries()]) {
        if (!hasRawDraft(k)) {
          rawDraftPriorGuards.delete(k)
          applyGuard(k, prior)
        }
      }
      if (overwriteConfirmDocs.size > 0) {
        for (const k of [...overwriteConfirmDocs.keys()]) reconcileBaselineOverwrite(k)
      }
    },

    /** Snapshots overwrite-confirmation state prior to showing a confirmation modal or starting a save. */
    saveConfirmation(kind, id, expectedSourceMode) {
      const docKey = EditorStore.dirtyKey(kind, id)
      const isUnloaded = expectedSourceMode !== 'local' && unloadedServerDocs.has(docKey)
      const confirmedGuard = expectedSourceMode !== 'local' ? currentGuard(docKey) : null
      return {
        isUnloaded,
        overwriteReason: confirmedGuard?.reason ?? null,
        submittedOverwriteEpoch: confirmedGuard?.epoch ?? 0,
      }
    },

    /** Increments the per-document in-flight remote save refcount and returns an idempotent release handle. */
    beginRemoteSave(docKey, isCurrent) {
      inFlightRemoteSaves.set(docKey, (inFlightRemoteSaves.get(docKey) ?? 0) + 1)
      let released = false
      return {
        isReleased: () => released,
        release: () => {
          if (released) return
          released = true
          if (!isCurrent()) return
          const remaining = (inFlightRemoteSaves.get(docKey) ?? 1) - 1
          if (remaining > 0) inFlightRemoteSaves.set(docKey, remaining)
          else inFlightRemoteSaves.delete(docKey)
        },
      }
    },

    /** Advances baselines/confirmed epochs on remote save completion and reconciles remaining guards. */
    onSaveSettled(docKey, { savedSnapshot, submittedOverwriteEpoch, held, isRemote, inFlight }) {
      if (!held && isRemote) {
        unloadedServerDocs.delete(docKey)
        serverBaselines.set(docKey, savedSnapshot)
        if (submittedOverwriteEpoch > (maxConfirmedOverwriteEpoch.get(docKey) ?? 0)) {
          maxConfirmedOverwriteEpoch.set(docKey, submittedOverwriteEpoch)
        }
        inFlight?.release()
        if ((overwriteEpochs.get(docKey) ?? 0) <= submittedOverwriteEpoch) clearOverwriteConfirm(docKey)
        else reconcileBaselineOverwrite(docKey)
        knownServerDocs.add(docKey)
      } else {
        inFlight?.release()
        if (isRemote) reconcileBaselineOverwrite(docKey)
      }
    },

    /** Releases an unsettled remote save handle (error, cancel, or deleting queue) and reconciles baseline. */
    onSaveAborted(docKey, { isCurrent, inFlight }) {
      const wasTracked = !inFlight.isReleased()
      inFlight.release()
      return Boolean(wasTracked && isCurrent() && reconcileBaselineOverwrite(docKey))
    },

    /** Wraps a local YAML file import mutation with overwrite confirmation and undo metadata. */
    onImport(targetKey, applyMutation) {
      const before = storeGuardFor(targetKey)
      const prevUndoTop = store.undoStack.at(-1)
      let after = before
      if (!isLocalMode() && knownServerDocs.has(targetKey)) {
        markOverwriteConfirm(targetKey, 'imported from a local file')
        after = currentGuard(targetKey)
      }
      applyMutation()
      if (after !== null && reconcileBaselineOverwrite(targetKey)) after = null
      const nextUndoTop = store.undoStack.at(-1)
      if (nextUndoTop && nextUndoTop !== prevUndoTop && (before !== null || after !== null)) {
        undoOverwriteMeta.set(nextUndoTop, { before, after })
      }
    },

    /** Records overwrite guard & undo metadata after restoring a store document from a recovered draft. */
    onRestoreStore(k, { afterReason, before, prevUndoTop }) {
      rawDraftPriorGuards.delete(k)
      let after = null
      if (afterReason !== null && !isLocalMode() && knownServerDocs.has(k) && !matchesServerBaseline(k)) {
        markOverwriteConfirm(k, afterReason)
        after = currentGuard(k)
      } else {
        clearOverwriteConfirm(k)
      }
      const nextUndoTop = store.undoStack.at(-1)
      if (nextUndoTop && nextUndoTop !== prevUndoTop && (before !== null || after !== null)) {
        undoOverwriteMeta.set(nextUndoTop, { before, after })
      }
    },

    /** Updates overwrite guard and prior-guard state when restoring a raw YAML draft entry. */
    onRestoreRaw(k, { afterReason, restoredStore }) {
      const prior = storeGuardFor(k)
      const priorGuard = isUnconfirmedGuard(k, prior) ? prior : null
      if (!restoredStore) {
        if (afterReason !== null) markOverwriteConfirm(k, afterReason)
        else clearOverwriteConfirm(k)
        if (afterReason !== null || priorGuard !== null) rawDraftPriorGuards.set(k, priorGuard)
        else rawDraftPriorGuards.delete(k)
      } else if (afterReason !== null && (priorGuard === null || (inFlightRemoteSaves.get(k) ?? 0) > 0)) {
        if (priorGuard === null) markOverwriteConfirm(k, afterReason)
        rawDraftPriorGuards.set(k, priorGuard)
      } else {
        rawDraftPriorGuards.delete(k)
      }
    },

    /** Dispatches store mutation metadata to the matching guard transition. Returns true if `raw-revert` cleared a guard. */
    onStoreEvent(meta, preClearGuard) {
      const k = (meta?.kind && meta?.id) ? EditorStore.dirtyKey(meta.kind, meta.id) : null
      if (!k) return false
      switch (meta.source) {
        case 'create':
        case 'duplicate':
          onCreate(k, preClearGuard)
          return false
        case 'store':
          if (!store.getDocument(meta.kind, meta.id) && pendingLocalDeleteGuard.has(k)) onLocalDelete(k)
          else if (overwriteConfirmDocs.has(k) || preClearGuard !== null) onEdit(k, preClearGuard)
          return false
        case 'raw':
          if (rawDraftPriorGuards.has(k)) onRawApply(k)
          else if (overwriteConfirmDocs.has(k) || preClearGuard !== null) onEdit(k, preClearGuard)
          return false
        case 'undo':
          onUndo(k)
          return false
        case 'redo':
          onRedo(k)
          return false
        case 'raw-revert':
          return reconcileBaselineOverwrite(k)
        default:
          return false
      }
    },
  }
}
