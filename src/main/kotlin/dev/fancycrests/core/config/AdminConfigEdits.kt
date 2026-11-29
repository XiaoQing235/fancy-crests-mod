package dev.fancycrests.core.config

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import dev.fancycrests.api.PermissionVerdict
import java.util.UUID

/** Server settings exposed as named, typed fields in both administrator entry points. */
internal enum class AdminSetting(
    val path: String,
    private val read: (FancyCrestsConfig) -> Any,
) {
    HEAD_RENDER("display.nametag.enabled", { it.channels.headRender }),
    CHAT("display.chat.enabled", { it.channels.chat }),
    TAB_LIST("display.tabList.enabled", { it.channels.tabList }),
    PLACEHOLDERS("display.placeholders.enabled", { it.channels.placeholdersExport }),
    NICKNAMES("nickname.allowSet", { it.nickname.allowSet }),
    PREFIX_LIMIT("equipment.maxPrefixes", { it.equipment.maxPrefixes }),
    SUFFIX_LIMIT("equipment.maxSuffixes", { it.equipment.maxSuffixes }),
    PREVIEW_LINES("nametag.previewLines", { it.nametagPreviewLines });

    fun value(config: FancyCrestsConfig): Any = read(config)

    fun parse(input: String): JsonPrimitive? = when (this) {
        PREFIX_LIMIT, SUFFIX_LIMIT, PREVIEW_LINES -> input.toIntOrNull()?.let(::JsonPrimitive)
        else -> input.toBooleanStrictOrNull()?.let(::JsonPrimitive)
    }
}

internal fun ConfigService.setAdminSetting(
    setting: AdminSetting,
    value: JsonPrimitive,
    callback: (ConfigLoadResult) -> Unit,
) = editAsync({ root ->
    if (setting == AdminSetting.PREVIEW_LINES && !root.has("nametag")) {
        listOf("nametag") to JsonObject().apply {
            add("previewLines", value)
            add("lines", JsonArray().apply {
                add(JsonObject().apply {
                    addProperty("content", DefaultConfig.create().nametagLines.single().content)
                })
            })
        }
    } else setting.path.split('.') to value
}, callback)

internal fun ConfigService.setAdminPermission(
    player: UUID,
    node: String,
    verdict: PermissionVerdict,
    callback: (ConfigLoadResult) -> Unit,
) = editAsync({ root ->
    val nodes = root.getAsJsonObject("permissions")?.getAsJsonObject("nodes")
    val key = nodes?.keySet()?.lastOrNull { UUID.fromString(it) == player } ?: player.toString()
    val previous = nodes?.getAsJsonObject(key)
    val allow = previous?.getAsJsonArray("allow")?.map { it.asString }.orEmpty().filterNot { it == node }
    val deny = previous?.getAsJsonArray("deny")?.map { it.asString }.orEmpty().filterNot { it == node }
    val newAllow = if (verdict == PermissionVerdict.ALLOW) allow + node else allow
    val newDeny = if (verdict == PermissionVerdict.DENY) deny + node else deny
    if (previous == null && newAllow.isEmpty() && newDeny.isEmpty()) {
        null
    } else {
        val updated = if (newAllow.isEmpty() && newDeny.isEmpty()) null else JsonObject().apply {
            add("allow", JsonArray().apply { newAllow.forEach { add(it) } })
            add("deny", JsonArray().apply { newDeny.forEach { add(it) } })
        }
        listOf("permissions", "nodes", key) to updated
    }
}, callback)

internal val adminPermissionPattern = Regex("[A-Za-z0-9_-]+(?:\\.[A-Za-z0-9_-]+)*(?:\\.\\*)?")
