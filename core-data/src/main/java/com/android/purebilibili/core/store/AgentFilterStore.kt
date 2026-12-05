package com.android.purebilibili.core.store

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.android.purebilibili.data.repository.AgentFilterPolicy
import com.android.purebilibili.data.repository.AgentReason
import com.android.purebilibili.data.repository.AgentSignal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class AgentRecordSource { RULE, AUTOMATIC, MANUAL }

@Serializable
data class AgentRecord(
    val firstSeen: Long,
    val lastSeen: Long,
    val source: AgentRecordSource,
    val score: Int,
    val reasons: List<AgentReason>,
)

data class AgentFilterHit(
    val replyId: Long,
    val uid: Long,
    val score: Int,
    val reasons: List<AgentReason>,
    val remember: Boolean,
)

@Serializable
data class AgentFilterState(
    val enabled: Boolean = true,
    val policy: AgentFilterPolicy = AgentFilterPolicy(),
    val allowed: Set<Long> = emptySet(),
    val manual: Map<Long, AgentRecord> = emptyMap(),
    val automatic: Map<Long, AgentRecord> = emptyMap(),
    val recent: Map<Long, AgentRecord> = emptyMap(),
    val hiddenCount: Long = 0L,
    internal val seenReplyIds: List<Long> = emptyList(),
    internal val revision: Long = 0L,
) {
    internal fun updateAllowlist(added: Set<Long>, removed: Set<Long>): AgentFilterState {
        val accepted = added.filterTo(hashSetOf()) { it > 0L }
        return copy(
            allowed = allowed - removed + accepted,
            manual = manual - accepted,
            automatic = automatic - accepted,
            recent = recent - accepted,
        )
    }

    internal fun updateBlacklist(added: Set<Long>, removed: Set<Long>, now: Long): AgentFilterState {
        val accepted = added.filterTo(hashSetOf()) { it > 0L }
        val restored = removed.filterTo(hashSetOf()) { it in manual || it in automatic || it in recent }
        val nextManual = manual.toMutableMap()
        val nextRecent = (recent - restored).toMutableMap()
        for (uid in accepted) {
            val old = nextManual[uid] ?: automatic[uid] ?: recent[uid]
            val record = AgentRecord(old?.firstSeen ?: now, now, AgentRecordSource.MANUAL, 0, manualReasons)
            nextManual[uid] = record
            nextRecent[uid] = record
        }
        return copy(
            allowed = allowed + restored - accepted,
            manual = nextManual - (restored - accepted),
            automatic = automatic - restored - accepted,
            recent = nextRecent.keepMostRecent(),
        )
    }

    internal fun record(hits: Collection<AgentFilterHit>, fromRevision: Long, now: Long): AgentFilterState {
        if (!enabled || revision != fromRevision) return this
        val seen = seenReplyIds.toHashSet()
        val fresh = mutableListOf<Long>()
        val nextRecent = recent.toMutableMap()
        val nextAutomatic = automatic.toMutableMap()
        val nextManual = manual.toMutableMap()

        val hitsByUid = hits.asSequence().filter { it.replyId > 0L && it.uid > 0L && it.uid !in allowed }.groupBy { it.uid }
        for ((uid, accountHits) in hitsByUid) {
            val newReplies = accountHits.mapNotNull { it.replyId.takeIf(seen::add) }
            fresh += newReplies
            val old = manual[uid] ?: automatic[uid] ?: recent[uid]
            val confirmed = policy.rememberEnabled && uid !in manual && uid !in automatic
            val promotion = accountHits.firstOrNull { confirmed && it.remember && (newReplies.isNotEmpty() || old != null) }
            if (newReplies.isEmpty() && promotion == null) continue
            val detection = promotion ?: accountHits.maxBy { it.score }
            val record = when {
                uid in manual -> manual.getValue(uid).copy(lastSeen = now)
                uid in automatic -> automatic.getValue(uid).copy(lastSeen = now)
                else -> AgentRecord(
                    firstSeen = old?.firstSeen ?: now,
                    lastSeen = now,
                    source = if (promotion != null) AgentRecordSource.AUTOMATIC else AgentRecordSource.RULE,
                    score = detection.score,
                    reasons = detection.reasons,
                )
            }
            if (record.source == AgentRecordSource.MANUAL) nextManual[uid] = record
            if (record.source == AgentRecordSource.AUTOMATIC) nextAutomatic[uid] = record
            nextRecent[uid] = record
        }
        return copy(
            automatic = nextAutomatic,
            manual = nextManual,
            recent = nextRecent.keepMostRecent(),
            hiddenCount = hiddenCount + fresh.size,
            seenReplyIds = (seenReplyIds + fresh).takeLast(COMMENT_DEDUP_LIMIT),
        )
    }
}

private val manualReasons = listOf(AgentReason(AgentSignal.MANUAL_UID))
private const val RECENT_LIMIT = 100
const val COMMENT_DEDUP_LIMIT = 4096

private fun Map<Long, AgentRecord>.keepMostRecent(): Map<Long, AgentRecord> =
    if (size <= RECENT_LIMIT) this
    else entries.sortedByDescending { it.value.lastSeen }.take(RECENT_LIMIT).associate { it.toPair() }

/** Only IDs, rule matches and timestamps are persisted in Android's no-backup directory. */
object AgentFilterStore {
    private val dataKey = stringPreferencesKey("agent_filter")
    private val legacyEnabled = booleanPreferencesKey("content.hide_ai_replies")
    private val legacyAllowed = stringSetPreferencesKey("content.ai_reply_allowed_mids")
    private val legacyManual = stringSetPreferencesKey("content.ai_reply_confirmed_mids")
    private val json = Json { ignoreUnknownKeys = true }

    private fun store(context: Context) = MultiProcessPreferences.get(
        context, "agent_filter", listOf(legacyMigration(context.applicationContext)), excludeFromBackup = true,
    )

    private fun legacyMigration(context: Context) = object : DataMigration<Preferences> {
        override suspend fun shouldMigrate(currentData: Preferences): Boolean = currentData[dataKey] == null

        override suspend fun migrate(currentData: Preferences): Preferences {
            val legacy = MultiProcessPreferences.get(context, "content_display_prefs").data.first()
            fun readUids(key: Preferences.Key<Set<String>>) =
                legacy[key].orEmpty().mapNotNull { it.toLongOrNull()?.takeIf { uid -> uid > 0L } }.toSet()

            val allowed = readUids(legacyAllowed)
            val importedManual = (readUids(legacyManual) - allowed).associateWith {
                AgentRecord(0L, 0L, AgentRecordSource.MANUAL, 0, manualReasons)
            }
            val imported = AgentFilterState(enabled = legacy[legacyEnabled] ?: true, allowed = allowed, manual = importedManual)
            return currentData.toMutablePreferences().apply { this[dataKey] = json.encodeToString(imported) }
        }

        override suspend fun cleanUp() {
            MultiProcessPreferences.get(context, "content_display_prefs").edit {
                it.remove(legacyEnabled)
                it.remove(legacyAllowed)
                it.remove(legacyManual)
            }
        }
    }

    private fun decode(preferences: Preferences): AgentFilterState =
        preferences[dataKey]?.let { json.decodeFromString<AgentFilterState>(it) } ?: AgentFilterState()

    fun observe(context: Context): Flow<AgentFilterState> =
        store(context).data.map(::decode).distinctUntilChanged().flowOn(Dispatchers.Default)

    internal fun observeRules(context: Context): Flow<AgentReplyRules> = observe(context).map {
        AgentReplyRules(it.enabled, it.policy, it.allowed, it.manual.keys, it.automatic.keys, it.revision)
    }.distinctUntilChanged()

    private suspend fun update(context: Context, changeRules: Boolean, transform: (AgentFilterState) -> AgentFilterState) {
        withContext(Dispatchers.Default) {
            store(context).edit { prefs ->
                val old = decode(prefs)
                val next = transform(old)
                if (old != next) {
                    prefs[dataKey] = json.encodeToString(if (changeRules) next.copy(revision = old.revision + 1) else next)
                }
            }
        }
    }

    suspend fun setEnabled(context: Context, enabled: Boolean) = update(context, changeRules = true) { it.copy(enabled = enabled) }

    suspend fun editPolicy(context: Context, transform: (AgentFilterPolicy) -> AgentFilterPolicy) =
        update(context, changeRules = true) { it.copy(policy = transform(it.policy)) }

    suspend fun updateAllowlist(context: Context, added: Set<Long>, removed: Set<Long> = emptySet()) =
        update(context, changeRules = true) { it.updateAllowlist(added, removed) }

    suspend fun updateBlacklist(context: Context, added: Set<Long>, removed: Set<Long> = emptySet()) =
        update(context, changeRules = true) { it.updateBlacklist(added, removed, System.currentTimeMillis()) }

    suspend fun clearRecognition(context: Context) = update(context, changeRules = true) {
        it.copy(automatic = emptyMap(), recent = emptyMap(), revision = it.revision + 1)
    }

    suspend fun clearCount(context: Context) = update(context, changeRules = true) { it.copy(hiddenCount = 0L) }

    suspend fun record(context: Context, revision: Long, hits: Collection<AgentFilterHit>): Boolean {
        if (hits.isEmpty()) return true
        var accepted = false
        update(context, changeRules = false) { state ->
            accepted = state.enabled && state.revision == revision
            if (accepted) state.record(hits, revision, System.currentTimeMillis()) else state
        }
        return accepted
    }
}

internal data class AgentReplyRules(
    val enabled: Boolean,
    val policy: AgentFilterPolicy,
    val allowed: Set<Long>,
    val manual: Set<Long>,
    val automatic: Set<Long>,
    val revision: Long,
)
