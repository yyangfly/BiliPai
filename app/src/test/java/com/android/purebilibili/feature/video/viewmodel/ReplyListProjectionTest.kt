package com.android.purebilibili.feature.video.viewmodel

import com.android.purebilibili.core.store.ContentFilterSnapshot
import com.android.purebilibili.data.model.response.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReplyListProjectionTest {
    @Before
    fun setMainDispatcher() {
        Dispatchers.setMain(StandardTestDispatcher())
    }

    @After
    fun resetMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun unblockingRestoresRootAndChildrenFromLoadedSourceWithoutChangingCounts() = runTest {
        val child = ReplyItem(rpid = 2, member = ReplyMember(mid = "42"), content = ReplyContent(message = "普通回复"))
        val root = ReplyItem(rpid = 1, content = ReplyContent(message = "剧透"), replies = listOf(child), rcount = 50)
        val source = listOf(root)
        val projection = ReplyListProjection()
        val keywordRules = ContentFilterSnapshot(keywords = listOf("剧透"), keywordFilteringEnabled = true)
        assertTrue(projection.project(source, keywordRules).isEmpty())
        val childBlocked = projection.project(source, ContentFilterSnapshot(blockedMids = setOf(42)))
        assertEquals(50, childBlocked.single().rcount)
        assertTrue(childBlocked.single().replies!!.isEmpty())
        val restored = projection.project(source, ContentFilterSnapshot())
        assertEquals(listOf(root), restored)
        assertEquals(listOf(child), restored.single().replies)
        assertEquals(listOf(child), source.single().replies)
        // 切换内容身份后不能恢复上一条评论。
        val next = listOf(ReplyItem(rpid = 3))
        assertEquals(listOf(3L), projection.project(next, ContentFilterSnapshot()).map { it.rpid })
    }

    @Test
    fun allowlistingRestoresAgentCommentAndChildrenWithoutRefreshing() = runTest {
        val agent = ReplyItem(rpid = 2, root = 1, member = ReplyMember(mid = "42"), content = ReplyContent("本鲸看完啦"))
        val normal = ReplyItem(rpid = 3, root = 1, member = ReplyMember(mid = "99"), content = ReplyContent("普通回复"))
        val root = ReplyItem(rpid = 1, member = ReplyMember(mid = "42", uname = "大肥鱼"), replies = listOf(agent, normal), rcount = 9)
        val projection = ReplyListProjection()
        val source = listOf(root)
        val rules = ContentFilterSnapshot()
        val filtered = projection.project(source, rules).single()
        assertTrue(filtered.agentHiddenThreadRoot)
        assertEquals(listOf(normal), filtered.replies)
        assertEquals(9, filtered.rcount)
        assertEquals(source, projection.project(source, rules.copy(aiReplyAllowedMids = setOf(42))))
    }
}
