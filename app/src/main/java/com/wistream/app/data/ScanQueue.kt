package com.wistream.app.data

/** Outcome of asking the scan queue to scan one server. */
enum class ScanRequestResult {
    /** A slot was free; the scan starts now. */
    STARTED,

    /** All slots busy; the server waits in line (FIFO). */
    QUEUED,

    /** Already scanning or already waiting; no duplicate job. */
    ALREADY_ACTIVE
}

/**
 * Pure FIFO scan queue: at most [maxConcurrent] servers index at
 * once and at most [maxPerHost] of them on the same host, the
 * rest wait in the order they were asked for. The per-host cap
 * matters on slow links: several folders imported from one ISP
 * server otherwise crawl that one host in parallel, timing each
 * other out and retrying, while other hosts sit idle. Kept free
 * of coroutines/Android so the queue rules are unit tested; the
 * repository owns the actual jobs and mirrors this state into a
 * StateFlow the moment a scan is requested, so a queued server is
 * visible as "Queued" immediately instead of silently keeping its
 * old status (the old semaphore only flipped status after a permit
 * was acquired, which looked like the tap did nothing).
 *
 * Not thread-safe by itself; callers guard with a lock.
 */
class ScanQueue(
    private val maxConcurrent: Int = 2,
    private val maxPerHost: Int = 1
) {

    private val running = LinkedHashSet<Long>()
    private val waiting = ArrayDeque<Long>()
    /** serverId -> host key, for the per-host cap. */
    private val hosts = mutableMapOf<Long, String>()

    /** Server ids waiting for a slot, in the order they will run. */
    val queuedIds: List<Long> get() = waiting.toList()

    /** Server ids currently scanning. */
    val runningIds: Set<Long> get() = running.toSet()

    fun isActive(serverId: Long): Boolean =
        serverId in running || serverId in waiting

    /** 1-based place in line, or 0 when not waiting. */
    fun queuePosition(serverId: Long): Int =
        waiting.indexOf(serverId) + 1

    /**
     * Ask to scan [serverId]. Returns STARTED when the caller
     * should launch the scan right away, QUEUED when it must wait
     * (it will be handed back by [finish]/[cancel] later), or
     * ALREADY_ACTIVE when a scan for it is already running/waiting.
     */
    fun request(
        serverId: Long,
        hostKey: String = ""
    ): ScanRequestResult {
        if (isActive(serverId)) return ScanRequestResult.ALREADY_ACTIVE
        hosts[serverId] = hostKey
        return if (canRun(hostKey)) {
            running.add(serverId)
            ScanRequestResult.STARTED
        } else {
            waiting.addLast(serverId)
            ScanRequestResult.QUEUED
        }
    }

    private fun canRun(hostKey: String): Boolean {
        if (running.size >= maxConcurrent) return false
        if (hostKey.isEmpty()) return true
        return running.count { hosts[it] == hostKey } < maxPerHost
    }

    /**
     * A running scan ended (done, error or cancelled). Frees its
     * slot and returns the next waiting server to start, if any.
     * The next server is already marked running, so a fresh
     * request can never jump ahead of it.
     */
    fun finish(serverId: Long): Long? {
        if (!running.remove(serverId)) return null
        hosts.remove(serverId)
        return promoteNext()
    }

    /**
     * Drop a server from the queue (removed by the user). Returns
     * the next waiting server to start when a running slot freed,
     * or null. Cancelling a waiting server just takes it out of
     * line; everyone behind it moves up one place.
     */
    fun cancel(serverId: Long): Long? {
        if (waiting.remove(serverId)) {
            hosts.remove(serverId)
            // A waiting server held no slot, but removing it can
            // unblock nothing; the line just moves up.
            return null
        }
        if (!running.remove(serverId)) return null
        hosts.remove(serverId)
        return promoteNext()
    }

    private fun promoteNext(): Long? {
        if (running.size >= maxConcurrent || waiting.isEmpty()) {
            return null
        }
        // First waiting server whose host has a free slot. A
        // same-host server at the head must not block other
        // hosts behind it; it keeps its place for the next slot.
        val next = waiting.firstOrNull { canRun(hosts[it] ?: "") }
            ?: return null
        waiting.remove(next)
        running.add(next)
        return next
    }
}
