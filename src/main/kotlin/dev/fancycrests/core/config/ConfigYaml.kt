package dev.fancycrests.core.config

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import java.io.StringReader
import java.io.StringWriter
import java.math.BigDecimal
import java.math.BigInteger
import java.util.Collections
import java.util.IdentityHashMap
import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.NodeTuple
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.yaml.snakeyaml.nodes.Tag
import org.yaml.snakeyaml.representer.Representer

/** YAML input mapped to the existing strict, path-aware configuration validator. */
internal object ConfigYaml {
    fun parse(input: String): JsonElement {
        val root = Yaml(loaderOptions()).compose(StringReader(input)) ?: return JsonNull.INSTANCE
        val ancestors = Collections.newSetFromMap(IdentityHashMap<Node, Boolean>())
        return toJson(root, ancestors, 0)
    }

    private fun loaderOptions() = LoaderOptions().apply {
        maxAliasesForCollections = 50
        codePointLimit = Int.MAX_VALUE
        nestingDepthLimit = 100
    }

    /** Replace a mapping entry while retaining the rest of the YAML node tree and its comments. */
    fun replace(input: String, path: List<String>, value: JsonElement?): String {
        val loader = loaderOptions().apply { isProcessComments = true }
        val dumper = DumperOptions().apply {
            isProcessComments = true
            defaultFlowStyle = DumperOptions.FlowStyle.BLOCK
        }
        val yaml = Yaml(SafeConstructor(loader), Representer(dumper), dumper, loader)
        val root = yaml.compose(StringReader(input)) as MappingNode

        // Copy ancestors so an alias to an edited mapping retains its original value.
        fun replaceAt(node: MappingNode, depth: Int): MappingNode {
            val key = path[depth]
            val entries = node.value.toMutableList()
            val index = entries.indexOfFirst { (it.keyNode as? ScalarNode)?.value == key }
            val existing = entries.getOrNull(index)
            val replacement = if (depth < path.lastIndex) {
                val parent = existing?.valueNode as? MappingNode
                    ?: MappingNode(Tag.MAP, emptyList(), DumperOptions.FlowStyle.BLOCK)
                replaceAt(parent, depth + 1)
            } else value?.let { yaml.represent(toValues(it)) }

            if (replacement != null) {
                if (depth == path.lastIndex) existing?.valueNode?.let { copyComments(it, replacement) }
                val entry = NodeTuple(existing?.keyNode ?: yaml.represent(key), replacement)
                if (index >= 0) entries[index] = entry else entries.add(entry)
            } else if (index >= 0) {
                entries.removeAt(index)
            }
            return MappingNode(node.tag, entries, node.flowStyle).also { copyComments(node, it) }
        }

        return StringWriter().also { yaml.serialize(replaceAt(root, 0), it) }.toString()
    }

    private fun copyComments(from: Node, to: Node) {
        to.blockComments = from.blockComments
        to.inLineComments = from.inLineComments
        to.endComments = from.endComments
    }

    private fun toJson(node: Node, ancestors: MutableSet<Node>, depth: Int): JsonElement {
        require(depth <= 100 && ancestors.add(node)) { "recursive or excessively nested YAML" }
        try {
            return when (node) {
                is MappingNode -> JsonObject().apply {
                    for (entry in node.value) {
                        val key = (entry.keyNode as? ScalarNode)?.value
                            ?: throw IllegalArgumentException("mapping keys must be strings")
                        require(!has(key)) { "duplicate mapping key '$key'" }
                        add(key, toJson(entry.valueNode, ancestors, depth + 1))
                    }
                }
                is SequenceNode -> JsonArray().apply {
                    node.value.forEach { add(toJson(it, ancestors, depth + 1)) }
                }
                is ScalarNode -> when (node.tag) {
                    Tag.NULL -> JsonNull.INSTANCE
                    Tag.STR -> JsonPrimitive(node.value)
                    Tag.BOOL -> JsonPrimitive(node.value.equals("true", ignoreCase = true) ||
                        node.value.equals("yes", ignoreCase = true) || node.value.equals("on", ignoreCase = true))
                    Tag.INT, Tag.FLOAT -> {
                        require(NUMBER.matches(node.value)) { "unsupported number '${node.value}'" }
                        JsonParser.parseString(node.value)
                    }
                    else -> throw IllegalArgumentException("unsupported YAML tag ${node.tag}")
                }
                else -> throw IllegalArgumentException("unsupported YAML node")
            }
        } finally {
            ancestors.remove(node)
        }
    }

    fun dump(root: JsonElement): String {
        val options = DumperOptions().apply {
            defaultFlowStyle = DumperOptions.FlowStyle.BLOCK
            indent = 2
            isPrettyFlow = true
            width = 120
        }
        return Yaml(options).dump(toValues(root))
    }

    private fun toValues(element: JsonElement): Any? = when {
        element.isJsonNull -> null
        element.isJsonObject -> LinkedHashMap<String, Any?>().apply {
            element.asJsonObject.entrySet().forEach { (key, value) -> put(key, toValues(value)) }
        }
        element.isJsonArray -> element.asJsonArray.map { toValues(it) }
        element.asJsonPrimitive.isBoolean -> element.asBoolean
        element.asJsonPrimitive.isString -> element.asString
        INTEGER.matches(element.asString) -> BigInteger(element.asString)
        else -> BigDecimal(element.asString)
    }

    private val INTEGER = Regex("-?(?:0|[1-9][0-9]*)")
    private val NUMBER = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")
}
