package com.stockbook.app.ui

import com.stockbook.app.data.cloud.CloudBackup
import com.stockbook.app.data.cloud.CloudError
import com.stockbook.app.data.cloud.CloudRunner
import com.stockbook.app.data.cloud.CloudState
import com.stockbook.app.util.dateStr
import com.stockbook.app.util.t
import java.util.Locale

/** What went wrong with Google Drive backup ([CloudState.problem]), said as what the owner can do. */
fun problemText(problem: String): String = when (problem) {
    CloudError.Kind.SIGN_IN.name -> t("Google sign-in has ended: sign in again to keep backing up")
    CloudError.Kind.FULL.name -> t("Your Google Drive is full: free some space so the shop can be copied")
    CloudRunner.PASSWORD -> t("Set a backup password so Google Drive backup can run")
    CloudError.Kind.OFFLINE.name -> t("No internet for Google Drive backup. It tries again by itself.")
    CloudError.Kind.DAMAGED.name -> t("A copy couldn't be checked in Google Drive. It tries again by itself.")
    CloudError.Kind.SERVER.name -> t("Google Drive had a problem. It tries again by itself.")
    else -> t("The copy couldn't be made on this phone. Is the phone's storage full?")
}

/**
 * For Home: a Drive backup problem worth the owner's attention now. One the owner must fix shows at once; one that
 * may pass by itself (no internet) only after [WAIT_DAYS] days of failing.
 */
fun cloudAttention(state: CloudState?, now: Long = System.currentTimeMillis()): String? {
    val problem = state?.problem?.takeIf { it.isNotEmpty() } ?: return null
    val byItself = problem in setOf(
        CloudError.Kind.OFFLINE.name, CloudError.Kind.SERVER.name, CloudError.Kind.DAMAGED.name, CloudRunner.PHONE,
    )
    if (!byItself) return problemText(problem)
    if (now - state.problemSince < WAIT_DAYS * DAY_MS) return null
    return t("No Google Drive copy since {0}", (state.lastCopy.takeIf { it > 0 } ?: state.problemSince).dateStr())
}

private const val WAIT_DAYS = 3
private const val DAY_MS = 86_400_000L

/** How far a copy is ([restoring]: getting one back). */
fun progressText(p: CloudBackup.Progress, restoring: Boolean): String = when (p.stage) {
    CloudBackup.Stage.CHECKING -> t("Looking for changes…")

    CloudBackup.Stage.PHOTOS -> if (restoring) {
        t("Getting photos: {0} of {1}", p.done, p.total)
    } else {
        t("Sending photos: {0} of {1}", p.done, p.total)
    }

    CloudBackup.Stage.DATA -> when {
        restoring -> t("Reading and checking the copy…")
        p.total > 0 -> t("Sending the shop: {0} of {1} MB", mb(p.done), mb(p.total))
        else -> t("Making the copy…")
    }

    CloudBackup.Stage.TIDYING -> t("Tidying older copies…")
}

private fun mb(bytes: Long) = String.format(Locale.US, "%.1f", bytes / 1_048_576.0)
