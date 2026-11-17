package dev.fancycrests.core.refresh

import dev.fancycrests.core.ServerAdapter
import dev.fancycrests.core.config.FancyCrestsConfig
import dev.fancycrests.core.resolve.SnapshotPublisher
import java.util.TreeMap
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.slf4j.Logger
import org.slf4j.LoggerFactory

/** Refreshes each configured nametag line at its own tick interval. */
class RefreshScheduler(
    private val adapter: ServerAdapter,
    private val configProvider: () -> FancyCrestsConfig,
    private val stateOf: (UUID) -> dev.fancycrests.api.PlayerTitleState,
    private val publisher: SnapshotPublisher,
) {
    private val logger: Logger = LoggerFactory.getLogger("FancyCrests/Refresh")

    /** Minimum interval between error logs for the same player. */
    private val errorLogIntervalMs = 60_000L

    /** Per-player timestamp of the last logged refresh failure. */
    private val lastErrorLoggedAt = ConcurrentHashMap<UUID, Long>()

    private var linePeriods: Map<Int, Int> = emptyMap()

    /** period -> tick at which the group is due next. Main-thread mutated. */
    private val nextDue = TreeMap<Int, Long>()

    /** Deactivates the tick handler when closed; fabric events cannot unregister. */
    private val active = java.util.concurrent.atomic.AtomicBoolean(false)

    private val tickHandle: AutoCloseable = adapter.registerEndTickHandler { onTick() }

    /** Recomputes the schedule from the current configuration. Main thread. */
    fun rebuild() {
        val config = configProvider()
        linePeriods = if (config.channels.headRender) {
            config.nametagLines.mapIndexed { index, line -> index to line.refreshTicks }.toMap()
        } else emptyMap()
        nextDue.clear()
        val now = adapter.currentTick()
        for (period in linePeriods.values.distinct()) {
            nextDue[period] = now + period
        }
        active.set(nextDue.isNotEmpty())
    }

    /** Stops all periodic work and releases the tick hook. */
    fun stop() {
        active.set(false)
        linePeriods = emptyMap()
        nextDue.clear()
        try {
            tickHandle.close()
        } catch (t: Throwable) {
            // Closing must never break shutdown.
        }
    }

    private fun onTick() {
        if (!active.get() || nextDue.isEmpty()) return
        // This runs inside END_SERVER_TICK: nothing here may ever throw,
        // or a single failing refresh takes the whole server down.
        try {
            val now = adapter.currentTick()
            val duePeriods = nextDue.entries.filter { it.value <= now }.map { it.key }
            if (duePeriods.isEmpty()) return
            for (period in duePeriods) {
                nextDue[period] = now + period
                try {
                    refreshGroup(period)
                } catch (t: Throwable) {
                    logger.error("Nametag refresh group (period {} ticks) failed", period, t)
                }
            }
        } catch (t: Throwable) {
            logger.error("Nametag refresh tick failed", t)
        }
    }

    private fun refreshGroup(period: Int) {
        val lines = linePeriods.filterValues { it == period }.keys
        if (lines.isEmpty()) return
        for (uuid in adapter.onlinePlayerUuids()) {
            try {
                publisher.publishIfChanged(stateOf(uuid), lines)
            } catch (t: Throwable) {
                logPlayerFailure(uuid, t)
            }
        }
    }

    /** Logs at most once per [errorLogIntervalMs] for the same player. */
    private fun logPlayerFailure(uuid: UUID, t: Throwable) {
        val now = System.currentTimeMillis()
        val last = lastErrorLoggedAt[uuid] ?: 0L
        if (now - last < errorLogIntervalMs) return
        lastErrorLoggedAt[uuid] = now
        logger.error("Nametag refresh failed for player {}; other players are unaffected", uuid, t)
    }
}
