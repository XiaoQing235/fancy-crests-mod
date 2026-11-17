package dev.fancycrests.core.config

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import java.nio.file.Path
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Refresh-period validation of nametag lines: 1..72000
 * inclusive and rejection of 0, 72001 and non-integers with the exact path.
 */
class NametagLineRefreshTicksTest {

    private fun service(): ConfigService = ConfigService(Path.of("config.yaml"), Executor {})

    private fun rootWithRefreshTicks(value: JsonPrimitive?): JsonObject {
        val line = JsonObject()
        line.addProperty("content", "%player%")
        if (value != null) line.add("refreshTicks", value)
        val lines = JsonArray()
        lines.add(line)
        val nametag = JsonObject()
        nametag.add("lines", lines)
        val root = JsonObject()
        root.add("nametag", nametag)
        return root
    }

    private fun parseErrors(value: JsonPrimitive?): List<ConfigError> {
        return try {
            service().parseConfig(rootWithRefreshTicks(value))
            emptyList()
        } catch (e: ConfigService.ConfigParseException) {
            e.errors
        }
    }

    @Test
    fun `missing refreshTicks uses the default`() {
        val config = service().parseConfig(rootWithRefreshTicks(null))
        assertEquals(NametagLineConfig.DEFAULT_REFRESH_TICKS, config.nametagLines.single().refreshTicks)
    }

    @Test
    fun `boundaries 1 and 72000 are accepted`() {
        assertTrue(parseErrors(JsonPrimitive(1)).isEmpty())
        assertTrue(parseErrors(JsonPrimitive(72000)).isEmpty())
        val config = service().parseConfig(rootWithRefreshTicks(JsonPrimitive(72000)))
        assertEquals(72000, config.nametagLines.single().refreshTicks)
    }

    @Test
    fun `zero and 72001 are rejected with the exact path`() {
        val errors = parseErrors(JsonPrimitive(0))
        assertTrue(errors.any { it.path == "nametag.lines[0].refreshTicks" }, errors.toString())
        assertTrue(parseErrors(JsonPrimitive(72001)).any { it.path == "nametag.lines[0].refreshTicks" })
    }

    @Test
    fun `non-integer values are rejected with the exact path`() {
        for (bad in listOf(JsonPrimitive(1.5), JsonPrimitive("20"), JsonPrimitive(true))) {
            val errors = parseErrors(bad)
            assertTrue(
                errors.any { it.path == "nametag.lines[0].refreshTicks" },
                "expected rejection for $bad, got $errors",
            )
        }
    }

    @Test
    fun `negative values are rejected`() {
        assertTrue(parseErrors(JsonPrimitive(-5)).any { it.path == "nametag.lines[0].refreshTicks" })
    }}
