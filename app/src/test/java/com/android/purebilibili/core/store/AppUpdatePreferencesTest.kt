package com.android.purebilibili.core.store

import android.app.Application
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE, application = Application::class)
class AppUpdatePreferencesTest {
    @Test
    fun personalAutoCheckRequiresAnExplicitOptInAfterUpgrade() = runTest {
        val context = RuntimeEnvironment.getApplication()
        assertFalse(SettingsManager.getAutoCheckAppUpdate(context).first())

        context.settingsDataStore.edit { it[booleanPreferencesKey("auto_check_app_update")] = true }
        assertFalse(SettingsManager.getAutoCheckAppUpdate(context).first())

        SettingsManager.setAutoCheckAppUpdate(context, true)
        assertTrue(SettingsManager.getAutoCheckAppUpdate(context).first())

        SettingsManager.setAutoCheckAppUpdate(context, false)
        assertFalse(SettingsManager.getAutoCheckAppUpdate(context).first())
    }
}
