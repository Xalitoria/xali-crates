import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { CratesTab } from '../src/cratesTab.js'
import { AnimationsTab } from '../src/animationsTab.js'
import { EditorStore } from '../src/store.js'
import { bumpPackGen, configureRenderer, loadResourcePack, renderEnv } from '../src/renderer.js'
import { Pack } from '../src/shared/pack.js'
import { boot } from '../src/app.js'
import { renderObjectForm } from '../src/form.js'
import { clearLiveRegistries, resolveSuggestions, setLiveRegistries } from '../src/suggestions.js'
import { rewardProbabilities, validateAnimation, validateCrate } from '../src/check.js'
import { loadServerPack } from '../src/connection.js'
import { draftKeyFor, readDraft, sourceFingerprint, writeDraft } from '../src/drafts.js'
import { PackTab } from '../src/packTab.js'
import { RawTab } from '../src/rawTab.js'
import { RelaySource } from '../src/relay.js'
import { DirectSource, LocalSource } from '../src/source.js'

const SCHEMA_JSON = JSON.parse(readFileSync(new URL('../schema.json', import.meta.url), 'utf8'))

function withCratesEnv({ hash = '', initialDraft = null, fetchHandler = null } = {}, fn) {
  const storage = new Map()
  if (initialDraft) storage.set('xc-editor-draft', JSON.stringify(initialDraft))
  const session = new Map()
  const winListeners = new Map()
  const docListeners = new Map()

  class El {
    constructor(tag) {
      this.tagName = tag.toUpperCase()
      this.children = []
      this.attrs = new Map()
      this.listeners = new Map()
      this.style = {}
      this.dataset = {}
      this.value = ''
      this.id = ''
      this.type = ''
      this.hidden = false
      this.disabled = false
      this.readOnly = false
      this.checked = false
      this.selected = false
      this.open = false
      this.inert = false
      this.tabIndex = 0
      this.scrollTop = 0
      this.scrollLeft = 0
      this.placeholder = ''
      this.title = ''
      this.textContent = ''
      this.innerHTML = ''
      this.parentNode = null
      this._classes = new Set()
      this.classList = {
        add: (...cs) => cs.forEach((c) => this._classes.add(c)),
        remove: (...cs) => cs.forEach((c) => this._classes.delete(c)),
        toggle: (c, f) => (f === undefined ? (this._classes.has(c) ? (this._classes.delete(c), false) : (this._classes.add(c), true)) : (f ? this._classes.add(c) : this._classes.delete(c), Boolean(f))),
        contains: (c) => this._classes.has(c),
      }
    }
    get childNodes() { return this.children }
    get firstElementChild() { return this.children.find((c) => c instanceof El) ?? null }
    get isConnected() { let p = this; while (p) { if (p === body || p === documentElement) return true; p = p.parentNode } return false }
    set className(v) { this._classes = new Set(String(v ?? '').split(/\s+/).filter(Boolean)) }
    get className() { return [...this._classes].join(' ') }
    setAttribute(k, v) { this.attrs.set(k, String(v)); if (k === 'id') this.id = String(v); if (k === 'class') this.className = v }
    getAttribute(k) { return this.attrs.get(k) ?? null }
    removeAttribute(k) { this.attrs.delete(k) }
    append(...nodes) { for (const n of nodes) { if (n instanceof El) n.parentNode = this; this.children.push(n) } }
    appendChild(n) { this.append(n); return n }
    replaceChildren(...nodes) { this.children = []; this.append(...nodes) }
    remove() { if (this.parentNode) this.parentNode.children = this.parentNode.children.filter((c) => c !== this); this.parentNode = null }
    addEventListener(t, h) { (this.listeners.get(t) ?? this.listeners.set(t, []).get(t)).push(h) }
    removeEventListener(t, h) { const l = this.listeners.get(t); if (l) this.listeners.set(t, l.filter((x) => x !== h)) }
    dispatchEvent(evt) {
      const e = evt && typeof evt === 'object' ? evt : { type: String(evt) }
      if (!e.target) Object.defineProperty(e, 'target', { value: this, configurable: true })
      for (const h of [...(this.listeners.get(e.type) ?? [])]) h(e)
      return !e.defaultPrevented
    }
    contains(n) { return n === this || this.children.some((c) => c instanceof El && c.contains(n)) }
    focus() {
      if (doc.activeElement === this) return
      doc.activeElement = this
      this.dispatchEvent({ type: 'focus', target: this, preventDefault() {}, stopPropagation() {} })
    }
    click() { this.dispatchEvent({ type: 'click', target: this, preventDefault() {}, stopPropagation() {} }) }
    getContext() { return null }
    matches(sel) {
      if (sel === '[data-scroll-key]') return this.attrs.has('data-scroll-key')
      if (sel.startsWith('[data-scroll-key="') && sel.endsWith('"]')) return this.attrs.get('data-scroll-key') === sel.slice(18, -2)
      if (sel === '[data-field-key]') return this.attrs.has('data-field-key')
      if (sel.startsWith('[data-field-key="') && sel.endsWith('"]')) return this.attrs.get('data-field-key') === sel.slice(17, -2)
      if (sel === '[data-dirty-track="true"]') return this.attrs.get('data-dirty-track') === 'true'
      return false
    }
    querySelectorAll(sel) {
      const out = []
      const walk = (n) => {
        for (const c of n.children) {
          if (!(c instanceof El)) continue
          if (c.matches(sel) || c.tagName.toLowerCase() === sel) out.push(c)
          walk(c)
        }
      }
      walk(this)
      return out
    }
    querySelector(sel) { return this.querySelectorAll(sel)[0] ?? null }
    find(pred) {
      for (const c of this.children) {
        if (!(c instanceof El)) continue
        if (pred(c)) return c
        const hit = c.find(pred)
        if (hit) return hit
      }
      return null
    }
    findAll(pred, out = []) {
      for (const c of this.children) {
        if (!(c instanceof El)) continue
        if (pred(c)) out.push(c)
        c.findAll(pred, out)
      }
      return out
    }
    allText() {
      let s = this.textContent || ''
      for (const c of this.children) s += c instanceof El ? c.allText() : String(c ?? '')
      return s
    }
  }

  const documentElement = new El('html')
  const body = new El('body')
  const app = new El('div')
  app.id = 'app'
  body.append(app)
  documentElement.append(body)

  const doc = {
    documentElement,
    body,
    cookie: 'xali_editor_prefs=consent%3Daccepted%26theme%3Dsystem%26contrast%3Dstandard%26font%3Dmono%26locale%3Dauto',
    activeElement: null,
    createElement: (t) => new El(t),
    createDocumentFragment: () => new El('fragment'),
    createTextNode: (s) => String(s),
    getElementById: (id) => (id === 'app' ? app : null),
    addEventListener: (t, h) => (docListeners.get(t) ?? docListeners.set(t, []).get(t)).push(h),
    removeEventListener: (t, h) => { const l = docListeners.get(t); if (l) docListeners.set(t, l.filter((x) => x !== h)) },
    dispatch(t, evt = {}) {
      const e = { type: t, defaultPrevented: false, preventDefault() { this.defaultPrevented = true }, stopPropagation() {}, ...evt }
      for (const h of [...(docListeners.get(t) ?? [])]) h(e)
      return e
    },
  }
  const win = {
    location: { hash, protocol: 'https:', hostname: 'crate.xali.to', pathname: '/', search: '', href: `https://crate.xali.to/${hash}` },
    innerWidth: 1280,
    innerHeight: 800,
    devicePixelRatio: 1,
    matchMedia: () => ({ matches: false, addEventListener() {}, removeEventListener() {} }),
    requestAnimationFrame: (cb) => { cb(); return 1 },
    cancelAnimationFrame() {},
    addEventListener: (t, h) => (winListeners.get(t) ?? winListeners.set(t, []).get(t)).push(h),
    removeEventListener: (t, h) => { const l = winListeners.get(t); if (l) winListeners.set(t, l.filter((x) => x !== h)) },
    dispatch(t, evt = {}) {
      const e = { type: t, defaultPrevented: false, preventDefault() { this.defaultPrevented = true }, stopPropagation() {}, ...evt }
      for (const h of [...(winListeners.get(t) ?? [])]) h(e)
      return e
    },
  }

  const saved = new Map()
  const swap = (key, value) => {
    saved.set(key, Object.getOwnPropertyDescriptor(globalThis, key))
    Object.defineProperty(globalThis, key, { configurable: true, writable: true, value })
  }
  swap('document', doc)
  swap('window', win)
  swap('location', win.location)
  swap('Node', El)
  swap('localStorage', {
    get length() { return storage.size },
    key: (i) => [...storage.keys()][i] ?? null,
    getItem: (k) => storage.get(k) ?? null,
    setItem: (k, v) => storage.set(k, String(v)),
    removeItem: (k) => storage.delete(k),
  })
  swap('sessionStorage', {
    getItem: (k) => session.get(k) ?? null,
    setItem: (k, v) => session.set(k, String(v)),
    removeItem: (k) => session.delete(k),
  })
  swap('history', { replaceState() {} })
  swap('Image', class { constructor() { this.style = {}; this.className = '' } set src(_) { queueMicrotask(() => this.onerror?.()) } })
  const jsonRes = (body, status = 200) => ({
    ok: status >= 200 && status < 300,
    status,
    json: async () => body,
    text: async () => JSON.stringify(body),
  })
  swap('fetch', async (url, opts) => {
    const u = String(url)
    if (u.includes('schema.json')) return jsonRes(structuredClone(SCHEMA_JSON))
    if (fetchHandler && u.startsWith('https://srv')) return fetchHandler(u, opts, jsonRes)
    return { ok: false, status: 404, json: async () => ({}), text: async () => '', blob: async () => new Blob(), arrayBuffer: async () => new ArrayBuffer(0) }
  })

  const timers = new Set()
  const origSetTimeout = globalThis.setTimeout
  const origClearTimeout = globalThis.clearTimeout
  swap('setTimeout', (cb, ms, ...args) => {
    const id = origSetTimeout(() => { timers.delete(id); cb(...args) }, ms)
    timers.add(id)
    return id
  })
  swap('clearTimeout', (id) => { timers.delete(id); origClearTimeout(id) })

  const prevOnPackMetaChange = renderEnv.onPackMetaChange
  const prevOnPackMetaError = renderEnv.onPackMetaError
  const restore = () => {
    renderEnv.onPackMetaChange = prevOnPackMetaChange
    renderEnv.onPackMetaError = prevOnPackMetaError
    for (const id of timers) origClearTimeout(id)
    timers.clear()
    doc.dispatch('keydown', { key: 'Escape' })
    for (const [k, desc] of saved) {
      if (desc) Object.defineProperty(globalThis, k, desc)
      else delete globalThis[k]
    }
  }
  try {
    const out = fn({ doc, win, app, storage })
    if (out && typeof out.then === 'function') {
      return out.then(
        async (v) => { await new Promise((r) => setTimeout(r, 20)); restore(); return v },
        async (e) => { await new Promise((r) => setTimeout(r, 20)); restore(); throw e },
      )
    }
    restore()
    return out
  } catch (err) {
    restore()
    throw err
  }
}

test('Crates boot preserves untouched recovery draft on beforeunload, commits focused input on Ctrl+S, and updates active doc on tab switch', async () => {
  let savedCrateBody = null
  const draft = { source: 'local', crates: { old: { enabled: true } }, animations: {}, dirty: ['crate:old'], at: 1 }
  await withCratesEnv({
    hash: '#api=https://srv.example.com&token=abc',
    initialDraft: draft,
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.endsWith('/info')) {
        return jsonRes({
          plugin: 'XaliCrates',
          owner: 'tester',
          readOnly: false,
          shared: false,
          ipVerified: true,
          crates: ['broken', 'clean'],
          animations: ['csgo'],
          initialCrate: 'broken',
        })
      }
      if (url.endsWith('/crates/broken')) {
        return jsonRes({
          crate: {
            enabled: true,
            obtain: 'STATIC',
            'display-name': 'Broken',
            opening: { animation: 'csgo', 'reward-count': 999 },
            rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } },
          },
        })
      }
      if (url.endsWith('/crates/clean') && (!opts?.method || opts.method === 'GET')) {
        return jsonRes({
          crate: {
            enabled: true,
            obtain: 'STATIC',
            permission: 'original',
            'display-name': 'Clean',
            opening: { animation: 'csgo', 'reward-count': 1 },
            rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } },
          },
        })
      }
      if (url.endsWith('/crates/clean') && opts?.method === 'PUT') {
        savedCrateBody = JSON.parse(opts.body)
        return jsonRes({ ok: true })
      }
      if (url.endsWith('/animations/csgo')) {
        return jsonRes({ animation: { type: 'CSGO' } })
      }
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, win, storage }) => {
    await boot()

    // Untouched recovery draft survives beforeunload on a clean session.
    win.dispatch('beforeunload')
    assert.ok(storage.has('xc-editor-draft'), 'beforeunload must not erase an untouched recovery draft')

    // Initially viewing invalid crate (`reward-count: 999`).
    const problemsBtn = () => app.find((el) => el.tagName === 'BUTTON' && el.getAttribute('aria-controls') === 'problems-drawer')
    assert.match(problemsBtn().allText(), /Error/)

    // Switching to Animations immediately reflects the valid animation, not the previous crate's errors.
    const animTab = app.find((el) => el.tagName === 'BUTTON' && el.getAttribute('role') === 'tab' && el.allText().startsWith('Animations'))
    animTab.click()
    await Promise.resolve()
    assert.match(problemsBtn().allText(), /Valid/)

    // Switch back to Crates, select `clean`, edit permission without blurring, press Ctrl+S.
    const cratesTab = app.find((el) => el.tagName === 'BUTTON' && el.getAttribute('role') === 'tab' && el.allText().startsWith('Crates'))
    cratesTab.click()
    await Promise.resolve()
    const cleanRow = app.find((el) => el.tagName === 'BUTTON' && el.allText().includes('clean'))
    assert.ok(cleanRow)
    cleanRow.click()
    await Promise.resolve()

    const permInput = app.find((el) => el.tagName === 'INPUT' && el.value === 'original')
    assert.ok(permInput, 'expected permission input to be rendered')
    permInput.focus()
    permInput.value = 'changed'
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await new Promise((r) => setTimeout(r, 10))
    assert.equal(savedCrateBody?.crate?.permission, 'changed', 'Ctrl+S must commit and save focused input edit')
    const permAfter = app.find((el) => el.tagName === 'INPUT' && el.value === 'changed')
    assert.ok(permAfter, 'focused input edit must remain after Ctrl+S redraw')
  })
})

test('CratesTab.deleteCrate keeps local document when remote delete fails', async () => {
  await withCratesEnv({}, async ({ doc }) => {
    const store = new EditorStore()
    store.setCrate('vip', { enabled: true }, { markDirty: false, recordUndo: false })
    const toasts = []
    const tab = new CratesTab({
      schema: SCHEMA_JSON,
      store,
      getInfo: () => ({ readOnly: false }),
      onDeleteRemote: async () => false,
      onToast: (m) => toasts.push(m),
    })
    const p = tab.deleteCrate('vip')
    const confirmBtn = doc.body.find((el) => el.tagName === 'BUTTON' && el.className.includes('danger-solid'))
    confirmBtn.click()
    await p
    assert.ok(Object.hasOwn(store.crates, 'vip'), 'failed remote delete must not remove local crate')
    assert.equal(toasts.length, 0)
  })
})

test('loadResourcePack discards a stale pack when superseded before Pack.load resolves', async () => {
  const origLoad = Pack.load
  let resolveFirst
  let disposedFirst = false
  let calls = 0
  Pack.load = () => {
    calls++
    if (calls === 1) {
      return new Promise((r) => {
        resolveFirst = () => r({
          id: 'first',
          glyphFontIndex: async () => new Map(),
          summary: async () => ({ files: 1 }),
          dispose() { disposedFirst = true },
        })
      })
    }
    return Promise.resolve({
      id: 'second',
      glyphFontIndex: async () => new Map(),
      summary: async () => ({ files: 2 }),
      dispose() {},
    })
  }
  try {
    configureRenderer({ pack: null })
    const p1 = loadResourcePack('a', 'first')
    const p2 = loadResourcePack('b', 'second')
    await p2
    assert.equal(renderEnv.pack?.id, 'second')
    resolveFirst()
    assert.equal(await p1, null)
    assert.equal(disposedFirst, true)
    assert.equal(renderEnv.pack?.id, 'second')
  } finally {
    Pack.load = origLoad
    configureRenderer({ pack: null })
  }
})

test('Crates malformed docs do not crash CratesTab or AnimationsTab rendering', async () => {
  await withCratesEnv({}, async () => {
    configureRenderer({ pack: null })
    const store = new EditorStore()
    store.setCrate('bad', {
      enabled: true,
      'crate-item': { 'potion-effects': [null] },
      rewards: { bad: null },
    }, { markDirty: false, recordUndo: false })
    store.setAnimation('bad_stages_obj', { type: 'STAGES', stages: {} }, { markDirty: false, recordUndo: false })
    store.setAnimation('bad_grid', { type: 'STAGES', stages: [{ grid: 42, 'reward-slots': {} }] }, { markDirty: false, recordUndo: false })

    const ct = new CratesTab({ schema: SCHEMA_JSON, store, getInfo: () => ({ readOnly: false }) })
    store.select('crate', 'bad')
    ct.subtab = 'rewards'
    assert.ok(ct.render())

    const at = new AnimationsTab({ schema: SCHEMA_JSON, store, getInfo: () => ({ readOnly: false }) })
    store.select('animation', 'bad_stages_obj')
    assert.ok(at.render())
    store.select('animation', 'bad_grid')
    assert.ok(at.render())
    at.stopPlayback()
  })
})

test('Crates Ctrl+S does not materialize omitted nullable permission and serializes concurrent saves while preserving in-flight typed edits', async () => {
  const puts = []
  let resolveFirstPut
  let firstPutStarted
  const firstStartedP = new Promise((r) => { firstPutStarted = r })
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=t1',
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.endsWith('/info')) {
        return jsonRes({ plugin: 'XaliCrates', owner: 'a', crates: ['c'], animations: [], initialCrate: 'c' })
      }
      if (url.endsWith('/crates/c') && (!opts?.method || opts.method === 'GET')) {
        return jsonRes({ crate: { enabled: true, obtain: 'STATIC', 'display-name': 'C', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
      }
      if (opts?.method === 'PUT') {
        const parsed = JSON.parse(opts.body)
        puts.push({ url, permission: parsed.crate.permission, hasPerm: Object.hasOwn(parsed.crate, 'permission') })
        if (puts.length === 1) {
          firstPutStarted()
          return new Promise((r) => { resolveFirstPut = () => r(jsonRes({ ok: true })) })
        }
        return jsonRes({ ok: true })
      }
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, win }) => {
    await boot()
    const perm = () => app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
    perm().focus()
    // Untouched omitted permission must NOT be materialized as `null` on Ctrl+S.
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await firstStartedP
    assert.equal(puts.length, 1)
    assert.equal(puts[0].hasPerm, false)

    // While first PUT is in flight, type `second` without blurring and trigger another Ctrl+S.
    perm().value = 'second'
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await new Promise((r) => setTimeout(r, 10))
    // Serialized: second PUT has not been dispatched yet!
    assert.equal(puts.length, 1)

    resolveFirstPut()
    await new Promise((r) => setTimeout(r, 20))
    assert.equal(puts.length, 2)
    assert.equal(puts[1].permission, 'second')
  })
})

test('Crates connectTo does not expose server B before its docs finish loading and draft cleanup respects writer/rev', async () => {
  const putsToB = []
  let releaseBeta
  let betaRequested
  const betaRequestedP = new Promise((r) => { betaRequested = r })
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.startsWith('https://srv-a')) {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['alpha'], animations: [], initialCrate: 'alpha' })
        if (url.endsWith('/crates/alpha') && (!opts?.method || opts.method === 'GET')) {
          return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'from.A', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
        }
        if (opts?.method === 'PUT') return jsonRes({ ok: true })
        return jsonRes({ registries: {}, glyphs: [], items: {} })
      }
      if (url.startsWith('https://srv-b')) {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'B', owner: 'b', crates: ['beta'], animations: [], initialCrate: 'beta' })
        if (url.endsWith('/crates/beta') && (!opts?.method || opts.method === 'GET')) {
          betaRequested()
          return new Promise((r) => { releaseBeta = () => r(jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'from.B', rewards: { r: { weight: 10, 'display-item': { material: 'emerald' } } } } })) })
        }
        if (opts?.method === 'PUT') { putsToB.push(url); return jsonRes({ ok: true }) }
        return jsonRes({ registries: {}, glyphs: [], items: {} })
      }
      return jsonRes({}, 404)
    },
  }, async ({ app, doc, win, storage }) => {
    await boot()
    const loadBtn = app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Load Link')
    loadBtn.click()
    const linkInput = doc.body.find((el) => el.tagName === 'INPUT' && el.placeholder.includes('crate.xali.to'))
    linkInput.value = '#api=https://srv-b.example.com&token=tb'
    const connectBtn = doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Connect')
    connectBtn.click()
    await betaRequestedP
    // Press Ctrl+S while server B's beta crate is still loading and alpha is visible.
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await new Promise((r) => setTimeout(r, 10))
    assert.deepEqual(putsToB, [], 'Ctrl+S during server B load must never PUT server A crate to server B')
    releaseBeta()
    await new Promise((r) => setTimeout(r, 20))
    assert.ok(app.find((el) => el.allText().includes('beta')), 'server B beta crate should now be loaded')

    // Cross-tab draft ownership: tab A writes draft, tab B replaces it, tab A saves clean -> tab B's draft survives.
    const perm = app.find((el) => el.tagName === 'INPUT' && el.value === 'from.B')
    assert.ok(perm)
    perm.focus()
    perm.value = 'from.B.edited'
    perm.dispatchEvent(new Event('change', { bubbles: true }))
    win.dispatch('beforeunload')
    const ownKeys = [...storage.keys()].filter((k) => k.startsWith('xc-editor-draft:'))
    assert.equal(ownKeys.length, 1)
    storage.set('xc-editor-draft', JSON.stringify({ source: 'local', writer: 'tab-other', rev: 9, crates: {}, animations: {}, dirty: ['crate:x'], at: 2 }))
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await new Promise((r) => setTimeout(r, 20))
    assert.equal(storage.has(ownKeys[0]), false, 'tab A clears its own slot after saving clean')
    assert.equal(JSON.parse(storage.get('xc-editor-draft')).writer, 'tab-other', 'tab A must not delete another tab draft')
  })
})

test('Crates stale delete confirmation cannot target replacement server, and DELETE cancels older queued PUT', async () => {
  const deletedOnB = []
  let releaseBeta
  let betaStarted
  const betaStartedP = new Promise((r) => { betaStarted = r })
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.startsWith('https://srv-a')) {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['same'], animations: [], initialCrate: 'same' })
        if (url.endsWith('/crates/same') && (!opts?.method || opts.method === 'GET')) {
          return jsonRes({ crate: { enabled: true, obtain: 'STATIC', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
        }
        return jsonRes({ ok: true, registries: {}, glyphs: [], items: {} })
      }
      if (url.startsWith('https://srv-b')) {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'B', owner: 'b', crates: ['same'], animations: [], initialCrate: 'same' })
        if (url.endsWith('/crates/same') && (!opts?.method || opts.method === 'GET')) {
          betaStarted()
          return new Promise((r) => { releaseBeta = () => r(jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'b.only', rewards: { r: { weight: 10, 'display-item': { material: 'emerald' } } } } })) })
        }
        if (opts?.method === 'DELETE') { deletedOnB.push(url); return jsonRes({ ok: true }) }
        return jsonRes({ ok: true, registries: {}, glyphs: [], items: {} })
      }
      return jsonRes({}, 404)
    },
  }, async ({ app, doc }) => {
    await boot()
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Load Link').click()
    doc.body.find((el) => el.tagName === 'INPUT' && el.placeholder.includes('crate.xali.to')).value = '#api=https://srv-b.example.com&token=tb'
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Connect').click()
    await betaStartedP
    // Open Delete confirmation while server A is still active.
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Delete').click()
    const confirmDelete = doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Delete Crate')
    assert.ok(confirmDelete)
    // Finish connecting to server B, then confirm the old modal.
    releaseBeta()
    await new Promise((r) => setTimeout(r, 20))
    confirmDelete.click()
    await new Promise((r) => setTimeout(r, 20))
    assert.deepEqual(deletedOnB, [], 'stale delete confirmation must never DELETE server B document')
    assert.ok(app.find((el) => el.tagName === 'INPUT' && el.value === 'b.only'), 'server B document must remain loaded')
  })

  // PUT1 (in flight) -> PUT2 (queued) -> Delete confirmed => PUT1 then DELETE (never PUT1 -> DELETE -> PUT2).
  const ops = []
  let releasePut1
  let put1Started
  const put1StartedP = new Promise((r) => { put1Started = r })
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['same'], animations: [], initialCrate: 'same' })
      if (url.endsWith('/crates/same') && (!opts?.method || opts.method === 'GET')) {
        return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'v1', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
      }
      if (url.endsWith('/crates/same') && opts?.method === 'PUT') {
        const body = JSON.parse(opts.body)
        ops.push(`PUT:${body.crate.permission}`)
        if (ops.length === 1) {
          put1Started()
          return new Promise((r) => { releasePut1 = () => r(jsonRes({ ok: true })) })
        }
        return jsonRes({ ok: true })
      }
      if (url.endsWith('/crates/same') && opts?.method === 'DELETE') {
        ops.push('DELETE')
        return jsonRes({ ok: true })
      }
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, doc, win }) => {
    await boot()
    const perm = () => app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
    perm().focus()
    perm().value = 'v2'
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await put1StartedP
    perm().value = 'v3'
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await new Promise((r) => setTimeout(r, 5))
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Delete').click()
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Delete Crate').click()
    releasePut1()
    await new Promise((r) => setTimeout(r, 30))
    assert.deepEqual(ops, ['PUT:v2', 'DELETE'])
  })
})

test('Crates preserves primitive list edits across glyph redraws, handles malformed docs, and protects recovery drafts', async () => {
  let releaseGlyphs
  let glyphsStarted
  const glyphsStartedP = new Promise((r) => { glyphsStarted = r })
  const puts = []
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    initialDraft: { source: 'other', writer: 'tab-old', rev: 1, crates: { old: {} }, animations: {}, dirty: ['crate:old'], at: 1 },
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['c1'], animations: [], initialCrate: 'c1' })
      if (url.endsWith('/crates/c1') && (!opts?.method || opts.method === 'GET')) {
        return jsonRes({ crate: { enabled: true, obtain: 'STATIC', opening: { 'bonus-chances': [17] }, rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
      }
      if (url.endsWith('/glyphs')) {
        glyphsStarted()
        return new Promise((r) => { releaseGlyphs = () => r(jsonRes({ glyphs: [] })) })
      }
      if (opts?.method === 'PUT') { puts.push(JSON.parse(opts.body).crate); return jsonRes({ ok: true }) }
      return jsonRes({ registries: {}, items: {} })
    },
  }, async ({ app, win, storage }) => {
    await boot()
    await glyphsStartedP
    const listInput = () => app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'OpeningConfig.bonus-chances[0]')
    assert.ok(listInput(), 'primitive list input must carry a stable data-field-key')
    listInput().focus()
    listInput().value = '24'
    releaseGlyphs()
    await new Promise((r) => setTimeout(r, 15))
    assert.equal(listInput().value, '24', 'focused primitive list input must survive background glyph redraw')
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await new Promise((r) => setTimeout(r, 15))
    assert.deepEqual(puts[0].opening['bonus-chances'], [24])

    // Replace stored draft with another tab's newer revision before clicking Discard.
    storage.set('xc-editor-draft', JSON.stringify({ source: 'other', writer: 'tab-newer', rev: 5, crates: {}, animations: {}, dirty: ['crate:n'], at: 2 }))
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Discard').click()
    assert.equal(JSON.parse(storage.get('xc-editor-draft')).writer, 'tab-newer', 'Discard must not erase another tab draft')

    // Malformed documents never crash CratesTab, AnimationsTab, Add Stage, or resolveSuggestions.
    const hostile = { toString: 1 }
    const store = new EditorStore()
    store.setCrate('bad', {
      enabled: true,
      obtain: hostile,
      'display-name': hostile,
      'crate-item': { lore: 42, material: hostile },
      hologram: { lines: 42 },
      rewards: { r: { weight: hostile, rarity: hostile, 'display-item': { lore: 42, name: hostile } } },
      tiers: 'nope',
    }, { markDirty: false, recordUndo: false })
    store.select('crate', 'bad')
    const cTab = new CratesTab({ schema: SCHEMA_JSON, store, getInfo: () => ({}), onToast: () => {} })
    for (const sub of ['overview', 'items', 'rewards', 'effects', 'extras']) {
      cTab.subtab = sub
      assert.doesNotThrow(() => cTab.render())
    }
    const ctx = { store, info: {}, schema: SCHEMA_JSON, activeCrateId: 'bad', activeRewardId: 'r', activeAnimationId: 'badanim' }
    assert.doesNotThrow(() => resolveSuggestions({ typeName: 'RewardConfig', fieldKey: 'rarity', ctx })())
    assert.doesNotThrow(() => resolveSuggestions({ typeName: 'FallbackRewardConfig', fieldKey: 'reward', ctx })())

    store.setAnimation('badanim', {
      type: hostile,
      'inventory-size': 'bad',
      symbols: { air: 1, 'random-reward': 2, 'reward-symbols': 'not-an-array' },
      fillers: 'nope',
      stages: [['not-plain'], { grid: [hostile], 'repeat-stage': hostile }],
    }, { markDirty: false, recordUndo: false })
    store.select('animation', 'badanim')
    const aTab = new AnimationsTab({ schema: SCHEMA_JSON, store, getInfo: () => ({}), onToast: () => {} })
    const aRoot = aTab.render()
    assert.equal(aTab.live.stagePills.length, 1)
    assert.equal(aTab.live.stagePills[0].index, 1)
    aTab.selectStage(1)
    assert.equal(aTab.live.stagePills[0].el.classList.contains('active'), true)
    const addStage = aRoot.find((el) => el.tagName === 'BUTTON' && el.allText() === '+ Add Stage')
    assert.doesNotThrow(() => addStage.click())
    assert.doesNotThrow(() => resolveSuggestions({ typeName: 'AnimationStage', fieldKey: 'reset-rewards', kind: 'list', ctx })())
    assert.doesNotThrow(() => resolveSuggestions({ typeName: 'UnselectedItemConfig', fieldKey: 'filler', ctx })())
    aTab.stopPlayback()
  })
})

test('Crates connectTo rejects all-failed server loads, EditorStore.replaceAll emits once, and empty undo keeps raw draft', async () => {
  const store = new EditorStore()
  let emits = 0
  store.subscribe(() => { emits++ })
  store.replaceAll([['a', { enabled: true }], ['b', { enabled: true }]], [['an', { stages: [] }]], { kind: 'crate', id: 'a' })
  assert.equal(emits, 1, 'replaceAll must publish the entire snapshot with a single emit')
  assert.deepEqual(Object.keys(store.crates).sort(), ['a', 'b'])
  assert.deepEqual(Object.keys(store.animations), ['an'])

  let bCrateRequested = false
  const putHosts = []
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, opts, jsonRes) => {
      if (opts?.method === 'PUT') {
        putHosts.push(new URL(url).host)
        return jsonRes({ ok: true })
      }
      if (url.startsWith('https://srv-a')) {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['keep'], animations: [], initialCrate: 'keep' })
        if (url.endsWith('/crates/keep')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
        return jsonRes({ registries: {}, glyphs: [], items: {} })
      }
      if (url.startsWith('https://srv-b')) {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'B', owner: 'b', crates: ['broken'], animations: [], initialCrate: 'broken' })
        if (url.endsWith('/crates/broken')) bCrateRequested = true
        return jsonRes({ error: 'boom' }, 500)
      }
      return jsonRes({}, 404)
    },
  }, async ({ app, doc, win }) => {
    await boot()
    // Empty undo stack must not discard pending raw draft or open a prompt.
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Raw YAML').click()
    const area = app.find((el) => el.tagName === 'TEXTAREA')
    area.value = 'enabled: [broken'
    area.dispatchEvent(new Event('input', { bubbles: true }))
    doc.activeElement = doc.body
    win.dispatch('keydown', { key: 'z', ctrlKey: true })
    assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
    assert.equal(area.value, 'enabled: [broken')

    // Importing keep.yml while on Raw YAML with a broken draft for keep prompts only once (no second switchTab modal).
    let fileInput
    const origCreate = doc.createElement
    doc.createElement = (tag) => {
      const el = origCreate(tag)
      if (tag === 'input') el.click = () => { fileInput = el }
      return el
    }
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Import .yml').click()
    doc.createElement = origCreate
    fileInput.files = [{ name: 'keep.yml', text: async () => 'enabled: true\nobtain: STATIC\npermission: imported.ok\nrewards:\n  r:\n    weight: 10\n    display-item:\n      material: diamond\n' }]
    const importP = fileInput.onchange()
    await Promise.resolve()
    const replaceBtn = doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Replace')
    assert.ok(replaceBtn, 'same-ID broken raw draft should trigger Replace confirmation')
    replaceBtn.click()
    await importP
    assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null, 'must not open a second switchTab modal for the replaced draft')
    assert.ok(app.find((el) => el.tagName === 'INPUT' && el.value === 'imported.ok'), 'imported crate should replace broken draft')

    // Save imported crate (confirming overwrite of server A's existing 'keep') so workspace is clean before testing Load Link -> all-failed server B.
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await Promise.resolve()
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
    await new Promise((r) => setTimeout(r, 15))
    putHosts.length = 0

    // Typing into the transient sidebar filter must NOT trip hasUnsavedWork() / Unsaved Changes prompt.
    const filter = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'crates.filter')
    filter.focus()
    filter.value = 'kee'
    filter.dispatchEvent(new Event('input', { bubbles: true }))

    // All-failed server B connection must actually fetch /crates/broken, fail, and keep server A active.
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Load Link').click()
    const linkInput = doc.body.find((el) => el.tagName === 'INPUT' && el.placeholder.includes('crate.xali.to'))
    assert.ok(linkInput, 'transient filter input must not trigger Unsaved Changes modal before Load Link prompt')
    linkInput.value = '#api=https://srv-b.example.com&token=tb'
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Connect').click()
    await new Promise((r) => setTimeout(r, 25))
    assert.equal(bCrateRequested, true, 'all-failed test must actually request server B crate')
    assert.ok(app.allText().includes('keep'), 'server A document must remain when all server B docs fail')
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await new Promise((r) => setTimeout(r, 15))
    assert.deepEqual(putHosts, ['srv-a.example.com'], 'subsequent save must still target server A')
  })
})

test('Crates Load Link with unsaved edits prompts and overlays only dirty docs onto server B', async () => {
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.startsWith('https://srv-a')) {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['dirty_one', 'clean_a'], animations: [], initialCrate: 'dirty_one' })
        if (url.endsWith('/crates/dirty_one')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'a.orig', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
        if (url.endsWith('/crates/clean_a')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', rewards: { r: { weight: 10, 'display-item': { material: 'stone' } } } } })
        return jsonRes({ registries: {}, glyphs: [], items: {} })
      }
      if (url.startsWith('https://srv-b')) {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'B', owner: 'b', crates: ['from_b'], animations: [], initialCrate: 'from_b' })
        if (url.endsWith('/crates/from_b')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', rewards: { r: { weight: 10, 'display-item': { material: 'emerald' } } } } })
        return jsonRes({ registries: {}, glyphs: [], items: {} })
      }
      return jsonRes({}, 404)
    },
  }, async ({ app, doc }) => {
    await boot()
    const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
    perm.focus()
    perm.value = 'a.edited'
    perm.dispatchEvent(new Event('change', { bubbles: true }))

    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Load Link').click()
    const keepBtn = doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Keep Dirty Edits')
    assert.ok(keepBtn, 'Load Link with dirty edits must offer Keep Dirty Edits choice')
    keepBtn.click()
    await Promise.resolve()
    doc.body.find((el) => el.tagName === 'INPUT' && el.placeholder.includes('crate.xali.to')).value = '#api=https://srv-b.example.com&token=tb'
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Connect').click()
    await new Promise((r) => setTimeout(r, 30))

    const text = app.allText()
    assert.ok(text.includes('from_b'), 'server B clean crate must be loaded')
    assert.ok(text.includes('dirty_one'), 'dirty crate from server A must be overlaid')
    assert.equal(text.includes('clean_a'), false, 'clean crate from server A must NOT leak onto server B')
  })
})

test('Crates preserves blurred dirty fields across redraws, focuses before restoring value, and commits on Save', async () => {
  let releaseGlyphs
  const savedPerms = []
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['vip'], animations: [], initialCrate: 'vip' })
      if (url.endsWith('/crates/vip') && (!opts?.method || opts.method === 'GET')) {
        return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig.perm', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
      }
      if (url.endsWith('/crates/vip') && opts?.method === 'PUT') {
        savedPerms.push(JSON.parse(opts.body).crate.permission)
        return jsonRes({ ok: true })
      }
      if (url.endsWith('/glyphs')) return new Promise((r) => { releaseGlyphs = () => r(jsonRes({ glyphs: [] })) })
      return jsonRes({ registries: {}, items: {} })
    },
  }, async ({ app, doc }) => {
    await boot()
    const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
    perm.focus()
    perm.value = 'edited.perm'
    perm.dispatchEvent(new Event('input', { bubbles: true }))
    doc.dispatch('input', { target: perm })

    // Verify focus() runs before `.value` is overwritten during background redraw.
    const origCreate = doc.createElement.bind(doc)
    let valueAtFocus = null
    doc.createElement = (tag) => {
      const el = origCreate(tag)
      if (tag === 'input') {
        const origFocus = el.focus.bind(el)
        el.focus = () => {
          if (el.getAttribute('data-field-key') === 'CrateConfig.permission') valueAtFocus = el.value
          origFocus()
        }
      }
      return el
    }
    releaseGlyphs()
    await new Promise((r) => setTimeout(r, 15))
    doc.createElement = origCreate
    assert.equal(valueAtFocus, 'orig.perm', 'render() must call focus() before restoring dirty value')

    const restored = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
    assert.equal(restored.value, 'edited.perm')
    // Simulate mouse click on Save moving focus away without firing native change.
    const saveBtn = app.find((el) => el.tagName === 'BUTTON' && el.allText().startsWith('Save'))
    saveBtn.focus()
    // Trigger an unrelated redraw (toggle problems drawer) while blurred — dirty value must survive.
    app.find((el) => el.tagName === 'BUTTON' && el.getAttribute('aria-controls') === 'problems-drawer').click()
    assert.equal(app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission').value, 'edited.perm')
    app.find((el) => el.tagName === 'BUTTON' && el.allText().startsWith('Save')).click()
    await new Promise((r) => setTimeout(r, 20))
    assert.deepEqual(savedPerms, ['edited.perm'], 'blurred dirty field must be committed and uploaded on Save')
  })
})

test('Crates Keep Dirty Edits preserves server B baseline for raw-only draft and loadServerPack falls back after non-zip packUrl', async () => {
  let serverPackRequested = false
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, _opts, jsonRes) => {
      if (url === 'https://srv-cdn.example.com/bad.zip') {
        const bytes = new TextEncoder().encode('<html>expired</html>')
        return {
          ok: true,
          status: 200,
          headers: new Headers({ 'content-type': 'text/html' }),
          arrayBuffer: async () => bytes.buffer.slice(0),
          blob: async () => new Blob([bytes]),
          body: new ReadableStream({ start(c) { c.enqueue(bytes); c.close() } }),
        }
      }
      if (url.startsWith('https://srv-a')) {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['vip'], animations: [], initialCrate: 'vip', pack: true, packUrl: 'https://srv-cdn.example.com/bad.zip' })
        if (url.endsWith('/crates/vip')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'a.base', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
        if (url.includes('/pack')) { serverPackRequested = true; return { ok: false, status: 404, headers: new Headers(), text: async () => '' } }
        return jsonRes({ registries: {}, glyphs: [], items: {} })
      }
      if (url.startsWith('https://srv-b')) {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'B', owner: 'b', crates: ['vip'], animations: [], initialCrate: 'vip' })
        if (url.endsWith('/crates/vip')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'b.base', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
        return jsonRes({ registries: {}, glyphs: [], items: {} })
      }
      return jsonRes({}, 404)
    },
  }, async ({ app, doc }) => {
    await boot()
    await new Promise((r) => setTimeout(r, 30))
    assert.equal(serverPackRequested, true, 'loadServerPack must fall back to server packFile when packUrl returns HTTP 200 non-zip bytes')

    // Create a raw-only draft for vip (store.dirty stays empty).
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Raw YAML').click()
    const rawArea = app.find((el) => el.tagName === 'TEXTAREA')
    rawArea.value = 'enabled: true\nobtain: STATIC\npermission: draft.only\n'
    rawArea.dispatchEvent(new Event('input', { bubbles: true }))

    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Load Link').click()
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Keep Dirty Edits').click()
    await Promise.resolve()
    doc.body.find((el) => el.tagName === 'INPUT' && el.placeholder.includes('crate.xali.to')).value = '#api=https://srv-b.example.com&token=tb'
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Connect').click()
    await new Promise((r) => setTimeout(r, 30))

    assert.equal(app.find((el) => el.tagName === 'TEXTAREA').value, 'enabled: true\nobtain: STATIC\npermission: draft.only\n', 'raw draft should remain displayed')
    // Save button reflects the pending raw draft (Save*), then returns to Save after Revert
    // (confirming server B's store baseline itself was kept clean).
    const saveBtn = app.find((el) => el.tagName === 'BUTTON' && (el.allText() === 'Save' || el.allText() === 'Save*'))
    assert.equal(saveBtn.allText(), 'Save*', 'pending raw draft should mark Save button as Save*')
    // Revert must reveal server B's baseline (b.base), not server A's (a.base).
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Revert').click()
    assert.ok(app.find((el) => el.tagName === 'TEXTAREA').value.includes('b.base'), 'Revert must return server B baseline')
    const saveAfterRevert = app.find((el) => el.tagName === 'BUTTON' && (el.allText() === 'Save' || el.allText() === 'Save*'))
    assert.equal(saveAfterRevert.allText(), 'Save', 'reverting raw-only draft must leave server B baseline clean')
  })
})

test('Crates redraw preserves dirty combobox filter/closed state, syncs preview, and normalizes number & map-key commits', async () => {
  let releaseGlyphs
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, _opts, jsonRes) => {
      if (url.endsWith('/info')) {
        return jsonRes({
          plugin: 'A',
          owner: 'a',
          crates: ['vip'],
          animations: [],
          builtinAnimations: ['csgo', 'roulette', 'wheel'],
          initialCrate: 'vip',
        })
      }
      if (url.endsWith('/crates/vip')) {
        return jsonRes({
          crate: {
            enabled: true,
            obtain: 'STATIC',
            'display-name': '',
            opening: { animation: 'csgo', 'bonus-chances': [17] },
            'crate-item': { material: 'chest', enchantments: { sharpness: 5, unbreaking: 3 } },
            rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } },
          },
        })
      }
      if (url.endsWith('/glyphs')) return new Promise((r) => { releaseGlyphs = () => r(jsonRes({ glyphs: [] })) })
      return jsonRes({ registries: {}, items: {} })
    },
  }, async ({ app, doc }) => {
    await boot()
    // Mark display-name dirty (initially hidden preview) and open Opening subtab? Both are in General/Opening; test display-name preview sync first.
    const dn = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.display-name')
    assert.ok(dn, 'expected CrateConfig.display-name input')
    dn.focus()
    dn.value = '&aHello'
    dn._xaliDirty = true
    app.find((el) => el.tagName === 'BUTTON' && el.getAttribute('aria-controls') === 'problems-drawer').click()
    const dnAfter = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.display-name')
    assert.equal(dnAfter.value, '&aHello')
    const preview = dnAfter.parentNode.find((el) => el.classList.contains('mc-preview'))
    assert.equal(preview.hidden, false, 'live preview must sync after redraw restores dirty value')
    dnAfter.value = ''
    dnAfter._xaliDirty = false
    doc.activeElement = doc.body

    // Opening & Animation is on the default subtab; verify combobox dropdown stays filtered / closed on redraw.
    const anim = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'OpeningConfig.animation')
    assert.ok(anim, 'expected OpeningConfig.animation combobox')
    anim.focus()
    assert.equal(anim.getAttribute('aria-expanded'), 'true')
    anim.value = 'my_custom_anim'
    anim._xaliDirty = true
    anim.dispatchEvent(new Event('input', { bubbles: true }))
    // Press Escape to close dropdown while staying focused, then trigger background redraw.
    anim.dispatchEvent(Object.assign(new Event('keydown', { cancelable: true }), { key: 'Escape' }))
    assert.equal(anim.getAttribute('aria-expanded'), 'false')
    releaseGlyphs()
    await new Promise((r) => setTimeout(r, 15))
    const animAfter = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'OpeningConfig.animation')
    assert.equal(animAfter.value, 'my_custom_anim')
    assert.equal(animAfter.getAttribute('aria-expanded'), 'false', 'closed combobox must remain closed after background redraw')

    // Re-open with non-matching custom text and verify Enter keeps it instead of selecting stale 'csgo'.
    animAfter.setAttribute('aria-expanded', 'true')
    app.find((el) => el.tagName === 'BUTTON' && el.getAttribute('aria-controls') === 'problems-drawer').click()
    const animOpen = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'OpeningConfig.animation')
    animOpen.dispatchEvent(Object.assign(new Event('keydown', { cancelable: true }), { key: 'Enter' }))
    await Promise.resolve()
    const animCommitted = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'OpeningConfig.animation')
    assert.equal(animCommitted.value, 'my_custom_anim', 'Enter must commit custom value, not stale csgo')

    // Clearing a list number input to '' normalizes back to 17 and clears dirty state.
    const bonus = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'OpeningConfig.bonus-chances[0]')
    assert.ok(bonus)
    bonus.value = ''
    bonus._xaliDirty = true
    bonus.dispatchEvent(new Event('change', { bubbles: true }))
    assert.equal(bonus.value, '17')
    assert.equal(bonus._xaliDirty, false)

    // Switch to Items & Hologram and confirm CrateItem enchantment duplicate key revert leaves workspace clean & doesn't latch.
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Items & Hologram').click()
    const sharp = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'crate.crate-item.enchantments.__key:sharpness')
    assert.ok(sharp)
    sharp.value = 'unbreaking'
    sharp._xaliDirty = true
    sharp.dispatchEvent(new Event('change', { bubbles: true }))
    assert.equal(sharp.value, 'sharpness')
    assert.equal(sharp._xaliDirty, false)
    // Repeating duplicate key 'unbreaking' must still be rejected (not latched in lastCommitted).
    sharp.value = 'unbreaking'
    sharp._xaliDirty = true
    sharp.dispatchEvent(new Event('blur'))
    assert.equal(sharp.value, 'sharpness')
    assert.equal(sharp._xaliDirty, false)
  })
})

test('Crates commits dirty form edits on beforeunload and internal subtab/crate switches', async () => {
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, _opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['alpha', 'beta'], animations: [], initialCrate: 'alpha' })
      if (url.endsWith('/crates/alpha')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig.a', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
      if (url.endsWith('/crates/beta')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig.b', rewards: { r: { weight: 10, 'display-item': { material: 'stone' } } } } })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, win, doc, storage }) => {
    await boot()
    const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
    perm.focus()
    perm.value = 'vip.key'
    perm._xaliDirty = true
    // Dispatch beforeunload without blurring: must commit dirty edit before flushing draft to localStorage.
    win.dispatch('beforeunload')
    const rawDraft = [...storage.entries()].find(([k]) => k.startsWith('xc-editor-draft:'))?.[1]
    assert.ok(rawDraft && rawDraft.includes('vip.key'), 'beforeunload must commit and persist dirty form input')

    // Now edit again, switch subtab without firing native change, and confirm edit survives.
    const perm2 = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
    perm2.value = 'vip.subtab'
    perm2._xaliDirty = true
    doc.activeElement = doc.body
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Items & Hologram').click()
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overview & Opening').click()
    assert.equal(app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission').value, 'vip.subtab')

    // Edit again and switch to crate beta via sidebar without firing native change, then return to alpha.
    const perm3 = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
    perm3.value = 'vip.sidebar'
    perm3._xaliDirty = true
    doc.activeElement = doc.body
    app.find((el) => el.tagName === 'BUTTON' && el.classList.contains('doc-row') && el.allText().includes('beta')).click()
    app.find((el) => el.tagName === 'BUTTON' && el.classList.contains('doc-row') && el.allText().includes('alpha')).click()
    assert.equal(app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission').value, 'vip.sidebar')
  })
})

test('Crates Restore Draft does not resurrect discarded dirty input on the same crate ID, and AnimationsTab Delete commits before delete', async () => {
  const savedDraftPayload = JSON.stringify({
    source: 'direct:https://srv-a.example.com',
    crates: { alpha: { enabled: true, obtain: 'STATIC', permission: 'restored.perm', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } },
    animations: {},
    dirty: ['crate:alpha'],
    at: Date.now(),
  })
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, _opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['alpha'], animations: ['spin'], initialCrate: 'alpha' })
      if (url.endsWith('/crates/alpha')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig.a', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
      if (url.endsWith('/animations/spin')) return jsonRes({ animation: { type: 'STAGES', 'inventory-size': 27, 'inventory-title': 'orig', stages: [{ grid: ['.,.,.,.,.,.,.,.,.', '.,.,.,.,.,.,.,.,.', '.,.,.,.,.,.,.,.,.'], 'stay-ticks': 4 }] } })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, doc, win, storage }) => {
    storage.set('xc-editor-draft', savedDraftPayload)
    await boot()
    const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
    perm.focus()
    perm.value = 'uncommitted'
    perm._xaliDirty = true
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
    await Promise.resolve()
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Replace').click()
    await new Promise((r) => setTimeout(r, 15))
    assert.equal(app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission').value, 'restored.perm', 'Restore Draft must not overwrite restored value with stale dirty input')

    // Switch to Animations, edit inventory-title without firing change, delete animation, then undo -> edited value survives.
    app.find((el) => el.tagName === 'BUTTON' && el.allText().startsWith('Animations')).click()
    const titleInput = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key')?.endsWith('inventory-title'))
    assert.ok(titleInput, 'expected animation inventory-title input')
    titleInput.value = 'before-delete'
    titleInput._xaliDirty = true
    doc.activeElement = doc.body
    app.find((el) => el.tagName === 'BUTTON' && el.classList.contains('danger') && el.allText() === 'Delete').click()
    await Promise.resolve()
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Delete Animation').click()
    await new Promise((r) => setTimeout(r, 20))
    win.dispatch('keydown', { key: 'z', ctrlKey: true })
    await new Promise((r) => setTimeout(r, 10))
    assert.equal(app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key')?.endsWith('inventory-title')).value, 'before-delete', 'Undo after Delete must preserve dirty field committed before delete')
  })
})

test('Crates preserves dirty stage field across redraw after in-place selectStage switch', async () => {
  const blank = ['.,.,.,.,.,.,.,.,.', '.,.,.,.,.,.,.,.,.', '.,.,.,.,.,.,.,.,.']
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, _opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: [], animations: ['spin'] })
      if (url.endsWith('/animations/spin')) return jsonRes({ animation: { type: 'STAGES', 'inventory-size': 27, stages: [{ grid: blank, 'stay-ticks': 4 }, { grid: blank, 'stay-ticks': 8 }] } })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app }) => {
    await boot()
    const stage2Pill = app.find((el) => el.tagName === 'BUTTON' && el.allText().includes('Stage 2'))
    assert.ok(stage2Pill, 'expected Stage 2 pill')
    stage2Pill.click()
    const ticks = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'animation.stages[1].stay-ticks')
    assert.ok(ticks, 'expected stage 2 stay-ticks input')
    ticks.focus()
    ticks.value = '42'
    ticks._xaliDirty = true
    // Toggle problems drawer to trigger render() after in-place selectStage(1).
    app.find((el) => el.tagName === 'BUTTON' && el.getAttribute('aria-controls') === 'problems-drawer').click()
    assert.equal(app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'animation.stages[1].stay-ticks').value, '42')
  })
})

test('Crates rejects non-plain-object root documents in EditorStore, connectTo, and readDraft', async () => {
  const s = new EditorStore()
  s.setCrate('ok', { enabled: true })
  for (const bad of [null, undefined, 'oops', 42, true, [1, 2]]) {
    assert.throws(() => s.setCrate('bad', bad), /must be an object/i)
    assert.throws(() => s.setAnimation('bad', bad), /must be an object/i)
    assert.throws(() => s.replaceAll([['bad', bad]], []), /must be an object/i)
  }
  assert.ok(s.crates.ok, 'failed replaceAll must leave existing store intact')

  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, _opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['good', 'bad_str', 'bad_arr'], animations: [] })
      if (url.endsWith('/crates/good')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
      if (url.endsWith('/crates/bad_str')) return jsonRes({ crate: 'oops' })
      if (url.endsWith('/crates/bad_arr')) return jsonRes({ crate: [1, 2] })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, storage }) => {
    storage.set('xc-editor-draft', JSON.stringify({ source: 'direct:https://srv-a.example.com', crates: { good: null }, animations: {}, dirty: ['crate:good'], at: Date.now() }))
    await boot()
    const text = app.allText()
    assert.ok(text.includes('good'))
    assert.equal(text.includes('bad_str'), false, 'primitive crate root must be rejected')
    assert.equal(text.includes('bad_arr'), false, 'array crate root must be rejected')
    assert.equal(text.includes('Restore Draft'), false, 'draft with only non-plain-object entries must be ignored')
  })
})

test('Crates blocks unsafe prototype IDs in store, readDraft, check, CratesTab, and connectTo', async () => {
  const s = new EditorStore()
  for (const bad of ['__proto__', 'constructor', 'prototype']) {
    assert.throws(() => s.setCrate(bad, { enabled: true }), /Invalid document ID/i)
    assert.throws(() => s.setAnimation(bad, { type: 'CSGO' }), /Invalid document ID/i)
    assert.throws(() => s.replaceAll([[bad, { enabled: true }]], []), /Invalid document ID/i)
    assert.ok(validateCrate(bad, { enabled: true }).some((p) => p.path === 'id'))
  }
  s.select('crate', 'constructor')
  assert.equal(s.activeDocument(), null)
  assert.doesNotThrow(() => s.mutateActive((d) => { d.enabled = false }))

  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, _opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['__proto__', 'constructor', 'safe'], animations: [] })
      if (url.endsWith('/crates/safe')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, storage }) => {
    storage.set('xc-editor-draft', '{"source":"direct:https://srv-a.example.com","crates":{"__proto__":{"polluted":true}},"animations":{},"dirty":["crate:__proto__"]}')
    assert.equal(readDraft(), null)
    await boot()
    assert.ok(app.allText().includes('safe'))
    assert.ok(app.allText().includes('failed to load'))

    const store = new EditorStore()
    store.setCrate('alpha', { enabled: true, rewards: {} }, { markDirty: false, recordUndo: false })
    store.select('crate', 'alpha')
    const tab = new CratesTab({ schema: SCHEMA_JSON, store, getInfo: () => ({ readOnly: false }), onDeleteRemote: async () => 'remote' })
    tab.jumpToPath('rewards.__proto__.weight')
    assert.notEqual(tab.selectedReward, '__proto__')
    tab.selectedReward = '__proto__'
    const view = tab.render()
    assert.equal(view.allText().includes('Reward: __proto__'), false)
  })
})

test('Crates preserves unresolved recovery draft across edits, blocks shortcuts behind modals, handles blocked sessionStorage, and scopes create/duplicate to session', async () => {
  let sharedFrom = null
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', shared: true, crates: ['alpha'], animations: ['spin'] })
      if (url.endsWith('/crates/alpha')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
      if (url.endsWith('/animations/spin')) return jsonRes({ animation: { type: 'CSGO' } })
      if (opts?.method === 'PUT') { sharedFrom = opts.headers?.['X-Editor-From']; return jsonRes({ held: true, id: 7 }) }
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, doc, win, storage }) => {
    const prevSS = Object.getOwnPropertyDescriptor(globalThis, 'sessionStorage')
    Object.defineProperty(globalThis, 'sessionStorage', {
      configurable: true,
      value: { getItem() { throw new DOMException('blocked', 'SecurityError') }, setItem() { throw new DOMException('blocked', 'SecurityError') } },
    })
    const initialDraft = JSON.stringify({
      source: 'direct:https://srv-a.example.com',
      writer: 'old-tab',
      rev: 1,
      crates: { alpha: { enabled: true, permission: 'recovered.perm' } },
      animations: {},
      dirty: ['crate:alpha'],
    })
    storage.set('xc-editor-draft', initialDraft)
    try {
      const bootP = boot()
      await new Promise((r) => setTimeout(r, 10))
      const nameInput = doc.body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input'))
      assert.ok(nameInput, 'shared session should prompt for name even when sessionStorage throws')
      nameInput.value = 'Helper'
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Continue').click()
      await bootP

      // Edit a field and flush draft -> recovered draft and banner remain intact while fresh edit autosaves to own slot.
      const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.focus()
      perm.value = 'new.edit'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      win.dispatch('beforeunload')
      assert.equal(storage.get('xc-editor-draft'), initialDraft, 'unresolved recovery draft must not be overwritten')
      const ownAutosave = [...storage.entries()].find(([k]) => k.startsWith('xc-editor-draft:'))
      assert.ok(ownAutosave && ownAutosave[1].includes('new.edit'), 'fresh edit must autosave to own writer slot while banner is unresolved')
      assert.ok(app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft'), 'recovery banner must stay visible')

      // Open Delete modal -> Ctrl+Z must NOT undo behind the modal; shared-session delete shows local-only toast.
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Delete').click()
      await Promise.resolve()
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      assert.equal(app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission').value, 'new.edit')
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Remove Locally').click()
      await new Promise((r) => setTimeout(r, 15))
      const toast = doc.body.find((el) => el.classList.contains('toast'))
      assert.match(toast.allText(), /locally \(server file unchanged\)/i)
      assert.match(app.allText(), /Removed crate 'alpha' locally/i)

      // createCrate & duplicateCrate abort when session changes while promptModal is open.
      const store = new EditorStore()
      store.setCrate('a', { enabled: true }, { markDirty: false, recordUndo: false })
      let currentGen = 1
      const cTab = new CratesTab({
        schema: SCHEMA_JSON,
        store,
        getInfo: () => ({ readOnly: false }),
        getSessionToken: () => ({ gen: currentGen }),
        isSessionCurrent: (t) => t.gen === currentGen,
      })
      const dupP = cTab.duplicateCrate('a', store.crates.a)
      await Promise.resolve()
      currentGen = 2
      delete store.crates.a
      doc.body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input')).value = 'a_copy'
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Duplicate').click()
      await dupP
      assert.equal(Object.hasOwn(store.crates, 'a_copy'), false, 'stale duplicateCrate must not inject server A doc into server B')
      assert.equal(sharedFrom, null)
    } finally {
      if (prevSS) Object.defineProperty(globalThis, 'sessionStorage', prevSS)
    }
  })
})

test('Crates clears stale Saving status when a delete cancels an in-flight save', async () => {
  let releasePut
  let resolveStart
  const putStarted = new Promise((r) => { resolveStart = r })
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['alpha'], animations: [] })
      if (url.endsWith('/crates/alpha') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
      if (url.endsWith('/crates/alpha') && opts?.method === 'PUT') {
        resolveStart()
        return new Promise((r) => { releasePut = () => r(jsonRes({ ok: true })) })
      }
      if (url.endsWith('/crates/alpha') && opts?.method === 'DELETE') return jsonRes({ ok: true })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, doc, win }) => {
    await boot()
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await putStarted
    assert.match(app.allText(), /Saving crate 'alpha'/)
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Delete').click()
    await Promise.resolve()
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Delete Crate').click()
    await Promise.resolve()
    releasePut()
    await new Promise((r) => setTimeout(r, 20))
    assert.equal(app.allText().includes("Saving crate 'alpha'"), false, 'cancelled save must not leave stale Saving status')
    assert.match(app.allText(), /Deleted crate 'alpha'/)
  })
})

test('Crates raw-only draft recovery snapshots missing base docs, selects Raw tab, updates Save*/Save All, and saves on Ctrl+S', async () => {
  const puts = []
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['alpha'], animations: ['spin'] })
      if (url.endsWith('/crates/alpha')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'alpha.base', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
      if (url.endsWith('/animations/spin') && (!opts?.method || opts.method === 'GET')) return jsonRes({ animation: { type: 'CSGO' } })
      if (opts?.method === 'PUT') {
        puts.push({ url, body: JSON.parse(opts.body) })
        return jsonRes({ ok: true })
      }
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, win, storage }) => {
    // writeDraft snapshots base docs for raw-only drafts without adding them to dirty.
    const tmpStore = new EditorStore()
    tmpStore.setCrate('vip', { enabled: true, obtain: 'STATIC', permission: 'vip.base' }, { markDirty: false, recordUndo: false })
    tmpStore.setAnimation('spin', { type: 'CSGO' }, { markDirty: false, recordUndo: false })
    const rawMap = new Map([
      ['crate:vip', 'enabled: true\nobtain: STATIC\npermission: vip.recovered\nrewards:\n  r:\n    weight: 10\n    display-item:\n      material: diamond\n'],
      ['animation:spin', 'type: ROULETTE\n'],
    ])
    assert.equal(writeDraft(tmpStore, 'direct:https://srv-a.example.com', 'old-tab', 2, rawMap), true)
    const persisted = JSON.parse(storage.get(draftKeyFor('old-tab', 2)))
    assert.deepEqual(persisted.dirty, [])
    assert.equal(persisted.crates.vip.permission, 'vip.base')
    assert.equal(persisted.animations.spin.type, 'CSGO')

    await boot()
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
    await new Promise((r) => setTimeout(r, 10))

    // Raw YAML tab is active, vip (absent on server) was seeded and selected, and chrome counts both raw drafts.
    const rawTabBtn = app.find((el) => el.getAttribute('role') === 'tab' && el.allText() === 'Raw YAML')
    assert.equal(rawTabBtn.getAttribute('aria-selected'), 'true')
    assert.match(app.allText(), /Crate: vip/)
    assert.match(app.find((el) => el.tagName === 'TEXTAREA').value, /vip\.recovered/)
    assert.ok(app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Save*'))
    const saveAllBtn = app.find((el) => el.tagName === 'BUTTON' && !el.hidden && el.allText() === 'Save All (2)')
    assert.ok(saveAllBtn, 'Save All (2) must count pending raw drafts')

    // Ctrl+S saves vip (the restored raw draft), not alpha.
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await new Promise((r) => setTimeout(r, 20))
    assert.equal(puts.length, 1)
    assert.match(puts[0].url, /\/crates\/vip$/)
    assert.equal(puts[0].body.crate.permission, 'vip.recovered')

    // L1: validateCrate rejects UNSAFE_KEYS in nested schema maps/objects, and form map adder skips unsafe suggestions.
    const badCrate = {
      enabled: true,
      obtain: 'STATIC',
      tiers: { constructor: { 'display-name': '&bBad' } },
      rewards: { r: { weight: 10, 'display-item': { material: 'diamond', enchantments: { constructor: 1 } } } },
    }
    const errs = validateCrate('safe_id', badCrate, { schema: SCHEMA_JSON }).filter((p) => p.severity === 'ERROR')
    assert.ok(errs.some((e) => e.path === 'tiers.constructor' && /Forbidden/i.test(e.message)))
    assert.ok(errs.some((e) => e.path.endsWith('.enchantments.constructor') && /Forbidden/i.test(e.message)))

    setLiveRegistries({ enchantments: ['constructor', 'sharpness'] })
    try {
      let added = null
      const formEl = renderObjectForm({
        schema: SCHEMA_JSON,
        typeName: 'CrateItem',
        value: { material: 'diamond', enchantments: {} },
        onlyKeys: ['enchantments'],
        onChange: (next) => { added = next },
      })
      formEl.find((el) => el.tagName === 'BUTTON' && el.allText() === '+ Add Entry').click()
      assert.equal(Object.hasOwn(added.enchantments, 'constructor'), false)
      assert.equal(Object.hasOwn(added.enchantments, 'sharpness'), true)
    } finally {
      clearLiveRegistries()
    }
  })
})

test('Crates restoreDraft commits unrelated field, keeps server-absent raw-only doc dirty on no-op/revert, and focuses failing doc in resolveRawDrafts', async () => {
  const puts = []
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, opts, jsonRes) => {
      if (opts?.method === 'PUT') {
        puts.push({ url, body: JSON.parse(opts.body) })
        return jsonRes({ ok: true })
      }
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['alpha'], animations: ['spin'], initialCrate: 'alpha' })
      if (url.endsWith('/crates/alpha')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'alpha.base', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } } })
      if (url.endsWith('/animations/spin')) return jsonRes({ animation: { type: 'CSGO' } })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, doc, storage }) => {
    const tmpStore = new EditorStore()
    tmpStore.setCrate('vip', { enabled: true, obtain: 'STATIC', permission: 'vip.base', rewards: { r: { weight: 10, 'display-item': { material: 'diamond' } } } }, { markDirty: false, recordUndo: false })
    tmpStore.setAnimation('spin', { type: 'CSGO' }, { markDirty: false, recordUndo: false })
    const rawMap = new Map([
      ['crate:vip', '# comment-only reformat\nenabled: true\nobtain: STATIC\npermission: vip.base\nrewards:\n  r:\n    weight: 10\n    display-item:\n      material: diamond\n'],
      ['animation:spin', 'type: [broken'],
    ])
    writeDraft(tmpStore, 'direct:https://srv-a.example.com', 'old-tab', 1, rawMap)

    await boot()
    const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
    perm.focus()
    perm.value = 'alpha.kept'
    perm._xaliDirty = true

    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
    await new Promise((r) => setTimeout(r, 15))
    assert.match(app.allText(), /Crate: vip/)

    // Switching to Animations with Apply & Switch applies vip (comment-only) and focuses broken spin on failure.
    app.find((el) => el.getAttribute('role') === 'tab' && el.allText().startsWith('Animations')).click()
    await Promise.resolve()
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Apply & Switch').click()
    await new Promise((r) => setTimeout(r, 15))
    const rawTabBtn = app.find((el) => el.getAttribute('role') === 'tab' && el.allText() === 'Raw YAML')
    assert.equal(rawTabBtn.getAttribute('aria-selected'), 'true')
    assert.match(app.allText(), /Animation: spin/)
    assert.match(app.allText(), /YAML parse error/)

    // Reverting server-present spin returns it to its clean baseline; vip (server-absent) and alpha (committed) remain dirty.
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Revert').click()
    await new Promise((r) => setTimeout(r, 10))
    const saveAllBtn = app.find((el) => el.tagName === 'BUTTON' && !el.hidden && el.allText() === 'Save All (2)')
    assert.ok(saveAllBtn, 'expected Save All (2) for committed alpha and server-absent vip (not clean spin)')

    saveAllBtn.click()
    await new Promise((r) => setTimeout(r, 30))
    assert.equal(puts.length, 2, `puts=${JSON.stringify(puts.map((p) => p.url))} text=${app.allText().slice(0, 400)}`)
    assert.equal(puts.some((p) => p.url.endsWith('/crates/alpha') && p.body.crate.permission === 'alpha.kept'), true)
    assert.equal(puts.some((p) => p.url.endsWith('/crates/vip') && p.body.crate.permission === 'vip.base'), true)
    assert.equal(puts.some((p) => p.url.endsWith('/animations/spin')), false)
    assert.equal(readDraft(), null)
    assert.equal(storage.size, 0, 'immutable migrated slot is reclaimed immediately and leaves zero storage')
  })

  // Reverting a server-absent restored raw-only crate still keeps Save* and saves on Ctrl+S.
  const puts2 = []
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, opts, jsonRes) => {
      if (opts?.method === 'PUT') { puts2.push({ url, body: JSON.parse(opts.body) }); return jsonRes({ ok: true }) }
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['alpha'], animations: [] })
      if (url.endsWith('/crates/alpha')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'alpha.base' } })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, win }) => {
    const tmpStore = new EditorStore()
    tmpStore.setCrate('vip', { enabled: true, obtain: 'STATIC', permission: 'vip.base' }, { markDirty: false, recordUndo: false })
    writeDraft(tmpStore, 'direct:https://srv-a.example.com', 'old-tab', 2, new Map([['crate:vip', 'enabled: true\nobtain: STATIC\npermission: vip.edited\n']]))
    await boot()
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
    await new Promise((r) => setTimeout(r, 15))
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Revert').click()
    await new Promise((r) => setTimeout(r, 10))
    assert.ok(app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Save*'), 'reverting raw draft on server-absent doc must stay dirty')
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await new Promise((r) => setTimeout(r, 20))
    assert.equal(puts2.length, 1)
    assert.equal(puts2[0].url.endsWith('/crates/vip'), true)
    assert.equal(puts2[0].body.crate.permission, 'vip.base')
  })
})

test('Crates map and reward renames preserve sibling own __proto__ without mutating [[Prototype]]', async () => {
  await withCratesEnv({}, async ({ doc }) => {
    // renderMapEditor (via renderObjectForm on CrateConfig.tiers, whose values are objects)
    const tiers = JSON.parse('{"__proto__":{"polluted":true},"common":{"display-name":"Common"}}')
    let updated = null
    const formEl = renderObjectForm({
      schema: SCHEMA_JSON,
      typeName: 'CrateConfig',
      value: { enabled: true, obtain: 'STATIC', tiers },
      onlyKeys: ['tiers'],
      onChange: (next) => { updated = next },
    })
    const keyInput = formEl.find((el) => el.tagName === 'INPUT' && el.value === 'common')
    assert.ok(keyInput, 'expected tier key input for common')
    keyInput.value = 'rare'
    keyInput.dispatchEvent({ type: 'change' })
    assert.ok(updated?.tiers)
    assert.equal(Object.getPrototypeOf(updated.tiers), Object.prototype)
    assert.equal(updated.tiers.polluted, undefined)
    assert.equal(Object.hasOwn(updated.tiers, '__proto__'), true)
    assert.deepEqual(Object.keys(updated.tiers), ['__proto__', 'rare'])

    // CratesTab reward rename with sibling own __proto__
    const store = new EditorStore()
    const crate = JSON.parse('{"enabled":true,"obtain":"STATIC","rewards":{"__proto__":{"polluted":true,"weight":1,"display-item":{"material":"stone"}},"r1":{"weight":10,"display-item":{"material":"diamond"}}}}')
    store.setCrate('alpha', crate, { markDirty: false, recordUndo: false })
    store.select('crate', 'alpha')
    const tab = new CratesTab({ schema: SCHEMA_JSON, store, getInfo: () => ({ readOnly: false }), onDeleteRemote: async () => {}, onToast() {} })
    tab.subtab = 'rewards'
    tab.selectedReward = 'r1'
    const view = tab.render()
    const renameBtn = view.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Rename')
    assert.ok(renameBtn, 'expected Rename button for selected reward')
    renameBtn.click()
    await Promise.resolve()
    const modalInput = doc.body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input'))
    modalInput.value = 'r2'
    doc.body.find((el) => el.tagName === 'BUTTON' && el.classList.contains('primary')).click()
    await new Promise((r) => setTimeout(r, 15))
    const rewards = store.crates.alpha.rewards
    assert.equal(Object.getPrototypeOf(rewards), Object.prototype)
    assert.equal(rewards.polluted, undefined)
    assert.equal(Object.hasOwn(rewards, '__proto__'), true)
    assert.deepEqual(Object.keys(rewards), ['__proto__', 'r2'])

    // Own unsafe reward keys can be selected via jumpToPath, renamed out to a safe ID, or deleted.
    tab.jumpToPath('rewards.__proto__.weight')
    assert.equal(tab.selectedReward, '__proto__')
    const protoView = tab.render()
    assert.equal(protoView.allText().includes('Reward: __proto__'), true)
    const protoRenameBtn = protoView.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Rename')
    protoRenameBtn.click()
    await Promise.resolve()
    const protoModalInput = doc.body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input'))
    protoModalInput.value = 'fixed_reward'
    doc.body.find((el) => el.tagName === 'BUTTON' && el.classList.contains('primary')).click()
    await new Promise((r) => setTimeout(r, 15))
    assert.equal(Object.hasOwn(store.crates.alpha.rewards, '__proto__'), false)
    assert.equal(Object.hasOwn(store.crates.alpha.rewards, 'fixed_reward'), true)
    assert.equal(tab.selectedReward, 'fixed_reward')

    // Sole own unsafe reward key is auto-selected, has consistent odds, and can be deleted cleanly.
    const sole = JSON.parse('{"enabled":true,"obtain":"STATIC","rewards":{"constructor":{"weight":5,"display-item":{"material":"stone"}}}}')
    const soleOdds = rewardProbabilities(sole)
    assert.equal(soleOdds.totalWeight, 5)
    assert.equal(Object.hasOwn(soleOdds.percentages, 'constructor'), true)
    assert.equal(soleOdds.percentages.constructor, 100)
    const mixedOdds = rewardProbabilities(JSON.parse('{"rewards":{"__proto__":{"weight":10},"r1":{"weight":10}}}'))
    assert.equal(mixedOdds.totalWeight, 20)
    assert.equal(Object.getPrototypeOf(mixedOdds.percentages), Object.prototype)
    assert.equal(Object.hasOwn(mixedOdds.percentages, '__proto__'), true)
    assert.equal(mixedOdds.percentages['__proto__'], 50)
    assert.equal(mixedOdds.percentages.r1, 50)
    store.setCrate('beta', sole, { markDirty: false, recordUndo: false })
    store.select('crate', 'beta')
    tab.selectedReward = null
    const soleView = tab.render()
    assert.equal(tab.selectedReward, 'constructor')
    assert.equal(soleView.allText().includes('Reward: constructor'), true)
    const inspectorCard = soleView.find((el) => el.classList.contains('card') && el.allText().includes('Reward: constructor'))
    inspectorCard.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Delete').click()
    await Promise.resolve()
    assert.equal(doc.body.allText().includes("Delete reward 'constructor'?"), true)
    doc.body.find((el) => el.tagName === 'BUTTON' && el.className.includes('danger-solid')).click()
    await new Promise((r) => setTimeout(r, 15))
    assert.deepEqual(Object.keys(store.crates.beta.rewards), [])
  })
})

test('Crates reconfirms switch on edit after Discard and restores prior status when canceled', async () => {
  let releaseB
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, _opts, jsonRes) => {
      if (url === 'https://srv-a.example.com/v1/info') return jsonRes({ plugin: 'A', owner: 'a', crates: ['alpha'], animations: [] })
      if (url === 'https://srv-a.example.com/v1/crates/alpha') return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'a.orig' } })
      if (url === 'https://srv-b.example.com/v1/info') {
        await new Promise((r) => { releaseB = r })
        return jsonRes({ plugin: 'B', owner: 'b', crates: ['beta'], animations: [] })
      }
      if (url === 'https://srv-b.example.com/v1/crates/beta') return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'b.orig' } })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, doc }) => {
    await boot()
    const perm = app.find((el) => el.tagName === 'INPUT' && el.value === 'a.orig')
    perm.value = 'a.edit1'
    perm.dispatchEvent(new Event('change', { bubbles: true }))
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Load Link').click()
    await Promise.resolve()
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Discard & Load Server').click()
    await Promise.resolve()
    const urlInput = doc.body.find((el) => el.tagName === 'INPUT' && el.classList.contains('modal-input'))
    urlInput.value = 'https://crate.xali.to/#api=https://srv-b.example.com&token=tb'
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Connect').click()
    await new Promise((r) => setTimeout(r, 15))
    assert.ok(releaseB, 'server B info request should be pending')
    const perm2 = app.find((el) => el.tagName === 'INPUT' && el.value === 'a.edit1')
    perm2.value = 'a.edit2'
    perm2.dispatchEvent(new Event('change', { bubbles: true }))
    releaseB()
    await new Promise((r) => setTimeout(r, 20))
    const reconfirm = doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Discard & Switch')
    assert.ok(reconfirm, 'editing after Discard during slow server switch must trigger reconfirmation')
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
    await new Promise((r) => setTimeout(r, 15))
    assert.equal(app.find((el) => el.tagName === 'INPUT' && el.value === 'a.edit2')?.value, 'a.edit2')
    assert.match(app.allText(), /Connected to A/, 'canceling slow switch must restore prior status')
  })
})

test('Crates restore and discard use per-writer slots and revision-specific dismissal without deleting newer foreign drafts', async () => {
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    initialDraft: {
      source: 'direct:https://srv-a.example.com',
      writer: 'tab-old',
      rev: 1,
      at: 10,
      crates: { alpha: { enabled: true, obtain: 'STATIC', permission: 'restored.old' } },
      animations: {},
      dirty: ['crate:alpha'],
    },
    fetchHandler: async (url, _opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['alpha'], animations: [] })
      if (url.endsWith('/crates/alpha')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'a.orig' } })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, storage }) => {
    await boot()
    storage.set('xc-editor-draft', JSON.stringify({
      source: 'direct:https://srv-a.example.com',
      writer: 'tab-newer',
      rev: 5,
      at: 20,
      crates: { alpha: { enabled: true, obtain: 'STATIC', permission: 'newer.tab' } },
      animations: {},
      dirty: ['crate:alpha'],
    }))
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
    await new Promise((r) => setTimeout(r, 15))
    assert.equal(JSON.parse(storage.get('xc-editor-draft')).writer, 'tab-newer')
    const ownSlot = [...storage.entries()].find(([k]) => k.startsWith('xc-editor-draft:'))
    assert.ok(ownSlot && ownSlot[1].includes('restored.old'))
  })
})

test('Crates pack loading reports ranged/URL errors, clears stale metadata on replacement, and returns pack after post-install version bump', async () => {
  const prevLoad = Pack.load
  const prevFetch = globalThis.fetch
  const prevPack = renderEnv.pack
  const prevVersion = renderEnv.version
  try {
    Pack.load = async () => { throw new Error('corrupt zip') }
    const warn = await loadServerPack(
      { pack: true, packSize: 16, packHash: null },
      { packFile: async () => new Blob([new Uint8Array(16)]) },
      { isCurrent: () => true },
    )
    assert.match(warn ?? '', /corrupt zip/)

    // PackTab URL download reports Pack.load ZIP error instead of staying stuck on "Downloading resource pack…".
    await withCratesEnv({
      fetchHandler: async (url) => {
        if (url === 'https://srv-cdn.example.com/pack.zip') {
          return {
            ok: true,
            status: 200,
            url,
            headers: new Headers({ 'content-type': 'application/zip' }),
            body: new ReadableStream({ start(c) { c.enqueue(new Uint8Array([1, 2, 3, 4])); c.close() } }),
          }
        }
        return { ok: true, status: 200, json: async () => ({}) }
      },
    }, async () => {
      const packTab = new PackTab({ onUpdate() {}, onToast() {}, reloadServerPack: async () => null, hasServer: () => false })
      packTab.packUrlInput = 'https://srv-cdn.example.com/pack.zip'
      const view = packTab.render()
      view.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Download URL').click()
      await new Promise((r) => setTimeout(r, 20))
      assert.match(packTab.packStatus, /Download failed: corrupt zip/)
    })

    // Non-null replacement stages pack B before installing; pack A stays active mid-load, then B installs with b2 after version change.
    configureRenderer({ pack: null, version: '1.14.4' })
    const packA = {
      packFormat: 4,
      disposed: false,
      dispose() { this.disposed = true },
      glyphFontIndex: async () => new Map([['a', 1]]),
      summary: async () => ({ namespaces: ['a'], fonts: 1, bitmaps: 0, packFormat: 4, overlays: 0 }),
      setPackFormat: async () => false,
    }
    Pack.load = async () => packA
    await loadResourcePack(new Blob([]), 'A')
    assert.deepEqual(renderEnv.packSummary.namespaces, ['a'])

    let releaseBSummary1
    let bSummaryCalls = 0
    const packB = {
      packFormat: 4,
      disposed: false,
      dispose() { this.disposed = true },
      glyphFontIndex: async () => new Map([['b', 2]]),
      summary: () => {
        bSummaryCalls++
        if (bSummaryCalls === 1) return new Promise((r) => { releaseBSummary1 = () => r({ namespaces: ['b1'], fonts: 1, bitmaps: 0, packFormat: 4, overlays: 0 }) })
        return Promise.resolve({ namespaces: ['b2'], fonts: 1, bitmaps: 0, packFormat: 4, overlays: 0 })
      },
      setPackFormat: async () => false,
    }
    Pack.load = async () => packB
    const loadBP = loadResourcePack(new Blob([]), 'B')
    await new Promise((r) => setTimeout(r, 10))
    assert.equal(renderEnv.pack, packA, 'pack A must stay active while pack B is still staging metadata')
    assert.equal(packA.disposed, false)
    assert.deepEqual(renderEnv.packSummary?.namespaces, ['a'])
    configureRenderer({ version: '1.13.2' })
    await new Promise((r) => setTimeout(r, 10))
    releaseBSummary1()
    const returned = await loadBP
    assert.equal(returned, packB, 'loadResourcePack must return installed pack when version changes during staging')
    assert.equal(packA.disposed, true)
    assert.deepEqual(renderEnv.packSummary?.namespaces, ['b2'])
    assert.equal(renderEnv.fontIndex?.get('b'), 2)

    // Candidate pack whose glyphFontIndex or summary throws is disposed while packB stays active and undisposed.
    for (const which of ['glyphFontIndex', 'summary']) {
      const badMeta = {
        packFormat: 4,
        disposed: false,
        dispose() { this.disposed = true },
        glyphFontIndex: async () => { if (which === 'glyphFontIndex') throw new TypeError('bad chars'); return new Map() },
        summary: async () => { if (which === 'summary') throw new Error('bad summary'); return { namespaces: [], fonts: 0, bitmaps: 0, packFormat: 4, overlays: 0 } },
      }
      Pack.load = async () => badMeta
      await assert.rejects(() => loadResourcePack(new Blob([]), `Bad-${which}`))
      assert.equal(renderEnv.pack, packB)
      assert.equal(packB.disposed, false)
      assert.equal(badMeta.disposed, true)
    }

    // Candidate pack whose setPackFormat rejects before install is disposed.
    const badFmtPack = {
      packFormat: 6,
      disposed: false,
      dispose() { this.disposed = true },
      setPackFormat: async () => { throw new Error('bad overlay') },
    }
    Pack.load = async () => badFmtPack
    await assert.rejects(() => loadResourcePack(new Blob([]), 'BadFmt'), /bad overlay/)
    assert.equal(badFmtPack.disposed, true)

    // Rapid same-pack version change 1.16.5 (6) -> 1.14.4 (4, delayed glyphFontIndex) -> 1.13.2 (4) updates metadata to format 4.
    configureRenderer({ pack: null, version: '1.16.5' })
    let releaseGlyph1
    let glyphCalls = 0
    const rapidPack = {
      packFormat: 6,
      dispose() {},
      setPackFormat: async (fmt) => {
        const changed = rapidPack.packFormat !== fmt
        rapidPack.packFormat = fmt
        return changed
      },
      glyphFontIndex: () => {
        glyphCalls++
        if (glyphCalls === 2) return new Promise((r) => { releaseGlyph1 = () => r(new Map([['fmt', 40]])) })
        return Promise.resolve(new Map([['fmt', rapidPack.packFormat]]))
      },
      summary: async () => ({ namespaces: [`f${rapidPack.packFormat}`], fonts: 1, bitmaps: 0, packFormat: rapidPack.packFormat, overlays: 0 }),
    }
    Pack.load = async () => rapidPack
    await loadResourcePack(new Blob([]), 'Rapid')
    assert.equal(renderEnv.packSummary.packFormat, 6)
    configureRenderer({ version: '1.14.4' })
    await new Promise((r) => setTimeout(r, 10))
    configureRenderer({ version: '1.13.2' })
    await new Promise((r) => setTimeout(r, 10))
    releaseGlyph1()
    await new Promise((r) => setTimeout(r, 10))
    assert.equal(renderEnv.packSummary.packFormat, 4)
    assert.equal(renderEnv.fontIndex.get('fmt'), 4)
  } finally {
    Pack.load = prevLoad
    globalThis.fetch = prevFetch
    configureRenderer({ pack: prevPack, version: prevVersion })
  }
})

test('Crates blocks unsafe keys/numbers independently of schema, across sources, forms, and RawTab', async () => {
  const direct = new DirectSource('https://srv-a.example.com', 't')
  let directSent = 0
  direct.request = async () => { directSent++; return {} }
  await assert.rejects(() => direct.saveCrate('a', { x: Infinity }), RangeError)
  await assert.rejects(() => direct.saveAnimation('a', { x: 1e18 }), RangeError)
  assert.equal(directSent, 0)

  const relay = new RelaySource('https://relay.example.com', 'AbCdEf0123_-')
  let relaySent = 0
  relay.request = async () => { relaySent++; return {} }
  await assert.rejects(() => relay.saveCrate('a', { x: 9007199254740992 }), RangeError)
  await assert.rejects(() => relay.saveAnimation('a', { x: Number.NaN }), RangeError)
  assert.equal(relaySent, 0)

  const local = new LocalSource()
  await assert.rejects(() => local.saveCrate('a', { x: Infinity }), RangeError)
  await assert.rejects(() => local.saveAnimation('a', { x: 1e18 }), RangeError)

  const nestedUnsafe = JSON.parse('{"enabled":true,"obtain":"STATIC","permission":{"constructor":1},"extra":{"__proto__":1},"rewards":{"r":{"weight":1,"display-item":{"material":"stone"}}}}')
  const errs = validateCrate('alpha', nestedUnsafe, { schema: SCHEMA_JSON, builtinAnimations: [], knownAnimations: [], knownCrates: ['alpha'] })
  assert.ok(errs.some((p) => p.severity === 'ERROR' && p.path === 'extra.__proto__'))
  assert.ok(errs.some((p) => p.severity === 'ERROR' && p.path === 'permission.constructor'))
  const noSchemaErrs = validateCrate('alpha', { enabled: true, obtain: 'STATIC', display: { 'hide-radius': 1e18 } })
  assert.ok(noSchemaErrs.some((p) => p.severity === 'ERROR' && p.path === 'display.hide-radius'))
  const animErrs = validateAnimation('spin', { type: 'CSGO', bad: Infinity })
  assert.ok(animErrs.some((p) => p.severity === 'ERROR' && p.path === 'bad'))

  await withCratesEnv({}, async () => {
    let updated = { enabled: true, obtain: 'STATIC', display: { 'hide-radius': 5 } }
    const formEl = renderObjectForm({
      schema: SCHEMA_JSON,
      typeName: 'CrateDisplayConfig',
      value: updated.display,
      onlyKeys: ['hide-radius'],
      onChange: (next) => { updated = { ...updated, display: next } },
    })
    const numInput = formEl.find((el) => el.tagName === 'INPUT' && el.type === 'number')
    numInput.value = '1e18'
    numInput.dispatchEvent({ type: 'change', target: numInput })
    assert.equal(updated.display['hide-radius'], 5)

    const store = new EditorStore()
    store.setCrate('badnum', { enabled: true, obtain: 'STATIC', display: { 'hide-radius': 1e18 } }, { markDirty: false, recordUndo: false })
    store.select('crate', 'badnum')
    const rawTab = new RawTab({ store, getInfo: () => ({ readOnly: false }) })
    let rendered
    assert.doesNotThrow(() => { rendered = rawTab.render() })
    assert.match(rendered.allText(), /Could not format YAML/)
    rendered.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Apply YAML').click()
    assert.equal(store.crates.badnum.display['hide-radius'], 1e18, 'Apply YAML must not wipe doc when serialization failed')
  })
})

test('Crates debounces raw autosave while recovery banner is open, prompts on overlapping/missing-source restore, and keeps draft on quota failure', async () => {
  assert.notEqual(
    sourceFingerprint({ mode: 'direct', apiUrl: 'https://host.example/alpha' }),
    sourceFingerprint({ mode: 'direct', apiUrl: 'https://host.example/bravo' }),
  )
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, _opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['alpha'], animations: [] })
      if (url.endsWith('/crates/alpha')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, doc, storage }) => {
    const tmpStore = new EditorStore()
    tmpStore.setCrate('alpha', { enabled: true, obtain: 'STATIC', permission: 'recovered.old' }, { markDirty: true, recordUndo: false })
    writeDraft(tmpStore, 'direct:https://srv-a.example.com', 'tab-old', 1)

    await boot()
    // Switch to Raw YAML and type without dispatching beforeunload; wait past 300ms debounce.
    app.find((el) => el.getAttribute('role') === 'tab' && el.allText() === 'Raw YAML').click()
    const ta = app.find((el) => el.tagName === 'TEXTAREA')
    ta.value = 'enabled: true\nobtain: STATIC\npermission: fresh.raw\n'
    ta.dispatchEvent(new Event('input', { bubbles: true }))
    await new Promise((r) => setTimeout(r, 380))
    const ownSlot = [...storage.entries()].find(([k]) => k.startsWith('xc-editor-draft:') && !k.startsWith('xc-editor-draft:tab-old:'))
    assert.ok(ownSlot && ownSlot[1].includes('fresh.raw'), 'raw YAML must debounce-autosave while recovery banner is open')

    // Restore Draft overlaps with crate:alpha raw draft -> prompts; Cancel keeps fresh.raw.
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
    await Promise.resolve()
    assert.match(doc.body.allText(), /Replace Unsaved Changes/)
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
    await Promise.resolve()
    assert.match(app.find((el) => el.tagName === 'TEXTAREA').value, /fresh\.raw/)

    // Quota failure during restore migration keeps original foreign draft undismissed and retains banner.
    const origSet = globalThis.localStorage.setItem
    globalThis.localStorage.setItem = (k, v) => {
      if (k.startsWith('xc-editor-draft:') && !k.startsWith('xc-editor-draft:tab-old:')) {
        throw new DOMException('quota', 'QuotaExceededError')
      }
      return origSet.call(globalThis.localStorage, k, v)
    }
    try {
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Replace').click()
      await new Promise((r) => setTimeout(r, 15))
    } finally {
      globalThis.localStorage.setItem = origSet
    }
    assert.equal(storage.has(draftKeyFor('tab-old', 1)), true, 'quota failure must not remove original foreign draft')
    assert.ok(app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft'), 'banner must remain when migration fails')
  })

  // Missing draft.source while connected prompts source-mismatch confirmation.
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    initialDraft: {
      writer: 'legacy',
      rev: 1,
      crates: { alpha: { enabled: true, obtain: 'STATIC', permission: 'leg.perm' } },
      animations: {},
      dirty: ['crate:alpha'],
    },
    fetchHandler: async (url, _opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['alpha'], animations: [] })
      if (url.endsWith('/crates/alpha')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app, doc }) => {
    await boot()
    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
    await Promise.resolve()
    assert.match(doc.body.allText(), /Restore Draft from Different Source/)
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
  })
})

test('Crates active-pack refresh survives failed replacement, PackTab renders live metadata, and autosave banner surfaces quota failure', async () => {
  const prevLoad = Pack.load
  const prevOnMeta = renderEnv.onPackMetaChange
  try {
    configureRenderer({ pack: null, version: '1.14.4' })
    let releaseRefresh
    let curFmt = 4
    const livePack = {
      get packFormat() { return curFmt },
      dispose() {},
      glyphFontIndex: async () => new Map([['x', curFmt]]),
      summary: async () => ({ namespaces: ['live'], fonts: 1, bitmaps: 1, packFormat: curFmt, overlays: 0 }),
      setPackFormat: (fmt) => new Promise((r) => { releaseRefresh = () => { curFmt = fmt; r(true) } }),
    }
    Pack.load = async () => livePack
    let metaNotified = 0
    renderEnv.onPackMetaChange = () => { metaNotified++ }
    await withCratesEnv({}, async () => {
      const packTab = new PackTab({ onUpdate() {}, onToast() {}, reloadServerPack: async () => null, hasServer: () => false })
      const view = packTab.render()
      const fileInput = view.find((el) => el.tagName === 'INPUT' && el.type === 'file')
      fileInput.files = [{ name: 'live.zip' }]
      fileInput.dispatchEvent(new Event('change', { bubbles: true }))
      await new Promise((r) => setTimeout(r, 15))
      assert.equal(packTab.packStatus, '')
      assert.match(packTab.render().allText(), /pack_format 4/)

      // Switch version and fail a replacement download while the active pack's refresh is in flight.
      configureRenderer({ version: '1.21.11' })
      bumpPackGen()
      Pack.load = async () => { throw new Error('broken replacement') }
      await assert.rejects(() => loadResourcePack(new Blob([]), 'broken.zip'), /broken replacement/)
      releaseRefresh()
      await new Promise((r) => setTimeout(r, 15))
      assert.equal(metaNotified, 1)
      assert.equal(renderEnv.packSummary?.packFormat, renderEnv.assets.packFormat)
      assert.match(packTab.render().allText(), new RegExp(`pack_format ${renderEnv.assets.packFormat}`))
    })
  } finally {
    Pack.load = prevLoad
    renderEnv.onPackMetaChange = prevOnMeta
    configureRenderer({ pack: null })
  }

  // Routine autosave failure under quota shows deduplicated warning banner, preserves older draft, and clears on recovery.
  await withCratesEnv({
    hash: '#api=https://srv-a.example.com&token=ta',
    fetchHandler: async (url, _opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'A', owner: 'a', crates: ['alpha'], animations: [] })
      if (url.endsWith('/crates/alpha')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
      return jsonRes({ registries: {}, glyphs: [], items: {} })
    },
  }, async ({ app }) => {
    await boot()
    app.find((el) => el.getAttribute('role') === 'tab' && el.allText() === 'Raw YAML').click()
    const ta = app.find((el) => el.tagName === 'TEXTAREA')
    ta.value = 'enabled: true\nobtain: STATIC\npermission: v1\n'
    ta.dispatchEvent(new Event('input', { bubbles: true }))
    await new Promise((r) => setTimeout(r, 360))
    assert.match(readDraft()?.rawDrafts?.['crate:alpha'] ?? '', /permission: v1/)

    const origSet = globalThis.localStorage.setItem
    globalThis.localStorage.setItem = () => { throw new DOMException('quota', 'QuotaExceededError') }
    try {
      ta.value = 'enabled: true\nobtain: STATIC\npermission: v2\n'
      ta.dispatchEvent(new Event('input', { bubbles: true }))
      await new Promise((r) => setTimeout(r, 360))
      ta.value = 'enabled: true\nobtain: STATIC\npermission: v3\n'
      ta.dispatchEvent(new Event('input', { bubbles: true }))
      await new Promise((r) => setTimeout(r, 360))
      const banners = app.findAll((n) => n.classList.contains('banner') && n.allText().includes('Autosave paused'))
      assert.equal(banners.length, 1, 'autosave warning must be deduplicated')
      assert.match(readDraft()?.rawDrafts?.['crate:alpha'] ?? '', /permission: v1/)
    } finally {
      globalThis.localStorage.setItem = origSet
    }
    ta.value = 'enabled: true\nobtain: STATIC\npermission: v4\n'
    ta.dispatchEvent(new Event('input', { bubbles: true }))
    await new Promise((r) => setTimeout(r, 360))
    assert.doesNotMatch(app.allText(), /Autosave paused/)
    assert.match(readDraft()?.rawDrafts?.['crate:alpha'] ?? '', /permission: v4/)
  })
})

test('Crates DirectSource and RelaySource reject unsafe JSON numbers when loading documents', async () => {
  const prevFetch = globalThis.fetch
  globalThis.fetch = async (url) => ({
    ok: true,
    status: 200,
    text: async () => (String(url).includes('/crates/') ? '{"crate":{"x":1e-400}}' : '{"animation":{"x":1e-400}}'),
  })
  try {
    const direct = new DirectSource('https://srv.example.com', 'tok')
    await assert.rejects(() => direct.loadCrate('a'), RangeError)
    await assert.rejects(() => direct.loadAnimation('b'), RangeError)
  } finally {
    globalThis.fetch = prevFetch
  }

  const relay = new RelaySource('https://relay.example.com', 'AbCdEf0123_-')
  relay.credsPromise = Promise.resolve({ session: 's1', key: {} })
  relay._send = async ({ path }) => ({
    status: 200,
    type: 'application/json',
    nullBody: false,
    body: new TextEncoder().encode(path.includes('/crates/') ? '{"crate":{"x":1e-400}}' : '{"animation":{"x":1e-400}}'),
  })
  await assert.rejects(() => relay.loadCrate('a'), RangeError)
  await assert.rejects(() => relay.loadAnimation('b'), RangeError)
})

test('Crates retains pack metadata on version refresh error, guards PackTab status against superseded reloads, and reports manual no-pack', async () => {
  const prevPack = renderEnv.pack
  const prevVersion = renderEnv.version
  const prevOnChange = renderEnv.onPackMetaChange
  const prevOnError = renderEnv.onPackMetaError
  const prevLoad = Pack.load
  try {
    // 1. Failed version-switch metadata refresh retains old fontIndex/packSummary and calls onPackMetaError (and fallback onPackMetaChange).
    const initialIdx = new Map([['A', 'minecraft:default']])
    const initialSum = { namespaces: ['minecraft'], fonts: 1, bitmaps: 1, packFormat: 32, overlays: 1 }
    let fail = false
    const fakePack = {
      packFormat: 32,
      dispose() {},
      setPackFormat: async (fmt) => {
        fakePack.packFormat = fmt
        return true
      },
      glyphFontIndex: () => {
        if (fail) throw new Error('bad overlay')
        return new Map([['B', 'minecraft:default']])
      },
      summary: async () => ({ namespaces: ['minecraft'], fonts: 1, bitmaps: 2, packFormat: fakePack.packFormat, overlays: 1 }),
    }
    configureRenderer({ pack: fakePack, version: '1.20.6' })
    renderEnv.fontIndex = initialIdx
    renderEnv.packSummary = initialSum
    fail = true
    const errors = []
    renderEnv.onPackMetaError = (err) => errors.push(err.message)
    configureRenderer({ version: '1.21.11' })
    await new Promise((r) => setTimeout(r, 10))
    assert.deepEqual(errors, ['bad overlay'])
    assert.equal(renderEnv.fontIndex, initialIdx)
    assert.equal(renderEnv.packSummary, initialSum)

    // Fallback to onPackMetaChange when onPackMetaError is unset.
    renderEnv.onPackMetaError = null
    let fallbackCalls = 0
    renderEnv.onPackMetaChange = () => { fallbackCalls++ }
    configureRenderer({ version: '1.20.6' })
    await new Promise((r) => setTimeout(r, 10))
    assert.equal(fallbackCalls, 1)
    assert.equal(renderEnv.fontIndex, initialIdx)

    // 2. loadServerPack returns 'No pack loaded.' for manual=true when server advertises no pack, null for manual=false.
    assert.equal(await loadServerPack({}, {}, { isCurrent: () => true, manual: false }), null)
    assert.equal(await loadServerPack({}, {}, { isCurrent: () => true, manual: true }), 'No pack loaded.')

    // 3. Superseded manual "Load from server" resolving null must not wipe "Clear pack" status.
    await withCratesEnv({}, async () => {
      renderEnv.pack = fakePack
      let resolveReload
      const tab = new PackTab({
        onUpdate() {},
        onToast() {},
        reloadServerPack: () => new Promise((r) => { resolveReload = r }),
        hasServer: () => true,
      })
      const view = tab.render()
      const loadBtn = view.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Load from server')
      const clearBtn = view.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Clear pack')
      const reloadP = loadBtn.click()
      assert.equal(tab.packStatus, 'Fetching pack from server…')
      clearBtn.click()
      assert.equal(tab.packStatus, 'Cleared resource pack.')
      resolveReload(null)
      await reloadP
      assert.equal(tab.packStatus, 'Cleared resource pack.')
    })

    // 4. Automatic server-pack load clears stale packTab.packStatus on completion.
    let resolveAutoPack
    Pack.load = () => new Promise((r) => {
      resolveAutoPack = () => r({
        packFormat: 64,
        dispose() {},
        setPackFormat: async () => false,
        glyphFontIndex: () => new Map(),
        summary: async () => ({ namespaces: ['nexo'], fonts: 1, bitmaps: 3, packFormat: 64, overlays: 0 }),
      })
    })
    await withCratesEnv({
      hash: '#api=https://srv-pack.example.com&token=t',
      fetchHandler: async (url, _opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', pack: true, crates: [], animations: [] })
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        if (url.endsWith('/pack')) return { ok: true, status: 200, blob: async () => new Blob([1, 2]), arrayBuffer: async () => new ArrayBuffer(2) }
        return jsonRes({})
      },
    }, async ({ app }) => {
      await boot()
      const packNav = app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('Pack'))
      packNav.click()
      // Trigger a bad URL error while the initial automatic pack load is still pending.
      const urlInput = app.find((n) => n.getAttribute?.('data-field-key') === 'pack.url')
      urlInput.value = 'javascript:alert(1)'
      urlInput.dispatchEvent(new Event('input', { bubbles: true }))
      app.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Download URL').click()
      assert.match(app.allText(), /http/i)
      // Wait for Pack.load to be called and resolve the automatic server pack load.
      await new Promise((r) => setTimeout(r, 15))
      assert.equal(typeof resolveAutoPack, 'function')
      resolveAutoPack()
      await new Promise((r) => setTimeout(r, 15))
      assert.match(app.allText(), /3 bitmap providers/)
      assert.doesNotMatch(app.allText(), /javascript/i)
    })
  } finally {
    Pack.load = prevLoad
    renderEnv.onPackMetaChange = prevOnChange
    renderEnv.onPackMetaError = prevOnError
    configureRenderer({ pack: prevPack, version: prevVersion ?? '1.21.4' })
  }
})

test('Crates reservations, destination-collision confirmation, standalone export failure, and pack/input guards', async (t) => {
  await t.test('reserves failed-to-load server IDs, requires confirmation on save, and clears reservation only on remote delete', async () => {
    const puts = []
    let deletes = 0
    let shared = false
    await withCratesEnv({
      hash: '#api=https://srv-partial.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', shared, crates: ['home', 'shop'], animations: ['spin'] })
        if (url.endsWith('/crates/home') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC' } })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ error: 'boom' }, 500)
        if (url.endsWith('/animations/spin') && (!opts?.method || opts.method === 'GET')) return jsonRes({ error: 'boom' }, 500)
        if (opts?.method === 'PUT') { puts.push(url); return jsonRes({ problems: [], reloaded: false }) }
        if (opts?.method === 'DELETE') { deletes++; return jsonRes({ ok: true }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc }) => {
      const body = doc.body
      await boot()
      app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('+ New')).click()
      await Promise.resolve()
      const modalInput = body.find((n) => n.tagName === 'INPUT' && n.classList.contains('modal-input'))
      modalInput.value = 'shop'
      modalInput.dispatchEvent(new Event('input', { bubbles: true }))
      body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Create').click()
      assert.match(body.allText(), /exists on the server but failed to load/)
      body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Cancel').click()
      await Promise.resolve()

      let fileInput = null
      const origCreate = doc.createElement.bind(doc)
      doc.createElement = (tag) => {
        const node = origCreate(tag)
        if (tag === 'input') { fileInput = node; node.click = () => {} }
        return node
      }
      try {
        app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('Import')).click()
        fileInput.files = [{ name: 'shop.yml', text: async () => 'enabled: true\nobtain: STATIC\n' }]
        await fileInput.onchange()
      } finally {
        doc.createElement = origCreate
      }
      // Save requires confirmation; Cancel sends no PUT.
      app.find((n) => n.tagName === 'BUTTON' && n.allText().startsWith('Save')).click()
      await Promise.resolve()
      assert.match(body.allText(), /Overwrite unloaded crate 'shop'\?/)
      body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Cancel').click()
      await Promise.resolve()
      assert.equal(puts.length, 0)

      // Remote deletion clears the unloaded reservation so 'shop' can be created afterward.
      app.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Delete').click()
      await Promise.resolve()
      body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Delete Crate').click()
      await new Promise((r) => setTimeout(r, 15))
      assert.equal(deletes, 1)

      app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('+ New')).click()
      await Promise.resolve()
      const modalInput2 = body.find((n) => n.tagName === 'INPUT' && n.classList.contains('modal-input'))
      modalInput2.value = 'shop'
      modalInput2.dispatchEvent(new Event('input', { bubbles: true }))
      body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Create').click()
      await Promise.resolve()
      assert.doesNotMatch(body.allText(), /exists on the server but failed to load/)

      // AnimationsTab also blocks reserved unloaded IDs.
      const animTab = new AnimationsTab({
        schema: SCHEMA_JSON,
        store: new EditorStore(),
        getInfo: () => ({}),
        isReservedId: (k, id) => k === 'animation' && id === 'spin',
      })
      const createAnimP = animTab.createAnimation()
      await Promise.resolve()
      const aInput = body.find((n) => n.tagName === 'INPUT' && n.classList.contains('modal-input'))
      aInput.value = 'spin'
      aInput.dispatchEvent(new Event('input', { bubbles: true }))
      body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Create').click()
      assert.match(body.allText(), /exists on the server but failed to load/)
      body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Cancel').click()
      await createAnimP
    })
  })

  await t.test('Keep Dirty Edits transfer and import over loaded destination require overwrite confirmation (persisting across draft)', async () => {
    const puts = []
    let held = false
    await withCratesEnv({
      hash: '#api=https://srv-a.example.com&token=ta',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url === 'https://srv-a.example.com/v1/info') return jsonRes({ plugin: 'A', owner: 'a', crates: ['shop'], animations: [] })
        if (url === 'https://srv-a.example.com/v1/crates/shop' && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'a.orig' } })
        if (url === 'https://srv-b.example.com/v1/info') return jsonRes({ plugin: 'B', owner: 'b', crates: ['shop', 'clean'], animations: [] })
        if (url === 'https://srv-b.example.com/v1/crates/shop' && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'b.orig' } })
        if (url === 'https://srv-b.example.com/v1/crates/clean' && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'b.clean' } })
        if (opts?.method === 'PUT') { puts.push(url); return jsonRes({ problems: [], held, id: held ? 3 : null, reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'a.edited'
      perm.dispatchEvent(new Event('change', { bubbles: true }))

      // Transfer to server B with Keep Dirty Edits -> 'shop' collides with B's loaded 'shop'.
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Load Link').click()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Keep Dirty Edits').click()
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'INPUT' && el.placeholder.includes('crate.xali.to')).value = '#api=https://srv-b.example.com&token=tb'
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Connect').click()
      await new Promise((r) => setTimeout(r, 30))

      // Ctrl+S prompts Overwrite crate 'shop'?
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      assert.match(doc.body.allText(), /transferred from another server/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      await Promise.resolve()
      assert.equal(puts.length, 0)

      // Held save preserves overwrite confirmation; non-held save clears it.
      held = true
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 15))
      assert.equal(puts.length, 1)

      held = false
      const perm2 = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm2.value = 'a.edited2'
      perm2.dispatchEvent(new Event('change', { bubbles: true }))
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 15))
      assert.equal(puts.length, 2)

      // Importing clean.yml over a clean loaded crate on B also requires overwrite confirmation on save.
      let fileInput = null
      const origCreate = doc.createElement.bind(doc)
      doc.createElement = (tag) => {
        const node = origCreate(tag)
        if (tag === 'input') { fileInput = node; node.click = () => {} }
        return node
      }
      try {
        app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('Import')).click()
        fileInput.files = [{ name: 'clean.yml', text: async () => 'enabled: true\nobtain: STATIC\npermission: imported\n' }]
        await fileInput.onchange()
      } finally {
        doc.createElement = origCreate
      }
      // Draft persists overwriteReasons.
      await new Promise((r) => setTimeout(r, 340))
      assert.equal(readDraft()?.overwriteReasons?.['crate:clean'], 'imported from a local file')

      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'clean'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(puts.length, 2)
    })
  })

  await t.test('failed standalone downloadYaml preserves dirty state and recovery draft', async () => {
    const prevCreateObjUrl = URL.createObjectURL
    await withCratesEnv({ hash: '' }, async ({ app }) => {
      try {
        await boot()
        app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('+ New')).click()
        await Promise.resolve()
        const modalInput = app.ownerDocument ? app.ownerDocument.body.find((n) => n.classList?.contains('modal-input')) : null
        const input = modalInput ?? globalThis.document.body.find((n) => n.tagName === 'INPUT' && n.classList.contains('modal-input'))
        input.value = 'solo'
        globalThis.document.body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Create').click()
        await new Promise((r) => setTimeout(r, 340))
        assert.ok(readDraft()?.crates?.solo, 'draft must be persisted before export')

        URL.createObjectURL = () => { throw new Error('blob fail') }
        app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('Export .yml')).click()
        await new Promise((r) => setTimeout(r, 20))
        assert.match(app.allText(), /Export failed: blob fail/)
        assert.ok(readDraft()?.crates?.solo, 'failed standalone export must preserve recovery draft')
      } finally {
        URL.createObjectURL = prevCreateObjUrl
      }
    })
  })

  await t.test('configureRenderer recreates renderEnv.text after delayed setPackFormat and loadServerPack skips bumpPackGen when no pack', async () => {
    const prevPack = renderEnv.pack
    const prevVersion = renderEnv.version
    const prevLoad = Pack.load
    try {
      let fmt = 32
      let releaseFmt
      const fakePack = {
        get packFormat() { return fmt },
        fontProviders: new Map([['minecraft:default', []]]),
        dispose() {},
        font: async () => ({ glyphs: new Map(), spaces: new Map([['x', fmt]]), loadLate: async () => {}, advance: (c) => (c === 'x' ? fmt : null) }),
        glyphFontIndex: () => new Map(),
        summary: async () => ({ namespaces: ['minecraft'], fonts: 1, bitmaps: 0, packFormat: fmt, overlays: 0 }),
        setPackFormat: (next) => new Promise((r) => { releaseFmt = () => { const ch = next !== fmt; fmt = next; r(ch) } }),
      }
      configureRenderer({ pack: fakePack, version: '1.20.6' })
      const textBefore = renderEnv.text
      configureRenderer({ version: '1.21.11' })
      assert.equal((await renderEnv.text.fonts('minecraft:default'))[0].advance('x'), 32)
      releaseFmt()
      await new Promise((r) => setTimeout(r, 10))
      assert.notEqual(renderEnv.text, textBefore)
      assert.equal((await renderEnv.text.fonts('minecraft:default'))[0].advance('x'), 75)

      let releaseLocal
      const localPack = { packFormat: 75, dispose() {}, setPackFormat: async () => false, glyphFontIndex: () => new Map(), summary: async () => ({ namespaces: ['local'], fonts: 0, bitmaps: 0, packFormat: 75, overlays: 0 }) }
      Pack.load = () => new Promise((r) => { releaseLocal = () => r(localPack) })
      const localP = loadResourcePack(new Blob([1]), 'local.zip')
      assert.equal(await loadServerPack({}, {}, { isCurrent: () => true, manual: true }), 'No pack loaded.')
      releaseLocal()
      assert.equal(await localP, localPack)
    } finally {
      Pack.load = prevLoad
      configureRenderer({ pack: prevPack, version: prevVersion ?? '1.21.4' })
    }
  })

  await t.test('renderObjectForm numeric onChange reverts to data-initial-value on validity.badInput', async () => {
    await withCratesEnv({}, async () => {
      const schema = {
        types: {
          T: {
            fields: [
              { key: 'opt', type: { kind: 'int' }, nullable: true },
              { key: 'req', type: { kind: 'int' }, nullable: false, default: 1 },
            ],
          },
        },
      }
      let cur = { opt: 7, req: 9 }
      const form = renderObjectForm({ schema, typeName: 'T', value: cur, onChange: (next) => { cur = next } })
      const inputs = form.findAll((n) => n.tagName === 'INPUT' && n.type === 'number')
      inputs[0].setAttribute('data-initial-value', '7')
      inputs[0].validity = { badInput: true }
      inputs[0].value = ''
      inputs[0].dispatchEvent(new Event('change', { bubbles: true }))
      assert.equal(cur.opt, 7)
      assert.equal(inputs[0].value, '7')

      inputs[1].setAttribute('data-initial-value', '9')
      inputs[1].validity = { badInput: true }
      inputs[1].value = ''
      inputs[1].dispatchEvent(new Event('change', { bubbles: true }))
      assert.equal(cur.req, 9)
      assert.equal(inputs[1].value, '9')
    })
  })
})

test('Crates local-delete recreate guard, raw-revert cleanup, and in-flight save vs import epoch', async (t) => {
  await t.test('local-only delete followed by + New of same ID requires overwrite confirmation on save', async () => {
    const puts = []
    let ipVerified = false
    await withCratesEnv({
      hash: '#api=https://srv-loc.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', ipVerified, crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC' } })
        if (opts?.method === 'PUT') { puts.push(url); return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      app.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Delete').click()
      await Promise.resolve()
      doc.body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Remove Locally').click()
      await new Promise((r) => setTimeout(r, 15))

      app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('+ New')).click()
      await Promise.resolve()
      const inp = doc.body.find((n) => n.tagName === 'INPUT' && n.classList.contains('modal-input'))
      inp.value = 'shop'
      inp.dispatchEvent(new Event('input', { bubbles: true }))
      doc.body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Create').click()
      await Promise.resolve()

      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      assert.match(doc.body.allText(), /existing file remains on the server/)
      doc.body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Cancel').click()
      assert.equal(puts.length, 0)
    })
  })

  await t.test('reverting a transferred raw-only draft clears stale overwriteConfirmDocs', async () => {
    const puts = []
    await withCratesEnv({
      hash: '#api=https://srv-a.example.com&token=ta',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url === 'https://srv-a.example.com/v1/info') return jsonRes({ plugin: 'A', owner: 'a', crates: ['vip'], animations: [] })
        if (url === 'https://srv-a.example.com/v1/crates/vip') return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'a.orig' } })
        if (url === 'https://srv-b.example.com/v1/info') return jsonRes({ plugin: 'B', owner: 'b', crates: ['vip'], animations: [] })
        if (url === 'https://srv-b.example.com/v1/crates/vip' && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'b.orig' } })
        if (opts?.method === 'PUT') { puts.push(url); return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      app.find((n) => n.getAttribute?.('role') === 'tab' && n.allText() === 'Raw YAML').click()
      const ta = app.find((n) => n.tagName === 'TEXTAREA')
      ta.value = 'enabled: true\nobtain: STATIC\npermission: a.raw\n'
      ta.dispatchEvent(new Event('input', { bubbles: true }))

      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Load Link').click()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Keep Dirty Edits').click()
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'INPUT' && el.placeholder.includes('crate.xali.to')).value = '#api=https://srv-b.example.com&token=tb'
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Connect').click()
      await new Promise((r) => setTimeout(r, 30))

      // Revert drops the transferred raw draft back to server B's clean baseline.
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Revert').click()
      await Promise.resolve()

      // Editing server B's own vip and saving must NOT show a stale transfer overwrite modal.
      app.find((n) => n.getAttribute?.('role') === 'tab' && n.allText().includes('Crates')).click()
      const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'b.edited'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(puts.length, 1)
    })
  })

  await t.test('an in-flight save completing after an import does not clear the newly imported overwrite guard', async () => {
    let releaseFirstPut = null
    let putCount = 0
    await withCratesEnv({
      hash: '#api=https://srv-race.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'R', owner: 'r', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'v0' } })
        if (opts?.method === 'PUT') {
          putCount++
          if (putCount === 1) return new Promise((r) => { releaseFirstPut = () => r(jsonRes({ problems: [], reloaded: false })) })
          return jsonRes({ problems: [], reloaded: false })
        }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'v1'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 10))
      assert.equal(typeof releaseFirstPut, 'function')

      // Import shop.yml while PUT #1 is still in flight.
      let fileInput = null
      const origCreate = doc.createElement.bind(doc)
      doc.createElement = (tag) => {
        const node = origCreate(tag)
        if (tag === 'input') { fileInput = node; node.click = () => {} }
        return node
      }
      try {
        app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('Import')).click()
        fileInput.files = [{ name: 'shop.yml', text: async () => 'enabled: true\nobtain: STATIC\npermission: imported\n' }]
        const impP = fileInput.onchange()
        await Promise.resolve()
        doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Replace').click()
        await impP
      } finally {
        doc.createElement = origCreate
      }

      // Now PUT #1 completes; it must NOT clear the newly imported overwrite guard.
      releaseFirstPut()
      await new Promise((r) => setTimeout(r, 20))

      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(putCount, 1)
    })
  })
})

test('Crates overwrite guard across Undo/Redo, held saves, local delete, and raw-draft discard/converge', async (t) => {
  const importCrate = async (app, doc, name, yaml, replace = false) => {
    let fileInput = null
    const origCreate = doc.createElement.bind(doc)
    doc.createElement = (tag) => {
      const node = origCreate(tag)
      if (tag === 'input') { fileInput = node; node.click = () => {} }
      return node
    }
    try {
      app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('Import')).click()
      fileInput.files = [{ name, text: async () => yaml }]
      const impP = fileInput.onchange()
      await Promise.resolve()
      if (replace) doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Replace').click()
      await impP
    } finally {
      doc.createElement = origCreate
    }
  }

  await t.test('Import -> Undo -> Redo -> Save still requires overwrite confirmation', async () => {
    let putCount = 0
    await withCratesEnv({
      hash: '#api=https://srv-ur.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'b.orig' } })
        if (opts?.method === 'PUT') { putCount++; return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: foreign.imported\n')
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 'y', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(putCount, 0)
    })
  })

  await t.test('Remove Locally undo restores baseline cleanly and preserves imported overwrite guard', async () => {
    let putCount = 0
    await withCratesEnv({
      hash: '#api=https://srv-ldu.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', ipVerified: false, crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'b.orig' } })
        if (opts?.method === 'PUT') { putCount++; return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      // Remove Locally -> + New 'shop' -> Undo -> Undo -> edit -> Save (no stale overwrite modal).
      app.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Delete').click()
      await Promise.resolve()
      doc.body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Remove Locally').click()
      await new Promise((r) => setTimeout(r, 15))
      app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('+ New')).click()
      await Promise.resolve()
      const inp = doc.body.find((n) => n.tagName === 'INPUT' && n.classList.contains('modal-input'))
      inp.value = 'shop'
      inp.dispatchEvent(new Event('input', { bubbles: true }))
      doc.body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Create').click()
      await Promise.resolve()
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()
      const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'b.edited'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(putCount, 1)

      // Import -> Remove Locally -> Undo -> Save must still prompt Overwrite.
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: foreign.imp\n')
      app.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Delete').click()
      await Promise.resolve()
      doc.body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Remove Locally').click()
      await new Promise((r) => setTimeout(r, 15))
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(putCount, 1)
    })
  })

  await t.test('held save followed by Raw Revert or Edit + Undo retains overwrite guard', async () => {
    let held = true
    let putCount = 0
    await withCratesEnv({
      hash: '#api=https://srv-held.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', ipVerified: !held, crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'b.orig' } })
        if (opts?.method === 'PUT') { putCount++; return jsonRes({ held, reason: held ? 'approval' : undefined, problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: foreign.held\n')
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(putCount, 1)

      // Raw edit + Revert against the held snapshot must not clear overwriteConfirmDocs.
      app.find((n) => n.getAttribute?.('role') === 'tab' && n.allText() === 'Raw YAML').click()
      const ta = app.find((n) => n.tagName === 'TEXTAREA')
      ta.value = 'enabled: true\nobtain: STATIC\npermission: temp.raw\n'
      ta.dispatchEvent(new Event('input', { bubbles: true }))
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Revert').click()
      await Promise.resolve()

      // Field edit + Undo against the held snapshot must also keep overwriteConfirmDocs.
      app.find((n) => n.getAttribute?.('role') === 'tab' && n.allText().includes('Crates')).click()
      const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'temp.field'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()

      held = false
      const perm2 = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm2.value = 'foreign.held.2'
      perm2.dispatchEvent(new Event('change', { bubbles: true }))
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(putCount, 1)
    })
  })

  await t.test('discarding or baseline-converging a transferred raw-only draft clears stale overwriteConfirmDocs', async () => {
    const runTransfer = async (resolveAction) => {
      const puts = []
      await withCratesEnv({
        hash: '#api=https://srv-ta.example.com&token=ta',
        fetchHandler: async (url, opts, jsonRes) => {
          if (url === 'https://srv-ta.example.com/v1/info') return jsonRes({ plugin: 'A', owner: 'a', crates: ['vip'], animations: [] })
          if (url === 'https://srv-ta.example.com/v1/crates/vip') return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'a.orig' } })
          if (url === 'https://srv-tb.example.com/v1/info') return jsonRes({ plugin: 'B', owner: 'b', crates: ['vip'], animations: [] })
          if (url === 'https://srv-tb.example.com/v1/crates/vip' && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'b.orig' } })
          if (opts?.method === 'PUT') { puts.push(url); return jsonRes({ problems: [], reloaded: false }) }
          if (url.endsWith('/registries')) return jsonRes({})
          if (url.endsWith('/glyphs')) return jsonRes([])
          return jsonRes({})
        },
      }, async ({ app, doc, win }) => {
        await boot()
        app.find((n) => n.getAttribute?.('role') === 'tab' && n.allText() === 'Raw YAML').click()
        const ta = app.find((n) => n.tagName === 'TEXTAREA')
        ta.value = 'enabled: true\nobtain: STATIC\npermission: a.raw\n'
        ta.dispatchEvent(new Event('input', { bubbles: true }))
        app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Load Link').click()
        doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Keep Dirty Edits').click()
        await Promise.resolve()
        doc.body.find((el) => el.tagName === 'INPUT' && el.placeholder.includes('crate.xali.to')).value = '#api=https://srv-tb.example.com&token=tb'
        doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Connect').click()
        await new Promise((r) => setTimeout(r, 30))

        await resolveAction(app, doc)
        const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
        perm.value = 'b.edited'
        perm.dispatchEvent(new Event('change', { bubbles: true }))
        doc.activeElement = doc.body
        win.dispatch('keydown', { key: 's', ctrlKey: true })
        await new Promise((r) => setTimeout(r, 20))
        assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
        assert.equal(puts.length, 1)
      })
    }

    await runTransfer(async (app, doc) => {
      app.find((n) => n.getAttribute?.('role') === 'tab' && n.allText().includes('Crates')).click()
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Discard Drafts').click()
      await Promise.resolve()
    })
    await runTransfer(async (app) => {
      const ta = app.find((n) => n.tagName === 'TEXTAREA')
      ta.value = 'enabled: true\nobtain: STATIC\npermission: b.orig\n'
      ta.dispatchEvent(new Event('input', { bubbles: true }))
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Apply YAML').click()
      await Promise.resolve()
      app.find((n) => n.getAttribute?.('role') === 'tab' && n.allText().includes('Crates')).click()
      await Promise.resolve()
    })
  })
})

test('Crates store-dirty convergence, confirmed save epochs, and draft-restore overwrite provenance', async (t) => {
  const importCrate = async (app, doc, name, yaml, replace = false) => {
    let fileInput = null
    const origCreate = doc.createElement.bind(doc)
    doc.createElement = (tag) => {
      const node = origCreate(tag)
      if (tag === 'input') { fileInput = node; node.click = () => {} }
      return node
    }
    try {
      app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('Import')).click()
      fileInput.files = [{ name, text: async () => yaml }]
      const impP = fileInput.onchange()
      await Promise.resolve()
      if (replace) doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Replace').click()
      await impP
    } finally {
      doc.createElement = origCreate
    }
  }

  await t.test('store-dirty convergence via Form, Raw Apply YAML, and identical import clears guard and Undo restores it', async () => {
    let putCount = 0
    await withCratesEnv({
      hash: '#api=https://srv-conv.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') { putCount++; return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      // Import foreign -> converge via Form back to 'orig' -> edit to 'native.v2' -> Save (no Overwrite modal).
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: foreign\n')
      let perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'orig'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'native.v2'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(putCount, 1)

      // Import foreign -> converge via Raw Apply YAML back to 'native.v2' -> Undo restores Overwrite -> Redo clears it.
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: foreign.2\n')
      app.find((n) => n.getAttribute?.('role') === 'tab' && n.allText() === 'Raw YAML').click()
      const ta = app.find((n) => n.tagName === 'TEXTAREA')
      ta.value = 'enabled: true\nobtain: STATIC\npermission: native.v2\n'
      ta.dispatchEvent(new Event('input', { bubbles: true }))
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Apply YAML').click()
      await Promise.resolve()
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(putCount, 1)

      win.dispatch('keydown', { key: 'y', ctrlKey: true })
      await Promise.resolve()
      // Import identical to current server baseline ('native.v2') must not arm guard either.
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: native.v2\n')
      app.find((n) => n.getAttribute?.('role') === 'tab' && n.allText().includes('Crates')).click()
      perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'native.v3'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(putCount, 2)
    })
  })

  await t.test('confirmed non-held save prevents pre-save Undo -> Redo from re-arming overwriteConfirmDocs', async () => {
    let putCount = 0
    await withCratesEnv({
      hash: '#api=https://srv-epoch.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') { putCount++; return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: v1\n')
      const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'v2'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(putCount, 1)

      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 'y', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(putCount, 2)
    })
  })

  await t.test('same-source draft restore clears overwritten import guard, and reverted/undone foreign raw restore keeps native edit untainted', async () => {
    const urlA = 'https://srv-dr1.example.com'
    let putCount = 0
    await withCratesEnv({
      hash: `#api=${urlA}&token=t`,
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') { putCount++; return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win, storage }) => {
      storage.set('xc-editor-draft', JSON.stringify({
        source: sourceFingerprint(new DirectSource(urlA, 't')),
        crates: { shop: { enabled: true, obtain: 'STATIC', permission: 'draft.same' } },
        animations: {},
        dirty: ['crate:shop'],
        overwriteReasons: {},
        at: Date.now(),
      }))
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: foreign.imp\n')
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Replace').click()
      await Promise.resolve()
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(putCount, 1)
    })

    const runForeignRaw = async (applyFirst) => {
      let puts = 0
      await withCratesEnv({
        hash: '#api=https://srv-dr2.example.com&token=t',
        fetchHandler: async (url, opts, jsonRes) => {
          if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
          if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
          if (opts?.method === 'PUT') { puts++; return jsonRes({ problems: [], reloaded: false }) }
          if (url.endsWith('/registries')) return jsonRes({})
          if (url.endsWith('/glyphs')) return jsonRes([])
          return jsonRes({})
        },
      }, async ({ app, doc, win, storage }) => {
        storage.set('xc-editor-draft', JSON.stringify({
          source: 'local',
          crates: {},
          animations: {},
          dirty: [],
          rawDrafts: { 'crate:shop': 'enabled: true\nobtain: STATIC\npermission: foreign.raw\n' },
          at: Date.now(),
        }))
        await boot()
        const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
        perm.value = 'native.edit'
        perm.dispatchEvent(new Event('change', { bubbles: true }))
        app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
        await Promise.resolve()
        doc.body.findAll((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').at(-1).click()
        await Promise.resolve()
        if (applyFirst) {
          app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Apply YAML').click()
          await Promise.resolve()
          doc.activeElement = doc.body
          win.dispatch('keydown', { key: 's', ctrlKey: true })
          await Promise.resolve()
          assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
          doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
          assert.equal(puts, 0)
          win.dispatch('keydown', { key: 'z', ctrlKey: true })
          await Promise.resolve()
        } else {
          app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Revert').click()
          await Promise.resolve()
        }
        doc.activeElement = doc.body
        win.dispatch('keydown', { key: 's', ctrlKey: true })
        await new Promise((r) => setTimeout(r, 20))
        assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
        assert.equal(puts, 1)
      })
    }
    await runForeignRaw(false)
    await runForeignRaw(true)
  })
})

test('Crates raw-draft provenance on transfer/restore and concurrent Undo during in-flight confirmed save', async (t) => {
  const importCrate = async (app, doc, name, yaml) => {
    let fileInput = null
    const origCreate = doc.createElement.bind(doc)
    doc.createElement = (tag) => {
      const node = origCreate(tag)
      if (tag === 'input') { fileInput = node; node.click = () => {} }
      return node
    }
    try {
      app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('Import')).click()
      fileInput.files = [{ name, text: async () => yaml }]
      await fileInput.onchange()
    } finally {
      doc.createElement = origCreate
    }
  }

  await t.test('transferred raw-only draft preserves overwrite guard across Apply YAML -> Undo -> Redo', async () => {
    let puts = 0
    await withCratesEnv({
      hash: '#api=https://srv-r31a.example.com&token=ta',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url === 'https://srv-r31a.example.com/v1/info') return jsonRes({ plugin: 'A', owner: 'a', crates: ['vip'], animations: [] })
        if (url === 'https://srv-r31a.example.com/v1/crates/vip') return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'a.orig' } })
        if (url === 'https://srv-r31b.example.com/v1/info') return jsonRes({ plugin: 'B', owner: 'b', crates: ['vip'], animations: [] })
        if (url === 'https://srv-r31b.example.com/v1/crates/vip' && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'b.orig' } })
        if (opts?.method === 'PUT') { puts++; return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      app.find((n) => n.getAttribute?.('role') === 'tab' && n.allText() === 'Raw YAML').click()
      const ta = app.find((n) => n.tagName === 'TEXTAREA')
      ta.value = 'enabled: true\nobtain: STATIC\npermission: a.raw\n'
      ta.dispatchEvent(new Event('input', { bubbles: true }))
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Load Link').click()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Keep Dirty Edits').click()
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'INPUT' && el.placeholder.includes('crate.xali.to')).value = '#api=https://srv-r31b.example.com&token=tb'
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Connect').click()
      await new Promise((r) => setTimeout(r, 30))

      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Apply YAML').click()
      await Promise.resolve()
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 'y', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'vip'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(puts, 0)
    })
  })

  await t.test('foreign raw-only restore after Remove Locally prompts Overwrite, and same-source raw-only restore over import clears stale guard', async () => {
    let putsB = 0
    await withCratesEnv({
      hash: '#api=https://srv-r31c.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', ipVerified: false, crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') { putsB++; return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win, storage }) => {
      storage.set('xc-editor-draft', JSON.stringify({
        source: 'local',
        crates: { shop: { enabled: true, obtain: 'STATIC', permission: 'orig' } },
        animations: {},
        dirty: [],
        rawDrafts: { 'crate:shop': 'enabled: true\nobtain: STATIC\npermission: foreign.raw\n' },
        at: Date.now(),
      }))
      await boot()
      app.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Delete').click()
      await Promise.resolve()
      doc.body.find((n) => n.tagName === 'BUTTON' && n.allText() === 'Remove Locally').click()
      await new Promise((r) => setTimeout(r, 15))
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
      await Promise.resolve()
      doc.body.findAll((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').at(-1).click()
      await Promise.resolve()
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(putsB, 0)
    })

    const urlD = 'https://srv-r31d.example.com'
    let putsD = 0
    await withCratesEnv({
      hash: `#api=${urlD}&token=t`,
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') { putsD++; return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win, storage }) => {
      storage.set('xc-editor-draft', JSON.stringify({
        source: sourceFingerprint(new DirectSource(urlD, 't')),
        crates: {},
        animations: {},
        dirty: [],
        overwriteReasons: {},
        rawDrafts: { 'crate:shop': 'enabled: true\nobtain: STATIC\npermission: same.raw\n' },
        at: Date.now(),
      }))
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: foreign.imp\n')
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Replace').click()
      await Promise.resolve()
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Apply YAML').click()
      await Promise.resolve()
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(putsD, 1)
    })
  })

  await t.test('concurrent Undo during in-flight confirmed save still advances confirmedSaveEpochs', async () => {
    let releaseFirstPut = null
    let puts = 0
    await withCratesEnv({
      hash: '#api=https://srv-r31e.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') {
          puts++
          if (puts === 1) return new Promise((r) => { releaseFirstPut = () => r(jsonRes({ problems: [], reloaded: false })) })
          return jsonRes({ problems: [], reloaded: false })
        }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: v1\n')
      const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'v2'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 15))
      assert.equal(typeof releaseFirstPut, 'function')

      // Undo back to pre-import baseline while PUT #1 is in flight.
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()

      releaseFirstPut()
      await new Promise((r) => setTimeout(r, 20))

      // Redo to v1 and save: must NOT re-arm pre-save overwrite guard.
      win.dispatch('keydown', { key: 'y', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(puts, 2)
    })
  })
})

test('Crates unchanged-snapshot raw apply provenance, mid-save Undo->Redo epoch preservation, and same-server keepCurrent reconnect', async (t) => {
  const importCrate = async (app, doc, name, yaml, replace = false) => {
    let fileInput = null
    const origCreate = doc.createElement.bind(doc)
    doc.createElement = (tag) => {
      const node = origCreate(tag)
      if (tag === 'input') { fileInput = node; node.click = () => {} }
      return node
    }
    try {
      app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('Import')).click()
      fileInput.files = [{ name, text: async () => yaml }]
      const impP = fileInput.onchange()
      await Promise.resolve()
      if (replace) doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Replace').click()
      await impP
    } finally {
      doc.createElement = origCreate
    }
  }

  await t.test('raw-only restore matching store JSON snapshot still applies provenance transition (foreign prompts, same-source clears)', async () => {
    let putsA = 0
    await withCratesEnv({
      hash: '#api=https://srv-r32a.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') { putsA++; return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win, storage }) => {
      storage.set('xc-editor-draft', JSON.stringify({
        source: 'local',
        crates: {},
        animations: {},
        dirty: [],
        rawDrafts: { 'crate:shop': '# foreign comment\nenabled: true\nobtain: STATIC\npermission: x\n' },
        at: Date.now(),
      }))
      await boot()
      const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'x'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
      await Promise.resolve()
      doc.body.findAll((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').at(-1).click()
      await Promise.resolve()
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(putsA, 0)
    })

    const urlB = 'https://srv-r32b.example.com'
    let putsB = 0
    await withCratesEnv({
      hash: `#api=${urlB}&token=t`,
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') { putsB++; return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win, storage }) => {
      storage.set('xc-editor-draft', JSON.stringify({
        source: sourceFingerprint(new DirectSource(urlB, 't')),
        crates: {},
        animations: {},
        dirty: [],
        overwriteReasons: {},
        rawDrafts: { 'crate:shop': '# same-source comment\nenabled: true\nobtain: STATIC\npermission: x\n' },
        at: Date.now(),
      }))
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: x\n')
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Replace').click()
      await Promise.resolve()
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Apply YAML').click()
      await Promise.resolve()
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(putsB, 1)
    })
  })

  await t.test('mid-save Undo->Redo preserves original overwriteEpoch while a newer unconfirmed import stays guarded after Undo->PUT->Redo', async () => {
    let releasePut = null
    let puts = 0
    await withCratesEnv({
      hash: '#api=https://srv-r32c.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') {
          puts++
          if (puts === 1) return new Promise((r) => { releasePut = () => r(jsonRes({ problems: [], reloaded: false })) })
          return jsonRes({ problems: [], reloaded: false })
        }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: v1\n')
      let perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'v2'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 15))
      assert.equal(typeof releasePut, 'function')

      // Undo, Undo, Redo, Redo while PUT #1 is in flight must preserve epoch 1.
      for (const k of ['z', 'z', 'y', 'y']) {
        win.dispatch('keydown', { key: k, ctrlKey: true })
        await Promise.resolve()
      }
      releasePut()
      await new Promise((r) => setTimeout(r, 20))
      perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'v3'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(puts, 2)
    })

    // Newer unconfirmed import during in-flight save, undone before PUT resolves, must re-arm on Redo.
    releasePut = null
    puts = 0
    await withCratesEnv({
      hash: '#api=https://srv-r32c2.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') {
          puts++
          if (puts === 1) return new Promise((r) => { releasePut = () => r(jsonRes({ problems: [], reloaded: false })) })
          return jsonRes({ problems: [], reloaded: false })
        }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: v1\n')
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 15))
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: v3.unconfirmed\n', true)
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()
      releasePut()
      await new Promise((r) => setTimeout(r, 20))
      win.dispatch('keydown', { key: 'y', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(puts, 1)
    })
  })

  await t.test('same-server keepCurrent reconnect preserves rawDraftPriorGuards so reverting raw draft restores import guard', async () => {
    const urlP = 'https://srv-r32d.example.com'
    let puts = 0
    await withCratesEnv({
      hash: `#api=${urlP}&token=t1`,
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') { puts++; return jsonRes({ problems: [], reloaded: false }) }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win, storage }) => {
      storage.set('xc-editor-draft', JSON.stringify({
        source: sourceFingerprint(new DirectSource(urlP, 't1')),
        crates: {},
        animations: {},
        dirty: [],
        overwriteReasons: {},
        rawDrafts: { 'crate:shop': 'enabled: true\nobtain: STATIC\npermission: same.raw\n' },
        at: Date.now(),
      }))
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: foreign.imp\n')
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Replace').click()
      await Promise.resolve()

      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Load Link').click()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Keep Dirty Edits').click()
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'INPUT' && el.placeholder.includes('crate.xali.to')).value = `#api=${urlP}&token=t2`
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Connect').click()
      await new Promise((r) => setTimeout(r, 30))

      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Revert').click()
      await Promise.resolve()
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(puts, 0)
    })
  })
})

test('Crates mid-save same-reason raw-only restore epoch & prior guard, and unsettled-baseline overwrite reconciliation', async (t) => {
  const importCrate = async (app, doc, name, yaml, replace = false) => {
    let fileInput = null
    const origCreate = doc.createElement.bind(doc)
    doc.createElement = (tag) => {
      const node = origCreate(tag)
      if (tag === 'input') { fileInput = node; node.click = () => {} }
      return node
    }
    try {
      app.find((n) => n.tagName === 'BUTTON' && n.allText().includes('Import')).click()
      fileInput.files = [{ name, text: async () => yaml }]
      const impP = fileInput.onchange()
      await Promise.resolve()
      if (replace) doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Replace').click()
      await impP
    } finally {
      doc.createElement = origCreate
    }
  }

  await t.test('mid-save raw-only restore with identical overwrite reason mints a new epoch and keeps prior guard for Revert', async () => {
    let releasePut = null
    let puts = 0
    await withCratesEnv({
      hash: '#api=https://srv-r33a.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') {
          puts++
          if (puts === 1) return new Promise((r) => { releasePut = () => r(jsonRes({ problems: [], reloaded: false })) })
          return jsonRes({ problems: [], reloaded: false })
        }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win, storage }) => {
      storage.set('xc-editor-draft', JSON.stringify({
        source: 'local',
        crates: {},
        animations: {},
        dirty: [],
        rawDrafts: { 'crate:shop': 'enabled: true\nobtain: STATIC\npermission: unconfirmed.v2\n' },
        overwriteReasons: { 'crate:shop': 'imported from a local file' },
        at: Date.now(),
      }))
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: confirmed.v1\n')
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 15))
      assert.equal(typeof releasePut, 'function')

      // Restore raw-only draft with the exact same reason string while PUT #1 is in flight.
      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
      await Promise.resolve()
      doc.body.findAll((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').at(-1).click()
      await Promise.resolve()
      releasePut()
      await new Promise((r) => setTimeout(r, 20))

      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(puts, 1)
    })

    // Paired case: reverting the raw-only draft after PUT #1 confirms epoch 1 clears the guard on the native dirty edit v1b.
    releasePut = null
    puts = 0
    await withCratesEnv({
      hash: '#api=https://srv-r33b.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') {
          puts++
          if (puts === 1) return new Promise((r) => { releasePut = () => r(jsonRes({ problems: [], reloaded: false })) })
          return jsonRes({ problems: [], reloaded: false })
        }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win, storage }) => {
      storage.set('xc-editor-draft', JSON.stringify({
        source: 'local',
        crates: {},
        animations: {},
        dirty: [],
        rawDrafts: { 'crate:shop': 'enabled: true\nobtain: STATIC\npermission: unconfirmed.v2\n' },
        overwriteReasons: { 'crate:shop': 'imported from a local file' },
        at: Date.now(),
      }))
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: confirmed.v1\n')
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 15))
      const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'v1b'
      perm.dispatchEvent(new Event('change', { bubbles: true }))

      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
      await Promise.resolve()
      doc.body.findAll((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').at(-1).click()
      await Promise.resolve()
      releasePut()
      await new Promise((r) => setTimeout(r, 20))

      app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Revert').click()
      await Promise.resolve()
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(puts, 2)
    })
  })

  await t.test('mid-save import matching old baseline stays guarded when PUT advances baseline, and clears when PUT fails or is held', async () => {
    let releasePut = null
    let puts = 0
    await withCratesEnv({
      hash: '#api=https://srv-r33c.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') {
          puts++
          if (puts === 1) return new Promise((r) => { releasePut = () => r(jsonRes({ problems: [], reloaded: false })) })
          return jsonRes({ problems: [], reloaded: false })
        }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: v1\n')
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 15))
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: orig\n', true)
      releasePut()
      await new Promise((r) => setTimeout(r, 20))

      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(puts, 1)
    })

    // Failure case: when PUT #1 fails (server remains 'orig'), the guard reconciles and clears automatically.
    releasePut = null
    puts = 0
    await withCratesEnv({
      hash: '#api=https://srv-r33d.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') {
          puts++
          if (puts === 1) return new Promise((r) => { releasePut = () => r(jsonRes({ error: 'boom' }, 500)) })
          return jsonRes({ problems: [], reloaded: false })
        }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: v1\n')
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 15))
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: orig\n', true)
      releasePut()
      await new Promise((r) => setTimeout(r, 20))

      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(puts, 2)
    })

    // Mid-save import matching the new PUT #1 snapshot converges and clears once PUT #1 resolves.
    releasePut = null
    puts = 0
    await withCratesEnv({
      hash: '#api=https://srv-r33e.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') {
          puts++
          if (puts === 1) return new Promise((r) => { releasePut = () => r(jsonRes({ problems: [], reloaded: false })) })
          return jsonRes({ problems: [], reloaded: false })
        }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: v1\n')
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 15))
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: v1\n', true)
      releasePut()
      await new Promise((r) => setTimeout(r, 20))

      const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'v2'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(puts, 2)
    })

    // Held save leaves server baseline at 'orig', so the mid-save 'orig' import guard clears without prompting.
    releasePut = null
    puts = 0
    await withCratesEnv({
      hash: '#api=https://srv-r33f.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') {
          puts++
          if (puts === 1) return new Promise((r) => { releasePut = () => r(jsonRes({ held: true, id: 7, reason: 'approval' })) })
          return jsonRes({ problems: [], reloaded: false })
        }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: v1\n')
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 15))
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: orig\n', true)
      releasePut()
      await new Promise((r) => setTimeout(r, 20))

      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await new Promise((r) => setTimeout(r, 20))
      assert.equal(doc.body.find((el) => el.classList.contains('modal-backdrop')), null)
      assert.equal(puts, 2)
    })
  })

  await t.test('mid-save form edit back to old baseline records undo guard so Undo after failed PUT restores overwrite prompt', async () => {
    let releasePut = null
    let puts = 0
    await withCratesEnv({
      hash: '#api=https://srv-r33g.example.com&token=t',
      fetchHandler: async (url, opts, jsonRes) => {
        if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
        if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
        if (opts?.method === 'PUT') {
          puts++
          if (puts === 1) return new Promise((r) => { releasePut = () => r(jsonRes({ error: 'boom' }, 500)) })
          return jsonRes({ problems: [], reloaded: false })
        }
        if (url.endsWith('/registries')) return jsonRes({})
        if (url.endsWith('/glyphs')) return jsonRes([])
        return jsonRes({})
      },
    }, async ({ app, doc, win }) => {
      await boot()
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: v1\n')
      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Overwrite').click()
      await new Promise((r) => setTimeout(r, 15))
      await importCrate(app, doc, 'shop.yml', 'enabled: true\nobtain: STATIC\npermission: v2\n', true)
      const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
      perm.value = 'orig'
      perm.dispatchEvent(new Event('change', { bubbles: true }))
      releasePut()
      await new Promise((r) => setTimeout(r, 20))

      doc.activeElement = doc.body
      win.dispatch('keydown', { key: 'z', ctrlKey: true })
      await Promise.resolve()
      win.dispatch('keydown', { key: 's', ctrlKey: true })
      await Promise.resolve()
      assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
      doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
      assert.equal(puts, 1)
    })
  })
})

test('applying comment-only rawDraft from mid-save dirty+rawDrafts restore does not push a duplicate undo entry', async () => {
  let releasePut = null
  let puts = 0
  await withCratesEnv({
    hash: '#api=https://srv-r34a.example.com&token=t',
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.endsWith('/info')) return jsonRes({ plugin: 'XaliCrates', owner: 'Op', crates: ['shop'], animations: [] })
      if (url.endsWith('/crates/shop') && (!opts?.method || opts.method === 'GET')) return jsonRes({ crate: { enabled: true, obtain: 'STATIC', permission: 'orig' } })
      if (opts?.method === 'PUT') {
        puts++
        if (puts === 1) return new Promise((r) => { releasePut = () => r(jsonRes({ problems: [], reloaded: false })) })
        return jsonRes({ problems: [], reloaded: false })
      }
      if (url.endsWith('/registries')) return jsonRes({})
      if (url.endsWith('/glyphs')) return jsonRes([])
      return jsonRes({})
    },
  }, async ({ app, doc, win, storage }) => {
    storage.set('xc-editor-draft', JSON.stringify({
      source: 'local',
      crates: { shop: { enabled: true, obtain: 'STATIC', permission: 'v2' } },
      animations: {},
      dirty: ['crate:shop'],
      rawDrafts: { 'crate:shop': '# comment only\nenabled: true\nobtain: STATIC\npermission: v2\n' },
      at: Date.now(),
    }))
    await boot()
    const perm = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
    perm.value = 'v1'
    perm.dispatchEvent(new Event('change', { bubbles: true }))
    doc.activeElement = doc.body
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await new Promise((r) => setTimeout(r, 15))
    assert.equal(typeof releasePut, 'function')

    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').click()
    await Promise.resolve()
    doc.body.findAll((el) => el.tagName === 'BUTTON' && el.allText() === 'Restore Draft').at(-1).click()
    await Promise.resolve()
    releasePut()
    await new Promise((r) => setTimeout(r, 20))

    app.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Apply YAML').click()
    await Promise.resolve()
    // Guard G2 stays armed on v2 after comment-only fast-path apply.
    doc.activeElement = doc.body
    win.dispatch('keydown', { key: 's', ctrlKey: true })
    await Promise.resolve()
    assert.match(doc.body.allText(), /Overwrite crate 'shop'\?/)
    doc.body.find((el) => el.tagName === 'BUTTON' && el.allText() === 'Cancel').click()
    assert.equal(puts, 1)

    // A single Undo must jump straight back from v2 to v1 (no duplicate no-op undo entry).
    doc.activeElement = doc.body
    win.dispatch('keydown', { key: 'z', ctrlKey: true })
    await Promise.resolve()
    app.find((n) => n.getAttribute?.('role') === 'tab' && n.allText().includes('Crates')).click()
    await Promise.resolve()
    const afterUndo = app.find((el) => el.tagName === 'INPUT' && el.getAttribute('data-field-key') === 'CrateConfig.permission')
    assert.equal(afterUndo.value, 'v1')
  })
})

test('DirectSource times out hung headers and stalled bodies with offline=true, rethrows caller aborts, and unblocks queued saves', async () => {
  const realFetch = globalThis.fetch
  let calls = 0
  globalThis.fetch = (_url, opts) => {
    calls++
    if (calls === 1) {
      return new Promise((_resolve, reject) => {
        opts.signal.addEventListener('abort', () => reject(new Error('aborted')))
      })
    }
    if (calls === 2) {
      return Promise.resolve({
        ok: true,
        status: 200,
        headers: new Headers(),
        text: () => new Promise(() => {}),
      })
    }
    if (calls === 3) {
      return Promise.resolve({
        ok: false,
        status: 500,
        headers: new Headers(),
        text: () => new Promise(() => {}),
      })
    }
    if (calls === 4) {
      return new Promise((_resolve, reject) => {
        opts.signal.addEventListener('abort', () => reject(Object.assign(new Error('user canceled'), { name: 'AbortError' })))
      })
    }
    return Promise.resolve(new Response(JSON.stringify({ problems: [], reloaded: false }), { status: 200 }))
  }
  try {
    const src = new DirectSource('https://srv-timeout.example.com', 'tok', '', { timeoutMs: 25 })
    await assert.rejects(
      () => src.saveCrate('shop', { enabled: true }),
      (err) => err.offline === true && err.timeout === true && /timed out/i.test(err.message) && /may still have been saved/i.test(err.message),
    )
    // Stalled response body after 200 headers must also time out instead of hanging the save queue.
    await assert.rejects(
      () => src.saveCrate('shop', { enabled: true }),
      (err) => err.offline === true && err.timeout === true && /timed out/i.test(err.message),
    )
    // Stalled error-response body (500) must surface timeout + offline + status instead of swallowing into HTTP 500.
    await assert.rejects(
      () => src.request('/info'),
      (err) => err.offline === true && err.timeout === true && err.status === 500 && /timed out/i.test(err.message),
    )
    // Caller-initiated abort must rethrow without marking the server offline.
    const caller = new AbortController()
    setTimeout(() => caller.abort(Object.assign(new Error('canceled'), { name: 'AbortError' })), 5)
    await assert.rejects(
      () => src.request('/info', { signal: caller.signal, timeoutMs: 500 }),
      (err) => err.offline !== true && err.timeout !== true,
    )
    const ok = await src.saveCrate('shop', { enabled: true })
    assert.equal(ok.reloaded, false)
    assert.equal(calls, 5)
  } finally {
    globalThis.fetch = realFetch
  }
})

test('loadServerPack aborts an in-flight hosted pack download when superseded by bumpPackGen or local loadResourcePack', async () => {
  const realFetch = globalThis.fetch
  let aborted = 0
  globalThis.fetch = (_url, opts) => new Promise((_resolve, reject) => {
    opts.signal.addEventListener('abort', () => {
      aborted++
      reject(Object.assign(new Error('superseded'), { name: 'AbortError' }))
    })
  })
  try {
    const p1 = loadServerPack(
      { pack: false, packUrl: 'https://cdn.example.com/pack.zip' },
      new LocalSource(),
      { isCurrent: () => true },
    )
    await Promise.resolve()
    bumpPackGen()
    assert.equal(await p1, null)
    assert.equal(aborted, 1, 'bumpPackGen() must abort the superseded fetchSafePackBlob download')

    // Picking a local .zip file calls loadResourcePack directly; it must also abort any in-flight hosted download.
    const p2 = loadServerPack(
      { pack: false, packUrl: 'https://cdn.example.com/pack2.zip' },
      new LocalSource(),
      { isCurrent: () => true },
    )
    await Promise.resolve()
    // Intentional non-zip stub: bumpPackGen() runs synchronously before Pack.load() validates the zip bytes.
    const localLoad = loadResourcePack(new Blob([new Uint8Array([0, 1, 2, 3])]), 'local.zip').catch(() => null)
    assert.equal(await p2, null)
    await localLoad
    assert.equal(aborted, 2, 'loadResourcePack() must abort an in-flight hosted pack download')
  } finally {
    globalThis.fetch = realFetch
  }
})

test('DirectSource tags HTTP 504 with status, offline, and timeout, and app shell distinguishes timeout from disconnect', async () => {
  const realFetch = globalThis.fetch
  globalThis.fetch = async () => ({
    ok: false,
    status: 504,
    text: async () => JSON.stringify({ error: 'gateway timed out' }),
  })
  try {
    const src = new DirectSource('https://srv.example.com', 'tok')
    await assert.rejects(
      () => src.request('/info'),
      (err) => err.status === 504 && err.offline === true && err.timeout === true && err.message === 'gateway timed out',
    )
  } finally {
    globalThis.fetch = realFetch
  }

  let failSave504 = true
  await withCratesEnv({
    hash: '#api=https://srv.example.com&token=tok',
    fetchHandler: async (url, opts, jsonRes) => {
      if (url.endsWith('/v1/info')) {
        return jsonRes({ plugin: 'XaliCrates', owner: 'Admin', crates: ['daily'], animations: [] })
      }
      if (url.endsWith('/v1/crates/daily') && (!opts?.method || opts.method === 'GET')) {
        return jsonRes({ crate: { 'display-name': 'Daily', rewards: {} } })
      }
      if (url.endsWith('/v1/crates/daily') && opts?.method === 'PUT') {
        if (failSave504) return { ok: false, status: 504, text: async () => JSON.stringify({ error: 'gateway timed out' }) }
        return jsonRes({ reloaded: true })
      }
      if (url.endsWith('/v1/crates/daily') && opts?.method === 'DELETE') {
        return jsonRes({ deleted: true })
      }
      return null
    },
  }, async ({ app, doc }) => {
    await boot(app)
    const saveBtn = app.find((el) => el.tagName === 'BUTTON' && el.allText().trim() === 'Save')
    assert.ok(saveBtn)
    saveBtn.click()
    await new Promise((r) => setTimeout(r, 10))
    assert.ok(app.allText().includes('Request timed out: gateway timed out'), '504 timeout must show Request timed out banner')
    assert.ok(app.allText().includes('Timed Out'), '504 timeout must show Timed Out header pill')

    failSave504 = false
    const saveBtn2 = app.find((el) => el.tagName === 'BUTTON' && el.allText().trim() === 'Save')
    assert.ok(saveBtn2)
    saveBtn2.click()
    await new Promise((r) => setTimeout(r, 10))
    assert.ok(!app.allText().includes('Request timed out:'), 'successful save must clear timeout banner')
    assert.ok(!app.allText().includes('Timed Out'), 'successful save must clear Timed Out pill')

    // A live remote delete succeeding after a timeout must also clear offline/timeout state.
    failSave504 = true
    app.find((el) => el.tagName === 'BUTTON' && el.allText().trim() === 'Save').click()
    await new Promise((r) => setTimeout(r, 10))
    assert.ok(app.allText().includes('Timed Out'))
    const delBtn = app.find((el) => el.tagName === 'BUTTON' && el.allText().trim() === 'Delete')
    assert.ok(delBtn, 'Delete button should be present for active crate')
    delBtn.click()
    await Promise.resolve()
    const confirmDel = doc.body.find((el) => el.tagName === 'BUTTON' && el.allText().trim() === 'Delete Crate')
    assert.ok(confirmDel, 'delete confirmation dialog should open')
    confirmDel.click()
    await new Promise((r) => setTimeout(r, 15))
    assert.ok(!app.allText().includes('Request timed out:'), 'successful remote delete must clear timeout banner')
    assert.ok(!app.allText().includes('Timed Out'), 'successful remote delete must clear Timed Out pill')
  })
})
