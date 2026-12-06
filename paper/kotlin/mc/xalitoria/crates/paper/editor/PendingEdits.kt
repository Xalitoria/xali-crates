package mc.xalitoria.crates.paper.editor

import mc.xalitoria.crates.paper.data.model.AnimationConfig
import mc.xalitoria.crates.paper.data.model.CrateConfig
import java.util.concurrent.atomic.AtomicInteger

/**
 * Holds edits submitted via a shared web editor link (`/xcrates share`) or an unverified IP until an admin
 * inspects and applies or drops them with `/xcrates edits`. Crates can execute console commands on reward win,
 * so untrusted edits record client IP, hold reason, and every embedded console command for admin review.
 */
internal class PendingEdits(
    private val limit: Int = 50,
    private val perSourceLimit: Int = 10,
) {
    /** Whether a held edit targets a crate file or an animation file. */
    enum class Kind { CRATE, ANIMATION }

    /** Queued web-editor submission awaiting in-game admin approval or rejection. */
    data class Edit(
        val id: Int,
        val kind: Kind,
        val from: String,
        val name: String,
        val crate: CrateConfig? = null,
        val animation: AnimationConfig? = null,
        val problems: List<String>,
        val at: Long,
        val clientIp: String? = null,
        val reason: String = "shared link",
        val privileged: List<String> = [],
        val privilegedTotal: Int = privileged.size,
        val sourceKey: String = clientIp ?: from,
    )

    private val counter = AtomicInteger()
    private val edits = LinkedHashMap<Int, Edit>()

    @Synchronized
    fun addCrate(
        from: String,
        name: String,
        crate: CrateConfig,
        problems: List<String>,
        clientIp: String? = null,
        reason: String = "shared link",
        privileged: List<String> = [],
        privilegedTotal: Int = privileged.size,
        sourceKey: String = clientIp ?: from,
        now: Long = System.currentTimeMillis(),
    ): Edit {
        edits.values.removeIf { it.kind == Kind.CRATE && it.sourceKey == sourceKey && it.name == name }
        enforcePerSourceLimit(sourceKey)
        val edit = Edit(
            id = counter.incrementAndGet(),
            kind = Kind.CRATE,
            from = from,
            name = name,
            crate = crate,
            problems = problems,
            at = now,
            clientIp = clientIp,
            reason = reason,
            privileged = privileged,
            privilegedTotal = privilegedTotal,
            sourceKey = sourceKey,
        )
        edits[edit.id] = edit
        while (edits.size > limit) edits.remove(edits.keys.first())
        return edit
    }

    @Synchronized
    fun addAnimation(
        from: String,
        name: String,
        animation: AnimationConfig,
        problems: List<String>,
        clientIp: String? = null,
        reason: String = "shared link",
        sourceKey: String = clientIp ?: from,
        now: Long = System.currentTimeMillis(),
    ): Edit {
        edits.values.removeIf { it.kind == Kind.ANIMATION && it.sourceKey == sourceKey && it.name == name }
        enforcePerSourceLimit(sourceKey)
        val edit = Edit(
            id = counter.incrementAndGet(),
            kind = Kind.ANIMATION,
            from = from,
            name = name,
            animation = animation,
            problems = problems,
            at = now,
            clientIp = clientIp,
            reason = reason,
            sourceKey = sourceKey,
        )
        edits[edit.id] = edit
        while (edits.size > limit) edits.remove(edits.keys.first())
        return edit
    }

    private fun enforcePerSourceLimit(sourceKey: String) {
        if (perSourceLimit <= 0) return
        val matching = edits.values.filter { it.sourceKey == sourceKey }
        val excess = matching.size - (perSourceLimit - 1)
        if (excess > 0) {
            for (old in matching.take(excess)) edits.remove(old.id)
        }
    }

    @Synchronized
    fun list(): List<Edit> = edits.values.toList()

    @Synchronized
    fun peek(id: Int): Edit? = edits[id]

    @Synchronized
    fun take(id: Int): Edit? = edits.remove(id)

    @Synchronized
    fun clear() = edits.clear()
}
