package com.example.learning

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReviewMigrationTest {
    @Test fun versionThreeMigrationPreservesLearningAndSeedsOnlyOwnedCurrentEvidence() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val name = "review-migration-test.db"
        context.deleteDatabase(name)
        val helper = FrameworkSQLiteOpenHelperFactory().create(SupportSQLiteOpenHelper.Configuration.builder(context).name(name)
            .callback(object : SupportSQLiteOpenHelper.Callback(3) {
                override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE folders(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,name TEXT NOT NULL,createdAt INTEGER NOT NULL)")
                    db.execSQL("CREATE TABLE quizzes(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,title TEXT NOT NULL,topic TEXT NOT NULL,durationMinutes INTEGER NOT NULL,folderId INTEGER,createdAt INTEGER NOT NULL,FOREIGN KEY(folderId) REFERENCES folders(id) ON DELETE SET NULL)")
                    db.execSQL("CREATE INDEX index_quizzes_folderId ON quizzes(folderId)")
                    db.execSQL("CREATE TABLE questions(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,quizId INTEGER NOT NULL,text TEXT NOT NULL,options TEXT NOT NULL,correctOptionIndex INTEGER NOT NULL,FOREIGN KEY(quizId) REFERENCES quizzes(id) ON DELETE CASCADE)")
                    db.execSQL("CREATE INDEX index_questions_quizId ON questions(quizId)")
                    db.execSQL("CREATE TABLE quiz_sessions(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,quizId INTEGER NOT NULL,startTime INTEGER NOT NULL,endTime INTEGER NOT NULL,score REAL NOT NULL,correctAnswersCount INTEGER NOT NULL,totalQuestionsCount INTEGER NOT NULL,answersMap TEXT NOT NULL,FOREIGN KEY(quizId) REFERENCES quizzes(id) ON DELETE CASCADE)")
                    db.execSQL("CREATE INDEX index_quiz_sessions_quizId ON quiz_sessions(quizId)")
                    AppDatabase.MIGRATION_2_3.migrate(db)
                    db.execSQL("INSERT INTO quizzes VALUES(1,'Shared','Test',5,NULL,100)")
                    db.execSQL("INSERT INTO questions VALUES(1,1,'Q','[\"A\",\"B\"]',0,1,2,1)")
                    for ((id, user, version, correct, skipped) in listOf(
                        listOf(1, "student", 1, 0, 0), listOf(2, "student", 1, 1, 0),
                        listOf(3, "other", 1, 0, 1), listOf(4, "edited", 0, 0, 0))) {
                        db.execSQL("INSERT INTO question_attempts(id,sessionId,userKey,questionId,contentVersion,skillId,difficulty,correct,skipped,selectedOption,confidence,activeMillis,answeredAt) VALUES(?,?,?,1,?,1,2,?,?,1,2,10,?)", arrayOf(id, id, user, version, correct, skipped, (id as Int) * 100))
                    }
                }
                override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, old: Int, new: Int) = Unit
            }).build())
        helper.writableDatabase; helper.close()
        val migrated = Room.databaseBuilder(context, AppDatabase::class.java, name).allowMainThreadQueries()
            .addMigrations(AppDatabase.MIGRATION_3_4, AppDatabase.MIGRATION_4_5).build()
        try {
            assertEquals(1, migrated.learningDao().questions(LegacyOwners.SHARED).size)
            val p = requireNotNull(migrated.reviewDao().progress(LegacyOwners.user("student"), 1))
            assertEquals(2, p.reviewCount); assertEquals(1, p.mistakeCount); assertEquals(0L, p.nextReviewAt)
            assertNull(migrated.reviewDao().progress(LegacyOwners.user("other"), 1))
            assertNull(migrated.reviewDao().progress(LegacyOwners.user("edited"), 1))
        } finally { migrated.close(); context.deleteDatabase(name) }
    }
}
