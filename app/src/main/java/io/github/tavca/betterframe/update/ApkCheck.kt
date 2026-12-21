package io.github.tavca.betterframe.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import io.github.tavca.betterframe.BuildConfig
import io.github.tavca.betterframe.R
import java.io.File
import java.security.MessageDigest

/** Checks a downloaded APK before Android's installer sees it, for clearer errors than the installer's. */
object ApkCheck {
    fun verify(context: Context, file: File): Int? {
        val pm = context.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = pm.getPackageArchiveInfo(file.path, flags) ?: return R.string.update_error_corrupt
        val installed = pm.getPackageInfo(context.packageName, flags)
        return check(
            packageName = archive.packageName,
            versionCode = PackageInfoCompat.getLongVersionCode(archive),
            signers = signers(archive),
            ownPackage = context.packageName,
            ownVersionCode = BuildConfig.VERSION_CODE.toLong(),
            ownSigners = signers(installed),
        )
    }

    /** The rules, without Android: same package, higher version code, same signing key. */
    fun check(
        packageName: String?,
        versionCode: Long,
        signers: Set<String>?,
        ownPackage: String,
        ownVersionCode: Long,
        ownSigners: Set<String>?,
    ): Int? = when {
        packageName != ownPackage -> R.string.update_error_package
        versionCode <= ownVersionCode -> R.string.update_error_version
        // Some old Android versions cannot read an archive's signature: leave that to the installer.
        !signers.isNullOrEmpty() && !ownSigners.isNullOrEmpty() && signers.intersect(ownSigners).isEmpty() ->
            R.string.update_error_signature
        else -> null
    }

    /** SHA-256 of each signing certificate. */
    private fun signers(info: PackageInfo): Set<String>? {
        val sigs: Array<Signature>? = if (Build.VERSION.SDK_INT >= 28) {
            info.signingInfo?.let { si -> if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory }
        } else {
            @Suppress("DEPRECATION") info.signatures
        }
        return sigs?.map { sha256(it.toByteArray()) }?.toSet()
    }

    private fun sha256(bytes: ByteArray) =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
