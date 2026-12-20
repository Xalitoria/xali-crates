package mc.xalitoria.crates.paper.data.constants

import org.bukkit.permissions.PermissionDefault

/** Permission nodes for XaliCrates. */
object Permissions {
    const val USE = "xalicrates.use"
    const val KEYS = "xalicrates.keys"
    const val KEYS_SEND = "xalicrates.keys.send"
    const val CLAIM = "xalicrates.claim"
    const val PREVIEW = "xalicrates.preview"
    const val HISTORY = "xalicrates.history"
    const val TOP = "xalicrates.top"
    const val LUCKY_CHEST = "xalicrates.luckychest"
    const val LUCKY_CHEST_TOGGLE = "xalicrates.luckychest.toggle"
    const val PLACE_BYPASS = "xalicrates.place.bypass"
    /** Told when someone uses a copied, forged or revoked key. */
    const val ALERTS = "xalicrates.alerts"
    const val ADMIN = "xalicrates.admin"
    const val ADMIN_GIVE = "xalicrates.admin.give"
    const val ADMIN_TAKE = "xalicrates.admin.take"
    const val ADMIN_EDIT = "xalicrates.admin.edit"
    const val ADMIN_MIGRATE = "xalicrates.admin.migrate"

    /** Every node and who holds it when nobody has said otherwise. The plugin registers exactly these, and `CommandMapTest` checks each one is used. */
    val DEFAULTS: Map<String, PermissionDefault> = linkedMapOf(
        USE                to PermissionDefault.TRUE,
        KEYS               to PermissionDefault.TRUE,
        KEYS_SEND          to PermissionDefault.TRUE,
        CLAIM              to PermissionDefault.TRUE,
        PREVIEW            to PermissionDefault.TRUE,
        HISTORY            to PermissionDefault.TRUE,
        TOP                to PermissionDefault.TRUE,
        LUCKY_CHEST        to PermissionDefault.TRUE,
        LUCKY_CHEST_TOGGLE to PermissionDefault.TRUE,

        PLACE_BYPASS  to PermissionDefault.OP,
        ALERTS        to PermissionDefault.OP,
        ADMIN         to PermissionDefault.OP,
        ADMIN_GIVE    to PermissionDefault.OP,
        ADMIN_TAKE    to PermissionDefault.OP,
        ADMIN_EDIT    to PermissionDefault.OP,
        ADMIN_MIGRATE to PermissionDefault.OP,
    )
}
