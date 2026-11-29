package dev.fancycrests.i18n

import com.google.gson.Gson
import com.google.gson.JsonObject
import dev.fancycrests.core.selection.SelectionResult
import java.util.Locale
import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.level.ServerPlayer

/** Renders mod text on the server for vanilla clients. */
internal class Messages private constructor(private val translations: Map<String, String>) {
    fun text(key: String, vararg arguments: Any?): String {
        val pattern = translations[key] ?: ENGLISH.translations.getValue(key)
        return if (arguments.isEmpty()) pattern else String.format(Locale.ROOT, pattern, *arguments)
    }

    companion object {
        val ENGLISH = load("en_us")
        private val chinese by lazy { load("zh_cn") }

        fun forLanguage(language: String?): Messages =
            if (language?.replace('-', '_')?.lowercase(Locale.ROOT) == "zh_cn") chinese else ENGLISH

        private fun load(language: String): Messages {
            val resource = "/fancycrests/lang/$language.json"
            val input = checkNotNull(Messages::class.java.getResourceAsStream(resource)) { "Missing $resource" }
            val values = input.bufferedReader(Charsets.UTF_8).use { Gson().fromJson(it, JsonObject::class.java) }
            return Messages(values.entrySet().associate { it.key to it.value.asString })
        }
    }
}

internal fun Messages.selectionRejection(rejection: SelectionResult.Rejected): String {
    val summary = text("rejection.${rejection.reason.name.lowercase(Locale.ROOT)}")
    return rejection.detail?.let { "$summary ($it)" } ?: summary
}

internal val ServerPlayer.messages: Messages get() = Messages.forLanguage(clientInformation().language())
internal val CommandSourceStack.messages: Messages get() = player?.messages ?: Messages.ENGLISH
