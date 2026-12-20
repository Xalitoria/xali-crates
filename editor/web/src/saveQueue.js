// Serialized save/delete operation queue for XaliCrates.
// Ensures writes to the server execute strictly in order and that a queued DELETE
// cancels any older queued SAVE for the same `(gen, kind, id)` document identity.

/** Returns the composite cancellation key for a document within connection generation [gen]. */
export const docOpKey = (gen, kind, id) => `${gen}:${kind}:${id}`

/** Creates a FIFO mutation queue with per-document delete cancellation. */
export function createSaveQueue() {
  let chain = Promise.resolve()
  let seq = 0
  const cancelled = new Map()
  const deleting = new Set()

  return {
    /** Resets per-connection cancellation tracking after switching servers. */
    reset() {
      cancelled.clear()
      deleting.clear()
    },

    /** Returns true while a delete is queued or in flight for `(gen, kind, id)`. */
    isDeleting(gen, kind, id) {
      return deleting.has(docOpKey(gen, kind, id))
    },

    /**
     * Enqueues a save task for `(gen, kind, id)`. Returns `Promise<false>` immediately if a delete
     * is already pending for that document. `task({ isCancelled })` runs strictly after prior ops.
     */
    enqueueSave(gen, kind, id, task) {
      const key = docOpKey(gen, kind, id)
      if (deleting.has(key)) return Promise.resolve(false)
      const mySeq = ++seq
      const isCancelled = () => (cancelled.get(key) ?? 0) >= mySeq
      const run = chain.catch(() => {}).then(() => task({ isCancelled }))
      chain = run
      return run
    },

    /**
     * Cancels all older queued saves for `(gen, kind, id)`, marks it as deleting,
     * and runs `task()` strictly after prior ops.
     */
    enqueueDelete(gen, kind, id, task) {
      const key = docOpKey(gen, kind, id)
      cancelled.set(key, ++seq)
      deleting.add(key)
      const run = chain.catch(() => {}).then(async () => {
        try {
          return await task()
        } finally {
          deleting.delete(key)
        }
      })
      chain = run
      return run
    },
  }
}
