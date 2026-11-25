package dev.fancycrests.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.fancycrests.api.Permissions
import dev.fancycrests.core.CoreServices
import dev.fancycrests.gui.AdminMenu
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands

internal object AdminCommands {
    fun build(core: CoreServices): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("admin")
            .then(Commands.literal("menu")
                .executes { open(it, core, null) }
                .then(playerArgument().executes { open(it, core, StringArgumentType.getString(it, "player")) }))
            .then(Commands.literal("nickname")
                .then(Commands.literal("set").then(playerArgument()
                    .then(Commands.argument("nickname", StringArgumentType.greedyString()).executes { ctx ->
                        if (!CommandSupport.requirePermission(ctx.source, core, CommandSupport.ADMIN_NICKNAME_SET)) 0
                        else FancyCrestsCommands.changeAdminNickname(
                            ctx.source, core, resolve(ctx, core), StringArgumentType.getString(ctx, "nickname"),
                        )
                    })))
                .then(Commands.literal("reset").then(playerArgument().executes { ctx ->
                    if (!CommandSupport.requirePermission(ctx.source, core, CommandSupport.ADMIN_NICKNAME_RESET)) 0
                    else FancyCrestsCommands.changeAdminNickname(ctx.source, core, resolve(ctx, core), null)
                })))

    private fun playerArgument(): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("player", StringArgumentType.word())
            .suggests { ctx, builder ->
                CommandSupport.suggestValues(ctx.source.onlinePlayerNames, builder)
                builder.buildFuture()
            }

    private fun resolve(ctx: CommandContext<CommandSourceStack>, core: CoreServices): TargetResolution.Resolved =
        CommandSupport.resolveTargetOrThrow(core, StringArgumentType.getString(ctx, "player"))

    private fun open(ctx: CommandContext<CommandSourceStack>, core: CoreServices, player: String?): Int {
        val viewer = CommandSupport.requirePlayer(ctx.source) ?: return 0
        if (!core.isStarted) return ctx.source.fail("Fancy Crests is still starting.")
        if (!CommandSupport.requirePermission(ctx.source, core, Permissions.ADMIN_MENU)) return 0
        val target = player?.let { CommandSupport.resolveTargetOrThrow(core, it) }
        return if (AdminMenu(viewer, core).open(target)) Command.SINGLE_SUCCESS else 0
    }
}
