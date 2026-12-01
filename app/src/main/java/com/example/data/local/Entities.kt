package com.example.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import androidx.room.Index
import androidx.room.TypeConverter
import androidx.room.ColumnInfo
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

@Entity(tableName = "folders", indices = [Index(value = ["id", "ownerId"], unique = true), Index("ownerId")])
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val createdAt: Long = System.currentTimeMillis(),
    val ownerId: String = LegacyOwners.SHARED
)

@Entity(
    tableName = "quizzes",
    foreignKeys = [
        ForeignKey(
            entity = FolderEntity::class,
            parentColumns = ["id", "ownerId"],
            childColumns = ["folderId", "ownerId"],
            onDelete = ForeignKey.NO_ACTION
        )
    ],
    indices = [Index(value = ["folderId", "ownerId"]), Index(value = ["id", "ownerId"], unique = true), Index("ownerId")]
)
data class QuizEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val topic: String,
    val durationMinutes: Int,
    val folderId: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val ownerId: String = LegacyOwners.SHARED
)

@Entity(
    tableName = "questions",
    foreignKeys = [
        ForeignKey(
            entity = QuizEntity::class,
            parentColumns = ["id"],
            childColumns = ["quizId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["quizId"])]
)
data class QuestionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val quizId: Long,
    val text: String,
    val options: List<String>, // Needs TypeConverter
    val correctOptionIndex: Int,
    val skillId: Long? = null,
    @ColumnInfo(defaultValue = "2") val difficulty: Int = 2,
    @ColumnInfo(defaultValue = "1") val contentVersion: Int = 1
)

@Entity(
    tableName = "quiz_sessions",
    foreignKeys = [
        ForeignKey(
            entity = QuizEntity::class,
            parentColumns = ["id", "ownerId"],
            childColumns = ["quizId", "ownerId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["quizId", "ownerId"]), Index("ownerId")]
)
data class QuizSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val quizId: Long,
    val startTime: Long,
    val endTime: Long,
    val score: Double, // Percentage scored (e.g. 85.0)
    val correctAnswersCount: Int,
    val totalQuestionsCount: Int,
    val answersMap: Map<Long, Int>,
    val ownerId: String = LegacyOwners.SHARED
)

// --- ROOM TYPE CONVERTERS ---
class RoomConverters {
    private val moshi: Moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    private val stringListType = Types.newParameterizedType(List::class.java, String::class.java)
    private val stringListAdapter = moshi.adapter<List<String>>(stringListType)

    private val mapType = Types.newParameterizedType(Map::class.java, java.lang.Long::class.java, java.lang.Integer::class.java)
    private val mapAdapter = moshi.adapter<Map<Long, Int>>(mapType)

    @TypeConverter
    fun fromStringList(value: List<String>?): String? {
        return value?.let { stringListAdapter.toJson(it) }
    }

    @TypeConverter
    fun toStringList(value: String?): List<String>? {
        return value?.let { stringListAdapter.fromJson(it) }
    }

    @TypeConverter
    fun fromAnswersMap(value: Map<Long, Int>?): String? {
        return value?.let { mapAdapter.toJson(it) }
    }

    @TypeConverter
    fun toAnswersMap(value: String?): Map<Long, Int>? {
        return value?.let { mapAdapter.fromJson(it) }
    }
}
