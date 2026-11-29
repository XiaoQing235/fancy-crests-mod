package dev.fancycrests.gui

import dev.fancycrests.api.Permissions
import dev.fancycrests.api.PermissionVerdict
import dev.fancycrests.core.CoreServices
import java.util.UUID
import dev.fancycrests.i18n.messages
import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.MenuProvider
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.item.component.ResolvableProfile

internal data class TitleMenuTarget(
    val uuid: UUID,
    val name: String,
    val profile: ResolvableProfile,
    val inspected: Boolean = false,
    val back: (() -> Unit)? = null,
) {
    val accessPermission: String get() = if (inspected) Permissions.ADMIN_MENU else Permissions.MENU
    val changeReason: String get() = if (inspected) "admin-menu" else "menu"
}

/**
 * Opens the native chest title menu for a player (P3 GUI entry point).
 *
 * Permission is re-checked server-side on every open (never trusting any
 * client state); the menu itself only displays domain state and routes every
 * click back through the core selection service.
 */
object TitleMenuService {

    /** Opens the menu for [player]; returns true when a menu was opened. */
    fun open(player: ServerPlayer, core: CoreServices): Boolean {
        val profile = player.gameProfile
        val target = TitleMenuTarget(profile.id(), profile.name(), ResolvableProfile.createResolved(profile))
        return open(player, core, target, TitleMenuPage.PREFIX)
    }

    internal fun openInspect(
        viewer: ServerPlayer,
        core: CoreServices,
        server: MinecraftServer,
        uuid: UUID,
        back: (() -> Unit)? = null,
    ): Boolean {
        val profile = server.playerList.getPlayer(uuid)?.gameProfile
        val target = TitleMenuTarget(
            uuid = uuid,
            name = profile?.name() ?: server.services().nameToIdCache().get(uuid).orElse(null)?.name() ?: uuid.toString(),
            profile = profile?.let(ResolvableProfile::createResolved) ?: ResolvableProfile.createUnresolved(uuid),
            inspected = true,
            back = back,
        )
        return open(viewer, core, target, TitleMenuPage.PREFIX)
    }

    internal fun open(viewer: ServerPlayer, core: CoreServices, target: TitleMenuTarget, page: TitleMenuPage): Boolean {
        if (!canOpen(viewer, core, target)) return false
        return viewer.openMenu(TitleMenuProvider(viewer, core, target, page)).isPresent
    }

    /** Recheck the viewer's access before opening the menu or acting on the target. */
    internal fun canOpen(player: ServerPlayer, core: CoreServices, target: TitleMenuTarget): Boolean {
        if (!core.isStarted) {
            player.sendSystemMessage(
                Component.literal(player.messages.text("menu.starting"))
                    .withStyle(ChatFormatting.RED),
            )
            return false
        }
        val uuid = player.gameProfile.id()
        if (core.permissionManager.check(uuid, target.accessPermission) != PermissionVerdict.ALLOW) {
            player.sendSystemMessage(
                Component.literal(player.messages.text("menu.open_denied", target.accessPermission))
                    .withStyle(ChatFormatting.RED),
            )
            return false
        }
        return true
    }
}

/** MenuProvider constructing a [TitleMenu] on the server. */
private class TitleMenuProvider(
    private val viewer: ServerPlayer,
    private val core: CoreServices,
    private val target: TitleMenuTarget,
    private val page: TitleMenuPage,
) : MenuProvider {

    override fun getDisplayName(): Component =
        Component.literal(if (target.inspected) viewer.messages.text("menu.inspected_title", target.name) else "Fancy Crests")

    override fun createMenu(containerId: Int, playerInventory: Inventory, player: Player): AbstractContainerMenu =
        TitleMenu(containerId, playerInventory, viewer, core, target, page)
}
