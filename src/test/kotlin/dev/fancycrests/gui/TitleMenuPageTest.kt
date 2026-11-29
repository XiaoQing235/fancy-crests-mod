package dev.fancycrests.gui

import dev.fancycrests.api.TitleDefinition
import dev.fancycrests.api.TitleId
import dev.fancycrests.api.TitleSlot
import kotlin.test.Test
import kotlin.test.assertEquals
import net.minecraft.network.chat.Component

class TitleMenuPageTest {
    private fun title(id: String, slot: TitleSlot, category: String) = TitleDefinition(
        id = TitleId(id), slot = slot, displayName = Component.literal(id), text = Component.literal(id),
        permission = null, category = category, iconItem = null,
    )

    @Test
    fun `prefix and suffix pages show only their own titles in catalog order`() {
        val titles = listOf(
            title("suffix", TitleSlot.SUFFIX, "A"),
            title("later", TitleSlot.PREFIX, "B"),
            title("second", TitleSlot.PREFIX, "A"),
            title("first", TitleSlot.PREFIX, "A"),
        )
        assertEquals(listOf("later", "second", "first"), titlesForPage(titles, TitleMenuPage.PREFIX).map { it.id.value })
        assertEquals(listOf("suffix"), titlesForPage(titles, TitleMenuPage.SUFFIX).map { it.id.value })
        assertEquals(emptyList(), titlesForPage(titles, TitleMenuPage.NICKNAME))
    }

    @Test
    fun `two and a half pages use four rows without losing or repeating titles`() {
        val titles = (1..90).map { title("title_$it", TitleSlot.PREFIX, "Test") }
        val pages = (0..2).map { entriesOnPage(titles, it) }

        assertEquals(listOf(36, 36, 18), pages.map { it.size })
        assertEquals(titles, pages.flatten())
        assertEquals(emptyList(), entriesOnPage(titles, 3))
    }

    @Test
    fun `nickname presets use the same ordered pagination`() {
        val presets = (1..40).map { "Nickname$it" }
        assertEquals(presets.take(36), entriesOnPage(presets, 0))
        assertEquals(presets.drop(36), entriesOnPage(presets, 1))
    }
}
