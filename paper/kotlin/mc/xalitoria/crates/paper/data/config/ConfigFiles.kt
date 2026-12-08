package mc.xalitoria.crates.paper.data.config

import com.charleskorn.kaml.YamlInput
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlNull
import com.xalitoria.util.config.YamlFile
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import mc.xalitoria.crates.paper.data.model.KeySource
import java.nio.file.Path

/**
 * Loads `config.yml` and `language/<language>.yml` from [dataPath]. `YamlFile.load()` is what writes the defaults on the
 * first start, so both files are loaded here and never just constructed.
 */
object ConfigFiles {
    fun main(dataPath: Path): YamlFile<MainConfig> =
        YamlFile(dataPath.resolve("config.yml"), MainConfigCompatSerializer, default = { MainConfig() })
            .also { it.load() }
            .also { it.data.validate() }

    fun messages(dataPath: Path, language: String): YamlFile<MessageConfig> =
        YamlFile(dataPath.resolve("language/$language.yml"), MessageConfig.serializer(), default = { MessageConfig() })
            .also { it.load() }
}

/**
 * Serializes [MainConfig] identically to its generated serializer (keeping all `@YamlComment`s and omitting removed keys)
 * while translating legacy `keys.prioritize-physical: false` to [KeySource.VIRTUAL_FIRST] when `keys.source` is absent.
 */
internal object MainConfigCompatSerializer : KSerializer<MainConfig> {
    private val delegate = MainConfig.serializer()

    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: MainConfig) {
        delegate.serialize(encoder, value)
    }

    override fun deserialize(decoder: Decoder): MainConfig {
        val yamlInput = decoder as? YamlInput ?: return delegate.deserialize(decoder)
        val root = yamlInput.node
        val decoded = yamlInput.yaml.decodeFromYamlNode(delegate, root)
        val keysNode = (root as? YamlMap)?.get<YamlNode>("keys") as? YamlMap ?: return decoded
        val hasSource = keysNode.get<YamlNode>("source").let { it != null && it !is YamlNull }
        if (hasSource) return decoded
        val legacyPrioritizePhysical = runCatching { keysNode.getScalar("prioritize-physical")?.toBoolean() }.getOrNull()
        return if (legacyPrioritizePhysical == false) {
            decoded.copy(keys = decoded.keys.copy(source = KeySource.VIRTUAL_FIRST))
        } else {
            decoded
        }
    }
}
