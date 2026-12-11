package com.callscribe.app.updates

import android.app.Application
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(sdk = [28, 34], application = Application::class)
class UpdateArchiveTest {
    @Suppress("DEPRECATION")
    @Config(sdk = [26])
    @Test fun android8UsesTheAvailableLegacySignatureApiAndStillRejectsMismatches() {
        val context = RuntimeEnvironment.getApplication()
        val pm = shadowOf(context.packageManager)
        pm.getInternalMutablePackageInfo(context.packageName).apply {
            versionCode = 1
            signatures = arrayOf(Signature("aabb"))
        }
        val apk = File(context.cacheDir, "update.apk")
        val archive = PackageInfo().apply {
            packageName = context.packageName
            versionCode = 2
            signatures = arrayOf(Signature("aabb"))
        }
        pm.setPackageArchiveInfo(apk.absolutePath, archive)
        UpdateInstaller.verifyArchive(context, apk)
        archive.signatures = arrayOf(Signature("ccdd"))
        pm.setPackageArchiveInfo(apk.absolutePath, archive)
        assertThrows(IllegalArgumentException::class.java) { UpdateInstaller.verifyArchive(context, apk) }
    }

    @Suppress("DEPRECATION")
    @Test fun packageManagerArchiveChecksCurrentSignersRatherThanHistoricalOrLegacySignatures() {
        val context = RuntimeEnvironment.getApplication()
        val pm = shadowOf(context.packageManager)
        val installed = pm.getInternalMutablePackageInfo(context.packageName)
        installed.versionCode = 1
        installed.signingInfo = SigningInfo().also { shadowOf(it).setSignatures(arrayOf(Signature("aabb"))) }
        installed.signatures = arrayOf(Signature("aabb"))
        val apk = File(context.cacheDir, "update.apk")
        fun archive(packageName: String = context.packageName, signer: String = "aabb") = PackageInfo().apply {
            this.packageName = packageName
            versionCode = 2
            signingInfo = SigningInfo().also {
                shadowOf(it).setSignatures(arrayOf(Signature(signer)))
                shadowOf(it).setPastSigningCertificates(arrayOf(Signature("aabb")))
            }
            signatures = arrayOf(Signature("aabb"))
        }
        pm.setPackageArchiveInfo(apk.absolutePath, archive())
        UpdateInstaller.verifyArchive(context, apk)
        pm.setPackageArchiveInfo(apk.absolutePath, archive(signer = "ccdd"))
        assertThrows(IllegalArgumentException::class.java) { UpdateInstaller.verifyArchive(context, apk) }
        pm.setPackageArchiveInfo(apk.absolutePath, archive(packageName = "other.app"))
        assertThrows(IllegalArgumentException::class.java) { UpdateInstaller.verifyArchive(context, apk) }
        pm.setPackageArchiveInfo(apk.absolutePath, archive().apply { signingInfo = null })
        assertThrows(IllegalArgumentException::class.java) { UpdateInstaller.verifyArchive(context, apk) }
    }
}
