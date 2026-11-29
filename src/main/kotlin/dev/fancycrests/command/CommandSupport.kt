package dev.fancycrests.command

import com.mojang.brigadier.context.CommandContext
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType
import com.mojang.brigadier.context.StringRange
import com.mojang.brigadier.suggestion.Suggestion
import com.mojang.brigadier.suggestion.Suggestions
import com.mojang.brigadier.suggestion.SuggestionsBuilder
import java.util.Locale
import java.util.concurrent.CompletableFuture
import dev.fancycrests.api.Permissions
import dev.fancycrests.api.PermissionVerdict
import dev.fancycrests.core.CoreServices
import dev.fancycrests.core.permission.NodeDefaults
import net.minecraft.commands.CommandSourceStack
import net.minecraft.commands.SharedSuggestionProvider
import net.minecraft.network.chat.Component
import net.minecraft.server.permissions.LevelBasedPermissionSet
import net.minecraft.server.permissions.PermissionSet

/** Result of resolving a command target (UUID or exact real player name). */
sealed interface TargetResolution {
    data class Resolved(val uuid: java.util.UUID, val displayName: String) : TargetResolution

    data class Failed(val error: Component) : TargetResolution
}

/**
 * Command-side helpers: the permission gate, target resolution and feedback.
 *
 * Permission evaluation for players goes through the core permission service
 * (explicit deny → explicit allow → operator access to mod nodes → documented
 * node default). Non-player sources (console/RCON,
 * command blocks, datapack functions) are held to the vanilla convention:
 * admin nodes require the source's own permission level to meet the node's
 * documented operator level — console/RCON run at level 4, command blocks
 * and datapack functions default to level 2. Player-only commands
 * (menu/equip/nickname) never accept non-player sources.
 */
object CommandSupport {

    /**
     * Admin node of `/fc admin nickname reset <player>`.
     * Declared here as a literal because the frozen `dev.fancycrests.api`
     * Permissions object belongs to another batch; the default policy
     * (OP_LEVEL 2) is registered in NodeDefaults like every admin node.
     */
    const val ADMIN_NICKNAME_RESET = "fancycrests.admin.nickname_reset"
    const val ADMIN_NICKNAME_SET = "fancycrests.admin.nickname_set"
    const val ADMIN_PERMISSIONS = "fancycrests.admin.permissions"
    const val ADMIN_CONFIG = "fancycrests.admin.config"

    private val UNKNOWN_PLAYER = DynamicCommandExceptionType { name ->
        Component.literal("No player matches '$name'. Only exact online player names and UUIDs are accepted; nicknames are never used as targets.")
    }
    private val AMBIGUOUS_PLAYER = DynamicCommandExceptionType { name ->
        Component.literal("'$name' is ambiguous; use the player's UUID instead.")
    }

    // ------------------------------------------------------------------
    // Permissions
    // ------------------------------------------------------------------

    /** True when [source] may use the given node (player UUID or console). */
    fun hasPermission(source: CommandSourceStack, core: CoreServices, node: String): Boolean {
        val player = source.player
        return if (player == null) {
            // Non-player source: admin nodes only, and only when the source's
            // own permission level meets the node's documented default level.
            nonPlayerAllowed(permissionLevel(source.permissions()), node)
        } else {
            core.permissionManager.check(player.gameProfile.id(), node) == PermissionVerdict.ALLOW
        }
    }

    /** Denies with a clear message when the source lacks [node]. */
    fun requirePermission(source: CommandSourceStack, core: CoreServices, node: String): Boolean {
        if (!hasPermission(source, core, node)) {
            source.sendFailure(
                Component.literal("You lack permission '$node' (explicit denies cannot be overridden by operator status)."),
            )
            return false
        }
        return true
    }

    /** Returns the executing player, or sends a "players only" failure. */
    fun requirePlayer(source: CommandSourceStack): net.minecraft.server.level.ServerPlayer? {
        val player = source.player
        if (player == null) {
            source.sendFailure(Component.literal("Only players can run this command."))
        }
        return player
    }

    // ------------------------------------------------------------------
    // Target resolution
    // ------------------------------------------------------------------

    /**
     * Resolves [input] as a UUID or an exact (case-insensitive) online player
     * name. Nicknames are never consulted; unresolvable input raises a
     * brigadier error.
     */
    fun resolveTargetOrThrow(core: CoreServices, input: String): TargetResolution.Resolved =
        when (
            val lookup = targetLookup(
                input = input,
                profileNameForUuid = { core.serverAdapter.profileName(it) },
                exactOnlineUuid = { core.serverAdapter.playerNameExact(it) },
                knownUuidForLowercase = { core.serverAdapter.knownPlayerNames()[it.lowercase()] },
            )
        ) {
            is TargetLookup.Hit -> lookup.resolved
            TargetLookup.UnknownPlayer -> throw UNKNOWN_PLAYER.create(input)
            TargetLookup.AmbiguousName -> throw AMBIGUOUS_PLAYER.create(input)
        }

    // ------------------------------------------------------------------
    // Feedback
    // ------------------------------------------------------------------

    /** Suggests [values] (strings) through the vanilla suggestion helper. */
    fun suggestValues(values: Iterable<String>, builder: SuggestionsBuilder) {
        SharedSuggestionProvider.suggest(values, builder)
    }

    /** Builds title suggestions in catalog order, bypassing SuggestionsBuilder's alphabetical sort. */
    fun suggestTitleIds(ids: Iterable<String>, builder: SuggestionsBuilder): CompletableFuture<Suggestions> {
        val range = StringRange.between(builder.start, builder.input.length)
        val suggestions = ids.filter {
            it != builder.remaining && SharedSuggestionProvider.matchesSubStr(builder.remainingLowerCase, it.lowercase(Locale.ROOT))
        }.map { Suggestion(range, it) }
        return CompletableFuture.completedFuture(Suggestions(range, suggestions))
    }

    /** Standard node list for command docs/feedback. */
    val allNodes: List<String> = listOf(
        Permissions.MENU,
        Permissions.EQUIP,
        Permissions.NICKNAME_SET,
        Permissions.NICKNAME_BYPASS_RESERVED,
        Permissions.GRANT,
        Permissions.REVOKE,
        Permissions.INSPECT,
        Permissions.ADMIN_MENU,
        Permissions.PREVIEW,
        Permissions.RELOAD,
        Permissions.VALIDATE,
        Permissions.DIAGNOSE,
        ADMIN_NICKNAME_RESET,
        ADMIN_NICKNAME_SET,
        ADMIN_PERMISSIONS,
        ADMIN_CONFIG,
    )
}

/**
 * Pure gate for non-player sources (unit-testable without a
 * [CommandSourceStack]): an OP_LEVEL node is available when the source's
 * own permission level meets *that node's* documented operator level (per
 * [NodeDefaults], not a fixed number); player-only and deny-by-default nodes
 * are never available to non-player sources, and unknown nodes stay denied.
 * Console/RCON sources run at level 4 and pass every admin node; command
 * blocks and datapack functions default to level 2.
 */
internal fun nonPlayerAllowed(sourceLevel: Int, node: String): Boolean {
    val policy = NodeDefaults.policyFor(node) ?: return false
    return policy.type == dev.fancycrests.core.permission.DefaultPolicyType.OP_LEVEL &&
        sourceLevel >= policy.opLevel
}

/**
 * Maps a vanilla permission set to its numeric operator level (0..4);
 * 26.2 replaced hasPermission(int) with [PermissionSet] (ALL_PERMISSIONS
 * means 4, level-based sets carry their [LevelBasedPermissionSet.level] id).
 * Mirrors MinecraftServerAdapter.operatorLevel.
 */
internal fun permissionLevel(permissions: PermissionSet): Int = when {
    permissions == PermissionSet.ALL_PERMISSIONS -> 4
    permissions is LevelBasedPermissionSet -> permissions.level().id()
    else -> 0
}

/** Pure outcome of [targetLookup]; the failure variants map to brigadier errors. */
internal sealed interface TargetLookup {
    data class Hit(val resolved: TargetResolution.Resolved) : TargetLookup

    /** No UUID and no exact online name matches the input. */
    data object UnknownPlayer : TargetLookup

    /** The known-name table disagrees with the exact match (future multi-match resolvers). */
    data object AmbiguousName : TargetLookup
}

/**
 * Pure target-resolution decision (unit-testable without a server):
 * UUID input resolves directly (display name from the profile table,
 * "unknown" when the profile is offline); otherwise only an exact
 * (case-insensitive) online player name resolves — nicknames are never
 * consulted — and a disagreement with the known-name table is reported
 * as ambiguous instead of guessing.
 */
internal fun targetLookup(
    input: String,
    profileNameForUuid: (java.util.UUID) -> String?,
    exactOnlineUuid: (String) -> java.util.UUID?,
    knownUuidForLowercase: (String) -> java.util.UUID?,
): TargetLookup {
    val uuid = try {
        java.util.UUID.fromString(input)
    } catch (_: IllegalArgumentException) {
        null
    }
    if (uuid != null) {
        return TargetLookup.Hit(TargetResolution.Resolved(uuid, profileNameForUuid(uuid) ?: "unknown"))
    }
    val byName = exactOnlineUuid(input) ?: return TargetLookup.UnknownPlayer
    val known = knownUuidForLowercase(input.lowercase())
    if (known != null && known != byName) {
        return TargetLookup.AmbiguousName
    }
    return TargetLookup.Hit(TargetResolution.Resolved(byName, input))
}

// Top-level feedback extensions (usable unqualified from the command tree).

fun CommandSourceStack.success(text: String): Int {
    sendSuccess({ Component.literal(text) }, false)
    return com.mojang.brigadier.Command.SINGLE_SUCCESS
}

fun CommandSourceStack.success(component: Component): Int {
    sendSuccess({ component }, false)
    return com.mojang.brigadier.Command.SINGLE_SUCCESS
}

fun CommandSourceStack.fail(text: String): Int {
    sendFailure(Component.literal(text))
    return 0
}

fun CommandSourceStack.fail(component: Component): Int {
    sendFailure(component)
    return 0
}
