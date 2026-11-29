package dev.fancycrests.core.config

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class ConfigYamlTest {
    @TempDir lateinit var directory: Path

    @Test
    fun `generated defaults are yaml that reloads successfully`() {
        val path = directory.resolve("config.yaml")
        val service = ConfigService(path, Executor { it.run() })
        try {
            assertTrue(service.loadOrCreate() is ConfigLoadResult.Success)
            val yaml = Files.readString(path)
            assertTrue(yaml.contains("display:"))
            assertTrue(yaml.contains("# Display name and independent output channels."))
            assertFalse(Regex("\\p{IsHan}").containsMatchIn(yaml), "generated config must be in English")
            assertTrue(yaml.contains("# Multi-line nametags"))
            val parsed = ConfigYaml.parse(yaml).asJsonObject
            assertTrue(parsed.has("nametag"), "defaults must contain the active nametag lines")
            assertTrue(parsed.getAsJsonObject("conditions").isEmpty)
            val before = service.current
            assertTrue(service.loadOrCreate() is ConfigLoadResult.Success)
            val after = service.current
            assertEquals(before.channels, after.channels)
            assertEquals(before.equipment, after.equipment)
            assertEquals(before.nickname.pattern.pattern(), after.nickname.pattern.pattern())
            assertEquals(before.displayTemplate, after.displayTemplate)
            assertEquals(before.render, after.render)
            assertEquals(before.nametagLines, after.nametagLines)
            assertEquals(before.titles, after.titles)
        } finally {
            service.stop()
        }
    }

    @Test
    fun `comments and spacing preserve existing configured values`() {
        val yaml = """
            channels:
              headRender: true
            conditions:
              nick:
                conditions: ["%player%=TestPlayer"]
                true: "&aYes"
                false: ""
            titles:
            - id: first
              slot: prefix
              displayName: First
              text: "&a[First]"
            - id: second
              slot: suffix
              displayName: Second
              text: "&b[Second]"
            nametag:
              lines:
              - content: "%condition:nick%"
                selfVisible: true
        """.trimIndent() + "\n"
        val annotated = ConfigYamlComments.annotate(yaml)
        assertEquals(ConfigYaml.parse(yaml), ConfigYaml.parse(annotated))
        assertTrue(annotated.contains("\n\n- id: second"))
        assertTrue(annotated.contains("# Multi-line nametags"))
    }

    @Test
    fun `yaml supports unquoted true and false keys and rejects duplicates`() {
        val parsed = ConfigYaml.parse("""
            conditions:
              nick:
                true: "%player%"
                false: "~%player%"
        """.trimIndent()).asJsonObject
        val nick = parsed.getAsJsonObject("conditions").getAsJsonObject("nick")
        assertEquals("%player%", nick.get("true").asString)
        assertEquals("~%player%", nick.get("false").asString)
        assertFailsWith<IllegalArgumentException> { ConfigYaml.parse("a: 1\na: 2") }
        assertFailsWith<IllegalArgumentException> { ConfigYaml.parse("a: &a [*a]") }
    }

    @Test
    fun `configuration text can exceed the previous parser size limit`() {
        val yaml = "#" + "x".repeat(3_000_000) + "\nnametag: {lines: []}\n"
        assertTrue(ConfigYaml.parse(yaml).asJsonObject.has("nametag"))
    }

}
