package dev.fancycrests.core.refresh

import dev.fancycrests.api.PlayerTitleState
import dev.fancycrests.core.ServerAdapter
import dev.fancycrests.core.TestFixtures
import dev.fancycrests.core.catalog.CatalogService
import dev.fancycrests.core.config.ChannelsConfig
import dev.fancycrests.core.config.EquipmentConfig
import dev.fancycrests.core.config.FancyCrestsConfig
import dev.fancycrests.core.config.PermissionsConfig
import dev.fancycrests.core.config.NamedConditionConfig
import dev.fancycrests.core.config.NametagLineConfig
import dev.fancycrests.core.config.TemplateSegment
import dev.fancycrests.core.config.TemplateSegmentType
import dev.fancycrests.core.permission.PermissionManager
import dev.fancycrests.core.resolve.SnapshotPublisher
import dev.fancycrests.core.resolve.SnapshotResolver
import java.util.UUID
import net.minecraft.network.chat.Component
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** A dimension change refreshes and clears conditional line content. */
class RefreshSchedulerDimensionClearTest {

    private val mover = UUID.randomUUID()
    private val bystander = UUID.randomUUID()

    /** Manual-tick adapter with per-player dimensions. */
    private class DimensionAdapter(
        val players: List<UUID>,
        val dimensions: MutableMap<UUID, String?>,
    ) : ServerAdapter {
        var handler: (() -> Unit)? = null
        private var ticks = 0L

        override fun execute(runnable: Runnable) = runnable.run()
        override fun currentTick(): Long = ticks++
        override fun onlinePlayerUuids(): List<UUID> = players
        override fun profileName(uuid: UUID): String? = "Player-$uuid"
        override fun playerNameExact(name: String): UUID? = null
        override fun operatorLevel(uuid: UUID): Int = 0
        override fun isOperator(uuid: UUID): Boolean = false
        override fun dimensionKey(uuid: UUID): String? = dimensions[uuid]
        override fun knownPlayerNames(): Map<String, UUID> = emptyMap()
        override fun sendSystemMessage(uuid: UUID, message: Component) = Unit
        override fun broadcastTabListDisplayName(uuid: UUID, displayName: Component?) = Unit
        override fun registerEndTickHandler(handler: () -> Unit): AutoCloseable {
            this.handler = handler
            return AutoCloseable { this.handler = null }
        }

        fun tick() {
            handler?.invoke() ?: error("no tick handler registered")
        }
    }

    private val dimensions = mutableMapOf<UUID, String?>(
        mover to "minecraft:the_nether",
        bystander to "minecraft:overworld",
    )
    private val adapter = DimensionAdapter(listOf(mover, bystander), dimensions)

    /** A dynamic nether-only rule (placeholder template → scheduled refresh). */
    private fun config(): FancyCrestsConfig = FancyCrestsConfig(
        channels = ChannelsConfig(headRender = true, chat = false, tabList = false, placeholdersExport = false),
        equipment = EquipmentConfig(3, 3),
        nickname = TestFixtures.config().nickname,
        permissions = PermissionsConfig(emptyMap()),
        displayTemplate = listOf(TemplateSegment(TemplateSegmentType.NAME, " ", null)),
        conditions = mapOf("nether" to NamedConditionConfig(
            listOf("%player:dimension%=minecraft:the_nether"), false, "Nether", "",
        )),
        nametagLines = listOf(NametagLineConfig("%condition:nether%", false, 20, false)),
        render = TestFixtures.config().render,
        titles = emptyList(),
    )

    private lateinit var scheduler: RefreshScheduler

    private fun create(): SnapshotPublisher {
        val config = config()
        val catalog = CatalogService(config.toTitleDefinitions())
        val permissions = PermissionManager(adapter)
        val resolver = SnapshotResolver(catalog, { config }, TemplateEngine(PlaceholderServiceImpl(), conditions = { config.conditions }, playerDimension = adapter::dimensionKey))
        val publisher = SnapshotPublisher(resolver, adapter, { config }, { null })
        scheduler = RefreshScheduler(
            adapter = adapter,
            configProvider = { config },
            stateOf = { uuid -> PlayerTitleState(uuid, emptyList(), emptyList(), null, 0) },
            publisher = publisher,
        )
        scheduler.rebuild()
        return publisher
    }

    @AfterTest
    fun tearDown() {
        if (this::scheduler.isInitialized) scheduler.stop()
    }

    @Test
    fun `leaving the dimension clears the conditional line on the next refresh`() {
        val publisher = create()

        // In the nether the rule matches: the first cycle publishes it.
        repeat(25) { adapter.tick() }
        val netherSnapshot = publisher.latestView(mover)?.snapshot
        assertNotNull(netherSnapshot, "the matching rule must be published")
        assertEquals("Nether", netherSnapshot.headLines.single().text.string)

        // Dimension switch to a world no rule covers.
        dimensions[mover] = "minecraft:overworld"
        repeat(25) { adapter.tick() }

        val cleared = publisher.latestView(mover)?.snapshot
        assertNotNull(cleared, "the player keeps a published view")
        assertEquals("", cleared.headLines.single().text.string)
    }

    @Test
    fun `a nonmatching condition publishes an empty line`() {
        val publisher = create()
        repeat(50) { adapter.tick() }
        assertEquals("", publisher.latestView(bystander)?.snapshot?.headLines?.single()?.text?.string)
    }
}
