package com.Android.purebilibili.feature.comment

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.purebilibili.core.store.ContentFilterSnapshot
import com.android.purebilibili.data.model.response.ReplyContent
import com.android.purebilibili.data.model.response.ReplyItem
import com.android.purebilibili.data.model.response.ReplyMember
import com.android.purebilibili.data.repository.AgentCustomRules
import com.android.purebilibili.data.repository.ReplyContentFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AgentFilterAndroidTest {
    @Test
    fun defaultRulesInitializeAndFilterOnAndroid() {
        val initial = ReplyContentFilter(ContentFilterSnapshot(), emptySequence(), currentMid = 0)
        assertTrue(initial.filter(emptyList()).isEmpty())

        val viewer = ReplyItem(
            rpid = 1, mid = 101, member = ReplyMember(uname = "观众"), content = ReplyContent("原声好听"),
        )
        val agent = ReplyItem(
            rpid = 2, mid = 102, member = ReplyMember(uname = "大肥鱼"), content = ReplyContent("本鲸看完了"),
        )
        val replies = listOf(viewer, agent)
        val filter = ReplyContentFilter(ContentFilterSnapshot(), replies.asSequence(), currentMid = 0)
        assertEquals(listOf(viewer), filter.filter(replies))
    }

    @Test
    fun countedNicknameRulesKeepTheirComplexityLimit() {
        assertTrue(AgentCustomRules.isValidNicknamePattern("鲸{2,4}"))
        assertFalse(AgentCustomRules.isValidNicknamePattern("(鲸{64}){64}"))
    }
}
