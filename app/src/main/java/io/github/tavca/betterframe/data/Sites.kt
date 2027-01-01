package io.github.tavca.betterframe.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Where a website comes from. */
enum class SiteKind {
    /** An http(s) address. */
    WEB,

    /** HTML on the device, picked with the system's file or folder picker. */
    LOCAL,
}

/** A website that can be shown in fullscreen. */
@Entity(tableName = "sites")
data class SiteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val kind: SiteKind,
    /** The address, or for [SiteKind.LOCAL] the picked document or folder URI. */
    val address: String,
    /** A [SiteConfig] as JSON. */
    val config: String = "{}",
    val createdAt: Long = System.currentTimeMillis(),
)

/** How a website is shown, how to leave it, and what it may do. Stored as JSON, so new fields only need a default. */
@Serializable
data class SiteConfig(
    /** Local sites: whether the picked URI is a folder, and the page to start with (a path inside it). */
    val folder: Boolean = false,
    val startPage: String = "",

    // Ways out
    val exitButton: Boolean = true,
    val buttonPosition: OverlayPosition = OverlayPosition.TOP_RIGHT,
    val exitLongPress: Boolean = true,
    val exitHoldOk: Boolean = true,
    val exitBack: Boolean = true,
    /** The page may call betterFrame.exit(). */
    val exitScript: Boolean = false,

    // What the page may do, all off until turned on
    val allowControl: Boolean = false,
    val allowBrightness: Boolean = false,
    val allowScreen: Boolean = false,
    val allowSound: Boolean = false,
    val allowDeviceInfo: Boolean = false,
    val allowOrientation: Boolean = false,
    /** See which apps are installed, with their icons. */
    val allowAppList: Boolean = false,
    val allowAppLaunch: Boolean = false,

    // The user's own script, run after the page has loaded
    val scriptEnabled: Boolean = false,
    val script: String = "",
) {
    /** Whether any way out is on, besides the restart safety exit that always works. */
    val hasExit: Boolean get() = exitButton || exitLongPress || exitHoldOk || exitBack || exitScript

    /** Whether the page gets the betterFrame object at all. */
    val hasFunctions: Boolean
        get() = exitScript || allowControl || allowBrightness || allowScreen || allowSound || allowDeviceInfo || allowOrientation ||
            allowAppList || allowAppLaunch

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }

        fun decode(text: String): SiteConfig = runCatching { json.decodeFromString(serializer(), text) }.getOrDefault(SiteConfig())
    }
}

val SiteEntity.settings: SiteConfig get() = SiteConfig.decode(config)

@Dao
interface SiteDao {
    @Query("SELECT * FROM sites ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<SiteEntity>>

    @Query("SELECT * FROM sites ORDER BY name COLLATE NOCASE")
    suspend fun all(): List<SiteEntity>

    @Query("SELECT * FROM sites WHERE id = :id")
    suspend fun get(id: Long): SiteEntity?

    @Query("SELECT * FROM sites WHERE id = :id")
    fun observe(id: Long): Flow<SiteEntity?>

    @Insert
    suspend fun insert(site: SiteEntity): Long

    @Update
    suspend fun update(site: SiteEntity)

    /** Only the settings, so saving them never undoes a new name or address. */
    @Query("UPDATE sites SET config = :config WHERE id = :id")
    suspend fun setConfig(id: Long, config: String)

    @Query("DELETE FROM sites WHERE id = :id")
    suspend fun delete(id: Long)
}
