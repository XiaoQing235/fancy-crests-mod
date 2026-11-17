package dev.fancycrests.render

import dev.fancycrests.api.HeadLine
import dev.fancycrests.api.RenderOffset
import dev.fancycrests.api.RenderSettings

/** Pure selection and positioning shared by the per-observer render path. */
internal object NametagLineLayout {
    fun visibleIndices(lines: List<HeadLine>, isSelf: Boolean, showOwnNametag: Boolean): Set<Int> =
        lines.indices.filter { index ->
            val line = lines[index]
            line.text.string.isNotEmpty() && (!isSelf || showOwnNametag && line.selfVisible)
        }.toSet()

    fun offset(index: Int, size: Int, settings: RenderSettings): RenderOffset {
        val base = settings.offset
        val y = base.y + (size - 1 - index) * settings.lineSpacing
        return RenderOffset(base.x, y, base.z)
    }
}
