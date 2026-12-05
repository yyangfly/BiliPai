package com.android.purebilibili.data.repository

import com.google.re2j.Pattern
import com.google.re2j.PatternSyntaxException
import kotlinx.serialization.Serializable
import java.text.Normalizer
import java.util.Locale

@Serializable
enum class AgentFilterStrength(val defaultThreshold: Int) {
    CONSERVATIVE(90), BALANCED(60), AGGRESSIVE(36),
}

@Serializable
enum class AgentSignal(val defaultWeight: Int = 0) {
    NICKNAME(36),
    SIGNATURE_DECLARATION(100),
    SIGNATURE_PERSONA(64),
    COMMENT_DECLARATION(90),
    COMMENT_PERSONA(34),
    OWNER_REPORT(35),
    CUSTOM_COMMENT(30),
    PERSONA_CUES(10),
    REPEATED_PERSONA(12),
    ADDRESSED_CALLOUT(14),
    FORCED_NICKNAME,
    MANUAL_UID,
    REMEMBERED_UID,
    WHALE_MAID_AVATAR,
}

@Serializable
data class AgentReason(val signal: AgentSignal, val rule: String = "")

@Serializable
data class AgentFilterPolicy(
    val strength: AgentFilterStrength = AgentFilterStrength.BALANCED,
    val nicknameEnabled: Boolean = true,
    val commentEnabled: Boolean = true,
    val rememberEnabled: Boolean = true,
    val nicknameKeywords: List<String> = emptyList(),
    val nicknamePatterns: List<String> = emptyList(),
    val forcedNicknames: List<String> = emptyList(),
    val commentRules: List<String> = emptyList(),
    val weights: Map<AgentSignal, Int> = emptyMap(),
    val thresholds: Map<AgentFilterStrength, Int> = emptyMap(),
    val rememberThreshold: Int = DEFAULT_REMEMBER_THRESHOLD,
    val whaleMaidAvatarEnabled: Boolean = true,
) {
    fun weight(signal: AgentSignal): Int = weights[signal]?.coerceIn(0, MAX_WEIGHT) ?: signal.defaultWeight
    fun threshold(strength: AgentFilterStrength = this.strength): Int =
        thresholds[strength]?.coerceIn(1, MAX_THRESHOLD) ?: strength.defaultThreshold

    companion object {
        const val DEFAULT_REMEMBER_THRESHOLD = 105
        const val MAX_WEIGHT = 150
        const val MAX_THRESHOLD = 600
    }
}

internal val agentFormatCharacters = Regex("\\p{Cf}")
private val agentSeparators = Regex("[\\s\\p{Z}\\p{P}\\p{S}]")

internal fun normalizeAgentText(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFKC)
        .replace(agentFormatCharacters, "")
        .lowercase(Locale.ROOT)
        .trim()

internal fun compactAgentText(normalized: String): String = normalized.replace(agentSeparators, "")

/** RE2/J bounds matching time even for overlapping alternatives and nested repetition. */
object AgentCustomRules {
    const val MAX_RULES = 32
    const val MAX_RULE_LENGTH = 128
    private const val MAX_EXPANDED_PATTERN_SIZE = 1024
    private val countedRepetition = Regex("""\{([0-9]+)(?:,([0-9]*))?\}""")

    fun isValidNicknamePattern(value: String): Boolean = compileNicknamePattern(value) != null

    fun isValidKeyword(value: String): Boolean =
        value.length <= MAX_RULE_LENGTH && compactAgentText(normalizeAgentText(value)).isNotEmpty()

    fun isValidCommentRule(value: String): Boolean = value.length <= MAX_RULE_LENGTH &&
        value.split('+').let { parts -> parts.size <= 8 && parts.all(::isValidKeyword) }

    internal fun compileNicknamePattern(value: String): Pattern? {
        if (value.isBlank() || value.length > MAX_RULE_LENGTH) return null
        // Bound RE2's compiled program size as well as its matching time.
        var expansion = value.length
        for (match in countedRepetition.findAll(value)) {
            val count = (match.groups[2]?.value?.takeIf(String::isNotEmpty) ?: match.groupValues[1])
                .toIntOrNull() ?: return null
            val multiplier = count.coerceAtLeast(1)
            if (multiplier > MAX_EXPANDED_PATTERN_SIZE / expansion) return null
            expansion *= multiplier
        }
        return try {
            Pattern.compile(value, Pattern.CASE_INSENSITIVE).takeUnless { it.matcher("").find() }
        } catch (_: PatternSyntaxException) {
            null
        }
    }
}
