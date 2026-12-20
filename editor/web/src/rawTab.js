// Live synchronized Raw YAML tab for inspecting, copying, downloading, or editing the active crate/animation YAML.

import { el } from './form.js'
import { createCodeEditor } from './shared/highlight.js'
import { downloadBlob, isSafeKey, stringifySafeJson } from './shared/util.js'
import { EditorStore } from './store.js'
import { dumpYaml, parseYaml } from './yaml.js'

export class RawTab {
  constructor({ store, getInfo, onDraftChange = null, shouldForceApply = null }) {
    this.store = store
    this.getInfo = getInfo
    this.onDraftChange = onDraftChange
    this.shouldForceApply = shouldForceApply
    /** Unapplied per-document YAML drafts (`kind:id` -> text) so Ctrl+S and syntax errors never discard user edits. */
    this.drafts = new Map()
    /** Per-document YAML parse errors (`kind:id` -> message). */
    this.parseErrors = new Map()
    /** Reused `createCodeEditor` instance so unrelated redraws preserve caret, focus, and scroll. */
    this._editor = null
    this._editorKey = null
    this._editorReadOnly = null
    this._statusEl = null
    this._revertBtn = null
  }

  activeKey() {
    const { kind, id } = this.store.active
    return kind && id ? `${kind}:${id}` : null
  }

  get parseError() {
    const key = this.activeKey()
    return key ? (this.parseErrors.get(key) ?? null) : null
  }

  set parseError(value) {
    const key = this.activeKey()
    if (!key) return
    if (value) this.parseErrors.set(key, value)
    else this.parseErrors.delete(key)
  }

  hasPendingDrafts() {
    return this.drafts.size > 0
  }

  pendingCount() {
    return this.drafts.size
  }

  /** Clears a single draft (when [key] is supplied) or all unapplied drafts and parse errors. */
  clearDrafts(key = null) {
    const hadAny = key ? this.drafts.has(key) : this.drafts.size > 0
    if (key) {
      this.drafts.delete(key)
      this.parseErrors.delete(key)
    } else {
      this.drafts.clear()
      this.parseErrors.clear()
    }
    if (this._revertBtn && (!key || key === this._editorKey)) {
      this._revertBtn.disabled = !this._editorKey || !this.drafts.has(this._editorKey)
    }
    if (hadAny) this.onDraftChange?.()
  }

  /** Applies the unapplied draft for `kind:id` (or the active document). Returns false on parse or apply error. */
  flushKey(key = this.activeKey()) {
    if (!key || !this.drafts.has(key)) return true
    const [kind, ...rest] = key.split(':')
    const id = rest.join(':')
    if (!isSafeKey(id)) {
      this.parseErrors.set(key, `Invalid document ID: '${id}'`)
      if (this._editor && this._editorKey === key) this._editor.setBad(true)
      this.store.emit({ source: 'raw-error', docChanged: false, kind, id })
      return false
    }
    const raw = this.drafts.get(key)
    let parsed
    try {
      parsed = parseYaml(raw)
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        throw new Error('YAML root must be a mapping')
      }
    } catch (e) {
      this.parseErrors.set(key, `YAML parse error: ${e.message}`)
      if (this._editor && this._editorKey === key) this._editor.setBad(true)
      this.store.emit({ source: 'raw-error', docChanged: false, kind, id })
      return false
    }

    const bucket = kind === 'crate' ? this.store.crates : this.store.animations
    const hadPrev = Object.hasOwn(bucket, id)
    let unchanged = false
    if (hadPrev) {
      try {
        stringifySafeJson(bucket[id])
        unchanged = EditorStore.snapshotText(bucket[id]) === EditorStore.snapshotText(parsed)
      } catch {
        unchanged = false
      }
    }
    if (unchanged && !this.shouldForceApply?.(key)) {
      this.parseErrors.delete(key)
      this.drafts.delete(key)
      if (this._editor && this._editorKey === key) {
        this._editor.setBad(false)
        const canonical = `${dumpYaml(bucket[id])}\n`
        if (this._editor.getValue() !== canonical) this._editor.setValue(canonical)
      }
      if (this._statusEl && this._editorKey === key) {
        this._statusEl.className = 'muted'
        this._statusEl.textContent = `${kind}s/${id}.yml`
      }
      if (this._revertBtn && this._editorKey === key) this._revertBtn.disabled = true
      this.onDraftChange?.()
      return true
    }
    const prevDoc = hadPrev ? structuredClone(bucket[id]) : undefined
    const wasDirty = this.store.dirty.has(key)
    const hadSnap = this.store.savedSnapshots.has(key)
    const prevSnap = this.store.savedSnapshots.get(key)
    const prevUndo = this.store.undoStack.slice()
    const prevRedo = this.store.redoStack.slice()
    const prevActive = { ...this.store.active }
    const prevGen = this.store.docGeneration

    this.parseErrors.delete(key)
    this.drafts.delete(key)
    try {
      if (kind === 'crate') this.store.setCrate(id, parsed, { source: 'raw' })
      else this.store.setAnimation(id, parsed, { source: 'raw' })
      return true
    } catch (e) {
      // Roll back the store and retain the raw draft so a downstream listener failure never loses user edits.
      if (hadPrev) bucket[id] = prevDoc
      else delete bucket[id]
      if (wasDirty) this.store.dirty.add(key)
      else this.store.dirty.delete(key)
      if (hadSnap) this.store.savedSnapshots.set(key, prevSnap)
      else this.store.savedSnapshots.delete(key)
      this.store.undoStack = prevUndo
      this.store.redoStack = prevRedo
      this.store.active = prevActive
      this.store.docGeneration = prevGen
      this.drafts.set(key, raw)
      this.parseErrors.set(key, `Failed to apply YAML: ${e?.message ?? e}`)
      if (this._editor && this._editorKey === key) this._editor.setBad(true)
      if (this._statusEl && this._editorKey === key) {
        this._statusEl.className = 'bad'
        this._statusEl.textContent = this.parseErrors.get(key)
      }
      if (this._revertBtn && this._editorKey === key) this._revertBtn.disabled = false
      return false
    }
  }

  /** Applies the unapplied raw YAML draft for the active document. */
  flush() {
    return this.flushKey(this.activeKey())
  }

  /** Applies every pending raw YAML draft across all documents. Returns `{ ok, failedKey, error }`. */
  flushAll() {
    for (const key of [...this.drafts.keys()]) {
      if (!this.flushKey(key)) {
        return { ok: false, failedKey: key, error: this.parseErrors.get(key) ?? 'YAML parse error' }
      }
    }
    return { ok: true, failedKey: null, error: null }
  }

  render() {
    const readOnly = Boolean(this.getInfo()?.readOnly)
    const doc = this.store.activeDocument()
    const { kind, id } = this.store.active
    const wrap = el('div', { class: 'raw-wrap' })

    if (!doc || !id) {
      this._statusEl = null
      this._revertBtn = null
      wrap.append(el('p', { class: 'muted' }, 'Select a crate or animation first.'))
      return wrap
    }

    const key = `${kind}:${id}`
    const hasDraft = this.drafts.has(key)
    let serializeErr = null
    let yamlText
    if (hasDraft) {
      yamlText = this.drafts.get(key)
    } else {
      try {
        yamlText = `${dumpYaml(doc)}\n`
      } catch (e) {
        yamlText = ''
        serializeErr = `Could not format YAML: ${e?.message ?? e}`
      }
    }
    const currentErr = this.parseErrors.get(key) ?? serializeErr
    const status = el(
      'span',
      { class: currentErr ? 'bad' : 'muted', role: 'status', 'aria-live': 'polite' },
      currentErr || `${kind}s/${id}.yml${hasDraft ? ' (unapplied edits)' : ''}`,
    )

    if (!this._editor || this._editorReadOnly !== readOnly) {
      this._editor?.dispose()
      this._editor = createCodeEditor({
        value: yamlText,
        language: 'yaml',
        readOnly,
        ariaLabel: `${kind}s/${id}.yml`,
        className: 'raw-yaml',
        textareaClass: 'raw-yaml',
        scrollKey: 'raw-editor',
        bad: Boolean(currentErr),
        onInput: (next) => {
          if (this._editorReadOnly || !this._editorKey) return
          const active = this._editorKey
          this.drafts.set(active, next)
          this.parseErrors.delete(active)
          this._editor.setBad(false)
          if (this._statusEl) {
            const [k, ...r] = active.split(':')
            this._statusEl.className = 'muted'
            this._statusEl.textContent = `${k}s/${r.join(':')}.yml (unapplied edits)`
          }
          if (this._revertBtn) this._revertBtn.disabled = false
          this.onDraftChange?.()
        },
      })
      this._editorReadOnly = readOnly
      this._editorKey = key
    } else {
      const switched = this._editorKey !== key
      this._editorKey = key
      this._editor.textarea.setAttribute('aria-label', `${kind}s/${id}.yml`)
      if (switched) {
        this._editor.setValue(yamlText)
        this._editor.textarea.scrollTop = 0
        this._editor.textarea.scrollLeft = 0
        this._editor.syncScroll()
      } else if (this._editor.getValue() !== yamlText) {
        this._editor.setValue(yamlText)
      }
      this._editor.setBad(Boolean(currentErr))
    }
    this._statusEl = status
    const editor = this._editor

    const toolbar = el('div', { class: 'raw-toolbar' },
      el('strong', {}, `${kind === 'crate' ? 'Crate' : 'Animation'}: ${id}`),
      el('div', { class: 'spacer' }),
      status,
      el('button', {
        class: 'small',
        onClick: async () => {
          if (serializeErr && !this.drafts.has(key)) return
          if (!navigator.clipboard?.writeText) {
            status.className = 'bad'
            status.textContent = 'Clipboard unavailable in this browser context.'
            return
          }
          try {
            await navigator.clipboard.writeText(editor.getValue())
            status.className = 'muted'
            status.textContent = 'Copied YAML to clipboard!'
          } catch (err) {
            status.className = 'bad'
            status.textContent = `Copy failed: ${err?.message ?? 'permission denied'}`
          }
        },
      }, 'Copy YAML'),
      el('button', {
        class: 'small',
        onClick: () => {
          if (serializeErr && !this.drafts.has(key)) return
          downloadBlob(`${id}.yml`, editor.getValue(), 'text/yaml;charset=utf-8')
        },
      }, 'Download .yml'),
    )

    this._revertBtn = null
    if (!readOnly) {
      const revertBtn = el('button', {
        class: 'small',
        disabled: !hasDraft,
        onClick: () => {
          this.clearDrafts(key)
          this.store.emit({ source: 'raw-revert', docChanged: false, kind, id })
        },
      }, 'Revert')
      this._revertBtn = revertBtn
      toolbar.append(revertBtn)
      toolbar.append(el('button', {
        class: 'small primary',
        onClick: () => {
          if (serializeErr && !this.drafts.has(key)) return
          this.drafts.set(key, editor.getValue())
          this.flushKey(key)
        },
      }, 'Apply YAML'))
    }

    wrap.append(toolbar, editor.element)
    return wrap
  }
}
