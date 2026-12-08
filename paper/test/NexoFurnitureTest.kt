package mc.xalitoria.crates.paper

import mc.xalitoria.crates.paper.data.db.repository.BlockPos
import mc.xalitoria.crates.paper.service.PlacedLookup
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class NexoFurnitureTest {
    private val base = BlockPos("world", 100, 64, 200)

    /** Mirrors a 3x2x3 Nexo furniture barrier hitbox: `-1..1,0..1,-1..1` (18 barrier blocks). */
    private val barriers: List<BlockPos> = buildList {
        for (dx in -1..1) {
            for (dy in 0..1) {
                for (dz in -1..1) {
                    add(BlockPos("world", base.x + dx, base.y + dy, base.z + dz))
                }
            }
        }
    }

    @Test
    fun everyBarrierResolvesToAnchoredFurnitureCrate() {
        assertEquals(18, barriers.size)
        val placed = mapOf(base to "lucky")

        for (barrier in barriers) {
            val found = PlacedLookup.find(barrier, placed) { lookup ->
                PlacedLookup.findInFurniture(base, barriers, lookup)
            }
            assertEquals("lucky", found, "Expected barrier $barrier to resolve to crate anchored at $base")
        }
    }

    @Test
    fun legacySingleBarrierCrateResolvesFromAllOtherBarriers() {
        val cornerBarrier = BlockPos("world", base.x - 1, base.y + 1, base.z + 1)
        val placed = mapOf(cornerBarrier to "lucky")

        for (barrier in barriers) {
            val found = PlacedLookup.find(barrier, placed) { lookup ->
                PlacedLookup.findInFurniture(base, barriers, lookup)
            }
            assertEquals("lucky", found, "Expected barrier $barrier to resolve legacy crate stored at $cornerBarrier")
        }
        val fromBase = PlacedLookup.find(base, placed) { lookup ->
            PlacedLookup.findInFurniture(base, barriers, lookup)
        }
        assertEquals("lucky", fromBase)
    }

    @Test
    fun baseHitShortCircuitsWithoutScanningBarriers() {
        val checked = mutableListOf<BlockPos>()
        val found = PlacedLookup.findInFurniture(base, barriers) { pos ->
            checked.add(pos)
            if (pos == base) "lucky" else null
        }
        assertEquals("lucky", found)
        assertEquals([base], checked)
    }

    @Test
    fun unrelatedOrEmptyMapDoesNotMatch() {
        val empty = emptyMap<BlockPos, String>()
        var bridgeCalled = false
        assertNull(
            PlacedLookup.find(base, empty) {
                bridgeCalled = true
                null
            },
        )
        assertEquals(false, bridgeCalled)

        val otherWorld = mapOf(BlockPos("world_nether", base.x, base.y, base.z) to "lucky")
        assertNull(
            PlacedLookup.find(base, otherWorld) { lookup ->
                PlacedLookup.findInFurniture(base, barriers, lookup)
            },
        )
    }

    @Test
    fun parsesNexoItemIdSpecs() {
        assertEquals("lucky_crate", PlacedLookup.nexoItemId("nexo:lucky_crate"))
        assertEquals("lucky_crate", PlacedLookup.nexoItemId("  NEXO: lucky_crate "))
        assertNull(PlacedLookup.nexoItemId("nexo:"))
        assertNull(PlacedLookup.nexoItemId("nexo:   "))
        assertNull(PlacedLookup.nexoItemId("chest"))
        assertNull(PlacedLookup.nexoItemId("itemsadder:lucky_crate"))
    }
}
