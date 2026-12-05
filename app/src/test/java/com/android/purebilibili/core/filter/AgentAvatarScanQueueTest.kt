package com.android.purebilibili.core.filter

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AgentAvatarScanQueueTest {
    @Test
    fun displayedAvatarIsAnalyzedWhenItArrivesDuringACacheMiss() = runTest {
        val cacheStarted = CompletableDeferred<Unit>()
        val cacheResult = CompletableDeferred<String?>()
        val analyzed = mutableListOf<String>()
        val queue = AgentAvatarScanQueue<String>(this, { testScheduler.currentTime }) {
            analyzed += it
            it == "maid"
        }

        val preflight = requireNotNull(queue.enqueue("avatar") {
            cacheStarted.complete(Unit)
            cacheResult.await()
        })
        preflight.start()
        cacheStarted.await()
        assertSame(preflight, queue.enqueue("avatar", displayed = "maid"))
        cacheResult.complete(null)
        preflight.join()

        assertEquals(listOf("maid"), analyzed)
        assertEquals(listOf("avatar"), queue.matchingUrls(listOf("avatar", "other")))
        assertEquals(1L, queue.matchRevision.value)
        assertNull(queue.enqueue("avatar", displayed = "maid"))
    }

    @Test
    fun cacheTimeoutAllowsLaterDisplayAnalysisAndCachesTheNegativeVerdict() = runTest {
        val analyzed = mutableListOf<String>()
        val queue = AgentAvatarScanQueue<String>(this, { testScheduler.currentTime }) {
            analyzed += it
            false
        }
        requireNotNull(queue.enqueue("avatar") { awaitCancellation() }).join()
        assertEquals(emptyList<String>(), analyzed)
        assertNull(queue.enqueue("avatar") { error("Cache misses should be cooled down") })

        requireNotNull(queue.enqueue("avatar", displayed = "normal")).join()
        assertEquals(listOf("normal"), analyzed)
        assertEquals(0L, queue.matchRevision.value)
        assertNull(queue.enqueue("avatar", displayed = "normal"))
    }
}
