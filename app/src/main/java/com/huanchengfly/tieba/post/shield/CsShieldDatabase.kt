package com.huanchengfly.tieba.post.shield

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(
    tableName = "cs_shield_global_profile",
    indices = [Index(value = ["fetchedAt"])]
)
data class CsShieldGlobalProfileEntity(
    @PrimaryKey
    val userKey: String,
    val uid: Long,
    val portrait: String,
    val userName: String,
    val tbAgeYears: Double?,
    val followedCount: Int?,
    val followedBarsJson: String,
    val recentPostBarsJson: String,
    val profileHidden: Boolean,
    val fetchedAt: Long
)

@Entity(
    tableName = "cs_shield_forum_relation",
    indices = [
        Index(value = ["fetchedAt"]),
        Index(value = ["forumName"])
    ]
)
data class CsShieldForumRelationEntity(
    @PrimaryKey
    val relationKey: String,
    val forumName: String,
    val userKey: String,
    val forumId: Long,
    val uid: Long,
    val portrait: String,
    val isFollow: Boolean?,
    val followDays: Int?,
    val signDays: Int?,
    val barLevel: Int?,
    val fetchedAt: Long
)

@Dao
interface CsShieldCacheDao {
    @Query("SELECT * FROM cs_shield_global_profile WHERE fetchedAt >= :minTs ORDER BY fetchedAt DESC LIMIT 2000")
    suspend fun getValidGlobalProfiles(minTs: Long): List<CsShieldGlobalProfileEntity>

    @Query("SELECT * FROM cs_shield_forum_relation WHERE fetchedAt >= :minTs ORDER BY fetchedAt DESC LIMIT 4000")
    suspend fun getValidRelations(minTs: Long): List<CsShieldForumRelationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertGlobal(entity: CsShieldGlobalProfileEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRelation(entity: CsShieldForumRelationEntity)

    @Query("DELETE FROM cs_shield_global_profile WHERE fetchedAt < :minTs")
    suspend fun deleteExpiredGlobal(minTs: Long)

    @Query("DELETE FROM cs_shield_forum_relation WHERE fetchedAt < :minTs")
    suspend fun deleteExpiredRelations(minTs: Long)

    @Query("DELETE FROM cs_shield_global_profile")
    suspend fun clearAllGlobal()

    @Query("DELETE FROM cs_shield_forum_relation")
    suspend fun clearAllRelations()
}

@Database(
    entities = [
        CsShieldGlobalProfileEntity::class,
        CsShieldForumRelationEntity::class
    ],
    version = 2,
    exportSchema = false
)
abstract class CsShieldDatabase : RoomDatabase() {
    abstract fun cacheDao(): CsShieldCacheDao

    companion object {
        @Volatile
        private var instance: CsShieldDatabase? = null

        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cs_shield_global_profile` (
                        `userKey` TEXT NOT NULL,
                        `uid` INTEGER NOT NULL,
                        `portrait` TEXT NOT NULL,
                        `userName` TEXT NOT NULL,
                        `tbAgeYears` REAL,
                        `followedCount` INTEGER,
                        `followedBarsJson` TEXT NOT NULL,
                        `recentPostBarsJson` TEXT NOT NULL,
                        `profileHidden` INTEGER NOT NULL,
                        `fetchedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`userKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_cs_shield_global_profile_fetchedAt` ON `cs_shield_global_profile` (`fetchedAt`)"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `cs_shield_forum_relation` (
                        `relationKey` TEXT NOT NULL,
                        `forumName` TEXT NOT NULL,
                        `userKey` TEXT NOT NULL,
                        `forumId` INTEGER NOT NULL,
                        `uid` INTEGER NOT NULL,
                        `portrait` TEXT NOT NULL,
                        `isFollow` INTEGER,
                        `followDays` INTEGER,
                        `signDays` INTEGER,
                        `barLevel` INTEGER,
                        `fetchedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`relationKey`)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_cs_shield_forum_relation_fetchedAt` ON `cs_shield_forum_relation` (`fetchedAt`)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_cs_shield_forum_relation_forumName` ON `cs_shield_forum_relation` (`forumName`)"
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO `cs_shield_global_profile` (
                        `userKey`, `uid`, `portrait`, `userName`, `tbAgeYears`, `followedCount`,
                        `followedBarsJson`, `recentPostBarsJson`, `profileHidden`, `fetchedAt`
                    )
                    SELECT
                        SUBSTR(`cacheKey`, INSTR(`cacheKey`, '::') + 2),
                        `uid`, `portrait`, `userName`, `tbAgeYears`, `followedCount`,
                        `followedBarsJson`, `recentPostBarsJson`, `profileHidden`, `fetchedAt`
                    FROM `cs_shield_user_cache`
                    WHERE INSTR(`cacheKey`, '::') > 0
                      AND LENGTH(SUBSTR(`cacheKey`, INSTR(`cacheKey`, '::') + 2)) > 0
                    ORDER BY `fetchedAt` ASC
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO `cs_shield_forum_relation` (
                        `relationKey`, `forumName`, `userKey`, `forumId`, `uid`, `portrait`,
                        `isFollow`, `followDays`, `signDays`, `barLevel`, `fetchedAt`
                    )
                    SELECT
                        `cacheKey`, `forumName`,
                        SUBSTR(`cacheKey`, INSTR(`cacheKey`, '::') + 2),
                        `forumId`, `uid`, `portrait`, `isFollowCurrentBar`,
                        `followDays`, `signDays`, `barLevel`, `fetchedAt`
                    FROM `cs_shield_user_cache`
                    WHERE INSTR(`cacheKey`, '::') > 0
                      AND LENGTH(SUBSTR(`cacheKey`, INSTR(`cacheKey`, '::') + 2)) > 0
                    """.trimIndent()
                )
                db.execSQL("DROP TABLE IF EXISTS `cs_shield_user_cache`")
            }
        }

        fun getInstance(context: Context): CsShieldDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    CsShieldDatabase::class.java,
                    "cs_shield.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration(true)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
