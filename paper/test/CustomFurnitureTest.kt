package mc.xalitoria.crates.paper

import mc.xalitoria.crates.paper.data.db.repository.BlockPos
import mc.xalitoria.crates.paper.service.CompositeWorldObjectBridge
import mc.xalitoria.crates.paper.service.PlacedLookup
import mc.xalitoria.crates.paper.service.WorldObjectBridge
import org.bukkit.Location
import org.bukkit.entity.Player
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CustomFurnitureTest {
    private val base = BlockPos("world", 100, 64, 200)

    /** Mirrors a 3x2x3 furniture barrier hitbox: `-1..1,0..1,-1..1` (18 barrier blocks). */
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
    fun nearbyFurnitureLookupResolvesLegacyBarrierAndIgnoresOtherFurniture() {
        val ownCorner = BlockPos("world", base.x + 1, base.y + 1, base.z - 1)
        val adjacentOtherFurniture = BlockPos("world", base.x + 4, base.y, base.z)
        val otherWorldCrate = BlockPos("world_nether", base.x + 1, base.y, base.z)
        val placed = mapOf(
            adjacentOtherFurniture to "other",
            otherWorldCrate to "nether",
            ownCorner to "lucky",
        )
        val ownSet = barriers.toSet()

        val found = PlacedLookup.findInNearbyFurniture(
            base = base,
            nearbyPlaced = placed.keys,
            lookup = { placed[it] },
            belongsToFurniture = { it in ownSet },
        )
        assertEquals("lucky", found)

        // Anchored base hits immediately without invoking the membership predicate.
        var predicateCalls = 0
        val anchored = mapOf(base to "lucky", adjacentOtherFurniture to "other")
        val fast = PlacedLookup.findInNearbyFurniture(
            base = base,
            nearbyPlaced = anchored.keys,
            lookup = { anchored[it] },
            belongsToFurniture = {
                predicateCalls++
                it in ownSet
            },
        )
        assertEquals("lucky", fast)
        assertEquals(0, predicateCalls)

        // When only an unrelated adjacent furniture crate is nearby, returns null.
        val unrelatedOnly = mapOf(adjacentOtherFurniture to "other")
        val none = PlacedLookup.findInNearbyFurniture(
            base = base,
            nearbyPlaced = unrelatedOnly.keys,
            lookup = { unrelatedOnly[it] },
            belongsToFurniture = { it in ownSet },
        )
        assertNull(none)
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
        assertFalse(bridgeCalled)

        val otherWorld = mapOf(BlockPos("world_nether", base.x, base.y, base.z) to "lucky")
        assertNull(
            PlacedLookup.find(base, otherWorld) { lookup ->
                PlacedLookup.findInFurniture(base, barriers, lookup)
            },
        )
    }

    @Test
    fun parsesCustomPackMaterialSpecs() {
        assertEquals("lucky_crate", PlacedLookup.nexoItemId("nexo:lucky_crate"))
        assertEquals("lucky_crate", PlacedLookup.nexoItemId("  NEXO: lucky_crate "))
        assertNull(PlacedLookup.nexoItemId("nexo:"))
        assertNull(PlacedLookup.nexoItemId("nexo:   "))
        assertNull(PlacedLookup.nexoItemId("chest"))
        assertNull(PlacedLookup.nexoItemId("itemsadder:my_ns:lucky_crate"))

        assertEquals("my_ns:lucky_crate", PlacedLookup.itemsAdderItemId("itemsadder:my_ns:lucky_crate"))
        assertEquals("my_ns:lucky_crate", PlacedLookup.itemsAdderItemId("  ITEMSADDER: my_ns:lucky_crate "))
        assertEquals("my_ns:lucky_crate", PlacedLookup.itemsAdderItemId("ia:my_ns:lucky_crate"))
        assertEquals("my_ns:lucky_crate", PlacedLookup.itemsAdderItemId("IA:my_ns:lucky_crate"))
        assertNull(PlacedLookup.itemsAdderItemId("itemsadder:"))
        assertNull(PlacedLookup.itemsAdderItemId("ia:   "))
        assertNull(PlacedLookup.itemsAdderItemId("nexo:lucky_crate"))
        assertNull(PlacedLookup.itemsAdderItemId("chest"))

        assertTrue(PlacedLookup.isCustomObjectSpec("nexo:lucky_crate"))
        assertTrue(PlacedLookup.isCustomObjectSpec("itemsadder:my_ns:lucky_crate"))
        assertTrue(PlacedLookup.isCustomObjectSpec("ia:my_ns:lucky_crate"))
        assertFalse(PlacedLookup.isCustomObjectSpec("chest"))
        assertFalse(PlacedLookup.isCustomObjectSpec("hdb:12345"))

        assertTrue(PlacedLookup.isHeadSpec("hdb:12345"))
        assertTrue(PlacedLookup.isHeadSpec("headdatabase:12345"))
        assertTrue(PlacedLookup.isHeadSpec("head:Notch"))
        assertTrue(PlacedLookup.isHeadSpec("texture:abc123"))
        assertFalse(PlacedLookup.isHeadSpec("nexo:lucky_crate"))
        assertFalse(PlacedLookup.isHeadSpec("itemsadder:my_ns:lucky_crate"))
        assertFalse(PlacedLookup.isHeadSpec("chest"))
    }

    @Test
    fun blockDisplayReconciliationNeverOverwritesCustomObjectsOrFallsBackToChest() {
        // Existing custom object (furniture or custom block) is always kept, even on vanilla-material crates.
        assertEquals(
            PlacedLookup.BlockDisplayAction.KEEP,
            PlacedLookup.decideBlockDisplay("chest", hasCustomObject = true, hasBridge = true, isExistingHead = false),
        )
        assertEquals(
            PlacedLookup.BlockDisplayAction.KEEP,
            PlacedLookup.decideBlockDisplay("nexo:lucky_crate", hasCustomObject = true, hasBridge = true, isExistingHead = false),
        )

        // Custom material spec goes through the bridge when present, and never falls back to vanilla CHEST when absent.
        assertEquals(
            PlacedLookup.BlockDisplayAction.PLACE_CUSTOM,
            PlacedLookup.decideBlockDisplay("nexo:lucky_crate", hasCustomObject = false, hasBridge = true, isExistingHead = false),
        )
        assertEquals(
            PlacedLookup.BlockDisplayAction.PLACE_CUSTOM,
            PlacedLookup.decideBlockDisplay("itemsadder:ns:crate", hasCustomObject = false, hasBridge = true, isExistingHead = false),
        )
        assertEquals(
            PlacedLookup.BlockDisplayAction.KEEP,
            PlacedLookup.decideBlockDisplay("nexo:lucky_crate", hasCustomObject = false, hasBridge = false, isExistingHead = false),
        )

        // Head specs keep existing player heads; plain materials restore vanilla blocks.
        assertEquals(
            PlacedLookup.BlockDisplayAction.KEEP,
            PlacedLookup.decideBlockDisplay("hdb:12345", hasCustomObject = false, hasBridge = true, isExistingHead = true),
        )
        assertEquals(
            PlacedLookup.BlockDisplayAction.PLACE_VANILLA,
            PlacedLookup.decideBlockDisplay("chest", hasCustomObject = false, hasBridge = true, isExistingHead = false),
        )
    }

    @Test
    fun compositeBridgeDelegatesAndShortCircuitsAcrossPackManagers() {
        val calls = mutableListOf<String>()
        val nexoStub = stubBridge(
            name = "nexo",
            calls = calls,
            places = { spec, allowFurniture -> allowFurniture && PlacedLookup.nexoItemId(spec) != null },
            removes = { false },
        )
        val iaStub = stubBridge(
            name = "ia",
            calls = calls,
            places = { spec, allowFurniture -> allowFurniture && PlacedLookup.itemsAdderItemId(spec) != null },
            removes = { true },
        )
        val composite = CompositeWorldObjectBridge([nexoStub, iaStub])
        val loc = Location(null, 10.0, 64.0, 20.0)

        assertTrue(composite.placeForMaterial("nexo:lucky_crate", loc))
        assertEquals(["nexo:place(furniture=true)"], calls)

        calls.clear()
        assertFalse(composite.placeForMaterial("nexo:lucky_crate", loc, allowFurniture = false))
        assertEquals(["nexo:place(furniture=false)", "ia:place(furniture=false)"], calls)

        calls.clear()
        assertTrue(composite.placeForMaterial("itemsadder:my_ns:lucky_crate", loc))
        assertEquals(["nexo:place(furniture=true)", "ia:place(furniture=true)"], calls)

        calls.clear()
        assertFalse(composite.placeForMaterial("chest", loc))
        assertEquals(["nexo:place(furniture=true)", "ia:place(furniture=true)"], calls)

        calls.clear()
        assertTrue(composite.removeAt(loc))
        assertEquals(["nexo:remove", "ia:remove"], calls)
    }

    private fun stubBridge(
        name: String,
        calls: MutableList<String>,
        places: (String, Boolean) -> Boolean,
        removes: () -> Boolean,
    ): WorldObjectBridge = object : WorldObjectBridge {
        override fun <T> findLinked(location: Location, lookup: (BlockPos) -> T?): T? = null
        override fun canonicalLocation(location: Location): Location? = null
        override fun targetFurnitureLocation(player: Player, maxDistance: Double): Location? = null
        override fun isPlaceableItem(item: ItemStack): Boolean = false
        override fun isCustomObjectAt(location: Location): Boolean = false
        override fun placeForMaterial(materialSpec: String, location: Location, allowFurniture: Boolean): Boolean {
            calls.add("$name:place(furniture=$allowFurniture)")
            return places(materialSpec, allowFurniture)
        }

        override fun removeAt(location: Location): Boolean {
            calls.add("$name:remove")
            return removes()
        }
    }
}
