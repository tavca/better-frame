package io.github.tavca.betterframe.data

import androidx.annotation.StringRes
import androidx.room.ColumnInfo
import io.github.tavca.betterframe.R
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

enum class AlbumType(@StringRes val label: Int, @StringRes val description: Int) {
    LOCAL(R.string.type_local, R.string.type_local_desc),
    GOOGLE_PHOTOS(R.string.type_google_photos, R.string.type_google_photos_desc),
    ICLOUD(R.string.type_icloud, R.string.type_icloud_desc),
    WEBDAV(R.string.type_webdav, R.string.type_webdav_desc),
    JSON(R.string.type_json, R.string.type_json_desc),
    RSS(R.string.type_rss, R.string.type_rss_desc),
    META(R.string.type_meta, R.string.type_meta_desc);

    val isRemote: Boolean get() = this != LOCAL && this != META
}

/** Per-album override of the global "include videos" setting. */
enum class VideoMode(@StringRes val label: Int) {
    INHERIT(R.string.video_mode_inherit),
    INCLUDE(R.string.video_mode_include),
    EXCLUDE(R.string.video_mode_exclude);

    fun includeVideos(global: Boolean): Boolean = when (this) {
        INHERIT -> global
        INCLUDE -> true
        EXCLUDE -> false
    }
}

enum class SyncState { IDLE, RUNNING, OK, ERROR }

/** Source settings of an album, stored as JSON in [AlbumEntity.config]. */
@Serializable
data class AlbumConfig(
    val url: String = "",
    val username: String = "",
    /** WebDAV password, encrypted with [io.github.tavca.betterframe.util.SecretBox]. */
    val secret: String = "",
    /** Storage Access Framework tree URI of a local folder. */
    val treeUri: String = "",
    /** MediaStore bucket of a local folder (fallback for devices without a folder picker). */
    val bucketId: String = "",
    val bucketName: String = "",
    val recursive: Boolean = true,
)

@Entity(tableName = "albums")
data class AlbumEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: AlbumType,
    val config: String = "{}",
    val videoMode: VideoMode = VideoMode.INHERIT,
    val syncIntervalHours: Int = 6,
    val lastSyncAt: Long = 0,
    val syncState: SyncState = SyncState.IDLE,
    val syncMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

@Entity(
    tableName = "meta_members",
    primaryKeys = ["metaId", "albumId"],
    foreignKeys = [
        ForeignKey(AlbumEntity::class, ["id"], ["metaId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(AlbumEntity::class, ["id"], ["albumId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("albumId")],
)
data class MetaMemberEntity(
    val metaId: Long,
    val albumId: Long,
    /** Relative share of this album in shuffled meta-album slideshows. */
    val weight: Float = 1f,
)

@Entity(
    tableName = "media",
    foreignKeys = [ForeignKey(AlbumEntity::class, ["id"], ["albumId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["albumId", "remoteId"], unique = true)],
)
data class MediaEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val albumId: Long,
    /** Stable identifier of the item at its source (URL, file path, photo GUID, …). */
    val remoteId: String,
    /** Downloaded, display-sized file, or null if not downloaded (yet). */
    val localPath: String? = null,
    /** Tiny blurred copy used as the background behind fitted images. */
    val blurPath: String? = null,
    val isVideo: Boolean = false,
    val width: Int = 0,
    val height: Int = 0,
    /** When the photo was taken, if known (epoch millis). */
    val dateTaken: Long? = null,
    /** When Better Frame first saw the item (epoch millis). */
    val dateAdded: Long = System.currentTimeMillis(),
    val title: String? = null,
    val sizeBytes: Long = 0,
    val showCount: Int = 0,
    val lastShown: Long = 0,
    /** Removed to respect the storage limit; not downloaded again. */
    val evicted: Boolean = false,
    /** Download failed this many times in a row. */
    val failures: Int = 0,
)

/** A media item ready to be shown, with the album information the slideshow needs. */
data class PlayRow(
    @Embedded val media: MediaEntity,
    @ColumnInfo(name = "weight") val weight: Float,
    @ColumnInfo(name = "albumName") val albumName: String,
    @ColumnInfo(name = "albumVideoMode") val albumVideoMode: VideoMode,
)

data class AlbumWithCount(
    @Embedded val album: AlbumEntity,
    @ColumnInfo(name = "itemCount") val itemCount: Int,
    @ColumnInfo(name = "bytes") val bytes: Long,
    /** How many of [itemCount] are videos. */
    @ColumnInfo(name = "videoCount") val videoCount: Int = 0,
    /** When the newest item arrived (0 if none): "recently updated" sorting. */
    @ColumnInfo(name = "latest") val latest: Long = 0,
    /** The newest downloaded item, a photo when there is one: the album's cover. */
    @ColumnInfo(name = "coverPath") val coverPath: String? = null,
    @ColumnInfo(name = "coverVideo") val coverVideo: Boolean = false,
)
