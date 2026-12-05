package com.android.purebilibili.core.store

import com.android.purebilibili.data.repository.AgentReason
import com.android.purebilibili.data.repository.AgentSignal
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AgentFilterStoreTest {
    @Test
    fun confirmedUidsAndTimestampsSurviveSerializationAndLaterHits() {
        val weak = hit(1, 42, remember = false)
        val strong = hit(2, 42, remember = true)
        val first = AgentFilterState().record(listOf(weak), 0L, 150L)
        assertTrue(first.automatic.isEmpty())
        val confirmed = first.record(listOf(strong, strong), 0L, 300L)
        val saved = Json.decodeFromString<AgentFilterState>(Json.encodeToString(confirmed))
        assertEquals(confirmed, saved)
        val record = saved.automatic.getValue(42L)
        assertEquals(AgentRecordSource.AUTOMATIC, record.source)
        assertEquals(150L, record.firstSeen)
        assertEquals(300L, record.lastSeen)
        assertEquals(strong.reasons, record.reasons)
        assertEquals(2L, saved.hiddenCount)
        assertEquals(saved, saved.record(listOf(weak, strong), 0L, 500L))

        val later = saved.record(listOf(hit(3, 42, remember = false)), 0L, 800L)
        assertEquals(800L, later.automatic.getValue(42L).lastSeen)
        assertEquals(record.reasons, later.automatic.getValue(42L).reasons)
    }

    @Test
    fun removingABlockRestoresTheAuthorAndRejectsPendingAutoDetection() {
        val weak = hit(1, 45, remember = false)
        val state = AgentFilterState().record(listOf(weak), 0L, 100L)
        val manual = state.updateBlacklist(added = setOf(45, 80), removed = emptySet(), now = 200L)
        assertEquals(100L, manual.manual.getValue(45L).firstSeen)
        assertEquals(AgentRecordSource.MANUAL, manual.manual.getValue(45L).source)
        val restored = manual.updateBlacklist(added = emptySet(), removed = setOf(45L), now = 300L).copy(revision = 1L)
        assertEquals(setOf(45L), restored.allowed)
        assertEquals(setOf(80L), restored.manual.keys)
        val stale = restored.record(listOf(hit(2, 80, remember = true)), 0L, 500L)
        val whitelisted = restored.record(listOf(hit(2, 45, remember = true)), 1L, 500L)
        assertEquals(restored, stale)
        assertEquals(restored, whitelisted)
    }

    @Test
    fun anExistingWeakMatchCanBePromotedWithoutCountingItAgain() {
        val state = AgentFilterState().record(listOf(hit(1, 42, remember = false)), 0L, 100L)
        val promoted = state.record(listOf(hit(1, 42, remember = true)), 0L, 200L)
        assertEquals(1L, promoted.hiddenCount)
        assertEquals(AgentRecordSource.AUTOMATIC, promoted.automatic.getValue(42L).source)

        val cleared = promoted.copy(automatic = emptyMap(), recent = emptyMap(), revision = 1L)
        assertEquals(cleared, cleared.record(listOf(hit(1, 42, remember = true)), 1L, 300L))
        val reset = cleared.copy(hiddenCount = 0L, revision = 2L)
        assertEquals(reset, reset.record(listOf(hit(1, 42, remember = true)), 2L, 400L))
        assertEquals(1L, reset.record(listOf(hit(2, 42, remember = true)), 2L, 500L).hiddenCount)
    }

    private fun hit(id: Long, uid: Long, remember: Boolean) = AgentFilterHit(
        replyId = id,
        uid = uid,
        score = if (remember) 126 else 70,
        reasons = listOf(AgentReason(AgentSignal.NICKNAME, "大肥鱼"), AgentReason(
            if (remember) AgentSignal.COMMENT_DECLARATION else AgentSignal.COMMENT_PERSONA,
        )),
        remember = remember,
    )
}
