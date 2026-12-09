// Cookie-backed UI preferences shared across Xali web editors:
// theme (system / dark / light), contrast (standard / colorblind / high), typography (mono / sans), and locale.

import { applyLocaleToDocument, normalizeCode, setLocale } from './i18n.js'

export const PREFS_COOKIE = 'xali_editor_prefs'
export const PREFS_MAX_AGE = 60 * 60 * 24 * 365 // 1 year

export const THEMES = Object.freeze(['system', 'dark', 'light'])
export const CONTRASTS = Object.freeze(['standard', 'colorblind', 'high'])
export const FONTS = Object.freeze(['mono', 'sans'])

export const DEFAULT_PREFS = Object.freeze({
  theme: 'system',
  contrast: 'standard',
  font: 'mono',
  locale: 'auto',
})

const LOCALE_RE = /^(?:auto|[a-z]{2,3}(?:-[a-z0-9]{2,8})*)$/

/** Normalizes and validates a raw preferences object against the allowed values. */
export function sanitizePrefs(raw) {
  const src = raw && typeof raw === 'object' ? raw : {}
  const theme = THEMES.includes(src.theme) ? src.theme : DEFAULT_PREFS.theme
  const contrast = CONTRASTS.includes(src.contrast) ? src.contrast : DEFAULT_PREFS.contrast
  const font = FONTS.includes(src.font) ? src.font : DEFAULT_PREFS.font
  const loc = normalizeCode(src.locale)
  const locale = loc && LOCALE_RE.test(loc) ? loc : DEFAULT_PREFS.locale
  return { theme, contrast, font, locale }
}

/** Encodes preferences as a compact, safe URL-query value for cookie storage. */
export function serializePrefs(prefs) {
  const clean = sanitizePrefs(prefs)
  const parts = [
    `theme=${encodeURIComponent(clean.theme)}`,
    `contrast=${encodeURIComponent(clean.contrast)}`,
    `font=${encodeURIComponent(clean.font)}`,
    `locale=${encodeURIComponent(clean.locale)}`,
  ]
  return parts.join('&')
}

/** Parses a compact cookie value (or legacy JSON string) into validated preferences. */
export function parsePrefs(raw) {
  if (typeof raw !== 'string' || !raw.trim()) return { ...DEFAULT_PREFS }
  const trimmed = raw.trim()
  if (trimmed.startsWith('{')) {
    try {
      return sanitizePrefs(JSON.parse(trimmed))
    } catch {
      return { ...DEFAULT_PREFS }
    }
  }
  const parsed = {}
  for (const pair of trimmed.split('&')) {
    const eq = pair.indexOf('=')
    if (eq <= 0) continue
    try {
      const k = decodeURIComponent(pair.slice(0, eq))
      const v = decodeURIComponent(pair.slice(eq + 1))
      if (k === 'theme' || k === 'contrast' || k === 'font' || k === 'locale') parsed[k] = v
    } catch { /* ignore malformed segments */ }
  }
  return sanitizePrefs(parsed)
}

/** Reads a named cookie from a `document.cookie` string. */
export function readCookie(cookieHeader, name = PREFS_COOKIE) {
  if (typeof cookieHeader !== 'string' || !cookieHeader) return null
  const prefix = `${name}=`
  for (const part of cookieHeader.split(';')) {
    const trimmed = part.trim()
    if (trimmed.startsWith(prefix)) {
      try {
        return decodeURIComponent(trimmed.slice(prefix.length))
      } catch {
        return trimmed.slice(prefix.length)
      }
    }
  }
  return null
}

/** Formats a `Set-Cookie` header string with `Path=/`, `SameSite=Lax`, and `Secure` on HTTPS. */
export function formatCookie(name, value, { maxAge = PREFS_MAX_AGE, secure = false } = {}) {
  const encoded = encodeURIComponent(String(value ?? ''))
  return `${name}=${encoded}; Path=/; Max-Age=${maxAge}; SameSite=Lax${secure ? '; Secure' : ''}`
}

/** Resolves `'system'` to `'light'` or `'dark'` using the browser's `prefers-color-scheme` media query. */
export function resolveTheme(theme, prefersLight = false) {
  if (theme === 'light' || theme === 'dark') return theme
  return prefersLight ? 'light' : 'dark'
}

function detectPrefersLight(win) {
  try {
    return Boolean(win?.matchMedia?.('(prefers-color-scheme: light)')?.matches)
  } catch {
    return false
  }
}

/** Applies theme, contrast, font, and locale attributes to `<html>`. */
export function applyPrefsToDocument(docNode, prefs, { prefersLight = false, browserLanguages = null } = {}) {
  const clean = sanitizePrefs(prefs)
  const resolvedTheme = resolveTheme(clean.theme, prefersLight)
  const resolvedLocale = setLocale(clean.locale, browserLanguages)
  const root = docNode?.documentElement
  if (root) {
    root.dataset.theme = resolvedTheme
    root.dataset.themeChoice = clean.theme
    root.dataset.contrast = clean.contrast
    root.dataset.font = clean.font
    root.style.colorScheme = resolvedTheme
  }
  applyLocaleToDocument(docNode, resolvedLocale)
  return { ...clean, resolvedTheme, resolvedLocale }
}

/**
 * Loads persisted preferences from cookie (falling back to localStorage), applies them to the document,
 * watches OS theme changes when `theme === 'system'`, and provides reactive `update()` / `reset()` helpers.
 */
export function createPrefsStore({
  docNode = typeof document !== 'undefined' ? document : null,
  win = typeof window !== 'undefined' ? window : null,
  storage = typeof localStorage !== 'undefined' ? localStorage : null,
  cookieName = PREFS_COOKIE,
} = {}) {
  const isHttps = Boolean(win?.location?.protocol === 'https:')

  function loadRaw() {
    try {
      const fromCookie = readCookie(docNode?.cookie ?? '', cookieName)
      if (fromCookie) return parsePrefs(fromCookie)
    } catch { /* ignore cookie access failures */ }
    try {
      const fromStorage = storage?.getItem?.(cookieName)
      if (fromStorage) return parsePrefs(fromStorage)
    } catch { /* ignore storage access failures */ }
    return { ...DEFAULT_PREFS }
  }

  function persist(next) {
    const encoded = serializePrefs(next)
    try {
      if (docNode) docNode.cookie = formatCookie(cookieName, encoded, { maxAge: PREFS_MAX_AGE, secure: isHttps })
    } catch { /* ignore cookie write failures (e.g. file://) */ }
    try {
      storage?.setItem?.(cookieName, encoded)
    } catch { /* ignore quota / private-mode failures */ }
  }

  function clearPersisted() {
    try {
      if (docNode) docNode.cookie = formatCookie(cookieName, '', { maxAge: 0, secure: isHttps })
    } catch { /* ignore */ }
    try {
      storage?.removeItem?.(cookieName)
    } catch { /* ignore */ }
  }

  let prefs = loadRaw()
  const listeners = new Set()

  function apply() {
    return applyPrefsToDocument(docNode, prefs, { prefersLight: detectPrefersLight(win) })
  }

  let state = apply()

  const emit = () => {
    state = apply()
    for (const fn of listeners) fn(state)
  }

  // Live-update when the OS switches between light and dark while theme is set to `system`.
  let mediaQuery = null
  let mediaListener = null
  try {
    mediaQuery = win?.matchMedia?.('(prefers-color-scheme: light)') ?? null
    if (mediaQuery) {
      mediaListener = () => { if (prefs.theme === 'system') emit() }
      if (mediaQuery.addEventListener) mediaQuery.addEventListener('change', mediaListener)
      else if (mediaQuery.addListener) mediaQuery.addListener(mediaListener)
    }
  } catch { /* ignore */ }

  return {
    get state() { return state },
    get prefs() { return { ...prefs } },
    update(patch) {
      prefs = sanitizePrefs({ ...prefs, ...patch })
      persist(prefs)
      emit()
      return state
    },
    reset() {
      prefs = { ...DEFAULT_PREFS }
      clearPersisted()
      emit()
      return state
    },
    onChange(fn) {
      listeners.add(fn)
      return () => listeners.delete(fn)
    },
    dispose() {
      if (mediaQuery && mediaListener) {
        if (mediaQuery.removeEventListener) mediaQuery.removeEventListener('change', mediaListener)
        else if (mediaQuery.removeListener) mediaQuery.removeListener(mediaListener)
      }
      listeners.clear()
    },
  }
}
