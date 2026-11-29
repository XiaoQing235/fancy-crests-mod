package dev.fancycrests.core

import java.util.UUID

/**
 * Core-side abstraction over the running Minecraft server.
 *
 * Core services never touch MinecraftServer directly; the integration layer
 * injects an implementation (see [MinecraftServerAdapter]) when the server
 * starts. Unit-level code can supply a fake implementation.
 *
 * All methods may be called from any thread unless noted otherwise.
 */
interface ServerAdapter {
    /**
     * Runs [runnable] on the server main thread. If the caller is already on
     * the main thread the runnable may be executed immediately.
     */
    fun execute(runnable: Runnable)

    /** Current server tick count (monotonic). */
    fun currentTick(): Long

    /** UUIDs of all online players. */
    fun onlinePlayerUuids(): List<UUID>

    /**
     * Current GameProfile name of the given player, or null when the player is
     * not online / unknown. Used as the fallback display name.
     */
    fun profileName(uuid: UUID): String?

    /** Resolve a provider token for an online player; null means unavailable. Main thread. */
    fun externalPlaceholder(token: String, uuid: UUID): net.minecraft.network.chat.Component? = null

    /**
     * Resolves an exact (case-insensitive) online player name to its UUID, or
     * null when no online player matches. Nicknames are never consulted.
     */
    fun playerNameExact(name: String): UUID?

    /**
     * Vanilla operator level of the player (0..4), 0 when unknown/offline.
     * Level 2 corresponds to PermissionLevel.GAMEMASTERS.
     */
    fun operatorLevel(uuid: UUID): Int

    /** Whether vanilla considers this player an operator, including singleplayer owners. */
    fun isOperator(uuid: UUID): Boolean

    /**
     * Dimension key of the player's current level (for example
     * "minecraft:the_nether"), or null when offline.
     */
    fun dimensionKey(uuid: UUID): String?

    /**
     * All player names currently known to the server, mapped from the
     * lowercase name to the UUID. Used by nickname collision checks ("must not
     * occupy another known player's real name").
     *
     * 26.2 limitation (verified with javap against minecraft-merged.jar):
     * this covers *online* players only. The vanilla name cache is reachable
     * (MinecraftServer.services().nameToIdCache(): UserNameToIdResolver), but
     * it has no public enumeration, and its only name-keyed read,
     * get(String), is neither read-only nor cheap: it removes expired entries
     * and, on a miss, performs a *blocking* Mojang API lookup — with offline
     * profile synthesis enabled it would even report every candidate
     * nickname as occupied. get(UUID) is local but UUID-keyed, which cannot
     * answer "does anyone own this name". A nickname can therefore be set to
     * the real name of a player who is offline at that moment. No reflection
     * is used to work around this.
     */
    fun knownPlayerNames(): Map<String, UUID>

    /**
     * Sends a system chat message to the online player [uuid]; a noop when
     * the player is offline. Any thread (dispatched to the main thread).
     */
    fun sendSystemMessage(uuid: UUID, message: net.minecraft.network.chat.Component)

    /** Builds a message using the recipient's current client language. */
    fun sendLocalizedMessage(uuid: UUID, message: (String?) -> net.minecraft.network.chat.Component) {
        sendSystemMessage(uuid, message(null))
    }

    /**
     * Broadcasts a tab-list display-name override for [uuid] to every online
     * client; `null` restores the default profile name. Main thread.
     */
    fun broadcastTabListDisplayName(uuid: UUID, displayName: net.minecraft.network.chat.Component?)

    /**
     * Registers a callback executed at the end of every server tick. The
     * returned handle removes the callback again when closed: the Fabric
     * event itself is hooked exactly once per process by [EndTickHandlerHub]
     * (audit II-5), so closing a handle neither leaks the handler closure
     * nor leaves a deactivated registration behind.
     */
    fun registerEndTickHandler(handler: () -> Unit): AutoCloseable
}

/**
 * Module-level END_SERVER_TICK registration (audit II-5): Fabric events
 * cannot unregister, so a per-call registration accumulated one handler per
 * [ServerAdapter.registerEndTickHandler] call across server start/stop
 * cycles. This hub hooks the event exactly once (on first use) and fans out
 * to the currently live handlers; closing a handle removes it from the fan-
 * out list for real.
 *
 * Handlers run on the server main thread; the copy-on-write list only
 * tolerates the rare registration/removal during service start/stop.
 */
private object EndTickHandlerHub {

    private val handlers = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    init {
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register { _ ->
            for (handler in handlers) handler()
        }
    }

    fun add(handler: () -> Unit): AutoCloseable {
        handlers.add(handler)
        return AutoCloseable { handlers.remove(handler) }
    }
}

/**
 * Production [ServerAdapter] over a live [net.minecraft.server.MinecraftServer].
 * Constructed by the integration layer inside ServerLifecycleEvents.SERVER_STARTED.
 */
class MinecraftServerAdapter(private val server: net.minecraft.server.MinecraftServer) : ServerAdapter {

    override fun execute(runnable: Runnable) {
        server.executeIfPossible(runnable)
    }

    override fun currentTick(): Long = server.tickCount.toLong()

    override fun onlinePlayerUuids(): List<UUID> =
        server.playerList.players.map { it.gameProfile.id() }

    override fun profileName(uuid: UUID): String? =
        server.playerList.getPlayer(uuid)?.gameProfile?.name()

    override fun externalPlaceholder(token: String, uuid: UUID): net.minecraft.network.chat.Component? {
        val player = server.playerList.getPlayer(uuid) ?: return null
        val loader = net.fabricmc.loader.api.FabricLoader.getInstance()
        if (loader.isModLoaded("placeholder-api")) {
            dev.fancycrests.adapter.placeholderapi.PlaceholderApiImport.resolve(player, token)?.let { return it }
        }
        if (loader.isModLoaded("luckperms")) {
            dev.fancycrests.adapter.luckperms.LuckPermsPlaceholders.resolve(uuid, token)?.let { return it }
        }
        return null
    }

    override fun playerNameExact(name: String): UUID? =
        server.playerList.getPlayerByName(name)?.gameProfile?.id()

    override fun operatorLevel(uuid: UUID): Int {
        val player = server.playerList.getPlayer(uuid) ?: return 0
        val permissions = player.permissions()
        return when {
            permissions == net.minecraft.server.permissions.PermissionSet.ALL_PERMISSIONS -> 4
            permissions is net.minecraft.server.permissions.LevelBasedPermissionSet ->
                permissions.level().id()
            else -> 0
        }
    }

    override fun isOperator(uuid: UUID): Boolean {
        val player = server.playerList.getPlayer(uuid)
        val owner = server.singleplayerProfile?.takeIf { it.id() == uuid }
        val name = player?.gameProfile?.name() ?: owner?.name() ?: ""
        return server.playerList.isOp(net.minecraft.server.players.NameAndId(uuid, name))
    }

    override fun dimensionKey(uuid: UUID): String? {
        val player = server.playerList.getPlayer(uuid) ?: return null
        return player.level().dimension().identifier().toString()
    }

    override fun knownPlayerNames(): Map<String, UUID> {
        // Online players only: the vanilla user cache
        // (MinecraftServer.services().nameToIdCache()) cannot supplement this
        // map — see the interface KDoc for the 26.2 evidence (no public
        // enumeration; get(String) mutates the cache and blocks on the Mojang
        // API for misses, synthesizing offline profiles on offline servers).
        val names = HashMap<String, UUID>()
        for (player in server.playerList.players) {
            val profile = player.gameProfile
            names[profile.name().lowercase()] = profile.id()
        }
        return names
    }

    override fun sendLocalizedMessage(uuid: UUID, message: (String?) -> net.minecraft.network.chat.Component) {
        execute {
            val player = server.playerList.getPlayer(uuid) ?: return@execute
            player.sendSystemMessage(message(player.clientInformation().language()))
        }
    }

    override fun sendSystemMessage(uuid: UUID, message: net.minecraft.network.chat.Component) {
        execute { server.playerList.getPlayer(uuid)?.sendSystemMessage(message) }
    }

    override fun broadcastTabListDisplayName(
        uuid: UUID,
        displayName: net.minecraft.network.chat.Component?,
    ) {
        val player = server.playerList.getPlayer(uuid) ?: return
        // 26.2 exposes no ServerPlayer tab-list display name setter and the
        // player-info packet constructors only accept live ServerPlayers (the
        // entry then reads getTabListDisplayName() == null). The public record
        // Entry constructor allows custom display names, but the packet's own
        // entries field is private, so the packet is rebuilt through its
        // public STREAM_CODEC: hand-write the wire format (enum set, entry
        // count, UUID, nullable component) and decode it into a packet.
        val buf = net.minecraft.network.RegistryFriendlyByteBuf(
            io.netty.buffer.Unpooled.buffer(),
            server.registryAccess(),
        )
        try {
            buf.writeEnumSet(
                java.util.EnumSet.of(
                    net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.Action.UPDATE_DISPLAY_NAME,
                ),
                net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.Action::class.java,
            )
            buf.writeVarInt(1) // one entry
            buf.writeUUID(player.gameProfile.id())
            net.minecraft.network.FriendlyByteBuf.writeNullable(
                buf,
                displayName,
                net.minecraft.network.chat.ComponentSerialization.TRUSTED_STREAM_CODEC,
            )
            val packet = net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket.STREAM_CODEC.decode(buf)
            server.playerList.broadcastAll(packet)
        } finally {
            buf.release()
        }
    }

    override fun registerEndTickHandler(handler: () -> Unit): AutoCloseable = EndTickHandlerHub.add(handler)
}
