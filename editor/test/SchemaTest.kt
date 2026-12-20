import com.xalitoria.crates.editor.SchemaBuilder
import com.xalitoria.crates.editor.SchemaFile
import com.xalitoria.crates.editor.SourceDocs
import com.xalitoria.crates.editor.schema
import com.xalitoria.crates.editor.schemaJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SchemaTest {
    private val cratesDir: Path = Path.of(System.getProperty("user.dir")).parent
    private val file: Path = cratesDir.resolve("editor/web/schema.json")

    @Test
    fun `web schema JSON is up to date`() {
        assertTrue(Files.exists(file), "Missing $file — run ./gradlew :crates:editor:schema")
        val fresh = schema(cratesDir, "test")
        val current = Files.readString(file).replace(Regex("\"version\": \"[^\"]*\""), "\"version\": \"test\"")
        assertEquals(fresh, current, "crates/editor/web/schema.json is out of date — run ./gradlew :crates:editor:schema")
    }

    @Test
    fun `schema covers crate and animation roots with docs`() {
        val parsed = schemaJson.decodeFromString(SchemaFile.serializer(), Files.readString(file))
        assertEquals("CrateConfig", parsed.crateRoot)
        assertEquals("AnimationConfig", parsed.animationRoot)
        assertTrue("CrateConfig" in parsed.types)
        assertTrue("RewardConfig" in parsed.types)
        assertTrue("AnimationConfig" in parsed.types)
        assertTrue("AnimationStage" in parsed.types)
        assertTrue("csgo" in parsed.builtinAnimations)
        assertTrue("csgo" in parsed.providedAnimations)
        assertTrue("starburst" in parsed.providedAnimations)
        val rewardFields = parsed.types.getValue("RewardConfig").fields.associateBy { it.key }
        assertTrue("weight" in rewardFields)
        assertTrue("display-item" in rewardFields)
        assertTrue("redeem" in rewardFields)
        assertFalse(rewardFields.getValue("weight").doc.isNullOrBlank())
        assertTrue("RerollConfig" in parsed.types)
        val openingFields = parsed.types.getValue("OpeningConfig").fields.associateBy { it.key }
        assertEquals("-1", openingFields.getValue("required-slots").min?.toString())
        assertEquals("36", openingFields.getValue("required-slots").max?.toString())
    }

    @Test
    fun `literal parser handles escapes, quoted commas, enum lists, durations, and rejects concatenation`() {
        assertNull(SchemaBuilder.literal("null"))
        assertEquals(JsonPrimitive("hi \"there\"\n\$1\\t\t"), SchemaBuilder.literal(""""hi \"there\"\n\$1\\t\t""""))
        assertNull(SchemaBuilder.literal(""""a" + "b""""))
        assertEquals(JsonArray([JsonPrimitive("a, b"), JsonPrimitive("c")]), SchemaBuilder.literal("""["a, b", "c"]"""))
        assertEquals(JsonPrimitive(1.0), SchemaBuilder.literal("1f"))
        assertEquals(JsonPrimitive("5s"), SchemaBuilder.literal("5.seconds"))
        assertEquals(JsonPrimitive("STATIC"), SchemaBuilder.literal("ObtainMethod.STATIC"))
        assertEquals(JsonPrimitive("STATIC"), SchemaBuilder.literal("STATIC", isEnum = true))
        assertNull(SchemaBuilder.literal("STATIC", isEnum = false))
        assertEquals(JsonArray([JsonPrimitive("LEFT"), JsonPrimitive("RIGHT")]), SchemaBuilder.literal("[LEFT, RIGHT]", elementIsEnum = true))
        assertNull(SchemaBuilder.literal("[LEFT, RIGHT]", elementIsEnum = false))
    }

    @Test
    fun `SourceDocs skips line comments inside primary constructors`() {
        val docs = SourceDocs.scanFile(
            """
            package a.b
            data class Sample(
                // Contains a stray ) and , in a line comment
                val count: Int = 3, // trailing comment )
                val name: String = "ok",
            )
            """.trimIndent(),
        ).toMap().getValue("a.b.Sample")
        assertEquals("3", docs.fields.getValue("count").default)
        assertEquals("\"ok\"", docs.fields.getValue("name").default)
    }

    @Test
    fun `SourceDocs preserves fenced code blocks and bullet lists`() {
        val cleaned = SourceDocs.clean(
            """
            /**
             * Intro with [link].
             *
             * - first [item]
             *   continued;
             * - second item.
             *
             * ```yaml
             * key:
             *   nested: [a]
             * ```
             */
            """.trimIndent(),
        )
        assertEquals(
            "Intro with `link`.\n\n- first `item` continued;\n- second item.\n\n```yaml\nkey:\n  nested: [a]\n```",
            cleaned,
        )
    }
}
