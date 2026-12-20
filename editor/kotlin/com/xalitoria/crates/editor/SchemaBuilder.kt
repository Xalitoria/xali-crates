package com.xalitoria.crates.editor

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mc.xalitoria.crates.paper.data.model.AnimationConfig
import mc.xalitoria.crates.paper.data.model.CrateConfig
import mc.xalitoria.crates.paper.data.model.Validation
import mc.xalitoria.crates.paper.data.model.Within
import mc.xalitoria.crates.paper.data.model.WithinRange
import mc.xalitoria.crates.paper.service.CrateRegistry

/**
 * Walks the kotlinx.serialization descriptors of [CrateConfig] and [AnimationConfig], pairing every field with its
 * `@Within`/`@WithinRange` bounds and KDoc / default literal from [SourceDocs].
 */
@OptIn(ExperimentalSerializationApi::class)
class SchemaBuilder(
    private val docs: SourceDocs,
    private val version: String,
) {
    private val types = sortedMapOf<String, TypeDef>()

    fun build(): SchemaFile = SchemaFile(
        version = version,
        crateRoot = describe(CrateConfig.serializer().descriptor),
        animationRoot = describe(AnimationConfig.serializer().descriptor),
        builtinAnimations = Validation.BUILTIN_ANIMATIONS.sorted(),
        providedAnimations = CrateRegistry.DEFAULT_ANIMATION_NAMES.sorted(),
        types = types,
    )

    private fun describe(descriptor: SerialDescriptor): String {
        val id = descriptor.serialName.removeSuffix("?").substringAfterLast('.')
        if (id in types) return id
        types[id] = TypeDef(fields = [])
        val source = docs.find(descriptor.serialName.removeSuffix("?"))
        val fields = (0 until descriptor.elementsCount).map { index ->
            val key = descriptor.getElementName(index)
            val fieldDesc = descriptor.getElementDescriptor(index)
            val documented = source?.fields?.get(key)
            val annotations = descriptor.getElementAnnotations(index)
            val within = annotations.filterIsInstance<Within>().firstOrNull()
            val withinRange = annotations.filterIsInstance<WithinRange>().firstOrNull()
            val min = within?.min?.takeIf { it != Long.MIN_VALUE }?.let(::JsonPrimitive)
                ?: withinRange?.min?.takeIf { it.isFinite() }?.let(::JsonPrimitive)
            val max = within?.max?.takeIf { it != Long.MAX_VALUE }?.let(::JsonPrimitive)
                ?: withinRange?.max?.takeIf { it.isFinite() }?.let(::JsonPrimitive)
            val isEnum = fieldDesc.kind == SerialKind.ENUM
            val elementIsEnum = fieldDesc.kind == StructureKind.LIST && fieldDesc.getElementDescriptor(0).kind == SerialKind.ENUM
            FieldDef(
                key = key,
                type = typeOf(fieldDesc),
                required = !descriptor.isElementOptional(index),
                nullable = fieldDesc.isNullable,
                default = documented?.default?.let { literal(it, isEnum = isEnum, elementIsEnum = elementIsEnum) },
                min = min,
                max = max,
                doc = documented?.doc?.takeIf { it.isNotEmpty() },
            )
        }
        types[id] = TypeDef(doc = source?.doc?.takeIf { it.isNotEmpty() }, fields = fields)
        return id
    }

    private fun typeOf(descriptor: SerialDescriptor): FieldType = when {
        descriptor.kind is PrimitiveKind -> when (descriptor.kind) {
            PrimitiveKind.BOOLEAN -> FieldType.Switch
            PrimitiveKind.BYTE, PrimitiveKind.SHORT, PrimitiveKind.INT, PrimitiveKind.LONG -> FieldType.Whole
            PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE -> FieldType.Decimal
            else -> FieldType.Text
        }
        descriptor.kind == SerialKind.ENUM -> EnumType(descriptor.elementNames.toList())
        descriptor.kind == StructureKind.LIST -> ListType(typeOf(descriptor.getElementDescriptor(0)))
        descriptor.kind == StructureKind.MAP -> MapType(typeOf(descriptor.getElementDescriptor(1)))
        descriptor.kind == StructureKind.CLASS || descriptor.kind == StructureKind.OBJECT -> ObjectType(describe(descriptor))
        else -> FieldType.Anything
    }

    companion object {
        private val DYNAMIC_WRAPPER = Regex("""Dynamic\w+\((.*)\)""")
        private val INT_LITERAL = Regex("""-?\d[\d_]*[Ll]?""")
        private val FLOAT_LITERAL = Regex("""-?\d[\d_]*(?:\.\d+[Ff]?|[Ff])""")
        private val DURATION_LITERAL = Regex("""(\d+)\.(seconds|minutes|milliseconds)""")
        private val QUALIFIED_ENUM = Regex("""[\w.]+\.([A-Z][A-Z0-9_]*)""")
        private val ENUM_IDENT = Regex("""[A-Z][A-Z0-9_]*""")

        /** The default of a property as JSON, for literals that can be represented; null for expressions. */
        fun literal(expression: String, isEnum: Boolean = false, elementIsEnum: Boolean = false): JsonElement? {
            val text = expression.trim()
            DYNAMIC_WRAPPER.matchEntire(text)?.let { return literal(it.groupValues[1], isEnum, elementIsEnum) }
            return when {
                text == "null" -> null
                text == "[]" || text == "emptyList()" -> JsonArray([])
                text == "emptyMap()" -> JsonObject(emptyMap())
                text == "true" -> JsonPrimitive(true)
                text == "false" -> JsonPrimitive(false)
                text.startsWith("\"") -> parseStringLiteral(text)?.let(::JsonPrimitive)
                INT_LITERAL.matches(text) -> text.removeSuffix("L").removeSuffix("l").replace("_", "").toLongOrNull()?.let(::JsonPrimitive)
                FLOAT_LITERAL.matches(text) -> text.removeSuffix("f").removeSuffix("F").replace("_", "").toDoubleOrNull()?.let(::JsonPrimitive)
                DURATION_LITERAL.matches(text) -> {
                    val [n, unit] = text.split('.')
                    JsonPrimitive(n + when (unit) { "seconds" -> "s"; "minutes" -> "m"; else -> "ms" })
                }
                QUALIFIED_ENUM.matches(text) -> JsonPrimitive(text.substringAfterLast('.'))
                isEnum && ENUM_IDENT.matches(text) -> JsonPrimitive(text)
                text.startsWith("[") && text.endsWith("]") -> {
                    val inner = text.substring(1, text.length - 1).trim()
                    if (inner.isEmpty()) JsonArray([])
                    else {
                        val parts = splitTopLevel(inner) ?: return null
                        val items = parts.mapNotNull { literal(it, isEnum = elementIsEnum) }
                        if (items.size == parts.size) JsonArray(items) else null
                    }
                }
                else -> null
            }
        }

        private fun parseStringLiteral(text: String): String? {
            if (text.length < 2 || !text.startsWith("\"") || !text.endsWith("\"")) return null
            val out = StringBuilder(text.length - 2)
            var i = 1
            while (i < text.length - 1) {
                val c = text[i]
                if (c == '"') return null // Reject unescaped inner quotes such as `"a" + "b"`.
                if (c == '\\') {
                    i++
                    if (i >= text.length - 1) return null
                    when (val esc = text[i]) {
                        '"', '\\', '\'', '$' -> out.append(esc)
                        'n' -> out.append('\n')
                        'r' -> out.append('\r')
                        't' -> out.append('\t')
                        'b' -> out.append('\b')
                        else -> return null
                    }
                } else {
                    out.append(c)
                }
                i++
            }
            return out.toString()
        }

        private fun splitTopLevel(inner: String): List<String>? {
            val parts = mutableListOf<String>()
            val current = StringBuilder()
            var depth = 0
            var inString = false
            var i = 0
            while (i < inner.length) {
                val c = inner[i]
                when {
                    inString -> {
                        current.append(c)
                        if (c == '\\') {
                            i++
                            if (i >= inner.length) return null
                            current.append(inner[i])
                        } else if (c == '"') {
                            inString = false
                        }
                    }
                    c == '"' -> { inString = true; current.append(c) }
                    c in "([{" -> { depth++; current.append(c) }
                    c in ")]}" -> { depth--; if (depth < 0) return null; current.append(c) }
                    c == ',' && depth == 0 -> {
                        val item = current.toString().trim()
                        if (item.isEmpty()) return null
                        parts += item
                        current.clear()
                    }
                    else -> current.append(c)
                }
                i++
            }
            if (inString || depth != 0) return null
            val tail = current.toString().trim()
            if (tail.isNotEmpty()) parts += tail
            return parts
        }
    }
}
