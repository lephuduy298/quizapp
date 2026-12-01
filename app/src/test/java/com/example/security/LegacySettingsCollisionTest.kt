package com.example.security

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.UserManager
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LegacySettingsCollisionTest {
    @Test fun legacyUsernameEqualToBackendUuidDoesNotAutomaticallyExposeOldSettings() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val id = "11111111-1111-4111-8111-111111111111"
        context.getSharedPreferences("user_auth_prefs", Context.MODE_PRIVATE).edit()
            .putBoolean("reminder_enabled_$id", true).putString("streak_active_dates_$id", "2026-01-01").commit()
        val users = UserManager.getInstance(context)
        users.sessionManager.signIn(AccountPrincipal(id, "backend user"))
        assertFalse(users.isReminderEnabled())
        assertTrue(users.getActiveDates().isEmpty())
    }
}
