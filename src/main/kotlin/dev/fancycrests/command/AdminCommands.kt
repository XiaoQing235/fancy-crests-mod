package dev.fancycrests.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.arguments.StringArgumentType
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import dev.fancycrests.api.Permissions
import dev.fancycrests.api.PermissionVerdict
import dev.fancycrests.api.TitleId
import dev.fancycrests.core.CoreServices
import dev.fancycrests.core.config.AdminSetting
import dev.fancycrests.core.config.ConfigLoadResult
import dev.fancycrests.core.config.adminPermissionPattern
import dev.fancycrests.core.config.setAdminPermission
import dev.fancycrests.core.config.setAdminSetting
import dev.fancycrests.gui.AdminMenu
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands

internal object AdminCommands {
    fun build(core: CoreServices): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("admin")
            .then(playerCommands(core))
            .then(Commands.literal("diagnose").executes { FancyCrestsCommands.runDiagnose(it, core) })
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
            .then(permissions(core))
            .then(config(core))
            .then(titleGrant(core, grant = true))
            .then(titleGrant(core, grant = false))

    private fun playerCommands(core: CoreServices): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("player").then(playerArgument()
            .then(Commands.literal("menu").executes { open(it, core, StringArgumentType.getString(it, "player")) })
            .then(Commands.literal("inspect").executes { FancyCrestsCommands.runInspect(it, core) })
            .then(Commands.literal("preview").executes { FancyCrestsCommands.runPreview(it, core) })
            .then(Commands.literal("grant").then(grantArgument(core, grant = true)))
            .then(Commands.literal("revoke").then(grantArgument(core, grant = false))))

    fun titleGrant(core: CoreServices, grant: Boolean): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal(if (grant) "grant" else "revoke")
            .then(playerArgument().then(grantArgument(core, grant)))

    private fun grantArgument(
        core: CoreServices,
        grant: Boolean,
    ): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("titleId", StringArgumentType.greedyString())
                .suggests { _, builder ->
                    CommandSupport.suggestValues(core.catalogService.all().map { it.id.value }, builder)
                    builder.buildFuture()
                }
                .executes { ctx ->
                    val node = if (grant) Permissions.GRANT else Permissions.REVOKE
                    if (!CommandSupport.requirePermission(ctx.source, core, node)) 0
                    else FancyCrestsCommands.changeTitleGrant(
                        ctx.source, core, resolve(ctx, core), TitleId(StringArgumentType.getString(ctx, "titleId")), grant,
                    )
                }

    private fun permissions(core: CoreServices): LiteralArgumentBuilder<CommandSourceStack> {
        val permissions = Commands.literal("permission")
            .then(Commands.literal("list").then(playerArgument().executes { ctx ->
                if (!CommandSupport.requirePermission(ctx.source, core, CommandSupport.ADMIN_PERMISSIONS)) {
                    0
                } else {
                    val target = resolve(ctx, core)
                    val grants = core.configService.current.permissions.nodes[target.uuid]
                    ctx.source.success("${target.displayName}: allow ${grants?.allow.orEmpty()}, deny ${grants?.deny.orEmpty()}")
                }
            }))
        for (verdict in PermissionVerdict.entries) {
            val action = when (verdict) {
                PermissionVerdict.ALLOW -> "allow"
                PermissionVerdict.DENY -> "deny"
                PermissionVerdict.UNDEFINED -> "clear"
            }
            permissions.then(Commands.literal(action).then(playerArgument()
                .then(Commands.argument("node", StringArgumentType.greedyString()).executes { ctx ->
                    if (!CommandSupport.requirePermission(ctx.source, core, CommandSupport.ADMIN_PERMISSIONS)) 0
                    else changePermission(ctx.source, core, resolve(ctx, core), StringArgumentType.getString(ctx, "node"), verdict)
                })))
        }
        return permissions
    }

    private fun config(core: CoreServices): LiteralArgumentBuilder<CommandSourceStack> =
        Commands.literal("config")
            .then(Commands.literal("list").executes { ctx ->
                if (!CommandSupport.requirePermission(ctx.source, core, CommandSupport.ADMIN_CONFIG)) {
                    0
                } else {
                    for (setting in AdminSetting.entries) {
                        ctx.source.success("${setting.path} = ${setting.value(core.configService.current)}")
                    }
                    Command.SINGLE_SUCCESS
                }
            })
            .then(Commands.literal("set").then(Commands.argument("setting", StringArgumentType.word())
                .suggests { _, builder ->
                    CommandSupport.suggestValues(AdminSetting.entries.map { it.path }, builder)
                    builder.buildFuture()
                }
                .then(Commands.argument("value", StringArgumentType.word()).executes { ctx ->
                    val path = StringArgumentType.getString(ctx, "setting")
                    val setting = AdminSetting.entries.find { it.path == path }
                    if (setting == null) ctx.source.fail("Unknown editable setting '$path'.")
                    else changeSetting(ctx.source, core, setting, StringArgumentType.getString(ctx, "value"))
                })))
            .then(Commands.literal("validate").executes { FancyCrestsCommands.validateConfig(it.source, core) })
            .then(Commands.literal("reload").executes { FancyCrestsCommands.reloadConfig(it.source, core) })

    fun changePermission(
        source: CommandSourceStack,
        core: CoreServices,
        target: TargetResolution.Resolved,
        node: String,
        verdict: PermissionVerdict,
        onComplete: (Boolean) -> Unit = {},
    ): Int {
        if (!CommandSupport.requirePermission(source, core, CommandSupport.ADMIN_PERMISSIONS)) return 0
        if (!adminPermissionPattern.matches(node)) return source.fail("Enter a permission node or trailing .* rule.")
        core.configService.setAdminPermission(target.uuid, node, verdict) { result ->
            val message = if (verdict == PermissionVerdict.UNDEFINED) "Cleared local rule '$node' for ${target.displayName}."
            else "Saved ${verdict.name.lowercase()} rule '$node' for ${target.displayName}."
            onComplete(reportEdit(source, result, message))
        }
        return Command.SINGLE_SUCCESS
    }

    fun changeSetting(
        source: CommandSourceStack,
        core: CoreServices,
        setting: AdminSetting,
        input: String,
        onComplete: (Boolean) -> Unit = {},
    ): Int {
        if (!CommandSupport.requirePermission(source, core, CommandSupport.ADMIN_CONFIG)) return 0
        val value = setting.parse(input) ?: return source.fail("Invalid value '$input' for ${setting.path}.")
        core.configService.setAdminSetting(setting, value) { result ->
            onComplete(reportEdit(source, result, "Saved ${setting.path} = ${value.asString}."))
        }
        return Command.SINGLE_SUCCESS
    }

    private fun reportEdit(source: CommandSourceStack, result: ConfigLoadResult, message: String): Boolean =
        when (result) {
            is ConfigLoadResult.Success -> {
                source.success(message)
                true
            }
            is ConfigLoadResult.Failure -> {
                result.errors.forEach { source.fail(it.toString()) }
                false
            }
        }

    private fun playerArgument(): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("player", StringArgumentType.word())
            .suggests { ctx, builder ->
                CommandSupport.suggestValues(ctx.source.onlinePlayerNames, builder)
                builder.buildFuture()
            }

    private fun resolve(ctx: CommandContext<CommandSourceStack>, core: CoreServices): TargetResolution.Resolved =
        resolvePlayer(ctx.source, core, StringArgumentType.getString(ctx, "player"))

    fun resolvePlayer(source: CommandSourceStack, core: CoreServices, input: String): TargetResolution.Resolved {
        val target = CommandSupport.resolveTargetOrThrow(core, input)
        val name = core.serverAdapter.profileName(target.uuid)
            ?: source.server.services().nameToIdCache().get(target.uuid).orElse(null)?.name()
            ?: target.uuid.toString()
        return target.copy(displayName = name)
    }

    private fun open(ctx: CommandContext<CommandSourceStack>, core: CoreServices, player: String?): Int {
        val viewer = CommandSupport.requirePlayer(ctx.source) ?: return 0
        if (!core.isStarted) return ctx.source.fail("Fancy Crests is still starting.")
        if (!CommandSupport.requirePermission(ctx.source, core, Permissions.ADMIN_MENU)) return 0
        val target = player?.let { resolvePlayer(ctx.source, core, it) }
        return if (AdminMenu(viewer, core).open(target)) Command.SINGLE_SUCCESS else 0
    }
}
