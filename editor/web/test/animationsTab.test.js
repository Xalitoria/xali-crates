import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { AnimationsTab } from '../src/animationsTab.js'
import { EditorStore } from '../src/store.js'
import { starterAnimation } from '../src/schema.js'
import { renderEnv } from '../src/renderer.js'
import { settings as iconSettings } from '../src/shared/icons.js'

const schema = JSON.parse(readFileSync(new URL('../schema.json', import.meta.url), 'utf8'))

function installFakeDom() {
  const prevWindow = globalThis.window
  const prevDocument = globalThis.document
  const prevNode = globalThis.Node
  const prevImage = globalThis.Image
  const prevText = renderEnv.text
  const prevRenderer = iconSettings.renderer

  class FakeClassList {
    constructor(el) {
      this.el = el
      this.set = new Set()
    }
    syncFromString(str) {
      this.set = new Set(String(str ?? '').split(/\s+/).filter(Boolean))
    }
    syncToString() {
      this.el._className = [...this.set].join(' ')
    }
    contains(cls) { return this.set.has(cls) }
    toggle(cls, force) {
      const next = force === undefined ? !this.set.has(cls) : Boolean(force)
      if (next) this.set.add(cls)
      else this.set.delete(cls)
      this.syncToString()
      return next
    }
  }

  class FakeNode {
    constructor(tag) {
      this.tagName = tag ? tag.toUpperCase() : '#TEXT'
      this.childNodes = []
      this.parentNode = null
      this.attrs = new Map()
      this.listeners = new Map()
      this.style = {}
      this.hidden = false
      this.disabled = false
      this.checked = false
      this.selected = false
      this.open = false
      this.value = ''
      this.title = ''
      this._textContent = ''
      this._className = ''
      this.classList = new FakeClassList(this)
      this.isConnected = true
    }
    get className() { return this._className }
    set className(v) {
      this._className = String(v ?? '')
      this.classList.syncFromString(this._className)
    }
    get textContent() {
      if (this.tagName === '#TEXT') return this._textContent
      if (this.childNodes.length === 0) return this._textContent
      return this.childNodes.map((c) => c.textContent).join('')
    }
    set textContent(v) {
      this._textContent = String(v ?? '')
      this.childNodes = []
    }
    get firstChild() { return this.childNodes[0] ?? null }
    setAttribute(k, v) { this.attrs.set(k, String(v)) }
    getAttribute(k) { return this.attrs.get(k) ?? null }
    addEventListener(type, fn) {
      const list = this.listeners.get(type) ?? []
      list.push(fn)
      this.listeners.set(type, list)
    }
    click() {
      if (this.disabled) return
      for (const fn of this.listeners.get('click') ?? []) fn({ target: this, preventDefault() {} })
    }
    append(...nodes) {
      for (const n of nodes) {
        if (n === null || n === undefined) continue
        const child = typeof n === 'string' ? document.createTextNode(n) : n
        child.parentNode = this
        this.childNodes.push(child)
      }
    }
    replaceChildren(...nodes) {
      for (const old of this.childNodes) old.parentNode = null
      this.childNodes = []
      this._textContent = ''
      this.append(...nodes)
    }
    findAll(pred, out = []) {
      if (pred(this)) out.push(this)
      for (const c of this.childNodes) c.findAll?.(pred, out)
      return out
    }
  }

  const winListeners = new Map()
  globalThis.window = {
    devicePixelRatio: 1,
    addEventListener(type, fn) {
      const list = winListeners.get(type) ?? []
      list.push(fn)
      winListeners.set(type, list)
    },
  }
  globalThis.document = {
    createElement(tag) { return new FakeNode(tag) },
    createTextNode(text) {
      const n = new FakeNode(null)
      n._textContent = String(text)
      return n
    },
    getElementById() { return null },
    body: new FakeNode('body'),
  }
  globalThis.Node = FakeNode
  globalThis.Image = class FakeImage { constructor() { this.style = {} } }
  // Use DOM fallback in textpreview & icon tiles so no Canvas/network is required in Node
  renderEnv.text = null
  iconSettings.renderer = null

  return () => {
    globalThis.window = prevWindow
    globalThis.document = prevDocument
    globalThis.Node = prevNode
    globalThis.Image = prevImage
    renderEnv.text = prevText
    iconSettings.renderer = prevRenderer
  }
}

test('animation preview updates grid and controls in-place without triggering full editor re-renders', async () => {
  const restore = installFakeDom()
  let tab = null
  try {
    const store = new EditorStore()
    const anim = starterAnimation()
    anim['inventory-title'] = '&dOpening %crate% (%stage%/%stages%)'
    anim.stages[0]['stay-ticks'] = 2
    anim.stages[1]['stay-ticks'] = 2
    anim.stages[1]['inventory-title'] = '&aWinner Stage %stage%!'
    anim.stages.push({ 'repeat-stage': 1, 'repeat-times': 2, 'stay-ticks': 2 })
    store.setAnimation('wheel', anim, { markDirty: false, recordUndo: false })
    store.select('animation', 'wheel')

    let emitCount = 0
    store.subscribe(() => { emitCount++ })

    tab = new AnimationsTab({
      schema,
      store,
      getInfo: () => ({ readOnly: false }),
      onDeleteRemote: async () => {},
      onToast: () => {},
    })

    const root = tab.render()
    const playBtn = tab.live.playBtn
    const pills = tab.live.stagePills
    const slot0 = tab.live.slotCells[0] // row 1 col 1: G -> P
    const slot12 = tab.live.slotCells[12] // row 2 col 4: P -> P (unchanged!)
    const slot13 = tab.live.slotCells[13] // row 2 col 5: R -> R + win-slot!
    const slot0CanvasBefore = slot0.iconCanvas
    const slot12FirstChildBefore = slot12.el.firstChild
    const formHost = tab.live.stageFormHost

    assert.equal(playBtn.textContent, '▶ Play Preview')
    assert.equal(tab.live.lastTitle, '&dOpening wheel (1/3)')
    assert.equal(pills[0].el.classList.contains('active'), true)
    assert.equal(pills[1].el.classList.contains('active'), false)
    assert.equal(slot0.sym, 'G')
    assert.equal(slot12.sym, 'P')
    assert.equal(slot13.sym, 'R')
    assert.equal(slot13.el.classList.contains('win-slot'), false)

    // Start playback: button flips in-place without calling store.emit()
    playBtn.click()
    assert.equal(tab.playing, true)
    assert.equal(emitCount, 0, 'starting playback must not emit full store re-render')
    assert.equal(playBtn.textContent, '■ Stop Preview')
    assert.equal(playBtn.classList.contains('danger'), true)

    // Wait for playback to advance to Stage 2 (stay-ticks=2 -> 100ms)
    await new Promise((r) => setTimeout(r, 140))

    assert.equal(emitCount, 0, 'stepping frames must not emit full store re-render')
    assert.equal(tab.stageIndex, 1)
    assert.equal(tab.live.lastTitle, '&aWinner Stage 2!', 'per-stage inventory-title animates live in preview')
    assert.equal(pills[0].el.classList.contains('active'), false)
    assert.equal(pills[1].el.classList.contains('active'), true)
    assert.equal(slot0.sym, 'P', 'changed slot updated in-place')
    assert.equal(slot0.iconCanvas, slot0CanvasBefore, 'persistent slot canvas reused across symbol changes')
    assert.equal(slot12.el.firstChild, slot12FirstChildBefore, 'unchanged slot DOM kept intact without flicker')
    assert.equal(slot13.el.classList.contains('win-slot'), true, 'winning slot outline toggled in-place')
    assert.equal(tab.live.formStageIndex, 0, 'stage form not churned mid-playback')

    // Wait for playback to advance to Stage 3 (repeat-stage: 1): no layout jump while playing
    await new Promise((r) => setTimeout(r, 110))
    assert.equal(tab.stageIndex, 2)
    assert.equal(tab.live.repeatNotice.hidden, true, 'repeat notice stays hidden during playback to prevent layout jump')
    assert.equal(tab.live.gridTools.hidden, false, 'grid tools stay visible during playback to prevent layout jump')
    assert.equal(tab.live.chest.hidden, false, 'chest stays visible on repeat-stage during playback')

    // Stop playback using the exact same playBtn instance
    const formBeforeStop = formHost.firstChild
    playBtn.click()
    assert.equal(tab.playing, false)
    assert.equal(tab.playTimer, null)
    assert.equal(emitCount, 0, 'stopping playback must not emit full store re-render')
    assert.equal(playBtn.textContent, '▶ Play Preview')
    assert.equal(playBtn.classList.contains('primary'), true)
    assert.equal(tab.live.formStageIndex, 2, 'stage form synced to stopped stage')
    assert.equal(tab.live.repeatNotice.hidden, false, 'repeat notice shown once stopped on repeat-stage')
    assert.notEqual(formHost.firstChild, formBeforeStop)

    // Switching stage via pill and choosing brush also update in-place with zero full re-renders
    pills[0].el.click()
    assert.equal(tab.stageIndex, 0)
    assert.equal(tab.live.formStageIndex, 0)
    assert.equal(emitCount, 0)

    tab.selectBrush('P')
    assert.equal(tab.brush, 'P')
    assert.equal(emitCount, 0)
    assert.ok(tab.live.brushLabel.textContent.includes('"P"'))

    // Disconnecting root automatically stops playback on next step
    playBtn.click()
    assert.equal(tab.playing, true)
    root.isConnected = false
    await new Promise((r) => setTimeout(r, 150))
    assert.equal(tab.playing, false, 'playback stops automatically when tab is detached')
    assert.equal(tab.playTimer, null)
  } finally {
    tab?.stopPlayback()
    restore()
  }
})
