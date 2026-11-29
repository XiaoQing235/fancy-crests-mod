package dev.fancycrests.core.config

import dev.fancycrests.api.TitleSlot
import dev.fancycrests.core.TestFixtures
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class ReservedTitleIdTest {

    private val configFile = Files.createTempFile("fancycrests-config-", ".json")
    private val service = ConfigService(configFile, TestFixtures.directExecutor)

    @AfterTest
    fun tearDown() {
        service.stop()
        Files.deleteIfExists(configFile)
    }

    @Test
    fun `all is a usable title ID with the clear subcommand`() {
        val config = TestFixtures.config(
            titles = listOf(
                TestFixtures.title("vip", TitleSlot.PREFIX),
                TestFixtures.title("all", TitleSlot.SUFFIX),
            ),
        )
        assertEquals(emptyList(), service.validate(config))
    }

    @Test
    fun `ordinary ids still validate cleanly`() {
        assertEquals(emptyList(), service.validate(TestFixtures.config()))
    }
}
