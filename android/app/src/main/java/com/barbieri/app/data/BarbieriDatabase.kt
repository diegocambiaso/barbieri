package com.barbieri.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "favorite_combos")
data class FavoriteComboEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val haircutId: String,
    val beardId: String,
    val fadeType: String,
    val topLength: String,
    val hairColor: String,
    val freeNote: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "try_on_history")
data class TryOnHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val haircutId: String,
    val beardId: String,
    val haircutName: String,
    val beardName: String,
    val fadeType: String,
    val topLength: String,
    val hairColor: String,
    val freeNote: String,
    val beforeImagePath: String,
    val afterImagePath: String,
    val interactionId: String,
    val barberSpecJson: String,
    val createdAt: Long = System.currentTimeMillis()
)

@Dao
interface BarbieriDao {
    @Query("SELECT * FROM favorite_combos ORDER BY createdAt DESC")
    fun observeFavorites(): Flow<List<FavoriteComboEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFavorite(combo: FavoriteComboEntity): Long

    @Delete
    suspend fun deleteFavorite(combo: FavoriteComboEntity)

    @Query(
        "DELETE FROM favorite_combos WHERE haircutId = :haircutId AND beardId = :beardId AND fadeType = :fadeType AND topLength = :topLength AND hairColor = :hairColor AND freeNote = :freeNote"
    )
    suspend fun deleteMatchingFavorite(
        haircutId: String,
        beardId: String,
        fadeType: String,
        topLength: String,
        hairColor: String,
        freeNote: String
    )

    @Query("SELECT * FROM try_on_history ORDER BY createdAt DESC")
    fun observeHistory(): Flow<List<TryOnHistoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(entry: TryOnHistoryEntity): Long

    @Query("UPDATE try_on_history SET afterImagePath = :afterPath, interactionId = :interactionId WHERE id = :id")
    suspend fun updateHistoryResult(id: Long, afterPath: String, interactionId: String)

    @Delete
    suspend fun deleteHistory(entry: TryOnHistoryEntity)

    @Query("DELETE FROM try_on_history")
    suspend fun clearAllHistory()

    @Query("DELETE FROM favorite_combos")
    suspend fun clearAllFavorites()
}

@Database(
    entities = [FavoriteComboEntity::class, TryOnHistoryEntity::class],
    version = 1,
    exportSchema = true
)
abstract class BarbieriDatabase : RoomDatabase() {
    abstract fun dao(): BarbieriDao

    companion object {
        @Volatile
        private var instance: BarbieriDatabase? = null

        fun getInstance(context: Context): BarbieriDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    BarbieriDatabase::class.java,
                    "barbieri.db"
                ).build().also { instance = it }
            }
    }
}
