package dev.fancycrests.command

import com.mojang.brigadier.Command
import com.mojang.brigadier.CommandDispatcher
import com.mojang.brigadier.builder.LiteralArgumentBuilder
import com.mojang.brigadier.builder.RequiredArgumentBuilder
import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.arguments.StringArgumentType
import dev.fancycrests.api.Permissions
import dev.fancycrests.api.TitleId
import dev.fancycrests.api.TitleSlot
import dev.fancycrests.core.CoreServices
import dev.fancycrests.core.InvalidNicknameEntry
import dev.fancycrests.core.config.ConfigLoadResult
import dev.fancycrests.core.selection.Eligibility
import dev.fancycrests.core.selection.RejectionReason
import dev.fancycrests.core.selection.SelectionResult
import dev.fancycrests.core.selection.UnequipTarget
import dev.fancycrests.gui.TitleMenuService
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback
import net.minecraft.ChatFormatting
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.Commands
import net.minecraft.network.chat.Component

/**
 * Command tree shared by /fancycrests, /names, /customnames and /fc.
 *
 * Player commands: menu, equip <prefix|suffix> <id>,
 * unequip <prefix|suffix> <id|all>, nickname <text>, nickname reset.
 * Admin commands (operators by default):
 * nickname reset <player>, grant/revoke <player> <id>,
 * inspect <player>, preview <player>, reload, validate, diagnose.
 * The admin menu command, menu <player>, needs an in-game viewer.
 *
 * Targets are UUIDs or exact online player names; nicknames are never
 * accepted. Permission checks run through the core permission service so
 * explicit denies cannot be bypassed by operator status.
 */
object FancyCrestsCommands {

    /** Registers the command roots once; call from the mod initializer. */
    fun register(core: CoreServices) {
        CommandRegistrationCallback.EVENT.register { dispatcher: CommandDispatcher<CommandSourceStack>, _, _ ->
            dispatcher.register(build(core, "fancycrests"))
            dispatcher.register(build(core, "names"))
            dispatcher.register(build(core, "customnames"))
            dispatcher.register(build(core, "fc"))
        }
        // Player-side feedback (eligibility loss notices, admin op logging).
        PlayerFeedback.attach(core)
    }

    /** Builds one root literal with the full subtree. */
    fun build(core: CoreServices, rootName: String): LiteralArgumentBuilder<CommandSourceStack> {
        val root = Commands.literal(rootName)
            .executes { ctx -> if (ctx.source.player == null) showHelp(ctx.source, core, rootName) else runMenu(ctx, core) }
            .then(Commands.literal("help").executes { showHelp(it.source, core, rootName) })
        root.then(AdminCommands.build(core))

        root.then(
            Commands.literal("menu")
                .executes { ctx -> runMenu(ctx, core) }
                .then(
                    Commands.argument("player", StringArgumentType.word())
                        .suggests { ctx, builder ->
                            if (ctx.source.player != null && core.isStarted &&
                                CommandSupport.hasPermission(ctx.source, core, Permissions.ADMIN_MENU)
                            ) {
                                CommandSupport.suggestValues(ctx.source.onlinePlayerNames, builder)
                            }
                            builder.buildFuture()
                        }
                        .executes { ctx -> runInspectMenu(ctx, core) },
                ),
        )
        root.then(Commands.literal("nametag")
            .then(Commands.literal("on").executes { ctx -> runOwnNametag(ctx, core, true) })
            .then(Commands.literal("off").executes { ctx -> runOwnNametag(ctx, core, false) })
            .then(Commands.literal("show").executes { ctx -> runOwnNametag(ctx, core, true) })
            .then(Commands.literal("hide").executes { ctx -> runOwnNametag(ctx, core, false) }))

        for ((literal, slot) in listOf("prefix" to TitleSlot.PREFIX, "suffix" to TitleSlot.SUFFIX)) {
            root.then(
                Commands.literal(literal)
                    .then(Commands.literal("equip").then(titleArgument(core, slot, equip = true)))
                    .then(Commands.literal("unequip").then(titleArgument(core, slot, equip = false)))
                    .then(Commands.literal("clear").executes { runUnequip(it, core, slot, UnequipTarget.All) }),
            )
            root.then(
                Commands.literal("equip")
                    .then(
                        Commands.literal(literal)
                            .then(
                                titleArgument(core, slot, equip = true),
                            ),
                    ),
            )
            root.then(
                Commands.literal("unequip")
                    .then(
                        Commands.literal(literal)
                            .then(
                                Commands.literal("all").executes { ctx ->
                                    runUnequip(ctx, core, slot, UnequipTarget.All)
                                },
                            )
                            .then(
                                titleArgument(core, slot, equip = false),
                            ),
                    ),
            )
        }

        val nickname = Commands.literal("nickname")
                .then(
                    // Self-service reset (no argument) vs the admin form
                    // (audit II-4): /nickname reset <player> clears another
                    // player's nickname under fancycrests.admin.nickname_reset.
                    Commands.literal("reset")
                        .executes { ctx -> runNickname(ctx, core, null) }
                        .then(
                            Commands.argument("player", StringArgumentType.word())
                                .suggests { ctx, builder ->
                                    CommandSupport.suggestValues(ctx.source.onlinePlayerNames, builder)
                                    builder.buildFuture()
                                }
                                .executes { ctx -> runAdminNicknameReset(ctx, core) },
                        ),
                )
                .then(
                    Commands.argument("text", StringArgumentType.greedyString())
                        .executes { ctx -> runNickname(ctx, core, StringArgumentType.getString(ctx, "text")) },
                )
        if (rootName == "fc") {
            nickname.then(Commands.literal("set")
                .then(Commands.argument("text", StringArgumentType.greedyString())
                    .executes { runNickname(it, core, StringArgumentType.getString(it, "text")) }))
        }
        root.then(nickname)

        root.then(AdminCommands.titleGrant(core, grant = true))
        root.then(AdminCommands.titleGrant(core, grant = false))

        root.then(
            Commands.literal("inspect")
                .then(
                    Commands.argument("player", StringArgumentType.word())
                        .suggests { ctx, builder ->
                            CommandSupport.suggestValues(ctx.source.onlinePlayerNames, builder)
                            builder.buildFuture()
                        }
                        .executes { ctx -> runInspect(ctx, core) },
                ),
        )

        root.then(
            Commands.literal("preview")
                .then(
                    Commands.argument("player", StringArgumentType.word())
                        .suggests { ctx, builder ->
                            CommandSupport.suggestValues(ctx.source.onlinePlayerNames, builder)
                            builder.buildFuture()
                        }
                        .executes { ctx -> runPreview(ctx, core) },
                ),
        )

        root.then(Commands.literal("reload").executes { ctx -> reloadConfig(ctx.source, core) })
        root.then(Commands.literal("validate").executes { ctx -> validateConfig(ctx.source, core) })
        root.then(Commands.literal("diagnose").executes { ctx -> runDiagnose(ctx, core) })

        return root
    }

    // ----------------------------------------------------------------------
    // Player commands
    // ----------------------------------------------------------------------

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
                    val ids = if (equip) {
                        core.catalogService.idsForSlot(slot).filter {
                            it !in equipped && core.selectionService.isEligible(uuid, it) != Eligibility.NotEligible
                        }
                    } else equipped
                    CommandSupport.suggestValues(ids.map { it.value }, builder)
                }
                builder.buildFuture()
            }
            .executes { ctx ->
                if (equip) runEquip(ctx, core, slot)
                else runUnequip(ctx, core, slot, UnequipTarget.One(TitleId(StringArgumentType.getString(ctx, "titleId"))))
            }

    private fun showHelp(source: CommandSourceStack, core: CoreServices, root: String): Int {
        if (source.player != null && !core.isStarted) return source.fail("Fancy Crests is still starting.")
        source.success("Fancy Crests · /$root")
        fun show(permission: String, example: String) {
            if (CommandSupport.hasPermission(source, core, permission)) source.success("/$root $example")
        }

        if (source.player != null) {
            show(Permissions.MENU, "menu")
            source.success("/$root nametag <show|hide>")
            show(Permissions.EQUIP, "<prefix|suffix> <equip|unequip> <id>")
            show(Permissions.EQUIP, "<prefix|suffix> clear")
            show(Permissions.NICKNAME_SET, if (root == "fc") "nickname set <text>" else "nickname <text>")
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

    private fun runInspectMenu(ctx: CommandContext<CommandSourceStack>, core: CoreServices): Int {
        val source = ctx.source
        val viewer = CommandSupport.requirePlayer(source) ?: return 0
        if (!core.isStarted) return source.fail("Fancy Crests is still starting; try again in a moment.")
        if (!CommandSupport.requirePermission(source, core, Permissions.ADMIN_MENU)) return 0
        val target = CommandSupport.resolveTargetOrThrow(core, StringArgumentType.getString(ctx, "player"))
        return if (TitleMenuService.openInspect(viewer, core, source.server, target.uuid)) Command.SINGLE_SUCCESS else 0
    }

    private fun runOwnNametag(ctx: CommandContext<CommandSourceStack>, core: CoreServices, visible: Boolean): Int {
        val player = CommandSupport.requirePlayer(ctx.source) ?: return 0
        core.setOwnNametagVisible(player.uuid, visible) { error ->
            if (error == null) {
                ctx.source.sendSuccess({ Component.literal("Own nametag ${if (visible) "enabled" else "disabled"}.") }, false)
            } else {
                ctx.source.sendFailure(Component.literal("Could not save nametag preference: ${error.message}"))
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
            reportResult(source, result, successText = "Equipped ${titleId.value} as ${slot.name.lowercase()}.")
        }
        return Command.SINGLE_SUCCESS
    }

    private fun runUnequip(ctx: CommandContext<CommandSourceStack>, core: CoreServices, slot: TitleSlot, target: UnequipTarget): Int {
        val source = ctx.source
        val player = CommandSupport.requirePlayer(source) ?: return 0
        if (!CommandSupport.requirePermission(source, core, Permissions.EQUIP)) return 0
        val uuid = player.gameProfile.id()
        core.selectionService.unequip(uuid, slot, target, "command") { result ->
            val label = when (target) {
                is UnequipTarget.All -> "all ${slot.name.lowercase()}es"
                is UnequipTarget.One -> target.titleId.value
            }
            reportResult(source, result, successText = "Unequipped $label.")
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
                "Nickname reset; you are shown as your profile name again."
            } else {
                "Nickname set to '$text'."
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

    /**
     * `/fancycrests nickname reset <player>` (audit II-4): clears another
     * player's stored nickname. The target is a UUID or an exact online
     * name (nicknames are never accepted as targets); resetting with
     * text=null bypasses the allowSet/validation gates in the service, so
     * this is also the remediation path for nicknames left invalid by a
     * tightened ruleset (they are kept and listed by /diagnose by design —
     * this command is the explicit admin action).
     */
    private fun runAdminNicknameReset(ctx: CommandContext<CommandSourceStack>, core: CoreServices): Int {
        if (!CommandSupport.requirePermission(ctx.source, core, CommandSupport.ADMIN_NICKNAME_RESET)) return 0
        val target = CommandSupport.resolveTargetOrThrow(core, StringArgumentType.getString(ctx, "player"))
        return changeAdminNickname(ctx.source, core, target, null)
    }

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
            val message = if (nickname == null) "Reset nickname of ${target.displayName}."
            else "Set nickname of ${target.displayName} to '$nickname'."
            reportResult(
                source,
                result,
                successText = message,
            )
            if (result is SelectionResult.Success) {
                // Best effort; a no-op if the target is offline.
                core.serverAdapter.sendSystemMessage(
                    target.uuid,
                    Component.literal(
                        if (nickname == null) "An administrator reset your nickname."
                        else "An administrator set your nickname to '$nickname'.",
                    )
                        .withStyle(ChatFormatting.YELLOW),
                )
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
                    "Granted '${titleId.value}' to ${target.displayName} (${target.uuid})."
                } else {
                    "Revoked local grant of '${titleId.value}' from ${target.displayName} (${target.uuid})."
                },
            )
            // Player-side notice for the affected player (online only).
            if (result is SelectionResult.Success) {
                val notice = Component.literal(
                    if (grant) {
                        "An administrator granted you the title '${titleId.value}'."
                    } else {
                        "An administrator revoked your local grant of '${titleId.value}'."
                    },
                )
                core.serverAdapter.sendSystemMessage(target.uuid, notice)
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
        val target = CommandSupport.resolveTargetOrThrow(core, StringArgumentType.getString(ctx, "player"))
        val state = core.selectionService.stateOf(target.uuid)
        val ownership = core.selectionService.ownershipOf(target.uuid)
        val knownName = core.serverAdapter.profileName(target.uuid) ?: "unknown (offline)"

        source.success("=== Fancy Crests: ${target.displayName} ===")
        source.success("UUID: ${target.uuid}")
        source.success("Profile name: $knownName")
        source.success("Nickname: ${state.nickname ?: "(none)"}")
        source.success("Revision: ${state.revision}")
        source.success(
            "Equipped prefixes: " + (state.prefixes.joinToString(", ") { it.value }.ifEmpty { "(none)" }),
        )
        source.success(
            "Equipped suffixes: " + (state.suffixes.joinToString(", ") { it.value }.ifEmpty { "(none)" }),
        )
        source.success(
            "Ownership: " + (
                ownership.joinToString(", ") { "${it.titleId.value} [${it.source}]" }.ifEmpty { "(none)" }
                ),
        )
        return Command.SINGLE_SUCCESS
    }

    internal fun runPreview(ctx: CommandContext<CommandSourceStack>, core: CoreServices): Int {
        val source = ctx.source
        if (!CommandSupport.requirePermission(source, core, Permissions.PREVIEW)) return 0
        val target = CommandSupport.resolveTargetOrThrow(core, StringArgumentType.getString(ctx, "player"))
        val state = core.selectionService.stateOf(target.uuid)
        val profileName = core.serverAdapter.profileName(target.uuid) ?: "Unknown"
        source.success("Preview for ${target.displayName} (${target.uuid}):")
        val head = core.snapshotResolver.resolveFor(
            core.configService.current.channels.headRenderTemplate, state, profileName, includeHeadLines = true,
        )
        source.success(Component.literal("  Display name: ").append(head.displayName.copy()))
        head.headLines.forEachIndexed { index, line ->
            source.success(
                Component.literal("  Head line ${index + 1} (seeThrough=${line.seeThrough}, selfVisible=${line.selfVisible}): ")
                    .append(line.text.copy()),
            )
        }
        source.success("  Nickname in use: ${state.nickname ?: "(profile name)"}")
        return Command.SINGLE_SUCCESS
    }

    internal fun reloadConfig(source: CommandSourceStack, core: CoreServices, onComplete: () -> Unit = {}): Int {
        if (!CommandSupport.requirePermission(source, core, Permissions.RELOAD)) return 0
        core.reloadAsync { result ->
            when (result) {
                is ConfigLoadResult.Success ->
                    source.success(
                        "Configuration reloaded (version ${core.configService.version}, " +
                            "${result.config.titles.size} titles); online players were revalidated.",
                    )
                is ConfigLoadResult.Failure ->
                    source.fail(
                        "Reload failed; previous configuration stays active. Errors: " +
                            result.errors.joinToString("; ") { it.toString() },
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
                source.success("Configuration is valid (currently ${core.configService.current.titles.size} titles).")
            } else {
                source.fail("Configuration has ${errors.size} problem(s):")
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
            is SelectionResult.Rejected -> source.fail(rejectionText(result))
            SelectionResult.Conflict ->
                source.fail("The change conflicted with a concurrent write; nothing was modified. Try again.")
            is SelectionResult.StorageFailure ->
                source.fail("Storage error, nothing was changed: ${result.message}")
            SelectionResult.Cancelled ->
                source.fail("The change was cancelled by an event listener; nothing was written.")
        }
    }

    private fun rejectionText(rejection: SelectionResult.Rejected): String {
        val detail = rejection.detail?.let { ": $it" } ?: ""
        return when (rejection.reason) {
            RejectionReason.TITLE_NOT_FOUND -> "Unknown title${detail}"
            RejectionReason.SLOT_MISMATCH -> "Title belongs to the other slot${detail}"
            RejectionReason.ALREADY_EQUIPPED -> "Already equipped${detail}"
            RejectionReason.LIMIT_REACHED -> "Equip limit reached${detail}"
            RejectionReason.NOT_ELIGIBLE -> "Not eligible${detail}"
            RejectionReason.MISSING_PERMISSION -> "Missing permission${detail}"
            RejectionReason.NICKNAME_DISABLED -> "Nicknames are disabled${detail}"
            RejectionReason.NICKNAME_TOO_SHORT -> "Nickname too short${detail}"
            RejectionReason.NICKNAME_TOO_LONG -> "Nickname too long${detail}"
            RejectionReason.NICKNAME_PATTERN -> "Nickname not allowed${detail}"
            RejectionReason.NICKNAME_RESERVED -> "Nickname reserved${detail}"
            RejectionReason.NICKNAME_OCCUPIED -> "Nickname occupies another player's name${detail}"
            RejectionReason.EVENT_CANCELLED -> "Cancelled by an event listener${detail}"
            RejectionReason.PLAYER_OFFLINE -> "Player offline${detail}"
            RejectionReason.CONFIG_PROTECTED ->
                "Configuration protection mode is active (no valid configuration could be loaded); " +
                    "all state changes are refused until the configuration is fixed and reloaded${detail}"
            RejectionReason.INTERNAL_ERROR ->
                "Internal error, nothing was changed; you can try again${detail}"
        }
    }
}
