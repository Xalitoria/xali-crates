// Lightweight, zero-dependency localization registry shared by Xali web editors.
// Ships with English (`en`) and supports registering additional locales (including RTL) at runtime or in future releases.

const EN_MESSAGES = Object.freeze({
  'prefs.button': 'Preferences',
  'prefs.buttonTitle': 'Theme, contrast, font, language, and cookies',
  'prefs.title': 'Editor Preferences',
  'prefs.close': 'Close',
  'prefs.reset': 'Reset Defaults',
  'prefs.theme.label': 'Theme',
  'prefs.theme.hint': 'Follows your operating system theme when set to System.',
  'prefs.theme.system': 'System',
  'prefs.theme.systemResolved': 'System ({mode})',
  'prefs.theme.dark': 'Dark',
  'prefs.theme.light': 'Light',
  'prefs.contrast.label': 'Contrast & Color Vision',
  'prefs.contrast.standard': 'Standard',
  'prefs.contrast.colorblind': 'Colorblind-Safe',
  'prefs.contrast.high': 'High Contrast',
  'prefs.contrast.hint.standard': 'Balanced contrast tuned for comfortable extended editing.',
  'prefs.contrast.hint.colorblind': 'Uses an Okabe-Ito blue/orange palette and stronger outlines distinguishable across red-green and blue-yellow vision deficiencies.',
  'prefs.contrast.hint.high': 'WCAG AAA contrast with crisp borders and prominent keyboard focus rings.',
  'prefs.font.label': 'Typography',
  'prefs.font.mono': 'Monospace',
  'prefs.font.sans': 'Sans-Serif',
  'prefs.font.hint': 'Monospace makes YAML/HOCON keys, placeholders, numbers, and punctuation easier to scan.',
  'prefs.locale.label': 'Language',
  'prefs.locale.auto': 'Auto ({resolved})',
  'prefs.locale.hint': 'Only English is currently bundled; additional locales activate automatically when registered.',
  'prefs.cookies.label': 'Cookies & Local Storage',
  'prefs.cookies.statusAccepted': 'Opted in — saved in cookie ({cookie}, 1 year).',
  'prefs.cookies.statusDeclined': 'Session only — no preference cookies are stored.',
  'prefs.cookies.statusUndecided': 'Not opted in yet — changes apply to this session only.',
  'prefs.cookies.notice': 'One optional functional cookie ({cookie}) stores theme, contrast, font, and language. Separately, the editor stores strictly functional unsaved drafts in localStorage, shared-session display names in sessionStorage, and resource-pack chunks in IndexedDB. No analytics or tracking cookies are used.',
  'prefs.cookies.acceptBtn': 'Accept Preference Cookie',
  'prefs.cookies.withdrawBtn': 'Withdraw & Clear Cookie',
  'prefs.cookies.cleared': 'Preference cookie cleared; using session-only mode.',
  'prefs.cookies.accepted': 'Preference cookie enabled.',
  'prefs.cookies.resetDone': 'Preferences reset to defaults.',
  'prefs.cookies.saved': 'Preferences saved.',
  'consent.title': 'Cookie Preferences',
  'consent.body': 'This editor can save your display preferences (theme, contrast/colorblind mode, font, and language) in a single functional browser cookie ({cookie}, stored for 1 year). Strictly functional unsaved drafts (localStorage), session display names (sessionStorage), and cached resource-pack chunks (IndexedDB) are kept locally in your browser. No analytics, ads, or third-party tracking cookies are used.',
  'consent.declineNote': 'If you decline, no preference cookies are set and the editor still works fully — your display choices will simply stay active for this session only.',
  'consent.accept': 'Accept Preference Cookie',
  'consent.decline': 'Decline (Session Only)',
  'consent.customize': 'Customize Display…',
  'code.ariaLabel': 'Configuration source',
  'hex.groupLabel': 'Hex color picker',
  'hex.triggerTitle': 'Click to change hex color (Alt+Shift+C)',
  'hex.inputLabel': 'Choose hex color',
  'combo.empty': 'No matching suggestions — custom values are accepted as typed.',
  'combo.showSuggestions': 'Show suggestions',
  'combo.showSuggestionsTitle': 'Show suggestions (Arrow keys + Tab or Enter to complete)',
})

/** @type {Map<string, {code: string, name: string, nativeName: string, dir: 'ltr'|'rtl', messages: Record<string, string>}>} */
const locales = new Map()

/** Registers (or extends) a locale dictionary so future translations can plug in cleanly. */
export function registerLocale(code, { name, nativeName = name, dir = 'ltr', messages = {} }) {
  const clean = normalizeCode(code)
  if (!clean) throw new Error('Locale code must not be empty')
  const existing = locales.get(clean)
  locales.set(clean, {
    code: clean,
    name: name || existing?.name || clean,
    nativeName: nativeName || existing?.nativeName || name || clean,
    dir: dir === 'rtl' ? 'rtl' : 'ltr',
    messages: { ...(existing?.messages ?? {}), ...messages },
  })
}

registerLocale('en', {
  name: 'English',
  nativeName: 'English',
  dir: 'ltr',
  messages: EN_MESSAGES,
})

let activeLocale = 'en'

export function normalizeCode(code) {
  return String(code ?? '').trim().toLowerCase().replace(/_/g, '-')
}

/** Lists all registered locales sorted with English first. */
export function availableLocales() {
  return [...locales.values()]
    .map(({ code, name, nativeName, dir }) => ({ code, name, nativeName, dir }))
    .sort((a, b) => (a.code === 'en' ? -1 : b.code === 'en' ? 1 : a.code.localeCompare(b.code)))
}

/** Resolves a requested locale (`'auto'` or a tag like `'en-US'`) to the best registered locale code. */
export function resolveLocale(requested = 'auto', browserLanguages = null) {
  const req = normalizeCode(requested)
  if (req && req !== 'auto') {
    if (locales.has(req)) return req
    const base = req.split('-')[0]
    if (locales.has(base)) return base
  }
  const langs = Array.isArray(browserLanguages)
    ? browserLanguages
    : (typeof navigator !== 'undefined'
        ? (Array.isArray(navigator.languages) && navigator.languages.length > 0 ? navigator.languages : [navigator.language])
        : ['en'])
  for (const raw of langs) {
    const clean = normalizeCode(raw)
    if (!clean) continue
    if (locales.has(clean)) return clean
    const base = clean.split('-')[0]
    if (locales.has(base)) return base
  }
  return 'en'
}

export function getLocale() {
  return activeLocale
}

export function getLocaleInfo(code = activeLocale) {
  return locales.get(normalizeCode(code)) ?? locales.get('en')
}

export function setLocale(requested = 'auto', browserLanguages = null) {
  activeLocale = resolveLocale(requested, browserLanguages)
  return activeLocale
}

/** Translates [key] using the active locale (falling back to English, then the key itself) with `{name}` substitution. */
export function t(key, vars = null, localeOverride = null) {
  const code = localeOverride ? resolveLocale(localeOverride) : activeLocale
  const primary = locales.get(code)?.messages
  const fallback = locales.get('en')?.messages
  const template = (primary && Object.hasOwn(primary, key) ? primary[key] : null)
    ?? (fallback && Object.hasOwn(fallback, key) ? fallback[key] : null)
    ?? String(key)
  if (!vars) return template
  return template.replace(/\{([a-zA-Z0-9_.-]+)\}/g, (match, name) => (
    Object.hasOwn(vars, name) && vars[name] !== undefined && vars[name] !== null ? String(vars[name]) : match
  ))
}

/** Updates `<html lang="..." dir="...">` to match the active locale. */
export function applyLocaleToDocument(docNode, localeCode = activeLocale) {
  const root = docNode?.documentElement
  if (!root) return
  const info = getLocaleInfo(localeCode)
  root.lang = info.code
  root.dir = info.dir
}
