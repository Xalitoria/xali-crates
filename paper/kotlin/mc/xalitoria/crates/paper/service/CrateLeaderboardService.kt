package mc.xalitoria.crates.paper.service

import com.xalitoria.util.kotlin.parseDuration
import com.xalitoria.util.time.Period
import com.xalitoria.util.time.PeriodClock
import com.xalitoria.util.time.Snapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import mc.xalitoria.crates.paper.XaliCrates
import mc.xalitoria.crates.paper.data.db.repository.HistoryRepository
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * In-memory [Period]-backed crate opening leaderboards and per-player open counters, derived from [HistoryRepository].
 * Placeholders and `/xcrates top` read only from memory snapshots; background coroutines refresh on `history.top-refresh`
 * and at calendar boundaries (`PeriodClock.nextBoundary`).
 */
class CrateLeaderboardService(private val plugin: XaliCrates) {
    /** Key for a board scope: `""` means all crates combined; otherwise a lowercase crate id. */
    private val boards = ConcurrentHashMap<String, Map<Period, Snapshot<HistoryRepository.TopOpener>>>()
    private val playerCounts = ConcurrentHashMap<UUID, ConcurrentHashMap<Pair<String, Period>, Long>>()
    private val refreshLock = Mutex()
    private val dirty = AtomicBoolean(false)

    @Volatile
    private var clock: PeriodClock = PeriodClock()
    private var loopJob: Job? = null

    fun start() {
        clock = plugin.config.data.history.clock()
        loopJob?.cancel()
        loopJob = plugin.scope.launch {
            try { refreshAll() } catch (_: Throwable) {}
            while (isActive) {
                val now = System.currentTimeMillis()
                val cfg = plugin.config.data.history
                val refreshMs = runCatching { parseDuration("history.top-refresh", cfg.topRefresh).inWholeMilliseconds }
                    .getOrDefault(60_000L)
                    .coerceIn(5_000L, 3_600_000L)
                val nextBoundary = (clock.nextBoundary(now) - now + 250L).coerceAtLeast(1_000L)
                delay(minOf(refreshMs, nextBoundary))
                try { refreshAll() } catch (_: Throwable) {}
            }
        }
    }

    fun reload() {
        clock = plugin.config.data.history.clock()
        refreshAsync()
    }

    fun shutdown() {
        loopJob?.cancel()
        loopJob = null
    }

    /** Returns the cached leaderboard entries for [crateId] (or all crates when null) in [period]. */
    fun top(crateId: String? = null, period: Period = Period.ALL, now: Long = System.currentTimeMillis()): List<HistoryRepository.TopOpener> =
        boards[crateId?.lowercase().orEmpty()]?.get(period)?.at(now).orEmpty()

    /** Cached open count for [player] in [period] for [crateId] (or all crates when null). */
    fun opensOf(player: UUID, crateId: String? = null, period: Period = Period.ALL): Long =
        playerCounts[player]?.get(crateId?.lowercase().orEmpty() to period) ?: 0L

    /** Loads per-period open counters for [player] across all crates and each loaded crate on join. */
    suspend fun loadPlayer(player: UUID) {
        if (!plugin.config.data.history.enabled) return
        val now = System.currentTimeMillis()
        val currentClock = clock
        val crateIds = listOf("") + plugin.crates.keys.filter { plugin.crates[it]?.isMultiCrate != true }
        val map = ConcurrentHashMap<Pair<String, Period>, Long>()
        for (scopeKey in crateIds) {
            val crateArg = scopeKey.ifEmpty { null }
            for (period in Period.entries) {
                val count = HistoryRepository.playerOpens(player, crateArg, currentClock.window(period, now))
                if (count > 0L) map[scopeKey to period] = count
            }
        }
        if (plugin.server.getPlayer(player) != null) playerCounts[player] = map
    }

    fun forgetPlayer(player: UUID) {
        playerCounts.remove(player)
    }

    /** Updates in-memory counters immediately after an open and schedules a coalesced board refresh. */
    fun recordOpen(player: UUID, crateId: String, delta: Long = 1L) {
        val inc = delta.coerceAtLeast(1L)
        val clean = crateId.lowercase()
        playerCounts.computeIfPresent(player) { _, map ->
            for (period in Period.entries) {
                map.merge("" to period, inc, Long::plus)
                map.merge(clean to period, inc, Long::plus)
            }
            map
        }
        if (dirty.compareAndSet(false, true)) {
            plugin.scope.launch {
                delay(1_500L)
                dirty.set(false)
                try { refreshAll() } catch (e: CancellationException) { throw e } catch (_: Exception) {}
            }
        }
    }

    fun refreshAsync() {
        plugin.scope.launch { try { refreshAll() } catch (e: CancellationException) { throw e } catch (_: Exception) {} }
    }

    suspend fun refreshAll() {
        if (!plugin.config.data.history.enabled) return
        refreshLock.withLock {
            val now = System.currentTimeMillis()
            val currentClock = clock
            val limit = plugin.config.data.history.topSize.coerceIn(1, 200)
            val scopes = listOf("") + plugin.crates.entries.filter { !it.value.isMultiCrate }.map { it.key }
            val nextKeys = HashSet<String>(scopes.size * 2)
            for (scopeKey in scopes) {
                nextKeys.add(scopeKey)
                boards[scopeKey] = HistoryRepository.allTops(scopeKey.ifEmpty { null }, limit, currentClock, now)
                    .mapValues { [period, list] -> Snapshot(currentClock.window(period, now), list) }
            }
            boards.keys.retainAll(nextKeys)
        }
    }
}
