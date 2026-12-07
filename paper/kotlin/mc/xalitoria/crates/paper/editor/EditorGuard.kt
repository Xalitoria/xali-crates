package mc.xalitoria.crates.paper.editor

import mc.xalitoria.crates.paper.data.config.MainConfig.VerifyIp
import mc.xalitoria.crates.paper.data.model.CrateActionType
import mc.xalitoria.crates.paper.data.model.CrateConfig
import java.net.InetAddress

/**
 * Pure security checks for the XaliCrates web editor: IP normalization/matching, save authorization policy,
 * and scanning crate edits for privileged console commands (`commands`, `COMMAND` actions, key click commands).
 */
internal object EditorGuard {
    private val NUMERIC_IPV4 = Regex("\\d{1,3}(\\.\\d{1,3}){3}")
    private val NUMERIC_IPV6 = Regex("[0-9a-fA-F:]+(?:\\.\\d{1,3}){3}|[0-9a-fA-F:]+")

    /** Authorization outcome for a web-editor save request. */
    sealed interface SaveDecision {
        /** Apply the edit directly to disk. */
        data object Allow : SaveDecision

        /** Reject because the session is read-only. */
        data object ReadOnly : SaveDecision

        /** Reject because the session owner lost edit permission. */
        data object PermissionRevoked : SaveDecision

        /** Queue the edit in [PendingEdits] for in-game admin approval. */
        data class Hold(val reason: String, val code: String) : SaveDecision
    }

    /** Parses [raw] only when it is a numeric IPv4/IPv6 literal (never triggers DNS resolution). */
    fun parseIp(raw: String?): InetAddress? {
        val cleaned = raw?.trim()
            ?.removePrefix("[")?.removeSuffix("]")
            ?.substringBefore('%')
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        if (!NUMERIC_IPV4.matches(cleaned) && !(cleaned.contains(':') && NUMERIC_IPV6.matches(cleaned))) return null
        return runCatching { InetAddress.getByName(cleaned) }.getOrNull()
    }

    /** Canonical string form of a numeric IP literal (e.g. `::ffff:1.2.3.4` -> `1.2.3.4`), or null if invalid. */
    fun normalizeIp(raw: String?): String? = parseIp(raw)?.hostAddress

    /** Whether [raw] is a loopback address (`localhost`, `127.0.0.1`, `::1`, `::ffff:127.0.0.1`, etc.). */
    fun isLoopback(raw: String?): Boolean {
        val trimmed = raw?.trim() ?: return false
        if (trimmed.equals("localhost", ignoreCase = true)) return true
        return parseIp(trimmed)?.isLoopbackAddress == true
    }

    /** Whether [raw] is a private/link-local/loopback internal proxy hop. */
    private fun isInternalProxyHop(raw: String?): Boolean {
        val addr = parseIp(raw) ?: return false
        if (addr.isLoopbackAddress || addr.isAnyLocalAddress || addr.isLinkLocalAddress || addr.isSiteLocalAddress) return true
        val bytes = addr.address
        // Unique-local IPv6 (fc00::/7)
        if (bytes.size == 16 && (bytes[0].toInt() and 0xFE) == 0xFC) return true
        return false
    }

    /** Whether [a] and [b] refer to the same host (including IPv4-mapped IPv6 and loopback equivalence). */
    fun ipsMatch(a: String?, b: String?): Boolean {
        val left = parseIp(a) ?: return false
        val right = parseIp(b) ?: return false
        if (left.isLoopbackAddress && right.isLoopbackAddress) return true
        return left == right
    }

    /** Explains why [clientIp] did not match [referenceIps] (e.g. IPv6 browser vs IPv4 in-game, or loopback in-game). */
    internal fun mismatchReason(clientIp: String, referenceIps: Collection<String>): String {
        val client = parseIp(clientIp) ?: return "IP mismatch ($clientIp)"
        val refs = referenceIps.mapNotNull(::parseIp)
        if (refs.isEmpty()) return "IP mismatch ($clientIp)"
        if (!client.isLoopbackAddress && refs.all { it.isLoopbackAddress }) {
            return "IP mismatch ($clientIp — in-game IP is local/loopback)"
        }
        val clientIsV6 = client.address.size == 16
        val refsAllV4 = refs.all { it.address.size == 4 }
        val refsAllV6 = refs.all { it.address.size == 16 }
        if (clientIsV6 && refsAllV4) {
            return "IP mismatch ($clientIp — browser used IPv6 while in-game is IPv4)"
        }
        if (!clientIsV6 && refsAllV6) {
            return "IP mismatch ($clientIp — browser used IPv4 while in-game is IPv6)"
        }
        return "IP mismatch ($clientIp)"
    }

    /**
     * Determines the caller's IP for a direct HTTP request. Forwarding headers (`X-Forwarded-For`, and `CF-Connecting-IP`
     * when [trustCloudflare] is also enabled) are honored only when [trustProxy] is enabled AND [remoteIp] is loopback.
     * `X-Forwarded-For` is scanned right-to-left past internal proxy hops so client-spoofed leftmost entries cannot win.
     */
    fun resolveClientIp(
        remoteIp: String?,
        cfConnectingIp: String?,
        forwardedFor: String?,
        trustProxy: Boolean,
        trustCloudflare: Boolean = false,
    ): String? {
        if (trustProxy && isLoopback(remoteIp)) {
            if (trustCloudflare) normalizeIp(cfConnectingIp)?.let { return it }
            val hops = forwardedFor?.split(',')?.mapNotNull { normalizeIp(it) }.orEmpty()
            if (hops.isNotEmpty()) {
                for (i in hops.lastIndex downTo 0) {
                    if (!isInternalProxyHop(hops[i])) return hops[i]
                }
                return hops.last()
            }
        }
        return normalizeIp(remoteIp)
    }

    /**
     * Decides whether a save request may write directly to disk, must be held in [PendingEdits], or must be refused.
     */
    fun checkSave(
        policy: VerifyIp,
        shared: Boolean,
        readOnly: Boolean,
        ownerIp: String?,
        ownerStillAllowed: Boolean,
        clientIp: String?,
        onlineAdminIps: Collection<String>,
        onlineNonAdminIps: Collection<String> = [],
        relayTrustIpDisabled: Boolean = false,
    ): SaveDecision {
        if (readOnly) return SaveDecision.ReadOnly
        if (shared) return SaveDecision.Hold("shared link", "shared")
        if (!ownerStillAllowed) return SaveDecision.PermissionRevoked
        if (policy != VerifyIp.OFF && clientIp != null && onlineNonAdminIps.any { ipsMatch(it, clientIp) }) {
            return SaveDecision.Hold("IP shared with non-admin player ($clientIp)", "ip-shared")
        }
        val unavailableReason = if (relayTrustIpDisabled) {
            "relay IP check disabled (set editor.relay.trust-ip: true in config.yml)"
        } else {
            "client IP unavailable"
        }
        return when (policy) {
            VerifyIp.OFF -> SaveDecision.Allow
            VerifyIp.OWNER -> when {
                ownerIp == null -> SaveDecision.Hold("console session (no player IP)", "ip-mismatch")
                clientIp == null -> SaveDecision.Hold(unavailableReason, "ip-mismatch")
                ipsMatch(ownerIp, clientIp) -> SaveDecision.Allow
                else -> SaveDecision.Hold(mismatchReason(clientIp, [ownerIp]), "ip-mismatch")
            }
            VerifyIp.ADMIN -> when {
                clientIp == null -> SaveDecision.Hold(unavailableReason, "ip-mismatch")
                ownerIp != null && ipsMatch(ownerIp, clientIp) -> SaveDecision.Allow
                onlineAdminIps.any { ipsMatch(it, clientIp) } -> SaveDecision.Allow
                else -> SaveDecision.Hold(mismatchReason(clientIp, listOfNotNull(ownerIp) + onlineAdminIps), "ip-mismatch")
            }
        }
    }

    /** Result of scanning a crate edit for privileged commands and opaque item blobs. */
    data class PrivilegedScan(val items: List<String>, val total: Int) {
        val truncated: Boolean get() = total > items.size
    }

    /**
     * Summarizes every console/player command and opaque Base64 `item.data` blob embedded in [crate] so admins see
     * privileged operations before approving a pending edit.
     */
    fun scanPrivilegedCommands(crate: CrateConfig, limit: Int = 25): PrivilegedScan {
        val found = ArrayList<String>()
        var total = 0
        fun record(label: String, command: String) {
            val cleaned = cleanValue(command)
            if (cleaned.isEmpty()) return
            total++
            if (found.size < limit) found.add("$label: $cleaned")
        }

        if (!crate.crateItem.data.isNullOrBlank()) record("crate-item.data", "[raw Base64 item blob (${crate.crateItem.data.length} chars)]")
        if (!crate.key.item.data.isNullOrBlank()) record("key.item.data", "[raw Base64 item blob (${crate.key.item.data.length} chars)]")
        for (action in crate.effects.actions) {
            if (action.type == CrateActionType.COMMAND) record("open-effect", action.value)
            else if (action.type == CrateActionType.PLAYER_COMMAND) record("open-effect[player]", action.value)
        }
        val clicks = crate.key.commands
        for (cmd in clicks.leftClick) record("key-left-click", cmd)
        for (cmd in clicks.rightClick) record("key-right-click", cmd)
        for (cmd in clicks.shiftLeftClick) record("key-shift-left-click", cmd)
        for (cmd in clicks.shiftRightClick) record("key-shift-right-click", cmd)
        for ([tierId, tier] in crate.tiers) {
            for (action in tier.actions) {
                if (action.type == CrateActionType.COMMAND) record("tier/$tierId", action.value)
                else if (action.type == CrateActionType.PLAYER_COMMAND) record("tier/$tierId[player]", action.value)
            }
        }
        for ([rewardId, reward] in crate.rewards) {
            for (cmd in reward.commands) record("reward/$rewardId", cmd)
            for (cmd in reward.playerCommands) record("reward/$rewardId[player]", cmd)
            if (!reward.displayItem.data.isNullOrBlank()) {
                record("reward/$rewardId.display-item.data", "[raw Base64 item blob (${reward.displayItem.data.length} chars)]")
            }
            reward.items.forEachIndexed { idx, item ->
                if (!item.data.isNullOrBlank()) {
                    record("reward/$rewardId.items[$idx].data", "[raw Base64 item blob (${item.data.length} chars)]")
                }
            }
        }
        return PrivilegedScan(found, total)
    }

    fun privilegedCommands(crate: CrateConfig, limit: Int = 25): List<String> =
        scanPrivilegedCommands(crate, limit).items

    private fun cleanValue(text: String): String {
        val cleaned = text.filter { !it.isISOControl() && it != '§' }.trim()
        return if (cleaned.length > 80) cleaned.take(77) + "..." else cleaned
    }
}
