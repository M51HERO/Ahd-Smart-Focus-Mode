package io.github.m51hero.covenant

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase

@Entity(tableName = "guardian_events")
data class GuardianEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val eventType: String,
    val occurredAtEpochMs: Long,
)

@Dao
interface GuardianEventDao {
    @Insert
    suspend fun insert(event: GuardianEventEntity)

    @Query("SELECT * FROM guardian_events ORDER BY occurredAtEpochMs DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<GuardianEventEntity>
}

@Database(entities = [GuardianEventEntity::class], version = 1, exportSchema = false)
abstract class CovenantDatabase : RoomDatabase() {
    abstract fun guardianEvents(): GuardianEventDao
}
