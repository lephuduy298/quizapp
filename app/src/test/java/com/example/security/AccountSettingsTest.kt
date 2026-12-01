package com.example.security

import android.content.Context
import android.graphics.Bitmap
import android.os.Looper
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import com.example.data.remote.GeneratedQuizJson
import com.example.data.repository.*
import com.example.ui.QuizViewModel
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = android.app.Application::class)
class AccountSettingsTest {
    @Test fun importedPreferencesRefreshCurrentUiAndOldViewModelCannotChangeBsSettings() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val users = UserManager.getInstance(context)
        val a = AccountPrincipal("11111111-1111-4111-8111-111111111111", "A")
        val b = AccountPrincipal("22222222-2222-4222-8222-222222222222", "B")
        val store = ViewModelStore()
        val ai = object : AIRepository {
            override suspend fun generateQuizFromImage(bitmap: Bitmap, promptAddition: String): Result<GeneratedQuizJson> = error("unused")
            override suspend fun generateQuizFromText(prompt: String): Result<GeneratedQuizJson> = error("unused")
            override suspend fun getExplanationForAnswer(questionText: String, options: List<String>, correctAnswer: String, userAnswer: String): Result<String> = error("unused")
        }
        try {
            users.prefs.edit().clear().commit(); users.sessionManager.signIn(a)
            val vm = QuizViewModel(QuizRepository(db, users.sessionManager), ai, users, ReviewRepository(db, users.sessionManager))
            store.put("quiz", vm); advanceUntilIdle()
            assertEquals(0, vm.streakCount.value)
            val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
            users.prefs.edit().putInt("streak_count_${a.id}", 7).putString("streak_last_date_${a.id}", today)
                .putBoolean("reminder_enabled_${a.id}", true).commit()
            shadowOf(Looper.getMainLooper()).idle(); advanceUntilIdle()
            assertEquals(7, vm.streakCount.value)
            assertTrue(vm.reminderEnabled.value)
            // Queue a transition before a preference refresh while the owner gate is busy.
            val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            val writer = async { users.sessionManager.withOwnerWrite(users.sessionManager.captureOwner()) {
                entered.complete(Unit); release.await()
            } }
            entered.await()
            val switch = async { users.sessionManager.signIn(b) }
            runCurrent()
            users.prefs.edit().putInt("streak_count_${a.id}", 8).commit()
            shadowOf(Looper.getMainLooper()).idle(); runCurrent()
            release.complete(Unit); writer.await(); switch.await(); advanceUntilIdle()
            vm.updateReminderSettings(true, 10, 0, setOf(2), context)
            advanceUntilIdle()
            assertFalse(users.isReminderEnabled())
        } finally { store.clear(); db.close(); Dispatchers.resetMain() }
    }
}
