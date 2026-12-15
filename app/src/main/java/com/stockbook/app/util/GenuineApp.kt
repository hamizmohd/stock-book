package com.stockbook.app.util

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.stockbook.app.R
import java.security.MessageDigest

/**
 * Tells the real Stock Book from a copy somebody changed and signed again: Android lets anyone repack an app, but only
 * its maker can sign it with the maker's key. A changed copy says so when it opens (ChangedCopyNotice); it never locks
 * anybody out of their shop, so a mistake here can't cost a shopkeeper their data.
 */
object GenuineApp {
    private const val PLAY_STORE = "com.android.vending"
    private const val APP_ID = "com.stockbook.app"
    const val ANY_KEY = "any"

    /** The key of the maker's PC, for trial copies passed on before the app is on Google Play. */
    private const val MAKERS_PC = "9f4e9e999b3d62f8b5fc7ebedf5b96d30e1d4e791eb3ada3bdb63d4e7a736d8a"

    /** What is known about the installed app. */
    data class Installed(
        val appId: String,
        /** SHA-256 of every certificate it is signed with, in lower-case hex. */
        val signers: Set<String>,
        /** The store that installed it, or "" when it came as a file. */
        val installer: String,
    )

    /**
     * Signed by the maker ([ownKey] is the key this build was made to be signed with, from app/build.gradle.kts: ""
     * when there is none yet, [ANY_KEY] in a debug build). Google signs what it hands out with a key of its own, so the
     * app from Google Play is genuine by its name: no one else can publish it.
     */
    fun isGenuine(app: Installed, ownKey: String): Boolean = when {
        ownKey == ANY_KEY -> true

        // The phone couldn't say: never warn without a reason.
        app.signers.isEmpty() -> true

        app.signers.any { it == MAKERS_PC || (ownKey.isNotEmpty() && it == ownKey) } -> true

        else -> app.appId == APP_ID && app.installer == PLAY_STORE
    }

    /** Checks the running app. */
    fun check(ctx: Context): Boolean =
        runCatching { isGenuine(installed(ctx), ctx.getString(R.string.maker_key)) }.getOrDefault(true)

    private fun installed(ctx: Context): Installed {
        val pm = ctx.packageManager
        return Installed(
            appId = ctx.packageName,
            signers = signersOf(pm, ctx.packageName),
            installer = runCatching { installerOf(pm, ctx.packageName) }.getOrNull().orEmpty(),
        )
    }

    @Suppress("DEPRECATION") // Android 8 has only the older call.
    private fun signersOf(pm: PackageManager, id: String): Set<String> {
        val certificates = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(id, PackageManager.GET_SIGNING_CERTIFICATES).signingInfo
            info?.apkContentsSigners
        } else {
            pm.getPackageInfo(id, PackageManager.GET_SIGNATURES).signatures
        }
        return certificates.orEmpty().mapTo(HashSet()) { sha256(it.toByteArray()) }
    }

    @Suppress("DEPRECATION") // Before Android 11 there is only the older call.
    private fun installerOf(pm: PackageManager, id: String): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            pm.getInstallSourceInfo(id).installingPackageName
        } else {
            pm.getInstallerPackageName(id)
        }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
