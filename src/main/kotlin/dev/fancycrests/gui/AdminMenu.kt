package dev.fancycrests.gui

import com.mojang.brigadier.exceptions.CommandSyntaxException
import dev.fancycrests.api.PermissionVerdict
import dev.fancycrests.api.Permissions
import dev.fancycrests.i18n.messages
import dev.fancycrests.core.selection.Eligibility
import dev.fancycrests.command.AdminCommands
import dev.fancycrests.command.CommandSupport
import dev.fancycrests.command.FancyCrestsCommands
import dev.fancycrests.command.TargetResolution
import dev.fancycrests.command.fail
import dev.fancycrests.core.CoreServices
import dev.fancycrests.core.config.AdminSetting
import dev.fancycrests.core.config.adminPermissionPattern
import net.minecraft.ChatFormatting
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
    private val messages get() = viewer.messages
    private val source get() = viewer.createCommandSourceStack()

    fun open(target: TargetResolution.Resolved?): Boolean =
        if (target == null) openHome() else openPlayer(target)

    private fun openHome(): Boolean = openScreen(messages.text("admin.home"), centered = true) {
        buildList {
            add(entry(Items.PLAYER_HEAD, messages.text("admin.players"), messages.text("admin.players_hint")) { openPlayers() })
            if (hasConfigAccess()) add(entry(Items.REDSTONE, messages.text("admin.config"), messages.text("admin.config_hint")) { openConfig() })
        }
    }

    private fun openPlayers(): Boolean = openScreen(
        messages.text("admin.players_screen"),
        back = { openHome() },
        header = { findPlayer() },
    ) {
        source.server.playerList.players.sortedBy { it.gameProfile.name().lowercase() }.map { player ->
            val profile = player.gameProfile
            entry(Items.PLAYER_HEAD, profile.name()) {
                openPlayer(TargetResolution.Resolved(profile.id(), profile.name()))
            }.also { it.stack.set(DataComponents.PROFILE, ResolvableProfile.createResolved(profile)) }
        }
    }

    private fun findPlayer(): Entry =
        entry(Items.COMPASS, messages.text("admin.find_player"), messages.text("admin.find_player_hint")) {
                var target: TargetResolution.Resolved? = null
                TextInputMenu.open(viewer, messages.text("admin.find_player"), { input, done ->
                    if (!canOpen()) {
                        done(false)
                    } else {
                        try {
                            target = AdminCommands.resolvePlayer(source, core, input.trim())
                            done(true)
                        } catch (error: CommandSyntaxException) {
                            source.fail(error.rawMessage.string)
                            done(false)
                        }
                    }
                }) { if (target == null) openPlayers() else open(target) }
        }

    private fun openPlayer(target: TargetResolution.Resolved): Boolean =
        openScreen(messages.text("admin.player", target.displayName), back = { openPlayers() }, centered = true) {
            buildList {
                add(entry(Items.ARMOR_STAND, messages.text("admin.outfit"), messages.text("admin.outfit_hint")) {
                    TitleMenuService.openInspect(viewer, core, source.server, target.uuid, back = { openPlayer(target) })
                })
                if (has(Permissions.GRANT) || has(Permissions.REVOKE)) {
                    add(entry(Items.GOLD_INGOT, messages.text("admin.grants")) { openGrants(target) })
                }
                if (has(CommandSupport.ADMIN_NICKNAME_SET) || has(CommandSupport.ADMIN_NICKNAME_RESET)) {
                    add(entry(Items.NAME_TAG, messages.text("menu.nickname"), core.selectionService.stateOf(target.uuid).nickname ?: messages.text("menu.profile_name")) {
                        openNicknames(target)
                    })
                }
                if (has(CommandSupport.ADMIN_PERMISSIONS)) {
                    add(entry(Items.WRITABLE_BOOK, messages.text("admin.permissions"), messages.text("admin.permissions_hint")) {
                        openPermissions(target)
                    })
                }
             }
        }

    private fun openGrants(target: TargetResolution.Resolved): Boolean =
        openScreen(messages.text("admin.player_grants", target.displayName), back = { openPlayer(target) }, centered = true) {
            listOf(
                entry(Items.GOLD_INGOT, messages.text("admin.prefix_grants")) { openTitles(target, TitleMenuPage.PREFIX) },
                entry(Items.DIAMOND, messages.text("admin.suffix_grants")) { openTitles(target, TitleMenuPage.SUFFIX) },
            )
        }

    private fun openTitles(target: TargetResolution.Resolved, page: TitleMenuPage): Boolean =
        openScreen(messages.text("menu.target_page", messages.text(page.labelKey), target.displayName), back = { openGrants(target) }) {
            titlesForPage(core.catalogService.all(), page).map { definition ->
                val owned = core.selectionService.hasOwnership(target.uuid, definition.id, "local")
                val grant = !owned
                val node = if (grant) Permissions.GRANT else Permissions.REVOKE
                val permitted = has(node)
                val instruction = if (!permitted) messages.text("admin.requires", node)
                else if (grant) messages.text("admin.grant") else messages.text("admin.revoke")
                val status = if (owned) messages.text("admin.locally_granted") else messages.text("admin.no_local_grant")
                val permission = definition.permission
                val access = when {
                    permission == null -> messages.text("admin.public")
                    core.permissionManager.check(target.uuid, permission) == PermissionVerdict.ALLOW -> messages.text("admin.permission_access")
                    !owned && core.selectionService.isEligible(target.uuid, definition.id) == Eligibility.Owned ->
                        messages.text("admin.other_grant")
                    else -> messages.text("admin.no_permission")
                }
                entry(Items.NAME_TAG, definition.displayName.string, definition.id.value, status, access, instruction) { menu ->
                    if (core.catalogService.get(definition.id)?.slot != page.slot ||
                        core.selectionService.hasOwnership(target.uuid, definition.id, "local") != owned
                    ) {
                        source.fail(messages.text("admin.grant_changed"))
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
        openScreen(messages.text("admin.player_nickname", target.displayName), back = { openPlayer(target) }) {
            buildList {
                if (has(CommandSupport.ADMIN_NICKNAME_SET)) {
                    add(entry(Items.NAME_TAG, messages.text("admin.set_nickname"), messages.text("admin.set_nickname_hint")) {
                        TextInputMenu.open(viewer, messages.text("admin.player_nickname", target.displayName), { input, done ->
                            if (!canOpen() || FancyCrestsCommands.changeAdminNickname(source, core, target, input, done) == 0) {
                                done(false)
                            }
                        }) { openNicknames(target) }
                    })
                }
                if (has(CommandSupport.ADMIN_NICKNAME_RESET) && core.selectionService.stateOf(target.uuid).nickname != null) {
                    add(entry(Items.BARRIER, messages.text("menu.reset_nickname")) { menu ->
                        menu.perform { done ->
                            FancyCrestsCommands.changeAdminNickname(source, core, target, null) { done() }
                        }
                    })
                }
                if (has(CommandSupport.ADMIN_NICKNAME_SET) && core.configService.current.nickname.allowSet) {
                    for (preset in core.configService.current.nickname.presets) {
                        add(entry(Items.PAPER, preset, messages.text("admin.assign_nickname")) { menu ->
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

    private fun openPermissions(target: TargetResolution.Resolved): Boolean {
        if (!CommandSupport.requirePermission(source, core, CommandSupport.ADMIN_PERMISSIONS)) return false
        return openScreen(messages.text("admin.player_permissions", target.displayName), back = { openPlayer(target) }) {
            if (!has(CommandSupport.ADMIN_PERMISSIONS)) return@openScreen emptyList()
            val grants = core.configService.current.permissions.nodes[target.uuid]
            val allowed = grants?.allow.orEmpty()
            val denied = grants?.deny.orEmpty()
            buildList {
                add(entry(Items.NAME_TAG, messages.text("admin.enter_node"), messages.text("admin.long_rule")) {
                    if (!CommandSupport.requirePermission(source, core, CommandSupport.ADMIN_PERMISSIONS)) return@entry
                    var node = ""
                    TextInputMenu.open(viewer, messages.text("admin.node"), { input, done ->
                        node = input.trim()
                        val permitted = canOpen() && CommandSupport.requirePermission(source, core, CommandSupport.ADMIN_PERMISSIONS)
                        val valid = permitted && adminPermissionPattern.matches(node)
                        if (permitted && !valid) source.fail(messages.text("admin.invalid_node"))
                        done(valid)
                    }) { openPermissionRule(target, node) }
                })
                for (node in (allowed + denied + CommandSupport.allNodes).distinct().sorted()) {
                    val status = when (node) {
                        in denied -> messages.text("admin.local_deny")
                        in allowed -> messages.text("admin.local_allow")
                        else -> messages.text("admin.local_none")
                    }
                    add(entry(Items.PAPER, node, status) { openPermissionRule(target, node) })
                }
            }
        }
    }

    private fun openPermissionRule(target: TargetResolution.Resolved, node: String): Boolean {
        if (!CommandSupport.requirePermission(source, core, CommandSupport.ADMIN_PERMISSIONS)) return false
        return openScreen(messages.text("admin.player_permission", target.displayName), back = { openPermissions(target) }) {
            if (!has(CommandSupport.ADMIN_PERMISSIONS)) return@openScreen emptyList()
            val grants = core.configService.current.permissions.nodes[target.uuid]
            val local = when {
                node in grants?.deny.orEmpty() -> "deny"
                node in grants?.allow.orEmpty() -> "allow"
                else -> "none"
            }
            val status = messages.text("admin.local_rule", local)
            val current = if (node.endsWith(".*")) status
            else messages.text("admin.effective_rule", status, core.permissionManager.check(target.uuid, node).name.lowercase())
            listOf(
                entry(Items.EMERALD, messages.text("admin.allow_node", node), current) { menu -> changeRule(menu, target, node, PermissionVerdict.ALLOW) },
                entry(Items.REDSTONE, messages.text("admin.deny_node", node), current) { menu -> changeRule(menu, target, node, PermissionVerdict.DENY) },
                entry(Items.BARRIER, messages.text("admin.clear_node", node), current) { menu -> changeRule(menu, target, node, PermissionVerdict.UNDEFINED) },
            )
        }
    }

    private fun changeRule(screen: Screen, target: TargetResolution.Resolved, node: String, verdict: PermissionVerdict) {
        screen.perform { done -> AdminCommands.changePermission(source, core, target, node, verdict) { done() } }
    }

    private fun hasConfigAccess(): Boolean =
        has(CommandSupport.ADMIN_CONFIG) || has(Permissions.RELOAD) || has(Permissions.VALIDATE)

    private fun openConfig(): Boolean = openScreen(messages.text("admin.config"), back = { openHome() }) {
        buildList {
            if (has(Permissions.VALIDATE)) {
                add(entry(Items.BOOK, messages.text("admin.validate"), messages.text("admin.validate_hint")) { menu ->
                    menu.perform { done -> FancyCrestsCommands.validateConfig(source, core, done) }
                })
            }
            if (has(Permissions.RELOAD)) {
                add(entry(Items.CLOCK, messages.text("admin.reload")) { menu ->
                    menu.perform { done -> FancyCrestsCommands.reloadConfig(source, core, done) }
                })
            }
            if (has(CommandSupport.ADMIN_CONFIG)) {
                for (setting in AdminSetting.entries) {
                    val value = setting.value(core.configService.current)
                    val item = if (value == true) Items.EMERALD else if (value == false) Items.REDSTONE else Items.COMPARATOR
                    val instruction = if (value is Boolean) messages.text("admin.change_value", !value) else messages.text("admin.enter_value")
                    add(entry(item, setting.path, messages.text("menu.current", value), instruction) { menu ->
                        if (value is Boolean) {
                            menu.perform { done ->
                                AdminCommands.changeSetting(source, core, setting, (!value).toString()) { done() }
                            }
                        } else if (CommandSupport.requirePermission(source, core, CommandSupport.ADMIN_CONFIG)) {
                            TextInputMenu.open(viewer, setting.path, { input, done ->
                                if (!canOpen() || AdminCommands.changeSetting(source, core, setting, input.trim(), done) == 0) {
                                    done(false)
                                }
                            }) { openConfig() }
                        }
                    })
                }
            }
        }
    }

    private fun canOpen(): Boolean {
        if (!core.isStarted) {
            source.fail(messages.text("common.starting"))
            return false
        }
        return CommandSupport.requirePermission(source, core, Permissions.ADMIN_MENU)
    }

    private fun openScreen(
        title: String,
        back: (() -> Unit)? = null,
        centered: Boolean = false,
        header: (() -> Entry)? = null,
        entries: () -> List<Entry>,
    ): Boolean {
        if (!canOpen()) return false
        return viewer.openMenu(object : MenuProvider {
            override fun getDisplayName(): Component = Component.literal(title)

            override fun createMenu(containerId: Int, inventory: Inventory, player: Player): AbstractContainerMenu =
                Screen(containerId, inventory, back, centered, header, entries)
        }).isPresent
    }

    private data class Entry(val stack: ItemStack, val click: (Screen) -> Unit)

    private fun entry(item: Item, name: String, vararg lore: String, click: (Screen) -> Unit): Entry {
        val stack = ItemStack(item)
        stack.set(DataComponents.CUSTOM_NAME, withoutItalic(Component.literal(name).withStyle(ChatFormatting.GOLD)))
        if (lore.isNotEmpty()) {
            stack.set(DataComponents.LORE, ItemLore(lore.map { withoutItalic(Component.literal(it).withStyle(ChatFormatting.GRAY)) }))
        }
        return Entry(stack, click)
    }

    private inner class Screen(
        id: Int,
        inventory: Inventory,
        private val back: (() -> Unit)?,
        private val centered: Boolean,
        private val header: (() -> Entry)?,
        private val entries: () -> List<Entry>,
        private val contents: SimpleContainer = SimpleContainer(54),
    ) : ChestMenu(MenuType.GENERIC_9x6, id, inventory, contents, 6) {
        private val actions = mutableMapOf<Int, (Screen) -> Unit>()
        private var page = 0
        private var pending = false

        init { render() }

        fun render() {
            val items = entries()
            val pageSize = TitleMenu.PAGE_SIZE
            val lastPage = (items.size - 1).coerceAtLeast(0) / pageSize
            page = page.coerceAtMost(lastPage)
            actions.clear()
            contents.clearContent()
            header?.let { put(4, it()) }
            val visible = items.drop(page * pageSize).take(pageSize)
            val start = if (centered) 18 + (9 - visible.size * 2 + 1) / 2 else 9
            visible.forEachIndexed { index, item -> put(start + index * if (centered) 2 else 1, item) }
            if (visible.isEmpty()) contents.setItem(22, entry(Items.PAPER, messages.text("menu.no_entries")) {}.stack)
            if (page > 0) put(45, entry(Items.ARROW, messages.text("menu.previous")) { page--; render() })
            if (back != null) put(48, entry(Items.BARRIER, messages.text("menu.back")) { back.invoke() })
            if (lastPage > 0) contents.setItem(49, entry(Items.BOOK, messages.text("menu.page", page + 1, lastPage + 1)) {}.stack)
            if (page < lastPage) put(53, entry(Items.ARROW, messages.text("menu.next")) { page++; render() })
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
