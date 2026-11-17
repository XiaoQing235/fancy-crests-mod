package dev.fancycrests.render

import kotlin.test.Test
import kotlin.test.assertEquals
import net.minecraft.util.Brightness

class LabelStylesTest {
    @Test
    fun `head text uses full sky and block brightness`() {
        val brightness = Brightness.unpack(LabelStyles.FULL_BRIGHTNESS)
        assertEquals(15, brightness.sky())
        assertEquals(15, brightness.block())
    }
}
