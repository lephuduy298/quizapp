package com.example

import android.content.Context
import com.example.data.local.AppDatabase
import com.example.data.local.UserManager
import com.example.data.remote.RetrofitClient
import com.example.data.repository.AIRepository
import com.example.data.repository.DirectGeminiAIRepositoryImpl
import com.example.data.repository.QuizRepository
import com.example.data.repository.LearningRepository
import com.example.data.repository.ReviewRepository
import com.example.data.repository.AuthRepository
import com.example.security.*

interface AppContainer {
    val reviewRepository: ReviewRepository
    val learningRepository: LearningRepository
    val quizRepository: QuizRepository
    val aiRepository: AIRepository
    val userManager: UserManager
    val sessionManager: SessionManager
    val authRepository: AuthRepository
    val legacyImporter: com.example.data.local.LegacyDataMigrator
}

class AppContainerImpl(private val context: Context) : AppContainer {
    override val sessionManager get() = userManager.sessionManager
    override val authRepository by lazy { AuthRepository(RetrofitClient.authApiService, sessionManager, SecureTokenStore(context)) }
    override val legacyImporter by lazy { com.example.data.local.LegacyDataMigrator(database, sessionManager, userManager) }
    override val reviewRepository: ReviewRepository by lazy { ReviewRepository(database, sessionManager) }
    override val learningRepository: LearningRepository by lazy { LearningRepository(database, sessionManager, reviewRepository) }
    private val database: AppDatabase by lazy {
        AppDatabase.getDatabase(context)
    }

    override val quizRepository: QuizRepository by lazy {
        QuizRepository(database, sessionManager)
    }

    override val aiRepository: AIRepository by lazy {
        DirectGeminiAIRepositoryImpl(
            apiService = RetrofitClient.geminiApiService
        )
    }

    override val userManager: UserManager by lazy {
        UserManager.getInstance(context)
    }
}
