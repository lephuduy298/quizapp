package com.example.security

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OwnershipMigrationTest {
    @Test fun migrationPreservesSharedDataWithoutAttributingItToFirstLogin() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "ownership-migration-test.db"
        context.deleteDatabase(name)
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
            old.execSQL("CREATE TABLE folders(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,name TEXT NOT NULL,createdAt INTEGER NOT NULL)")
            old.execSQL("CREATE TABLE quizzes(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,title TEXT NOT NULL,topic TEXT NOT NULL,durationMinutes INTEGER NOT NULL,folderId INTEGER,createdAt INTEGER NOT NULL,FOREIGN KEY(folderId) REFERENCES folders(id) ON DELETE SET NULL)")
            old.execSQL("CREATE INDEX index_quizzes_folderId ON quizzes(folderId)")
            old.execSQL("CREATE TABLE questions(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,quizId INTEGER NOT NULL,text TEXT NOT NULL,options TEXT NOT NULL,correctOptionIndex INTEGER NOT NULL,FOREIGN KEY(quizId) REFERENCES quizzes(id) ON DELETE CASCADE)")
            old.execSQL("CREATE INDEX index_questions_quizId ON questions(quizId)")
            old.execSQL("CREATE TABLE quiz_sessions(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,quizId INTEGER NOT NULL,startTime INTEGER NOT NULL,endTime INTEGER NOT NULL,score REAL NOT NULL,correctAnswersCount INTEGER NOT NULL,totalQuestionsCount INTEGER NOT NULL,answersMap TEXT NOT NULL,FOREIGN KEY(quizId) REFERENCES quizzes(id) ON DELETE CASCADE)")
            old.execSQL("CREATE INDEX index_quiz_sessions_quizId ON quiz_sessions(quizId)")
            old.execSQL("INSERT INTO quizzes VALUES(1,'Shared','Test',5,NULL,100)")
            old.execSQL("INSERT INTO questions VALUES(1,1,'Question','[\"A\",\"B\"]',0)")
            old.execSQL("UPDATE sqlite_sequence SET seq=500 WHERE name='questions'")
            old.version = 2
        }
        val db = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries()
            .addMigrations(AppDatabase.MIGRATION_2_3, AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5).build()
        try {
            assertEquals(1, db.quizDao().getAllQuizzesFlow(LegacyOwners.SHARED).firstValue().size)
            assertTrue(db.quizDao().getAllQuizzesFlow("11111111-1111-4111-8111-111111111111").firstValue().isEmpty())
            val id = db.quizDao().insertQuestion(QuestionEntity(quizId = 1, text = "New", options = listOf("A", "B"), correctOptionIndex = 0))
            assertTrue(id > 500)
            db.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        } finally { db.close(); context.deleteDatabase(name) }
    }
    private suspend fun <T> kotlinx.coroutines.flow.Flow<T>.firstValue(): T = first()
}
