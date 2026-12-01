package com.example.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val OwnershipMigration = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        val tables = listOf("folders", "quizzes", "questions", "quiz_sessions", "skills", "learning_sessions", "question_attempts", "review_progress", "review_events")
        val sequences = mutableMapOf<String, Long>()
        db.query("SELECT name,seq FROM sqlite_sequence").use { cursor ->
            while (cursor.moveToNext()) sequences[cursor.getString(0)] = cursor.getLong(1)
        }
        db.query("SELECT MAX(questionId), MAX(skillId), MAX(sessionId) FROM question_attempts").use {
            if (it.moveToFirst()) {
                sequences["questions"] = maxOf(sequences["questions"] ?: 0, it.getLong(0))
                sequences["skills"] = maxOf(sequences["skills"] ?: 0, it.getLong(1))
                sequences["learning_sessions"] = maxOf(sequences["learning_sessions"] ?: 0, it.getLong(2))
            }
        }
        val indices = mutableListOf<String>()
        db.query("SELECT name FROM sqlite_master WHERE type='index' AND sql IS NOT NULL").use {
            while (it.moveToNext()) indices += it.getString(0)
        }
        indices.forEach { db.execSQL("DROP INDEX \"${it.replace("\"", "\"\"")}\"") }
        tables.forEach { db.execSQL("ALTER TABLE $it RENAME TO legacy_v4_$it") }

        val definitions = listOf(
            "CREATE TABLE folders(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,name TEXT NOT NULL,createdAt INTEGER NOT NULL,ownerId TEXT NOT NULL)",
            "CREATE TABLE quizzes(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,title TEXT NOT NULL,topic TEXT NOT NULL,durationMinutes INTEGER NOT NULL,folderId INTEGER,createdAt INTEGER NOT NULL,ownerId TEXT NOT NULL,FOREIGN KEY(folderId,ownerId) REFERENCES folders(id,ownerId) ON DELETE NO ACTION)",
            "CREATE TABLE questions(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,quizId INTEGER NOT NULL,text TEXT NOT NULL,options TEXT NOT NULL,correctOptionIndex INTEGER NOT NULL,skillId INTEGER,difficulty INTEGER NOT NULL DEFAULT 2,contentVersion INTEGER NOT NULL DEFAULT 1,FOREIGN KEY(quizId) REFERENCES quizzes(id) ON DELETE CASCADE)",
            "CREATE TABLE quiz_sessions(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,quizId INTEGER NOT NULL,startTime INTEGER NOT NULL,endTime INTEGER NOT NULL,score REAL NOT NULL,correctAnswersCount INTEGER NOT NULL,totalQuestionsCount INTEGER NOT NULL,answersMap TEXT NOT NULL,ownerId TEXT NOT NULL,FOREIGN KEY(quizId,ownerId) REFERENCES quizzes(id,ownerId) ON DELETE CASCADE)",
            "CREATE TABLE skills(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,subject TEXT NOT NULL,name TEXT NOT NULL,ownerId TEXT NOT NULL)",
            "CREATE TABLE learning_sessions(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,ownerId TEXT NOT NULL,quizId INTEGER,folderId INTEGER,skillId INTEGER,targetCount INTEGER NOT NULL,startedAt INTEGER NOT NULL,completedAt INTEGER,currentQuestionId INTEGER,currentVersion INTEGER NOT NULL,reason TEXT NOT NULL,answered INTEGER NOT NULL,selectedOption INTEGER,accumulatedMillis INTEGER NOT NULL,baseline TEXT NOT NULL)",
            "CREATE TABLE question_attempts(id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,sessionId INTEGER NOT NULL,ownerId TEXT NOT NULL,questionId INTEGER NOT NULL,contentVersion INTEGER NOT NULL,skillId INTEGER NOT NULL,difficulty INTEGER NOT NULL,correct INTEGER NOT NULL,skipped INTEGER NOT NULL,selectedOption INTEGER,confidence INTEGER,activeMillis INTEGER NOT NULL,answeredAt INTEGER NOT NULL)",
            "CREATE TABLE review_progress(ownerId TEXT NOT NULL,questionId INTEGER NOT NULL,contentVersion INTEGER NOT NULL,stage INTEGER NOT NULL,nextReviewAt INTEGER,lastReviewedAt INTEGER,reviewCount INTEGER NOT NULL,mistakeCount INTEGER NOT NULL,lastWrongAt INTEGER,lastSelectedOption INTEGER,note TEXT NOT NULL,isFavorite INTEGER NOT NULL,PRIMARY KEY(ownerId,questionId),FOREIGN KEY(questionId) REFERENCES questions(id) ON DELETE CASCADE)",
            "CREATE TABLE review_events(ownerId TEXT NOT NULL,eventKey TEXT NOT NULL,questionId INTEGER NOT NULL,contentVersion INTEGER NOT NULL,createdAt INTEGER NOT NULL,PRIMARY KEY(ownerId,eventKey),FOREIGN KEY(questionId) REFERENCES questions(id) ON DELETE CASCADE)",
            "CREATE TABLE legacy_account_links(legacyUserKey TEXT NOT NULL PRIMARY KEY,ownerId TEXT NOT NULL,state TEXT NOT NULL)",
            "CREATE TABLE legacy_import_map(ownerId TEXT NOT NULL,sourceType TEXT NOT NULL,sourceOwner TEXT NOT NULL,sourceId TEXT NOT NULL,targetId TEXT NOT NULL,PRIMARY KEY(ownerId,sourceType,sourceOwner,sourceId))"
        )
        definitions.forEach(db::execSQL)
        fun index(table: String, columns: String, unique: Boolean = false) {
            val name = "index_${table}_${columns.replace(',', '_')}"
            db.execSQL("CREATE ${if (unique) "UNIQUE " else ""}INDEX $name ON $table($columns)")
        }
        index("folders", "id,ownerId", true); index("folders", "ownerId")
        index("quizzes", "folderId,ownerId"); index("quizzes", "id,ownerId", true); index("quizzes", "ownerId")
        index("questions", "quizId"); index("quiz_sessions", "quizId,ownerId"); index("quiz_sessions", "ownerId")
        index("skills", "ownerId,subject,name", true); index("learning_sessions", "ownerId")
        index("question_attempts", "ownerId"); index("question_attempts", "sessionId"); index("question_attempts", "sessionId,questionId", true)
        index("review_progress", "questionId"); index("review_progress", "ownerId,nextReviewAt"); index("review_events", "questionId")

        for (table in tables) {
            val columns = mutableListOf<String>()
            db.query("PRAGMA table_info(legacy_v4_$table)").use { while (it.moveToNext()) columns += it.getString(1) }
            val target = columns.map { if (it == "userKey") "ownerId" else it }
            val select = columns.map { if (it == "userKey") "'legacy:user:' || userKey" else it }
            val hasOwner = table in listOf("folders", "quizzes", "quiz_sessions", "skills")
            db.execSQL("INSERT INTO $table(${(target + if (hasOwner) listOf("ownerId") else emptyList()).joinToString()}) SELECT ${(select + if (hasOwner) listOf("'legacy:shared'") else emptyList()).joinToString()} FROM legacy_v4_$table")
        }
        // Drop child tables before parents, after every row has been copied.
        listOf("review_events", "review_progress", "question_attempts", "learning_sessions", "quiz_sessions", "questions", "quizzes", "folders", "skills")
            .forEach { db.execSQL("DROP TABLE legacy_v4_$it") }
        for ((table, sequence) in sequences.filterKeys { it in tables }) {
            db.query("SELECT MAX(id) FROM $table").use { cursor ->
                cursor.moveToFirst()
                val floor = maxOf(sequence, cursor.getLong(0))
                db.execSQL("DELETE FROM sqlite_sequence WHERE name=?", arrayOf(table))
                db.execSQL("INSERT INTO sqlite_sequence(name,seq) VALUES(?,?)", arrayOf(table, floor))
            }
        }
    }
}
