package eu.clearpass.app.autofill

import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import java.security.MessageDigest

/** SHA-256 of the certificates an app is signed with, also of earlier ones it can prove. Empty if clearpass cannot see the app. */
fun PackageManager.signaturesOf(packageName: String): Set<String> = try {
    val found: Array<Signature>? = if (Build.VERSION.SDK_INT >= 28) {
        getPackageInfo(packageName, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
            ?.run { if (hasMultipleSigners()) apkContentsSigners else signingCertificateHistory }
    } else {
        @Suppress("DEPRECATION", "PackageManagerGetSignatures")
        getPackageInfo(packageName, PackageManager.GET_SIGNATURES).signatures
    }
    found.orEmpty().map { it.fingerprint() }.toSet()
} catch (_: PackageManager.NameNotFoundException) {
    emptySet()
}

private fun Signature.fingerprint(): String =
    MessageDigest.getInstance("SHA-256").digest(toByteArray()).joinToString(":") { "%02X".format(java.util.Locale.ROOT, it) }

/** The name the user knows. The package name if the app is gone or not visible. */
fun PackageManager.appName(packageName: String): String = try {
    getApplicationLabel(getApplicationInfo(packageName, 0)).toString().ifBlank { packageName }
} catch (_: PackageManager.NameNotFoundException) {
    packageName
}
