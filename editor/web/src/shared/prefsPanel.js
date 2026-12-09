// Shared accessible Preferences modal for Xali web editors (theme, colorblind/high contrast, monospace font, locale, cookies).

import { h } from './dom.js'
import { availableLocales, getLocaleInfo, t } from './i18n.js'
import { PREFS_COOKIE } from './prefs.js'

/**
 * Opens the shared Preferences dialog bound to [prefsStore].
 * Clicking the backdrop, pressing Escape, or clicking Close dismisses it.
 */
export function openPrefsDialog(prefsStore, { onNotice = null } = {}) {
  const existing = document.querySelector('.prefs-backdrop')
  if (existing) existing.remove()

  const backdrop = h('div', { class: 'prefs-backdrop', role: 'presentation' })
  const card = h('div', {
    class: 'prefs-dialog',
    role: 'dialog',
    'aria-modal': 'true',
    'aria-labelledby': 'prefs-dialog-title',
  })

  const close = () => {
    unsubscribe()
    document.removeEventListener('keydown', onKey)
    backdrop.remove()
  }

  const onKey = (e) => {
    if (e.key === 'Escape') {
      e.preventDefault()
      close()
    }
  }

  backdrop.addEventListener('click', (e) => {
    if (e.target === backdrop) close()
  })
  document.addEventListener('keydown', onKey)

  const render = () => {
    const st = prefsStore.state
    const resolvedThemeLabel = st.resolvedTheme === 'light' ? t('prefs.theme.light') : t('prefs.theme.dark')
    const resolvedLocaleInfo = getLocaleInfo(st.resolvedLocale)

    const segGroup = (groupLabel, options, current, onPick) => h(
      'div',
      { class: 'prefs-seg', role: 'radiogroup', 'aria-label': groupLabel },
      options.map(([value, label]) => h('button', {
        type: 'button',
        role: 'radio',
        'aria-checked': String(current === value),
        class: `prefs-seg-btn${current === value ? ' active' : ''}`,
        onclick: () => onPick(value),
      }, label)),
    )

    const localeSelect = h(
      'select',
      {
        class: 'prefs-select',
        'aria-label': t('prefs.locale.label'),
        onchange: (e) => prefsStore.update({ locale: e.target.value }),
      },
      h('option', { value: 'auto', selected: st.locale === 'auto' }, t('prefs.locale.auto', { resolved: resolvedLocaleInfo.nativeName })),
      availableLocales().map((loc) => h('option', {
        value: loc.code,
        selected: st.locale === loc.code,
      }, loc.nativeName === loc.name ? `${loc.name} (${loc.code})` : `${loc.nativeName} — ${loc.name} (${loc.code})`)),
    )

    card.replaceChildren(
      h('div', { class: 'prefs-head' },
        h('h3', { id: 'prefs-dialog-title' }, t('prefs.title')),
        h('button', { type: 'button', class: 'small', 'aria-label': t('prefs.close'), onclick: close }, '×'),
      ),
      h('div', { class: 'prefs-section' },
        h('div', { class: 'prefs-label' }, t('prefs.theme.label')),
        segGroup(
          t('prefs.theme.label'),
          [
            ['system', st.theme === 'system' ? t('prefs.theme.systemResolved', { mode: resolvedThemeLabel }) : t('prefs.theme.system')],
            ['dark', t('prefs.theme.dark')],
            ['light', t('prefs.theme.light')],
          ],
          st.theme,
          (theme) => prefsStore.update({ theme }),
        ),
        h('div', { class: 'prefs-hint' }, t('prefs.theme.hint')),
      ),
      h('div', { class: 'prefs-section' },
        h('div', { class: 'prefs-label' }, t('prefs.contrast.label')),
        segGroup(
          t('prefs.contrast.label'),
          [
            ['standard', t('prefs.contrast.standard')],
            ['colorblind', t('prefs.contrast.colorblind')],
            ['high', t('prefs.contrast.high')],
          ],
          st.contrast,
          (contrast) => prefsStore.update({ contrast }),
        ),
        h('div', { class: 'prefs-hint' }, t(`prefs.contrast.hint.${st.contrast}`)),
      ),
      h('div', { class: 'prefs-section' },
        h('div', { class: 'prefs-label' }, t('prefs.font.label')),
        segGroup(
          t('prefs.font.label'),
          [
            ['mono', t('prefs.font.mono')],
            ['sans', t('prefs.font.sans')],
          ],
          st.font,
          (font) => prefsStore.update({ font }),
        ),
        h('div', { class: 'prefs-hint' }, t('prefs.font.hint')),
      ),
      h('div', { class: 'prefs-section' },
        h('div', { class: 'prefs-label' }, t('prefs.locale.label')),
        localeSelect,
        h('div', { class: 'prefs-hint' }, t('prefs.locale.hint')),
      ),
      h('div', { class: 'prefs-cookie-box' },
        h('div', { class: 'prefs-label' }, t('prefs.cookies.label')),
        h('div', { class: 'prefs-hint' }, t('prefs.cookies.notice', { cookie: PREFS_COOKIE })),
      ),
      h('div', { class: 'prefs-actions' },
        h('button', {
          type: 'button',
          class: 'small danger',
          onclick: () => {
            prefsStore.reset()
            onNotice?.(t('prefs.cookies.cleared'))
          },
        }, t('prefs.reset')),
        h('button', { type: 'button', class: 'small primary', onclick: close }, t('prefs.close')),
      ),
    )
  }

  const unsubscribe = prefsStore.onChange(render)
  render()
  backdrop.append(card)
  document.body.append(backdrop)
  card.querySelector('button, select')?.focus()
  return { close }
}
