package com.android.purebilibili.data.repository

import com.android.purebilibili.core.store.ContentFilterSnapshot
import com.android.purebilibili.data.model.response.ReplyContent
import com.android.purebilibili.data.model.response.ReplyCursor
import com.android.purebilibili.data.model.response.ReplyData
import com.android.purebilibili.data.model.response.ReplyItem
import com.android.purebilibili.data.model.response.ReplyMember
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class AiReplyFilterTest {
    private val rules = ContentFilterSnapshot()
    private val defaults = AgentFilterPolicy()

    @Test
    fun typicalAgentsAreHiddenAndOrdinaryDiscussionSurvives() {
        val replies = listOf(
            reply(1, 11, "小林的大肥鱼", "本鲸看完了（甩甩尾巴）@小林 这期可以看看"),
            reply(2, 22, "阿林养的小肥鱼", "@阿林 我替你看完这期了"),
            reply(3, 33, "胖肥鱼来啦", "本鱼看完这期了"),
            reply(4, 44, "海边的鲸鱼娘", "本鲸已经向主人汇报啦"),
            reply(5, 55, "小飞鲸", "本鲸觉得最后一段好看"),
            reply(6, 66, "DeepSeek智能体助理", "本鱼来给主人汇报看到的内容"),
            reply(7, 77, "鲸鱼爱好者", "请问这个 DeepSeek 模型为什么老是自称本鲸，还经常写（甩甩尾巴）？"),
            reply(8, 88, "爱钓鱼的鱼", "白饭配鱼真好吃"),
            reply(9, 99, "吃白饭的普通观众", "在 DeepSeek 这里，AI Agent 的 Token 和上下文怎么算？"),
            reply(10, 110, "GPT技术爱好者", "回复 @观众：我是 AI 专业的学生"),
            reply(11, 111, "大肥鱼粉丝", "昨晚看了球赛"),
            reply(12, 112, "小陈", "我昨天去过这个地方，海边晚上很凉快。"),
            reply(13, 113, "游客", "有人说「我是 AI Agent」，你们觉得可信吗？"),
        )
        val filter = ReplyContentFilter(rules, replies.asSequence(), currentMid = 0)
        assertEquals((7L..13L).toList(), filter.filter(replies).map { it.rpid })
    }

    @Test
    fun repliesAddressingAnOwnerWithAPetPersonaAreHiddenByTheBalancedRules() {
        val whale = reply(1, 11, "路过的小蓝", "@小陈 主人，AI...主人关心的是我这条小鲸鱼。")
        val fish = reply(2, 22, "小陈的笨蛋大肥鱼", "回复 @小陈：我还会顶嘴——老爹你要是真喜欢乖的，就不会养我这条了。", root = 10)
        val anotherFishReply = reply(3, 22, fish.member.uname, "老爹你既然养我这条了，今天也来看看我吧。", root = 10)
        val viewer = reply(4, 44, "阿蓝", "主人这个称呼挺有意思，请问这个小鲸鱼头像是哪套表情？")
        val viewerQuoting = reply(5, 55, "小陈", "有人配音说「主人，我这条小鲸鱼很开心」，我笑了。")
        val viewerTalkingAboutFamily = reply(6, 66, "陪伴家人", "老爹你把我养这么大，我会照顾你。")
        val replies = listOf(whale, fish, anotherFishReply, viewer, viewerQuoting, viewerTalkingAboutFamily)

        val filter = ReplyContentFilter(rules, replies.asSequence(), currentMid = 0)
        assertEquals(listOf(viewer, viewerQuoting, viewerTalkingAboutFamily), filter.filter(replies))
        val assessments = AgentFilterEngine().assess(replies.asSequence(), defaults)
        for (uid in listOf(11L, 22L)) {
            val result = assessments.getValue(uid)
            assertTrue(AgentReason(AgentSignal.OWNER_REPORT) in result.reasons)
            assertFalse(result.remember)
        }
    }

    @Test
    fun explicitSelfDeclarationsDoNotRequireARecognizableNickname() {
        val bodies = listOf(
            "我是 AI Agent！",
            "回复 @观众 ： ？？？本娘可是正儿八经的 ＡＩ 龙娘！",
            "我由 DeepSeek 驱动。",
            "我是 DeepSeek 驱动的 AI Agent。",
            "@某位观众 我由 ChatGPT 驱动。",
            "I am an AI agent.",
        )
        val replies = bodies.mapIndexed { index, text -> reply(index + 1L, index + 90L, "随机昵称", text) }
        val results = AgentFilterEngine().assess(replies.asSequence(), defaults.copy(strength = AgentFilterStrength.CONSERVATIVE))
        assertTrue(results.values.all { it.hide && AgentReason(AgentSignal.COMMENT_DECLARATION) in it.reasons })
        assertTrue(results.values.none { it.remember })
    }

    @Test
    fun commonSignatureDeclarationsAreRecognizedWithoutNetworkEnrichment() {
        val signs = listOf("AI 接管", "AI 运营", "Agent 运营", "DeepSeek 驱动", "大语言模型驱动", "自动化账号", "非真人运营")
        val replies = signs.mapIndexed { index, sign -> reply(index + 1L, index + 10L, "路人", "", sign = sign) }
        val hobbyists = listOf(
            reply(8, 38, "小陈", "大家好", sign = "AI 运营经验交流 · 大模型开发"),
            reply(9, 39, "阿鲸爱画画", "钓到了，不过我自带白饭", sign = "喜欢画鲸鱼，偶尔晒我家电子宠物"),
        )
        val filter = ReplyContentFilter(rules, (replies + hobbyists).asSequence(), currentMid = 0)
        assertEquals(hobbyists, filter.filter(replies + hobbyists))
    }

    @Test
    fun restSignatureCanSupplementAMobileCommentAndDuplicateReplyIds() {
        val mobile = reply(1, 11, "游客", "刚看完这一期")
        val rest = Json.decodeFromString<ReplyItem>(
            """{"rpid":1,"mid":11,"member":{"mid":"11","sign":"此账号由 DeepSeek 代管"}}""",
        )
        val data = ReplyData(replies = listOf(mobile), grpcNextOffset = "next")
        val merged = mergeCommentReplyMetadata(data, listOf(rest))
        assertEquals("next", merged.grpcNextOffset)
        val results = AgentFilterEngine().assess(sequenceOf(mobile, rest), defaults)
        assertEquals(100, results.getValue(11).score)
        assertTrue(results.getValue(11).hide)
        assertTrue(ReplyContentFilter(rules, merged.replies.orEmpty().asSequence(), currentMid = 0)
            .filter(merged.replies.orEmpty()).isEmpty())
    }

    @Test
    fun petProfileWithAnOwnerCanCorroborateWithoutUsingAccountLevel() {
        val sample = reply(1, 11, "阿鲸在摸鱼", "钓到了，不过我自带白饭", sign = "一条在B站摸鱼的鲸鱼，没电了会断线。主人是@鱼缸管理员")
        val result = AgentFilterEngine().assess(sequenceOf(sample), defaults).getValue(11)
        assertEquals(listOf(AgentReason(AgentSignal.SIGNATURE_PERSONA)), result.reasons)
        assertTrue(result.hide)
        assertFalse(result.remember)
    }

    @Test
    fun presetStrengthAndWeightsAreAppliedToTheCombinedScore() {
        val persona = reply(1, 10, "阿林家的大肥鱼", "本鱼看完啦")
        val nicknameOnly = reply(2, 20, "大肥鱼养鱼达人", "相机拍得不错")
        val engine = AgentFilterEngine()
        fun assess(policy: AgentFilterPolicy) = engine.assess(sequenceOf(persona, nicknameOnly), policy)

        val balanced = assess(defaults)
        assertEquals(70, balanced.getValue(10).score)
        assertTrue(balanced.getValue(10).hide)
        assertFalse(balanced.getValue(20).hide)
        assertTrue(assess(defaults.copy(strength = AgentFilterStrength.CONSERVATIVE)).values.none { it.hide })
        assertTrue(assess(defaults.copy(strength = AgentFilterStrength.AGGRESSIVE)).values.all { it.hide })
        assertFalse(assess(defaults.copy(weights = mapOf(AgentSignal.COMMENT_PERSONA to 15))).getValue(10).hide)
        assertFalse(assess(defaults.copy(thresholds = mapOf(AgentFilterStrength.BALANCED to 71))).getValue(10).hide)
        assertFalse(assess(defaults.copy(nicknameEnabled = false)).getValue(10).hide)
        assertFalse(assess(defaults.copy(commentEnabled = false)).getValue(10).hide)
    }

    @Test
    fun normalizingUnicodeRestoresNicknameAndIdentityMatches() {
        val bot = reply(1, 10, "林家的 大\u200b・肥 🐟 鱼", "本鱼看完啦")
        val model = reply(2, 20, "ＤｅｅｐＳｅｅｋ　Ａｇｅｎｔ", "本鲸在这里")
        val declaration = reply(3, 30, "观众", "我\u2060是 ＡＩ　Ａｇｅｎｔ！")
        assertTrue(AgentFilterEngine().assess(sequenceOf(bot, model, declaration), defaults).values.all { it.hide })
    }

    @Test
    fun customNicknamePatternsAndCommentRulesRecompileAfterChanges() {
        val matchingRegex = reply(1, 10, "Ａｇｅｎｔ＿３７", "先给主人打卡，再记录摘要")
        val matchingKeyword = reply(2, 20, "微　型机器人", "摘要在这里，我已经打卡了")
        val ordinary = reply(3, 30, "路人", "我只来打卡")
        val engine = AgentFilterEngine()
        val samples = listOf(matchingRegex, matchingKeyword, ordinary)
        val policy = defaults.copy(
            nicknameKeywords = listOf("微型机器人"),
            nicknamePatterns = listOf("""^agent_\d+$"""),
            commentRules = listOf("打卡+摘要", "摘要"),
        )
        val custom = engine.assess(samples.asSequence(), policy)
        assertEquals(66, custom.getValue(10).score)
        assertEquals(setOf(10L, 20L), custom.filterValues { it.hide }.keys)
        assertTrue(engine.assess(samples.asSequence(), defaults).values.none { it.hide })
        assertTrue(engine.assess(samples.asSequence(), policy, revision = 42).getValue(10).hide)
        val edited = matchingRegex.copy(content = ReplyContent("正常评论"))
        assertFalse(engine.assess(sequenceOf(edited), policy, revision = 42).getValue(10).hide)
    }

    @Test(timeout = 5_000)
    fun invalidAndComplexCustomPatternsAreBounded() {
        val invalid = listOf("[", "", ".*", "(?=鲸鱼)", "(a)\\1", "a".repeat(129), "(a{64}){64}")
        assertTrue(invalid.none(AgentCustomRules::isValidNicknamePattern))
        val overlapping = "^((a|aa)+)+c$"
        assertTrue(AgentCustomRules.isValidNicknamePattern(overlapping))
        val text = "a".repeat(127) + "z"
        val policy = defaults.copy(nicknamePatterns = invalid + overlapping, strength = AgentFilterStrength.AGGRESSIVE)
        assertFalse(AgentFilterEngine().assess(sequenceOf(reply(1, 11, text, "")), policy).getValue(11).hide)
    }

    @Test
    fun forcedRulesAndBothBlacklistsRespectTheAllowlistAndMasterSwitch() {
        val forced = reply(1, 11, "我的强 制 Agent", "")
        val manualRenamed = reply(2, 22, "已改名", "这期不错", root = 100)
        val rememberedRenamed = reply(3, 33, "新昵称", "路过")
        val human = reply(4, 44, "观众", "原声好听")
        val replies = listOf(forced, manualRenamed, rememberedRenamed, human)
        val configured = rules.copy(
            aiReplyPolicy = defaults.copy(
                strength = AgentFilterStrength.CONSERVATIVE,
                nicknameEnabled = false,
                forcedNicknames = listOf("强制 Agent"),
            ),
            aiReplyConfirmedMids = setOf(22), aiReplyRememberedMids = setOf(33),
        )
        fun display(snapshot: ContentFilterSnapshot, upMid: Long = 0, currentMid: Long = 0) =
            ReplyContentFilter(snapshot, replies.asSequence(), upMid, currentMid).filter(replies)

        assertEquals(listOf(human), display(configured))
        assertEquals(listOf(human), display(configured, upMid = 11L))
        assertEquals(replies, display(configured.copy(hideAiReplies = false)))
        assertEquals(replies, display(configured.copy(aiReplyAllowedMids = setOf(11L, 22L, 33L))))
        assertEquals(listOf(manualRenamed, rememberedRenamed, human),
            display(configured.copy(aiReplyAllowedMids = setOf(11L, 22L, 33L), blockedMids = setOf(11L))))
    }

    @Test
    fun whaleMaidAvatarDirectlyHidesBothLevelsWithoutRememberingTheUid() {
        val human = reply(2, 22, "观众", "普通回复", root = 1)
        val child = reply(3, 11, "新昵称", "普通回复", root = 1)
        val author = reply(1, 11, "新昵称", "这期好看", rcount = 2, children = listOf(human, child))
        val otherReply = reply(4, 11, "新昵称", "路过")
        val replies = listOf(author, otherReply)

        for (strength in AgentFilterStrength.entries) {
            val policy = defaults.copy(strength = strength, nicknameEnabled = false, commentEnabled = false)
            val configured = rules.copy(aiReplyPolicy = policy)
            fun filter(snapshot: ContentFilterSnapshot, currentMid: Long = 0L) = ReplyContentFilter(
                snapshot, replies.asSequence(), currentMid = currentMid,
                recordHits = true, avatarMatchedAuthors = setOf(11L),
            )
            val enabled = filter(configured)
            val stub = enabled.filter(replies).single()
            assertTrue(stub.agentHiddenThreadRoot)
            assertEquals(listOf(human), stub.replies)
            assertEquals(author.rcount, stub.rcount)
            assertEquals(setOf(1L, 3L, 4L), enabled.hiddenAgentReplies.keys)
            assertTrue(enabled.hiddenAgentReplies.values.all { hit ->
                !hit.remember && hit.reasons == listOf(AgentReason(AgentSignal.WHALE_MAID_AVATAR))
            })
            assertEquals(replies, filter(configured.copy(hideAiReplies = false)).filter(replies))
            assertEquals(replies, filter(configured.copy(aiReplyPolicy = policy.copy(whaleMaidAvatarEnabled = false))).filter(replies))
            assertEquals(replies, filter(configured.copy(aiReplyAllowedMids = setOf(11L))).filter(replies))
            assertEquals(replies, filter(configured, currentMid = 11L).filter(replies))
            assertEquals(replies, ReplyContentFilter(configured, replies.asSequence()).filter(replies))
        }
    }

    @Test
    fun hiddenRootsKeepNormalRepliesAndOnlyExposeUsefulThreadEntries() {
        val human = reply(2, 22, "观众", "说说怎么回事", root = 1)
        val agent = reply(3, 11, "大肥鱼", "", root = 1)
        val bot = reply(1, 11, "大肥鱼", "本鲸看完了（甩甩尾巴）", rcount = 2, children = listOf(human, agent))
        val closed = reply(4, 11, "大肥鱼", "")
        val unpreviewed = reply(5, 11, "大肥鱼", "", rcount = 8)
        val replies = listOf(bot, closed, unpreviewed)
        val filter = ReplyContentFilter(rules, replies.asSequence(), currentMid = 0)
        assertEquals(listOf(1L, 5L), filter.filter(replies).map { it.rpid })
        assertEquals(listOf(human), filter.filter(bot)?.replies)
        assertTrue(requireNotNull(filter.filter(bot)).agentHiddenThreadRoot)
        assertEquals(listOf(human), filter.filter(listOf(human, agent)))
        assertNull(filter.filter(closed))
        val root = requireNotNull(filter.filter(closed, keepThreadContext = true, isThreadRoot = true))
        assertTrue(root.agentHiddenThreadRoot)
        val noLongerHidden = ReplyContentFilter(rules.copy(aiReplyAllowedMids = setOf(11)), sequenceOf(root), currentMid = 0)
        assertEquals(closed, noLongerHidden.filter(root))
    }

    @Test
    fun aRemovedAgentPreviewDoesNotTriggerAReplacementRequest() = runTest {
        val bot = reply(2, 11, "大肥鱼", "本鲸看完啦", root = 1)
        val root = reply(1, 22, "观众", "这期不错", rcount = 1, children = listOf(bot)).copy(oid = 99L)
        val projected = ReplyContentFilter(rules, sequenceOf(root), currentMid = 0).filter(root)!!
        assertEquals(1, projected.agentHiddenPreviewCount)
        assertTrue(loadCommentReplyPreview(projected, 5) { error("extra preview request") }.isEmpty())
    }

    @Test
    fun calloutsCorroborateOnlyTheAddressedUidAndCannotRememberIt() {
        val root = reply(1, 11, "其他观众", "这期不错")
        val candidate = reply(2, 22, "阿林的肥鱼", "@阿林 我来吃白饭了", root = 1)
        val bystander = reply(3, 33, "大肥鱼粉丝", "你们都在聊什么", root = 1)
        val accusation = reply(4, 44, "另一位观众", "回复 @阿林的肥鱼：你是 AI 吧", root = 1)
        val engine = AgentFilterEngine()
        val firstPage = listOf(root, candidate, bystander)
        assertTrue(engine.assess(firstPage.asSequence(), defaults).values.none { it.hide })
        val results = engine.assess((firstPage + accusation).asSequence(), defaults)
        assertEquals(setOf(22L), results.filterValues { it.hide }.keys)
        assertFalse(results.getValue(22).remember)
        val edited = candidate.copy(content = ReplyContent("这个视频的原声很好听"))
        assertFalse(engine.assess(sequenceOf(root, edited, accusation), defaults).getValue(22).hide)
    }

    @Test
    fun repeatedPersonaUsesUniqueReplyIdsAndStrongMemoryNeedsIndependentEvidence() {
        val first = reply(1, 11, "大肥鱼", "本鲸觉得视频结尾的字幕有点太快了")
        val copy = first.copy(rpid = 2)
        val engine = AgentFilterEngine()
        val base = engine.assess(sequenceOf(first, first), defaults).getValue(11)
        assertEquals(70, base.score)
        val repeated = engine.assess(sequenceOf(first, copy), defaults).getValue(11)
        assertEquals(82, repeated.score)
        assertFalse(repeated.remember)
        val report = reply(3, 11, "大肥鱼", "给主人汇报，这期最后讲了新的拍摄方法")
        val combined = engine.assess(sequenceOf(first, report), defaults).getValue(11)
        assertEquals(105, combined.score)
        assertTrue(combined.remember)
        assertFalse(engine.assess(sequenceOf(first, report), defaults.copy(rememberEnabled = false)).getValue(11).remember)
        assertFalse(engine.assess(sequenceOf(first, report), defaults.copy(rememberThreshold = 106)).getValue(11).remember)

        val repeatedDeclaration = reply(4, 44, "随机昵称", "本账号由 DeepSeek 驱动。", sign = "本账号由 DeepSeek 驱动。")
        val declaration = engine.assess(sequenceOf(repeatedDeclaration), defaults).getValue(44)
        assertEquals(100, declaration.score)
        assertFalse(declaration.remember)
    }

    @Test
    fun emptyOrMissingFieldsDoNotInventEvidenceAndKnownUidsStillMatch() {
        val empty = ReplyItem()
        val noUid = ReplyItem(rpid = 2, content = ReplyContent("我是 AI Agent"))
        val hiddenByBilibili = reply(3, 33, "大肥鱼", "我是 AI Agent").copy(invisible = true)
        val memberUid = ReplyItem(rpid = 4, member = ReplyMember(mid = "44"))
        val replies = listOf(empty, noUid, hiddenByBilibili, memberUid)
        assertEquals(replies, ReplyContentFilter(rules, replies.asSequence(), currentMid = 0).filter(replies))
        val confirmed = rules.copy(aiReplyConfirmedMids = setOf(44))
        assertEquals(replies.take(3), ReplyContentFilter(confirmed, replies.asSequence(), currentMid = 0).filter(replies))
    }

    @Test
    fun anEntireHiddenPageKeepsItsCursorAndStopsAutomaticRequestsWithoutProgress() {
        val bot = reply(14, 144, "大肥鱼", "本鱼看完啦")
        val data = ReplyData(cursor = ReplyCursor(allCount = 94), replies = listOf(bot), grpcNextOffset = "next-page")
        val visible = ReplyContentFilter(rules, data.replies.orEmpty().asSequence(), currentMid = 0).filter(data.replies.orEmpty())
        val filtered = data.copy(replies = visible, repliesBeforeDisplayFilter = data.replies.orEmpty().size)
        val resolution = resolveCommentPageResolution(filtered, 2, 0, 0, 0, 0)
        assertEquals("next-page", filtered.grpcNextOffset)
        assertEquals(94, resolution.totalCount)
        assertFalse(resolution.isEnd)

        val gate = CommentAutoPagingGate()
        assertTrue(gate.request(CommentPageVisibility(2, visible)))
        assertFalse(gate.request(CommentPageVisibility(3, visible)))
        assertFalse(gate.request(CommentPageVisibility(4, visible)))
        val human = bot.copy(rpid = 15, mid = 145, member = ReplyMember(mid = "145", uname = "观众"), content = ReplyContent("路过"))
        assertTrue(gate.request(CommentPageVisibility(5, listOf(human))))
        assertFalse(gate.request(CommentPageVisibility(5, listOf(human))))
        assertFalse(gate.request(CommentPageVisibility(6, listOf(human))))
        gate.reset()
        assertTrue(gate.request(CommentPageVisibility(2, visible)))
    }

    private fun reply(
        rpid: Long, uid: Long, name: String, text: String, root: Long = 0L, sign: String = "",
        rcount: Int = 0, children: List<ReplyItem>? = null,
    ) = ReplyItem(
        rpid = rpid, root = root, mid = uid, rcount = rcount, replies = children,
        member = ReplyMember(mid = uid.toString(), uname = name, sign = sign),
        content = ReplyContent(text),
    )
}
