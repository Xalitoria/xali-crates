// XaliCrates Web Editor main entry point.
// Orchestrates the store, tabs, header/banners/problems UI, keyboard shortcuts, and lifecycle hooks.

import { AnimationsTab } from './animationsTab.js'
import { isSafeId, validateAnimation, validateCrate } from './check.js'
import { collectCustomMaterials, loadServerPack, stageServerConnection } from './connection.js'
import { CratesTab } from './cratesTab.js'
import { clearDraftMatching, dismissDraft, DRAFT_DEBOUNCE_MS, draftKeyFor, parseDocKey, readDraft, sourceFingerprint, writeDraft } from './drafts.js'
import { el, syncRegistryDatalists } from './form.js'
import { createOverwriteGuards } from './overwriteGuards.js'
import { PackTab } from './packTab.js'
import { RawTab } from './rawTab.js'
import { RelaySource } from './relay.js'
import { assetSettings, bumpPackGen, clearResolvedItems, configureRenderer, registerResolvedItems, renderEnv } from './renderer.js'
import { createSaveQueue } from './saveQueue.js'
import { loadSchema } from './schema.js'
import { bindDirtyFieldTracking, captureFields, commitActiveFields, findDirtyFields, restoreFields } from './shared/fields.js'
import { installHexColorPicker } from './shared/hexPicker.js'
import { choiceModal, confirmModal, isModalOpen, promptModal } from './shared/modal.js'
import { createPrefsStore } from './shared/prefs.js'
import { openCookieConsentModal } from './shared/prefsPanel.js'
import { downloadBlob, draftToken, escapeSelector, isPlainObject, isSafeKey, makeClientId, ownPlain, safeText } from './shared/util.js'
import { buildBanners, buildChrome } from './shell.js'
import { createSource, DirectSource, parseLinkInput } from './source.js'
import { EditorStore } from './store.js'
import { clearLiveRegistries } from './suggestions.js'
import { dumpYaml, parseYaml } from './yaml.js'

const FIELD_OPTS = { allowSelect: true }

export async function boot() {
  const prefs = createPrefsStore()
  installHexColorPicker()
  const root = document.getElementById('app')
  const schema = await loadSchema('./schema.json')
  const store = new EditorStore()
  const saveQueue = createSaveQueue()

  let source
  let info
  let activeTab = 'crates'
  let showProblems = false
  let statusText = ''
  let statusKind = ''
  let serverOffline = false
  let offlineTimedOut = false
  let offlineMessage = ''
  let savedDraft = readDraft()
  const writerId = makeClientId()
  let draftRev = 0
  let lastWrittenDraft = null
  let draftSaveError = false
  let connectionGen = 0
  let connectAttempt = 0
  let toastTimer = null
  let draftTimer = null
  let rawTab = null
  let animationsTab = null
  let packTab = null
  let isConnecting = false
  let confirmingSaveKey = null
  const guards = createOverwriteGuards({
    store,
    hasRawDraft: (key) => Boolean(rawTab?.drafts?.has(key)),
    isLocalMode: () => source?.mode === 'local',
  })
  let pendingConnectRaw = null
  let lastRenderedSurface = ''
  let syncChromeDirty = null

  function restorePendingConnectRaw() {
    if (!pendingConnectRaw || !rawTab) return
    for (const [k, v] of pendingConnectRaw.drafts) rawTab.drafts.set(k, v)
    for (const [k, v] of pendingConnectRaw.errors) rawTab.parseErrors.set(k, v)
    if (rawTab._revertBtn) {
      rawTab._revertBtn.disabled = !rawTab.drafts.has(EditorStore.dirtyKey(store.active.kind, store.active.id))
    }
    pendingConnectRaw = null
  }

  const getSessionToken = () => ({ source, gen: connectionGen })
  const isSessionCurrent = (token) => Boolean(token && source === token.source && connectionGen === token.gen)
  const commitActiveField = () => commitActiveFields(root, FIELD_OPTS)
  const isActiveDirty = () => {
    const { kind, id } = store.active
    return id ? (store.isDirty(kind, id) || Boolean(rawTab?.drafts.has(EditorStore.dirtyKey(kind, id)))) : false
  }
  const totalDirtyCount = () => new Set([...store.dirty, ...(rawTab?.drafts.keys() ?? [])]).size
  const hasUnsavedWork = () => store.dirty.size > 0 || Boolean(rawTab?.hasPendingDrafts()) || findDirtyFields(root, FIELD_OPTS).length > 0

  function captureEditState() {
    const rawEntries = rawTab ? [...rawTab.drafts.entries()].sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0)) : []
    const dirtyFields = findDirtyFields(root, FIELD_OPTS)
      .map((n) => `${n.getAttribute?.('data-field-key') ?? '__active__'}=${safeText(n.value ?? '')}`)
      .sort()
      .join('\0')
    return {
      docGeneration: store.docGeneration,
      editRevision: store.editRevision,
      rawDrafts: JSON.stringify(rawEntries),
      dirtyFields,
    }
  }

  function hasEditStateChanged(start) {
    if (!start) return false
    const cur = captureEditState()
    return cur.docGeneration !== start.docGeneration
      || cur.editRevision !== start.editRevision
      || cur.rawDrafts !== start.rawDrafts
      || cur.dirtyFields !== start.dirtyFields
  }

  // Persistent toast live region mounted outside `#app` so announcements never rebuild the DOM or steal focus.
  const toastEl = el('div', { class: 'toast', role: 'status', 'aria-live': 'polite', hidden: true })
  document.body?.append(toastEl)

  function showToast(msg) {
    toastEl.textContent = msg
    toastEl.hidden = !msg
    if (toastTimer) clearTimeout(toastTimer)
    if (msg) toastTimer = setTimeout(() => { toastEl.hidden = true; toastEl.textContent = '' }, 3000)
  }

  async function runHistory(direction) {
    commitActiveField()
    const available = direction === 'undo' ? store.canUndo() : store.canRedo()
    if (!available) return
    if (rawTab?.hasPendingDrafts()) {
      const ok = await confirmModal({
        title: 'Discard Unapplied Raw YAML?',
        message: `You have ${rawTab.pendingCount()} unapplied raw YAML edit(s). Discard them to ${direction}?`,
        confirmText: `Discard & ${direction === 'undo' ? 'Undo' : 'Redo'}`,
        danger: true,
      })
      if (!ok) return
      rawTab.clearDrafts()
    }
    if (direction === 'undo') store.undo()
    else store.redo()
  }

  function ensureActiveForTab(tab = activeTab) {
    if (tab === 'crates') {
      if (store.active.kind !== 'crate' || !store.getDocument('crate', store.active.id)) {
        store.active = { kind: 'crate', id: Object.keys(store.crates)[0] ?? null }
      }
    } else if (tab === 'animations') {
      if (store.active.kind !== 'animation' || !store.getDocument('animation', store.active.id)) {
        store.active = { kind: 'animation', id: Object.keys(store.animations).sort()[0] ?? null }
      }
    }
  }

  function flushDraftNow() {
    if (draftTimer) { clearTimeout(draftTimer); draftTimer = null }
    if (store.dirty.size > 0 || rawTab?.hasPendingDrafts()) {
      const prev = lastWrittenDraft
      const expected = prev && prev.writer === writerId ? prev : null
      const rev = ++draftRev
      const key = draftKeyFor(writerId, rev)
      if (writeDraft(store, sourceFingerprint(source), writerId, rev, rawTab?.drafts ?? null, expected, guards.overwriteConfirmDocs)) {
        lastWrittenDraft = { key, writer: writerId, rev }
        if (prev && prev.key !== key) clearDraftMatching(prev, writerId)
        if (draftSaveError) { draftSaveError = false; render() }
        return true
      }
      if (!draftSaveError) { draftSaveError = true; render() }
      return false
    } else if (lastWrittenDraft) {
      clearDraftMatching(lastWrittenDraft, writerId)
      lastWrittenDraft = null
    }
    if (draftSaveError) { draftSaveError = false; render() }
    return true
  }

  function scheduleDraft() {
    if (draftTimer) clearTimeout(draftTimer)
    draftTimer = setTimeout(flushDraftNow, DRAFT_DEBOUNCE_MS)
  }

  const runLoadServerPack = (currentInfo, currentSource, gen = connectionGen, { manual = false } = {}) => loadServerPack(
    currentInfo,
    currentSource,
    {
      manual,
      isCurrent: () => source === currentSource && gen === connectionGen,
      onLoaded: () => {
        packTab?.clearStatus()
        render()
      },
    },
  )

  async function connectTo(nextSource, initialCrate, { keepCurrent = false, startEdit = null } = {}) {
    const attempt = ++connectAttempt
    const hadSource = Boolean(source)
    const baselineEdit = startEdit ?? captureEditState()
    const staged = await stageServerConnection(nextSource, () => attempt === connectAttempt)
    if (!staged) return false
    const { nextInfo, loadedCrates, loadedAnims, failedDocs } = staged

    if (!keepCurrent && hadSource && hasEditStateChanged(baselineEdit) && hasUnsavedWork()) {
      const ok = await confirmModal({
        title: 'Discard Unsaved Changes?',
        message: 'You edited the current workspace while the new server was loading. Discard those edits and switch?',
        confirmText: 'Discard & Switch',
        danger: true,
      })
      if (!ok || attempt !== connectAttempt) return false
    }
    if (attempt !== connectAttempt) return false

    const loadedCrateIds = new Set(loadedCrates.map(([id]) => id))
    const loadedAnimIds = new Set(loadedAnims.map(([id]) => id))
    let dirtyOverlays = null
    let pendingRawDrafts = null
    let pendingRawErrors = null
    const prevActive = { ...store.active }
    const prevTab = activeTab
    if (keepCurrent) {
      commitActiveField()
      dirtyOverlays = { crates: [], animations: [] }
      const keepKeys = new Set([...store.dirty, ...(rawTab?.drafts?.keys() ?? [])])
      for (const key of keepKeys) {
        const [kKind, ...rest] = key.split(':')
        const kId = rest.join(':')
        if (!isSafeKey(kId)) continue
        const isStoreDirty = store.dirty.has(key)
        if (kKind === 'crate' && Object.hasOwn(store.crates, kId) && (isStoreDirty || !loadedCrateIds.has(kId))) {
          dirtyOverlays.crates.push([kId, store.crates[kId]])
        } else if (kKind === 'animation' && Object.hasOwn(store.animations, kId) && (isStoreDirty || !loadedAnimIds.has(kId))) {
          dirtyOverlays.animations.push([kId, store.animations[kId]])
        }
      }
      if (rawTab?.hasPendingDrafts()) {
        pendingRawDrafts = new Map(rawTab.drafts)
        pendingRawErrors = new Map(rawTab.parseErrors)
      }
    }

    const gen = ++connectionGen
    saveQueue.reset()
    if (draftTimer) { clearTimeout(draftTimer); draftTimer = null }
    const isCurrent = () => source === nextSource && gen === connectionGen
    const prevSource = source
    const prevFp = sourceFingerprint(prevSource)
    const nextFp = sourceFingerprint(nextSource)
    const nextRawPrior = guards.prepareConnect({
      keepCurrent,
      prevSource,
      nextSource,
      prevFp,
      nextFp,
      loadedCrates,
      loadedAnims,
      failedDocs,
      pendingRawDrafts,
    })
    source = nextSource
    info = nextInfo
    serverOffline = false
    offlineTimedOut = false
    offlineMessage = ''
    if (prevSource !== nextSource) {
      bumpPackGen()
      clearResolvedItems()
      clearLiveRegistries()
      renderEnv.glyphCatalog = []
      packTab?.clearStatus()
      configureRenderer({ pack: null, version: info.serverVersion ?? renderEnv.version, preservePackGen: true })
    } else if (info.serverVersion) {
      configureRenderer({ version: info.serverVersion })
    }
    assetSettings.skinProxy = source.mode === 'local' ? null : (url) => source.skin(url)

    const partialSuffix = failedDocs.length > 0 ? ` · ${failedDocs.length} document(s) failed to load` : ''
    const keptKeys = new Set([
      ...(dirtyOverlays?.crates.map(([id]) => EditorStore.dirtyKey('crate', id)) ?? []),
      ...(dirtyOverlays?.animations.map(([id]) => EditorStore.dirtyKey('animation', id)) ?? []),
      ...(pendingRawDrafts?.keys() ?? []),
    ])
    const keptSuffix = keptKeys.size > 0 ? ` · kept ${keptKeys.size} unsaved edit(s)` : ''
    statusText = nextSource.mode === 'local'
      ? `Standalone local mode${partialSuffix}${keptSuffix}`
      : info.ipVerified === false
        ? `Connected (${info.owner}) · IP approval required${partialSuffix}${keptSuffix}`
        : `Connected to ${info.plugin} (${nextSource.mode})${partialSuffix}${keptSuffix}`
    statusKind = failedDocs.length > 0 ? 'shared' : nextSource.mode === 'local' ? '' : (info.ipVerified === false ? 'shared' : 'live')

    const crateIds = new Set([...loadedCrateIds, ...(dirtyOverlays?.crates.map(([id]) => id) ?? [])])
    const animIds = new Set([...loadedAnimIds, ...(dirtyOverlays?.animations.map(([id]) => id) ?? [])])
    const pickInitial = initialCrate || info.initialCrate || [...crateIds][0] || null
    let nextActive = { kind: 'crate', id: null }
    if (keepCurrent && prevActive.id && (prevActive.kind === 'crate' ? crateIds.has(prevActive.id) : animIds.has(prevActive.id))) {
      nextActive = prevActive
      activeTab = prevTab
    } else if (pickInitial && crateIds.has(pickInitial)) {
      activeTab = 'crates'
      nextActive = { kind: 'crate', id: pickInitial }
    } else if (animIds.size > 0) {
      activeTab = 'animations'
      nextActive = { kind: 'animation', id: [...animIds][0] }
    }
    isConnecting = true
    try {
      rawTab?.clearDrafts()
      animationsTab?.stopPlayback()
      if (animationsTab && !keepCurrent) animationsTab.stageIndex = 0
      pendingConnectRaw = pendingRawDrafts ? { drafts: pendingRawDrafts, errors: pendingRawErrors } : null
      store.replaceAll(loadedCrates, loadedAnims, nextActive, { source: 'connect', dirtyOverlays })
    } finally {
      restorePendingConnectRaw()
      isConnecting = false
    }
    guards.finishConnect(nextRawPrior)

    const allAnims = () => [...new Set([...(info.builtinAnimations ?? schema.builtinAnimations ?? []), ...Object.keys(store.animations)])].sort()
    syncRegistryDatalists({ animations: allAnims() })
    nextSource.registries().then((regs) => {
      if (isCurrent()) {
        syncRegistryDatalists({ ...regs, animations: allAnims() })
        if (regs && Object.keys(regs).length > 0) render()
      }
    }).catch(() => {})
    nextSource.glyphs().then((list) => { if (isCurrent()) { renderEnv.glyphCatalog = list ?? []; render() } }).catch(() => {})
    runLoadServerPack(info, nextSource, gen).then((warning) => {
      if (warning && isCurrent()) {
        statusText = warning
        statusKind = 'shared'
        showToast(warning)
        render()
      }
    }).catch(() => {})

    const customMats = collectCustomMaterials(store.crates, store.animations)
    if (customMats.length > 0) {
      nextSource.items(customMats).then((resolved) => {
        if (isCurrent()) { registerResolvedItems(resolved); render() }
      }).catch(() => {})
    }
    return true
  }

  // Initial boot from URL hash; strip secret credentials only after a successful connection so F5 retries transient errors.
  const initialHash = window.location.hash
  const initial = createSource(initialHash)
  if (initial.source.mode !== 'local' && root) {
    root.replaceChildren(el('p', { class: 'loading' }, 'Connecting to server…'))
  }
  try {
    await connectTo(initial.source, initial.initialCrate)
    if (initial.error) {
      statusText = initial.error
      statusKind = 'err'
    } else if (initialHash && initial.source.mode !== 'local' && typeof history?.replaceState === 'function') {
      history.replaceState(null, '', window.location.pathname + window.location.search)
    }
  } catch (err) {
    const fallback = createSource('')
    await connectTo(fallback.source, fallback.initialCrate)
    serverOffline = Boolean(err.offline)
    offlineTimedOut = Boolean(err.offline && err.timeout)
    offlineMessage = err.message
    statusText = err.message
    statusKind = 'err'
  }

  const onDeleteRemote = (kind, id, session = getSessionToken()) => {
    if (!isSessionCurrent(session) || !isSafeKey(id)) return Promise.resolve(false)
    const targetSource = session.source
    return saveQueue.enqueueDelete(session.gen, kind, id, async () => {
      try {
        if (!isSessionCurrent(session)) return false
        if (info.readOnly) return false
        let outcome = 'remote'
        if (targetSource.mode === 'local') {
          outcome = 'standalone'
        } else if (info.shared || info.ipVerified === false) {
          outcome = 'local'
        } else if (kind === 'crate') {
          await targetSource.deleteCrate(id)
        } else {
          await targetSource.deleteAnimation(id)
        }
        if (!isSessionCurrent(session)) return false
        if (outcome === 'remote') {
          serverOffline = false
          offlineTimedOut = false
          offlineMessage = ''
        }
        guards.onDeleteRemote(kind, id, outcome)
        statusText = outcome === 'local'
          ? `Removed ${kind} '${id}' locally (server file unchanged)`
          : `Deleted ${kind} '${id}'`
        statusKind = ''
        return outcome
      } catch (e) {
        if (isSessionCurrent(session)) {
          if (e.offline) { serverOffline = true; offlineTimedOut = Boolean(e.timeout); offlineMessage = e.message }
          statusText = `Delete failed: ${e.message}`
          statusKind = 'err'
          showToast(`Delete failed: ${e.message}`)
          render()
        }
        return false
      }
    })
  }

  const isReservedId = (kind, id) => guards.isReservedId(kind, id)
  const cratesTab = new CratesTab({ schema, store, getInfo: () => info, onDeleteRemote, onToast: showToast, onCommitFields: commitActiveField, getSessionToken, isSessionCurrent, isReservedId })
  animationsTab = new AnimationsTab({ schema, store, getInfo: () => info, onDeleteRemote, onToast: showToast, onCommitFields: commitActiveField, getSessionToken, isSessionCurrent, isReservedId })
  rawTab = new RawTab({
    store,
    getInfo: () => info,
    shouldForceApply: (k) => guards.shouldForceApply(k),
    onDraftChange: () => {
      guards.onRawDraftChange(isConnecting)
      scheduleDraft()
      syncChromeDirty?.(isActiveDirty(), totalDirtyCount())
    },
  })
  packTab = new PackTab({
    onUpdate: () => render(),
    onToast: showToast,
    reloadServerPack: () => runLoadServerPack(info, source, connectionGen, { manual: true }),
    hasServer: () => source.mode !== 'local',
  })

  function validateDoc(kind, id, doc) {
    if (kind === 'crate') {
      return validateCrate(id, doc, {
        builtinAnimations: info.builtinAnimations ?? schema.builtinAnimations ?? [],
        knownAnimations: Object.keys(store.animations),
        knownCrates: Object.keys(store.crates),
        schema,
      })
    }
    return validateAnimation(id, doc, { schema })
  }

  function currentProblems() {
    const { kind, id } = store.active
    const doc = store.activeDocument()
    return id && doc ? validateDoc(kind, id, doc) : []
  }

  async function saveDoc(kind, id, expectedSource = source, expectedGen = connectionGen) {
    const isSameTarget = () => source === expectedSource && connectionGen === expectedGen
    let doc = store.getDocument(kind, id)
    if (!id || !doc || !isSameTarget()) return false
    const errs = validateDoc(kind, id, doc).filter((p) => p.severity === 'ERROR')
    if (errs.length > 0) {
      showProblems = true
      statusText = `Cannot save ${id}: ${errs.length} error(s)`
      statusKind = 'err'
      render()
      return false
    }
    const docKey = EditorStore.dirtyKey(kind, id)
    const { isUnloaded, overwriteReason, submittedOverwriteEpoch } = guards.saveConfirmation(kind, id, expectedSource.mode)
    if (isUnloaded || overwriteReason) {
      const docGen = store.docGeneration
      const confirmKey = `${expectedGen}:${docKey}:${docGen}`
      if (confirmingSaveKey === confirmKey) return false
      confirmingSaveKey = confirmKey
      const label = kind === 'crate' ? 'Crate' : 'Animation'
      const title = isUnloaded ? `Overwrite unloaded ${kind} '${id}'?` : `Overwrite ${kind} '${id}'?`
      const message = isUnloaded
        ? `${label} '${id}' is listed on the server, but it failed to load when you connected. Saving now will overwrite the server's copy with your local version. Continue?`
        : `This ${kind} was ${overwriteReason} and '${id}' already exists on this server. Overwrite it?`
      let ok = false
      try {
        ok = await confirmModal({
          title,
          message,
          confirmText: 'Overwrite',
          danger: true,
        })
      } finally {
        if (confirmingSaveKey === confirmKey) confirmingSaveKey = null
      }
      if (!ok || !isSameTarget() || store.docGeneration !== docGen) return false
      doc = store.getDocument(kind, id)
      if (!doc) return false
      const reErrs = validateDoc(kind, id, doc).filter((p) => p.severity === 'ERROR')
      if (reErrs.length > 0) {
        showProblems = true
        statusText = `Cannot save ${id}: ${reErrs.length} error(s)`
        statusKind = 'err'
        render()
        return false
      }
    }
    const targetSource = expectedSource
    const docCopy = structuredClone(doc)
    const savedSnapshot = EditorStore.snapshotText(docCopy)
    const savingLabel = `Saving ${kind} '${id}'…`
    const inFlight = targetSource.mode !== 'local' ? guards.beginRemoteSave(docKey, isSameTarget) : null
    try {
      return await saveQueue.enqueueSave(expectedGen, kind, id, async ({ isCancelled }) => {
        if (!isSameTarget() || isCancelled()) return false
        try {
          statusText = savingLabel
          statusKind = ''
          render()
          const res = kind === 'crate'
            ? await targetSource.saveCrate(id, docCopy)
            : await targetSource.saveAnimation(id, docCopy)
          if (!isSameTarget()) return false
          if (isCancelled()) {
            if (statusText === savingLabel) { statusText = ''; statusKind = ''; render() }
            return false
          }
          if (targetSource.mode === 'local' && !downloadYaml(id, docCopy)) return false
          guards.onSaveSettled(docKey, {
            savedSnapshot,
            submittedOverwriteEpoch,
            held: Boolean(res?.held),
            isRemote: targetSource.mode !== 'local',
            inFlight,
          })
          commitActiveField()
          store.clearDirty(kind, id, savedSnapshot)
          flushDraftNow()
          serverOffline = false
          offlineTimedOut = false
          offlineMessage = ''
          if (res?.held) {
            const why = res.reason ? ` (${res.reason})` : ''
            statusText = `Held edit #${res.id}${why} — approve with /xcrates edits inspect ${res.id}`
            statusKind = 'shared'
            showToast(`Submitted edit #${res.id} for approval`)
          } else if (res?.reloaded) {
            statusText = `Saved and reloaded ${kind} '${id}'`
            statusKind = 'live'
            showToast(`Saved & reloaded ${id}`)
          } else if (targetSource.mode === 'local') {
            statusText = `Exported ${id}.yml`
            statusKind = 'live'
            showToast(`Exported ${id}.yml`)
          } else {
            statusText = `Saved ${kind} '${id}' (run /xcrates reload to apply live)`
            statusKind = 'live'
            showToast(`Saved ${id}`)
          }
          return true
        } catch (e) {
          if (!isSameTarget()) return false
          if (isCancelled()) {
            if (statusText === savingLabel) { statusText = ''; statusKind = ''; render() }
            return false
          }
          if (e.offline) { serverOffline = true; offlineTimedOut = Boolean(e.timeout); offlineMessage = e.message }
          statusText = `Save failed: ${e.message}`
          statusKind = 'err'
          return false
        } finally {
          if (isSameTarget() && !isCancelled()) render()
        }
      })
    } finally {
      if (inFlight && guards.onSaveAborted(docKey, { isCurrent: isSameTarget, inFlight })) flushDraftNow()
    }
  }

  function ensureCommittedBeforeSave() {
    if (commitActiveField()) return true
    statusText = 'Could not commit pending field edits before saving'
    statusKind = 'err'
    render()
    return false
  }

  async function saveActive() {
    if (!ensureCommittedBeforeSave()) return
    const { kind, id } = store.active
    const activeKey = kind && id ? EditorStore.dirtyKey(kind, id) : null
    if (activeKey && rawTab.drafts.has(activeKey) && !rawTab.flushKey(activeKey)) {
      activeTab = 'raw'
      statusText = rawTab.parseErrors.get(activeKey) || 'Fix YAML syntax errors before saving'
      statusKind = 'err'
      render()
      return
    }
    await saveDoc(kind, id)
  }

  async function saveAllDirty() {
    if (!ensureCommittedBeforeSave()) return
    const targetSource = source
    const targetGen = connectionGen
    if (rawTab.hasPendingDrafts()) {
      const flushed = rawTab.flushAll()
      if (!flushed.ok) {
        const failedRef = parseDocKey(flushed.failedKey)
        activeTab = 'raw'
        statusText = flushed.error || 'Fix YAML syntax errors before saving'
        statusKind = 'err'
        if (failedRef) store.select(failedRef.kind, failedRef.id)
        render()
        return
      }
    }
    for (const key of [...store.dirty]) {
      if (source !== targetSource || connectionGen !== targetGen) break
      const [kind, ...rest] = key.split(':')
      const id = rest.join(':')
      if (!isSafeKey(id)) continue
      if (!(await saveDoc(kind, id, targetSource, targetGen))) break
    }
  }

  function downloadYaml(id, doc) {
    try {
      downloadBlob(`${id}.yml`, `${dumpYaml(doc)}\n`, 'text/yaml;charset=utf-8')
      return true
    } catch (e) {
      statusText = `Export failed: ${e?.message ?? e}`
      statusKind = 'err'
      render()
      return false
    }
  }

  async function resolveRawDrafts(keys, verb, message) {
    const choice = await choiceModal({
      title: 'Unapplied Raw YAML Changes',
      message,
      choices: [
        { label: 'Stay', value: 'cancel' },
        { label: 'Discard Drafts', value: 'discard', variant: 'danger' },
        { label: `Apply & Switch`, value: 'apply', variant: 'primary', autofocus: true },
      ],
      cancelValue: 'cancel',
    })
    if (choice === 'cancel') return 'cancel'
    if (choice === 'apply') {
      for (const k of keys) {
        if (!rawTab.flushKey(k)) {
          const failedRef = parseDocKey(k)
          activeTab = 'raw'
          statusText = rawTab.parseErrors.get(k) || `Fix YAML syntax errors before ${verb}`
          statusKind = 'err'
          if (failedRef) store.select(failedRef.kind, failedRef.id)
          render()
          return 'error'
        }
      }
      return 'applied'
    }
    for (const k of keys) rawTab.clearDrafts(k)
    return 'discarded'
  }

  async function switchTab(nextTab) {
    if (nextTab === activeTab) return true
    commitActiveField()
    if (activeTab === 'raw' && rawTab.hasPendingDrafts()) {
      const outcome = await resolveRawDrafts(
        [...rawTab.drafts.keys()],
        'switching',
        `You have ${rawTab.pendingCount()} unapplied raw YAML edit(s). What would you like to do before switching tabs?`,
      )
      if (outcome === 'cancel' || outcome === 'error') return false
    }
    if (nextTab !== 'animations') animationsTab.stopPlayback()
    activeTab = nextTab
    ensureActiveForTab(nextTab)
    render()
    return true
  }

  async function openConnectDialog({ keepCurrent = false, askOnUnsaved = false } = {}) {
    commitActiveField()
    let confirmedEditState = null
    if (askOnUnsaved && hasUnsavedWork()) {
      const choice = await choiceModal({
        title: 'Unsaved Changes',
        message: 'You have unsaved edits in the current workspace. Keep only your dirty edits on top of the new server, or discard them and load the server cleanly?',
        choices: [
          { label: 'Cancel', value: 'cancel' },
          { label: 'Discard & Load Server', value: 'discard', variant: 'danger' },
          { label: 'Keep Dirty Edits', value: 'keep', variant: 'primary', autofocus: true },
        ],
        cancelValue: 'cancel',
      })
      if (choice === 'cancel') return
      keepCurrent = choice === 'keep'
      if (!keepCurrent) confirmedEditState = captureEditState()
    }
    const raw = await promptModal({
      title: keepCurrent ? 'Reconnect / Save to Another Server' : 'Connect to Server',
      message: keepCurrent
        ? 'Paste a new /xcrates web or /xcrates share link (or 12-character code). Your current edits will stay loaded.'
        : 'Paste a /xcrates web or /xcrates share link (or 12-character code).',
      placeholder: 'https://crate.xali.to/#AbCdEf0123_-  or  AbCdEf0123_-',
      confirmText: 'Connect',
      validate: (v) => {
        const parsed = parseLinkInput(v)
        if (parsed.mode === 'invalid') return parsed.error
        if (parsed.mode === 'local') return 'Enter a valid /xcrates web link, direct API link, or 12-character code.'
        return null
      },
    })
    if (!raw) return
    const parsed = parseLinkInput(raw)
    const nextSource = parsed.mode === 'relay'
      ? new RelaySource(parsed.relay, parsed.code)
      : new DirectSource(parsed.api, parsed.token)
    const prevStatusText = statusText
    const prevStatusKind = statusKind
    const beforeAttempt = connectAttempt
    try {
      statusText = 'Connecting…'
      statusKind = ''
      render()
      const connected = await connectTo(nextSource, parsed.crate, { keepCurrent, startEdit: confirmedEditState })
      if (connected) {
        showToast(statusKind === 'shared' ? statusText : `Connected to ${info.plugin} (${info.owner})`)
      } else if (connectAttempt === beforeAttempt + 1 && statusText === 'Connecting…' && statusKind === '') {
        statusText = prevStatusText
        statusKind = prevStatusKind
      }
    } catch (err) {
      if (connectAttempt !== beforeAttempt + 1) return
      if (!source || source === nextSource) {
        serverOffline = Boolean(err.offline)
        offlineTimedOut = Boolean(err.offline && err.timeout)
        offlineMessage = err.message
      }
      statusText = err.message
      statusKind = 'err'
    }
    render()
  }

  function importYamlFile() {
    commitActiveField()
    const input = document.createElement('input')
    input.type = 'file'
    input.accept = '.yml,.yaml'
    input.onchange = async () => {
      const file = input.files?.[0]
      if (!file) return
      const startGen = connectionGen
      try {
        const parsed = parseYaml(await file.text())
        if (connectionGen !== startGen) return
        commitActiveField()
        if (!isPlainObject(parsed)) throw new Error('YAML root must be a mapping')
        let baseId = file.name.replace(/\.(ya?ml)$/i, '').toLowerCase().replace(/[^a-z0-9_-]/g, '_').slice(0, 64) || 'imported'
        if (!isSafeId(baseId)) baseId = 'imported'
        const isAnim = Array.isArray(parsed.stages) || typeof parsed.type === 'string'
        const targetKind = isAnim ? 'animation' : 'crate'
        const targetTab = isAnim ? 'animations' : 'crates'
        const targetKey = EditorStore.dirtyKey(targetKind, baseId)
        if (store.getDocument(targetKind, baseId) && (store.dirty.has(targetKey) || rawTab.drafts.has(targetKey))) {
          const ok = await confirmModal({
            title: `Replace '${baseId}'?`,
            message: `'${baseId}' has unsaved edits or an unapplied raw draft. Replace it with ${file.name}?`,
            confirmText: 'Replace',
            danger: true,
          })
          if (!ok || connectionGen !== startGen) return
        }
        const otherPending = [...rawTab.drafts.keys()].filter((k) => k !== targetKey)
        if (activeTab === 'raw' && otherPending.length > 0) {
          const outcome = await resolveRawDrafts(
            otherPending,
            'importing',
            `You have ${otherPending.length} other unapplied raw YAML edit(s). What would you like to do before importing?`,
          )
          if (outcome === 'cancel' || outcome === 'error' || connectionGen !== startGen) return
        }
        rawTab.clearDrafts(targetKey)
        animationsTab.stopPlayback()
        if (isAnim) animationsTab.stageIndex = 0
        activeTab = targetTab
        guards.onImport(targetKey, () => {
          if (isAnim) store.setAnimation(baseId, parsed, { source: 'import' })
          else store.setCrate(baseId, parsed, { source: 'import' })
        })
        store.select(targetKind, baseId)
        statusText = `Imported ${file.name}`
        statusKind = 'live'
        showToast(`Imported ${file.name}`)
      } catch (e) {
        if (connectionGen !== startGen) return
        statusText = `Import failed: ${e.message}`
        statusKind = 'err'
      }
      render()
    }
    input.click()
  }

  async function restoreDraft() {
    const draft = savedDraft
    if (!draft) return
    commitActiveField()
    const startGen = connectionGen
    const curFp = sourceFingerprint(source)
    const rawKeys = Object.keys(draft.rawDrafts ?? {})
    const recoveredKeys = new Set([...(draft.dirty ?? []), ...rawKeys])
    const totalCount = recoveredKeys.size
    const currentKeys = new Set([...store.dirty, ...rawTab.drafts.keys()])
    const overlap = [...recoveredKeys].filter((k) => currentKeys.has(k))
    const draftOrigin = typeof draft.source === 'string' && draft.source ? draft.source : null
    const sourceMismatch = Boolean((draftOrigin && draftOrigin !== curFp) || (source?.mode !== 'local' && !draftOrigin))
    if (sourceMismatch || overlap.length > 0) {
      const parts = []
      if (sourceMismatch) {
        const originLabel = draftOrigin ? `'${draftOrigin}'` : 'an unknown or older source'
        parts.push(`This draft was saved for ${originLabel}, while you are connected to '${curFp}'.`)
      }
      if (overlap.length > 0) {
        const preview = overlap.slice(0, 5).join(', ')
        const more = overlap.length > 5 ? ` (+${overlap.length - 5} more)` : ''
        parts.push(`Restoring will replace your current unsaved edits to ${preview}${more}.`)
      }
      parts.push(`Restore the ${totalCount} unsaved document(s) anyway?`)
      const ok = await confirmModal({
        title: sourceMismatch ? 'Restore Draft from Different Source?' : 'Replace Unsaved Changes?',
        message: parts.join(' '),
        confirmText: sourceMismatch ? 'Restore Draft' : 'Replace',
        danger: true,
      })
      if (!ok || connectionGen !== startGen || savedDraft !== draft) return
    }
    savedDraft = null
    const recoveredToken = draftToken(draft)
    const savedReasons = isPlainObject(draft.overwriteReasons) ? draft.overwriteReasons : {}
    const restoredReasonFor = (k, fallback) => {
      if (source.mode === 'local' || !guards.isKnownServerDoc(k)) return fallback
      if (Object.hasOwn(savedReasons, k) && typeof savedReasons[k] === 'string' && savedReasons[k]) return savedReasons[k]
      if (sourceMismatch) return 'restored from a draft saved for another source'
      return fallback
    }
    const restoredStoreKeys = new Set()
    for (const k of draft.dirty ?? []) {
      const ref = parseDocKey(k)
      if (!ref) continue
      const before = guards.storeGuardFor(k)
      const prevUndoTop = store.undoStack.at(-1)
      if (ref.kind === 'crate' && ownPlain(draft.crates, ref.id)) {
        store.setCrate(ref.id, draft.crates[ref.id], { markDirty: true, recordUndo: true, source: 'draft-restore' })
        guards.onRestoreStore(k, { afterReason: restoredReasonFor(k, null), before, prevUndoTop })
        restoredStoreKeys.add(k)
      } else if (ref.kind === 'animation' && ownPlain(draft.animations, ref.id)) {
        store.setAnimation(ref.id, draft.animations[ref.id], { markDirty: true, recordUndo: true, source: 'draft-restore' })
        guards.onRestoreStore(k, { afterReason: restoredReasonFor(k, null), before, prevUndoTop })
        restoredStoreKeys.add(k)
      }
    }
    let firstRawRef = null
    for (const [k, text] of Object.entries(draft.rawDrafts ?? {})) {
      const ref = parseDocKey(k)
      if (!ref || typeof text !== 'string') continue
      if (!store.getDocument(ref.kind, ref.id)) {
        const before = guards.storeGuardFor(k)
        const prevUndoTop = store.undoStack.at(-1)
        const base = ref.kind === 'crate' ? ownPlain(draft.crates, ref.id) : ownPlain(draft.animations, ref.id)
        if (ref.kind === 'crate') {
          store.setCrate(ref.id, base ?? {}, { markDirty: true, recordUndo: true, source: 'draft-restore' })
        } else {
          store.setAnimation(ref.id, base ?? {}, { markDirty: true, recordUndo: true, source: 'draft-restore' })
        }
        guards.onRestoreStore(k, { afterReason: restoredReasonFor(k, null), before, prevUndoTop })
        restoredStoreKeys.add(k)
      }
      guards.onRestoreRaw(k, { afterReason: restoredReasonFor(k, null), restoredStore: restoredStoreKeys.has(k) })
      rawTab.drafts.set(k, text)
      rawTab.parseErrors.delete(k)
      if (!firstRawRef) firstRawRef = ref
    }
    if (firstRawRef) {
      activeTab = 'raw'
      store.select(firstRawRef.kind, firstRawRef.id)
    } else if (!store.active.id) {
      const firstCrate = Object.keys(store.crates)[0]
      const firstAnim = Object.keys(store.animations)[0]
      if (firstCrate) store.select('crate', firstCrate)
      else if (firstAnim) store.select('animation', firstAnim)
    }
    const persisted = flushDraftNow()
    if (persisted) {
      if (recoveredToken && recoveredToken.key !== lastWrittenDraft?.key) {
        dismissDraft(recoveredToken)
      }
      showToast('Restored unsaved draft')
    } else {
      savedDraft = draft
      statusText = 'Restored draft, but browser storage could not keep a copy. Save or export your changes now.'
      statusKind = 'err'
      showToast('Restored draft (could not persist copy to storage)')
    }
    render()
  }

  function render() {
    if (!root) return
    ensureActiveForTab()
    const scrolls = new Map()
    for (const node of root.querySelectorAll('[data-scroll-key]')) {
      scrolls.set(node.getAttribute('data-scroll-key'), { top: node.scrollTop, left: node.scrollLeft })
    }
    const activeEl = document.activeElement
    const focusKey = activeEl && root.contains(activeEl) ? activeEl.getAttribute?.('data-scroll-key') : null
    const focusSel = focusKey && typeof activeEl.selectionStart === 'number'
      ? { start: activeEl.selectionStart, end: activeEl.selectionEnd }
      : null
    const renderDocKey = `${store.active.kind}:${store.active.id ?? ''}`
    const renderTab = activeTab
    const renderSurface = `${renderDocKey}|${renderTab}|${store.docGeneration}|${renderTab === 'crates' ? cratesTab.subtab : ''}`
    const savedFields = !focusKey && renderSurface === lastRenderedSurface
      ? captureFields(root, activeEl, FIELD_OPTS)
      : []

    const probs = currentProblems()
    const { kind, id } = store.active
    const dirty = isActiveDirty()
    const dirtyCount = totalDirtyCount()
    const { header, nav, drawer, syncDirty } = buildChrome({
      schema, store, prefs, source, info, serverOffline, offlineTimedOut, statusText, statusKind, activeTab, showProblems, probs, id, dirty, dirtyCount,
      onRender: render,
      onToast: showToast,
      onConnect: () => openConnectDialog({ askOnUnsaved: true }),
      onHistory: runHistory,
      onImport: importYamlFile,
      onSaveAll: saveAllDirty,
      onSaveActive: saveActive,
      onSwitchTab: switchTab,
      onToggleProblems: () => { showProblems = !showProblems; render() },
      onSelectProblem: async (p) => {
        const target = kind === 'crate' ? 'crates' : kind === 'animation' ? 'animations' : null
        if (!target) return
        if (activeTab !== target && !(await switchTab(target))) return
        if (target === 'crates') cratesTab.jumpToPath(p.path)
        else animationsTab.jumpToPath(p.path)
      },
    })
    const banners = buildBanners({
      serverOffline, offlineTimedOut, offlineMessage, info, savedDraft, draftSaveError, kind, id,
      onReconnect: () => openConnectDialog({ keepCurrent: true }),
      onDownloadActive: (dk, did) => {
        commitActiveField()
        const activeKey = EditorStore.dirtyKey(dk, did)
        if (rawTab.drafts.has(activeKey)) downloadBlob(`${did}.yml`, rawTab.drafts.get(activeKey), 'text/yaml;charset=utf-8')
        else downloadYaml(did, store.activeDocument())
      },
      onRestoreDraft: restoreDraft,
      onDiscardDraft: () => {
        const draft = savedDraft
        savedDraft = null
        const token = draftToken(draft)
        if (token) {
          if (token.writer === writerId && token.key === lastWrittenDraft?.key) {
            clearDraftMatching(token, writerId)
            lastWrittenDraft = null
          } else {
            dismissDraft(token)
          }
        }
        if (store.dirty.size > 0 || rawTab?.hasPendingDrafts()) scheduleDraft()
        render()
      },
    })

    const main = el('main', {})
    if (banners.childNodes.length > 0) main.append(banners)
    if (activeTab !== 'animations') animationsTab.stopPlayback()
    if (activeTab === 'crates') main.append(cratesTab.render())
    else if (activeTab === 'animations') main.append(animationsTab.render())
    else if (activeTab === 'raw') main.append(rawTab.render())
    else main.append(packTab.render())

    root.replaceChildren(header, nav, main, drawer)
    syncChromeDirty = syncDirty
    lastRenderedSurface = `${kind}:${id ?? ''}|${activeTab}|${store.docGeneration}|${activeTab === 'crates' ? cratesTab.subtab : ''}`

    for (const [key, pos] of scrolls) {
      const target = root.querySelector(`[data-scroll-key="${escapeSelector(key)}"]`)
      if (target) {
        target.scrollTop = pos.top
        target.scrollLeft = pos.left
        if (key === 'raw-editor') rawTab._editor?.syncScroll()
      }
    }
    if (focusKey) {
      const target = root.querySelector(`[data-scroll-key="${escapeSelector(focusKey)}"]`)
      if (target && typeof target.focus === 'function') {
        target.focus({ preventScroll: true })
        if (focusSel && typeof target.setSelectionRange === 'function') {
          try { target.setSelectionRange(focusSel.start, focusSel.end) } catch { /* ignore */ }
        }
      }
    } else if (savedFields.length > 0 && renderDocKey === `${kind}:${id ?? ''}` && renderTab === activeTab) {
      restoreFields(root, savedFields, FIELD_OPTS)
    }
  }

  bindDirtyFieldTracking(document, () => root, FIELD_OPTS)

  const isEditableActive = () => {
    const active = document.activeElement
    return Boolean(active && (active.tagName === 'TEXTAREA' || active.tagName === 'INPUT' || active.tagName === 'SELECT' || active.isContentEditable))
  }

  window.addEventListener('keydown', (e) => {
    if (e.defaultPrevented || isModalOpen()) return
    if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 's') {
      e.preventDefault()
      if (!info.readOnly) saveActive()
    } else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'z' && !e.shiftKey) {
      if (!isEditableActive()) {
        e.preventDefault()
        runHistory('undo')
      }
    } else if ((e.ctrlKey || e.metaKey) && (e.key.toLowerCase() === 'y' || (e.key.toLowerCase() === 'z' && e.shiftKey))) {
      if (!isEditableActive()) {
        e.preventDefault()
        runHistory('redo')
      }
    }
  })

  window.addEventListener('beforeunload', (e) => {
    commitActiveField()
    flushDraftNow()
    if (hasUnsavedWork()) e.preventDefault()
  })

  store.subscribe((_s, meta) => {
    const metaKey = (meta?.kind && meta?.id) ? EditorStore.dirtyKey(meta.kind, meta.id) : null
    const preClearGuard = metaKey ? guards.storeGuardFor(metaKey) : null
    if (meta?.docChanged && meta.source !== 'raw') {
      if (metaKey) rawTab.clearDrafts(metaKey)
      else rawTab.clearDrafts()
    }
    if (meta?.source === 'connect') restorePendingConnectRaw()
    if (guards.onStoreEvent(meta, preClearGuard)) scheduleDraft()
    if (meta?.docChanged) scheduleDraft()
    render()
  })
  prefs.onChange(() => render())
  renderEnv.onPackMetaChange = () => {
    if (packTab?.packStatus.startsWith('Could not refresh pack metadata:')) packTab.clearStatus()
    render()
  }
  renderEnv.onPackMetaError = (err) => {
    if (packTab) packTab.packStatus = `Could not refresh pack metadata: ${err?.message ?? err}`
    render()
  }
  render()
  if (prefs.needsConsent) {
    openCookieConsentModal(prefs, { onNotice: (msg) => showToast(msg) })
  }
}
