package dev.fancycrests.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.arguments.StringArgumentType
import dev.fancycrests.api.Permissions
import dev.fancycrests.i18n.Messages
import dev.fancycrests.i18n.messages
import dev.fancycrests.i18n.selectionRejection
import dev.fancycrests.api.TitleId
import dev.fancycrests.api.TitleSlot
import dev.fancycrests.core.CoreServices
import dev.fancycrests.core.InvalidNicknameEntry
import dev.fancycrests.core.config.ConfigLoadResult
import dev.fancycrests.core.selection.Eligibility
import dev.fancycrests.core.selection.SelectionResult
import dev.fancycrests.core.selection.UnequipTarget
import dev.fancycrests.gui.TitleMenuService
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.minecraft.ChatFormatting
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component

/** Shared command tree for /fc and its aliases. */
object FancyCrestsCommands {

    /** Registers the command roots once; call from the mod initializer. */
    fun register(core: CoreServices) {
        CommandRegistrationCallback.EVENT.register { dispatcher: CommandDispatcher<CommandSourceStack>, _, _ ->
            registerCommands(dispatcher, core)
        }
        // Player-side feedback (eligibility loss notices, admin op logging).
        PlayerFeedback.attach(core)
    }

    internal fun registerCommands(dispatcher: CommandDispatcher<CommandSourceStack>, core: CoreServices) {
        val open = Command<CommandSourceStack> { ctx ->
            if (ctx.source.player == null) showHelp(ctx.source, core) else runMenu(ctx, core)
        }
        val root = Commands.literal("fc")
            .executes(open)
            .then(Commands.literal("help").executes { showHelp(it.source, core) })
            .then(Commands.literal("menu").executes { runMenu(it, core) })
            .then(AdminCommands.build(core))
            .then(Commands.literal("nametag")
                .then(Commands.literal("show").executes { runOwnNametag(it, core, true) })
                .then(Commands.literal("hide").executes { runOwnNametag(it, core, false) }))
            .then(Commands.literal("nickname")
                .then(Commands.literal("reset").executes { runNickname(it, core, null) })
                .then(Commands.literal("set")
                    .then(Commands.argument("text", StringArgumentType.greedyString())
                        .executes { runNickname(it, core, StringArgumentType.getString(it, "text")) })))
        for ((name, slot) in listOf("prefix" to TitleSlot.PREFIX, "suffix" to TitleSlot.SUFFIX)) {
            root.then(Commands.literal(name)
                .then(Commands.literal("equip").then(titleArgument(core, slot, equip = true)))
                .then(Commands.literal("unequip").then(titleArgument(core, slot, equip = false)))
                .then(Commands.literal("clear").executes { runUnequip(it, core, slot, UnequipTarget.All) }))
        }
        val canonical = dispatcher.register(root)
        for (alias in listOf("fancycrests", "names", "customnames")) {
            dispatcher.register(Commands.literal(alias).executes(open).redirect(canonical))
        }
    }

    private fun titleArgument(
        core: CoreServices,
        slot: TitleSlot,
        equip: Boolean,
    ): RequiredArgumentBuilder<CommandSourceStack, String> =
        Commands.argument("titleId", StringArgumentType.greedyString())
            .suggests { ctx, builder ->
                val player = ctx.source.player
                if (player != null && core.isStarted && CommandSupport.hasPermission(ctx.source, core, Permissions.EQUIP)) {
                    val uuid = player.gameProfile.id()
                    val state = core.selectionService.stateOf(uuid)
                    val equipped = if (slot == TitleSlot.PREFIX) state.prefixes else state.suffixes
                    val ids = core.catalogService.idsForSlot(slot).filter {
                        if (equip) it !in equipped && core.selectionService.isEligible(uuid, it) != Eligibility.NotEligible
                        else it in equipped
                    }
                    CommandSupport.suggestTitleIds(ids.map { it.value }, builder)
                } else builder.buildFuture()
            }
            .executes { ctx ->
                if (equip) runEquip(ctx, core, slot)
                else runUnequip(ctx, core, slot, UnequipTarget.One(TitleId(StringArgumentType.getString(ctx, "titleId"))))
            }

    private fun showHelp(source: CommandSourceStack, core: CoreServices): Int {
        if (source.player != null && !core.isStarted) return source.fail(source.messages.text("common.starting"))
        source.success(source.messages.text("command.help"))
        fun show(permission: String, example: String) {
            if (CommandSupport.hasPermission(source, core, permission)) source.success("/fc $example")
        }

        if (source.player != null) {
            show(Permissions.MENU, "menu")
            source.success("/fc nametag <show|hide>")
            show(Permissions.EQUIP, "<prefix|suffix> <equip|unequip> <id>")
            show(Permissions.EQUIP, "<prefix|suffix> clear")
            show(Permissions.NICKNAME_SET, "nickname set <text>")
            show(Permissions.NICKNAME_SET, "nickname reset")
            show(Permissions.ADMIN_MENU, "admin menu")
            show(Permissions.ADMIN_MENU, "admin player <player> menu")
        }
        show(Permissions.INSPECT, "admin player <player> inspect")
        show(Permissions.PREVIEW, "admin player <player> preview")
        show(Permissions.GRANT, "admin player <player> grant <id>")
        show(Permissions.REVOKE, "admin player <player> revoke <id>")
        show(CommandSupport.ADMIN_NICKNAME_SET, "admin nickname set <player> <text>")
        show(CommandSupport.ADMIN_NICKNAME_RESET, "admin nickname reset <player>")
        show(CommandSupport.ADMIN_PERMISSIONS, "admin permission <list|allow|deny|clear> <player> [node]")
        show(CommandSupport.ADMIN_CONFIG, "admin config list")
        show(CommandSupport.ADMIN_CONFIG, "admin config set <setting> <value>")
        show(Permissions.VALIDATE, "admin config validate")
        show(Permissions.RELOAD, "admin config reload")
        show(Permissions.DIAGNOSE, "admin diagnose")
        return Command.SINGLE_SUCCESS
    }

    private fun runMenu(ctx: CommandContext<CommandSourceStack>, core: CoreServices): Int {
        val source = ctx.source
        val player = CommandSupport.requirePlayer(source) ?: return 0
        if (!CommandSupport.requirePermission(source, core, Permissions.MENU)) return 0
        return if (TitleMenuService.open(player, core)) Command.SINGLE_SUCCESS else 0
    }

    private fun runOwnNametag(ctx: CommandContext<CommandSourceStack>, core: CoreServices, visible: Boolean): Int {
        val player = CommandSupport.requirePlayer(ctx.source) ?: return 0
        core.setOwnNametagVisible(player.uuid, visible) { error ->
            if (error == null) {
                ctx.source.sendSuccess({ Component.literal(ctx.source.messages.text(if (visible) "command.nametag_on" else "command.nametag_off")) }, false)
            } else {
                ctx.source.sendFailure(Component.literal(ctx.source.messages.text("common.nametag_error", error.message)))
            }
        }
        return Command.SINGLE_SUCCESS
    }

    private fun runEquip(ctx: CommandContext<CommandSourceStack>, core: CoreServices, slot: TitleSlot): Int {
        val source = ctx.source
        val player = CommandSupport.requirePlayer(source) ?: return 0
        if (!CommandSupport.requirePermission(source, core, Permissions.EQUIP)) return 0
        val titleId = TitleId(StringArgumentType.getString(ctx, "titleId"))
        val uuid = player.gameProfile.id()
        // The slot literal the player typed is the expectation: equipping a
        // title into the slot it does not belong to is rejected (SLOT_MISMATCH)
        // instead of silently equipping it into its own slot while reporting
        // the one the player asked for.
        core.selectionService.equip(uuid, titleId, "command", expectedSlot = slot) { result ->
            reportResult(source, result, successText = source.messages.text("command.equipped", titleId.value, source.messages.text(if (slot == TitleSlot.PREFIX) "menu.slot_prefix" else "menu.slot_suffix").lowercase(java.util.Locale.ROOT)))
        }
        return Command.SINGLE_SUCCESS
    }

    private fun runUnequip(ctx: CommandContext<CommandSourceStack>, core: CoreServices, slot: TitleSlot, target: UnequipTarget): Int {
        val source = ctx.source
        val player = CommandSupport.requirePlayer(source) ?: return 0
        if (!CommandSupport.requirePermission(source, core, Permissions.EQUIP)) return 0
        val uuid = player.gameProfile.id()
        core.selectionService.unequip(uuid, slot, target, "command") { result ->
            val success = when (target) {
                is UnequipTarget.All -> source.messages.text("command.cleared", source.messages.text(
                    if (slot == TitleSlot.PREFIX) "menu.prefixes" else "menu.suffixes",
                ).lowercase(java.util.Locale.ROOT))
                is UnequipTarget.One -> source.messages.text("command.unequipped", target.titleId.value)
            }
            reportResult(source, result, successText = success)
        }
        return Command.SINGLE_SUCCESS
    }

    private fun runNickname(ctx: CommandContext<CommandSourceStack>, core: CoreServices, text: String?): Int {
        val source = ctx.source
        val player = CommandSupport.requirePlayer(source) ?: return 0
        if (!CommandSupport.requirePermission(source, core, Permissions.NICKNAME_SET)) return 0
        val uuid = player.gameProfile.id()
        val callback: (SelectionResult) -> Unit = { result ->
            val success = if (text == null) {
                source.messages.text("common.nickname_reset")
            } else {
                source.messages.text("common.nickname_set", text)
            }
            reportResult(source, result, successText = success)
        }
        if (text == null) core.selectionService.setNickname(uuid, null, "command", callback)
        else core.selectionService.setCustomNickname(uuid, text, "command", callback)
        return Command.SINGLE_SUCCESS
    }

    // ----------------------------------------------------------------------
    // Admin commands
    // ----------------------------------------------------------------------

    internal fun changeAdminNickname(
        source: CommandSourceStack,
        core: CoreServices,
        target: TargetResolution.Resolved,
        nickname: String?,
        onComplete: (Boolean) -> Unit = {},
    ): Int {
        val node = if (nickname == null) CommandSupport.ADMIN_NICKNAME_RESET else CommandSupport.ADMIN_NICKNAME_SET
        if (!CommandSupport.requirePermission(source, core, node)) return 0
        val reason = if (nickname == null) "admin-reset" else "admin-set"
        core.selectionService.setNickname(target.uuid, nickname, reason) { result ->
            val message = if (nickname == null) source.messages.text("command.admin_reset", target.displayName)
            else source.messages.text("command.admin_set", target.displayName, nickname)
            reportResult(
                source,
                result,
                successText = message,
            )
            if (result is SelectionResult.Success) {
                // Best effort; a no-op if the target is offline.
                core.serverAdapter.sendLocalizedMessage(target.uuid) { language ->
                    val messages = Messages.forLanguage(language)
                    val text = if (nickname == null) messages.text("notice.nickname_reset")
                    else messages.text("notice.nickname_set", nickname)
                    Component.literal(text).withStyle(ChatFormatting.YELLOW)
                }
            }
            onComplete(result is SelectionResult.Success)
        }
        return Command.SINGLE_SUCCESS
    }

    internal fun changeTitleGrant(
        source: CommandSourceStack,
        core: CoreServices,
        target: TargetResolution.Resolved,
        titleId: TitleId,
        grant: Boolean,
        onComplete: () -> Unit = {},
    ): Int {
        val node = if (grant) Permissions.GRANT else Permissions.REVOKE
        if (!CommandSupport.requirePermission(source, core, node)) return 0
        val callback: (SelectionResult) -> Unit = { result ->
            reportResult(
                source,
                result,
                successText = if (grant) {
                    source.messages.text("command.granted", titleId.value, target.displayName, target.uuid)
                } else {
                    source.messages.text("command.revoked", titleId.value, target.displayName, target.uuid)
                },
            )
            // Player-side notice for the affected player (online only).
            if (result is SelectionResult.Success) {
                core.serverAdapter.sendLocalizedMessage(target.uuid) { language ->
                    val key = if (grant) "notice.granted" else "notice.revoked"
                    Component.literal(Messages.forLanguage(language).text(key, titleId.value))
                }
            }
            onComplete()
        }
        if (grant) {
            core.selectionService.grant(target.uuid, titleId, "local", "command", callback)
        } else {
            core.selectionService.revoke(target.uuid, titleId, "local", "command", callback)
        }
        return Command.SINGLE_SUCCESS
    }

    internal fun runInspect(ctx: CommandContext<CommandSourceStack>, core: CoreServices): Int {
        val source = ctx.source
        if (!CommandSupport.requirePermission(source, core, Permissions.INSPECT)) return 0
        val target = CommandSupport.resolveTargetOrThrow(source, core, StringArgumentType.getString(ctx, "player"))
        val state = core.selectionService.stateOf(target.uuid)
        val ownership = core.selectionService.ownershipOf(target.uuid)
        val knownName = core.serverAdapter.profileName(target.uuid) ?: "unknown (offline)"

        source.success("=== Fancy Crests: ${target.displayName} ===")
        source.success("UUID: ${target.uuid}")
        source.success(source.messages.text("command.profile", knownName))
        source.success(source.messages.text("command.nickname", state.nickname ?: source.messages.text("command.none")))
        source.success(source.messages.text("command.revision", state.revision))
        source.success(
            source.messages.text("command.inspect_prefixes") + (state.prefixes.joinToString(", ") { it.value }.ifEmpty { source.messages.text("command.none") }),
        )
        source.success(
            source.messages.text("command.inspect_suffixes") + (state.suffixes.joinToString(", ") { it.value }.ifEmpty { source.messages.text("command.none") }),
        )
        source.success(
            source.messages.text("command.inspect_ownership") + (
                ownership.joinToString(", ") { "${it.titleId.value} [${it.source}]" }.ifEmpty { source.messages.text("command.none") }
                ),
        )
        return Command.SINGLE_SUCCESS
    }

    internal fun runPreview(ctx: CommandContext<CommandSourceStack>, core: CoreServices): Int {
        val source = ctx.source
        if (!CommandSupport.requirePermission(source, core, Permissions.PREVIEW)) return 0
        val target = CommandSupport.resolveTargetOrThrow(source, core, StringArgumentType.getString(ctx, "player"))
        val state = core.selectionService.stateOf(target.uuid)
        val profileName = core.serverAdapter.profileName(target.uuid) ?: "Unknown"
        source.success(source.messages.text("command.preview", target.displayName, target.uuid))
        val head = core.snapshotResolver.resolveFor(
            core.configService.current.channels.headRenderTemplate, state, profileName, includeHeadLines = true,
        )
        source.success(Component.literal(source.messages.text("command.preview_name")).append(head.displayName.copy()))
        head.headLines.forEachIndexed { index, line ->
            source.success(
                Component.literal(source.messages.text("command.preview_line", index + 1, line.seeThrough, line.selfVisible))
                    .append(line.text.copy()),
            )
        }
        source.success(source.messages.text("command.preview_nickname", state.nickname ?: source.messages.text("menu.profile_name")))
        return Command.SINGLE_SUCCESS
    }

    internal fun reloadConfig(source: CommandSourceStack, core: CoreServices, onComplete: () -> Unit = {}): Int {
        if (!CommandSupport.requirePermission(source, core, Permissions.RELOAD)) return 0
        core.reloadAsync { result ->
            when (result) {
                is ConfigLoadResult.Success ->
                    source.success(
                        source.messages.text("command.reload_ok", core.configService.version, result.config.titles.size),
                    )
                is ConfigLoadResult.Failure ->
                    source.fail(
                        source.messages.text("command.reload_failed", result.errors.joinToString("; ")),
                    )
            }
            onComplete()
        }
        return Command.SINGLE_SUCCESS
    }

    internal fun validateConfig(source: CommandSourceStack, core: CoreServices, onComplete: () -> Unit = {}): Int {
        if (!CommandSupport.requirePermission(source, core, Permissions.VALIDATE)) return 0
        core.configService.validateFileAsync { errors ->
            if (errors.isEmpty()) {
                source.success(source.messages.text("command.valid", core.configService.current.titles.size))
            } else {
                source.fail(source.messages.text("command.invalid", errors.size))
                for (error in errors) {
                    source.fail("  - $error")
                }
            }
            onComplete()
        }
        return Command.SINGLE_SUCCESS
    }

    internal fun runDiagnose(ctx: CommandContext<CommandSourceStack>, core: CoreServices): Int {
        val source = ctx.source
        if (!CommandSupport.requirePermission(source, core, Permissions.DIAGNOSE)) return 0
        val info = core.diagnostics()
        source.success("=== Fancy Crests ${info.modVersion} diagnostics ===")
        source.success(
            "Channels: headRender=${info.channels.headRender}, chat=${info.channels.chat}, " +
                "tabList=${info.channels.tabList}, placeholdersExport=${info.channels.placeholdersExport}",
        )
        source.success("Permission backends (order): ${info.permissionBackends.joinToString(" -> ")}")
        source.success(
            "Catalog: version=${info.catalogVersion}, titles=${info.catalogSize}",
        )
        source.success(
            "State: trackedPlayers=${info.trackedPlayers}, ownershipRecords=${info.ownershipRecords}, " +
                "snapshotTargets=${info.publishedSnapshotTargets}",
        )
        source.success(
            if (info.storageAvailable) {
                "Storage: ok (SQLite, schema ${dev.fancycrests.core.storage.SqliteStorage.SCHEMA_VERSION})"
            } else {
                "Storage: DISABLED — ${info.storageError ?: "unknown error"}"
            },
        )
        for (line in nicknameViolationLines(info.invalidNicknames)) {
            source.success(line)
        }
        source.success(renderDiagnosticsLine(info.renderDiagnostics))
        return Command.SINGLE_SUCCESS
    }

    // ----------------------------------------------------------------------
    // Diagnose formatting (pure, unit-tested)
    // ----------------------------------------------------------------------

    /**
     * Lines for the nickname-policy section of /diagnose. Design decision:
     * invalid stored nicknames are KEPT on display and only listed here and
     * in the admin log — the copy must never claim they were reset.
     * Internal for tests.
     */
    internal fun nicknameViolationLines(entries: List<InvalidNicknameEntry>): List<String> =
        if (entries.isEmpty()) {
            listOf("Invalid nicknames (kept, admin action required): none")
        } else {
            listOf("Invalid nicknames (kept, admin action required): ${entries.size}") +
                entries.map { entry ->
                    "  - ${entry.profileName ?: entry.uuid}: nickname='${entry.nickname}' (${entry.reason})"
                }
        }

    /**
     * One line summarizing the render-module counters. An empty map means
     * the render module reported nothing (idle or absent) and replaces the
     * former placeholder text. Internal for tests.
     */
    internal fun renderDiagnosticsLine(render: Map<String, String>): String =
        if (render.isEmpty()) {
            "Renderer internals: render module idle or absent"
        } else {
            "Renderer internals: " + render.entries.joinToString(", ") { "${it.key}=${it.value}" }
        }

    // ----------------------------------------------------------------------
    // Shared result reporting
    // ----------------------------------------------------------------------

    /** Translates a domain [SelectionResult] into command feedback. */
    private fun reportResult(source: CommandSourceStack, result: SelectionResult, successText: String) {
        when (result) {
            is SelectionResult.Success -> source.success(successText)
            is SelectionResult.Rejected -> source.fail(source.messages.selectionRejection(result))
            SelectionResult.Conflict ->
                source.fail(source.messages.text("common.conflict"))
            is SelectionResult.StorageFailure ->
                source.fail(source.messages.text("common.storage", result.message))
            SelectionResult.Cancelled ->
                source.fail(source.messages.text("common.cancelled"))
        }
    }


}
