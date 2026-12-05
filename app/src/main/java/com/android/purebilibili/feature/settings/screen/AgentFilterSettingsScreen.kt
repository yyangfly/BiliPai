package com.android.purebilibili.feature.settings.screen

import android.content.Context
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.purebilibili.R
import com.android.purebilibili.core.store.AgentFilterState
import com.android.purebilibili.core.store.AgentFilterStore
import com.android.purebilibili.core.store.AgentRecord
import com.android.purebilibili.core.store.AgentRecordSource
import com.android.purebilibili.core.store.COMMENT_DEDUP_LIMIT
import com.android.purebilibili.core.ui.AppAlertDialog
import com.android.purebilibili.core.ui.AppContentColors
import com.android.purebilibili.core.ui.components.AppCircularProgressIndicator
import com.android.purebilibili.core.ui.components.AppPreference
import com.android.purebilibili.core.ui.components.AppPreferenceDivider
import com.android.purebilibili.core.ui.components.AppPreferenceSectionTitle
import com.android.purebilibili.core.ui.components.AppSegmentOption
import com.android.purebilibili.core.ui.components.AppSwitchPreference
import com.android.purebilibili.core.ui.components.AppText
import com.android.purebilibili.core.ui.components.AppTextButton
import com.android.purebilibili.core.ui.components.AppTextField
import com.android.purebilibili.data.repository.AgentCustomRules
import com.android.purebilibili.data.repository.AgentFilterPolicy
import com.android.purebilibili.data.repository.AgentFilterStrength
import com.android.purebilibili.data.repository.AgentSignal
import com.android.purebilibili.feature.settings.SettingsCardGroup
import com.android.purebilibili.feature.settings.SettingsSingleChoicePreference
import com.android.purebilibili.feature.settings.ui.SettingsPageScaffold
import java.io.IOException
import java.text.DateFormat
import java.util.ArrayList
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class AgentRuleEditor(@StringRes val title: Int, @StringRes val hint: Int) {
    NICKNAME(R.string.agent_filter_nickname_rules, R.string.agent_filter_nickname_hint),
    PATTERN(R.string.agent_filter_regex_rules, R.string.agent_filter_regex_hint),
    FORCE(R.string.agent_filter_force_rules, R.string.agent_filter_force_hint),
    COMMENT(R.string.agent_filter_comment_rules, R.string.agent_filter_comment_hint),
    BLACKLIST(R.string.agent_filter_blacklist, R.string.agent_filter_blacklist_hint),
    ALLOWLIST(R.string.ai_reply_filter_allowlist, R.string.ai_reply_filter_allowlist_hint),
    ;

    fun values(state: AgentFilterState): List<String> = when (this) {
        NICKNAME -> state.policy.nicknameKeywords
        PATTERN -> state.policy.nicknamePatterns
        FORCE -> state.policy.forcedNicknames
        COMMENT -> state.policy.commentRules
        BLACKLIST -> (state.manual.keys + state.automatic.keys).sorted().map(Long::toString)
        ALLOWLIST -> state.allowed.sorted().map(Long::toString)
    }

    fun validate(lines: List<String>): Int? = when (this) {
        BLACKLIST, ALLOWLIST -> R.string.ai_reply_filter_invalid_uid.takeIf {
            lines.any { line -> (line.toLongOrNull() ?: 0L) <= 0L }
        }
        PATTERN -> R.string.agent_filter_invalid_regex.takeIf {
            lines.size > AgentCustomRules.MAX_RULES || lines.any { line -> !AgentCustomRules.isValidNicknamePattern(line) }
        }
        else -> R.string.agent_filter_invalid_rules.takeIf {
            val valid = if (this == COMMENT) AgentCustomRules::isValidCommentRule else AgentCustomRules::isValidKeyword
            lines.size > AgentCustomRules.MAX_RULES || !lines.all(valid)
        }
    }

    suspend fun save(context: Context, original: List<String>, desired: List<String>) {
        when (this) {
            BLACKLIST, ALLOWLIST -> {
                val prior = original.map(String::toLong).toSet()
                val next = desired.map(String::toLong).toSet()
                if (this == BLACKLIST) AgentFilterStore.updateBlacklist(context, added = next - prior, removed = prior - next)
                else AgentFilterStore.updateAllowlist(context, added = next - prior, removed = prior - next)
            }
            else -> AgentFilterStore.editPolicy(context) { policy ->
                when (this) {
                    NICKNAME -> policy.copy(nicknameKeywords = desired)
                    PATTERN -> policy.copy(nicknamePatterns = desired)
                    FORCE -> policy.copy(forcedNicknames = desired)
                    COMMENT -> policy.copy(commentRules = desired)
                }
            }
        }
    }
}

private enum class AgentClearAction(@StringRes val title: Int, @StringRes val description: Int) {
    RECOGNITION(R.string.agent_filter_clear_recognition, R.string.agent_filter_clear_recognition_detail),
    STATISTICS(R.string.agent_filter_clear_stats, R.string.agent_filter_clear_stats_detail),
}

@Composable
internal fun AgentFilterSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val state by remember(context) { AgentFilterStore.observe(context) }
        .collectAsStateWithLifecycle<AgentFilterState?>(initialValue = null)
    var editor by rememberSaveable { mutableStateOf<AgentRuleEditor?>(null) }
    var editingScores by rememberSaveable { mutableStateOf(false) }
    var clearAction by rememberSaveable { mutableStateOf<AgentClearAction?>(null) }
    var showRemembered by rememberSaveable { mutableStateOf(false) }
    var detailUid by rememberSaveable { mutableStateOf<Long?>(null) }
    val current = state
    val records = remember(current?.recent, current?.manual, current?.automatic, showRemembered) {
        val entries = if (showRemembered) current?.manual.orEmpty() + current?.automatic.orEmpty() else current?.recent.orEmpty()
        entries.entries.sortedByDescending { it.value.lastSeen }
    }

    fun write(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (_: IOException) {
                Toast.makeText(context, R.string.agent_filter_write_error, Toast.LENGTH_SHORT).show()
            }
        }
    }

    SettingsPageScaffold(
        title = stringResource(R.string.ai_reply_filter_title),
        onBack = onBack,
        backContentDescription = stringResource(R.string.common_back),
        bottomContentPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        lazyListContent = {
            if (current == null) {
                item {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        AppCircularProgressIndicator()
                    }
                }
            } else {
                item {
                    AgentFilterSwitches(
                        current,
                        onEnabled = { enabled -> write { AgentFilterStore.setEnabled(context, enabled) } },
                        update = { change -> write { AgentFilterStore.editPolicy(context, change) } },
                    )
                }
                item { AppPreferenceSectionTitle(stringResource(R.string.agent_filter_rules_section)) }
                item {
                    SettingsCardGroup {
                        AgentRuleEditor.entries.forEachIndexed { index, entry ->
                            if (index > 0) AppPreferenceDivider()
                            AppPreference(
                                title = stringResource(entry.title),
                                value = entry.values(current).size.toString(),
                                onClick = { editor = entry },
                            )
                        }
                        AppPreferenceDivider()
                        AppPreference(
                            title = stringResource(R.string.agent_filter_scores),
                            onClick = { editingScores = true },
                        )
                    }
                }
                item { AppPreferenceSectionTitle(stringResource(R.string.agent_filter_stats)) }
                item {
                    SettingsCardGroup {
                        AppPreference(
                            title = stringResource(R.string.agent_filter_hidden_count),
                            value = current.hiddenCount.toString(),
                            subtitle = stringResource(R.string.agent_filter_count_hint, COMMENT_DEDUP_LIMIT),
                            showChevron = false,
                        )
                        AppPreferenceDivider()
                        AppPreference(
                            title = stringResource(R.string.agent_filter_account_count),
                            value = (current.manual.size + current.automatic.size).toString(),
                            subtitle = stringResource(R.string.agent_filter_count_sources, current.automatic.size, current.manual.size),
                            showChevron = false,
                        )
                        AgentClearAction.entries.forEach { action ->
                            AppPreferenceDivider()
                            AppPreference(title = stringResource(action.title), onClick = { clearAction = action })
                        }
                    }
                }
                item {
                    SettingsCardGroup {
                        SettingsSingleChoicePreference(
                            title = stringResource(R.string.agent_filter_history),
                            subtitle = stringResource(R.string.agent_filter_recent_count, current.recent.size),
                            selectedValue = showRemembered,
                            options = listOf(
                                AppSegmentOption(false, stringResource(R.string.agent_filter_recent)),
                                AppSegmentOption(true, stringResource(R.string.agent_filter_remembered)),
                            ),
                            onSelectionChange = { showRemembered = it },
                        )
                    }
                }
                if (records.isEmpty()) {
                    item {
                        AppText(
                            stringResource(R.string.agent_filter_no_records),
                            color = AppContentColors.secondaryText(),
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
                items(records, key = { it.key }) { (uid, record) ->
                    AppPreference(
                        title = stringResource(R.string.agent_filter_uid, uid),
                        subtitle = stringResource(record.source.label()),
                        value = formatAgentDate(record.lastSeen),
                        onClick = { detailUid = uid },
                    )
                }
            }
        },
    )
    if (current != null) {
        editor?.let { entry ->
            AgentRuleDialog(entry, current, onDismiss = { editor = null })
        }
        if (editingScores) AgentScoresDialog(current.policy, onDismiss = { editingScores = false }) { scores, thresholds, remember ->
            AgentFilterStore.editPolicy(context) {
                it.copy(weights = scores, thresholds = thresholds, rememberThreshold = remember)
            }
        }
        detailUid?.let { uid ->
            val detection = current.manual[uid] ?: current.automatic[uid] ?: current.recent[uid]
            if (detection != null) AgentRecordDialog(
                uid = uid,
                record = detection,
                onDismiss = { detailUid = null },
                onAllow = {
                    write { AgentFilterStore.updateAllowlist(context, added = setOf(uid)); detailUid = null }
                },
                onBlock = {
                    write { AgentFilterStore.updateBlacklist(context, added = setOf(uid)); detailUid = null }
                },
            )
        }
        clearAction?.let { action ->
            AppAlertDialog(
                onDismissRequest = { clearAction = null },
                title = { AppText(stringResource(action.title)) },
                text = { AppText(stringResource(action.description)) },
                confirmButton = {
                    AppTextButton(onClick = {
                        write {
                            when (action) {
                                AgentClearAction.RECOGNITION -> AgentFilterStore.clearRecognition(context)
                                AgentClearAction.STATISTICS -> AgentFilterStore.clearCount(context)
                            }
                            clearAction = null
                        }
                    }) { AppText(stringResource(action.title)) }
                },
                dismissButton = { AgentDialogCancel { clearAction = null } },
            )
        }
    }
}

@Composable
private fun AgentFilterSwitches(
    state: AgentFilterState,
    onEnabled: (Boolean) -> Unit,
    update: ((AgentFilterPolicy) -> AgentFilterPolicy) -> Unit,
) {
    val policy = state.policy
    SettingsCardGroup {
        AppSwitchPreference(title = stringResource(R.string.agent_filter_master), checked = state.enabled, onCheckedChange = onEnabled)
        AppPreferenceDivider()
        SettingsSingleChoicePreference(
            title = stringResource(R.string.agent_filter_strength),
            subtitle = stringResource(policy.strength.description(), policy.threshold()),
            selectedValue = policy.strength,
            options = AgentFilterStrength.entries.map { AppSegmentOption(it, stringResource(it.label())) },
            onSelectionChange = { value -> update { it.copy(strength = value) } },
        )
        AppPreferenceDivider()
        AppSwitchPreference(
            title = stringResource(R.string.agent_filter_nickname_enabled),
            checked = policy.nicknameEnabled,
            onCheckedChange = { value -> update { it.copy(nicknameEnabled = value) } },
        )
        AppPreferenceDivider()
        AppSwitchPreference(
            title = stringResource(R.string.agent_filter_comment_enabled),
            checked = policy.commentEnabled,
            onCheckedChange = { value -> update { it.copy(commentEnabled = value) } },
        )
        AppPreferenceDivider()
        AppSwitchPreference(
            title = stringResource(R.string.agent_filter_whale_maid_avatar),
            subtitle = stringResource(R.string.agent_filter_whale_maid_avatar_hint),
            checked = policy.whaleMaidAvatarEnabled,
            onCheckedChange = { value -> update { it.copy(whaleMaidAvatarEnabled = value) } },
        )
        AppPreferenceDivider()
        AppSwitchPreference(
            title = stringResource(R.string.agent_filter_auto_remember),
            subtitle = stringResource(R.string.agent_filter_auto_remember_hint),
            checked = policy.rememberEnabled,
            onCheckedChange = { value -> update { it.copy(rememberEnabled = value) } },
        )
    }
}

@Composable
private fun AgentRuleDialog(editor: AgentRuleEditor, state: AgentFilterState, onDismiss: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val original = rememberSaveable(editor) { ArrayList(editor.values(state)) }
    var text by rememberSaveable(editor) { mutableStateOf(original.joinToString("\n")) }
    var error by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }

    AppAlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { AppText(stringResource(editor.title)) },
        text = {
            AppTextField(
                value = text,
                onValueChange = { text = it; error = null },
                singleLine = false,
                minLines = 3,
                maxLines = 8,
                label = stringResource(
                    if (editor == AgentRuleEditor.BLACKLIST || editor == AgentRuleEditor.ALLOWLIST) R.string.ai_reply_filter_uid_label
                    else R.string.agent_filter_one_rule,
                ),
                isError = error != null,
                supportingText = { AppText(stringResource(error ?: editor.hint)) },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            AppTextButton(enabled = !saving, onClick = {
                scope.launch {
                    saving = true
                    try {
                        val input = text
                        val lines = withContext(Dispatchers.Default) {
                            input.lineSequence().map(String::trim).filter(String::isNotEmpty).distinct().toList()
                        }
                        error = withContext(Dispatchers.Default) { editor.validate(lines) }
                        if (error == null) {
                            editor.save(context, original, lines)
                            onDismiss()
                        }
                    } catch (_: IOException) {
                        error = R.string.agent_filter_write_error
                    } finally {
                        saving = false
                    }
                }
            }) { AppText(stringResource(R.string.ai_reply_filter_save)) }
        },
        dismissButton = { if (!saving) AgentDialogCancel(onDismiss) },
    )
}

@Composable
private fun AgentScoresDialog(
    policy: AgentFilterPolicy,
    onDismiss: () -> Unit,
    onSave: suspend (Map<AgentSignal, Int>, Map<AgentFilterStrength, Int>, Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val strengths = AgentFilterStrength.entries
    val signals = AgentSignal.entries.filter { it.defaultWeight > 0 }
    val defaults = strengths.map { it.defaultThreshold } + AgentFilterPolicy.DEFAULT_REMEMBER_THRESHOLD +
        signals.map { it.defaultWeight }
    var values by rememberSaveable {
        val current = strengths.map { policy.threshold(it) } + policy.rememberThreshold + signals.map { policy.weight(it) }
        mutableStateOf(ArrayList(current.map(Int::toString)))
    }
    var saving by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val labels = strengths.map { stringResource(R.string.agent_filter_mode_score, stringResource(it.label())) } +
        stringResource(R.string.agent_filter_remember_score) + signals.map { stringResource(it.label()) }
    val parsed = values.mapIndexed { index, value ->
        value.toIntOrNull()?.takeIf {
            if (index <= strengths.size) it in 1..AgentFilterPolicy.MAX_THRESHOLD else it in 0..AgentFilterPolicy.MAX_WEIGHT
        }
    }
    AppAlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { AppText(stringResource(R.string.agent_filter_scores)) },
        text = {
            Column(
                Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AppText(stringResource(R.string.agent_filter_score_hint))
                if (failed) AppText(stringResource(R.string.agent_filter_write_error))
                AppTextButton(onClick = { values = ArrayList(defaults.map(Int::toString)) }) {
                    AppText(stringResource(R.string.agent_filter_score_reset))
                }
                labels.forEachIndexed { index, label ->
                    AppTextField(
                        value = values[index],
                        onValueChange = { value -> values = ArrayList(values).apply { this[index] = value.take(3) } },
                        label = label,
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = parsed[index] == null,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            AppTextButton(enabled = !saving && parsed.none { it == null }, onClick = {
                scope.launch {
                    saving = true
                    try {
                        val numbers = parsed.filterNotNull()
                        val weights = signals.zip(numbers.drop(strengths.size + 1)).toMap()
                        val thresholds = strengths.zip(numbers.take(strengths.size)).toMap()
                        onSave(weights, thresholds, numbers[strengths.size])
                        onDismiss()
                    } catch (_: IOException) {
                        failed = true
                    } finally {
                        saving = false
                    }
                }
            }) { AppText(stringResource(R.string.ai_reply_filter_save)) }
        },
        dismissButton = { if (!saving) AgentDialogCancel(onDismiss) },
    )
}

@Composable
private fun AgentRecordDialog(uid: Long, record: AgentRecord, onDismiss: () -> Unit, onAllow: () -> Unit, onBlock: () -> Unit) {
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { AppText(stringResource(R.string.agent_filter_uid, uid)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AppText(stringResource(record.source.label()))
                AppText(stringResource(R.string.agent_filter_first_seen, formatAgentDate(record.firstSeen)))
                AppText(stringResource(R.string.agent_filter_last_seen, formatAgentDate(record.lastSeen)))
                if (record.score > 0) AppText(stringResource(R.string.agent_filter_record_score, record.score))
                record.reasons.forEach { reason ->
                    val label = stringResource(reason.signal.label())
                    AppText(if (reason.rule.isEmpty()) label else "$label · " + reason.rule)
                }
                if (record.source == AgentRecordSource.RULE) {
                    AppTextButton(onClick = onBlock) { AppText(stringResource(R.string.ai_reply_feedback_mark)) }
                }
            }
        },
        confirmButton = {
            AppTextButton(onClick = onAllow) { AppText(stringResource(R.string.agent_filter_restore)) }
        },
        dismissButton = { AgentDialogCancel(onDismiss) },
    )
}

@Composable
private fun AgentDialogCancel(onDismiss: () -> Unit) {
    AppTextButton(onClick = onDismiss) { AppText(stringResource(android.R.string.cancel)) }
}

@Composable
private fun formatAgentDate(time: Long): String = if (time <= 0L) stringResource(R.string.agent_filter_unknown_time)
else remember(time) { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time)) }

private fun AgentRecordSource.label() = when (this) {
    AgentRecordSource.MANUAL -> R.string.agent_filter_manual_source
    AgentRecordSource.AUTOMATIC -> R.string.agent_filter_auto_source
    AgentRecordSource.RULE -> R.string.agent_filter_rule_source
}

private fun AgentFilterStrength.label() = when (this) {
    AgentFilterStrength.CONSERVATIVE -> R.string.agent_filter_conservative
    AgentFilterStrength.BALANCED -> R.string.agent_filter_balanced
    AgentFilterStrength.AGGRESSIVE -> R.string.agent_filter_aggressive
}

private fun AgentFilterStrength.description() = when (this) {
    AgentFilterStrength.CONSERVATIVE -> R.string.agent_filter_conservative_detail
    AgentFilterStrength.BALANCED -> R.string.agent_filter_balanced_detail
    AgentFilterStrength.AGGRESSIVE -> R.string.agent_filter_aggressive_detail
}

private fun AgentSignal.label() = when (this) {
    AgentSignal.NICKNAME -> R.string.agent_filter_signal_nickname
    AgentSignal.SIGNATURE_DECLARATION -> R.string.agent_filter_signal_signature
    AgentSignal.SIGNATURE_PERSONA -> R.string.agent_filter_signal_signature_persona
    AgentSignal.COMMENT_DECLARATION -> R.string.agent_filter_signal_declaration
    AgentSignal.COMMENT_PERSONA -> R.string.agent_filter_signal_persona
    AgentSignal.OWNER_REPORT -> R.string.agent_filter_signal_report
    AgentSignal.CUSTOM_COMMENT -> R.string.agent_filter_comment_rules
    AgentSignal.PERSONA_CUES -> R.string.agent_filter_signal_cues
    AgentSignal.REPEATED_PERSONA -> R.string.agent_filter_signal_repetition
    AgentSignal.ADDRESSED_CALLOUT -> R.string.agent_filter_signal_callout
    AgentSignal.FORCED_NICKNAME -> R.string.agent_filter_force_rules
    AgentSignal.MANUAL_UID -> R.string.agent_filter_manual_source
    AgentSignal.REMEMBERED_UID -> R.string.agent_filter_auto_source
    AgentSignal.WHALE_MAID_AVATAR -> R.string.agent_filter_whale_maid_avatar
}
