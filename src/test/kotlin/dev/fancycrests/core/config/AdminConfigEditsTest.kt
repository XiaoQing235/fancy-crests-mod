package dev.fancycrests.core.config

import com.google.gson.JsonPrimitive
import dev.fancycrests.api.PermissionVerdict
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path

class AdminConfigEditsTest {
    @TempDir
    lateinit var temp: Path

    @Test
    fun `queued edits preserve settings rules and comments across restart`() {
        val file = temp.resolve("config.yaml")
        writeSplitConfig(file, """
            # Keep this header
            layout: split
            display:
              # Keep this channel comment
              chat: {enabled: false}
              nameTemplate:
                - type: name
        """.trimIndent())
        val target = UUID.randomUUID()
        val service = ConfigService(file, Runnable::run)
        try {
            assertIs<ConfigLoadResult.Success>(service.loadOrCreate())
            val allow = CompletableFuture<ConfigLoadResult>()
            val preview = CompletableFuture<ConfigLoadResult>()
            service.setAdminPermission(target, "test.*", PermissionVerdict.ALLOW) { allow.complete(it) }
            service.setAdminSetting(AdminSetting.PREVIEW_LINES, JsonPrimitive(2)) { preview.complete(it) }
            assertIs<ConfigLoadResult.Success>(allow.get(5, TimeUnit.SECONDS))
            assertIs<ConfigLoadResult.Success>(preview.get(5, TimeUnit.SECONDS))
            assertEquals(2, service.current.nametagPreviewLines)
            assertEquals(1, service.current.nametagLines.size)
            assertEquals(listOf("test.*"), service.current.permissions.nodes[target]?.allow)
            assertFalse(service.current.channels.chat)
            val saved = Files.readString(file)
            assertContains(saved, "# Keep this header")
            assertContains(saved, "# Keep this channel comment")
            val snapshot = ConfigYaml.parse(Files.readString(service.lastGoodPath)).asJsonObject
            assertEquals(saved, snapshot.get("config.yaml").asString)

            val deny = CompletableFuture<ConfigLoadResult>()
            service.setAdminPermission(target, "test.*", PermissionVerdict.DENY) { deny.complete(it) }
            val changed = assertIs<ConfigLoadResult.Success>(deny.get(5, TimeUnit.SECONDS))
            assertEquals(NodeGrants(emptyList(), listOf("test.*")), changed.config.permissions.nodes[target])
            val clear = CompletableFuture<ConfigLoadResult>()
            service.setAdminPermission(target, "test.*", PermissionVerdict.UNDEFINED) { clear.complete(it) }
            assertTrue(assertIs<ConfigLoadResult.Success>(clear.get(5, TimeUnit.SECONDS)).config.permissions.nodes.isEmpty())
        } finally {
            service.stop()
        }
        val restarted = ConfigService(file, Runnable::run)
        try {
            assertIs<ConfigLoadResult.Success>(restarted.loadOrCreate())
            assertEquals(2, restarted.current.nametagPreviewLines)
            assertTrue(restarted.current.permissions.nodes.isEmpty())
        } finally {
            restarted.stop()
        }
    }

    @Test
    fun `invalid setting leaves disk active config and last good untouched`() {
        val file = temp.resolve("config.yaml")
        val service = ConfigService(file, Runnable::run)
        try {
            service.loadOrCreate()
            val saved = Files.readString(file)
            val version = service.version
            val result = CompletableFuture<ConfigLoadResult>()
            service.setAdminSetting(AdminSetting.PREVIEW_LINES, JsonPrimitive(257)) { result.complete(it) }
            assertTrue(assertIs<ConfigLoadResult.Failure>(result.get(5, TimeUnit.SECONDS))
                .errors.any { it.path == "config.yaml:nametag.previewLines" })
            assertEquals(version, service.version)
            assertEquals(saved, Files.readString(file))
        } finally {
            service.stop()
        }
    }
}
