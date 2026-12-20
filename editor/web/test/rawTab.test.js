import test from 'node:test'
import assert from 'node:assert/strict'
import { RawTab } from '../src/rawTab.js'
import { EditorStore } from '../src/store.js'

test('RawTab tracks per-document drafts and parse errors independently and rejects bad YAML', () => {
  const store = new EditorStore()
  store.setCrate('a', { enabled: true }, { markDirty: false, recordUndo: false })
  store.setCrate('b', { enabled: false }, { markDirty: false, recordUndo: false })
  store.select('crate', 'a')

  const raw = new RawTab({ store, getInfo: () => ({ readOnly: false }) })
  assert.equal(raw.hasPendingDrafts(), false)

  raw.drafts.set('crate:a', 'enabled: false\n  stray: 1\n')
  raw.drafts.set('crate:b', 'enabled: true\n')
  assert.equal(raw.pendingCount(), 2)

  // Flushing `a` fails with a line-numbered parse error and does not mutate the store or leak onto `b`.
  assert.equal(raw.flush(), false)
  assert.match(raw.parseError, /line 2/i)
  assert.equal(store.crates.a.enabled, true)

  store.select('crate', 'b')
  assert.equal(raw.parseError, null)

  assert.equal(raw.flush(), true)
  assert.equal(store.crates.b.enabled, true)
  assert.equal(raw.pendingCount(), 1)

  raw.clearDrafts()
  assert.equal(raw.hasPendingDrafts(), false)
  assert.equal(raw.parseErrors.size, 0)
})

test('RawTab.flushAll applies every valid draft and stops on first error', () => {
  const store = new EditorStore()
  store.setCrate('a', { enabled: true }, { markDirty: false, recordUndo: false })
  store.setCrate('b', { enabled: false }, { markDirty: false, recordUndo: false })
  store.select('crate', 'a')
  const raw = new RawTab({ store, getInfo: () => ({ readOnly: false }) })
  raw.drafts.set('crate:a', 'enabled: false\n')
  raw.drafts.set('crate:b', 'enabled: true\n')

  const res = raw.flushAll()
  assert.equal(res.ok, true)
  assert.equal(store.crates.a.enabled, false)
  assert.equal(store.crates.b.enabled, true)
  assert.equal(raw.hasPendingDrafts(), false)
})

test('RawTab keeps Revert mounted (disabled when clean) and enables it on live input', () => {
  class El {
    constructor(tag) {
      this.tagName = tag.toUpperCase()
      this.children = []
      this.attrs = new Map()
      this.listeners = new Map()
      this.style = {}
      this.value = ''
      this.textContent = ''
      this.innerHTML = ''
      this.disabled = false
      this.readOnly = false
      this.spellcheck = false
      this.scrollTop = 0
      this.scrollLeft = 0
      this.className = ''
      this._classes = new Set()
      this.classList = {
        add: (...cs) => cs.forEach((c) => this._classes.add(c)),
        remove: (...cs) => cs.forEach((c) => this._classes.delete(c)),
        toggle: (c, f) => (f ? this._classes.add(c) : this._classes.delete(c)),
        contains: (c) => this._classes.has(c),
      }
    }
    setAttribute(k, v) { this.attrs.set(k, String(v)) }
    getAttribute(k) { return this.attrs.get(k) ?? null }
    append(...nodes) { this.children.push(...nodes) }
    addEventListener(t, h) { (this.listeners.get(t) ?? this.listeners.set(t, []).get(t)).push(h) }
    removeEventListener(t, h) { const l = this.listeners.get(t); if (l) this.listeners.set(t, l.filter((x) => x !== h)) }
    fire(t) { for (const h of [...(this.listeners.get(t) ?? [])]) h({ target: this }) }
    find(pred) {
      for (const c of this.children) {
        if (!(c instanceof El)) continue
        if (pred(c)) return c
        const hit = c.find(pred)
        if (hit) return hit
      }
      return null
    }
  }
  const prevDoc = globalThis.document
  const prevNode = globalThis.Node
  const prevWin = globalThis.window
  globalThis.document = { createElement: (t) => new El(t), createTextNode: (s) => String(s) }
  globalThis.Node = El
  globalThis.window = { requestAnimationFrame: (cb) => { cb(); return 1 }, cancelAnimationFrame() {} }
  try {
    const store = new EditorStore()
    store.setCrate('a', { enabled: true }, { markDirty: false, recordUndo: false })
    store.select('crate', 'a')
    const raw = new RawTab({ store, getInfo: () => ({ readOnly: false }) })
    const view = raw.render()
    const revertBtn = view.find((el) => el.tagName === 'BUTTON' && el.children.includes('Revert'))
    const textarea = view.find((el) => el.tagName === 'TEXTAREA')
    assert.ok(revertBtn, 'Revert button should be mounted on initial clean render')
    assert.equal(revertBtn.disabled, true)

    textarea.value = 'enabled: false\n'
    textarea.fire('input')
    assert.equal(revertBtn.disabled, false)

    raw.clearDrafts('crate:a')
    assert.equal(revertBtn.disabled, true)
  } finally {
    globalThis.document = prevDoc
    globalThis.Node = prevNode
    globalThis.window = prevWin
  }
})

test('RawTab.flushKey rolls back the store and preserves the draft when a downstream subscriber throws', () => {
  const store = new EditorStore()
  store.setCrate('a', { enabled: true }, { markDirty: false, recordUndo: false })
  store.select('crate', 'a')
  const raw = new RawTab({ store, getInfo: () => ({ readOnly: false }) })
  store.subscribe((_s, meta) => {
    if (meta.source === 'raw') throw new TypeError('boom during render')
  })
  raw.drafts.set('crate:a', 'enabled: false\n')
  assert.equal(raw.flush(), false)
  assert.equal(store.crates.a.enabled, true)
  assert.equal(store.dirty.size, 0)
  assert.equal(store.undoStack.length, 0)
  assert.equal(raw.hasPendingDrafts(), true)
  assert.match(raw.parseError, /boom during render/)
})

test('EditorStore.mutateActive ignores no-op mutations and clearDirty drops deleted keys', () => {
  const store = new EditorStore()
  store.setCrate('a', { enabled: true }, { markDirty: false, recordUndo: false })
  store.select('crate', 'a')
  store.mutateActive(() => {})
  assert.equal(store.dirty.size, 0)
  assert.equal(store.undoStack.length, 0)

  store.deleteCrate('a')
  assert.equal(store.clearDirty('crate', 'a', '{"enabled":true}'), false)
  assert.equal(store.dirty.size, 0)
})

test('RawTab.flushKey rollback preserves all 80 undo entries when undoStack is at capacity', () => {
  const store = new EditorStore()
  store.setCrate('a', { enabled: true, permission: 'v0' }, { markDirty: false, recordUndo: false })
  store.select('crate', 'a')
  for (let i = 1; i <= 80; i++) {
    store.setCrate('a', { enabled: true, permission: `v${i}` })
  }
  assert.equal(store.undoStack.length, 80)
  const oldestBefore = store.undoStack[0].before.permission
  const raw = new RawTab({ store, getInfo: () => ({ readOnly: false }) })
  let shouldThrow = true
  store.subscribe((_s, meta) => {
    if (shouldThrow && meta.source === 'raw') throw new Error('render boom')
  })
  raw.drafts.set('crate:a', 'enabled: false\npermission: bad\n')
  assert.equal(raw.flush(), false)
  assert.equal(store.undoStack.length, 80)
  assert.equal(store.undoStack[0].before.permission, oldestBefore)
  assert.equal(store.undoStack[79].after.permission, 'v80')
  assert.equal(store.crates.a.permission, 'v80')
  shouldThrow = false
})

test('RawTab.flushKey skips undo step and docGeneration bump when parsed YAML is identical', () => {
  const store = new EditorStore()
  store.setCrate('a', { enabled: true, permission: 'v1' }, { markDirty: false, recordUndo: false })
  store.select('crate', 'a')
  const genBefore = store.docGeneration
  const raw = new RawTab({ store, getInfo: () => ({ readOnly: false }) })
  raw.drafts.set('crate:a', '# comment only\nenabled: true\npermission: v1\n')
  assert.equal(raw.flush(), true)
  assert.equal(raw.hasPendingDrafts(), false)
  assert.equal(store.undoStack.length, 0)
  assert.equal(store.docGeneration, genBefore)
  assert.equal(store.dirty.size, 0)
})
