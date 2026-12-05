package com.android.purebilibili.data.repository

import com.android.purebilibili.data.model.response.ReplyItem

private const val MAX_PROFILE_LENGTH = 128
private const val MAX_COMMENT_LENGTH = 1024
private val petNickname = Regex("大肥鱼|小肥鱼|肥鱼|肥鲸|小飞鲸|鲸鱼娘|鲸娘")
private val modelNickname = Regex(
    "(?:deepseek|深度求索|gpt|ai).{0,8}(?:agent|bot|智能体|助手|龙娘|鲸娘|桌宠|电子宠物)|" +
        "(?:agent|bot|智能体|桌宠|电子宠物).{0,5}(?:deepseek|深度求索|gpt|ai)",
)
private const val CLAUSE = """(?:^|[。！？!?；;|.\n])\s*"""
private const val END_OF_CLAUSE = """(?=$|\s*[。！!，,；;|.\n])"""
private const val AI_OPERATOR = """(?:ai|agent|(?:deep\s*seek|深度求索|chatgpt|gpt|claude|通义千问|豆包)(?:\s*模型)?|(?:大)?语言模型|大模型|智能体|机器人|人工智能)"""
private val accountDeclaration = Regex(
    CLAUSE + """(?:[本此该]?(?:账号|帐号|账户|号)\s*(?:由|是)?\s*)?""" +
        AI_OPERATOR + """\s*(?:接管|(?:自动|代)?运营|代管|驱动|自动评论|自动回复|打理)""" +
        END_OF_CLAUSE + "|" + CLAUSE + """(?:本|此|该)?(?:账号|帐号|账户|号)\s*由\s*""" +
        AI_OPERATOR + """\s*(?:负责|进行)\s*(?:运营|打理|回复|评论)""" + END_OF_CLAUSE,
)
private val nonHumanDeclaration = Regex(
    CLAUSE + """(?:[本此该]?(?:账号|帐号|账户|号)\s*(?:是|为)?\s*)?""" +
        """(?:自动化账号|非真人运营)""" + END_OF_CLAUSE,
)
private val selfDeclaration = Regex(
    CLAUSE + """(?:我|本娘|本酱|本人)\s*(?:就是|可是|是)\s*(?:正儿八经的|真正的|一[个只条名])?\s*""" +
        """(?:ai(?:\s*agent|\s*智能体)?|人工智能|智能体|大模型|(?:大)?语言模型)""" +
        """(?:\s*(?:龙娘|鲸娘|桌宠|电子宠物|助手))?""" + END_OF_CLAUSE + "|" +
        CLAUSE + """i\s*(?:am|'m)\s+(?:an?\s+)?(?:ai\s+(?:agent|bot)|(?:large\s+)?language model)""" + END_OF_CLAUSE,
)
private val selfModelDeclaration = Regex(
    CLAUSE + """(?:我|本人|本娘|本酱)\s*由\s*""" + AI_OPERATOR + """\s*驱动""" + END_OF_CLAUSE + "|" +
        CLAUSE + """(?:我|本人|本娘|本酱)\s*是\s*(?:一个\s*)?由?\s*""" + AI_OPERATOR +
        """\s*驱动的\s*(?:ai(?:\s*agent)?|智能体|机器人|电子宠物)""" + END_OF_CLAUSE,
)
private val petProfile = Regex(CLAUSE + """(?:我是|一[条只])[^。；;\n]{0,24}(?:肥鱼|鲸鱼|鲸娘|电子宠物|桌宠)""")
private val profileOwner = Regex("""主人(?:是|叫)?\s*[:@]|主人的""")
private val selfPersona = Regex(
    CLAUSE + """(?:@[^\s@:，,。！!?？]{1,24}\s+)?(?:\([^()]{1,30}\)\s*)?""" +
        """本(?:鲸|肥鱼|大肥鱼|鱼(?!塘|鱼|子|身|来|就|质|周|期|月|年|次|地|人|片|视频))""",
)
private val petAction = Regex("""\([^()]{0,14}(?:尾巴|吐泡泡|甩鳍|拍肚子)[^()]{0,10}\)""")
private val ownerReport = Regex("""(?:替主人(?:刷|看|记|挑)|(?:给|跟|向)主人汇报|主人[，,:！!]?\s*.{0,10}(?:看完|总结|汇报))""")
private val ownerAddress = Regex("""(?:^|[。！？!?；;.，,：:—\n])\s*(?:主人|老爹|妈咪)\s*(?:你|[，,:：!！?？.…~～])""")
private val petSelfReference = Regex("""(?:我这[条只]|我是(?:一[条只])?)[大小蓝]{0,3}(?:鲸鱼|肥鱼|肥鲸|鲸娘)""")
private val raisedFishSelfReference = Regex("""(?:养|喂)我这[条只](?:[鱼鲸]|(?=了|吧|[。！？!?.,，\s]|$))""")
private val linkedReport = Regex("""替你(?:刷|看|记|挑)|给你汇报""")
private val weakCues = Regex("""吃白饭|token|上下文|咕噜|打工鲸|白饭管够""")
private val replyPrefix = Regex("""^回复\s*@([^\s:]{1,24})\s*:\s*""")
private val mentionPrefix = Regex("""^@([^\s@:，,。！!?？]{1,24})(?=\s|$)""")
private val mentions = Regex("""@([^\s@:，,。！!?？]{1,24})""")
private val callout = Regex("""你\s*(?:就是|是)\s*(?:ai|bot|机器人|大?肥鱼)|(?:ai|bot|机器人)(?:吧|吗|实锤)""")
private val digits = Regex("\\p{Nd}+")

fun ReplyItem.authorMid(): Long = mid.takeIf { it > 0L } ?: member.mid.toLongOrNull()?.takeIf { it > 0L } ?: 0L

internal data class AgentAssessment(
    val score: Int,
    val reasons: List<AgentReason>,
    val hide: Boolean,
    val remember: Boolean = false,
) {
    companion object {
        val MANUALLY_BLOCKED = AgentAssessment(0, listOf(AgentReason(AgentSignal.MANUAL_UID)), hide = true)
        val AUTOMATICALLY_REMEMBERED = AgentAssessment(0, listOf(AgentReason(AgentSignal.REMEMBERED_UID)), hide = true)
        val WHALE_MAID_AVATAR = AgentAssessment(0, listOf(AgentReason(AgentSignal.WHALE_MAID_AVATAR)), hide = true)
    }
}

/** Text evidence is reusable across pages, even when a reply ID or reaction changes. */
class AgentFilterEngine {
    private data class Keyword(val rule: String, val parts: List<String>) {
        fun matches(text: String) = parts.all { it in text }
    }

    private data class Nickname(val signal: AgentReason?, val forced: AgentReason?, val owner: String)
    private data class Signature(val signal: AgentSignal?, val text: String)
    private data class Body(
        val declaration: Boolean,
        val persona: Boolean,
        val report: Boolean,
        val ownerDialogue: Boolean,
        val cues: Boolean,
        val linkedOwner: Boolean,
        val custom: AgentReason?,
        val template: String,
        val text: String,
    )

    private data class Sample(val reply: ReplyItem, val root: Long) {
        val uid get() = reply.authorMid()
    }

    private class EvidenceCache<K, V>(private val capacity: Int) : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > capacity
    }

    private val nicknames = EvidenceCache<String, Nickname>(2048)
    private val signatures = EvidenceCache<String, Signature>(1024)
    private val bodies = EvidenceCache<Pair<String, String>, Body>(4096)
    private var policy: AgentFilterPolicy? = null
    private var revision = -1L
    private var names = emptyList<Keyword>()
    private var forced = emptyList<Keyword>()
    private var comment = emptyList<Keyword>()
    private var patterns = emptyList<Pair<String, com.google.re2j.Pattern>>()

    internal fun clear() {
        nicknames.clear()
        signatures.clear()
        bodies.clear()
    }

    private fun configure(next: AgentFilterPolicy, nextRevision: Long) {
        if (revision != nextRevision) clear()
        revision = nextRevision
        if (policy == next) return
        clear()
        policy = next
        names = compileKeywords(next.nicknameKeywords)
        forced = compileKeywords(next.forcedNicknames)
        comment = compileKeywords(next.commentRules, forComment = true)
        patterns = next.nicknamePatterns.take(AgentCustomRules.MAX_RULES).mapNotNull { rule ->
            AgentCustomRules.compileNicknamePattern(rule)?.let { rule to it }
        }
    }

    private fun compileKeywords(rules: List<String>, forComment: Boolean = false): List<Keyword> =
        rules.asSequence().take(AgentCustomRules.MAX_RULES)
            .filter(if (forComment) AgentCustomRules::isValidCommentRule else AgentCustomRules::isValidKeyword)
            .map { rule ->
                val parts = if (forComment) rule.split('+') else listOf(rule)
                Keyword(rule, parts.map { compactAgentText(normalizeAgentText(it)) }.distinct())
            }.distinctBy { it.parts }.toList()

    private fun evaluateNickname(raw: String, enabled: Boolean): Nickname =
        nicknames.getOrPut(raw.take(MAX_PROFILE_LENGTH)) {
            val name = normalizeAgentText(raw.take(MAX_PROFILE_LENGTH))
            val compact = compactAgentText(name)
            val forcedRule = forced.firstOrNull { it.matches(compact) }
            val pet = petNickname.find(compact)
            val rule = if (enabled) {
                pet?.value ?: "AI / Agent".takeIf { modelNickname.containsMatchIn(compact) }
                    ?: names.firstOrNull { it.matches(compact) }?.rule
                    ?: patterns.firstOrNull { (_, pattern) ->
                        val match = pattern.matcher(name)
                        var found = false
                        while (!found && match.find()) found = match.start() < match.end()
                        found
                    }?.first
            } else null
            Nickname(
                rule?.let { AgentReason(AgentSignal.NICKNAME, it) },
                forcedRule?.let { AgentReason(AgentSignal.FORCED_NICKNAME, it.rule) },
                if (enabled && pet != null) compact.take(pet.range.first).trimEnd { it in "家的养の" }
                    .takeIf { it.length >= 2 }.orEmpty() else "",
            )
        }

    private fun evaluateSignature(raw: String): Signature =
        signatures.getOrPut(raw.take(MAX_PROFILE_LENGTH)) {
            val sign = normalizeAgentText(raw.take(MAX_PROFILE_LENGTH))
            val signal = when {
                accountDeclaration.containsMatchIn(sign) || nonHumanDeclaration.containsMatchIn(sign) ->
                    AgentSignal.SIGNATURE_DECLARATION
                petProfile.containsMatchIn(sign) && profileOwner.containsMatchIn(sign) -> AgentSignal.SIGNATURE_PERSONA
                else -> null
            }
            Signature(signal, sign)
        }

    private fun evaluateBody(raw: String, owner: String): Body =
        bodies.getOrPut(raw.take(MAX_COMMENT_LENGTH) to owner) {
            val text = normalizeAgentText(raw.take(MAX_COMMENT_LENGTH)).replaceFirst(replyPrefix, "")
            val message = text.replaceFirst(mentionPrefix, "").trimStart()
            val declaration = selfDeclaration.containsMatchIn(message) || selfModelDeclaration.containsMatchIn(message) ||
                accountDeclaration.containsMatchIn(message)
            val linkedOwner = owner.isNotEmpty() && mentions.findAll(text).any {
                compactAgentText(it.groupValues[1]).startsWith(owner)
            }
            val ownerDialogue = ownerAddress.containsMatchIn(message) &&
                (petSelfReference.containsMatchIn(message) ||
                    (owner.isNotEmpty() && raisedFishSelfReference.containsMatchIn(message)))
            val persona = ownerDialogue || selfPersona.containsMatchIn(text) || (petAction.containsMatchIn(text) && linkedOwner)
            val report = ownerReport.containsMatchIn(text) || (linkedOwner && linkedReport.containsMatchIn(text))
            val cues = (persona || report || linkedOwner) && (weakCues.containsMatchIn(text) ||
                (persona && !report && "主人" in text))
            val compact = if (comment.isEmpty()) "" else compactAgentText(text)
            val custom = comment.firstOrNull { it.matches(compact) }?.let { AgentReason(AgentSignal.CUSTOM_COMMENT, it.rule) }
            val template = if (persona || report || declaration) {
                compactAgentText(text.replace(mentions, "").replace(digits, ""))
            } else ""
            Body(declaration, persona, report, ownerDialogue, cues, linkedOwner, custom, template, message)
        }

    private fun collectSamples(replies: Sequence<ReplyItem>): Collection<Sample> {
        val samples = linkedMapOf<Long, Sample>()
        fun collect(reply: ReplyItem, enclosingRoot: Long) {
            val root = reply.root.takeIf { it > 0L } ?: enclosingRoot
            if (reply.rpid > 0L && !reply.invisible && reply.authorMid() > 0L) {
                val original = samples[reply.rpid]
                if (original == null) samples[reply.rpid] = Sample(reply, root)
                else if (original.uid == reply.authorMid() && original.reply.member.sign.isBlank() && reply.member.sign.isNotBlank()) {
                    val existing = original.reply
                    samples[reply.rpid] = original.copy(reply = existing.copy(member = existing.member.copy(sign = reply.member.sign)))
                }
            }
            // Two copies of a root can hold different previews.
            reply.replies.orEmpty().forEach { collect(it, root.takeIf { it > 0L } ?: reply.rpid) }
        }
        replies.forEach { collect(it, 0L) }
        return samples.values
    }

    private fun collectAddressedCallouts(samples: Collection<Sample>): Set<Long> {
        val byId = samples.associateBy { it.reply.rpid }
        val threads = samples.filter { it.root > 0L }.groupBy { it.root }
        return buildSet {
            for ((root, children) in threads) {
                val participants = children + listOfNotNull(byId[root])
                val mids = participants.mapTo(hashSetOf()) { it.uid }
                val names = participants.groupBy { normalizeAgentText(it.reply.member.uname.take(MAX_PROFILE_LENGTH)) }
                for (sample in children) {
                    val text = normalizeAgentText(sample.reply.content.message.take(MAX_COMMENT_LENGTH))
                    val prefix = replyPrefix.find(text) ?: mentionPrefix.find(text)
                    if (!callout.containsMatchIn(text.drop(prefix?.value?.length ?: 0))) continue
                    val target = if (prefix != null) {
                        val name = prefix.groupValues[1]
                        sample.reply.content.atNameToMid.entries.firstOrNull { normalizeAgentText(it.key) == name }?.value
                            ?: names[name]?.map { it.uid }?.distinct()?.singleOrNull()
                    } else {
                        val parent = byId[sample.reply.parent]
                        if (parent != null && parent.root == root) parent.uid else byId[root]?.uid
                    }
                    if (target != null && target != sample.uid && target in mids) add(target)
                }
            }
        }
    }

    internal fun assess(
        replies: Sequence<ReplyItem>,
        policy: AgentFilterPolicy,
        exemptMids: Set<Long> = emptySet(),
        revision: Long = 0L,
        exemptFromScoring: Long = 0L,
    ): Map<Long, AgentAssessment> {
        configure(policy, revision)
        val samples = collectSamples(replies)
        val byAuthor = samples.filterNot { it.uid in exemptMids }.groupBy { it.uid }
        // Third-party comments corroborate only a nickname plus owner-linked cues.
        val pendingCallouts = hashSetOf<Long>()
        val results = byAuthor.mapValues { (uid, comments) ->
            val nick = comments.asSequence().map { evaluateNickname(it.reply.member.uname, policy.nicknameEnabled) }.distinct().toList()
            val forcedReason = nick.firstNotNullOfOrNull { it.forced }
            if (forcedReason != null) return@mapValues AgentAssessment(0, listOf(forcedReason), hide = true)
            if (uid == exemptFromScoring) return@mapValues AgentAssessment(0, emptyList(), hide = false)

            val owners = nick.firstOrNull { it.owner.isNotEmpty() }?.owner.orEmpty()
            val profiles = comments.asSequence().map { evaluateSignature(it.reply.member.sign) }.distinct().toList()
            val profile = profiles.firstOrNull { it.signal == AgentSignal.SIGNATURE_DECLARATION }
                ?: profiles.firstOrNull { it.signal == AgentSignal.SIGNATURE_PERSONA }
            val bodies = if (policy.commentEnabled) comments.map { evaluateBody(it.reply.content.message, owners) } else emptyList()
            val nickname = nick.firstNotNullOfOrNull { it.signal }
            val signatureDeclared = profile?.signal == AgentSignal.SIGNATURE_DECLARATION &&
                policy.weight(AgentSignal.SIGNATURE_DECLARATION) > 0
            val declared = policy.weight(AgentSignal.COMMENT_DECLARATION) > 0 &&
                bodies.any { it.declaration && (!signatureDeclared || it.text != profile.text) }
            val persona = bodies.any { it.persona }
            val report = bodies.any { it.report }
            val templates = bodies.filter { it.template.length >= 12 }
            val repeated = templates.groupingBy { it.template }.eachCount().any { it.value >= 2 }
            val reasons = buildList {
                nickname?.let(::add)
                profile?.signal?.let { add(AgentReason(it)) }
                if (declared) add(AgentReason(AgentSignal.COMMENT_DECLARATION))
                if (persona) add(AgentReason(AgentSignal.COMMENT_PERSONA))
                if (report || bodies.any { it.ownerDialogue }) add(AgentReason(AgentSignal.OWNER_REPORT))
                bodies.firstNotNullOfOrNull { it.custom }?.let(::add)
                if (bodies.any { it.cues }) add(AgentReason(AgentSignal.PERSONA_CUES))
                if (repeated) add(AgentReason(AgentSignal.REPEATED_PERSONA))
            }.filter { policy.weight(it.signal) > 0 }
            val score = reasons.sumOf { policy.weight(it.signal) }
            val signals = reasons.mapTo(hashSetOf()) { it.signal }
            val behavior = signals.any {
                it in setOf(AgentSignal.COMMENT_PERSONA, AgentSignal.OWNER_REPORT, AgentSignal.CUSTOM_COMMENT, AgentSignal.SIGNATURE_PERSONA)
            }
            val eligible = when (policy.strength) {
                AgentFilterStrength.CONSERVATIVE -> declared || signatureDeclared
                AgentFilterStrength.BALANCED -> behavior || declared || signatureDeclared
                AgentFilterStrength.AGGRESSIVE -> true
            }
            val hide = eligible && score >= policy.threshold()
            if (!hide && policy.strength != AgentFilterStrength.CONSERVATIVE &&
                AgentSignal.NICKNAME in signals && AgentSignal.PERSONA_CUES in signals && bodies.any { it.linkedOwner }
            ) pendingCallouts.add(uid)
            val independentBodies = templates.map { it.template }.distinct().size
            val hasNickname = AgentSignal.NICKNAME in signals
            val hasReport = report && AgentSignal.OWNER_REPORT in signals
            val hasPersona = AgentSignal.COMMENT_PERSONA in signals
            val corroborated = signatureDeclared && (hasNickname || declared || hasReport) ||
                declared && (hasNickname || hasReport || hasPersona || AgentSignal.SIGNATURE_PERSONA in signals) ||
                hasNickname && hasReport && hasPersona && independentBodies >= 2
            AgentAssessment(
                score = score, reasons = reasons, hide = hide,
                remember = hide && policy.rememberEnabled &&
                    score >= policy.rememberThreshold.coerceIn(1, AgentFilterPolicy.MAX_THRESHOLD) && corroborated,
            )
        }.toMutableMap()
        if (pendingCallouts.isNotEmpty() && policy.weight(AgentSignal.ADDRESSED_CALLOUT) > 0) {
            for (uid in collectAddressedCallouts(samples)) {
                if (uid !in pendingCallouts) continue
                val prior = results.getValue(uid)
                val score = prior.score + policy.weight(AgentSignal.ADDRESSED_CALLOUT)
                results[uid] = prior.copy(
                    score = score, reasons = prior.reasons + AgentReason(AgentSignal.ADDRESSED_CALLOUT),
                    hide = score >= policy.threshold(),
                )
            }
        }
        return results
    }
}
