package dev.fancycrests.core.config

import com.google.gson.JsonPrimitive
import dev.fancycrests.api.PermissionVerdict
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

class ConfigLayoutTest {
    @TempDir
    lateinit var directory: Path

    @Test
    fun `split layout validates and recovers the entire catalog and permissions`() {
        val main = directory.resolve("config.yaml")
        val titles = directory.resolve("titles.yaml")
        val permissions = directory.resolve("permissions.yaml")
        val player = UUID(0, 1)
        val service = ConfigService(main, Runnable::run)
        try {
            assertIs<ConfigLoadResult.Success>(service.loadOrCreate())
            Files.writeString(titles, """
                titles:
                  veteran:
                    slot: prefix
                    text: "&6[Veteran]"
                    menu:
                      icon: minecraft:gold_ingot
                  builder: {slot: prefix, text: Builder}
            """.trimIndent())
            assertIs<ConfigLoadResult.Success>(awaitResult(service::reloadAsync))
            val veteran = service.current.titles.first()
            assertEquals(listOf("veteran", "builder"), service.current.toTitleDefinitions().keys.map { it.value })
            assertEquals("veteran", veteran.id)
            assertEquals("&6[Veteran]", veteran.displayName)

            assertIs<ConfigLoadResult.Success>(awaitResult {
                service.setAdminSetting(AdminSetting.CHAT, JsonPrimitive(true), it)
            })
            assertTrue(Files.readString(main).contains("chat:\n    enabled: true"))
            assertIs<ConfigLoadResult.Success>(awaitResult {
                service.setAdminPermission(player, "example.veteran", PermissionVerdict.ALLOW, it)
            })
            assertTrue(Files.readString(permissions).contains("example.veteran"))

            Files.writeString(titles, "titles: {veteran: {slot: invalid, text: Veteran}}")
            val failure = assertIs<ConfigLoadResult.Failure>(awaitResult(service::reloadAsync))
            assertEquals("titles.yaml:titles.veteran.slot", failure.errors.single().path)
            assertEquals(veteran, service.current.titles.first())
            Files.delete(titles)
        } finally {
            service.stop()
        }
        val restarted = ConfigService(main, Runnable::run)
        try {
            val fallback = assertIs<ConfigLoadResult.Success>(restarted.loadOrCreate())
            assertEquals(LoadState.FALLBACK_LAST_GOOD, fallback.state)
            assertEquals(listOf("veteran", "builder"), fallback.config.titles.map { it.id })
            assertEquals(listOf("example.veteran"), fallback.config.permissions.nodes[player]?.allow)
        } finally {
            restarted.stop()
        }
    }

    @Test
    fun `single-file configuration and old recovery copy are rejected`() {
        val main = directory.resolve("config.yaml")
        val oldConfig = "channels: {chat: true}"
        writeSplitConfig(main, oldConfig)
        val service = ConfigService(main, Runnable::run)
        try {
            Files.writeString(service.lastGoodPath, oldConfig)
            val failure = assertIs<ConfigLoadResult.Failure>(service.loadOrCreate())
            assertEquals("config.yaml:layout", failure.errors.single().path)
            assertEquals(LoadState.PROTECTED, service.loadState)
            assertEquals(oldConfig, Files.readString(main))
            assertEquals(oldConfig, Files.readString(service.lastGoodPath))
        } finally {
            service.stop()
        }
    }

    private fun awaitResult(start: ((ConfigLoadResult) -> Unit) -> Unit): ConfigLoadResult {
        val result = CompletableFuture<ConfigLoadResult>()
        start { result.complete(it) }
        return result.get(5, TimeUnit.SECONDS)
    }
}
