package dev.thelinuxdev.kitetorrent.service

import uniffi.kitetorrent_core.TorrentSnapshot
import uniffi.kitetorrent_core.TorrentState

val TorrentState.isActive: Boolean
    get() = this is TorrentState.Downloading || this is TorrentState.Initializing ||
        this is TorrentState.FetchingMetadata || this is TorrentState.Seeding

val TorrentState.isFinished: Boolean
    get() = this is TorrentState.Completed || this is TorrentState.Seeding

data class Schedule(val run: Set<String>, val queued: Set<String>)

object Scheduler {
    const val STALL_TIMEOUT_MS = 30 * 60 * 1000L
    const val SEED_TIME_LIMIT_MS = 2 * 60 * 60 * 1000L
    const val SEED_RATIO_LIMIT = 2.0

    /**
     * Decides which wanted torrents run now. [wanted] is in queue order, oldest first.
     * Seeding does not use a download slot. Torrents still being checked hold a slot so
     * later ones don't start and stop again.
     */
    fun plan(wanted: List<String>, snapshots: List<TorrentSnapshot>, maxConcurrent: Int, blocked: Boolean): Schedule {
        if (blocked) return Schedule(emptySet(), emptySet())
        val byId = snapshots.associateBy { it.id }
        val run = LinkedHashSet<String>()
        val queued = LinkedHashSet<String>()
        var slots = if (maxConcurrent <= 0) Int.MAX_VALUE else maxConcurrent
        for (id in wanted) {
            val snap = byId[id] ?: continue
            when {
                snap.state is TorrentState.Error -> Unit
                snap.state.isFinished -> run += id
                slots > 0 -> {
                    slots--
                    if (!snap.checking || snap.state.isActive) run += id
                }
                else -> queued += id
            }
        }
        return Schedule(run, queued)
    }

    fun seedLimitReached(uploaded: Long, total: Long, seededMs: Long): Boolean =
        seededMs >= SEED_TIME_LIMIT_MS || (total > 0 && uploaded >= total * SEED_RATIO_LIMIT)
}
