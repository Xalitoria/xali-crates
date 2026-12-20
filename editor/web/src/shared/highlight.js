// Lightweight Prism.js syntax highlighter & scroll-synced overlay code editor shared across Xali web editors.
// Supports YAML (XaliCrates) and HOCON (XaliMenu) with inline highlighting for MiniMessage/legacy color tags
// and placeholders (`{name}`, `%papi%`).

import { t } from './i18n.js'
import { Prism } from './vendor/prism.js'

const LARGE_DOC_THRESHOLD = 32768

// Inline token rules inside config strings for Minecraft formatting codes, MiniMessage tags, and placeholders.
const STRING_INSIDE = {
  tag: [
    // MiniMessage / custom tags: <gradient:...>, </gradient>, <bold>, <#aabbcc>, <glyph:foo>, <shift:-8>
    /<\/?(?:[a-z][a-z0-9_:-]*|#[0-9a-f]{6})(?::[^>"'\r\n]*)?>/i,
    // Legacy & hex formatting codes: &a, &7, &#58e4f0, §d
    /[&§](?:#[0-9a-f]{6}|[0-9a-fk-or])/i,
    // PlaceholderAPI (%xcrates_keys%) and Xali named placeholders ({page}, {material})
    /%[a-zA-Z0-9_.:-]+%|\{[a-zA-Z0-9_.:-]+\}/,
  ],
}

// Enhance official Prism YAML grammar with EOF-safe keys, inline string tags, and unquoted plain scalar values.
let yamlConfigured = false
function configureYaml() {
  const base = Prism.languages.yaml
  if (!base || yamlConfigured) return
  yamlConfigured = true

  // YAML comments only start at line start or immediately after whitespace (not inside `Rank#1`).
  // Keep non-greedy so greedy quoted strings overtake `#` inside quotes while `#` comments containing quotes stay comments.
  if (base.comment) {
    base.comment = { pattern: /(^|[ \t])#.*/m, lookbehind: true }
  }

  // Allow keys right at end-of-file without a trailing space/newline (e.g. while typing `rewards:`).
  if (base.key && base.key.pattern instanceof RegExp) {
    const suffix = '(?=\\s*:\\s)'
    const src = base.key.pattern.source
    if (src.endsWith(suffix)) {
      const stem = src.slice(0, -suffix.length)
      const flags = base.key.pattern.flags
      base.key.pattern = new RegExp(`${stem}(?=\\s*:(?:\\s|$))`, flags)
      // Highlight section keys (keys whose value starts on the next line, e.g. `rewards:`, `hologram:`)
      // separately so CSS can render them bold while keeping the same key color.
      Prism.languages.insertBefore('yaml', 'key', {
        'section-key': {
          pattern: new RegExp(`${stem}(?=[ \\t]*:(?:[ \\t]*(?:$|\\r?\\n)|[ \\t]+#))`, flags.includes('m') ? flags : `${flags}m`),
          lookbehind: true,
          greedy: true,
          alias: ['key', 'atrule'],
        },
      })
    }
  }

  if (base.string && typeof base.string === 'object') {
    base.string.inside = STRING_INSIDE
  }
  if (base.scalar && typeof base.scalar === 'object') {
    base.scalar.inside = STRING_INSIDE
  }
  // Treat YAML `null`/`~` consistently with booleans in the token theme while preserving its `null` class.
  if (base.null && typeof base.null === 'object') {
    base.null.alias = ['boolean', 'important']
  }

  Prism.languages.insertBefore('yaml', 'punctuation', {
    'doc-marker': {
      pattern: /(^[ \t]*)(?:---|\.\.\.)(?=[ \t]*(?:$|#))/m,
      lookbehind: true,
      alias: 'punctuation',
    },
    'plain-string': {
      pattern: /((?:[:\-,[]\s*))(?:[^\s,#[\]{}"'&*!|>?:%@`-]|-(?![\s-]))(?:[^\r\n,#[\]{}]|(?<![ \t])#)*?(?=[ \t]*(?:$|[\r\n,\]}])|[ \t]+#)/m,
      lookbehind: true,
      alias: 'string',
      inside: STRING_INSIDE,
    },
  })

  Prism.languages.yml = Prism.languages.yaml
}

// Lightweight Prism grammar for the HOCON dialect used by XaliMenu (`hocon.js` / `hoconWriter.js`).
function configureHocon() {
  if (Prism.languages.hocon) return
  Prism.languages.hocon = {
    // Non-greedy comments so later greedy string / quoted-key rules cleanly overtake `#` or `//` inside quotes
    // (e.g. `cells = ["#########"]` or `map { "#" = border }`), while comments containing quotes stay comments.
    comment: [
      { pattern: /(^|[^\\:])\/\/.*/, lookbehind: true },
      /#.*/,
    ],
    // Quoted section keys opening an object block (e.g. `"my-item" {` or `"my-item" = {`)
    'quoted-section-key': {
      pattern: /"(?:\\.|[^"\\\r\n])*"(?=[ \t]*(?:\{|[=:][ \t]*\{))/,
      greedy: true,
      alias: ['section-key', 'key', 'property'],
    },
    // Quoted keys before `=`, `+=`, `:`, or `{` (e.g. `"#" = border`)
    'quoted-key': {
      pattern: /"(?:\\.|[^"\\\r\n])*"(?=[ \t]*(?:\+=|[=:{]))/,
      greedy: true,
      alias: ['key', 'property'],
    },
    string: [
      {
        pattern: /"""[\s\S]*?"""/,
        greedy: true,
        inside: STRING_INSIDE,
      },
      {
        pattern: /"(?:\\.|[^"\\\r\n])*"/,
        greedy: true,
        inside: STRING_INSIDE,
      },
    ],
    // Bare and dotted section keys opening an object block (e.g. `matrix {`, `pages {`, `items = {`)
    'section-key': {
      pattern: /((?:^|[{,\r\n])[ \t]*)[A-Za-z0-9_.-]+(?=[ \t]*(?:\{|[=:][ \t]*\{))/m,
      lookbehind: true,
      alias: ['key', 'property'],
    },
    // Bare and dotted keys before `=`, `+=`, `:`, or `{` (e.g. `click.left.actions = ...`)
    key: {
      pattern: /((?:^|[{,\r\n])[ \t]*)[A-Za-z0-9_.-]+(?=[ \t]*(?:\+=|[=:{]))/m,
      lookbehind: true,
      alias: 'property',
    },
    boolean: {
      pattern: /(^|[\s=:,\[])(?:true|false)(?=$|[\s,\]}#\/])/m,
      lookbehind: true,
    },
    null: {
      pattern: /(^|[\s=:,\[])null(?=$|[\s,\]}#\/])/m,
      lookbehind: true,
      alias: 'boolean',
    },
    // Integers, floats, scientific notation, and HOCON durations (e.g. `45`, `-1`, `1.75`, `5s`, `200ms`, `20t`)
    number: {
      pattern: /(^|[\s=:,\[])(?:-?(?:\d+(?:\.\d+)?|\.\d+)(?:[eE][+-]?\d+)?(?:ns|us|µs|ms|[smhdt])?)(?=$|[\s,\]}#\/])/m,
      lookbehind: true,
    },
    // Unquoted bare string values (e.g. `"#" = border`, `path = a/b/c`; only `//` starts a comment)
    'plain-string': {
      pattern: /((?:\+=|[=:\[,])[ \t]*)[A-Za-z_](?:[^\r\n,\]}#\/]|\/(?!\/))*?(?=[ \t]*(?:$|[\r\n,\]}#]|\/\/))/m,
      lookbehind: true,
      alias: 'string',
      inside: STRING_INSIDE,
    },
    punctuation: /\+=|[=:{}\[\],]/,
  }
  Prism.languages.conf = Prism.languages.hocon
}

configureYaml()
configureHocon()

/**
 * Returns Prism-highlighted HTML for the given source text and language (`'yaml'` or `'hocon'`).
 * Safe for `innerHTML`: Prism escapes HTML entities before wrapping tokens in `<span>` elements.
 */
export function highlightCode(code, language = 'yaml') {
  const text = String(code ?? '')
  const lang = String(language || 'plain').toLowerCase()
  const grammar = Prism.languages[lang] || Prism.languages.plain
  return Prism.highlight(text, grammar, lang)
}

/**
 * Renders highlighted HTML suitable for a `<pre><code>` backdrop synced to a `<textarea>`.
 * Appends a trailing space after a final newline so the backdrop matches `<textarea>` scroll height.
 */
export function renderOverlayHtml(code, language = 'yaml') {
  const text = String(code ?? '')
  const html = highlightCode(text, language)
  return text.endsWith('\n') ? `${html} ` : html
}

/**
 * Creates a lightweight Prism-highlighted raw text editor using a transparent `<textarea>` over a
 * scroll-synced `<pre><code>` layer, preserving native undo/redo, selection, copy/paste, and accessibility.
 */
export function createCodeEditor({
  value = '',
  language = 'yaml',
  readOnly = false,
  ariaLabel = t('code.ariaLabel'),
  className = '',
  textareaClass = '',
  scrollKey = '',
  bad = false,
  onInput = null,
} = {}) {
  const lang = String(language || 'plain').toLowerCase()
  const doc = globalThis.document
  const wrap = doc.createElement('div')
  wrap.className = ['code-editor', className, bad ? 'bad' : '', readOnly ? 'readonly' : '']
    .filter(Boolean)
    .join(' ')

  const pre = doc.createElement('pre')
  pre.className = `code-editor-pre language-${lang}`
  pre.setAttribute('aria-hidden', 'true')

  const code = doc.createElement('code')
  code.className = `code-editor-code language-${lang}`
  pre.append(code)

  const textarea = doc.createElement('textarea')
  textarea.className = ['code-editor-input', textareaClass, bad ? 'bad' : ''].filter(Boolean).join(' ')
  textarea.setAttribute('spellcheck', 'false')
  textarea.setAttribute('autocomplete', 'off')
  textarea.setAttribute('autocorrect', 'off')
  textarea.setAttribute('autocapitalize', 'off')
  textarea.setAttribute('wrap', 'off')
  if (ariaLabel) textarea.setAttribute('aria-label', ariaLabel)
  if (scrollKey) textarea.setAttribute('data-scroll-key', scrollKey)
  textarea.readOnly = Boolean(readOnly)
  textarea.value = String(value ?? '')

  // Translate the inner `<code>` (keeping `pre` scroll at 0) so scrollbar gutters on `<textarea>`
  // never cause the `<pre>` backdrop to clamp early at the bottom/right edge.
  const syncScroll = () => {
    const sx = textarea.scrollLeft || 0
    const sy = textarea.scrollTop || 0
    if (code.style) code.style.transform = `translate(${-sx}px, ${-sy}px)`
  }

  let rafId = 0
  const cancelPending = () => {
    if (rafId && typeof globalThis.cancelAnimationFrame === 'function') {
      globalThis.cancelAnimationFrame(rafId)
    }
    rafId = 0
  }

  const renderNow = () => {
    cancelPending()
    code.innerHTML = renderOverlayHtml(textarea.value, lang)
    syncScroll()
  }

  const scheduleRender = () => {
    if (textarea.value.length > LARGE_DOC_THRESHOLD && typeof globalThis.requestAnimationFrame === 'function') {
      if (!rafId) rafId = globalThis.requestAnimationFrame(renderNow)
    } else {
      renderNow()
    }
  }

  textarea.addEventListener('input', () => {
    scheduleRender()
    if (onInput) onInput(textarea.value, textarea)
  })

  textarea.addEventListener('scroll', syncScroll, { passive: true })

  renderNow()
  wrap.append(pre, textarea)

  return {
    element: wrap,
    textarea,
    pre,
    code,
    getValue() { return textarea.value },
    setValue(next) {
      const text = String(next ?? '')
      if (textarea.value === text) return
      textarea.value = text
      renderNow()
    },
    setBad(isBad) {
      const flag = Boolean(isBad)
      wrap.classList.toggle('bad', flag)
      textarea.classList.toggle('bad', flag)
    },
    syncScroll,
    refresh: renderNow,
    dispose: cancelPending,
  }
}

export { Prism }
