package dev.fancycrests.render

import dev.fancycrests.api.RenderOffset
import dev.fancycrests.api.RenderSettings
import dev.fancycrests.api.HeadLine
import dev.fancycrests.mixin.BillboardConstraintsAccessor
import dev.fancycrests.mixin.DisplayAccessor
import dev.fancycrests.mixin.TextDisplayAccessor
import net.minecraft.network.chat.Component
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.util.Brightness
import net.minecraft.world.entity.Display
import org.joml.Vector3f

/** Visual defaults for each nametag line. */
internal object LabelStyles {
    const val PLATE_NORMAL_ARGB: Int = 0x40000000
    const val PLATE_SNEAK_ARGB: Int = 0x26000000
    val FULL_BRIGHTNESS: Int = Brightness.FULL_BRIGHT.pack()
    const val TEXT_OPAQUE: Byte = -1
    const val TEXT_SNEAK: Byte = 0x4D
    const val FLAG_SEE_THROUGH: Byte = Display.TextDisplay.FLAG_SEE_THROUGH
    const val FLAG_NONE: Byte = 0
}

/**
 * Builds the metadata values for virtual text_display entities from the
 * private accessor mixins. Every value list produced here is a fresh list of
 * freshly created DataValues; shared snapshot components are reused
 * read-only.
 */
internal object DisplayMetadata {

    /** Wire byte of billboard=center, read through the invoker (not hardcoded). */
    val BILLBOARD_CENTER: Byte =
        (Display.BillboardConstraints.CENTER as BillboardConstraintsAccessor).fancycrestsGetId()

    fun translationValue(offset: RenderOffset): SynchedEntityData.DataValue<*> =
        SynchedEntityData.DataValue.create(
            DisplayAccessor.fancycrestsTranslationId(),
            Vector3f(offset.x.toFloat(), offset.y.toFloat(), offset.z.toFloat()),
        )

    fun billboardValue(): SynchedEntityData.DataValue<*> =
        SynchedEntityData.DataValue.create(DisplayAccessor.fancycrestsBillboardId(), BILLBOARD_CENTER)

    fun viewRangeValue(blocks: Double): SynchedEntityData.DataValue<*> =
        SynchedEntityData.DataValue.create(
            DisplayAccessor.fancycrestsViewRangeId(),
            ViewRanges.blocksToViewRange(blocks),
        )

    fun brightnessValue(): SynchedEntityData.DataValue<*> =
        SynchedEntityData.DataValue.create(DisplayAccessor.fancycrestsBrightnessOverrideId(), LabelStyles.FULL_BRIGHTNESS)

    fun textValue(text: Component): SynchedEntityData.DataValue<*> =
        SynchedEntityData.DataValue.create(TextDisplayAccessor.fancycrestsTextId(), text)

    fun plateValue(argb: Int): SynchedEntityData.DataValue<*> =
        SynchedEntityData.DataValue.create(TextDisplayAccessor.fancycrestsBackgroundColorId(), argb)

    fun textOpacityValue(opacity: Byte): SynchedEntityData.DataValue<*> =
        SynchedEntityData.DataValue.create(TextDisplayAccessor.fancycrestsTextOpacityId(), opacity)

    fun flagsValue(flags: Byte): SynchedEntityData.DataValue<*> =
        SynchedEntityData.DataValue.create(TextDisplayAccessor.fancycrestsStyleFlagsId(), flags)

    fun lineValues(line: HeadLine, sneaking: Boolean, offset: RenderOffset, settings: RenderSettings): List<SynchedEntityData.DataValue<*>> =
        listOf(
            textValue(line.text),
            plateValue(if (sneaking) LabelStyles.PLATE_SNEAK_ARGB else LabelStyles.PLATE_NORMAL_ARGB),
            textOpacityValue(if (sneaking) LabelStyles.TEXT_SNEAK else LabelStyles.TEXT_OPAQUE),
            flagsValue(if (line.seeThrough) LabelStyles.FLAG_SEE_THROUGH else LabelStyles.FLAG_NONE),
            billboardValue(), translationValue(offset), viewRangeValue(settings.renderDistance.blocks), brightnessValue(),
        )

}
