package dev.fancycrests.render

import dev.fancycrests.api.DisplaySnapshot
import dev.fancycrests.api.RenderSettings
import dev.fancycrests.mixin.ServerCommonPacketListenerImplAccessor
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket
import net.minecraft.network.protocol.game.ClientboundBundlePacket
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ChunkMap
import net.minecraft.server.level.ServerPlayer
import net.minecraft.server.network.ServerGamePacketListenerImpl
import net.minecraft.world.entity.EntityTypes
import net.minecraft.world.phys.Vec3
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Server-side orchestration of the head render channel:
 *
 *  - per-connection team overlays + label state ([ConnectionRenderState]),
 *  - per-target shared label allocation and snapshot cache ([TargetRenderState]),
 *  - lifecycle coverage: join/leave, tracking start/stop, respawn, level
 *    change, world generations, tick polling for sneak state and real
 *    passenger changes, settings hot reload, ordered stop.
 *
 * Fabric events are registered exactly once per process in
 * [RenderServiceEvents] (audit II-5) and forwarded to the active instance;
 * this class holds no Fabric registrations of its own.
 *
 * All state mutations happen on the server main thread (events, tick) or
 * inside the synchronized transform path; every delayed/derived send is
 * guarded by the session stamp and per-connection world generation so stale
 * tasks become no-ops.
 *
 * Failed sends (audit leftover L1): every observer-side cache advances only
 * after the packets were delivered, so a failed send leaves the cache at its
 * pre-send value. That alone does *not* guarantee a retry: the publisher's
 * `publishIfChanged` re-pushes only when the *resolved content* changes, so
 * unchanged content after a failed send would never be re-driven. The
 * bounded [pendingResends] set closes that gap: send-failure paths mark the
 * (observer, target) pair and the end-tick sweep retries a bounded batch
 * first, re-running the exact diff that previously failed.
 */
internal class RenderService(initialSettings: RenderSettings) {

    @Volatile
    var settings: RenderSettings = initialSettings
        private set

    /** Unique per-service-instance stamp; guards stale async/in-flight work. */
    val sessionStamp: Long = SESSION_STAMPS.incrementAndGet()

    @Volatile
    var running: Boolean = true
        private set

    @Volatile
    var server: MinecraftServer? = null
        private set

    val connections = ConcurrentHashMap<ServerGamePacketListenerImpl, ConnectionRenderState>()

    val targets = ConcurrentHashMap<UUID, TargetRenderState>()

    /**
     * Bounded set of (observer, target) pairs whose last label-content send
     * failed and therefore left the observer-side caches unsynchronized with
     * the client (L1). Insertion-ordered and de-duplicated by
     * [ResendQueuePolicy.admit]; retried (at most [ResendQueuePolicy.MAX_RESENDS_PER_TICK]
     * per tick) at the head of [onEndTick], dropped when the observer
     * disconnects ([onDisconnect]), the target is cleared ([clearTarget]) or
     * the service stops.
     *
     * Relation to the publisher: `publishIfChanged` only pushes on *content*
     * changes, so it cannot be relied upon to re-drive a failed send of
     * unchanged content. This set is the render layer's own retry ladder:
     * entries whose retry fails again are re-marked by the failing send path
     * itself. Main-thread only (all marking sites run on events/tick/publish,
     * all of which are main-thread).
     */
    private val pendingResends = LinkedHashSet<PendingResend>()

    private val transformer = OutboundTransformer(onObserverStateClosed = { targetUuid ->
        val target = targets[targetUuid] ?: return@OutboundTransformer
        // Guarded decrement: never dip below zero even if a disconnect-side
        // decrement already ran for this relation (both paths may fire for
        // the same observer state in disconnect races).
        val previous = target.observerCount.getAndUpdate { current ->
            if (current > 0) current - 1 else current
        }
        if (previous > 0) {
            RenderDiagnostics.trackingRelations.decrementAndGet()
        }
    })

    // =================================================================
    // Lifecycle
    // =================================================================

    /**
     * Publishes this service as the receiver of the module-level Fabric
     * event forwarders ([RenderServiceEvents]); the handlers themselves are
     * registered exactly once per process there, not per instance (audit
     * II-5).
     */
    fun start() {
        RenderServiceEvents.activate(this)
    }

    /** Join forwarder: bind the server and attach (or refresh) the connection. */
    internal fun onPlayConnectionJoin(
        listener: net.minecraft.server.network.ServerGamePacketListenerImpl,
        server: MinecraftServer,
    ) {
        if (!running) return
        ensureServer(server)
        attachConnection(listener, flushInit = true)
    }

    /** Disconnect forwarder. */
    internal fun onPlayConnectionDisconnect(listener: net.minecraft.server.network.ServerGamePacketListenerImpl) {
        if (!running) return
        onDisconnect(listener)
    }

    /** End-tick forwarder: bind the server and run the tick sweep. */
    internal fun onServerTick(server: MinecraftServer) {
        if (!running) return
        ensureServer(server)
        onEndTick(server)
    }

    private fun ensureServer(server: MinecraftServer) {
        if (this.server == null) this.server = server
    }

    fun updateSettings(newSettings: RenderSettings) {
        if (!running) return
        settings = newSettings
        // Placement changes apply immediately to already-generated entities.
        for ((listener, state) in connections) {
            synchronized(state.lock) {
                for ((_, obs) in state.targets) {
                    val target = targets[obs.targetUuid] ?: continue
                    val player = server?.playerList?.getPlayer(obs.targetUuid) ?: continue
                    syncLines(listener, obs, target, player)
                }
            }
        }
    }

    // =================================================================
    // Snapshot channel
    // =================================================================

    fun publish(snapshot: DisplaySnapshot) {
        if (!running) return
        val server = this.server
        if (server != null && !server.isSameThread) {
            // Contract: publish is main-thread only; defensive skip.
            return
        }
        val target = targets[snapshot.target]
        if (target == null) {
            // New target: bind to the live entity id when available.
            val player = server?.playerList?.getPlayer(snapshot.target)
            val fresh = TargetRenderState(
                uuid = snapshot.target,
                snapshot = snapshot,
                currentEntityId = player?.id ?: -1,
            )
            targets[snapshot.target] = fresh
            RenderDiagnostics.targets.incrementAndGet()
            if (player != null) {
                backfillPairings(fresh, player)
            } else {
                // The live player could not be resolved yet - the channel
                // just started mid-tick (no server binding so far) or the
                // target is offline. Observers that already track the
                // target will never see a START_TRACKING for it, so the
                // end-tick sweep must retry the backfill.
                fresh.pairingBackfillPending = true
            }
            return
        }
        target.snapshot = snapshot
        pushSnapshot(target)
    }

    /**
     * Retro-pairing backfill for a freshly created [TargetRenderState]
     * (render batch E2).
     *
     * Problem: observer->target pairings are normally built only by
     * START_TRACKING. When the channel starts while players are already
     * online (config `channels.headRender` false -> true + reload), every
     * online player is a "new target" at its first publish, but no tracking
     * event ever fires for pairs already inside tracking range: outbound
     * interception immediately hides the vanilla name tags via virtual
     * teams, yet no AddEntity for the label entities is ever sent, so every
     * already-tracking observer sees a nameless player until they leave and
     * re-enter tracking range or relog.
     *
     * Fix: when a target state is first created, run [spawnLabels] for every
     * online observer allowed by [BackfillPolicy.backfillObservers]: same
     * dimension, never the target itself, and 鈥?since audit #1 鈥?*only*
     * observers that already track the target on the vanilla tracking layer.
     * spawnLabels is idempotent for existing pairings (early-exit +
     * passenger re-merge only), so overlaps with tracking events that fire
     * for the same pair are harmless.
     *
     * Tracking query (verified with javap/-c against the 26.2 merged jar):
     * `ChunkMap.forEachEntityTrackedBy(ServerPlayer, Consumer<Entity>)` is
     * public and iterates the private `entityMap.values()`, accepting each
     * `TrackedEntity.entity` whose `seenBy` set contains
     * `observer.connection` 鈥?the exact set `TrackedEntity.updatePlayer`/
     * `removePlayer` maintain around `ServerEntity.addPairing`/
     * `removePairing` (seenBy.add precedes addPairing, seenBy.remove
     * precedes removePairing), i.e. precisely the window in which our
     * START/STOP_TRACKING handlers run. A backfilled pairing therefore has
     * a real tracking relation and receives its vanilla STOP when it ends.
     * Observers that do not (yet) track the target are skipped here and get
     * labels through the normal START_TRACKING path when they enter range 鈥?     * an untracked target can no longer leave a label frozen at the backfill
     * position (nothing drives position sync for entities a client does not
     * track). Using this public query also avoids accessor mixins into the
     * package-private `ChunkMap$TrackedEntity` (string-target mixin with
     * erased return types 鈥?the version-fragile shape the audit feared).
     */
    private fun backfillPairings(target: TargetRenderState, player: ServerPlayer) {
        if (!running) return
        val server = this.server ?: return
        val targetLevel = player.level()
        val chunkMap = targetLevel.getChunkSource().chunkMap
        val candidates = server.playerList.players.map { BackfillCandidate(it, it.uuid, it.level()) }
        val observers = BackfillPolicy.backfillObservers(
            target.uuid,
            targetLevel,
            candidates,
            isTracked = { observer -> isTracking(chunkMap, observer, player.id) },
        )
        for (observer in observers) {
            // The observer's connection may not be attached yet while the
            // channel is starting (no end-tick has run); attaching here also
            // flushes the one-shot virtual-team init, preserving the wire
            // order "teams before label entities".
            val state = attachConnection(observer.connection, flushInit = true)
            synchronized(state.lock) {
                spawnLabels(observer.connection, state, target, player)
            }
        }
        ensureOwnLabels(target, player)
    }

    /**
     * Vanilla tracking-membership query: does [observer]'s client currently
     * track the entity with id [targetEntityId] in the dimension of
     * [chunkMap]? Implemented over the public
     * `ChunkMap.forEachEntityTrackedBy`, which consults
     * `TrackedEntity.seenBy` (see [backfillPairings] for the bytecode
     * evidence). The consumer cannot break the iteration early, so the flag
     * simply latches; the scan is linear in the dimension's tracked entities
     * per observer and only runs on rare backfill events (channel start /
     * first publish of a target / pending-target retry).
     */
    private fun isTracking(chunkMap: ChunkMap, observer: ServerPlayer, targetEntityId: Int): Boolean {
        var tracked = false
        chunkMap.forEachEntityTrackedBy(observer) { entity ->
            if (entity.id == targetEntityId) tracked = true
        }
        return tracked
    }

    fun clearTarget(targetUuid: UUID) {
        if (!running) return
        pendingResends.removeAll { it.targetUuid == targetUuid }
        val target = targets.remove(targetUuid) ?: return
        RenderDiagnostics.targets.decrementAndGet()
        val server = this.server
        for ((listener, state) in connections) {
            synchronized(state.lock) {
                val obs = state.targets.remove(targetUuid) ?: return@synchronized
                val realPassengers = server?.playerList?.getPlayer(targetUuid)?.passengers?.map { it.id }
                    ?: obs.lastRealPassengers
                cleanupLabels(listener, obs, target.currentEntityId, realPassengers)
                adjustRelation(target, -1)
            }
        }
        invalidateTargetLabels(target)
    }

    /** Ordered shutdown per spec: labels/mounts, then virtual teams, then source restore. */
    fun stop() {
        if (!running) return
        running = false
        RenderServiceEvents.deactivate(this)
        RenderPackets.detach(this)
        pendingResends.clear()
        val server = this.server

        // 1) Labels and mounts: real-passengers-only list first (only when
        //    the observer is still connected and the target entity still
        //    exists server-side), then remove the virtual entities.
        //    Every send is isolated per connection: one dead/racy listener
        //    must not abort the teardown for the remaining connections
        //    (a stray exception here would leave their virtual teams live
        //    and their name tags suppressed until relogin).
        for ((listener, state) in connections) {
            synchronized(state.lock) {
                for ((_, obs) in state.targets) {
                    try {
                        val realPassengers = server?.playerList?.getPlayer(obs.targetUuid)?.passengers?.map { it.id }
                            ?: obs.lastRealPassengers
                        val targetExists = server?.playerList?.getPlayer(obs.targetUuid) != null
                        if (targetExists) {
                            sendPacket(listener, PassengerPackets.create(obs.targetEntityId, realPassengers.toIntArray()))
                        }
                        val ids = obs.liveLabelIds()
            if (ids.isNotEmpty()) sendPacket(listener, ClientboundRemoveEntitiesPacket(*ids.toIntArray()))
                    } catch (t: Exception) {
                        RenderDiagnostics.recordError("stop label removal", t)
                    }
                }
                state.targets.clear()

                // 2) Virtual team deletion for every known player.
                val overlays = state.overlays.values.toList()
                for (overlay in overlays) {
                    try {
                        sendPacket(listener, TeamPackets.removeVirtual(overlay.virtualTeamName))
                    } catch (t: Exception) {
                        RenderDiagnostics.recordError("stop virtual team removal", t)
                    }
                }

                // 3) Restore membership to the latest effective source team
                //    (missing source -> stay teamless).
                for (overlay in overlays) {
                    try {
                        val effective = state.ledger.teamOf(overlay.currentName)
                        if (effective != null) {
                            sendPacket(listener, TeamPackets.restoreToSource(effective.first, overlay.currentName))
                        }
                    } catch (t: Exception) {
                        RenderDiagnostics.recordError("stop source restore", t)
                    }
                }

                RenderDiagnostics.virtualTeams.addAndGet(-overlays.size)
                state.overlays.clear()
                state.overlaysByName.clear()
                state.pendingInit = null
            }
        }

        connections.clear()
        for ((_, target) in targets) invalidateTargetLabels(target)
        targets.clear()
        RenderDiagnostics.targets.set(0)
        RenderDiagnostics.virtualEntities.set(0)
        RenderDiagnostics.trackingRelations.set(0)
        RenderDiagnostics.virtualTeams.set(0)
    }

    private fun invalidateTargetLabels(target: TargetRenderState) {
        RenderDiagnostics.virtualEntities.addAndGet(-target.labelIds.lines.size)
        target.labelIds.invalidate()
    }

    // =================================================================
    // Connection attach / detach
    // =================================================================

    internal fun transformForConnection(
        listener: ServerGamePacketListenerImpl,
        packet: net.minecraft.network.protocol.Packet<*>,
    ): List<net.minecraft.network.protocol.Packet<*>>? {
        if (!running) return null
        val existing = connections[listener]
        if (existing != null) {
            synchronized(existing.lock) { return transformer.transform(existing, packet) }
        }
        // Lazy attach on the first outbound game packet. Seeding reads the
        // live server scoreboard, so restrict to the main thread; other
        // threads fall through unchanged until a main-thread attach happens.
        val server = this.server ?: serverOf(listener) ?: return null
        if (!server.isSameThread) return null
        // Never (re)build state for a dead connection. In the disconnect
        // race (onDisconnect removed the state while this send was already
        // on the main thread) a rebuild would create bookkeeping that no
        // event ever clears again, leaking until stop(); the packets of a
        // closed channel are dropped by netty anyway, so pass through.
        if (!isConnectionLive(listener)) return null
        if (connections.containsKey(listener)) {
            // Attached concurrently while we resolved the server.
            val state = connections[listener]!!
            synchronized(state.lock) { return transformer.transform(state, packet) }
        }
        val state = attachConnection(listener, flushInit = false)
        synchronized(state.lock) {
            val init = state.pendingInit
            state.pendingInit = null
            val result = transformer.transform(state, packet)
            return when {
                init.isNullOrEmpty() -> result
                result == null -> listOf(packet) + init
                else -> result + init
            }
        }
    }

    /**
     * Called by [RenderPackets.sendBypassing] when a produced replacement
     * list could not be (fully) delivered. Team creates inside that list
     * were already marked sent while the transformer built it; without this
     * hook the connection would forever believe the virtual teams exist
     * client-side (member ops dropped, name tags unsuppressed) with no path
     * to re-create them. Clearing teamSent makes the next property update
     * take the create branch again - idempotent for teams that did arrive.
     */
    internal fun onOutboundResendFailed(listener: ServerGamePacketListenerImpl) {
        val state = connections[listener] ?: return
        synchronized(state.lock) {
            for (overlay in state.overlays.values) {
                overlay.teamSent = false
            }
        }
    }

    private fun serverOf(listener: ServerGamePacketListenerImpl): MinecraftServer? =
        listener.player.level().server

    /**
     * True when the listener's channel can still carry packets. 26.2 has no
     * `ServerCommonPacketListenerImpl.isDisconnected()`; the authoritative
     * check is `Connection.isConnected()` (channel non-null and open) on the
     * protected `connection` field exposed via accessor mixin. Defaults to
     * "live" when the accessor is somehow absent (fail-open).
     */
    private fun isConnectionLive(listener: ServerGamePacketListenerImpl): Boolean {
        val connection = (listener as? ServerCommonPacketListenerImplAccessor)
            ?.`fancycrests$connection`()
            ?: return true
        return connection.isConnected
    }

    /**
     * Creates (or returns) the per-connection state, seeding the source team
     * ledger from the live scoreboard and preparing virtual team creation
     * packets for every currently online player.
     */
    private fun attachConnection(listener: ServerGamePacketListenerImpl, flushInit: Boolean): ConnectionRenderState {
        val server = this.server ?: serverOf(listener)!!
        ensureServer(server)
        val state = connections.computeIfAbsent(listener) { key ->
            val fresh = ConnectionRenderState(key, sessionStamp)
            seedLedger(fresh, server)
            fresh.pendingInit = buildOverlayInit(fresh, server)
            fresh
        }
        if (flushInit) {
            synchronized(state.lock) {
                val init = state.pendingInit
                state.pendingInit = null
                if (!init.isNullOrEmpty()) {
                    try {
                        RenderPackets.sendAll(listener, init)
                    } catch (t: Exception) {
                        // The init list carries the virtual team creates and
                        // was marked teamSent before the send; on failure let
                        // the next property update lazily re-create them
                        // instead of trusting a create the client never got.
                        RenderDiagnostics.recordError("connection init flush", t)
                        for (overlay in state.overlays.values) overlay.teamSent = false
                    }
                }
            }
        }
        return state
    }

    private fun seedLedger(state: ConnectionRenderState, server: MinecraftServer) {
        val scoreboard = server.scoreboard
        for (team in scoreboard.playerTeams) {
            state.ledger.teamCreated(team.name, SourceTeamProps.from(team), team.players.toList())
        }
    }

    private fun buildOverlayInit(state: ConnectionRenderState, server: MinecraftServer): List<net.minecraft.network.protocol.Packet<*>> {
        val packets = ArrayList<net.minecraft.network.protocol.Packet<*>>()
        for (player in server.playerList.players) {
            val overlay = state.addOverlay(player.uuid, player.gameProfile.name) ?: continue
            overlay.teamSent = true
            val effective = state.ledger.teamOf(overlay.currentName)
            overlay.lastSentSourceTeam = effective?.first
            overlay.lastSentSourceProps = effective?.second
            packets += TeamPackets.createVirtual(overlay.virtualTeamName, overlay.currentName, effective?.second)
            RenderDiagnostics.virtualTeams.incrementAndGet()
        }
        return packets
    }

    private fun onDisconnect(listener: ServerGamePacketListenerImpl) {
        pendingResends.removeAll { it.listener === listener }
        val state = connections.remove(listener) ?: return
        synchronized(state.lock) {
            // Connection closed: cancel pending work; no packets to a dead
            // client. Release relation/target accounting only.
            for ((_, obs) in state.targets) {
                adjustRelation(targets[obs.targetUuid], -1)
            }
            state.targets.clear()
            state.pendingInit = null
            RenderDiagnostics.virtualTeams.addAndGet(-state.overlays.size)
            state.overlays.clear()
            state.overlaysByName.clear()
        }
    }

    // =================================================================
    // Tracking lifecycle
    // =================================================================

    /**
     * Marks an (observer, target) pair for a bounded end-tick retry after a
     * failed send (L1). No-op when the pair is already pending (re-marks keep
     * the original queue position) or the service is no longer running.
     * Main thread only.
     */
    private fun markResendPending(listener: ServerGamePacketListenerImpl, targetUuid: UUID) {
        if (!running) return
        ResendQueuePolicy.admit(pendingResends, PendingResend(listener, targetUuid))
    }

    /**
     * One end-tick retry of a pending (observer, target) pair. The retry
     * re-runs the same diff logic as the normal push paths, which is
     * idempotent: caches that were never advanced still mismatch, so exactly
     * the missing packets are re-sent, and parts that *were* delivered
     * compare equal and produce nothing.
     *
     *  - Observer state exists: re-push placement, content and nametag line
     *    diffs, then re-merge passengers when the mount cache is behind.
     *  - Observer state was dropped by a failed spawn: the pair only had a
     *    spawn attempted because a real tracking relation existed (tracking
     *    start or verified backfill); re-spawn 鈥?but only after re-verifying
     *    the relation, because a stop event that arrived in between must not
     *    turn this retry into labels for an untracked entity.
     *
     * Transient conditions (target offline, entity id about to be refreshed
     * by the poll sweep below) re-admit the entry instead of dropping it.
     */
    private fun retryPendingResend(server: MinecraftServer, pending: PendingResend) {
        if (!running) return
        val state = connections[pending.listener] ?: return
        val target = targets[pending.targetUuid] ?: return
        val player = server.playerList.getPlayer(pending.targetUuid)
        if (player == null) {
            // Offline target: keep the entry; the join/tracking path cleans
            // or supersedes it (clearTarget drops it on logout).
            ResendQueuePolicy.admit(pendingResends, pending)
            return
        }
        if (target.currentEntityId != player.id) {
            // The entity-id refresh in the poll sweep below will rebuild the
            // allocation; retry afterwards.
            ResendQueuePolicy.admit(pendingResends, pending)
            return
        }
        synchronized(state.lock) {
            val obs = state.targets[pending.targetUuid]
            if (obs == null) {
                val observer = pending.listener.player
                if (observer.level() !== player.level()) return
                val chunkMap = player.level().getChunkSource().chunkMap
                if (observer.uuid != player.uuid && !isTracking(chunkMap, observer, player.id)) {
                    // Relation ended (a STOP event cleaned nothing because
                    // the failed spawn never recorded state); spawning labels
                    // for an untracked entity would freeze them client-side.
                    return
                }
                spawnLabels(pending.listener, state, target, player)
            } else {
                if (obs.worldGeneration != state.worldGeneration) return
                pushSnapshotToObserver(pending.listener, state, target)
                // Mount cache behind the real passengers: the merged-passenger
                // send failed earlier; re-merge (idempotent client-side).
                val realPassengers = player.passengers.map { it.id }
                if (sendMergedPassengers(pending.listener, obs, realPassengers)) {
                    obs.lastRealPassengers = realPassengers
                }
            }
        }
    }

    internal fun onTrackingStart(targetPlayer: ServerPlayer?, observer: ServerPlayer) {
        if (targetPlayer == null || targetPlayer === observer) return
        val state = connections[observer.connection] ?: return
        val target = targets[targetPlayer.uuid] ?: return
        if (!running) return
        synchronized(state.lock) {
            // Tracking start fires at TAIL of ServerEntity.addPairing: the
            // target's spawn bundle is already on the wire, so ordering
            // "target spawn before label spawn" holds by construction.
            spawnLabels(observer.connection, state, target, targetPlayer)
        }
    }

    internal fun onTrackingStop(targetPlayer: ServerPlayer?, observer: ServerPlayer) {
        if (targetPlayer == null || targetPlayer === observer) return
        val state = connections[observer.connection] ?: return
        val target = targets[targetPlayer.uuid] ?: return
        synchronized(state.lock) {
            val obs = state.targets.remove(targetPlayer.uuid) ?: return
            // STOP fires at HEAD of removePairing: the vehicle still exists
            // client-side, so sending the real-passengers-only list first is
            // valid; the vanilla removal follows afterwards.
            val real = targetPlayer.passengers.map { it.id }
            cleanupLabels(observer.connection, obs, targetPlayer.id, real)
            adjustRelation(target, -1)
            // Distance-based stop: keep team overlays of online players.
        }
    }

    internal fun onTargetEntityReplaced(player: ServerPlayer) {        val target = targets[player.uuid] ?: return
        if (target.currentEntityId == player.id) return
        // Respawn / dimension change of the target: old entity id (and any
        // labels bound to it) are invalid. Observer states were cleaned by
        // the removal/stop packets flowing through the transform; sweep any
        // stragglers defensively, then reset the allocation cycle.
        for ((_, state) in connections) {
            synchronized(state.lock) {
                val obs = state.targets.remove(player.uuid) ?: continue
                val real = player.passengers.map { it.id }
                cleanupLabels(state.listener, obs, target.currentEntityId, real)
                adjustRelation(target, -1)
            }
        }
        invalidateTargetLabels(target)
        target.currentEntityId = player.id
        target.lastRealPassengers = emptyList()
    }

    internal fun onEndTick(server: MinecraftServer) {
        // Attach any connection we have not seen yet (covers channel start
        // with existing connections).
        for (player in server.playerList.players) {
            if (!connections.containsKey(player.connection)) {
                attachConnection(player.connection, flushInit = true)
            }
        }

        // Reverse sweep: release state of connections that left the player
        // list without a DISCONNECT event reaching us yet (disconnect race:
        // a main-thread send already raced past onDisconnect). end-tick runs
        // on the main thread, so touching the connection map is safe here.
        // onDisconnect itself is idempotent (missing state -> no-op).
        if (connections.isNotEmpty()) {
            val live = HashSet<ServerGamePacketListenerImpl>(server.playerList.players.size * 2)
            for (player in server.playerList.players) live.add(player.connection)
            for (listener in connections.keys.toList()) {
                if (listener !in live) onDisconnect(listener)
            }
        }

        // Pending content resends (audit leftover L1) run before everything
        // else: a failed send left the observer cache behind the client, and
        // unchanged content means no publish path will ever re-drive it. The
        // batch is bounded per tick so a large dirty set cannot stall the
        // tick; entries that could not be retried yet (target offline, entity
        // id mid-refresh) are re-admitted and retried on a later tick.
        if (pendingResends.isNotEmpty()) {
            for (pending in ResendQueuePolicy.takeRetryBatch(pendingResends)) {
                try {
                    retryPendingResend(server, pending)
                } catch (t: Exception) {
                    RenderDiagnostics.recordError("pending resend", t)
                }
            }
        }

        // Observer world generation bump: invalidates old-world sends.
        for ((listener, state) in connections) {
            val level = listener.player.level()
            if (state.lastSeenLevel == null) {
                state.lastSeenLevel = level
            } else if (state.lastSeenLevel !== level) {
                state.lastSeenLevel = level
                state.worldGeneration += 1
                // The observer's client rebuilt its world around the level
                // change. Vanilla stop events clean the pairings it knows
                // about - including backfilled ones, which since audit #1
                // only pair real tracking relations and therefore always
                // receive their STOP; the sweep below stays as a defensive
                // catcher for events lost in a dimension-change race -
                // without delete packets, for the same reason as
                // onObserverClientWorldReset: the client discarded these
                // entities together with the old world.
                synchronized(state.lock) {
                    val entries = state.targets.entries.iterator()
                    while (entries.hasNext()) {
                        val obs = entries.next().value
                        if (obs.worldGeneration != state.worldGeneration) {
                            entries.remove()
                            adjustRelation(targets[obs.targetUuid], -1)
                        }
                    }
                }
            }
        }

        // Retro-pairing retry (render batch E2): target states whose first
        // publish could not resolve the live player yet. Runs after the
        // world-generation bump so pairings created here carry the current
        // generation. Offline targets stay pending: their join is covered by
        // tracking events, and the first end-tick after join backfills the
        // remaining observers that already track the target (idempotent for
        // pairs that tracking events already built).
        for ((uuid, target) in targets) {
            if (!target.pairingBackfillPending) continue
            val player = server.playerList.getPlayer(uuid) ?: continue
            target.pairingBackfillPending = false
            backfillPairings(target, player)
        }

        // Target polls: entity id refresh, sneak state, real passengers.
        for ((uuid, target) in targets) {
            val player = server.playerList.getPlayer(uuid) ?: continue
            if (target.currentEntityId != player.id) {
                onTargetEntityReplaced(player)
            }
            ensureOwnLabels(target, player)
            if (target.observerCount.get() <= 0) continue
            val sneaking = player.isShiftKeyDown
            val realPassengers = player.passengers.map { it.id }
            val passengersChanged = realPassengers != target.lastRealPassengers
            if (sneaking != target.sneaking || passengersChanged) {
                target.sneaking = sneaking
                target.lastRealPassengers = realPassengers
                for ((listener, state) in connections) {
                    synchronized(state.lock) {
                        val obs = state.targets[uuid] ?: return@synchronized
                        if (obs.worldGeneration != state.worldGeneration) continue
                        if (sneaking != obs.sentSneaking) {
                            obs.sentSneaking = sneaking
                            syncLines(listener, obs, target, player)
                        }
                        if (passengersChanged && sendMergedPassengers(listener, obs, realPassengers)) {
                            // Advance the observer cache only on a delivered
                            // mount: it is the fallback base for later
                            // unmounts and must mirror what the client
                            // actually holds (a failed merge is retried by
                            // the next passenger diff or the defensive
                            // re-merge in spawnLabels' early-exit).
                            obs.lastRealPassengers = realPassengers
                        }
                    }
                }
            }
        }
    }

    /**
     * Observer-side respawn handling (the respawned player as an observer).
     *
     * Why this exists: a respawn keeps the same ServerGamePacketListenerImpl
     * (only the ServerPlayer object is replaced), so our per-connection
     * state survives while the client rebuilds its world view around the
     * RespawnPacket. Same-dimension respawn does not swap the ServerLevel
     * instance, so the end-tick world-generation guard never fires either.
     * The old observer label states are therefore meaningless afterwards:
     * if any survived the untrack/retrack storm, the next START_TRACKING
     * would hit spawnLabels' "existing != null && same target entity id"
     * early-exit (respawn even preserves the player's entity id) and only
     * re-merge passengers - never re-sending AddEntity/metadata, leaving
     * labels permanently invisible for this observer.
     *
     * Reset mirrors "client has a fresh world" without sending anything:
     * - state.targets dropped without delete packets: the client either no
     *   longer holds those entities (fresh world) or vanilla's own
     *   RemoveEntities flow already removed them; a delete would reference
     *   entities that may not exist. observerCount is decremented per entry
     *   (virtualEntities is NOT touched: those ids belong to the shared
     *   target-side allocation and stay valid for the next spawn).
     * - overlays keep their identities but teamSent is reset, so the next
     *   property update re-creates the virtual team (idempotent client-side
     *   if it somehow survived).
     * - the source-team ledger is reset and re-seeded from the live server
     *   scoreboard, which is exactly the state the client mirrors.
     *
     * Subsequent START_TRACKING events (vanilla re-registers the new player
     * object with every TrackedEntity) then take the full spawnLabels path.
     */
    internal fun onObserverClientWorldReset(player: ServerPlayer) {
        val state = connections[player.connection] ?: return
        val server = this.server ?: return
        synchronized(state.lock) {
            for ((_, obs) in state.targets) {
                adjustRelation(targets[obs.targetUuid], -1)
            }
            state.targets.clear()
            for (overlay in state.overlays.values) {
                overlay.teamSent = false
                overlay.lastSentSourceTeam = null
                overlay.lastSentSourceProps = null
            }
            state.ledger.reset()
            seedLedger(state, server)
        }
    }

    // =================================================================
    // Label spawn / cleanup primitives
    // =================================================================

    private fun ownLabelsAllowed(snapshot: DisplaySnapshot): Boolean =
        snapshot.showOwnNametag && snapshot.headLines.any { it.selfVisible }

    private fun ensureOwnLabels(target: TargetRenderState, player: ServerPlayer) {
        if (!ownLabelsAllowed(target.snapshot)) return
        val state = attachConnection(player.connection, flushInit = true)
        synchronized(state.lock) {
            if (state.targets[target.uuid] == null) spawnLabels(player.connection, state, target, player)
        }
    }

    /** Synchronize independently configured lines while retaining the normal passenger lifecycle. */
    private fun syncLines(
        listener: ServerGamePacketListenerImpl,
        obs: ObserverTargetState,
        target: TargetRenderState,
        player: ServerPlayer,
    ) {
        val lines = target.snapshot.headLines
        val isSelf = listener.player.uuid == target.uuid
        val desired = NametagLineLayout.visibleIndices(lines, isSelf, target.snapshot.showOwnNametag)
        val removed = obs.lines.keys.filter { it !in desired }
        if (removed.isNotEmpty()) {
            val old = removed.associateWith { obs.lines.remove(it)!! }
            if (!sendMergedPassengers(listener, obs, obs.lastRealPassengers)) {
                obs.lines.putAll(old)
                return
            }
            try {
                sendPacket(listener, ClientboundRemoveEntitiesPacket(*old.values.map { it.id }.toIntArray()))
            } catch (e: Exception) {
                obs.lines.putAll(old)
                RenderDiagnostics.recordError("nametag line removal", e)
                markResendPending(listener, target.uuid)
                return
            }
        }

        fun offset(index: Int) = NametagLineLayout.offset(index, lines.size, settings)

        val added = desired.filter { it !in obs.lines }
        if (added.isNotEmpty()) {
            val position = player.position()
            val packets = ArrayList<net.minecraft.network.protocol.Packet<*>>(added.size * 2)
            val newStates = LinkedHashMap<Int, LineState>()
            for (index in added) {
                val id = target.labelIds.line(index) { player.level().getNextEntityId() }
                val placement = offset(index)
                packets += ClientboundAddEntityPacket(
                    id.id, id.uuid, position.x, position.y, position.z, 0f, 0f,
                    EntityTypes.TEXT_DISPLAY, 0, Vec3.ZERO, 0.0,
                )
                packets += ClientboundSetEntityDataPacket(
                    id.id, DisplayMetadata.lineValues(lines[index], obs.sentSneaking, placement, settings),
                )
                newStates[index] = LineState(id.id, lines[index], placement, obs.sentSneaking, settings.renderDistance.blocks)
            }
            try {
                RenderPackets.sendAll(listener, packets)
                obs.lines.putAll(newStates)
                if (!sendMergedPassengers(listener, obs, obs.lastRealPassengers)) {
                    throw IllegalStateException("nametag line mount failed")
                }
                RenderDiagnostics.entitiesSent.addAndGet(added.size.toLong())
            } catch (e: Exception) {
                newStates.keys.forEach { obs.lines.remove(it) }
                runCatching { sendPacket(listener, ClientboundRemoveEntitiesPacket(*newStates.values.map { it.id }.toIntArray())) }
                RenderDiagnostics.recordError("nametag line spawn", e)
                markResendPending(listener, target.uuid)
                return
            }
        }
        for (index in desired) {
            val current = obs.lines[index] ?: continue
            val placement = offset(index)
            val line = lines[index]
            if (current.line == line && current.offset == placement && current.sneaking == obs.sentSneaking &&
                current.viewRange == settings.renderDistance.blocks) continue
            try {
                sendPacket(listener, ClientboundSetEntityDataPacket(
                    current.id, DisplayMetadata.lineValues(line, obs.sentSneaking, placement, settings),
                ))
                current.line = line
                current.offset = placement
                current.sneaking = obs.sentSneaking
                current.viewRange = settings.renderDistance.blocks
            } catch (e: Exception) {
                RenderDiagnostics.recordError("nametag line update", e)
                markResendPending(listener, target.uuid)
                return
            }
        }
    }

    private fun spawnLabels(
        listener: ServerGamePacketListenerImpl,
        state: ConnectionRenderState,
        target: TargetRenderState,
        player: ServerPlayer,
    ) {
        val targetEntityId = player.id
        target.currentEntityId = targetEntityId
        val existing = state.targets[target.uuid]
        if (existing != null && existing.targetEntityId == targetEntityId &&
            existing.worldGeneration == state.worldGeneration
        ) {
            syncLines(listener, existing, target, player)
            val realPassengers = player.passengers.map { it.id }
            if (sendMergedPassengers(listener, existing, realPassengers)) {
                existing.lastRealPassengers = realPassengers
            }
            return
        }
        if (existing != null) {
            state.targets.remove(target.uuid)
            adjustRelation(target, -1)
        }
        val obs = ObserverTargetState(
            targetUuid = target.uuid,
            targetEntityId = targetEntityId,
            worldGeneration = state.worldGeneration,
            sentSneaking = target.sneaking,
            lastRealPassengers = player.passengers.map { it.id },
        )
        state.targets[target.uuid] = obs
        adjustRelation(target, +1)
        syncLines(listener, obs, target, player)
    }

    /** Unmount (real list first) then remove label entities of one observer state. */
    private fun cleanupLabels(
        listener: ServerGamePacketListenerImpl,
        obs: ObserverTargetState,
        vehicleId: Int,
        realPassengers: List<Int>,
    ) {
        try {
            sendPacket(listener, PassengerPackets.create(vehicleId, realPassengers.toIntArray()))
            val ids = obs.liveLabelIds()
            if (ids.isNotEmpty()) sendPacket(listener, ClientboundRemoveEntitiesPacket(*ids.toIntArray()))
        } catch (t: Exception) {
            RenderDiagnostics.recordError("label cleanup", t)
        }
    }

    private fun sendPacket(listener: ServerGamePacketListenerImpl, packet: net.minecraft.network.protocol.Packet<*>) {
        RenderPackets.send(listener, packet)
    }

    /**
     * Sends the merged mount (real passengers + live label ids) for one
     * observer state.
     *
     * @return `true` when the packet was delivered; `false` when the send
     *   failed (already recorded in diagnostics). Callers advance their
     *   caches only after successful delivery.
     */
    private fun sendMergedPassengers(
        listener: ServerGamePacketListenerImpl,
        obs: ObserverTargetState,
        realPassengers: List<Int>,
    ): Boolean {
        return try {
            sendPacket(
                listener,
                PassengerPackets.create(
                    obs.targetEntityId,
                    PassengerMerge.merge(realPassengers, obs.liveLabelIds()).toIntArray(),
                ),
            )
            true
        } catch (t: Exception) {
            RenderDiagnostics.recordError("passenger remount", t)
            // L1: the mount was not delivered; the caller's cache decision is
            // based on this result, and a pending retry re-merges later.
            markResendPending(listener, obs.targetUuid)
            false
        }
    }

    /**
     * Pushes snapshot diffs to all observers currently holding labels; see
     * [pushSnapshotToObserver] for the per-observer transition table.
     */
    private fun pushSnapshot(target: TargetRenderState) {
        for ((listener, state) in connections) {
            synchronized(state.lock) {
                if (listener.player.uuid == target.uuid && !ownLabelsAllowed(target.snapshot)) {
                    val obs = state.targets.remove(target.uuid)
                    if (obs != null) {
                        cleanupLabels(listener, obs, obs.targetEntityId, obs.lastRealPassengers)
                        adjustRelation(target, -1)
                    }
                } else {
                    pushSnapshotToObserver(listener, state, target)
                }
            }
        }
        server?.playerList?.getPlayer(target.uuid)?.let { ensureOwnLabels(target, it) }
    }

    /** Reconcile all configured lines for one observer. */
    private fun pushSnapshotToObserver(
        listener: ServerGamePacketListenerImpl,
        state: ConnectionRenderState,
        target: TargetRenderState,
    ) {
        val obs = state.targets[target.uuid] ?: return
        if (obs.worldGeneration != state.worldGeneration) return
        val player = server?.playerList?.getPlayer(target.uuid) ?: return
        syncLines(listener, obs, target, player)
    }

    // =================================================================
    // Accounting helpers
    // =================================================================

    private fun adjustRelation(target: TargetRenderState?, delta: Int) {
        if (target != null) target.observerCount.addAndGet(delta)
        if (delta != 0) {
            RenderDiagnostics.trackingRelations.addAndGet(delta)
        }
    }

    private companion object {
        val SESSION_STAMPS = AtomicLong(0)
    }
}
