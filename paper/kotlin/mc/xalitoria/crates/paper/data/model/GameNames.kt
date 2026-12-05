package mc.xalitoria.crates.paper.data.model

/**
 * Whether the names a crate file writes exist in the game. Validation asks this so that a typo is reported instead of
 * quietly becoming a chest, no sound or no particle. Each answer is what is wrong with a name, or null.
 */
interface GameNames {
    /** A `material`: a vanilla item, or `head:`, `texture:`, `nexo:`, `itemsadder:`, `hdb:`. */
    fun item(spec: String): String? = null

    /** A material of a block that is mined (`lucky-chest.blocks`). */
    fun block(name: String): String? = null
    fun enchantment(name: String): String? = null
    fun itemFlag(name: String): String? = null
    fun sound(key: String): String? = null
    fun particle(name: String): String? = null
    fun entity(name: String): String? = null

    /** An item's `data`: a whole item saved by the in-game editor. */
    fun itemData(data: String): String? = null

    /** Knows nothing, so it finds nothing wrong: for where there is no running server. */
    object Unchecked : GameNames
}
