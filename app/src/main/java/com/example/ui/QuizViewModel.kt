package com.example.ui

import android.graphics.Bitmap
import android.os.CountDownTimer
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.QuizApplication
import com.example.data.local.FolderEntity
import com.example.data.local.QuestionEntity
import com.example.data.local.QuizEntity
import com.example.data.local.QuizSessionEntity
import com.example.data.local.QuizWithQuestions
import com.example.data.local.UserManager
import com.example.data.repository.AIRepository
import com.example.data.repository.QuizRepository
import com.example.data.repository.ReviewRepository
import com.example.learning.ReviewRating
import kotlinx.coroutines.CancellationException
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collect
import com.example.security.*
import com.example.data.repository.AuthRepository

sealed interface QuizGenerationState {
    object Idle : QuizGenerationState
    object Scanning : QuizGenerationState
    object Generating : QuizGenerationState
    object Success : QuizGenerationState
    data class Error(val message: String) : QuizGenerationState
}

enum class QuizMode {
    PRACTICE, EXAM
}

data class ActiveQuizState(
    val quizWithQuestions: QuizWithQuestions? = null,
    val currentQuestionIndex: Int = 0,
    val selectedAnswers: Map<Long, Int> = emptyMap(), // Question Id -> Selected option index
    val secondsRemaining: Int = 0,
    val isTimerRunning: Boolean = false,
    val isSubmitted: Boolean = false,
    val sessionEntity: QuizSessionEntity? = null,
    val quizMode: QuizMode = QuizMode.EXAM
)

class QuizViewModel(
    private val quizRepository: QuizRepository,
    private val aiRepository: AIRepository,
    private val userManager: UserManager,
    private val reviewRepository: ReviewRepository,
    private val authRepository: AuthRepository? = null
) : ViewModel() {
    val sessionManager = quizRepository.sessionManager
    private val identityLease = runCatching { sessionManager.captureOwner() }.getOrNull()
    val authBusy = MutableStateFlow(false)
    val displayName = MutableStateFlow(sessionManager.state.value?.username)
    private var accountJob: Job = SupervisorJob(viewModelScope.coroutineContext[Job])
    private var quizLease: OwnerLease? = null
    private fun launchOwned(lease: OwnerLease? = identityLease, block: suspend (OwnerLease) -> Unit) {
        if (lease == null) return
        CoroutineScope(viewModelScope.coroutineContext + accountJob).launch {
            try { if (!sessionManager.isCurrent(lease)) throw DataAccessException(); block(lease) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (sessionManager.isCurrent(lease)) reviewError.value = e.message }
        }
    }
    val reviewError = MutableStateFlow<String?>(null)
    private var quizEventKey = UUID.randomUUID().toString()
    private var quizOwner: String? = null
    private var submitting = false

    suspend fun rateFlashcard(question: QuestionEntity, rating: ReviewRating, token: String): Boolean {
        val user = currentUser.value ?: return false
        val lease = identityLease ?: return false
        if (!sessionManager.isCurrent(lease)) return false
        reviewError.value = null
        return try {
            val saved = reviewRepository.rate(question.id, question.contentVersion, rating, token, lease = lease)
            if (!saved) reviewError.value = "Câu hỏi đã thay đổi hoặc không còn tồn tại. Mở lại bộ thẻ để tiếp tục."
            saved
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { reviewError.value = e.message ?: "Không thể lưu lịch ôn."; false }
    }


    // User authentication state
    private val _currentUser = MutableStateFlow<String?>(userManager.getCurrentUser())
    val currentUser: StateFlow<String?> = _currentUser.asStateFlow()

    // Daily streak count state
    private val _streakCount = MutableStateFlow(userManager.getActiveStreakCount())
    val streakCount: StateFlow<Int> = _streakCount.asStateFlow()

    // Active dates set state
    private val _activeDates = MutableStateFlow(userManager.getActiveDates())
    val activeDates: StateFlow<Set<String>> = _activeDates.asStateFlow()

    // Streak freezes remaining state
    private val _streakFreezes = MutableStateFlow(userManager.getStreakFreezes())
    val streakFreezes: StateFlow<Int> = _streakFreezes.asStateFlow()

    // Control flag for displaying celebration popup (non-null holds streak count)
    private val _showStreakCelebration = MutableStateFlow<Int?>(null)
    val showStreakCelebration: StateFlow<Int?> = _showStreakCelebration.asStateFlow()

    fun dismissStreakCelebration() {
        _showStreakCelebration.value = null
    }

    fun refillStreakFreezes() {
        launchOwned { lease -> sessionManager.withOwnerWrite(lease) {
            userManager.refillStreakFreezes()
            _streakFreezes.value = userManager.getStreakFreezes()
        } }
    }

    // Daily study reminder settings
    private val _reminderEnabled = MutableStateFlow(userManager.isReminderEnabled())
    val reminderEnabled: StateFlow<Boolean> = _reminderEnabled.asStateFlow()

    private val _reminderHour = MutableStateFlow(userManager.getReminderHour())
    val reminderHour: StateFlow<Int> = _reminderHour.asStateFlow()

    private val _reminderMinute = MutableStateFlow(userManager.getReminderMinute())
    val reminderMinute: StateFlow<Int> = _reminderMinute.asStateFlow()

    private val _reminderDays = MutableStateFlow(userManager.getReminderDays())
    val reminderDays: StateFlow<Set<Int>> = _reminderDays.asStateFlow()

    fun updateReminderSettings(enabled: Boolean, hour: Int, minute: Int, days: Set<Int>, context: android.content.Context) {
        launchOwned { lease -> sessionManager.withOwnerWrite(lease) {
            userManager.setReminderEnabled(enabled)
            userManager.setReminderTime(hour, minute)
            userManager.setReminderDays(days)
            _reminderEnabled.value = enabled
            _reminderHour.value = hour
            _reminderMinute.value = minute
            _reminderDays.value = days
            if (enabled) {
                com.example.reminder.StudyReminderHelper.scheduleReminder(context, hour, minute)
            } else {
                com.example.reminder.StudyReminderHelper.cancelReminder(context)
            }
        } }
    }

    fun updateStreak() {
        launchOwned { lease -> sessionManager.withOwnerWrite(lease) {
            val wasUpdated = userManager.updateStreak()
            _streakCount.value = userManager.getActiveStreakCount()
            _activeDates.value = userManager.getActiveDates()
            _streakFreezes.value = userManager.getStreakFreezes()
            if (wasUpdated) {
                _showStreakCelebration.value = userManager.getActiveStreakCount()
                val todayStr = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.getDefault()).format(java.util.Date())
                userManager.setLastWelcomeShownDate(todayStr)
            }
        } }
    }

    fun authenticate(register: Boolean, username: String, password: String, complete: (String?) -> Unit) {
        if (authBusy.value) return
        authBusy.value = true
        viewModelScope.launch {
            try {
                val auth = requireNotNull(authRepository) { "Backend chưa được cấu hình." }
                if (register) auth.register(username, password) else auth.login(username, password)
                complete(null)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                complete(when (e) {
                    is java.io.IOException -> "Không thể kết nối backend. Kiểm tra mạng và địa chỉ máy chủ."
                    is retrofit2.HttpException -> when(e.code()) { 401 -> "Tên đăng nhập hoặc mật khẩu không đúng."; 429 -> "Quá nhiều lần thử. Vui lòng đợi rồi thử lại."; 409 -> "Tên đăng nhập đã được sử dụng."; else -> "Yêu cầu không hợp lệ. Mật khẩu đăng ký cần 15–128 ký tự." }
                    else -> "Không thể mở phiên. Vui lòng đăng nhập lại."
                })
            } finally { authBusy.value = false }
        }
    }

    fun logout() {
        countdownTimer?.cancel()
        _activeQuiz.value = ActiveQuizState()
        quizOwner = null
        reviewError.value = null
        viewModelScope.launch { authRepository?.logout() ?: sessionManager.signOut() }
        _currentUser.value = null
        _streakCount.value = userManager.getActiveStreakCount()
        _reminderEnabled.value = false
        _reminderHour.value = 20
        _reminderMinute.value = 0
        _reminderDays.value = setOf(1, 2, 3, 4, 5, 6, 7)
        _streakFreezes.value = 2
        _activeDates.value = emptySet()
        _showStreakCelebration.value = null
    }

    fun isUserLoggedIn(): Boolean {
        return userManager.isUserLoggedIn()
    }

    // List of quizzes with questions
    val quizzes = quizRepository.allQuizzesWithQuestions

    // History logs of submitted sessions
    val sessions = quizRepository.allSessions

    // List of folders
    val folders = quizRepository.allFolders

    // Folder CRUD operations
    fun createFolder(name: String) {
        launchOwned { lease ->
            quizRepository.insertFolder(FolderEntity(name = name), lease = lease)
        }
    }

    fun updateFolder(folderId: Long, name: String) {
        launchOwned { lease ->
            quizRepository.updateFolder(FolderEntity(id = folderId, name = name), lease = lease)
        }
    }

    fun deleteFolder(folderId: Long) {
        launchOwned { lease ->
            quizRepository.deleteFolderById(folderId, lease = lease)
        }
    }

    fun moveQuizToFolder(quizId: Long, folderId: Long?) {
        launchOwned { lease ->
            quizRepository.updateQuizFolder(quizId, folderId, lease = lease)
        }
    }

    // AI Generation state
    private val _generationState = MutableStateFlow<QuizGenerationState>(QuizGenerationState.Idle)
    val generationState: StateFlow<QuizGenerationState> = _generationState.asStateFlow()

    // Screen navigation / active test control state
    private val _activeQuiz = MutableStateFlow(ActiveQuizState())
    val activeQuiz: StateFlow<ActiveQuizState> = _activeQuiz.asStateFlow()

    // AI explanations caching
    private val _explanations = MutableStateFlow<Map<Long, String>>(emptyMap())
    val explanations: StateFlow<Map<Long, String>> = _explanations.asStateFlow()

    // Explanation loading states
    private val _loadingExplanations = MutableStateFlow<Set<Long>>(emptySet())
    val loadingExplanations: StateFlow<Set<Long>> = _loadingExplanations.asStateFlow()

    private var countdownTimer: CountDownTimer? = null

    // Reset API Generation State
    fun resetGenerationState() {
        _generationState.value = QuizGenerationState.Idle
    }

    // Capture image & request quiz generation from Gemini
    fun generateQuizFromImage(bitmap: Bitmap, promptAddition: String = "", targetQuizId: Long? = null, folderId: Long? = null) {
        _generationState.value = QuizGenerationState.Generating
        launchOwned { lease ->
            val result = aiRepository.generateQuizFromImage(bitmap, promptAddition)
            if (!sessionManager.isCurrent(lease)) return@launchOwned
            result.fold(
                onSuccess = { generated ->
                    if (!sessionManager.isCurrent(lease)) return@launchOwned
                    try {
                        if (targetQuizId != null) {
                            // Add questions to existing quiz
                            val questionEntities = generated.questions.map { q ->
                                QuestionEntity(
                                    quizId = targetQuizId,
                                    text = q.text,
                                    options = q.options,
                                    correctOptionIndex = q.correctOptionIndex
                                )
                            }
                            quizRepository.addQuestions(questionEntities, lease = lease)
                        } else {
                            // Persist NEW quiz to Database
                            val quizEntity = QuizEntity(
                                title = generated.title,
                                topic = generated.topic,
                                durationMinutes = 10 + (generated.questions.size * 2), // Dynamic quiz length
                                folderId = folderId
                            )
                            val questionEntities = generated.questions.map { q ->
                                QuestionEntity(
                                    quizId = 0, // Assigned inside the repository transaction
                                    text = q.text,
                                    options = q.options,
                                    correctOptionIndex = q.correctOptionIndex
                                )
                            }

                            quizRepository.insertQuizWithQuestions(quizEntity, questionEntities, lease = lease)
                        }
                        _generationState.value = QuizGenerationState.Success
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        if (!sessionManager.isCurrent(lease)) return@launchOwned
                        _generationState.value = QuizGenerationState.Error("DB error: " + (e.message ?: "Failed to save quiz."))
                    }
                },
                onFailure = { error ->
                    if (!sessionManager.isCurrent(lease)) return@launchOwned
                    _generationState.value = QuizGenerationState.Error(error.message ?: "Unknown error while calling AI.")
                }
            )
        }
    }

    // Generate quiz from text prompt
    fun generateQuizFromText(prompt: String, targetQuizId: Long? = null, folderId: Long? = null) {
        _generationState.value = QuizGenerationState.Generating
        launchOwned { lease ->
            val result = aiRepository.generateQuizFromText(prompt)
            if (!sessionManager.isCurrent(lease)) return@launchOwned
            result.fold(
                onSuccess = { generated ->
                    try {
                        if (targetQuizId != null) {
                            // Add questions to existing quiz
                            val questionEntities = generated.questions.map { q ->
                                QuestionEntity(
                                    quizId = targetQuizId,
                                    text = q.text,
                                    options = q.options,
                                    correctOptionIndex = q.correctOptionIndex
                                )
                            }
                            quizRepository.addQuestions(questionEntities, lease = lease)
                        } else {
                            // Persist NEW quiz to Database
                            val quizEntity = QuizEntity(
                                title = generated.title,
                                topic = generated.topic,
                                durationMinutes = 10 + (generated.questions.size * 2),
                                folderId = folderId
                            )
                            val questionEntities = generated.questions.map { q ->
                                QuestionEntity(
                                    quizId = 0,
                                    text = q.text,
                                    options = q.options,
                                    correctOptionIndex = q.correctOptionIndex
                                )
                            }
                            quizRepository.insertQuizWithQuestions(quizEntity, questionEntities, lease = lease)
                        }
                        _generationState.value = QuizGenerationState.Success
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        if (!sessionManager.isCurrent(lease)) return@launchOwned
                        _generationState.value = QuizGenerationState.Error("DB error: " + (e.message ?: "Failed to save quiz."))
                    }
                },
                onFailure = { error ->
                    _generationState.value = QuizGenerationState.Error(error.message ?: "Unknown error while calling AI.")
                }
            )
        }
    }

    // Create a mock default or quick manual quiz
    fun createQuickQuiz(title: String, topic: String, duration: Int, questionsList: List<QuestionEntity>, folderId: Long? = null) {
        launchOwned { lease ->
            val quizEntity = QuizEntity(title = title, topic = topic, durationMinutes = duration, folderId = folderId)
            quizRepository.insertQuizWithQuestions(quizEntity, questionsList, lease = lease)
        }
    }

    fun addQuestion(quizId: Long, text: String, options: List<String>, correctIndex: Int) {
        launchOwned { lease ->
            val question = QuestionEntity(
                quizId = quizId,
                text = text,
                options = options,
                correctOptionIndex = correctIndex
            )
            quizRepository.addQuestion(question, lease = lease)
        }
    }

    fun updateQuestion(questionId: Long, quizId: Long, text: String, options: List<String>, correctIndex: Int) {
        launchOwned { lease ->
            val question = QuestionEntity(
                id = questionId,
                quizId = quizId,
                text = text,
                options = options,
                correctOptionIndex = correctIndex
            )
            quizRepository.updateQuestion(question, lease = lease)
        }
    }

    fun deleteQuestion(question: QuestionEntity) {
        launchOwned { lease ->
            quizRepository.deleteQuestion(question, lease = lease)
        }
    }

    // Delete a particular quiz
    fun deleteQuiz(quizId: Long) {
        launchOwned { lease ->
            quizRepository.deleteQuizById(quizId, lease = lease)
        }
    }

    // --- QUIZ GAMEPLAY CONTROL ---

    fun loadQuizAndSession(quizId: Long, sessionId: Long) {
        launchOwned { lease ->
            val quizWithQuestions = quizRepository.getQuizWithQuestionsById(quizId, lease = lease)
            val session = quizRepository.getSessionById(sessionId, lease = lease)
            
            if (quizWithQuestions != null && session != null && session.quizId == quizId && sessionManager.isCurrent(lease)) {
                _activeQuiz.value = ActiveQuizState(
                    quizWithQuestions = quizWithQuestions,
                    currentQuestionIndex = 0,
                    selectedAnswers = session.answersMap,
                    secondsRemaining = 0,
                    isTimerRunning = false,
                    isSubmitted = true,
                    sessionEntity = session
                )
            }
        }
    }

    // Initialize an active quiz session
    fun startQuizSession(quizWithQuestions: QuizWithQuestions, mode: QuizMode) {
        val lease = sessionManager.captureOwner()
        if (quizWithQuestions.quiz.ownerId != lease.ownerId) return
        quizLease = lease
        countdownTimer?.cancel()
        quizEventKey = UUID.randomUUID().toString()
        quizOwner = currentUser.value
        reviewError.value = null

        val totalDurationSeconds = quizWithQuestions.quiz.durationMinutes * 60
        _activeQuiz.value = ActiveQuizState(
            quizWithQuestions = quizWithQuestions,
            currentQuestionIndex = 0,
            selectedAnswers = emptyMap(),
            secondsRemaining = if (mode == QuizMode.EXAM) totalDurationSeconds else 0,
            isTimerRunning = (mode == QuizMode.EXAM),
            isSubmitted = false,
            sessionEntity = null,
            quizMode = mode
        )

        _explanations.value = emptyMap() // Clear old explanations
        _loadingExplanations.value = emptySet()

        if (mode == QuizMode.EXAM) {
            startTimer(totalDurationSeconds)
        }
    }

    private fun startTimer(seconds: Int) {
        val lease = quizLease ?: return
        countdownTimer = object : CountDownTimer(seconds * 1000L, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                if (!sessionManager.isCurrent(lease)) { cancel(); return }
                val currentSecs = (millisUntilFinished / 1000).toInt()
                _activeQuiz.value = _activeQuiz.value.copy(
                    secondsRemaining = currentSecs
                )
            }

            override fun onFinish() {
                if (!sessionManager.isCurrent(lease)) return
                _activeQuiz.value = _activeQuiz.value.copy(
                    secondsRemaining = 0,
                    isTimerRunning = false
                )
                submitQuiz()
            }
        }.start()
    }

    // Select an answer for current active question
    fun selectAnswer(questionId: Long, optionIndex: Int) {
        if (quizLease?.let(sessionManager::isCurrent) != true) return
        val currentState = _activeQuiz.value
        if (currentState.isSubmitted || submitting) return
        val question = currentState.quizWithQuestions?.questions?.find { it.id == questionId } ?: return
        if (optionIndex !in question.options.indices) return
        if (currentState.quizMode == QuizMode.PRACTICE && questionId in currentState.selectedAnswers) return

        val updatedAnswers = currentState.selectedAnswers.toMutableMap()
        updatedAnswers[questionId] = optionIndex

        _activeQuiz.value = currentState.copy(
            selectedAnswers = updatedAnswers
        )

        // Luyện tập xong 1 câu -> update streak
        if (currentState.quizMode == QuizMode.PRACTICE) {
            val user = quizOwner ?: return
            val token = "practice:$quizEventKey:$questionId"
            launchOwned { lease ->
                try { reviewRepository.recordAnswer(question.id, question.contentVersion, optionIndex, token, lease = lease) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { reviewError.value = "Không thể lưu kết quả ôn: ${e.message}" }
            }
            updateStreak()
        }
    }

    // Move next or previous question
    fun navigateToQuestion(index: Int) {
        val currentState = _activeQuiz.value
        val quiz = currentState.quizWithQuestions ?: return
        if (index in 0 until quiz.questions.size) {
            _activeQuiz.value = currentState.copy(
                currentQuestionIndex = index
            )
        }
    }

    // Submit the quiz attempt, grade correctness & save log
    fun submitQuiz() {
        val originalLease = quizLease ?: return
        if (!sessionManager.isCurrent(originalLease)) return
        countdownTimer?.cancel()
        val currentState = _activeQuiz.value
        val quiz = currentState.quizWithQuestions ?: return
        if (currentState.isSubmitted || submitting) return
        val user = quizOwner ?: return
        val runKey = quizEventKey
        submitting = true
        reviewError.value = null

        // Calculate score
        var correctCount = 0
        quiz.questions.forEach { question ->
            val selected = currentState.selectedAnswers[question.id]
            if (selected == question.correctOptionIndex) {
                correctCount++
            }
        }

        val totalQuestions = quiz.questions.size
        val percentage = if (totalQuestions > 0) {
            (correctCount.toDouble() / totalQuestions.toDouble()) * 100.0
        } else {
            0.0
        }

        // Prepare QuizSessionEntity
        val session = QuizSessionEntity(
            quizId = quiz.quiz.id,
            startTime = System.currentTimeMillis() - ((quiz.quiz.durationMinutes * 60) - currentState.secondsRemaining) * 1000,
            endTime = System.currentTimeMillis(),
            score = percentage,
            correctAnswersCount = correctCount,
            totalQuestionsCount = totalQuestions,
            answersMap = currentState.selectedAnswers
        )

        launchOwned(originalLease) { lease ->
            try {
                val sessionId = reviewRepository.saveQuizSession(session, quiz.questions,
                    eventPrefix = if (currentState.quizMode == QuizMode.EXAM) "exam:$runKey" else "practice:$runKey", lease = lease)
                if (sessionManager.isCurrent(lease) && currentUser.value == user && quizEventKey == runKey) {
                    _activeQuiz.value = currentState.copy(isSubmitted = true, isTimerRunning = false,
                        sessionEntity = session.copy(id = sessionId))
                    updateStreak()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { reviewError.value = "Không thể lưu bài làm: ${e.message}. Hãy nộp lại." }
            finally { submitting = false }
        }
    }

    // --- AI TUTOR EXPLAINER ENGINE ---

    fun getAIExplanation(question: QuestionEntity, selectedIndex: Int) {
        val questionId = question.id
        
        // If it's already loading, don't trigger again
        if (_loadingExplanations.value.contains(questionId)) {
            return
        }

        // If there's an existing successful explanation, we don't need to fetch it again.
        // But if it's an error message, we allow retrying.
        val existing = _explanations.value[questionId]
        if (existing != null && !existing.startsWith("Không thể tải giải tích")) {
            return
        }

        _loadingExplanations.value = _loadingExplanations.value + questionId

        launchOwned { lease ->
            val correctText = question.options.getOrNull(question.correctOptionIndex) ?: "N/A"
            val userText = question.options.getOrNull(selectedIndex) ?: "N/A"

            val result = aiRepository.getExplanationForAnswer(
                questionText = question.text,
                options = question.options,
                correctAnswer = correctText,
                userAnswer = userText
            )

            if (!sessionManager.isCurrent(lease)) return@launchOwned
            result.fold(
                onSuccess = { explanation ->
                    if (!sessionManager.isCurrent(lease)) return@launchOwned
                    val updated = _explanations.value.toMutableMap()
                    updated[questionId] = explanation
                    _explanations.value = updated
                },
                onFailure = { error ->
                    val updated = _explanations.value.toMutableMap()
                    updated[questionId] = "Không thể tải giải tích từ Gemini trợ lý: \n${error.message}"
                    _explanations.value = updated
                }
            )
            _loadingExplanations.value = _loadingExplanations.value - questionId
        }
    }

    override fun onCleared() {
        super.onCleared()
        countdownTimer?.cancel()
    }

    init {
        viewModelScope.launch {
            userManager.settingsChanges().collect {
                val lease = identityLease ?: return@collect
                try {
                    sessionManager.withOwnerWrite(lease) {
                        _streakCount.value = userManager.getActiveStreakCount(); _activeDates.value = userManager.getActiveDates()
                        _reminderEnabled.value = userManager.isReminderEnabled(); _reminderHour.value = userManager.getReminderHour()
                        _reminderMinute.value = userManager.getReminderMinute(); _reminderDays.value = userManager.getReminderDays()
                        _streakFreezes.value = userManager.getStreakFreezes()
                    }
                } catch (_: DataAccessException) { /* The account changed while this refresh waited for the gate. */ }
            }
        }
        viewModelScope.launch {
            sessionManager.revision.collect {
                accountJob.cancel(); accountJob = SupervisorJob(viewModelScope.coroutineContext[Job])
                countdownTimer?.cancel(); quizLease = null; quizOwner = null; submitting = false
                _activeQuiz.value = ActiveQuizState(); _generationState.value = QuizGenerationState.Idle
                _explanations.value = emptyMap(); _loadingExplanations.value = emptySet(); reviewError.value = null
                _currentUser.value = sessionManager.state.value?.id
                displayName.value = sessionManager.state.value?.username
                _streakCount.value = userManager.getActiveStreakCount(); _activeDates.value = userManager.getActiveDates()
                _reminderEnabled.value = userManager.isReminderEnabled(); _reminderHour.value = userManager.getReminderHour()
                _reminderMinute.value = userManager.getReminderMinute(); _reminderDays.value = userManager.getReminderDays()
                _streakFreezes.value = userManager.getStreakFreezes(); _showStreakCelebration.value = null
            }
        }
    }

    // Manual Factory provider to load without Hilt (robust setup)
    companion object {
        fun provideFactory(
            quizRepository: QuizRepository,
            aiRepository: AIRepository,
            userManager: UserManager,
            reviewRepository: ReviewRepository,
            authRepository: AuthRepository? = null
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return QuizViewModel(quizRepository, aiRepository, userManager, reviewRepository, authRepository) as T
            }
        }
    }
}
