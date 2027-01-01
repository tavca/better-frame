package io.github.tavca.betterframe.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface AlbumDao {
    @Query(
        """
        SELECT a.*,
            CASE WHEN a.type = 'META' THEN
                (SELECT COUNT(*) FROM media m JOIN meta_members mm ON mm.albumId = m.albumId
                 WHERE mm.metaId = a.id AND m.localPath IS NOT NULL)
            ELSE (SELECT COUNT(*) FROM media m WHERE m.albumId = a.id AND m.localPath IS NOT NULL) END AS itemCount,
            CASE WHEN a.type = 'META' THEN 0
            ELSE (SELECT IFNULL(SUM(m.sizeBytes), 0) FROM media m WHERE m.albumId = a.id AND m.localPath IS NOT NULL) END AS bytes,
            CASE WHEN a.type = 'META' THEN
                (SELECT COUNT(*) FROM (SELECT m.* FROM media m JOIN meta_members mm ON mm.albumId = m.albumId WHERE mm.metaId = a.id AND m.localPath IS NOT NULL) c WHERE c.isVideo = 1)
            ELSE (SELECT COUNT(*) FROM (SELECT m.* FROM media m WHERE m.albumId = a.id AND m.localPath IS NOT NULL) c WHERE c.isVideo = 1) END AS videoCount,
            CASE WHEN a.type = 'META' THEN
                (SELECT IFNULL(MAX(c.dateAdded), 0) FROM (SELECT m.* FROM media m JOIN meta_members mm ON mm.albumId = m.albumId WHERE mm.metaId = a.id AND m.localPath IS NOT NULL) c)
            ELSE (SELECT IFNULL(MAX(c.dateAdded), 0) FROM (SELECT m.* FROM media m WHERE m.albumId = a.id AND m.localPath IS NOT NULL) c) END AS latest,
            CASE WHEN a.type = 'META' THEN
                (SELECT c.localPath FROM (SELECT m.* FROM media m JOIN meta_members mm ON mm.albumId = m.albumId WHERE mm.metaId = a.id AND m.localPath IS NOT NULL) c ORDER BY c.isVideo, IFNULL(c.dateTaken, c.dateAdded) DESC LIMIT 1)
            ELSE (SELECT c.localPath FROM (SELECT m.* FROM media m WHERE m.albumId = a.id AND m.localPath IS NOT NULL) c ORDER BY c.isVideo, IFNULL(c.dateTaken, c.dateAdded) DESC LIMIT 1) END AS coverPath,
            CASE WHEN a.type = 'META' THEN
                (SELECT c.isVideo FROM (SELECT m.* FROM media m JOIN meta_members mm ON mm.albumId = m.albumId WHERE mm.metaId = a.id AND m.localPath IS NOT NULL) c ORDER BY c.isVideo, IFNULL(c.dateTaken, c.dateAdded) DESC LIMIT 1)
            ELSE (SELECT c.isVideo FROM (SELECT m.* FROM media m WHERE m.albumId = a.id AND m.localPath IS NOT NULL) c ORDER BY c.isVideo, IFNULL(c.dateTaken, c.dateAdded) DESC LIMIT 1) END AS coverVideo
        FROM albums a ORDER BY a.type = 'META', a.name COLLATE NOCASE
        """
    )
    fun observeWithCounts(): Flow<List<AlbumWithCount>>

    @Query("SELECT * FROM albums ORDER BY name COLLATE NOCASE")
    suspend fun all(): List<AlbumEntity>

    @Query("SELECT * FROM albums WHERE id = :id")
    suspend fun get(id: Long): AlbumEntity?

    @Query("SELECT * FROM albums WHERE id = :id")
    fun observe(id: Long): Flow<AlbumEntity?>

    @Insert
    suspend fun insert(album: AlbumEntity): Long

    @Update
    suspend fun update(album: AlbumEntity)

    @Query("DELETE FROM albums WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE albums SET syncState = :state, syncMessage = :message WHERE id = :id")
    suspend fun setSyncState(id: Long, state: SyncState, message: String?)

    @Query("UPDATE albums SET syncState = :state, syncMessage = :message, lastSyncAt = :at WHERE id = :id")
    suspend fun finishSync(id: Long, state: SyncState, message: String?, at: Long)

    @Query("SELECT * FROM meta_members WHERE metaId = :metaId")
    suspend fun members(metaId: Long): List<MetaMemberEntity>

    @Query("SELECT * FROM meta_members WHERE metaId = :metaId")
    fun observeMembers(metaId: Long): Flow<List<MetaMemberEntity>>

    @Query("DELETE FROM meta_members WHERE metaId = :metaId")
    suspend fun clearMembers(metaId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMembers(members: List<MetaMemberEntity>)

    @Transaction
    suspend fun setMembers(metaId: Long, members: List<MetaMemberEntity>) {
        clearMembers(metaId)
        insertMembers(members)
    }
}

@Dao
interface MediaDao {
    @Query(
        """
        SELECT m.*, 1.0 AS weight, a.name AS albumName, a.videoMode AS albumVideoMode
        FROM media m JOIN albums a ON a.id = m.albumId
        WHERE m.albumId = :albumId AND m.localPath IS NOT NULL
        """
    )
    fun observePlayable(albumId: Long): Flow<List<PlayRow>>

    @Query(
        """
        SELECT m.*, mm.weight AS weight, a.name AS albumName, a.videoMode AS albumVideoMode
        FROM media m
        JOIN meta_members mm ON mm.albumId = m.albumId
        JOIN albums a ON a.id = m.albumId
        WHERE mm.metaId = :metaId AND m.localPath IS NOT NULL
        """
    )
    fun observePlayableMeta(metaId: Long): Flow<List<PlayRow>>

    @Query("SELECT * FROM media WHERE albumId = :albumId")
    suspend fun forAlbum(albumId: Long): List<MediaEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<MediaEntity>): List<Long>

    @Update
    suspend fun update(item: MediaEntity)

    @Query("DELETE FROM media WHERE id IN (:ids)")
    suspend fun deleteIds(ids: List<Long>)

    @Query("UPDATE media SET showCount = showCount + 1, lastShown = :at WHERE id = :id")
    suspend fun markShown(id: Long, at: Long)

    @Query("SELECT IFNULL(SUM(sizeBytes), 0) FROM media WHERE localPath IS NOT NULL")
    suspend fun totalBytes(): Long

    @Query("SELECT * FROM media WHERE localPath IS NOT NULL ORDER BY IFNULL(dateTaken, dateAdded) ASC LIMIT :limit")
    suspend fun oldestDownloaded(limit: Int): List<MediaEntity>

    @Query("UPDATE media SET evicted = 0 WHERE evicted = 1")
    suspend fun clearEvicted()

    @Query("UPDATE media SET failures = 0 WHERE albumId = :albumId")
    suspend fun resetFailures(albumId: Long)
}

@Database(
    entities = [AlbumEntity::class, MediaEntity::class, MetaMemberEntity::class, SiteEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun albums(): AlbumDao
    abstract fun media(): MediaDao
    abstract fun sites(): SiteDao

    companion object {
        /** Adds websites. Albums and photos stay as they are. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sites` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                        "`kind` TEXT NOT NULL, `address` TEXT NOT NULL, `config` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)"
                )
            }
        }

        fun create(context: Context, name: String = "betterframe.db"): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, name)
                .addMigrations(MIGRATION_1_2)
                .fallbackToDestructiveMigration()
                .build()
    }
}
