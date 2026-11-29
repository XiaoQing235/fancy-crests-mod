package dev.fancycrests.command

import dev.fancycrests.core.selection.RejectionReason
import dev.fancycrests.core.selection.SelectionResult
import dev.fancycrests.i18n.Messages
import dev.fancycrests.i18n.selectionRejection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MessagesTest {
    @Test
    fun `client language selects translations and unknown languages use English`() {
        val chinese = Messages.forLanguage("zh-CN")
        assertEquals("前缀", chinese.text("menu.prefixes"))
        assertEquals("第 1/3 页", chinese.text("menu.page", 1, 3))
        assertEquals("已向 Alice（id）发放称号「VIP」。", chinese.text("command.granted", "VIP", "Alice", "id"))
        assertEquals("Prefixes", Messages.forLanguage("en_us").text("menu.prefixes"))
        assertEquals("Prefixes", Messages.forLanguage("de_de").text("menu.prefixes"))
        assertEquals("Prefixes", Messages.forLanguage(null).text("menu.prefixes"))
    }

    @Test
    fun `all selection failures have a translation in both languages`() {
        for (language in listOf("en_us", "zh_cn")) {
            val messages = Messages.forLanguage(language)
            for (reason in RejectionReason.entries) {
                val text = messages.selectionRejection(SelectionResult.Rejected(reason, "detail"))
                assertTrue(text.endsWith("(detail)"), "$language: $reason")
            }
        }
    }
}
