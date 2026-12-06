// Live synchronized Raw YAML tab for inspecting, copying, downloading, or editing the active crate/animation YAML.

import { el } from './form.js'
import { dumpYaml, parseYaml } from './yaml.js'

export class RawTab {
  constructor({ store, getInfo }) {
    this.store = store
    this.getInfo = getInfo
    this.parseError = null
    /** Unapplied per-document YAML drafts (`kind:id` -> text) so Ctrl+S and syntax errors never discard user edits. */
    this.drafts = new Map()
  }

  activeKey() {
    const { kind, id } = this.store.active
    return kind && id ? `${kind}:${id}` : null
  }

  /** Applies any unapplied raw YAML draft for the active document. Returns false if a syntax error blocks saving. */
  flush() {
    const key = this.activeKey()
    if (!key || !this.drafts.has(key)) return true
    const { kind, id } = this.store.active
    const raw = this.drafts.get(key)
    try {
      const parsed = parseYaml(raw)
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        throw new Error('YAML root must be a mapping')
      }
      this.parseError = null
      this.drafts.delete(key)
      if (kind === 'crate') this.store.setCrate(id, parsed)
      else this.store.setAnimation(id, parsed)
      return true
    } catch (e) {
      this.parseError = `YAML parse error: ${e.message}`
      this.store.emit()
      return false
    }
  }

  render() {
    const readOnly = Boolean(this.getInfo()?.readOnly)
    const doc = this.store.activeDocument()
    const { kind, id } = this.store.active
    const wrap = el('div', { class: 'raw-wrap' })

    if (!doc || !id) {
      wrap.append(el('p', { class: 'muted' }, 'Select a crate or animation first.'))
      return wrap
    }

    const key = `${kind}:${id}`
    const yamlText = this.drafts.has(key) ? this.drafts.get(key) : `${dumpYaml(doc)}\n`
    const hasDraft = this.drafts.has(key)
    const textarea = el('textarea', {
      class: `raw-yaml${this.parseError ? ' bad' : ''}`,
      spellcheck: 'false',
      disabled: readOnly,
      onInput: () => {
        if (readOnly) return
        this.drafts.set(key, textarea.value)
        this.parseError = null
        textarea.classList.remove('bad')
        status.className = 'muted'
        status.textContent = `${kind}s/${id}.yml (unapplied edits)`
      },
    })
    textarea.value = yamlText

    const status = el('span', { class: this.parseError ? 'bad' : 'muted' }, this.parseError || `${kind}s/${id}.yml${hasDraft ? ' (unapplied edits)' : ''}`)

    const toolbar = el('div', { class: 'raw-toolbar' },
      el('strong', {}, `${kind === 'crate' ? 'Crate' : 'Animation'}: ${id}`),
      el('div', { style: 'flex:1' }),
      status,
      el('button', {
        class: 'small',
        onClick: async () => {
          await navigator.clipboard?.writeText(textarea.value)
          status.textContent = 'Copied YAML to clipboard!'
        },
      }, 'Copy YAML'),
      el('button', {
        class: 'small',
        onClick: () => {
          const blob = new Blob([textarea.value], { type: 'text/yaml;charset=utf-8' })
          const url = URL.createObjectURL(blob)
          const a = document.createElement('a')
          a.href = url
          a.download = `${id}.yml`
          a.click()
          setTimeout(() => URL.revokeObjectURL(url), 1000)
        },
      }, 'Download .yml'),
    )

    if (!readOnly) {
      if (hasDraft) {
        toolbar.append(el('button', {
          class: 'small',
          onClick: () => {
            this.drafts.delete(key)
            this.parseError = null
            this.store.emit()
          },
        }, 'Revert'))
      }
      toolbar.append(el('button', {
        class: 'small primary',
        onClick: () => {
          this.drafts.set(key, textarea.value)
          this.flush()
        },
      }, 'Apply YAML'))
    }

    wrap.append(toolbar, textarea)
    return wrap
  }
}
