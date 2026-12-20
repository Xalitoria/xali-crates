// Dedicated visual editor tab for XaliCrates crate configurations (crates/<id>.yml).

import { el, renderObjectForm } from './form.js'
import { isSafeId, rewardProbabilities } from './check.js'
import { defaultObject, starterCrate } from './schema.js'
import { renderEnv, renderItemIcon, renderItemTooltip } from './renderer.js'
import { plain } from './shared/mctext.js'
import { confirmModal, promptModal } from './shared/modal.js'
import { mcTextCanvas } from './shared/textpreview.js'
import { isPlainObject, isSafeKey, ownPlain, safeText } from './shared/util.js'

const SWATCH_COLORS = ['#b87cff', '#5b9dff', '#4cc38a', '#e5b84b', '#f06a6a', '#4dd0e1', '#f06292', '#aed581', '#ffb74d', '#90a4ae']
// Okabe-Ito colorblind-safe categorical palette for reward odds bars and cards.
const SWATCH_COLORS_CB = ['#0072B2', '#E69F00', '#56B4E9', '#D55E00', '#009E73', '#CC79A7', '#F0E442', '#882255', '#44AA99', '#999933']
const swatchColors = () => (typeof document !== 'undefined' && document.documentElement?.dataset?.contrast === 'colorblind' ? SWATCH_COLORS_CB : SWATCH_COLORS)

export class CratesTab {
  constructor({ schema, store, getInfo, onDeleteRemote, onToast, onCommitFields = null, getSessionToken = null, isSessionCurrent = null, isReservedId = null }) {
    this.schema = schema
    this.store = store
    this.getInfo = getInfo
    this.onDeleteRemote = onDeleteRemote
    this.onToast = onToast
    this.onCommitFields = onCommitFields
    this.getSessionToken = getSessionToken
    this.isSessionCurrent = isSessionCurrent
    this.isReservedId = isReservedId
    this.subtab = 'overview'
    this.selectedReward = null
    this.filter = ''
    this.rewardFilter = ''
  }

  /** Navigates directly to the subtab (and reward, if applicable) referenced by a validation problem path. */
  jumpToPath(path) {
    this.onCommitFields?.()
    const p = safeText(path)
    if (p.startsWith('rewards.')) {
      this.subtab = 'rewards'
      const rid = p.split('.')[1]
      if (rid && ownPlain(this.store.activeDocument()?.rewards, rid)) this.selectedReward = rid
    } else if (p.startsWith('hologram') || p.startsWith('crate-item') || p.startsWith('crate-protection') || p.startsWith('key') || p.startsWith('display')) {
      this.subtab = 'items'
    } else if (p.startsWith('ambient') || p.startsWith('effects') || p.startsWith('tiers')) {
      this.subtab = 'effects'
    } else if (p.startsWith('menus') || p.startsWith('lucky-chest')) {
      this.subtab = 'extras'
    } else {
      this.subtab = 'overview'
    }
    this.store.emit()
  }

  render() {
    const info = this.getInfo()
    const readOnly = Boolean(info?.readOnly)
    const root = el('div', { class: 'workspace' })

    // Left sidebar: crate list (filter updates list in-place without losing input focus)
    const sidebar = el('aside', { class: 'sidebar' })
    const head = el('div', { class: 'side-head' }, el('h2', {}, 'Crates'))
    if (!readOnly) {
      head.append(el('button', {
        class: 'small primary',
        onClick: () => this.createCrate(),
      }, '+ New'))
    }
    sidebar.append(head)

    const body = el('div', { class: 'side-body', 'data-scroll-key': 'crates-sidebar' })
    const listWrap = el('div', { class: 'crate-list-items' })

    const fillList = () => {
      const q = this.filter.trim().toLowerCase()
      const ids = Object.keys(this.store.crates).sort().filter((id) => {
        if (!q) return true
        const dn = plain(this.store.crates[id]?.['display-name'] ?? '').toLowerCase()
        return id.includes(q) || dn.includes(q)
      })
      if (ids.length === 0) {
        listWrap.replaceChildren(el('div', { class: 'muted', style: 'padding:8px;font-size:12px' }, 'No matching crates.'))
        return
      }
      const rows = ids.map((id) => {
        const crate = this.store.crates[id]
        const active = this.store.active.kind === 'crate' && this.store.active.id === id
        const dirty = this.store.isDirty('crate', id)
        const isMulti = crate?.['multi-crate']?.enabled === true
        const rewardCount = crate?.rewards && typeof crate.rewards === 'object' && !Array.isArray(crate.rewards) ? Object.keys(crate.rewards).length : 0
        return el('button', {
          class: `doc-row${active ? ' active' : ''}`,
          onClick: () => { this.onCommitFields?.(); this.selectedReward = null; this.store.select('crate', id) },
        },
          el('div', { class: 'doc-icon' }, renderItemIcon(crate?.['crate-item'] ?? { material: 'chest' }, 1.5, { contain: true })),
          el('div', { style: 'min-width:0;flex:1' },
            el('div', { style: 'font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap' }, id, dirty ? el('span', { class: 'dirty' }, ' •') : ''),
            el('div', { class: 'meta' }, isMulti ? 'Multi-Crate' : `${safeText(crate?.obtain, 'STATIC')} · ${rewardCount} rewards`),
          ),
          el('span', { class: `tag${crate?.enabled === false ? ' warn' : ' good'}` }, crate?.enabled === false ? 'OFF' : 'ON'),
        )
      })
      listWrap.replaceChildren(...rows)
    }

    const filterInput = el('input', {
      type: 'text',
      placeholder: 'Filter crates…',
      value: this.filter,
      'data-field-key': 'crates.filter',
      'data-transient': 'true',
      onInput: (e) => {
        this.filter = e.target.value
        fillList()
      },
    })
    fillList()
    body.append(filterInput, listWrap)
    sidebar.append(body)
    root.append(sidebar)

    // Main crate editor content
    const main = el('section', { class: 'content', 'data-scroll-key': 'crates-content' })
    const activeId = this.store.active.kind === 'crate' ? this.store.active.id : Object.keys(this.store.crates)[0]
    const crate = activeId && isSafeKey(activeId) ? ownPlain(this.store.crates, activeId) : null

    if (!crate) {
      main.append(el('div', { class: 'card' },
        el('h3', {}, 'No crate selected'),
        el('p', { class: 'muted' }, 'Create a crate from the sidebar or import a YAML file.'),
      ))
      root.append(main)
      return root
    }

    const mutate = (fn) => this.store.mutateActive(fn)

    // Crate banner & subtabs
    const banner = el('div', { class: 'crate-banner' },
      el('div', { class: 'crate-banner-icon' }, renderItemIcon(crate['crate-item'] ?? { material: 'chest' }, 2.5, { contain: true })),
      el('div', { style: 'min-width:0' },
        el('div', { class: 'crate-banner-title' }, mcTextCanvas(renderEnv.text, safeText(crate['display-name']) || activeId, { scale: 2.5, color: '#ffffff', shadow: true })),
        el('div', { class: 'muted mono', style: 'font-size:12px' }, `crates/${activeId}.yml`),
      ),
      el('div', { style: 'flex:1' }),
    )
    if (!readOnly) {
      banner.append(
        el('button', { class: 'small', onClick: () => this.duplicateCrate(activeId, crate) }, 'Duplicate'),
        el('button', { class: 'small danger', onClick: () => this.deleteCrate(activeId) }, 'Delete'),
      )
    }
    main.append(banner)

    const subtabs = el('div', { class: 'subtabs' })
    const tabs = [
      ['overview', 'Overview & Opening'],
      ['items', 'Items & Hologram'],
      ['rewards', `Rewards (${crate.rewards && typeof crate.rewards === 'object' && !Array.isArray(crate.rewards) ? Object.keys(crate.rewards).length : 0})`],
      ['effects', 'Effects & Tiers'],
      ['extras', 'Lucky Chest & Menus'],
    ]
    for (const [key, label] of tabs) {
      subtabs.append(el('button', {
        class: this.subtab === key ? 'active' : '',
        onClick: () => { this.onCommitFields?.(); this.subtab = key; this.store.emit() },
      }, label))
    }
    main.append(subtabs)

    if (this.subtab === 'overview') main.append(this.renderOverview(activeId, crate, mutate, readOnly))
    else if (this.subtab === 'items') main.append(this.renderItemsAndHologram(activeId, crate, mutate, readOnly))
    else if (this.subtab === 'rewards') main.append(this.renderRewards(activeId, crate, mutate, readOnly))
    else if (this.subtab === 'effects') main.append(this.renderEffects(activeId, crate, mutate, readOnly))
    else if (this.subtab === 'extras') main.append(this.renderExtras(activeId, crate, mutate, readOnly))

    root.append(main)
    return root
  }

  formCtx(activeCrateId, activeRewardId = null) {
    return {
      store: this.store,
      info: this.getInfo(),
      schema: this.schema,
      activeCrateId,
      activeRewardId,
    }
  }

  renderOverview(activeId, crate, mutate, readOnly) {
    const wrap = el('div', { style: 'display:flex;flex-direction:column;gap:14px' })
    const info = this.getInfo()
    const ctx = this.formCtx(activeId)
    const fallbackIds = info?.builtinAnimations ?? this.schema?.builtinAnimations ?? []
    const providedFileIds = info?.providedAnimations ?? this.schema?.providedAnimations ?? []
    const providedSet = new Set([...fallbackIds, ...providedFileIds])
    const allAnimIds = new Set([...fallbackIds, ...Object.keys(this.store.animations)])
    let providedCount = 0
    let customCount = 0
    for (const id of allAnimIds) {
      if (providedSet.has(id)) providedCount += 1
      else customCount += 1
    }

    wrap.append(el('div', { class: 'card' },
      el('div', { class: 'card-head' }, el('h3', {}, 'General')),
      renderObjectForm({
        schema: this.schema,
        typeName: 'CrateConfig',
        value: crate,
        readOnly,
        ctx,
        onlyKeys: ['enabled', 'display-name', 'obtain', 'permission'],
        onChange: (next) => mutate((c) => Object.assign(c, {
          enabled: next.enabled,
          'display-name': next['display-name'],
          obtain: next.obtain,
          permission: next.permission,
        })),
      }),
    ))

    wrap.append(el('div', { class: 'card' },
      el('div', { class: 'card-head' },
        el('h3', {}, 'Opening & Animation'),
        el('span', { class: 'muted', style: 'font-size:12px' },
          customCount > 0 ? `${providedCount} provided · ${customCount} custom` : `${providedCount} provided`),
      ),
      renderObjectForm({
        schema: this.schema,
        typeName: 'OpeningConfig',
        value: crate.opening ?? {},
        readOnly,
        ctx,
        onChange: (next) => mutate((c) => { c.opening = next }),
      }),
    ))

    wrap.append(el('div', { class: 'grid-2' },
      el('div', { class: 'card' },
        el('div', { class: 'card-head' }, el('h3', {}, 'Cooldown')),
        renderObjectForm({
          schema: this.schema,
          typeName: 'CooldownConfig',
          value: crate.cooldown ?? {},
          readOnly,
          ctx,
          onChange: (next) => mutate((c) => { c.cooldown = next }),
        }),
      ),
      el('div', { class: 'card' },
        el('div', { class: 'card-head' }, el('h3', {}, 'Economy Cost')),
        renderObjectForm({
          schema: this.schema,
          typeName: 'CostConfig',
          value: crate.cost ?? {},
          readOnly,
          ctx,
          onChange: (next) => mutate((c) => { c.cost = next }),
        }),
      ),
    ))

    wrap.append(el('div', { class: 'card' },
      el('div', { class: 'card-head' }, el('h3', {}, 'Reroll')),
      renderObjectForm({
        schema: this.schema,
        typeName: 'RerollConfig',
        value: crate.reroll ?? {},
        readOnly,
        ctx,
        onChange: (next) => mutate((c) => { c.reroll = next }),
      }),
    ))

    wrap.append(el('div', { class: 'card' },
      el('div', { class: 'card-head' }, el('h3', {}, 'Multi-Crate Selector')),
      renderObjectForm({
        schema: this.schema,
        typeName: 'MultiCrateConfig',
        value: crate['multi-crate'] ?? { enabled: false, crates: [] },
        readOnly,
        ctx,
        onChange: (next) => mutate((c) => { c['multi-crate'] = next }),
      }),
    ))

    return wrap
  }

  itemPreviewBanner(itemSpec, label) {
    const spec = itemSpec ?? { material: 'chest' }
    const tip = renderItemTooltip(spec, 2)
    return el('div', { class: 'item-preview-card' },
      el('div', { class: 'item-preview-slot' }, renderItemIcon(spec, 2.5, { contain: true })),
      el('div', { class: 'item-preview-tip' },
        el('div', { class: 'muted', style: 'font-size:11px;margin-bottom:4px' }, label),
        tip,
      ),
    )
  }

  renderItemsAndHologram(activeId, crate, mutate, readOnly) {
    const wrap = el('div', { style: 'display:flex;flex-direction:column;gap:14px' })
    const ctx = this.formCtx(activeId)

    // Live Hologram Preview
    const holoLines = Array.isArray(crate.hologram?.lines) ? crate.hologram.lines : []
    const holoBox = el('div', { class: 'holo-preview' })
    if (crate.hologram?.enabled !== false && holoLines.length > 0) {
      for (const line of holoLines) {
        holoBox.append(el('div', { class: 'holo-line' }, mcTextCanvas(renderEnv.text, safeText(line), { scale: 2, color: '#ffffff', shadow: true, align: 'center' })))
      }
    } else {
      holoBox.append(el('div', { class: 'muted' }, 'Hologram disabled or no lines configured'))
    }

    wrap.append(el('div', { class: 'card' },
      el('div', { class: 'card-head' }, el('h3', {}, 'Hologram (Native TextDisplay)')),
      holoBox,
      renderObjectForm({
        schema: this.schema,
        typeName: 'HologramConfig',
        value: crate.hologram ?? {},
        readOnly,
        ctx,
        onChange: (next) => mutate((c) => { c.hologram = next }),
      }),
    ))

    wrap.append(el('div', { class: 'grid-2' },
      el('div', { class: 'card' },
        el('div', { class: 'card-head' }, el('h3', {}, 'Crate Item')),
        this.itemPreviewBanner(crate['crate-item'], 'Crate item tooltip preview'),
        renderObjectForm({
          schema: this.schema,
          typeName: 'CrateItem',
          value: crate['crate-item'] ?? {},
          readOnly,
          ctx,
          pathPrefix: 'crate.crate-item',
          onChange: (next) => mutate((c) => { c['crate-item'] = next }),
        }),
        el('div', { class: 'card-head', style: 'margin-top:14px' }, el('h3', {}, 'Crate Item Protection')),
        renderObjectForm({
          schema: this.schema,
          typeName: 'ItemProtectionOverride',
          value: crate['crate-protection'] ?? {},
          readOnly,
          ctx,
          onChange: (next) => mutate((c) => { c['crate-protection'] = next }),
        }),
      ),
      el('div', { class: 'card' },
        el('div', { class: 'card-head' }, el('h3', {}, 'Key Configuration')),
        this.itemPreviewBanner(crate.key?.item ?? { material: 'tripwire_hook' }, 'Key item tooltip preview'),
        renderObjectForm({
          schema: this.schema,
          typeName: 'KeyConfig',
          value: crate.key ?? {},
          readOnly,
          ctx,
          onChange: (next) => mutate((c) => { c.key = next }),
        }),
      ),
    ))

    wrap.append(el('div', { class: 'card' },
      el('div', { class: 'card-head' }, el('h3', {}, 'World Display')),
      renderObjectForm({
        schema: this.schema,
        typeName: 'CrateDisplayConfig',
        value: crate.display ?? {},
        readOnly,
        ctx,
        onChange: (next) => mutate((c) => { c.display = next }),
      }),
    ))

    return wrap
  }

  renderRewards(activeId, crate, mutate, readOnly) {
    const wrap = el('div', { style: 'display:flex;flex-direction:column;gap:14px' })
    const rewards = crate.rewards && typeof crate.rewards === 'object' && !Array.isArray(crate.rewards) ? crate.rewards : {}
    const entries = Object.entries(rewards)
    const { totalWeight, percentages } = rewardProbabilities(crate)

    if (!this.selectedReward || !ownPlain(rewards, this.selectedReward)) {
      this.selectedReward = (entries.find(([k, v]) => isSafeKey(k) && isPlainObject(v)) ?? entries.find(([, v]) => isPlainObject(v)))?.[0] ?? null
    }

    // Probability distribution bar card
    const barCard = el('div', { class: 'card' })
    const barHead = el('div', { class: 'card-head' },
      el('h3', {}, `Reward Odds (Total Weight: ${totalWeight.toFixed(1)})`),
    )
    if (!readOnly) {
      barHead.append(el('button', {
        class: 'small primary',
        onClick: () => {
          this.onCommitFields?.()
          let i = entries.length + 1
          while (Object.hasOwn(rewards, `reward_${i}`)) i++
          const rid = `reward_${i}`
          mutate((c) => {
            c.rewards = c.rewards && typeof c.rewards === 'object' && !Array.isArray(c.rewards) ? c.rewards : {}
            c.rewards[rid] = defaultObject(this.schema, 'RewardConfig')
          })
          this.selectedReward = rid
          this.store.emit()
        },
      }, '+ Add Reward'))
    }
    barCard.append(barHead)

    const swatches = swatchColors()
    const bar = el('div', { class: 'prob-bar' })
    entries.forEach(([rid, r], idx) => {
      if (!r || typeof r !== 'object' || Array.isArray(r) || r['fallback-only'] || r.guaranteed) return
      const pct = Object.hasOwn(percentages, rid) ? percentages[rid] : 0
      if (pct <= 0) return
      const color = swatches[idx % swatches.length]
      bar.append(el('div', {
        class: `prob-seg${this.selectedReward === rid ? ' active' : ''}`,
        style: `width:${pct}%;background:${color}`,
        title: `${rid}: ${pct.toFixed(2)}% (weight ${safeText(r.weight, '0')})`,
        onClick: () => { this.onCommitFields?.(); this.selectedReward = rid; this.store.emit() },
      }))
    })
    barCard.append(bar)
    wrap.append(barCard)

    // Split view: filterable list on left, inspector on right
    const split = el('div', { class: 'rewards-split' })
    const listCol = el('div', { style: 'display:flex;flex-direction:column;gap:8px' })
    const list = el('div', { class: 'reward-list' })

    const fillRewards = () => {
      const q = this.rewardFilter.trim().toLowerCase()
      const cards = []
      entries.forEach(([rid, r], idx) => {
        const title = plain(r?.['display-item']?.name || '') || rid
        const rawMat = r?.['display-item']?.material
        const mat = typeof rawMat === 'string' && rawMat ? rawMat : 'diamond'
        if (q && !rid.toLowerCase().includes(q) && !title.toLowerCase().includes(q) && !mat.toLowerCase().includes(q)) return
        const pct = Object.hasOwn(percentages, rid) ? percentages[rid] : 0
        const color = swatches[idx % swatches.length]
        const tags = []
        if (typeof r?.rarity === 'string' && r.rarity && r.rarity !== 'default') tags.push(el('span', { class: 'tag accent' }, r.rarity))
        if (r?.guaranteed) tags.push(el('span', { class: 'tag good' }, 'GUARANTEED'))
        if (r?.['fallback-only']) tags.push(el('span', { class: 'tag warn' }, 'FALLBACK'))
        if (r?.redeem?.mode === 'ALWAYS' || r?.redeem?.voucher) tags.push(el('span', { class: 'tag' }, 'REDEEM'))
        if (Array.isArray(r?.commands) && r.commands.length > 0) tags.push(el('span', { class: 'tag' }, `${r.commands.length} cmd`))

        cards.push(el('button', {
          class: `reward-card${this.selectedReward === rid ? ' active' : ''}`,
          onClick: () => { this.onCommitFields?.(); this.selectedReward = rid; this.store.emit() },
        },
          el('div', { class: 'reward-swatch', style: `background:${color}` }),
          el('div', { class: 'reward-icon' }, renderItemIcon(r?.['display-item'] ?? { material: 'diamond' }, 2, { contain: true })),
          el('div', { style: 'min-width:0' },
            el('div', { style: 'font-weight:600;overflow:hidden;text-overflow:ellipsis;white-space:nowrap' }, title),
            el('div', { class: 'muted mono', style: 'font-size:11px;margin-bottom:3px' }, `${rid} · ${mat}`),
            el('div', {}, ...tags),
          ),
          el('div', { class: 'reward-pct' },
            el('div', {}, r?.guaranteed ? '100%' : `${pct.toFixed(pct < 1 ? 2 : 1)}%`),
            el('div', { class: 'muted', style: 'font-size:11px;font-weight:400' }, `w=${safeText(r?.weight, '10')}`),
          ),
        ))
      })
      if (cards.length === 0) {
        list.replaceChildren(el('div', { class: 'muted', style: 'padding:8px;font-size:12px' }, 'No matching rewards.'))
      } else {
        list.replaceChildren(...cards)
      }
    }

    if (entries.length > 4) {
      listCol.append(el('input', {
        type: 'text',
        placeholder: 'Filter rewards by id, name, or material…',
        value: this.rewardFilter,
        'data-field-key': 'crates.reward-filter',
        'data-transient': 'true',
        onInput: (e) => {
          this.rewardFilter = e.target.value
          fillRewards()
        },
      }))
    }
    fillRewards()
    listCol.append(list)
    split.append(listCol)

    // Inspector
    const inspector = el('div', { class: 'card' })
    const rid = this.selectedReward
    const reward = rid ? ownPlain(rewards, rid) : null
    if (reward) {
      const head = el('div', { class: 'card-head' },
        el('h3', {}, `Reward: ${rid}`),
      )
      if (!readOnly) {
        const actions = el('div', { style: 'display:flex;gap:6px;flex-wrap:wrap' },
          el('button', {
            class: 'small',
            onClick: () => {
              this.onCommitFields?.()
              let i = 2
              while (!isSafeKey(`${rid}_${i}`) || Object.hasOwn(rewards, `${rid}_${i}`)) i++
              const nextId = `${rid}_${i}`
              mutate((c) => {
                if (!isPlainObject(c.rewards)) return
                c.rewards[nextId] = structuredClone(ownPlain(c.rewards, rid) ?? reward)
              })
              this.selectedReward = nextId
              this.onToast?.(`Duplicated reward as '${nextId}'`)
              this.store.emit()
            },
          }, 'Duplicate'),
          el('button', {
            class: 'small',
            onClick: async () => {
              this.onCommitFields?.()
              const session = this.getSessionToken?.() ?? null
              const nextId = await promptModal({
                title: `Rename reward '${rid}'`,
                initialValue: rid,
                placeholder: 'reward_id',
                confirmText: 'Rename',
                validate: (v) => {
                  const clean = v.toLowerCase()
                  if (!isSafeId(clean)) return 'Use lowercase letters, digits, - or _ (reserved names are not allowed).'
                  if (clean !== rid && Object.hasOwn(rewards, clean)) return `Reward '${clean}' already exists.`
                  return null
                },
              })
              if (!nextId) return
              if (session && this.isSessionCurrent && !this.isSessionCurrent(session)) return
              if (this.store.active.kind !== 'crate' || this.store.active.id !== activeId) return
              const clean = nextId.toLowerCase()
              if (clean === rid) return
              mutate((c) => {
                if (!isPlainObject(c.rewards) || !isSafeKey(clean) || !Object.hasOwn(c.rewards, rid) || Object.hasOwn(c.rewards, clean)) return
                const entries = []
                for (const [k, v] of Object.entries(c.rewards)) {
                  const nextReward = structuredClone(v)
                  if (isPlainObject(nextReward?.fallback) && nextReward.fallback.reward === rid) nextReward.fallback.reward = clean
                  if (Array.isArray(nextReward?.['linked-rewards'])) {
                    nextReward['linked-rewards'] = nextReward['linked-rewards'].map((r) => (r === rid ? clean : r))
                  }
                  if (Array.isArray(nextReward?.['shulker-contents'])) {
                    nextReward['shulker-contents'] = nextReward['shulker-contents'].map((r) => (r === rid ? clean : r))
                  }
                  entries.push([k === rid ? clean : k, nextReward])
                }
                c.rewards = Object.fromEntries(entries)
              })
              this.selectedReward = clean
              this.store.emit()
            },
          }, 'Rename'),
          el('button', {
            class: 'small danger',
            onClick: async () => {
              this.onCommitFields?.()
              const session = this.getSessionToken?.() ?? null
              const ok = await confirmModal({
                title: `Delete reward '${rid}'?`,
                message: 'This removes the reward from the crate (you can undo with Ctrl+Z).',
                confirmText: 'Delete',
                danger: true,
              })
              if (!ok) return
              if (session && this.isSessionCurrent && !this.isSessionCurrent(session)) return
              if (this.store.active.kind !== 'crate' || this.store.active.id !== activeId) return
              mutate((c) => { if (isPlainObject(c.rewards) && Object.hasOwn(c.rewards, rid)) delete c.rewards[rid] })
              this.selectedReward = null
              this.store.emit()
            },
          }, 'Delete'),
        )
        head.append(actions)
      }
      inspector.append(head)
      inspector.append(this.itemPreviewBanner(reward['display-item'] ?? { material: 'diamond' }, 'Reward preview item'))
      inspector.append(renderObjectForm({
        schema: this.schema,
        typeName: 'RewardConfig',
        value: reward,
        readOnly,
        ctx: this.formCtx(activeId, rid),
        pathPrefix: `crate.rewards.${rid}`,
        onChange: (nextReward) => mutate((c) => {
          if (isPlainObject(c.rewards) && Object.hasOwn(c.rewards, rid)) {
            Object.defineProperty(c.rewards, rid, { value: nextReward, enumerable: true, writable: true, configurable: true })
          }
        }),
      }))
    } else {
      inspector.append(el('p', { class: 'muted' }, 'Select a reward on the left or click "+ Add Reward".'))
    }
    split.append(inspector)
    wrap.append(split)
    return wrap
  }

  renderEffects(activeId, crate, mutate, readOnly) {
    const ctx = this.formCtx(activeId)
    return el('div', { style: 'display:flex;flex-direction:column;gap:14px' },
      el('div', { class: 'card' },
        el('div', { class: 'card-head' }, el('h3', {}, 'Ambient Effects')),
        renderObjectForm({
          schema: this.schema,
          typeName: 'AmbientEffectsConfig',
          value: crate.ambient ?? { particles: [] },
          readOnly,
          ctx,
          onChange: (next) => mutate((c) => { c.ambient = next }),
        }),
      ),
      el('div', { class: 'card' },
        el('div', { class: 'card-head' }, el('h3', {}, 'Default Opening Effects')),
        renderObjectForm({
          schema: this.schema,
          typeName: 'OpenEffectsConfig',
          value: crate.effects ?? {},
          readOnly,
          ctx,
          onChange: (next) => mutate((c) => { c.effects = next }),
        }),
      ),
      el('div', { class: 'card' },
        el('div', { class: 'card-head' }, el('h3', {}, 'Rarity Tiers')),
        renderObjectForm({
          schema: this.schema,
          typeName: 'CrateConfig',
          value: crate,
          readOnly,
          ctx,
          onlyKeys: ['tiers'],
          onChange: (next) => mutate((c) => { c.tiers = next.tiers }),
        }),
      ),
      el('div', { class: 'card' },
        el('div', { class: 'card-head' }, el('h3', {}, 'Extension Behaviors')),
        renderObjectForm({
          schema: this.schema,
          typeName: 'CrateConfig',
          value: crate,
          readOnly,
          ctx,
          onlyKeys: ['behaviors'],
          onChange: (next) => mutate((c) => { c.behaviors = next.behaviors }),
        }),
      ),
    )
  }

  renderExtras(activeId, crate, mutate, readOnly) {
    const ctx = this.formCtx(activeId)
    return el('div', { style: 'display:flex;flex-direction:column;gap:14px' },
      el('div', { class: 'card' },
        el('div', { class: 'card-head' }, el('h3', {}, 'XaliMenu Overrides')),
        renderObjectForm({
          schema: this.schema,
          typeName: 'CrateMenusConfig',
          value: crate.menus ?? {},
          readOnly,
          ctx,
          onChange: (next) => mutate((c) => { c.menus = next }),
        }),
      ),
      el('div', { class: 'card' },
        el('div', { class: 'card-head' }, el('h3', {}, 'Lucky Chest (Mining Spawns)')),
        renderObjectForm({
          schema: this.schema,
          typeName: 'CrateConfig',
          value: crate,
          readOnly,
          ctx,
          onlyKeys: ['lucky-chest'],
          onChange: (next) => mutate((c) => { c['lucky-chest'] = next['lucky-chest'] }),
        }),
      ),
    )
  }

  async createCrate() {
    this.onCommitFields?.()
    const session = this.getSessionToken?.() ?? null
    const raw = await promptModal({
      title: 'Create New Crate',
      message: 'Choose a lowercase crate ID (letters, digits, - or _).',
      initialValue: 'my-crate',
      placeholder: 'my-crate',
      confirmText: 'Create',
      validate: (v) => {
        const id = v.toLowerCase()
        if (!isSafeId(id)) return 'Invalid crate ID. Use lowercase letters, digits, - or _ (reserved names are not allowed).'
        if (Object.hasOwn(this.store.crates, id)) return `Crate '${id}' already exists.`
        if (this.isReservedId?.('crate', id)) return `Crate '${id}' exists on the server but failed to load.`
        return null
      },
    })
    if (!raw) return
    if (session && this.isSessionCurrent && !this.isSessionCurrent(session)) return
    const id = raw.toLowerCase()
    if (!isSafeId(id) || Object.hasOwn(this.store.crates, id) || this.isReservedId?.('crate', id)) return
    const crate = starterCrate()
    crate['display-name'] = `&d${id}`
    this.store.setCrate(id, crate, { source: 'create' })
    this.store.select('crate', id)
    this.onToast?.(`Created crate '${id}'`)
  }

  async duplicateCrate(id) {
    this.onCommitFields?.()
    const session = this.getSessionToken?.() ?? null
    const raw = await promptModal({
      title: `Duplicate '${id}'`,
      message: 'Enter an ID for the duplicated crate.',
      initialValue: `${id}_copy`,
      placeholder: `${id}_copy`,
      confirmText: 'Duplicate',
      validate: (v) => {
        const nextId = v.toLowerCase()
        if (!isSafeId(nextId)) return 'Invalid crate ID. Use lowercase letters, digits, - or _ (reserved names are not allowed).'
        if (Object.hasOwn(this.store.crates, nextId)) return `Crate '${nextId}' already exists.`
        if (this.isReservedId?.('crate', nextId)) return `Crate '${nextId}' exists on the server but failed to load.`
        return null
      },
    })
    if (!raw) return
    if (session && this.isSessionCurrent && !this.isSessionCurrent(session)) return
    const nextId = raw.toLowerCase()
    if (!isSafeId(nextId) || Object.hasOwn(this.store.crates, nextId) || this.isReservedId?.('crate', nextId)) return
    if (!isSafeKey(id) || !Object.hasOwn(this.store.crates, id)) return
    this.store.setCrate(nextId, structuredClone(this.store.crates[id]), { source: 'duplicate' })
    this.store.select('crate', nextId)
    this.onToast?.(`Duplicated crate as '${nextId}'`)
  }

  async deleteCrate(id) {
    this.onCommitFields?.()
    if (!isSafeKey(id) || !Object.hasOwn(this.store.crates, id)) return
    const info = this.getInfo?.()
    if (info?.readOnly) return
    const localOnly = Boolean(info?.shared || info?.ipVerified === false)
    const session = this.getSessionToken?.() ?? null
    const ok = await confirmModal({
      title: `Delete crate '${id}'?`,
      message: localOnly
        ? `This removes crates/${id}.yml from your browser view only. Shared/unverified sessions cannot delete files on the server.`
        : `If connected as a verified admin, this also deletes crates/${id}.yml on the server.`,
      confirmText: localOnly ? 'Remove Locally' : 'Delete Crate',
      danger: true,
    })
    if (!ok) return
    if (session && this.isSessionCurrent && !this.isSessionCurrent(session)) return
    const outcome = this.onDeleteRemote ? await this.onDeleteRemote('crate', id, session) : 'standalone'
    if (outcome === false) return
    if (session && this.isSessionCurrent && !this.isSessionCurrent(session)) return
    if (!Object.hasOwn(this.store.crates, id)) return
    this.store.deleteCrate(id)
    this.onToast?.(outcome === 'local' ? `Removed crate '${id}' locally (server file unchanged)` : `Deleted crate '${id}'`)
  }
}
