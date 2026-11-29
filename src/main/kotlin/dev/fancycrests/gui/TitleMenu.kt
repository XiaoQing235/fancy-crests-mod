package dev.fancycrests.gui

import dev.fancycrests.api.Permissions
import dev.fancycrests.api.PermissionVerdict
import dev.fancycrests.api.TitleDefinition
import dev.fancycrests.api.TitleId
import dev.fancycrests.api.TitleSlot
import dev.fancycrests.core.CoreServices
import dev.fancycrests.core.selection.Eligibility
import dev.fancycrests.core.selection.RejectionReason
import dev.fancycrests.core.selection.SelectionResult
import dev.fancycrests.core.selection.UnequipTarget
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import dev.fancycrests.i18n.messages
import net.minecraft.ChatFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.SimpleContainer
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.ChestMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.MenuType
import net.minecraft.world.inventory.Slot
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemLore
import net.minecraft.world.item.component.TooltipDisplay

/** One clickable menu entry. */
private sealed interface MenuAction {
    /** Equip or unequip the title in [slot] (direction decided from live state). */
    data class ToggleTitle(val titleId: TitleId, val slot: TitleSlot) : MenuAction

    data object PreviousPage : MenuAction

    data object NextPage : MenuAction

    data class OpenPage(val page: TitleMenuPage) : MenuAction

    data object EditNickname : MenuAction

    data object ResetNickname : MenuAction

    data object ToggleOwnNametag : MenuAction
    data object Back : MenuAction

    data class SelectNickname(val text: String) : MenuAction
}

internal enum class TitleMenuPage(val labelKey: String, val slot: TitleSlot?) {
    PREFIX("menu.prefixes", TitleSlot.PREFIX),
    SUFFIX("menu.suffixes", TitleSlot.SUFFIX),
    NICKNAME("menu.nickname", null),
}

/** Identity of the world the menu was built from; mismatch rejects clicks. */
private data class MenuVersion(val catalog: Long, val config: Long, val revision: Long)

/**
 * Server-side chest menu for one title slot or the nickname page.
 *
 * Security model:
 *  - the menu is display-only; no authorization is carried in item names,
 *    NBT or slot numbers — every click re-derives the action from the live
 *    catalog/selection state server-side;
 *  - every click re-checks the catalog version, config version and the
 *    player's state revision captured when the menu was (re)rendered; any
 *    mismatch rejects the click and re-renders from live data ("已过期 → 刷新");
 *  - equip/unequip go exclusively through SelectionService (same serialized
 *    per-player pipeline as commands — the menu is never a second door into
 *    permissions);
 *  - a per-menu debounce flag ignores clicks while a selection operation is
 *    still in flight, so double clicks, rapid clicking and duplicate requests
 *    cannot double-apply (SelectionService's serial queue guarantees
 *    idempotent sequencing on top).
 *
 * The middle four rows contain the current page; the top row switches menus
 * and the bottom row navigates the current title list.
 */
class TitleMenu private constructor(
    containerId: Int,
    playerInventory: Inventory,
    private val viewer: ServerPlayer,
    private val core: CoreServices,
    private val target: TitleMenuTarget,
    private var menuPage: TitleMenuPage,
    private val backing: SimpleContainer,
) : ChestMenu(MenuType.GENERIC_9x6, containerId, playerInventory, backing, ROWS) {

    internal constructor(
        containerId: Int,
        playerInventory: Inventory,
        viewer: ServerPlayer,
        core: CoreServices,
        target: TitleMenuTarget,
        menuPage: TitleMenuPage,
    ) : this(containerId, playerInventory, viewer, core, target, menuPage, SimpleContainer(ROWS * 9))

    private val messages get() = viewer.messages
    private val viewerUuid: UUID = viewer.gameProfile.id()

    /** Currently displayed page (0-based). */
    private var page = 0

    /** Version the current rendering is based on. */
    private var renderedVersion: MenuVersion = captureVersion()

    /** True while a selection operation for this menu is in flight. */
    private val clickInFlight = AtomicBoolean(false)

    /** Slot index -> action for the current page. Main thread only. */
    private val actions = HashMap<Int, MenuAction>()

    init {
        renderPage()
    }

    // ------------------------------------------------------------------
    // Vanilla container plumbing
    // ------------------------------------------------------------------

    /** No backing block entity: the menu is valid as long as the viewer is around. */
    override fun stillValid(player: Player): Boolean = player.uuid == viewerUuid

    /** Display items never move. */
    override fun quickMoveStack(player: Player, index: Int): ItemStack = ItemStack.EMPTY

    override fun canTakeItemForPickAll(stack: ItemStack, slot: Slot): Boolean =
        slot.container !== backing && super.canTakeItemForPickAll(stack, slot)

    override fun canDragTo(slot: Slot): Boolean = slot.container !== backing && super.canDragTo(slot)

    override fun clicked(slotIndex: Int, button: Int, input: ContainerInput, player: Player) {
        if (slotIndex in 0 until ROWS * 9) {
            // Consume every click in the menu area: items are display-only.
            onMenuClick(slotIndex)
            return
        }
        if (input == ContainerInput.QUICK_MOVE) return
        super.clicked(slotIndex, button, input, player)
    }

    // ------------------------------------------------------------------
    // Click handling (main thread)
    // ------------------------------------------------------------------

    private fun onMenuClick(slot: Int) {
        val action = actions[slot] ?: return
        if (!TitleMenuService.canOpen(viewer, core, target)) return
        when (action) {
            MenuAction.PreviousPage -> {
                if (page > 0) {
                    page -= 1
                    renderPage()
                }
            }
            MenuAction.NextPage -> {
                if (page < pageCount() - 1) {
                    page += 1
                    renderPage()
                }
            }
            is MenuAction.OpenPage -> {
                menuPage = action.page
                page = 0
                renderPage()
            }
            MenuAction.EditNickname -> openNicknameInput()
            MenuAction.ResetNickname -> resetNickname()
            MenuAction.ToggleOwnNametag -> toggleOwnNametag()
            MenuAction.Back -> target.back?.invoke()
            is MenuAction.SelectNickname -> selectNickname(action.text)
            is MenuAction.ToggleTitle -> handleToggle(action)
        }
    }

    private fun handleToggle(action: MenuAction.ToggleTitle) {
        // Debounce: one in-flight selection operation per menu.
        if (!clickInFlight.compareAndSet(false, true)) return

        // Staleness gate: catalog, config or player state changed since the
        // page was rendered -> reject and re-render from live data.
        if (captureVersion() != renderedVersion) {
            clickInFlight.set(false)
            renderPage()
            viewer.sendSystemMessage(
                Component.literal(messages.text("menu.refresh_catalog"))
                    .withStyle(ChatFormatting.YELLOW),
            )
            return
        }

        val state = core.selectionService.stateOf(target.uuid)
        val equipped = when (action.slot) {
            TitleSlot.PREFIX -> state.prefixes
            TitleSlot.SUFFIX -> state.suffixes
        }
        val alreadyEquipped = action.titleId in equipped
        val titleName = core.catalogService.get(action.titleId)?.displayName?.string ?: action.titleId.value
        val callback: (SelectionResult) -> Unit = { result ->
            try {
                when (result) {
                    is SelectionResult.Success -> Unit // state change already re-rendered below
                    is SelectionResult.Rejected ->
                        viewer.sendSystemMessage(
                            Component.literal(rejectionText(result, titleName)).withStyle(ChatFormatting.RED),
                        )
                    SelectionResult.Conflict ->
                        viewer.sendSystemMessage(
                            Component.literal(messages.text("common.conflict"))
                                .withStyle(ChatFormatting.RED),
                        )
                    is SelectionResult.StorageFailure ->
                        viewer.sendSystemMessage(
                            Component.literal(messages.text("common.storage", result.message))
                                .withStyle(ChatFormatting.RED),
                        )
                    SelectionResult.Cancelled ->
                        viewer.sendSystemMessage(
                            Component.literal(messages.text("common.cancelled")).withStyle(ChatFormatting.RED),
                        )
                }
            } finally {
                // Release the debounce flag BEFORE re-rendering: renderPage
                // touches live server state and can throw, and a stuck flag
                // would swallow every future click (same ordering as the
                // staleness path above).
                clickInFlight.set(false)
                refreshOpenPage()
            }
        }
        if (alreadyEquipped) {
            core.selectionService.unequip(
                target.uuid,
                action.slot,
                UnequipTarget.One(action.titleId),
                target.changeReason,
                callback,
            )
        } else {
            // The menu lists titles per slot, so the action's slot is the
            // natural expectation; a catalog swap mid-session cannot equip a
            // title into the wrong slot unnoticed (SLOT_MISMATCH instead).
            core.selectionService.equip(
                target.uuid,
                action.titleId,
                target.changeReason,
                expectedSlot = action.slot,
                callback = callback,
            )
        }
    }

    // ------------------------------------------------------------------
    // Rendering
    // ------------------------------------------------------------------

    private fun captureVersion() = MenuVersion(
        catalog = core.catalogService.version,
        config = core.configService.version,
        revision = core.selectionService.stateOf(target.uuid).revision,
    )

    private fun refreshOpenPage() {
        val menu = viewer.containerMenu as? TitleMenu ?: return
        if (menu.target.uuid == target.uuid) menu.renderPage()
    }

    private fun visibleTitles(): List<TitleDefinition> =
        titlesForPage(core.catalogService.all(), menuPage).filter {
            core.selectionService.isEligible(target.uuid, it.id) != Eligibility.NotEligible
        }

    private fun pageCount(titleCount: Int = visibleTitles().size): Int {
        val size = if (menuPage == TitleMenuPage.NICKNAME) core.configService.current.nickname.presets.size else titleCount
        return maxOf(1, (size + PAGE_SIZE - 1) / PAGE_SIZE)
    }

    private fun renderPage() {
        renderedVersion = captureVersion()
        val definitions = visibleTitles()
        val pages = pageCount(definitions.size)
        if (page > pages - 1) page = pages - 1
        if (page < 0) page = 0

        val state = core.selectionService.stateOf(target.uuid)
        actions.clear()
        val border = ItemStack(Items.STAINED_GLASS_PANE.gray()).apply {
            set(DataComponents.TOOLTIP_DISPLAY, TooltipDisplay(true, TooltipDisplay.DEFAULT.hiddenComponents()))
        }
        for (index in 0 until ROWS * 9) {
            val isBorder = index < 9 || index >= (ROWS - 1) * 9
            backing.setItem(index, if (isBorder) border.copy() else ItemStack.EMPTY)
        }
        for ((index, definition) in entriesOnPage(definitions, page).withIndex()) {
            val limit = when (definition.slot) {
                TitleSlot.PREFIX -> core.configService.current.equipment.maxPrefixes
                TitleSlot.SUFFIX -> core.configService.current.equipment.maxSuffixes
            }
            val slot = 9 + index
            backing.setItem(slot, titleItem(definition, state, core.selectionService.isEligible(target.uuid, definition.id), limit, messages))
            actions[slot] = MenuAction.ToggleTitle(definition.id, definition.slot)
        }

        if (menuPage == TitleMenuPage.NICKNAME) {
            renderNicknamePage(state)
            if (core.configService.current.nickname.presets.isEmpty()) {
                backing.setItem(22, ControlItem(Items.PAPER, messages.text("menu.no_presets"), true))
            }
        } else if (definitions.isEmpty()) {
            backing.setItem(22, ControlItem(Items.PAPER, messages.text("menu.no_titles", messages.text(menuPage.labelKey).lowercase(java.util.Locale.ROOT)), true))
        }

        val ownVisible = core.ownNametagVisible(target.uuid)
        backing.setItem(8, ControlItem(Items.ENDER_EYE, messages.text("menu.own_nametag"), true).copyLore { lore ->
            lore += Component.literal(if (ownVisible) messages.text("menu.visible") else messages.text("menu.hidden"))
                .withStyle(if (ownVisible) ChatFormatting.GREEN else ChatFormatting.RED)
            lore += Component.literal(messages.text("menu.change")).withStyle(ChatFormatting.GRAY)
        })
        actions[8] = MenuAction.ToggleOwnNametag

        val config = core.configService.current
        val preview = core.snapshotResolver.resolveFor(
            config.channels.headRenderTemplate, state, target.name,
            includeHeadLines = true, headLineLimit = config.nametagPreviewLines,
        )
        backing.setItem(0, ControlItem(Items.PLAYER_HEAD, messages.text("menu.preview", target.name), true).apply {
            set(DataComponents.PROFILE, target.profile)
        }.copyLore { lore ->
            lore += Component.literal(messages.text("menu.display_name")).withStyle(ChatFormatting.GRAY).append(preview.displayName.copy())
            for (line in preview.headLines) lore += line.text.copy()
        })

        if (page > 0) {
            backing.setItem(45, ControlItem(Items.ARROW, messages.text("menu.previous"), true))
            actions[45] = MenuAction.PreviousPage
        }
        if (pages > 1) backing.setItem(49, ControlItem(Items.BOOK, messages.text("menu.page", page + 1, pages), true))
        if (page < pages - 1) {
            backing.setItem(53, ControlItem(Items.ARROW, messages.text("menu.next"), true))
            actions[53] = MenuAction.NextPage
        }
        if (target.back != null) {
            backing.setItem(52, ControlItem(Items.BARRIER, messages.text("menu.back_player"), true))
            actions[52] = MenuAction.Back
        }

        val navigation = listOf(
            Triple(3, TitleMenuPage.PREFIX, Items.GOLD_INGOT),
            Triple(4, TitleMenuPage.SUFFIX, Items.DIAMOND),
            Triple(5, TitleMenuPage.NICKNAME, Items.NAME_TAG),
        )
        for ((index, destination, item) in navigation) {
            val active = destination == menuPage
            backing.setItem(index, ControlItem(item, messages.text(destination.labelKey), true, selected = active).copyLore { lore ->
                when (destination) {
                    TitleMenuPage.PREFIX -> lore += Component.literal(
                        messages.text("menu.equipped_count", state.prefixes.size, config.equipment.maxPrefixes),
                    ).withStyle(ChatFormatting.GRAY)
                    TitleMenuPage.SUFFIX -> lore += Component.literal(
                        messages.text("menu.equipped_count", state.suffixes.size, config.equipment.maxSuffixes),
                    ).withStyle(ChatFormatting.GRAY)
                    TitleMenuPage.NICKNAME -> lore += Component.literal(state.nickname ?: messages.text("menu.profile_name"))
                        .withStyle(ChatFormatting.GRAY)
                }
                if (!active) lore += Component.literal(messages.text("menu.open")).withStyle(ChatFormatting.GREEN)
            })
            if (destination != menuPage) actions[index] = MenuAction.OpenPage(destination)
        }
        broadcastChanges()
    }

    private fun renderNicknamePage(state: dev.fancycrests.api.PlayerTitleState) {
        val nicknameConfig = core.configService.current.nickname
        for ((index, text) in entriesOnPage(nicknameConfig.presets, page).withIndex()) {
            val selected = state.nickname == text
            val slot = 9 + index
            backing.setItem(slot, nicknamePresetItem(text, selected, nicknameConfig.allowSet, messages))
            if (selected) actions[slot] = MenuAction.ResetNickname
            else if (nicknameConfig.allowSet) actions[slot] = MenuAction.SelectNickname(text)
        }

        val permitted = core.permissionManager.check(target.uuid, Permissions.NICKNAME_SET) == PermissionVerdict.ALLOW
        val canEdit = permitted && nicknameConfig.allowSet
        val canReset = state.nickname != null
        backing.setItem(46, ControlItem(Items.NAME_TAG, messages.text("menu.custom_nickname"), canEdit).copyLore { lore ->
            lore += Component.literal(messages.text("menu.current", state.nickname ?: messages.text("menu.profile_name"))).withStyle(ChatFormatting.GRAY)
            lore += Component.literal(
                when {
                    !permitted -> if (target.inspected) messages.text("menu.target_nickname_denied", target.name)
                        else messages.text("menu.nickname_denied")
                    !nicknameConfig.allowSet -> messages.text("menu.nickname_disabled")
                    else -> messages.text("menu.enter_nickname")
                },
            ).withStyle(if (canEdit) ChatFormatting.GREEN else ChatFormatting.RED)
            if (!target.inspected && canEdit && nicknameConfig.maxLength > net.minecraft.world.inventory.AnvilMenu.MAX_NAME_LENGTH) {
                lore += Component.literal(messages.text("menu.long_nickname")).withStyle(ChatFormatting.GRAY)
            }
        })
        if (canEdit) actions[46] = MenuAction.EditNickname

        backing.setItem(47, ControlItem(Items.BARRIER, messages.text("menu.reset_nickname"), canReset).copyLore { lore ->
            lore += Component.literal(
                if (canReset) messages.text("menu.reset_nickname_hint") else messages.text("menu.no_nickname"),
            ).withStyle(if (canReset) ChatFormatting.RED else ChatFormatting.GRAY)
        })
        if (canReset) actions[47] = MenuAction.ResetNickname
    }

    private fun toggleOwnNametag() {
        if (!clickInFlight.compareAndSet(false, true)) return
        core.setOwnNametagVisible(target.uuid, !core.ownNametagVisible(target.uuid)) { error ->
            if (error != null) viewer.sendSystemMessage(
                Component.literal(messages.text("common.nametag_error", error.message)).withStyle(ChatFormatting.RED),
            )
            clickInFlight.set(false)
            refreshOpenPage()
        }
    }

    private fun openNicknameInput() {
        if (!nicknameAllowed(requireEnabled = true, requireCustom = true)) return
        openNicknameInput(viewer, core, target)
    }

    private fun selectNickname(text: String) {
        if (!clickInFlight.compareAndSet(false, true)) return
        if (!nicknameAllowed(requireEnabled = true, requireCustom = false)) {
            clickInFlight.set(false)
            return
        }
        core.selectionService.selectNicknamePreset(target.uuid, text, target.changeReason) { result ->
            try {
                sendNicknameResult(viewer, result, text)
            } finally {
                clickInFlight.set(false)
                refreshOpenPage()
            }
        }
    }

    private fun resetNickname() {
        if (!clickInFlight.compareAndSet(false, true)) return
        if (!nicknameAllowed(requireEnabled = false, requireCustom = false)) {
            clickInFlight.set(false)
            return
        }
        core.selectionService.setNickname(target.uuid, null, target.changeReason) { result ->
            try {
                sendNicknameResult(viewer, result, null)
            } finally {
                clickInFlight.set(false)
                refreshOpenPage()
            }
        }
    }

    private fun nicknameAllowed(requireEnabled: Boolean, requireCustom: Boolean): Boolean {
        if (captureVersion() != renderedVersion) {
            renderPage()
            viewer.sendSystemMessage(Component.literal(messages.text("menu.refresh")).withStyle(ChatFormatting.YELLOW))
            return false
        }
        if (requireCustom && core.permissionManager.check(target.uuid, Permissions.NICKNAME_SET) != PermissionVerdict.ALLOW) {
            viewer.sendSystemMessage(
                Component.literal(messages.text("menu.target_nickname_required", target.name)).withStyle(ChatFormatting.RED),
            )
            return false
        }
        if (requireEnabled && !core.configService.current.nickname.allowSet) {
            viewer.sendSystemMessage(Component.literal(messages.text("menu.nickname_disabled")).withStyle(ChatFormatting.RED))
            return false
        }
        return true
    }

    private fun rejectionText(rejection: SelectionResult.Rejected, titleName: String): String {
        val detail = rejection.detail?.let { ": $it" } ?: ""
        return when (rejection.reason) {
            RejectionReason.TITLE_NOT_FOUND -> "Unknown title '$titleName'$detail"
            RejectionReason.SLOT_MISMATCH -> "'$titleName' belongs to the other slot$detail"
            RejectionReason.ALREADY_EQUIPPED -> "'$titleName' is already equipped$detail"
            RejectionReason.LIMIT_REACHED -> "Equip limit reached$detail"
            RejectionReason.NOT_ELIGIBLE -> "'$titleName' is unavailable to ${target.name}$detail"
            RejectionReason.EVENT_CANCELLED -> "Cancelled by an event listener$detail"
            else -> "'$titleName' could not be changed$detail"
        }
    }

    companion object {
        const val ROWS = 6

        /** The first and last rows are reserved for navigation. */
        const val PAGE_SIZE = (ROWS - 2) * 9
    }
}

internal fun titlesForPage(definitions: Collection<TitleDefinition>, page: TitleMenuPage): List<TitleDefinition> =
    definitions.filter { it.slot == page.slot }

internal fun <T> entriesOnPage(entries: List<T>, page: Int): List<T> =
    entries.drop(page * TitleMenu.PAGE_SIZE).take(TitleMenu.PAGE_SIZE)

/** Builds one control-row item. */
private fun ControlItem(
    item: net.minecraft.world.item.Item,
    label: String,
    enabled: Boolean,
    selected: Boolean = false,
): ItemStack {
    val stack = ItemStack(item)
    val color = when {
        selected -> ChatFormatting.GOLD
        enabled -> ChatFormatting.WHITE
        else -> ChatFormatting.GRAY
    }
    stack.set(DataComponents.CUSTOM_NAME, withoutItalic(Component.literal(label).withStyle(color)))
    return stack
}

private inline fun ItemStack.copyLore(loreBuilder: (MutableList<Component>) -> Unit): ItemStack {
    val lore = mutableListOf<Component>()
    loreBuilder(lore)
    set(DataComponents.LORE, ItemLore(lore.map(::withoutItalic)))
    return this
}
