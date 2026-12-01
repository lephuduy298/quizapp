package com.example.security

import android.content.Context
import android.graphics.Bitmap
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import com.example.data.remote.*
import com.example.data.repository.*
import com.example.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AccountSwitchIsolationTest {
    @Test fun nonCancellableAiResultFromOldGenerationCannotWriteEvenAfterReturningToA() = runTest {
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        val users = UserManager.getInstance(context)
        val a = AccountPrincipal("11111111-1111-4111-8111-111111111111", "A")
        val b = AccountPrincipal("22222222-2222-4222-8222-222222222222", "B")
        val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>(); val store = ViewModelStore()
        val ai = object : AIRepository {
            override suspend fun generateQuizFromText(prompt: String): Result<GeneratedQuizJson> = withContext(NonCancellable) {
                entered.complete(Unit); release.await()
                Result.success(GeneratedQuizJson("Old secret", "T", listOf(GeneratedQuestionJson("Q", listOf("A", "B"), 0))))
            }
            override suspend fun generateQuizFromImage(bitmap: Bitmap, promptAddition: String) = generateQuizFromText("")
            override suspend fun getExplanationForAnswer(questionText: String, options: List<String>, correctAnswer: String, userAnswer: String) = Result.success("Old explanation")
        }
        try {
            users.sessionManager.signIn(a)
            val vm = QuizViewModel(QuizRepository(db, users.sessionManager), ai, users, ReviewRepository(db, users.sessionManager))
            store.put("quiz", vm)
            vm.generateQuizFromText("old request")
            entered.await()
            users.sessionManager.signIn(b); users.sessionManager.signIn(a)
            release.complete(Unit); advanceUntilIdle()
            assertTrue(db.quizDao().getAllQuizzesFlow(a.id).firstValue().isEmpty())
            assertTrue(db.quizDao().getAllQuizzesFlow(b.id).firstValue().isEmpty())
            assertTrue("Unexpected state: ${vm.generationState.value}", vm.generationState.value is QuizGenerationState.Idle)
            assertNull(vm.activeQuiz.value.quizWithQuestions)
        } finally { release.complete(Unit); store.clear(); db.close(); Dispatchers.resetMain() }
    }
    private suspend fun <T> kotlinx.coroutines.flow.Flow<T>.firstValue(): T = first()
}
