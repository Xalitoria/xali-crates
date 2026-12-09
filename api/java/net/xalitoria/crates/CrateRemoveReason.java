package net.xalitoria.crates;

/**
 * Reason a placed crate was removed from a world.
 * Defined in Java so the public API stays free of {@code kotlin.enums.EnumEntries}.
 */
public enum CrateRemoveReason {
    /** Broken by a sneaking admin. */
    ADMIN_BREAK,
    /** Consumed after opening a single-use ({@code DYNAMIC} / {@code LUCKY_CHEST}) crate. */
    SINGLE_USE,
    /** Removed automatically when its expiry timer elapsed. */
    EXPIRED,
    /** Removed by an administrative command. */
    COMMAND,
    /** Removed through the public API. */
    API,
    /** Removed for another internal reason (for example, furniture anchor migration). */
    OTHER
}
