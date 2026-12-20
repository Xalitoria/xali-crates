package mc.xalitoria.crates.paper.service

import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import mc.xalitoria.crates.paper.data.model.GameNames
import org.bukkit.Bukkit
import org.bukkit.Material
import org.bukkit.NamespacedKey
import org.bukkit.entity.EntityType
import org.bukkit.inventory.ItemFlag

/** [GameNames] answered by the running server, resolving each name the way the plugin does when it uses it. */
object BukkitNames : GameNames {
    private val customSources = mapOf(
        "nexo"         to "Nexo",
        "itemsadder"   to "ItemsAdder",
        "ia"           to "ItemsAdder",
        "hdb"          to "HeadDatabase",
        "headdatabase" to "HeadDatabase",
    )

    private fun material(name: String): Material? {
        val cleaned = name.substringBefore(';').trim()
        return Material.matchMaterial(cleaned) ?: Material.matchMaterial(cleaned.removePrefix("minecraft:"))
    }

    override fun item(spec: String): String? {
        val prefix = spec.substringBefore(':', "").lowercase()
        if (prefix == "head" || prefix == "texture") return null
        customSources[prefix]?.let { plugin ->
            return if (Bukkit.getPluginManager().isPluginEnabled(plugin)) null else "'$spec' needs $plugin, which is not enabled: a chest is shown instead"
        }
        val material = material(spec) ?: return "there is no material '$spec': a chest is used instead"
        return if (material.isItem) null else "'$spec' cannot be an item: a chest is used instead"
    }

    override fun block(name: String): String? {
        val material = material(name) ?: return "there is no material '$name'"
        return if (material.isBlock) null else "'$name' is not a block"
    }

    private fun key(name: String): NamespacedKey? = NamespacedKey.fromString(name.trim().lowercase().replace(' ', '_'))

    override fun enchantment(name: String): String? {
        val key = key(name)?.takeIf { it.namespace == NamespacedKey.MINECRAFT }
        val found = key != null && RegistryAccess.registryAccess().getRegistry(RegistryKey.ENCHANTMENT).get(key) != null
        return if (found) null else "there is no enchantment '$name'"
    }

    override fun itemFlag(name: String): String? =
        if (ItemFlag.entries.any { it.name.equals(name, ignoreCase = true) }) null else "there is no item flag '$name'"

    override fun sound(key: String): String? {
        val parsed = key(key) ?: return "'$key' is not a sound key"
        // Another namespace is a resource pack's sound, which only the client knows.
        if (parsed.namespace != NamespacedKey.MINECRAFT) return null
        return if (RegistryAccess.registryAccess().getRegistry(RegistryKey.SOUND_EVENT).get(parsed) != null) null else "there is no sound '$key'"
    }

    override fun particle(name: String): String? {
        val particle = EffectPlayer.resolveParticle(name) ?: return "there is no particle '$name'"
        return if (EffectPlayer.isSpawnable(particle)) null else "particle '$name' needs a block, item or other value this plugin cannot give"
    }

    override fun entity(name: String): String? {
        val type = EntityType.entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: return "there is no entity type '$name': an armor stand is used"
        return if (type.isSpawnable) null else "'$name' cannot be spawned"
    }

    override fun itemData(data: String): String? =
        if (ItemFactory.decodeItem(data) != null) null else "is not an item this server can read: the other fields are used"
}
