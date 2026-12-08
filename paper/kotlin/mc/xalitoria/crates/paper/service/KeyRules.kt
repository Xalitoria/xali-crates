package mc.xalitoria.crates.paper.service

import mc.xalitoria.crates.paper.data.model.KeySource
import mc.xalitoria.crates.paper.data.model.PhysicalKeyLocation

/** Why a player could not supply a usable key to open a crate. */
enum class MissingKeyReason {
    /** Player has an untracked key in an eligible physical slot while `keys.accept-untracked` is false. */
    UNTRACKED,

    /** Player is in creative mode (`keys.use-in-creative: false`) and carries a matching physical key. */
    NOT_IN_CREATIVE,

    /** Physical keys are allowed and the player carries one in inventory, but `physical-location` requires holding it in either hand. */
    HOLD_IN_HAND,

    /** Physical keys are allowed and the player carries one elsewhere, but `physical-location` requires the main hand. */
    HOLD_IN_MAIN_HAND,

    /** `source` is `PHYSICAL_ONLY` and the player has virtual keys available. */
    PHYSICAL_ONLY_HAS_VIRTUAL,

    /** `source` is `VIRTUAL_ONLY` and the player has physical keys available. */
    VIRTUAL_ONLY_HAS_PHYSICAL,

    /** Player has no matching key of any kind. */
    MISSING,
}

/** Planned physical and virtual key counts per key id for a shift-click batch open. */
data class BatchKeyPlan(
    val physical: Map<String, Int>,
    val virtual: Map<String, Int>,
    val total: Int,
    val primaryIsVirtual: Boolean,
)

/** Pure key selection, batch planning, slot ordering, and missing-key diagnostic rules. */
object KeyRules {
    /** Returns the inventory slot indices to inspect for a physical key under [location], in priority order. */
    fun physicalSlotOrder(
        heldSlot: Int,
        offHandSlot: Int,
        storageIndices: IntRange,
        location: PhysicalKeyLocation,
    ): List<Int> = when (location) {
        PhysicalKeyLocation.MAIN_HAND -> listOf(heldSlot)
        PhysicalKeyLocation.EITHER_HAND -> listOf(heldSlot, offHandSlot)
        PhysicalKeyLocation.INVENTORY -> listOf(heldSlot, offHandSlot) + storageIndices.filter { it != heldSlot }
    }

    /**
     * Picks the single `(keyId to isVirtual)` to spend according to [source] and accepted key order [keyIds].
     * [physicalByKey] must already reflect [PhysicalKeyLocation] and creative-mode eligibility.
     */
    fun selectSpendKey(
        source: KeySource,
        keyIds: List<String>,
        physicalByKey: Map<String, Int>,
        virtualByKey: Map<String, Int>,
    ): Pair<String, Boolean>? {
        fun findPhysical(): Pair<String, Boolean>? {
            if (!source.allowsPhysical) return null
            for (id in keyIds) {
                if ((physicalByKey[id] ?: 0) > 0) return id to false
            }
            return null
        }

        fun findVirtual(): Pair<String, Boolean>? {
            if (!source.allowsVirtual) return null
            for (id in keyIds) {
                if ((virtualByKey[id] ?: 0) > 0) return id to true
            }
            return null
        }

        return if (source.prefersPhysical) findPhysical() ?: findVirtual() else findVirtual() ?: findPhysical()
    }

    /**
     * Plans up to [maxCount] keys to spend in a batch open according to [source] and accepted key order [keyIds].
     * [physicalByKey] should already be empty when physical keys are ineligible (creative mode, `VIRTUAL_ONLY`,
     * or when `physical-location` requires a held key and none is held).
     */
    fun planBatchKeys(
        source: KeySource,
        maxCount: Int,
        keyIds: List<String>,
        physicalByKey: Map<String, Int>,
        virtualByKey: Map<String, Int>,
    ): BatchKeyPlan {
        if (maxCount <= 0) return BatchKeyPlan(emptyMap(), emptyMap(), 0, !source.prefersPhysical)
        var remaining = maxCount
        val takePhysical = linkedMapOf<String, Int>()
        val takeVirtual = linkedMapOf<String, Int>()

        fun allocatePhysical() {
            if (!source.allowsPhysical || remaining <= 0) return
            for (id in keyIds) {
                if (remaining <= 0) break
                val avail = physicalByKey[id] ?: 0
                if (avail <= 0) continue
                val take = minOf(remaining, avail)
                takePhysical[id] = take
                remaining -= take
            }
        }

        fun allocateVirtual() {
            if (!source.allowsVirtual || remaining <= 0) return
            for (id in keyIds) {
                if (remaining <= 0) break
                val avail = virtualByKey[id] ?: 0
                if (avail <= 0) continue
                val take = minOf(remaining, avail)
                takeVirtual[id] = take
                remaining -= take
            }
        }

        if (source.prefersPhysical) {
            allocatePhysical()
            allocateVirtual()
        } else {
            allocateVirtual()
            allocatePhysical()
        }

        val total = maxCount - remaining
        val primaryIsVirtual = if (source.prefersPhysical) {
            takePhysical.isEmpty() && takeVirtual.isNotEmpty()
        } else {
            takeVirtual.isNotEmpty()
        }
        return BatchKeyPlan(takePhysical, takeVirtual, total, primaryIsVirtual)
    }

    /** Explains why a player could not open a crate so they receive an actionable message instead of a generic error. */
    fun diagnoseMissingKey(
        source: KeySource,
        physicalLocation: PhysicalKeyLocation,
        mayUsePhysical: Boolean,
        hasUntrackedInEligibleSlot: Boolean,
        hasUntrackedInInventory: Boolean,
        physicalInEligibleSlot: Int,
        physicalInInventory: Int,
        virtualCount: Int,
    ): MissingKeyReason = when {
        source.allowsPhysical && hasUntrackedInEligibleSlot -> MissingKeyReason.UNTRACKED
        source.allowsPhysical && !mayUsePhysical && physicalInEligibleSlot > 0 -> MissingKeyReason.NOT_IN_CREATIVE
        source.allowsPhysical && physicalLocation != PhysicalKeyLocation.INVENTORY && (physicalInInventory > 0 || hasUntrackedInInventory) -> when {
            !mayUsePhysical && physicalInInventory > 0 -> MissingKeyReason.NOT_IN_CREATIVE
            physicalLocation == PhysicalKeyLocation.MAIN_HAND -> MissingKeyReason.HOLD_IN_MAIN_HAND
            else -> MissingKeyReason.HOLD_IN_HAND
        }
        !source.allowsVirtual && virtualCount > 0 -> MissingKeyReason.PHYSICAL_ONLY_HAS_VIRTUAL
        !source.allowsPhysical && (physicalInInventory > 0 || hasUntrackedInInventory) -> MissingKeyReason.VIRTUAL_ONLY_HAS_PHYSICAL
        else -> MissingKeyReason.MISSING
    }
}
