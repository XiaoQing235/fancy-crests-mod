package dev.fancycrests.gui

import dev.fancycrests.api.PlayerTitleState
import dev.fancycrests.api.TitleDefinition
import dev.fancycrests.api.TitleSlot
import dev.fancycrests.core.selection.Eligibility
import dev.fancycrests.i18n.Messages
import net.minecraft.ChatFormatting
import net.minecraft.core.component.DataComponents
import net.minecraft.core.registries.BuiltInRegistries
import net.minecraft.network.chat.Component
import net.minecraft.network.chat.MutableComponent
import net.minecraft.resources.Identifier
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.Items
import net.minecraft.world.item.component.ItemLore

/** Remove inherited and explicitly configured italic styles from GUI text only. */
internal fun withoutItalic(component: Component): MutableComponent =
    component.plainCopy().setStyle(component.style.withItalic(false)).also { copy ->
        component.siblings.forEach { copy.append(withoutItalic(it)) }
    }

internal data class TitleItemText(val name: Component, val lore: List<Component>)

internal fun titleItem(
    definition: TitleDefinition,
    state: PlayerTitleState,
    eligibility: Eligibility,
    slotLimit: Int,
    messages: Messages = Messages.ENGLISH,
): ItemStack {
    val equipped = when (definition.slot) {
        TitleSlot.PREFIX -> state.prefixes
        TitleSlot.SUFFIX -> state.suffixes
    }
    val index = equipped.indexOf(definition.id)
    val item = definition.iconItem
        ?.let { Identifier.tryParse(it) }
        ?.let { BuiltInRegistries.ITEM.getOptional(it).orElse(null) }
        ?: Items.NAME_TAG
    val stack = ItemStack(item)
    stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, index >= 0)
    val text = titleItemText(definition, state, eligibility, slotLimit, messages)
    stack.set(DataComponents.CUSTOM_NAME, text.name)
    stack.set(DataComponents.LORE, ItemLore(text.lore))
    return stack
}

internal fun titleItemText(
    definition: TitleDefinition,
    state: PlayerTitleState,
    eligibility: Eligibility,
    slotLimit: Int,
    messages: Messages = Messages.ENGLISH,
): TitleItemText {
    val equipped = when (definition.slot) {
        TitleSlot.PREFIX -> state.prefixes
        TitleSlot.SUFFIX -> state.suffixes
    }
    val index = equipped.indexOf(definition.id)
    val locked = eligibility == Eligibility.NotEligible
    val slotName = messages.text(if (definition.slot == TitleSlot.PREFIX) "menu.slot_prefix" else "menu.slot_suffix")
    val name = withoutItalic(definition.displayName)
    if (locked) name.withStyle(ChatFormatting.GRAY)
    if (index >= 0) name.append(Component.literal(messages.text("menu.equipped", index + 1)).withStyle(ChatFormatting.GOLD))

    val lore = mutableListOf<Component>()
    lore += Component.literal(messages.text("menu.preview_value")).withStyle(ChatFormatting.GRAY).append(definition.text.copy())
    lore += Component.literal(
        messages.text("menu.slot", slotName.lowercase(java.util.Locale.ROOT)) +
            definition.category?.let { messages.text("menu.category", it) }.orEmpty(),
    ).withStyle(ChatFormatting.DARK_GRAY)
    lore += when {
        index >= 0 -> Component.literal(messages.text("menu.unequip")).withStyle(ChatFormatting.RED)
        locked -> Component.literal(
            if (definition.permission != null) {
                messages.text("menu.locked_permission", definition.permission)
            } else {
                messages.text("menu.locked")
            },
        ).withStyle(ChatFormatting.RED)
        equipped.size >= slotLimit -> Component.literal(messages.text("menu.slot_full", slotName)).withStyle(ChatFormatting.RED)
        else -> Component.literal(messages.text("menu.equip")).withStyle(ChatFormatting.GREEN)
    }
    return TitleItemText(withoutItalic(name), lore.map(::withoutItalic))
}
