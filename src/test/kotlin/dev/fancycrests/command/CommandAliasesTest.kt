package dev.fancycrests.command

import com.mojang.brigadier.CommandDispatcher
import dev.fancycrests.core.CoreServices
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import net.minecraft.SharedConstants
import net.minecraft.commands.CommandSourceStack
import net.minecraft.server.Bootstrap

class CommandAliasesTest {
    @Test
    fun `all roots accept the same commands and reject old syntax`() {
        SharedConstants.tryDetectVersion()
        Bootstrap.bootStrap()
        val dispatcher = CommandDispatcher<CommandSourceStack>()
        FancyCrestsCommands.registerCommands(dispatcher, CoreServices(Path.of("."), "test"))
        val current = listOf(
            "", "help", "menu", "prefix equip vip", "suffix unequip all", "prefix clear",
            "nickname set New Name", "nickname reset", "nametag show", "admin menu",
            "admin player Example grant vip", "admin config reload",
        )
        val removed = listOf(
            "equip prefix vip", "unequip prefix all", "nickname Example", "nickname reset Example",
            "nametag on", "nametag off", "menu Example", "admin menu Example",
            "grant Example vip", "admin grant Example vip", "revoke Example vip", "admin revoke Example vip",
            "inspect Example", "preview Example", "reload", "validate", "diagnose",
        )
        for (root in listOf("fc", "fancycrests", "names", "customnames")) {
            for (syntax in current) {
                val input = "$root $syntax".trimEnd()
                assertTrue(isExecutable(dispatcher, input), input)
            }
            for (syntax in removed) {
                val input = "$root $syntax"
                assertFalse(isExecutable(dispatcher, input), input)
            }
        }
    }

    private fun isExecutable(dispatcher: CommandDispatcher<CommandSourceStack>, input: String): Boolean {
        val parsed = dispatcher.parse(input, null)
        return !parsed.reader.canRead() && parsed.context.lastChild.command != null
    }
}
