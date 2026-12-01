package com.example.data.local

import androidx.room.*

object LegacyOwners {
    const val SHARED = "legacy:shared"
    fun user(key: String) = "legacy:user:$key"
}
@Entity(tableName = "legacy_account_links")
data class LegacyAccountLinkEntity(@PrimaryKey val legacyUserKey: String, val ownerId: String, val state: String)
@Entity(tableName = "legacy_import_map", primaryKeys = ["ownerId", "sourceType", "sourceOwner", "sourceId"])
data class LegacyImportMapEntity(val ownerId: String, val sourceType: String, val sourceOwner: String, val sourceId: String, val targetId: String)

@Dao
interface LegacyImportDao {
    @Query("SELECT * FROM learning_sessions WHERE ownerId=:ownerId ORDER BY id")
    suspend fun sessions(ownerId: String): List<LearningSessionEntity>
    @Query("SELECT * FROM review_events WHERE ownerId=:ownerId ORDER BY eventKey")
    suspend fun events(ownerId: String): List<ReviewEventEntity>
    @Query("SELECT * FROM legacy_account_links WHERE legacyUserKey=:key")
    suspend fun link(key: String): LegacyAccountLinkEntity?
    @Upsert suspend fun saveLink(link: LegacyAccountLinkEntity)
    @Query("SELECT * FROM legacy_import_map WHERE ownerId=:ownerId AND sourceType=:type AND sourceOwner=:sourceOwner AND sourceId=:sourceId")
    suspend fun mapping(ownerId: String, type: String, sourceOwner: String, sourceId: String): LegacyImportMapEntity?
    @Insert suspend fun insertMapping(map: LegacyImportMapEntity)
    @Query("SELECT * FROM legacy_account_links WHERE ownerId=:ownerId AND state='PENDING_SETTINGS'")
    suspend fun pending(ownerId: String): List<LegacyAccountLinkEntity>
}
