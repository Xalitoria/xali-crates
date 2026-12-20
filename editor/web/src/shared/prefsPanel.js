// Shared accessible Preferences modal and GDPR/ePrivacy opt-in cookie consent modal for Xali web editors.

import { h } from './dom.js'
import { availableLocales, getLocaleInfo, t } from './i18n.js'
import { openModal } from './modal.js'
import { PREFS_COOKIE } from './prefs.js'

/**
 * Opens the opt-in cookie consent modal when the user has not yet accepted or declined preference cookies.
 * Zero cookies are written unless the user explicitly clicks Accept.
 */
export function openCookieConsentModal(prefsStore, { onNotice = null } = {}) {
  if (!prefsStore.needsConsent) return null

  const card = h('div', {
    class: 'prefs-dialog prefs-consent',
    role: 'dialog',
    'aria-modal': 'true',
    'aria-labelledby': 'consent-dialog-title',
    'aria-describedby': 'consent-dialog-body',
  })

  let closeFn = () => {}
  const accept = () => {
    prefsStore.acceptCookies()
    closeFn()
    onNotice?.(t('prefs.cookies.accepted'))
  }
  const decline = () => {
    prefsStore.declineCookies()
    closeFn()
    onNotice?.(t('prefs.cookies.cleared'))
  }

  const acceptBtn = h('button', { type: 'button', class: 'small primary', onclick: accept }, t('consent.accept'))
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
          openPrefsDialog(prefsStore, { onNotice })
        },
      }, t('consent.customize')),
      h('div', { class: 'prefs-consent-choices' },
        h('button', { type: 'button', class: 'small', onclick: decline }, t('consent.decline')),
        acceptBtn,
      ),
    ),
  )

  const modal = openModal(card, {
    backdropClass: 'prefs-backdrop',
    closeOnBackdrop: false,
    onEscape: () => decline(),
    initialFocus: acceptBtn,
  })
  closeFn = modal.close
  return { close: modal.close }
}

/**
 * Opens the shared Preferences dialog bound to [prefsStore].
 * Clicking the backdrop, pressing Escape, or clicking Close dismisses it and restores focus.
 */
export function openPrefsDialog(prefsStore, { onNotice = null } = {}) {
  const card = h('div', {
    class: 'prefs-dialog',
    role: 'dialog',
    'aria-modal': 'true',
    'aria-labelledby': 'prefs-dialog-title',
  })

  let closeFn = () => {}

  const render = () => {
    const active = document.activeElement
    const focusKey = card.contains?.(active) ? active?.getAttribute?.('data-pref-focus') ?? null : null
    const st = prefsStore.state
    const resolvedThemeLabel = st.resolvedTheme === 'light' ? t('prefs.theme.light') : t('prefs.theme.dark')
    const locales = availableLocales()
    const resolvedLocaleInfo = getLocaleInfo(st.resolvedLocale)

    const segGroup = (groupKey, groupLabel, options, current, onPick) => {
      const buttons = options.map(([value, label], idx) => h('button', {
        type: 'button',
        role: 'radio',
        'aria-checked': String(current === value),
        tabIndex: current === value ? 0 : -1,
        'data-pref-focus': `${groupKey}:${value}`,
        class: `prefs-seg-btn${current === value ? ' active' : ''}`,
        onclick: () => onPick(value),
        onkeydown: (event) => {
          if (event.key !== 'ArrowRight' && event.key !== 'ArrowDown' && event.key !== 'ArrowLeft' && event.key !== 'ArrowUp') return
          event.preventDefault()
          const step = event.key === 'ArrowRight' || event.key === 'ArrowDown' ? 1 : -1
          const nextIdx = (idx + step + options.length) % options.length
          const nextVal = options[nextIdx][0]
          onPick(nextVal)
          queueMicrotask(() => card.querySelector?.(`[data-pref-focus="${groupKey}:${nextVal}"]`)?.focus?.())
        },
      }, label))
      return h('div', { class: 'prefs-seg', role: 'radiogroup', 'aria-label': groupLabel }, buttons)
    }

    const localeSection = locales.length > 1
      ? h('div', { class: 'prefs-section' },
          h('div', { class: 'prefs-label' }, t('prefs.locale.label')),
          h('select', {
            class: 'prefs-select',
            'aria-label': t('prefs.locale.label'),
            'data-pref-focus': 'locale',
            onchange: (e) => prefsStore.update({ locale: e.target.value }),
          },
          h('option', { value: 'auto', selected: st.locale === 'auto' }, t('prefs.locale.auto', { resolved: resolvedLocaleInfo.nativeName })),
          locales.map((loc) => h('option', {
            value: loc.code,
            selected: st.locale === loc.code,
          }, loc.nativeName === loc.name ? `${loc.name} (${loc.code})` : `${loc.nativeName} — ${loc.name} (${loc.code})`))),
          h('div', { class: 'prefs-hint' }, t('prefs.locale.hint')),
        )
      : null

    const cookieStatus = st.consent === 'accepted'
      ? t('prefs.cookies.statusAccepted', { cookie: PREFS_COOKIE })
      : st.consent === 'declined'
        ? t('prefs.cookies.statusDeclined')
        : t('prefs.cookies.statusUndecided')

    const cookieActionBtn = st.consent === 'accepted'
      ? h('button', {
          type: 'button',
          class: 'small danger',
          'data-pref-focus': 'cookie-action',
          onclick: () => {
            prefsStore.declineCookies()
            onNotice?.(t('prefs.cookies.cleared'))
          },
        }, t('prefs.cookies.withdrawBtn'))
      : h('button', {
          type: 'button',
          class: 'small primary',
          'data-pref-focus': 'cookie-action',
          onclick: () => {
            prefsStore.acceptCookies()
            onNotice?.(t('prefs.cookies.accepted'))
          },
        }, t('prefs.cookies.acceptBtn'))

    card.replaceChildren(
      h('div', { class: 'prefs-head' },
        h('h3', { id: 'prefs-dialog-title' }, t('prefs.title')),
        h('button', { type: 'button', class: 'small', 'aria-label': t('prefs.close'), 'data-pref-focus': 'close-x', onclick: () => closeFn() }, '×'),
      ),
      h('div', { class: 'prefs-section' },
        h('div', { class: 'prefs-label' }, t('prefs.theme.label')),
        segGroup(
          'theme',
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
          'contrast',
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
          'font',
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
      localeSection,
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
          'data-pref-focus': 'reset',
          onclick: () => {
            prefsStore.reset()
            onNotice?.(t('prefs.cookies.resetDone'))
          },
        }, t('prefs.reset')),
        h('button', { type: 'button', class: 'small primary', 'data-pref-focus': 'close', onclick: () => closeFn() }, t('prefs.close')),
      ),
    )

    if (focusKey) {
      card.querySelector?.(`[data-pref-focus="${focusKey}"]`)?.focus?.({ preventScroll: true })
    }
  }

  const unsubscribe = prefsStore.onChange(render)
  render()
  const modal = openModal(card, {
    backdropClass: 'prefs-backdrop',
    onClose: unsubscribe,
    initialFocus: (c) => c.querySelector?.('button[data-pref-focus="close-x"], button, select'),
  })
  closeFn = modal.close
  return { close: modal.close }
}
