package dev.fancycrests.gui

import com.mojang.brigadier.exceptions.CommandSyntaxException
import dev.fancycrests.api.Permissions
import dev.fancycrests.command.CommandSupport
import dev.fancycrests.command.FancyCrestsCommands
import dev.fancycrests.command.TargetResolution
import dev.fancycrests.command.fail
import dev.fancycrests.core.CoreServices
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.MenuProvider
import net.minecraft.world.SimpleContainer
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.MenuType
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.Item
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.item.component.ResolvableProfile

/** Server-owned navigation and actions for one administrator. */
internal class AdminMenu(private val viewer: ServerPlayer, private val core: CoreServices) {
    private val source get() = viewer.createCommandSourceStack()

    fun open(target: TargetResolution.Resolved?): Boolean =
        if (target == null) openPlayers() else openPlayer(target)

    private fun openPlayers(): Boolean = openScreen("Fancy Crests Admin") {
        listOf(entry(Items.COMPASS, "Find player", "Enter an online name or UUID") {
            var target: TargetResolution.Resolved? = null
            TextInputMenu.open(viewer, "Find player", { input, done ->
                if (!canOpen()) {
                    done(false)
                } else {
                    try {
                        target = CommandSupport.resolveTargetOrThrow(core, input.trim())
                        done(true)
                    } catch (error: CommandSyntaxException) {
                        source.fail(error.rawMessage.string)
                        done(false)
                    }
                }
            }) { open(target) }
        }) + source.server.playerList.players.sortedBy { it.gameProfile.name().lowercase() }.map { player ->
            val profile = player.gameProfile
            entry(Items.PLAYER_HEAD, profile.name()) {
                openPlayer(TargetResolution.Resolved(profile.id(), profile.name()))
            }.also { it.stack.set(DataComponents.PROFILE, ResolvableProfile.createResolved(profile)) }
        }
    }

    private fun openPlayer(target: TargetResolution.Resolved): Boolean =
        openScreen("Admin • ${target.displayName}", back = { openPlayers() }) {
            buildList {
                if (has(Permissions.GRANT) || has(Permissions.REVOKE)) {
                    add(entry(Items.GOLD_INGOT, "Prefix grants") { openTitles(target, TitleMenuPage.PREFIX) })
                    add(entry(Items.DIAMOND, "Suffix grants") { openTitles(target, TitleMenuPage.SUFFIX) })
                }
                if (has(CommandSupport.ADMIN_NICKNAME_SET) || has(CommandSupport.ADMIN_NICKNAME_RESET)) {
                    add(entry(Items.NAME_TAG, "Nickname", core.selectionService.stateOf(target.uuid).nickname ?: "Profile name") {
                        openNicknames(target)
                    })
                }
                add(entry(Items.ENDER_EYE, "Player menu", "Manage equipped titles and own nametag visibility") {
                    TitleMenuService.openInspect(viewer, core, source.server, target.uuid)
                })
            }
        }

    private fun openTitles(target: TargetResolution.Resolved, page: TitleMenuPage): Boolean =
        openScreen("${page.label} • ${target.displayName}", back = { openPlayer(target) }) {
            titlesForPage(core.catalogService.all(), page).map { definition ->
                val owned = core.selectionService.hasOwnership(target.uuid, definition.id, "local")
                val grant = !owned
                val node = if (grant) Permissions.GRANT else Permissions.REVOKE
                val permitted = has(node)
                val instruction = if (!permitted) "Requires $node"
                else if (grant) "Click to grant" else "Click to revoke local grant"
                val status = if (owned) "Locally granted" else "No local grant"
                entry(Items.NAME_TAG, definition.displayName.string, definition.id.value, status, instruction) { menu ->
                    if (core.catalogService.get(definition.id)?.slot != page.slot ||
                        core.selectionService.hasOwnership(target.uuid, definition.id, "local") != owned
                    ) {
                        source.fail("The title or ownership changed. Review the refreshed list.")
                        menu.render()
                    } else if (permitted) {
                        menu.perform { done ->
                            FancyCrestsCommands.changeTitleGrant(source, core, target, definition.id, grant, done)
                        }
                    }
                }.also { it.stack.set(DataComponents.CUSTOM_NAME, withoutItalic(definition.displayName)) }
            }
        }

    private fun openNicknames(target: TargetResolution.Resolved): Boolean =
        openScreen("Nickname • ${target.displayName}", back = { openPlayer(target) }) {
            buildList {
                if (has(CommandSupport.ADMIN_NICKNAME_SET)) {
                    add(entry(Items.NAME_TAG, "Set nickname", "Enter custom text (up to 50 characters)") {
                        TextInputMenu.open(viewer, "Nickname • ${target.displayName}", { input, done ->
                            if (!canOpen() || FancyCrestsCommands.changeAdminNickname(source, core, target, input, done) == 0) {
                                done(false)
                            }
                        }) { openNicknames(target) }
                    })
                }
                if (has(CommandSupport.ADMIN_NICKNAME_RESET) && core.selectionService.stateOf(target.uuid).nickname != null) {
                    add(entry(Items.BARRIER, "Reset nickname") { menu ->
                        menu.perform { done ->
                            FancyCrestsCommands.changeAdminNickname(source, core, target, null) { done() }
                        }
                    })
                }
                if (has(CommandSupport.ADMIN_NICKNAME_SET) && core.configService.current.nickname.allowSet) {
                    for (preset in core.configService.current.nickname.presets) {
                        add(entry(Items.PAPER, preset, "Click to assign this nickname") { menu ->
                            if (preset !in core.configService.current.nickname.presets) {
                                menu.render()
                            } else {
                                menu.perform { done ->
                                    FancyCrestsCommands.changeAdminNickname(source, core, target, preset) { done() }
                                }
                            }
                        })
                    }
                }
            }
        }

    private fun has(node: String): Boolean = CommandSupport.hasPermission(source, core, node)

    private fun canOpen(): Boolean {
        if (!core.isStarted) {
            source.fail("Fancy Crests is still starting.")
            return false
        }
        return CommandSupport.requirePermission(source, core, Permissions.ADMIN_MENU)
    }

    private fun openScreen(title: String, back: (() -> Unit)? = null, entries: () -> List<Entry>): Boolean {
        if (!canOpen()) return false
        return viewer.openMenu(object : MenuProvider {
            override fun getDisplayName(): Component = Component.literal(title)

            override fun createMenu(containerId: Int, inventory: Inventory, player: Player): AbstractContainerMenu =
                Screen(containerId, inventory, back, entries)
        }).isPresent
    }

    private data class Entry(val stack: ItemStack, val click: (Screen) -> Unit)

    private fun entry(item: Item, name: String, vararg lore: String, click: (Screen) -> Unit): Entry {
        val stack = ItemStack(item)
        stack.set(DataComponents.CUSTOM_NAME, withoutItalic(Component.literal(name)))
        if (lore.isNotEmpty()) stack.set(DataComponents.LORE, ItemLore(lore.map { withoutItalic(Component.literal(it)) }))
        return Entry(stack, click)
    }

    private inner class Screen(
        id: Int,
        inventory: Inventory,
        private val back: (() -> Unit)?,
        private val entries: () -> List<Entry>,
        private val contents: SimpleContainer = SimpleContainer(54),
    ) : ChestMenu(MenuType.GENERIC_9x6, id, inventory, contents, 6) {
        private val actions = mutableMapOf<Int, (Screen) -> Unit>()
        private var page = 0
        private var pending = false

        init { render() }

        fun render() {
            val items = entries()
            val lastPage = (items.size - 1).coerceAtLeast(0) / 45
            page = page.coerceAtMost(lastPage)
            actions.clear()
            contents.clearContent()
            items.drop(page * 45).take(45).forEachIndexed { index, item -> put(index, item) }
            if (page > 0) put(45, entry(Items.ARROW, "Previous page") { page--; render() })
            if (back != null) put(49, entry(Items.ARROW, "Back") { back.invoke() })
            if (page < lastPage) put(53, entry(Items.ARROW, "Next page") { page++; render() })
            broadcastChanges()
        }

        private fun put(slot: Int, entry: Entry) {
            contents.setItem(slot, entry.stack)
            actions[slot] = entry.click
        }

        fun perform(operation: (() -> Unit) -> Int) {
            pending = true
            val started = operation {
                pending = false
                if (viewer.containerMenu === this && canOpen()) render()
            }
            if (started == 0) pending = false
        }

        override fun stillValid(player: Player): Boolean = player.uuid == viewer.uuid
        override fun quickMoveStack(player: Player, index: Int): ItemStack = ItemStack.EMPTY
        override fun canTakeItemForPickAll(stack: ItemStack, slot: Slot): Boolean =
            slot.container !== contents && super.canTakeItemForPickAll(stack, slot)
        override fun canDragTo(slot: Slot): Boolean = slot.container !== contents && super.canDragTo(slot)

        override fun clicked(slotIndex: Int, button: Int, input: ContainerInput, player: Player) {
            if (slotIndex in 0 until contents.containerSize) {
                if (player.uuid == viewer.uuid && !pending && input == ContainerInput.PICKUP && button == 0) {
                    val action = actions[slotIndex] ?: return
                    if (canOpen()) action(this)
                }
                return
            }
            super.clicked(slotIndex, button, input, player)
        }
    }
}
