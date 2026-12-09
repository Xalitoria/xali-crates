package com.xalitoria.crates.editor

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/**
 * Shape of `crates/editor/web/schema.json`. Generated from the Kotlin serializer descriptors and KDoc comments of
 * `CrateConfig` and `AnimationConfig` so the web editor cannot drift from the plugin schema.
 */
@Serializable
data class SchemaFile(
    val version: String,
    /** Root type name for `crates/<id>.yml`. */
    val crateRoot: String,
    /** Root type name for `animations/<id>.yml`. */
    val animationRoot: String,
    /** Fallback-valid animation identifiers accepted in `opening.animation` even without a file in `animations/`. */
    val builtinAnimations: List<String>,
    /** Provided editable animation files seeded into `animations/` on startup. */
    val providedAnimations: List<String> = [],
    /** Every serializable class reachable from [crateRoot] or [animationRoot]. */
    val types: Map<String, TypeDef>,
)

/** Schema description of one serializable model class and its [fields]. */
@Serializable
data class TypeDef(
    val doc: String? = null,
    val fields: List<FieldDef>,
)

/** Schema description of one YAML field on a [TypeDef]. */
@Serializable
data class FieldDef(
    /** YAML key name (kebab-case / `@SerialName`). */
    val key: String,
    val type: FieldType,
    val required: Boolean,
    val nullable: Boolean = false,
    /** Default value as JSON when written as a literal in the Kotlin source. */
    val default: JsonElement? = null,
    /** Inclusive lower bound from `@Within` or `@WithinRange`. */
    val min: JsonPrimitive? = null,
    /** Inclusive upper bound from `@Within` or `@WithinRange`. */
    val max: JsonPrimitive? = null,
    val doc: String? = null,
)

/** Serialized value-type descriptor emitted in `schema.json` for a [FieldDef]. */
@Serializable
sealed interface FieldType {
    @Serializable @SerialName("string") data object Text : FieldType
    @Serializable @SerialName("int") data object Whole : FieldType
    @Serializable @SerialName("number") data object Decimal : FieldType
    @Serializable @SerialName("boolean") data object Switch : FieldType
    @Serializable @SerialName("any") data object Anything : FieldType
}

/** Enum [FieldType] listing allowed serialized string [values]. */
@Serializable @SerialName("enum") data class EnumType(val values: List<String>) : FieldType

/** List [FieldType] whose elements have type [of]. */
@Serializable @SerialName("list") data class ListType(val of: FieldType) : FieldType

/** Map [FieldType] whose string-keyed values have type [of]. */
@Serializable @SerialName("map") data class MapType(val of: FieldType) : FieldType

/** Nested object [FieldType] referencing [type] in [SchemaFile.types]. */
@Serializable @SerialName("object") data class ObjectType(val type: String) : FieldType

/** Pretty-printing JSON codec used to emit and parse `schema.json`. */
val schemaJson = Json {
    classDiscriminator = "kind"
    prettyPrint = true
    prettyPrintIndent = "  "
    explicitNulls = false
}
