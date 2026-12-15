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
 *
 * It is a warning for people handed a copy, not protection: whoever changes the app can take this check out too. What
 * stops changed copies is Google Play's Automatic integrity protection (publish/PUBLISHING.md, "Copies of the app").
 */
object GenuineApp {
    private const val PLAY_STORE = "com.android.vending"
    private const val APP_ID = "com.stockbook.app"
    const val ANY_KEY = "any"

    /** What is known about the installed app. */
    data class Installed(
        val appId: String,
        /** SHA-256 of every certificate it is signed with, in lower-case hex. */
        val signers: Set<String>,
        /** The store that installed it, or "" when it came as a file. */
        val installer: String,
    )

    /**
     * Signed by the maker. [ownKey] is the key this build was made to be signed with (app/build.gradle.kts): the
     * release key, or this PC's debug key while there is no release key yet, so trial copies count; [ANY_KEY] in a
     * debug build. [playKey] is the key Google Play signs the app with, once it is in keystore.properties.
     *
     * Until then, the app from Google Play is taken as genuine by its name and the store that installed it. A copy
     * installed from a file can claim that store, so the rule goes as soon as Play's key is known.
     */
    fun isGenuine(app: Installed, ownKey: String, playKey: String = ""): Boolean = when {
        ownKey == ANY_KEY -> true

        // The phone couldn't say: never warn without a reason.
        app.signers.isEmpty() -> true

        app.signers.any { it.isNotEmpty() && (it == ownKey || it == playKey) } -> true

        playKey.isNotEmpty() -> false

        else -> app.appId == APP_ID && app.installer == PLAY_STORE
    }

    /** Checks the running app. */
    fun check(ctx: Context): Boolean = runCatching {
        isGenuine(installed(ctx), ctx.getString(R.string.maker_key), ctx.getString(R.string.play_key))
    }.getOrDefault(true)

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
