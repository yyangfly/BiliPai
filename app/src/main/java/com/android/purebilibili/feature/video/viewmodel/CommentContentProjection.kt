package com.android.purebilibili.feature.video.viewmodel

import com.android.purebilibili.core.filter.AgentAvatarScreening
import com.android.purebilibili.core.filter.commentContentFiltered
import com.android.purebilibili.core.store.ContentFilterSnapshot
import com.android.purebilibili.core.store.TokenManager
import com.android.purebilibili.data.model.response.ReplyItem
import com.android.purebilibili.data.repository.AgentFilterEngine
import com.android.purebilibili.data.repository.ReplyContentFilter
import com.android.purebilibili.data.repository.RepeatedReplyDetector
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

internal class ReplyListProjection(
    private val foldDetectedReplies: Boolean = false,
    private val preloadAvatars: Boolean = true,
) {
    private val detector = AgentFilterEngine()
    private val repeatedDetector = RepeatedReplyDetector()
    private var reportedAgentReplies = emptyMap<Long, Boolean>()

    data class Content(
        val items: List<ReplyItem>,
        val baseItems: List<ReplyItem> = emptyList(),
        val root: ReplyItem? = null,
        val anchor: ReplyItem? = null,
    ) {
        fun hasSameSources(other: Content?) = other != null &&
            items === other.items && baseItems === other.baseItems && root === other.root && anchor === other.anchor
    }

    private var source: Content? = null
    private var rules: ContentFilterSnapshot? = null
    private var author = 0L
    private var viewer = 0L
    private var keepsThreadContext = false
    private var output = Content(emptyList())
    private var avatarRevision = 0L
    private var avatarSource: Content? = null
    private var avatarRulesRevision = -1L

    suspend fun project(
        items: List<ReplyItem>,
        snapshot: ContentFilterSnapshot,
        upMid: Long = 0L,
    ): List<ReplyItem> = project(Content(items), snapshot, upMid).items

    suspend fun project(
        content: Content,
        snapshot: ContentFilterSnapshot,
        upMid: Long = 0L,
        currentMid: Long = TokenManager.accountIdentity.value.mid ?: 0L,
        keepThreadContext: Boolean = false,
    ): Content {
        val avatarEnabled = AgentAvatarScreening.isEnabled(snapshot)
        val imageRevision = if (avatarEnabled) AgentAvatarScreening.matchRevision.value else 0L
        if (content.hasSameSources(source) && rules == snapshot && author == upMid && viewer == currentMid &&
            keepsThreadContext == keepThreadContext && avatarRevision == imageRevision
        ) return output

        val evidence = content.items.asSequence() + content.baseItems.asSequence() +
            sequenceOf(content.root, content.anchor).filterNotNull()
        val preflight = avatarEnabled && preloadAvatars &&
            (!content.hasSameSources(avatarSource) || avatarRulesRevision != snapshot.aiReplyRevision)
        avatarSource = content.takeIf { avatarEnabled }
        avatarRulesRevision = snapshot.aiReplyRevision
        val avatarMatches = AgentAvatarScreening.matchedAuthors(evidence, snapshot, currentMid, preflight)
        val filter = ReplyContentFilter(
            snapshot, evidence, upMid, currentMid, foldDetectedReplies, detector, repeatedDetector, recordHits = true,
            avatarMatchedAuthors = avatarMatches,
        )
        val next = Content(
            items = filter.filter(content.items),
            baseItems = filter.filter(content.baseItems),
            root = content.root?.let { filter.filter(it, keepThreadContext, isThreadRoot = keepThreadContext) },
            anchor = content.anchor?.let { filter.filter(it, keepThreadContext, retainAgentContext = keepThreadContext) },
        )
        val newHits = filter.hiddenAgentReplies.values.filter {
            val previousHit = reportedAgentReplies[it.replyId]
            previousHit == null || (it.remember && !previousHit)
        }
        if (filter.persistAgentHits(newHits)) {
            reportedAgentReplies = filter.hiddenAgentReplies.mapValues { it.value.remember }
        }
        output = next
        source = content
        rules = snapshot
        author = upMid
        viewer = currentMid
        keepsThreadContext = keepThreadContext
        avatarRevision = imageRevision
        return output
    }
}

internal fun StateFlow<CommentUiState>.filteredComments(scope: CoroutineScope): StateFlow<CommentUiState> {
    val replies = ReplyListProjection(foldDetectedReplies = true)
    return commentContentFiltered(scope) { state, rules ->
        val content = replies.project(ReplyListProjection.Content(state.replies), rules, state.upMid, state.currentMid)
        state.copy(replies = content.items.toImmutableList())
    }
}

internal fun StateFlow<SubReplyUiState>.filteredSubReplies(scope: CoroutineScope): StateFlow<SubReplyUiState> {
    val replies = ReplyListProjection(foldDetectedReplies = true)
    return commentContentFiltered(scope) { state, rules ->
        val content = replies.project(
            ReplyListProjection.Content(state.items, state.baseItems, state.rootReply, state.conversationAnchor),
            rules,
            state.upMid,
            keepThreadContext = true,
        )
        state.copy(
            items = content.items.toImmutableList(),
            baseItems = content.baseItems.toImmutableList(),
            rootReply = content.root,
            conversationAnchor = content.anchor,
        )
    }
}
