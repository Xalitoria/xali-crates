import test from 'node:test'
import assert from 'node:assert/strict'
import { createSaveQueue } from '../src/saveQueue.js'

test('createSaveQueue serializes overlapping saves in submission order', async () => {
  const queue = createSaveQueue()
  const order = []
  let releaseFirst
  const firstDone = new Promise((r) => { releaseFirst = r })

  const p1 = queue.enqueueSave(1, 'crate', 'a', async () => {
    order.push('start-1')
    await firstDone
    order.push('end-1')
    return 'one'
  })
  const p2 = queue.enqueueSave(1, 'crate', 'a', async () => {
    order.push('start-2')
    order.push('end-2')
    return 'two'
  })

  await new Promise((r) => setTimeout(r, 0))
  assert.deepEqual(order, ['start-1'])
  releaseFirst()
  assert.deepEqual(await Promise.all([p1, p2]), ['one', 'two'])
  assert.deepEqual(order, ['start-1', 'end-1', 'start-2', 'end-2'])
})

test('enqueueDelete cancels older queued saves and blocks new saves until deletion completes', async () => {
  const queue = createSaveQueue()
  const events = []
  let releaseFirst
  let releaseDelete
  const firstGate = new Promise((r) => { releaseFirst = r })
  const deleteGate = new Promise((r) => { releaseDelete = r })

  const s1 = queue.enqueueSave(1, 'crate', 'alpha', async ({ isCancelled }) => {
    events.push('s1-start')
    await firstGate
    events.push(isCancelled() ? 's1-cancelled' : 's1-ok')
    return !isCancelled()
  })
  const s2 = queue.enqueueSave(1, 'crate', 'alpha', async ({ isCancelled }) => {
    if (isCancelled()) { events.push('s2-skipped'); return false }
    events.push('s2-ran')
    return true
  })
  const del = queue.enqueueDelete(1, 'crate', 'alpha', async () => {
    events.push('del-start')
    await deleteGate
    events.push('del-end')
    return 'remote'
  })
  assert.equal(queue.isDeleting(1, 'crate', 'alpha'), true)
  const blocked = await queue.enqueueSave(1, 'crate', 'alpha', async () => {
    events.push('blocked-ran')
    return true
  })
  assert.equal(blocked, false)

  // Other connection generation or other document is not affected by alpha's delete.
  assert.equal(queue.isDeleting(2, 'crate', 'alpha'), false)
  assert.equal(queue.isDeleting(1, 'crate', 'beta'), false)

  releaseFirst()
  await new Promise((r) => setTimeout(r, 5))
  assert.deepEqual(events, ['s1-start', 's1-cancelled', 's2-skipped', 'del-start'])
  releaseDelete()
  assert.deepEqual(await Promise.all([s1, s2, del]), [false, false, 'remote'])
  assert.equal(queue.isDeleting(1, 'crate', 'alpha'), false)
  assert.deepEqual(events, ['s1-start', 's1-cancelled', 's2-skipped', 'del-start', 'del-end'])
})
