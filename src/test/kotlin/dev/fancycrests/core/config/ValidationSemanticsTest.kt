package dev.fancycrests.core.config

import com.google.gson.JsonParser
import java.nio.file.Path
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Boundary validation for supported configuration values. */
class ValidationSemanticsTest {

    private fun service(): ConfigService = ConfigService(Path.of("config.yaml"), Executor {})

    private fun parse(json: String): FancyCrestsConfig =
        service().parseConfig(JsonParser.parseString(json).asJsonObject)

    private fun errorsFor(json: String): List<ConfigError> = try {
        parse(json)
        emptyList()
    } catch (e: ConfigService.ConfigParseException) {
        e.errors
    }

    /**
     * Parses (unless a template is already present) and then runs the
     * semantic validator, which is the stage that enforces the cross-field
     * rules. Parse failures are returned directly.
     */
    private fun validateJson(json: String): List<ConfigError> {
        val root = JsonParser.parseString(json).asJsonObject
        if (!root.has("displayTemplate")) {
            root.add("displayTemplate", JsonParser.parseString("""[{"type": "name"}]"""))
        }
        val config = try {
            service().parseConfig(root)
        } catch (e: ConfigService.ConfigParseException) {
            return e.errors
        }
        return service().validate(config)
    }

    private fun assertParseError(json: String, path: String) {
        val errors = errorsFor(json)
        assertTrue(errors.any { it.path == path }, "expected a parse error at $path for $json, got $errors")
    }

    // ---- equipment limits ----------------------------------------------------

    @Test
    fun `equipment limits accept zero and reject negatives or over-cap values`() {
        assertEquals(
            0,
            parse("""{"equipment": {"maxPrefixes": 0, "maxSuffixes": 0}}""").equipment.maxPrefixes,
        )
        assertEquals(10, parse("""{"equipment": {"maxPrefixes": 10}}""").equipment.maxPrefixes)
        assertParseError("""{"equipment": {"maxPrefixes": -1}}""", "equipment.maxPrefixes")
        assertParseError("""{"equipment": {"maxSuffixes": 11}}""", "equipment.maxSuffixes")
    }

    @Test
    fun `zero limits survive semantic validation`() {
        assertEquals(
            emptyList(),
            validateJson("""{"equipment": {"maxPrefixes": 0, "maxSuffixes": 0}}"""),
        )
    }

    // ---- nickname lengths ----------------------------------------------------

    @Test
    fun `nickname lengths stay inside one to sixty-four`() {
        assertParseError("""{"nickname": {"minLength": 0}}""", "nickname.minLength")
        assertParseError("""{"nickname": {"maxLength": 0}}""", "nickname.maxLength")
        assertParseError("""{"nickname": {"maxLength": 65}}""", "nickname.maxLength")
        assertEquals(64, parse("""{"nickname": {"maxLength": 64}}""").nickname.maxLength)
    }

    @Test
    fun `minLength must not exceed maxLength`() {
        val errors = validateJson("""{"nickname": {"minLength": 10, "maxLength": 5}}""")
        assertTrue(
            errors.any { it.path == "nickname.minLength" && it.message.contains("must not exceed") },
            errors.toString(),
        )
    }

    // ---- title numbers ---------------------------------------------

    @Test
    fun `title numbers are bounded`() {
        assertEquals(
            10000,
            parse(
                """{"titles": [{"id": "t", "slot": "prefix", "displayName": "d", "text": "x", "sortOrder": 10000}]}""",
            ).titles.single().sortOrder,
        )
        assertParseError(
            """{"titles": [{"id": "t", "slot": "prefix", "displayName": "d", "text": "x", "sortOrder": 10001}]}""",
            "titles[0].sortOrder",
        )
    }

    // ---- render distance -----------------------------------------------------

    @Test
    fun `render distance stays inside eight to one hundred twenty-eight blocks`() {
        assertParseError("""{"render": {"distanceBlocks": 7.9}}""", "render.distanceBlocks")
        assertParseError("""{"render": {"distanceBlocks": 128.1}}""", "render.distanceBlocks")
        assertEquals(8.0, parse("""{"render": {"distanceBlocks": 8.0}}""").render.distanceBlocks)
        assertEquals(128.0, parse("""{"render": {"distanceBlocks": 128}}""").render.distanceBlocks)
    }

    @Test
    fun `line spacing must be finite and non-negative`() {
        assertTrue(validateJson("""{"render": {"lineSpacing": -0.25}}""").any { it.path == "render.lineSpacing" })
        assertTrue(validateJson("""{"render": {"lineSpacing": 0.25}}""").none { it.path == "render.lineSpacing" })
    }

    // ---- exact integer parsing ----------------------------------------------

    @Test
    fun `exponent notation is rejected instead of evaluated`() {
        assertParseError("""{"equipment": {"maxPrefixes": 1e5}}""", "equipment.maxPrefixes")
        assertParseError("""{"nickname": {"maxLength": 1E2}}""", "nickname.maxLength")
    }

    @Test
    fun `values beyond the Int range are rejected instead of saturated`() {
        assertParseError(
            """{"equipment": {"maxPrefixes": 99999999999999999999}}""",
            "equipment.maxPrefixes",
        )
        assertParseError("""{"nickname": {"maxLength": 1e400}}""", "nickname.maxLength")
    }
}
