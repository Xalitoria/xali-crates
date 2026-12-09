// Cookie-backed UI preferences shared across Xali web editors with explicit opt-in cookie consent:
// theme (system / dark / light), contrast (standard / colorblind / high), typography (mono / sans), and locale.
// Zero cookies or persistent preference storage are written until the user explicitly opts in.

import { applyLocaleToDocument, normalizeCode, setLocale } from './i18n.js'

export const PREFS_COOKIE = 'xali_editor_prefs'
export const CONSENT_SESSION_KEY = 'xali_editor_cookie_consent'
export const PREFS_MAX_AGE = 60 * 60 * 24 * 365 // 1 year

export const THEMES = Object.freeze(['system', 'dark', 'light'])
export const CONTRASTS = Object.freeze(['standard', 'colorblind', 'high'])
export const FONTS = Object.freeze(['mono', 'sans'])
export const CONSENT_STATES = Object.freeze(['undecided', 'accepted', 'declined'])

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

/** Encodes consented preferences as a compact, safe URL-query value for cookie storage. */
export function serializePrefs(prefs, { consent = 'accepted' } = {}) {
  const clean = sanitizePrefs(prefs)
  const parts = [
    `consent=${encodeURIComponent(consent === 'accepted' ? 'accepted' : 'declined')}`,
    `theme=${encodeURIComponent(clean.theme)}`,
    `contrast=${encodeURIComponent(clean.contrast)}`,
    `font=${encodeURIComponent(clean.font)}`,
    `locale=${encodeURIComponent(clean.locale)}`,
  ]
  return parts.join('&')
}

/** Parses a compact cookie value (or legacy JSON string) into validated preferences + consent flag. */
export function parsePrefsWithConsent(raw) {
  if (typeof raw !== 'string' || !raw.trim()) return { prefs: { ...DEFAULT_PREFS }, consent: 'undecided' }
  const trimmed = raw.trim()
  if (trimmed.startsWith('{')) {
    try {
      const obj = JSON.parse(trimmed)
      return {
        prefs: sanitizePrefs(obj),
        consent: obj?.consent === 'accepted' ? 'accepted' : 'undecided',
      }
    } catch {
      return { prefs: { ...DEFAULT_PREFS }, consent: 'undecided' }
    }
  }
  const parsed = {}
  let consent = 'undecided'
  for (const pair of trimmed.split('&')) {
    const eq = pair.indexOf('=')
    if (eq <= 0) continue
    try {
      const k = decodeURIComponent(pair.slice(0, eq))
      const v = decodeURIComponent(pair.slice(eq + 1))
      if (k === 'consent' && v === 'accepted') consent = 'accepted'
      else if (k === 'theme' || k === 'contrast' || k === 'font' || k === 'locale') parsed[k] = v
    } catch { /* ignore malformed segments */ }
  }
  return { prefs: sanitizePrefs(parsed), consent }
}

/** Parses a compact cookie value (or legacy JSON string) into validated preferences. */
export function parsePrefs(raw) {
  return parsePrefsWithConsent(raw).prefs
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
 * Loads consented preferences from cookie (falling back to localStorage), applies them to the document,
 * watches OS theme changes when `theme === 'system'`, and enforces opt-in cookie compliance:
 * nothing is written to cookies or localStorage until `acceptCookies()` is called.
 */
export function createPrefsStore({
  docNode = typeof document !== 'undefined' ? document : null,
  win = typeof window !== 'undefined' ? window : null,
  storage = typeof localStorage !== 'undefined' ? localStorage : null,
  session = typeof sessionStorage !== 'undefined' ? sessionStorage : null,
  cookieName = PREFS_COOKIE,
} = {}) {
  const isHttps = Boolean(win?.location?.protocol === 'https:')

  function loadInitial() {
    try {
      const fromCookie = readCookie(docNode?.cookie ?? '', cookieName)
      if (fromCookie) {
        const parsed = parsePrefsWithConsent(fromCookie)
        if (parsed.consent === 'accepted') return parsed
      }
    } catch { /* ignore cookie access failures */ }
    try {
      const fromStorage = storage?.getItem?.(cookieName)
      if (fromStorage) {
        const parsed = parsePrefsWithConsent(fromStorage)
        if (parsed.consent === 'accepted') return parsed
      }
    } catch { /* ignore storage access failures */ }
    try {
      if (session?.getItem?.(CONSENT_SESSION_KEY) === 'declined') {
        return { prefs: { ...DEFAULT_PREFS }, consent: 'declined' }
      }
    } catch { /* ignore sessionStorage errors */ }
    return { prefs: { ...DEFAULT_PREFS }, consent: 'undecided' }
  }

  function persist(next) {
    const encoded = serializePrefs(next, { consent: 'accepted' })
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

  const initial = loadInitial()
  let prefs = initial.prefs
  let consent = initial.consent
  const listeners = new Set()

  function apply() {
    const applied = applyPrefsToDocument(docNode, prefs, { prefersLight: detectPrefersLight(win) })
    return { ...applied, consent }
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
    get consent() { return consent },
    get needsConsent() { return consent === 'undecided' },
    acceptCookies() {
      consent = 'accepted'
      try { session?.removeItem?.(CONSENT_SESSION_KEY) } catch { /* ignore */ }
      persist(prefs)
      emit()
      return state
    },
    declineCookies() {
      consent = 'declined'
      clearPersisted()
      try { session?.setItem?.(CONSENT_SESSION_KEY, 'declined') } catch { /* ignore */ }
      emit()
      return state
    },
    update(patch) {
      prefs = sanitizePrefs({ ...prefs, ...patch })
      // Only persist when the user has explicitly opted into the preference cookie.
      if (consent === 'accepted') persist(prefs)
      emit()
      return state
    },
    reset() {
      prefs = { ...DEFAULT_PREFS }
      if (consent === 'accepted') persist(prefs)
      else clearPersisted()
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
