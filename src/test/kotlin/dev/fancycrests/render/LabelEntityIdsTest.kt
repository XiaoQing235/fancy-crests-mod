package dev.fancycrests.render

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import dev.fancycrests.api.HeadLine
import dev.fancycrests.api.RenderOffset
import java.util.UUID
import net.minecraft.network.chat.Component

class LabelEntityIdsTest {
    @Test
    fun `observer state contains only actual configured line entities`() {
        val observer = ObserverTargetState(UUID.randomUUID(), 10, 0)
        assertTrue(observer.liveLabelIds().isEmpty())
        observer.lines[4] = LineState(
            123, HeadLine(Component.literal("line"), false, false), RenderOffset.ZERO, false, 48.0,
        )
        assertEquals(listOf(123), observer.liveLabelIds())
        observer.lines.clear()
        assertTrue(observer.liveLabelIds().isEmpty())
    }

    @Test
    fun `line ids are shared between observers and renewed after invalidation`() {
        val ids = LabelEntityIds()
        var next = 100
        val allocate = { next++ }
        try {
            assertTrue(ids.lines.isEmpty())
            val line = ids.line(0, allocate)
            assertEquals(line, ids.line(0, allocate))
            val another = ids.line(2, allocate)
            assertEquals(3, ids.lines.size)
            assertNotEquals(line.id, another.id)
            assertNotEquals(line.uuid, another.uuid)

            RenderDiagnostics.virtualEntities.addAndGet(-ids.lines.size)
            ids.invalidate()
            assertTrue(ids.lines.isEmpty())
            val refreshed = ids.line(0, allocate)
            assertNotEquals(line.id, refreshed.id)
            assertNotEquals(line.uuid, refreshed.uuid)
        } finally {
            RenderDiagnostics.virtualEntities.addAndGet(-ids.lines.size)
        }
    }
}
