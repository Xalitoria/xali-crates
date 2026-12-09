// Shared accessible Preferences modal and GDPR/ePrivacy opt-in cookie consent modal for Xali web editors.

import { h } from './dom.js'
import { availableLocales, getLocaleInfo, t } from './i18n.js'
import { PREFS_COOKIE } from './prefs.js'

/**
 * Opens the opt-in cookie consent modal when the user has not yet accepted or declined preference cookies.
 * Zero cookies are written unless the user explicitly clicks Accept.
 */
export function openCookieConsentModal(prefsStore, { onNotice = null } = {}) {
  if (!prefsStore.needsConsent) return null
  const existing = document.querySelector('.prefs-backdrop')
  if (existing) existing.remove()

  const backdrop = h('div', { class: 'prefs-backdrop', role: 'presentation' })
  const card = h('div', {
    class: 'prefs-dialog prefs-consent',
    role: 'dialog',
    'aria-modal': 'true',
    'aria-labelledby': 'consent-dialog-title',
    'aria-describedby': 'consent-dialog-body',
  })

  const close = () => {
    document.removeEventListener('keydown', onKey)
    backdrop.remove()
  }

  const accept = () => {
    prefsStore.acceptCookies()
    close()
    onNotice?.(t('prefs.cookies.accepted'))
  }

  const decline = () => {
    prefsStore.declineCookies()
    close()
    onNotice?.(t('prefs.cookies.cleared'))
  }

  // Pressing Escape declines (session-only) so users are never forced into accepting.
  const onKey = (e) => {
    if (e.key === 'Escape') {
      e.preventDefault()
      decline()
    }
  }
  document.addEventListener('keydown', onKey)

  card.replaceChildren(
    h('div', { class: 'prefs-head' },
      h('h3', { id: 'consent-dialog-title' }, t('consent.title')),
    ),
    h('p', { id: 'consent-dialog-body', class: 'prefs-consent-text' }, t('consent.body', { cookie: PREFS_COOKIE })),
    h('p', { class: 'prefs-hint' }, t('consent.declineNote')),
    h('div', { class: 'prefs-consent-actions' },
      h('button', {
        type: 'button',
        class: 'small',
        onclick: () => {
          close()
          openPrefsDialog(prefsStore, { onNotice })
        },
      }, t('consent.customize')),
      h('div', { class: 'prefs-consent-choices' },
        h('button', { type: 'button', class: 'small', onclick: decline }, t('consent.decline')),
        h('button', { type: 'button', class: 'small primary', onclick: accept }, t('consent.accept')),
      ),
    ),
  )

  backdrop.append(card)
  document.body.append(backdrop)
  card.querySelector('button.primary')?.focus()
  return { close }
}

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

    const cookieStatus = st.consent === 'accepted'
      ? t('prefs.cookies.statusAccepted', { cookie: PREFS_COOKIE })
      : st.consent === 'declined'
        ? t('prefs.cookies.statusDeclined')
        : t('prefs.cookies.statusUndecided')

    const cookieActionBtn = st.consent === 'accepted'
      ? h('button', {
          type: 'button',
          class: 'small danger',
          onclick: () => {
            prefsStore.declineCookies()
            onNotice?.(t('prefs.cookies.cleared'))
          },
        }, t('prefs.cookies.withdrawBtn'))
      : h('button', {
          type: 'button',
          class: 'small primary',
          onclick: () => {
            prefsStore.acceptCookies()
            onNotice?.(t('prefs.cookies.accepted'))
          },
        }, t('prefs.cookies.acceptBtn'))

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
        h('div', { class: 'prefs-cookie-head' },
          h('div', { class: 'prefs-label' }, t('prefs.cookies.label')),
          cookieActionBtn,
        ),
        h('div', { class: `prefs-cookie-status ${st.consent === 'accepted' ? 'good' : 'muted'}` }, cookieStatus),
        h('div', { class: 'prefs-hint' }, t('prefs.cookies.notice', { cookie: PREFS_COOKIE })),
      ),
      h('div', { class: 'prefs-actions' },
        h('button', {
          type: 'button',
          class: 'small',
          onclick: () => {
            prefsStore.reset()
            onNotice?.(t('prefs.cookies.resetDone'))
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
