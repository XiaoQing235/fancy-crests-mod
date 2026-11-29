package dev.fancycrests.gui

import dev.fancycrests.core.CoreServices
import dev.fancycrests.core.selection.SelectionResult
import java.util.concurrent.atomic.AtomicBoolean
import dev.fancycrests.i18n.messages
import dev.fancycrests.i18n.selectionRejection
import net.minecraft.ChatFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.network.chat.Component
import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.MenuProvider
import net.minecraft.world.entity.player.Inventory
import net.minecraft.world.entity.player.Player
import net.minecraft.world.inventory.AbstractContainerMenu
import net.minecraft.world.inventory.AnvilMenu
import net.minecraft.world.inventory.ContainerInput
import net.minecraft.world.inventory.ContainerLevelAccess
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemLore

/** Vanilla anvil text input with display-only items; no item or experience is consumed. */
internal class TextInputMenu(
    containerId: Int,
    inventory: Inventory,
    private val viewer: ServerPlayer,
    private val submit: (String, (Boolean) -> Unit) -> Unit,
    private val reopen: () -> Unit,
) : AnvilMenu(containerId, inventory, ContainerLevelAccess.NULL) {
    private var input = ""
    private val submitting = AtomicBoolean(false)

    init {
        val prompt = ItemStack(Items.NAME_TAG)
        prompt.set(DataComponents.CUSTOM_NAME, withoutItalic(Component.empty()))
        inputSlots.setItem(INPUT_SLOT, prompt)
    }

    override fun stillValid(player: Player): Boolean = player.uuid == viewer.uuid

    override fun setItemName(name: String): Boolean {
        if (name.length > MAX_NAME_LENGTH || name == input) return false
        input = name
        createResult()
        return true
    }

    override fun createResult() {
        val confirm = ItemStack(Items.NAME_TAG)
        confirm.set(DataComponents.CUSTOM_NAME, withoutItalic(Component.literal(viewer.messages.text("menu.confirm")).withStyle(ChatFormatting.GREEN)))
        confirm.set(
            DataComponents.LORE,
            ItemLore(listOf(withoutItalic(Component.literal(input).withStyle(ChatFormatting.GRAY)))),
        )
        resultSlots.setItem(0, confirm)
        broadcastChanges()
    }

    override fun clicked(slotIndex: Int, button: Int, action: ContainerInput, player: Player) {
        if (player.uuid != viewer.uuid || slotIndex != RESULT_SLOT || action != ContainerInput.PICKUP || button !in 0..1) return
        if (!submitting.compareAndSet(false, true)) return
        submit(input) { success ->
            try {
                if (success && viewer.containerMenu === this) {
                    reopen()
                }
            } finally {
                submitting.set(false)
                if (viewer.containerMenu === this) broadcastChanges()
            }
        }
    }

    override fun quickMoveStack(player: Player, index: Int): ItemStack = ItemStack.EMPTY

    override fun removed(player: Player) {
        inputSlots.clearContent()
        resultSlots.clearContent()
        super.removed(player)
    }

    companion object {
        fun open(
            viewer: ServerPlayer,
            title: String,
            submit: (String, (Boolean) -> Unit) -> Unit,
            reopen: () -> Unit,
        ): Boolean {
            return viewer.openMenu(object : MenuProvider {
                override fun getDisplayName(): Component = Component.literal(title)

                override fun createMenu(containerId: Int, inventory: Inventory, player: Player): AbstractContainerMenu =
                    TextInputMenu(containerId, inventory, viewer, submit, reopen)
            }).isPresent
        }
    }
}

internal fun openNicknameInput(viewer: ServerPlayer, core: CoreServices, target: TitleMenuTarget) {
    val title = if (target.inspected) viewer.messages.text("menu.target_nickname", target.name) else viewer.messages.text("menu.enter_nickname_title")
    TextInputMenu.open(viewer, title, { nickname, done ->
        if (!TitleMenuService.canOpen(viewer, core, target)) {
            done(false)
        } else {
            core.selectionService.setCustomNickname(target.uuid, nickname, target.changeReason) { result ->
                sendNicknameResult(viewer, result, nickname)
                done(result is SelectionResult.Success)
            }
        }
    }) { TitleMenuService.open(viewer, core, target, TitleMenuPage.NICKNAME) }
}

internal fun sendNicknameResult(player: ServerPlayer, result: SelectionResult, nickname: String?) {
    val text = when (result) {
        is SelectionResult.Success -> if (nickname == null) player.messages.text("common.nickname_reset") else player.messages.text("common.nickname_set", nickname)
        is SelectionResult.Rejected -> player.messages.selectionRejection(result)
        SelectionResult.Conflict -> player.messages.text("common.conflict")
        is SelectionResult.StorageFailure -> player.messages.text("common.storage", result.message)
        SelectionResult.Cancelled -> player.messages.text("common.cancelled")
    }
    player.sendSystemMessage(Component.literal(text).withStyle(if (result is SelectionResult.Success) ChatFormatting.GREEN else ChatFormatting.RED))
}
