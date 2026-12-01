package com.example.data.local

import androidx.room.withTransaction
import com.example.security.*
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class LegacyImportPreview(val id: String, val source: String, val quizCount: Int, val questionCount: Int,
    val progressCount: Int, internal val lease: OwnerLease, internal val fingerprint: String)

class LegacyDataMigrator(private val db: AppDatabase, private val session: SessionManager, private val users: UserManager) {
    private val previews = mutableMapOf<String, LegacyImportPreview>()
    private val dao = db.legacyDao()
    private suspend fun fingerprint(source: String): String {
        val legacyOwner = LegacyOwners.user(source)
        val content = listOf(db.quizDao().getAllQuizzesWithQuestionsFlow(LegacyOwners.SHARED).first(),
            db.learningDao().skills(LegacyOwners.SHARED), db.folderDao().getAllFoldersFlow(LegacyOwners.SHARED).first(),
            db.reviewDao().allProgress(legacyOwner), db.learningDao().attempts(legacyOwner), dao.sessions(legacyOwner), dao.events(legacyOwner)).toString()
        return MessageDigest.getInstance("SHA-256").digest(content.toByteArray()).joinToString("") { "%02x".format(it) }
    }
    suspend fun preview(localUsername: String, localPassword: String): LegacyImportPreview {
        val lease = session.captureOwner()
        return session.withOwnerWrite(lease) { owner -> db.withTransaction {
            val source = localUsername.trim().lowercase(Locale.ROOT)
            val link = dao.link(source)
            if (link != null && link.ownerId != owner) throw DataAccessException()
            check(users.verifyLegacy(source, localPassword)) { "Thông tin tài khoản cũ không đúng hoặc đã được chuyển." }
            LegacyImportPreview(UUID.randomUUID().toString(), source,
                db.quizDao().getAllQuizzesFlow(LegacyOwners.SHARED).first().size,
                db.learningDao().questions(LegacyOwners.SHARED).size,
                db.reviewDao().allProgress(LegacyOwners.user(source)).size, lease, fingerprint(source))
                .also { previews.clear(); previews[it.id] = it }
        } }
    }
    suspend fun confirmImport(previewId: String) {
        val preview = previews[previewId] ?: throw DataAccessException()
        session.withOwnerWrite(preview.lease) { owner ->
            db.withTransaction {
                val link = dao.link(preview.source)
                if (link != null && link.ownerId != owner) throw DataAccessException()
                if (link?.state != "COMPLETE") {
                    check(fingerprint(preview.source) == preview.fingerprint) { "Dữ liệu cũ đã đổi. Hãy xem trước lại." }
                    clone(preview.source, owner)
                    dao.saveLink(LegacyAccountLinkEntity(preview.source, owner, "PENDING_SETTINGS"))
                }
            }
            finishSettings(preview.source, owner)
        }
    }
    suspend fun recover() {
        val lease = session.captureOwner()
        session.withOwnerWrite(lease) { owner -> dao.pending(owner).forEach { finishSettings(it.legacyUserKey, owner) } }
    }
    private suspend fun mapped(owner: String, type: String, sourceOwner: String, id: Any, create: suspend () -> String): String {
        dao.mapping(owner, type, sourceOwner, id.toString())?.let { return it.targetId }
        val result = create()
        dao.insertMapping(LegacyImportMapEntity(owner, type, sourceOwner, id.toString(), result))
        return result
    }
    private suspend fun clone(source: String, owner: String) {
        val shared = LegacyOwners.SHARED
        val oldOwner = LegacyOwners.user(source)
        val skills = mutableMapOf<Long, Long>()
        val folders = mutableMapOf<Long, Long>()
        val quizzes = mutableMapOf<Long, Long>()
        val questions = mutableMapOf<Long, Long>()
        val sessions = mutableMapOf<Long, Long>()
        for (skill in db.learningDao().skills(shared)) skills[skill.id] = mapped(owner, "skill", shared, skill.id) {
            val existing = db.learningDao().findSkill(owner, skill.subject, skill.name)
            (existing?.id ?: db.learningDao().insertSkill(skill.copy(id = 0, ownerId = owner))).toString()
        }.toLong()
        for (folder in db.folderDao().getAllFoldersFlow(shared).first()) folders[folder.id] = mapped(owner, "folder", shared, folder.id) {
            db.folderDao().insertFolder(folder.copy(id = 0, ownerId = owner)).toString()
        }.toLong()
        for (bank in db.quizDao().getAllQuizzesWithQuestionsFlow(shared).first()) {
            val quiz = bank.quiz
            val quizId = mapped(owner, "quiz", shared, quiz.id) {
                db.quizDao().insertQuiz(quiz.copy(id = 0, ownerId = owner, folderId = quiz.folderId?.let(folders::get))).toString()
            }.toLong()
            quizzes[quiz.id] = quizId
            for (question in bank.questions) questions[question.id] = mapped(owner, "question", shared, question.id) {
                db.quizDao().insertQuestion(question.copy(id = 0, quizId = quizId, skillId = question.skillId?.let(skills::get))).toString()
            }.toLong()
        }
        for (entry in dao.sessions(oldOwner)) sessions[entry.id] = mapped(owner, "session", oldOwner, entry.id) {
            db.learningDao().insertSession(entry.copy(id = 0, ownerId = owner,
                quizId = entry.quizId?.let { quizzes[it] ?: it }, folderId = entry.folderId?.let { folders[it] ?: it },
                skillId = entry.skillId?.let { skills[it] ?: it }, currentQuestionId = entry.currentQuestionId?.let { questions[it] ?: it },
                baseline = entry.baseline.mapKeys { (id, _) -> skills[id] ?: id })).toString()
        }.toLong()
        for (attempt in db.learningDao().attempts(oldOwner)) mapped(owner, "attempt", oldOwner, attempt.id) {
            db.learningDao().insertAttempt(attempt.copy(id = 0, ownerId = owner,
                sessionId = sessions[attempt.sessionId] ?: attempt.sessionId,
                questionId = questions[attempt.questionId] ?: attempt.questionId,
                skillId = skills[attempt.skillId] ?: attempt.skillId)).toString()
        }
        for (progress in db.reviewDao().allProgress(oldOwner)) {
            val id = questions[progress.questionId] ?: error("Không tìm thấy câu hỏi nguồn để giữ tiến độ.")
            if (db.reviewDao().progress(owner, id) == null) db.reviewDao().save(progress.copy(ownerId = owner, questionId = id))
        }
        for (event in dao.events(oldOwner)) mapped(owner, "event", oldOwner, event.eventKey) {
            val key = UUID.randomUUID().toString()
            db.reviewDao().insertEvent(event.copy(ownerId = owner, questionId = questions[event.questionId] ?: error("Câu nguồn không tồn tại."), eventKey = key))
            key
        }
    }
    private suspend fun finishSettings(source: String, owner: String) {
        withContext(Dispatchers.IO) {
            val prefixes = listOf("streak_count_", "streak_last_date_", "streak_active_dates_", "streak_freezes_", "last_shown_welcome_streak_date_",
                "reminder_enabled_", "reminder_hour_", "reminder_minute_", "reminder_days_", "review_due_enabled_")
            val all = users.legacyPrefs.all
            val editor = users.prefs.edit()
            for (prefix in prefixes) {
                val values = all.filterKeys { it.startsWith(prefix) && it.removePrefix(prefix).trim().lowercase(Locale.ROOT) == source }.values.distinct()
                if (users.prefs.contains(prefix + owner) || values.size != 1) continue
                when (val value = values.single()) {
                    is String -> editor.putString(prefix + owner, value)
                    is Int -> editor.putInt(prefix + owner, value)
                    is Long -> editor.putLong(prefix + owner, value)
                    is Boolean -> editor.putBoolean(prefix + owner, value)
                }
            }
            check(editor.commit()) { "Không thể hoàn tất chuyển cài đặt. Hãy thử lại." }
            check(users.legacyPrefs.edit().remove("user_pass_$source").commit()) { "Chưa thể dọn thông tin tài khoản cũ. Hãy thử lại." }
        }
        db.withTransaction { dao.saveLink(LegacyAccountLinkEntity(source, owner, "COMPLETE")) }
    }
}
