package com.android.purebilibili.core.filter

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Coalesces cache reads and images supplied by the comment avatar renderer. */
internal class AgentAvatarScanQueue<T : Any>(
    private val scope: CoroutineScope,
    private val elapsedMs: () -> Long,
    private val analyze: suspend (T) -> Boolean?,
) {
    private data class Verdict(val matches: Boolean?, val checkedAt: Long)

    private class Scan<T>(var displayed: T?) {
        lateinit var job: Job
    }

    private val lock = Any()
    private val verdicts = object : LinkedHashMap<String, Verdict>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Verdict>?) = size > CACHE_CAPACITY
    }
    private val pending = mutableMapOf<String, Scan<T>>()
    private val _matchRevision = MutableStateFlow(0L)
    val matchRevision = _matchRevision.asStateFlow()

    fun matchingUrls(urls: Iterable<String>): List<String> = synchronized(lock) {
        urls.filter { verdicts[it]?.matches == true }
    }

    fun enqueue(
        url: String,
        displayed: T? = null,
        loadCached: suspend () -> T? = { null },
    ): Job? = synchronized(lock) {
        val cached = verdicts[url]
        if (cached?.matches != null) return null
        pending[url]?.let { scan ->
            if (displayed != null) scan.displayed = displayed
            return scan.job
        }
        if (displayed == null && cached != null && elapsedMs() - cached.checkedAt < CACHE_MISS_COOLDOWN_MS) return null
        if (pending.size >= MAX_PENDING) return null

        val scan = Scan(displayed)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val ready = synchronized(lock) { scan.displayed }
            val cachedImage = ready ?: withTimeoutOrNull(CACHE_READ_BUDGET_MS) { loadCached() }
            // Resolve a cache miss under the same lock that accepts a displayed image.
            val image = synchronized(lock) {
                (scan.displayed ?: cachedImage).also {
                    if (it == null) finishScan(url, null)
                }
            } ?: return@launch

            val match = analyze(image)
            synchronized(lock) { finishScan(url, match) }
        }
        scan.job = job
        pending[url] = scan
        job.invokeOnCompletion {
            synchronized(lock) {
                if (pending[url] === scan) pending.remove(url)
            }
        }
        job
    }

    private fun finishScan(url: String, match: Boolean?) {
        verdicts[url] = Verdict(match, elapsedMs())
        pending.remove(url)
        if (match == true) _matchRevision.value += 1L
    }

    companion object {
        private const val CACHE_READ_BUDGET_MS = 400L
        private const val CACHE_MISS_COOLDOWN_MS = 60_000L
        private const val MAX_PENDING = 48
        private const val CACHE_CAPACITY = 4096
    }
}
