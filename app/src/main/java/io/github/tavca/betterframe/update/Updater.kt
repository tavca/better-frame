package io.github.tavca.betterframe.update

import android.content.Context
import androidx.annotation.StringRes
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import io.github.tavca.betterframe.BuildConfig
import io.github.tavca.betterframe.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.security.MessageDigest

/** What the updater remembers between runs. */
@Serializable
data class UpdateRecord(
    val available: AvailableUpdate? = null,
    /** When the last successful check finished (epoch millis); 0 = never. */
    val lastCheck: Long = 0,
    /** The version the user chose "Later" for in the overview. */
    val dismissedVersion: String? = null,
    /** The version a notification was already shown for. */
    val notifiedVersion: String? = null,
    /** The verified APK of [available], ready to install. */
    val downloadedPath: String? = null,
    /** Which screen to reopen once the new version is installed: "slideshow", "menu" or null. */
    val relaunch: String? = null,
)

/** What the updater is doing right now (not stored). */
sealed interface UpdatePhase {
    data object Idle : UpdatePhase
    data object Checking : UpdatePhase
    data class Downloading(val read: Long, val total: Long) : UpdatePhase {
        val percent get() = if (total > 0) ((read * 100) / total).toInt().coerceIn(0, 100) else 0
    }
    data object Verifying : UpdatePhase
    /** Handed to Android's installer; it may be waiting for the user's OK. */
    data object Installing : UpdatePhase
    data class Failed(@StringRes val message: Int, val detail: String? = null) : UpdatePhase
}

class UpdateException(@StringRes val messageRes: Int, val detail: String? = null) : Exception(detail)

/**
 * Finds, downloads, verifies and installs new versions from the release page
 * ([BuildConfig.UPDATE_URL], GitHub's "latest release" API or a compatible one).
 * Only used when [BuildConfig.SELF_UPDATE] is on; store builds leave it out.
 */
class Updater(
    private val context: Context,
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val url: String = BuildConfig.UPDATE_URL,
    private val currentVersion: String = BuildConfig.VERSION_NAME,
    /** Checks a downloaded APK; returns an error message id, or null when it can be installed. */
    private val verifier: (File) -> Int? = { ApkCheck.verify(context, it) },
    /** Hands an APK (of the given version) to Android's installer. */
    private val installer: suspend (File, Boolean, String?) -> Unit = { file, interactive, version ->
        UpdateInstaller.install(context, file, interactive, version)
    },
    storeName: String = "update",
) {
    private val key = stringPreferencesKey("update")
    private val store = PreferenceDataStoreFactory.create(produceFile = { context.preferencesDataStoreFile(storeName) })
    private val mutex = Mutex()
    private var job: Job? = null

    private val _phase = MutableStateFlow<UpdatePhase>(UpdatePhase.Idle)
    val phase: StateFlow<UpdatePhase> = _phase.asStateFlow()

    val record: Flow<UpdateRecord> = store.data
        .map { prefs -> prefs[key]?.let(::decode) ?: UpdateRecord() }
        .map(::dropInstalled)
        .distinctUntilChanged()

    suspend fun current(): UpdateRecord = record.first()

    private suspend fun edit(transform: (UpdateRecord) -> UpdateRecord) {
        store.edit { prefs ->
            val old = prefs[key]?.let(::decode) ?: UpdateRecord()
            prefs[key] = json.encodeToString(UpdateRecord.serializer(), transform(dropInstalled(old)))
        }
    }

    /** After an update the stored release is the running version: forget it. */
    private fun dropInstalled(r: UpdateRecord): UpdateRecord =
        if (r.available != null && !Version.isNewer(r.available.version, currentVersion)) {
            r.downloadedPath?.let { File(it).delete() }
            r.copy(available = null, downloadedPath = null)
        } else r

    /** Asks the release page for the newest version. Returns it if it is newer, else null. */
    suspend fun check(): AvailableUpdate? = mutex.withLock {
        _phase.value = UpdatePhase.Checking
        try {
            val release = withContext(Dispatchers.IO) { fetchLatest() }
            val update = try {
                Releases.toUpdate(release, currentVersion)
            } catch (e: Releases.NoApkException) {
                throw UpdateException(R.string.update_error_no_apk)
            }
            edit { old ->
                val keepFile = old.downloadedPath.takeIf { update != null && old.available?.version == update.version }
                if (keepFile == null) old.downloadedPath?.let { File(it).delete() }
                old.copy(available = update, lastCheck = System.currentTimeMillis(), downloadedPath = keepFile)
            }
            _phase.value = UpdatePhase.Idle
            update
        } catch (e: UpdateException) {
            _phase.value = UpdatePhase.Failed(e.messageRes, e.detail)
            throw e
        }
    }

    private fun fetchLatest(): GitRelease {
        val req = Request.Builder().url(url)
            .header("Accept", "application/vnd.github+json, application/json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .build()
        try {
            http.newCall(req).execute().use { resp ->
                // No release yet: nothing to update to.
                if (resp.code == 404) return GitRelease(tagName = currentVersion)
                if (!resp.isSuccessful) throw UpdateException(R.string.update_error_network, "HTTP ${resp.code}")
                return Releases.parse(resp.body!!.string())
            }
        } catch (e: IOException) {
            throw UpdateException(R.string.update_error_network, e.message ?: e.javaClass.simpleName)
        } catch (e: kotlinx.serialization.SerializationException) {
            throw UpdateException(R.string.update_error_network, e.message)
        }
    }

    /**
     * Starts download (if needed), verification and install in the background, so it keeps going
     * when the screen closes. [interactive]: the user is looking, so Android may ask right away.
     */
    fun startInstall(interactive: Boolean = true) {
        if (job?.isActive == true) return
        job = scope.launch {
            runCatching { downloadAndInstall(interactive) }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        _phase.value = UpdatePhase.Idle
    }

    /** Downloads and verifies the available update; returns the APK. */
    suspend fun download(): File = mutex.withLock {
        val r = current()
        val update = r.available ?: throw UpdateException(R.string.update_error_network, "no update")
        r.downloadedPath?.let { File(it) }?.takeIf { it.isFile }?.let { return it }
        try {
            val file = withContext(Dispatchers.IO) { fetchApk(update) }
            _phase.value = UpdatePhase.Verifying
            verifier(file)?.let { error ->
                file.delete()
                throw UpdateException(error)
            }
            edit { it.copy(downloadedPath = file.path) }
            _phase.value = UpdatePhase.Idle
            file
        } catch (e: UpdateException) {
            _phase.value = UpdatePhase.Failed(e.messageRes, e.detail)
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            _phase.value = UpdatePhase.Idle
            throw e
        }
    }

    suspend fun downloadAndInstall(interactive: Boolean) {
        val file = download()
        install(file, interactive)
    }

    suspend fun install(file: File, interactive: Boolean) {
        _phase.value = UpdatePhase.Installing
        try {
            installer(file, interactive, current().available?.version)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            _phase.value = UpdatePhase.Failed(R.string.update_error_install, e.message ?: e.javaClass.simpleName)
            throw UpdateException(R.string.update_error_install, e.message)
        }
    }

    private suspend fun fetchApk(update: AvailableUpdate): File {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val part = File(dir, "better-frame-${update.version}.apk.part")
        val target = File(dir, "better-frame-${update.version}.apk")
        val sha = MessageDigest.getInstance("SHA-256")
        try {
            http.newCall(Request.Builder().url(update.apkUrl).build()).execute().use { resp ->
                if (!resp.isSuccessful) throw UpdateException(R.string.update_error_download, "HTTP ${resp.code}")
                val body = resp.body!!
                val total = body.contentLength().takeIf { it > 0 } ?: update.apkSize
                var read = 0L
                _phase.value = UpdatePhase.Downloading(0, total)
                body.byteStream().use { input ->
                    part.outputStream().use { out ->
                        val buf = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            sha.update(buf, 0, n)
                            read += n
                            _phase.value = UpdatePhase.Downloading(read, total)
                        }
                    }
                }
                if (update.apkSize > 0 && read != update.apkSize) throw UpdateException(R.string.update_error_size)
            }
        } catch (e: IOException) {
            part.delete()
            throw UpdateException(R.string.update_error_download, e.message ?: e.javaClass.simpleName)
        } catch (e: Throwable) {
            part.delete()
            throw e
        }
        val hex = sha.digest().joinToString("") { "%02x".format(it) }
        if (update.sha256 != null && update.sha256 != hex) {
            part.delete()
            throw UpdateException(R.string.update_error_hash)
        }
        if (!part.renameTo(target)) throw UpdateException(R.string.update_error_download, "rename")
        return target
    }

    /** For tests and screenshots: replaces what the updater remembers. */
    @androidx.annotation.VisibleForTesting
    suspend fun replaceRecord(record: UpdateRecord) = edit { record }

    suspend fun dismiss(version: String) = edit { it.copy(dismissedVersion = version) }

    suspend fun markNotified(version: String) = edit { it.copy(notifiedVersion = version) }

    suspend fun setRelaunch(target: String?) = edit { it.copy(relaunch = target) }

    /** Called by Android's installer result. */
    fun onInstallResult(@StringRes error: Int?, detail: String? = null) {
        _phase.value = if (error == null) UpdatePhase.Idle else UpdatePhase.Failed(error, detail)
        if (error != null) scope.launch { setRelaunch(null) }
    }

    fun onInstallWaitingForUser() {
        _phase.value = UpdatePhase.Idle
    }

    /** Clears a shown error. */
    fun clearError() {
        if (_phase.value is UpdatePhase.Failed) _phase.value = UpdatePhase.Idle
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; coerceInputValues = true }
        private fun decode(text: String): UpdateRecord =
            runCatching { json.decodeFromString(UpdateRecord.serializer(), text) }.getOrDefault(UpdateRecord())
    }
}
