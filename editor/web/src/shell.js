// Top bar, tab navigation, contextual banners, and problems drawer builders for XaliCrates.

import { el } from './form.js'
import { configureRenderer, PACK_FORMATS, renderEnv } from './renderer.js'
import { fill } from './shared/dom.js'
import { t } from './shared/i18n.js'
import { openPrefsDialog } from './shared/prefsPanel.js'

/** Builds the contextual status/recovery banner stack (offline, IP notice, autosave warning, recovered draft). */
export function buildBanners({
  serverOffline,
  offlineTimedOut = false,
  offlineMessage,
  info,
  savedDraft,
  draftSaveError = false,
  kind,
  id,
  onReconnect,
  onDownloadActive,
  onRestoreDraft,
  onDiscardDraft,
}) {
  const banners = el('div', { class: 'banners' })
  if (serverOffline) {
    const backupNote = draftSaveError
      ? ' Browser storage could not save your latest backup — download your file before closing this tab.'
      : ' Your edits are safe in memory.'
    banners.append(el('div', { class: 'banner err' },
      el('span', {}, `${offlineTimedOut ? 'Request timed out' : 'Connection lost'}: ${offlineMessage || 'The server stopped responding.'}${backupNote}`),
      el('div', { class: 'banner-actions' },
        el('button', { class: 'small primary', onClick: onReconnect }, 'Reconnect / Save to Another Server'),
        id ? el('button', { class: 'small', onClick: () => onDownloadActive(kind, id) }, `Download ${id}.yml`) : null,
      ),
    ))
  }
  if (!serverOffline && info.ipVerified === false && info.ipNotice) {
    banners.append(el('div', { class: 'banner warn' }, el('span', {}, info.ipNotice)))
  }
  if (draftSaveError) {
    banners.append(el('div', { class: 'banner warn' },
      el('span', {}, 'Autosave paused: Browser storage could not save your latest local backup (quota full or unsupported number). Save to a server or export .yml to avoid losing edits.')))
  }
  if (savedDraft) {
    const count = new Set([...(savedDraft.dirty ?? []), ...Object.keys(savedDraft.rawDrafts ?? {})]).size
    banners.append(el('div', { class: 'banner info' },
      el('span', {}, `Recovered ${count || 'unsaved'} local draft edit(s) from a previous session.`),
      el('div', { class: 'banner-actions' },
        el('button', { class: 'small primary', onClick: onRestoreDraft }, 'Restore Draft'),
        el('button', { class: 'small', onClick: onDiscardDraft }, 'Discard'),
      ),
    ))
  }
  return banners
}

/** Builds the header bar, primary tab strip, and problems drawer for XaliCrates. */
export function buildChrome({
  schema,
  store,
  prefs,
  source,
  info,
  serverOffline,
  offlineTimedOut = false,
  statusText,
  statusKind,
  activeTab,
  showProblems,
  probs,
  id,
  dirty,
  dirtyCount: pendingDirtyCount = null,
  onRender,
  onToast,
  onConnect,
  onHistory,
  onImport,
  onSaveAll,
  onSaveActive,
  onSwitchTab,
  onToggleProblems,
  onSelectProblem,
}) {
  const errCount = probs.filter((p) => p.severity === 'ERROR').length
  const warnCount = probs.filter((p) => p.severity === 'WARNING').length
  const dirtyCount = pendingDirtyCount ?? store.dirty.size

  const connBadge = source.mode === 'local'
    ? el('span', { class: 'pill' }, 'Standalone')
    : serverOffline
      ? el('span', { class: 'pill err' }, offlineTimedOut ? 'Timed Out' : 'Disconnected')
      : info.readOnly
        ? el('span', { class: 'pill' }, 'Read-Only')
        : info.shared
          ? el('span', { class: 'pill shared' }, `Shared · ${source.from || info.owner}`)
          : info.ipVerified === false
            ? el('span', { class: 'pill shared' }, `Unverified IP · ${info.owner}`)
            : el('span', { class: 'pill live' }, `Live · ${info.clientName || info.owner}`)

  const versionSelect = el('select', {
    title: 'Minecraft version (matches XaliMenu supported versions)',
    style: 'min-height:26px;padding:2px 6px;font-size:12px',
    onChange: (e) => { configureRenderer({ version: e.target.value }); onRender() },
  }, ...PACK_FORMATS.map((f) => el('option', {
    value: f.version,
    selected: (renderEnv.assets?.versionBranch ?? PACK_FORMATS[0].branch) === f.branch,
  }, `MC ${f.version}`)))

  const saveLabel = (isDirty) => (source.mode === 'local'
    ? 'Export .yml'
    : (info.shared || info.ipVerified === false) ? 'Submit Edit' : (isDirty ? 'Save*' : 'Save'))
  const saveAllBtn = !info.readOnly && source.mode !== 'local'
    ? el('button', { class: 'small', hidden: dirtyCount <= 1, onClick: onSaveAll }, `Save All (${dirtyCount})`)
    : null
  const saveBtn = !info.readOnly
    ? el('button', {
      class: 'small primary',
      disabled: !id,
      onClick: onSaveActive,
      title: 'Save active document (Ctrl+S)',
    }, saveLabel(dirty))
    : null
  let lastSaveLabel = saveLabel(dirty)
  let lastDirtyCount = dirtyCount
  const syncDirty = (nextDirty, nextCount) => {
    if (saveBtn) {
      const nextLabel = saveLabel(nextDirty)
      if (nextLabel !== lastSaveLabel) {
        lastSaveLabel = nextLabel
        fill(saveBtn, nextLabel)
      }
    }
    if (saveAllBtn && nextCount !== lastDirtyCount) {
      lastDirtyCount = nextCount
      saveAllBtn.hidden = nextCount <= 1
      fill(saveAllBtn, `Save All (${nextCount})`)
    }
  }

  const header = el('header', { class: 'topbar' },
    el('div', { class: 'brand' }, el('span', { class: 'xali' }, 'XALI'), 'CRATES', el('span', { class: 'muted', style: 'font-weight:400;font-size:12px' }, `v${schema.version}`)),
    connBadge,
    versionSelect,
    el('span', { class: `pill ${statusKind}`, style: 'max-width:340px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap', title: statusText }, statusText),
    el('div', { class: 'spacer' }),
    el('button', { class: 'small', onClick: onConnect }, source.mode === 'local' ? 'Connect' : 'Load Link'),
    el('button', { class: 'small', disabled: !store.canUndo(), onClick: () => onHistory('undo'), title: 'Undo (Ctrl+Z)' }, 'Undo'),
    el('button', { class: 'small', disabled: !store.canRedo(), onClick: () => onHistory('redo'), title: 'Redo (Ctrl+Y)' }, 'Redo'),
    el('button', { class: 'small', onClick: onImport }, 'Import .yml'),
    saveAllBtn,
    saveBtn,
    el('button', {
      class: 'small prefs-trigger',
      title: t('prefs.buttonTitle'),
      'aria-label': t('prefs.button'),
      onClick: () => openPrefsDialog(prefs, { onNotice: onToast }),
    }, '⚙'),
  )

  const nav = el('nav', { class: 'tabs', role: 'tablist', 'aria-label': 'Editor sections' },
    el('button', { role: 'tab', 'aria-selected': String(activeTab === 'crates'), class: activeTab === 'crates' ? 'active' : '', onClick: () => onSwitchTab('crates') }, `Crates (${Object.keys(store.crates).length})`),
    el('button', { role: 'tab', 'aria-selected': String(activeTab === 'animations'), class: activeTab === 'animations' ? 'active' : '', onClick: () => onSwitchTab('animations') }, `Animations (${Object.keys(store.animations).length})`),
    el('button', { role: 'tab', 'aria-selected': String(activeTab === 'raw'), class: activeTab === 'raw' ? 'active' : '', onClick: () => onSwitchTab('raw') }, 'Raw YAML'),
    el('button', { role: 'tab', 'aria-selected': String(activeTab === 'pack'), class: activeTab === 'pack' ? 'active' : '', onClick: () => onSwitchTab('pack') }, `Pack & Glyphs${renderEnv.pack ? ' ✓' : ''}`),
    el('div', { class: 'spacer' }),
    el('button', {
      class: `small${errCount > 0 ? ' danger' : ''}`,
      'aria-expanded': String(showProblems),
      'aria-controls': 'problems-drawer',
      onClick: onToggleProblems,
    }, errCount > 0 ? `⚠ ${errCount} Error(s), ${warnCount} Warn` : warnCount > 0 ? `⚠ ${warnCount} Warning(s)` : '✓ Valid'),
  )

  const drawer = el('div', { id: 'problems-drawer', class: 'problems-bar', hidden: !showProblems })
  if (probs.length === 0) {
    drawer.append(el('div', { class: 'good' }, 'No problems found in the active document.'))
  } else {
    for (const p of probs) {
      drawer.append(el('button', {
        class: 'problem-row',
        onClick: () => onSelectProblem(p),
      },
        el('span', { class: `sev ${p.severity === 'ERROR' ? 'bad' : 'warn'}` }, p.severity),
        el('span', { class: 'path' }, p.path),
        el('span', {}, p.message),
      ))
    }
  }

  return { header, nav, drawer, syncDirty }
}
