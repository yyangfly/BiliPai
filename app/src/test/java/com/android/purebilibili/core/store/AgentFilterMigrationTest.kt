package com.android.purebilibili.core.store

import android.app.Application
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = Application::class)
class AgentFilterMigrationTest {
    @Test
    fun importsLegacySettingsIntoTheNoBackupStore() = runTest {
        val context = RuntimeEnvironment.getApplication()
        val enabled = booleanPreferencesKey("content.hide_ai_replies")
        val allowlist = stringSetPreferencesKey("content.ai_reply_allowed_mids")
        val blacklist = stringSetPreferencesKey("content.ai_reply_confirmed_mids")
        val sharedKeyword = stringPreferencesKey("content.shared_keywords")
        val legacy = MultiProcessPreferences.get(context, "content_display_prefs")
        legacy.edit {
            it[enabled] = false
            it[allowlist] = setOf("12", "invalid", "-1")
            it[blacklist] = setOf("12", "42")
            it[sharedKeyword] = "剧透"
        }

        val imported = AgentFilterStore.observe(context).first()
        assertFalse(imported.enabled)
        assertTrue(imported.policy.whaleMaidAvatarEnabled)
        assertEquals(setOf(12L), imported.allowed)
        assertEquals(setOf(42L), imported.manual.keys)
        assertTrue(File(context.noBackupFilesDir, "agent_filter.preferences_pb").isFile)
        val afterMigration = legacy.data.first()
        assertNull(afterMigration[enabled])
        assertNull(afterMigration[allowlist])
        assertNull(afterMigration[blacklist])
        assertEquals("剧透", afterMigration[sharedKeyword])

        AgentFilterStore.updateBlacklist(context, added = emptySet(), removed = setOf(42L))
        val restored = AgentFilterStore.observe(context).first()
        assertEquals(setOf(12L, 42L), restored.allowed)
        assertTrue(restored.manual.isEmpty())

        AgentFilterStore.setEnabled(context, true)
        AgentFilterStore.editPolicy(context) { it.copy(whaleMaidAvatarEnabled = false) }
        assertFalse(AgentFilterStore.observe(context).first().policy.whaleMaidAvatarEnabled)
        val staleHit = AgentFilterHit(replyId = 91L, uid = 47L, score = 125, reasons = emptyList(), remember = true)
        assertFalse(AgentFilterStore.record(context, revision = 0L, hits = listOf(staleHit)))
        val afterStaleHit = AgentFilterStore.observe(context).first()
        assertEquals(0L, afterStaleHit.hiddenCount)
        assertTrue(afterStaleHit.automatic.isEmpty())
    }
}
