// Staged connection loading, server resource-pack fetching, and custom-material discovery for XaliCrates.

import { bumpPackGen, currentPackGen, loadResourcePack, packLoadSignal } from './renderer.js'
import { promptModal } from './shared/modal.js'
import { fetchSafePackBlob } from './shared/net.js'
import { isPlainObject, isSafeKey, safeSessionGet, safeSessionSet } from './shared/util.js'

const objValues = (v) => (isPlainObject(v) ? Object.values(v) : [])

/** Collects every non-vanilla (`ns:id`) item material referenced across [crates] and [animations]. */
export function collectCustomMaterials(crates, animations) {
  const customMats = new Set()
  const collect = (m) => {
    if (typeof m === 'string' && m.includes(':') && !m.startsWith('minecraft:')) customMats.add(m)
  }
  for (const crate of Object.values(crates)) {
    collect(crate?.['crate-item']?.material)
    collect(crate?.key?.item?.material)
    for (const r of objValues(crate?.rewards)) {
      collect(r?.['display-item']?.material)
      for (const it of Array.isArray(r?.items) ? r.items : []) collect(it?.material)
    }
  }
  for (const anim of Object.values(animations)) {
    for (const f of objValues(anim?.fillers)) collect(f?.material)
    collect(anim?.['closed-select-item']?.material)
    collect(anim?.['selected-item']?.material)
    collect(anim?.['opened-selected-item']?.item?.material)
    for (const byRarity of objValues(anim?.['opened-selected-item']?.['by-rarity'])) {
      collect(byRarity?.material)
    }
    collect(anim?.['unselected-item']?.item?.material)
    collect(anim?.['reveal-item']?.material)
    collect(anim?.['next-stage-item']?.material)
  }
  return [...customMats]
}

/**
 * Loads the server's resource pack from its direct `packUrl` (with fallback to ranged `/pack`).
 * Guards against overlapping switches and manual pack loads via `isCurrent` and `packLoadGen`.
 */
export async function loadServerPack(currentInfo, currentSource, { isCurrent, onLoaded, manual = false } = {}) {
  if (!currentInfo?.pack && !currentInfo?.packUrl) return isCurrent() && manual ? 'No pack loaded.' : null
  let startPackGen = bumpPackGen()
  const signal = packLoadSignal()
  const isPackCurrent = () => isCurrent() && currentPackGen() === startPackGen
  if (currentInfo.packUrl) {
    let preLoadGen = null
    try {
      const blob = await fetchSafePackBlob(currentInfo.packUrl, {
        expectedSize: currentInfo.packSize || null,
        signal,
      })
      if (!isPackCurrent()) return null
      preLoadGen = startPackGen
      const loaded = await loadResourcePack(blob, new URL(currentInfo.packUrl).host, { isCurrent })
      if (!isCurrent() || !loaded) return null
      onLoaded?.()
      return null
    } catch {
      // Re-anchor only when our own `loadResourcePack` call incremented `packLoadGen`, preserving the fallback.
      if (preLoadGen !== null && currentPackGen() === preLoadGen + 1) {
        startPackGen = currentPackGen()
      }
    }
  }
  if (!isPackCurrent()) return null
  if (currentInfo.pack) {
    let preLoadGen = null
    try {
      const file = await currentSource.packFile(currentInfo.packSize ?? null, currentInfo.packHash ?? null)
      if (!isPackCurrent()) return null
      if (file) {
        preLoadGen = startPackGen
        const loaded = await loadResourcePack(file, 'server pack', { isCurrent })
        if (!isCurrent() || !loaded) return null
        onLoaded?.()
        return null
      }
    } catch (err) {
      if (preLoadGen !== null && currentPackGen() === preLoadGen + 1) {
        startPackGen = currentPackGen()
      }
      if (!isPackCurrent()) return null
      return `Could not load server pack: ${err.message}`
    }
  }
  return isPackCurrent() ? 'No pack loaded.' : null
}

/**
 * Stages handshake, optional shared-session display name (with blocked-`sessionStorage` fallback),
 * and document fetches from [nextSource] before publishing the connection into the app.
 * Returns `null` if superseded (`!isAttemptCurrent()`).
 */
export async function stageServerConnection(nextSource, isAttemptCurrent) {
  const nextInfo = await nextSource.info()
  if (!isAttemptCurrent()) return null

  if (nextInfo.shared && !nextInfo.readOnly && !nextSource.from) {
    const savedName = safeSessionGet('xc-editor-from', '')
    const who = await promptModal({
      title: 'Shared Editor Session',
      message: 'Enter the name admins will see when approving your edits in /xcrates edits.',
      initialValue: savedName,
      placeholder: 'Your name',
      confirmText: 'Continue',
    })
    if (!isAttemptCurrent()) return null
    const cleanWho = (who || 'guest').trim().slice(0, 32) || 'guest'
    safeSessionSet('xc-editor-from', cleanWho)
    nextSource.from = cleanWho
  }

  const loadedCrates = []
  const loadedAnims = []
  const failedDocs = []
  const listedCrates = Array.isArray(nextInfo.crates) ? nextInfo.crates : []
  const listedAnims = Array.isArray(nextInfo.animations) ? nextInfo.animations : []

  for (const id of listedCrates) {
    if (!isSafeKey(id)) {
      failedDocs.push(`crate:${String(id)}`)
      continue
    }
    try {
      const crate = await nextSource.loadCrate(id)
      if (!isAttemptCurrent()) return null
      if (isPlainObject(crate)) loadedCrates.push([id, crate])
      else failedDocs.push(`crate:${id}`)
    } catch (e) {
      if (!isAttemptCurrent()) return null
      failedDocs.push(`crate:${id}`)
      console.warn(`Could not load crate ${id}:`, e)
    }
  }
  for (const id of listedAnims) {
    if (!isSafeKey(id)) {
      failedDocs.push(`animation:${String(id)}`)
      continue
    }
    try {
      const anim = await nextSource.loadAnimation(id)
      if (!isAttemptCurrent()) return null
      if (isPlainObject(anim)) loadedAnims.push([id, anim])
      else failedDocs.push(`animation:${id}`)
    } catch (e) {
      if (!isAttemptCurrent()) return null
      failedDocs.push(`animation:${id}`)
      console.warn(`Could not load animation ${id}:`, e)
    }
  }

  const totalListed = listedCrates.length + listedAnims.length
  if (totalListed > 0 && loadedCrates.length + loadedAnims.length === 0) {
    throw new Error(`Could not load any documents from ${nextInfo.plugin || 'server'} (${failedDocs.length} failed).`)
  }
  return { nextInfo, loadedCrates, loadedAnims, failedDocs }
}
