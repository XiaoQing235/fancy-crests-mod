package dev.fancycrests.core.config

import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import dev.fancycrests.core.config.ConfigService.ConfigParseException
import java.nio.file.Path

/** Validates the file layout and assembles the document consumed by the configuration parser. */
internal object ConfigLayout {
    private val channels = linkedMapOf(
        "nametag" to "headRender",
        "chat" to "chat",
        "tabList" to "tabList",
        "placeholders" to "placeholdersExport",
    )
    private val menuFields = mapOf("name" to "displayName", "icon" to "iconItem", "order" to "sortOrder")

    val defaultTitles = """
        # Add titles by ID. Keep the ID stable after granting a title.
        # titles:
        #   veteran:
        #     slot: prefix
        #     text: "&6[Veteran]"
        #     menu:
        #       name: Veteran
        #       icon: minecraft:gold_ingot
        titles: {}
    """.trimIndent() + "\n"

    val defaultPermissions = """
        # Built-in permission rules by player UUID. Explicit denies take priority.
        # Each entry accepts allow and deny lists of permission nodes.
        permissions:
          nodes: {}
    """.trimIndent() + "\n"

    fun mapping(file: Path, yaml: String): JsonObject {
        val parsed = try {
            ConfigYaml.parse(yaml)
        } catch (e: Exception) {
            fail(file.fileName.toString(), "cannot parse YAML: ${e.message}")
        }
        return parsed as? JsonObject ?: fail(file.fileName.toString(), "root must be a mapping")
    }

    fun merge(sources: Map<Path, String>): JsonObject {
        val files = sources.keys.toList()
        val main = mapping(files[0], sources.getValue(files[0]))
        val mainName = files[0].fileName.toString()
        if (main.remove("layout") != JsonPrimitive("split")) fail("$mainName:layout", "must be split")
        for (key in listOf("channels", "displayTemplate", "titles", "permissions")) {
            if (main.has(key)) fail("$mainName:$key", "move this section to its split-layout location")
        }

        val display = objectField(main.remove("display"), "$mainName:display")
        requireFields(display, channels.keys + "nameTemplate", "$mainName:display")
        display.get("nameTemplate")?.let { main.add("displayTemplate", it) }
        main.add("channels", JsonObject().apply {
            for ((name, legacy) in channels) {
                val channel = objectField(display.get(name), "$mainName:display.$name")
                val supportsTemplate = name != "placeholders"
                requireFields(channel, if (supportsTemplate) setOf("enabled", "template") else setOf("enabled"),
                    "$mainName:display.$name")
                channel.get("enabled")?.let { add(legacy, it) }
                channel.get("template")?.let { add("${legacy}Template", it) }
            }
        })

        val titles = readCompanion(files[1], sources, "titles")
        main.add("titles", JsonArray().apply {
            for ((id, value) in titles.entrySet()) {
                val path = "titles.yaml:titles.$id"
                val title = value as? JsonObject ?: fail(path, "must be a mapping")
                requireFields(title, setOf("slot", "text", "permission", "category", "menu"), path)
                val menu = objectField(title.remove("menu"), "$path.menu")
                requireFields(menu, menuFields.keys, "$path.menu")
                title.addProperty("id", id)
                title.add("displayName", menu.get("name") ?: title.get("text") ?: JsonPrimitive(id))
                for ((field, legacy) in menuFields) {
                    if (field != "name") menu.get(field)?.let { title.add(legacy, it) }
                }
                add(title)
            }
        })
        main.add("permissions", readCompanion(files[2], sources, "permissions"))
        return main
    }

    fun defaultMain(legacy: JsonObject): JsonObject = JsonObject().apply {
        addProperty("layout", "split")
        val switches = legacy.remove("channels").asJsonObject
        add("display", JsonObject().apply {
            add("nameTemplate", legacy.remove("displayTemplate"))
            for ((name, old) in channels) {
                add(name, JsonObject().apply { add("enabled", switches.get(old)) })
            }
        })
        legacy.remove("titles")
        legacy.remove("permissions")
        for ((name, value) in legacy.entrySet()) add(name, value)
    }

    fun snapshot(sources: Map<Path, String>): String = ConfigYaml.dump(JsonObject().apply {
        for ((file, yaml) in sources) addProperty(file.fileName.toString(), yaml)
    })

    fun restore(files: List<Path>, snapshot: Path, yaml: String): Map<Path, String> {
        val root = mapping(snapshot, yaml)
        val name = snapshot.fileName.toString()
        requireFields(root, files.map { it.fileName.toString() }.toSet(), name)
        return files.associateWith { file ->
            val key = file.fileName.toString()
            val value = root.get(key) as? JsonPrimitive ?: fail("$name:$key", "missing snapshot document")
            if (!value.isString) fail("$name:$key", "snapshot document must be YAML text")
            value.asString
        }
    }

    fun sourceError(error: ConfigError, root: JsonObject): ConfigError {
        val title = Regex("""titles\[(\d+)](?:\.(.*))?""").matchEntire(error.path)
        if (title != null) {
            val (index, field) = title.destructured
            val id = root.getAsJsonArray("titles")[index.toInt()].asJsonObject.get("id").asString
            val suffix = menuFields.entries.firstOrNull { it.value == field }?.let { "menu.${it.key}" } ?: field
            return error.copy(path = "titles.yaml:titles.$id" + if (suffix.isEmpty()) "" else ".$suffix")
        }
        val path = error.path
        if (path.startsWith("permissions")) return error.copy(path = "permissions.yaml:$path")
        if (path.startsWith("displayTemplate")) {
            return error.copy(path = "config.yaml:display.nameTemplate" + path.removePrefix("displayTemplate"))
        }
        for ((name, legacy) in channels) {
            val template = "channels.${legacy}Template"
            if (path.startsWith(template)) {
                return error.copy(path = "config.yaml:display.$name.template" + path.removePrefix(template))
            }
            if (path == "channels.$legacy") return error.copy(path = "config.yaml:display.$name.enabled")
        }
        return error.copy(path = "config.yaml:$path")
    }

    private fun readCompanion(file: Path, sources: Map<Path, String>, field: String): JsonObject {
        val name = file.fileName.toString()
        val root = mapping(file, sources.getValue(file))
        requireFields(root, setOf(field), name)
        return root.get(field) as? JsonObject ?: fail("$name:$field", "is required and must be a mapping")
    }

    private fun objectField(value: com.google.gson.JsonElement?, path: String): JsonObject =
        if (value == null) JsonObject() else value as? JsonObject ?: fail(path, "must be a mapping")

    private fun requireFields(value: JsonObject, allowed: Set<String>, path: String) {
        val unknown = value.keySet().firstOrNull { it !in allowed } ?: return
        fail("$path.$unknown", "unknown field")
    }

    private fun fail(path: String, message: String): Nothing =
        throw ConfigParseException(listOf(ConfigError(path, message)))
}
