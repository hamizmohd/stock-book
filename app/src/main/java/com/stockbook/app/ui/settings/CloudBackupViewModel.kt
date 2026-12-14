package com.stockbook.app.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.AppContainer
import com.stockbook.app.data.cloud.CloudBackup
import com.stockbook.app.data.cloud.CloudCopy
import com.stockbook.app.data.cloud.CloudError
import com.stockbook.app.data.cloud.CloudRunner
import com.stockbook.app.data.cloud.CloudState
import com.stockbook.app.data.cloud.DriveStore
import com.stockbook.app.data.cloud.FixedToken
import com.stockbook.app.data.cloud.RecoveryCode
import com.stockbook.app.data.storage.ShopFileReader
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.Businesses
import com.stockbook.app.util.dateTimeStr
import com.stockbook.app.util.t
import com.stockbook.app.util.tn
import com.stockbook.app.util.toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Settings → Google Drive backup (docs/CLOUD_BACKUP.md): turning it on (Google account, recovery code, first copy),
 * backing up now, getting an older copy back, a new recovery code and turning it off. Work that takes long runs in
 * the app's own scope, so it finishes even if the owner leaves the screen.
 */
class CloudBackupViewModel(private val app: AppContainer, private val ctx: Context) : ViewModel() {
    private val cloud = app.cloud

    /** What the screen asks or shows on top of the rows. */
    sealed interface Step {
        data object None : Step

        /** The recovery code to write down; [account] is turned on once it is (null: a new code for an account on). */
        class ShowCode(val code: String, val account: String?) : Step

        /** The copies in Drive, this business's ([biz]) first (null while they are being listed). */
        class Copies(val list: List<CloudCopy>?, val biz: String) : Step

        /** [copy] was made with another password: it is asked for. */
        class Password(val copy: CloudCopy, val wrong: Boolean = false) : Step

        /** Getting a copy back; [progress] as it goes. */
        class Restoring(val progress: CloudBackup.Progress?) : Step

        data object TurnOff : Step

        data object DeleteCopies : Step
    }

    var step by mutableStateOf<Step>(Step.None)

    /** Talking to Google before anything can be shown (signing in, listing). */
    var busy by mutableStateOf(false)
        private set

    val on: Boolean get() = cloud.account.isNotBlank()
    val account: String get() = cloud.account
    val state: CloudState? get() = cloud.state
    val progress: CloudBackup.Progress? get() = cloud.progress
    val hasPassword: Boolean get() = app.settings.current.backupKey.isNotBlank()

    private fun say(text: String) {
        if (!app.notices.show(text)) toast(ctx, text)
    }

    /** Google gave [token] for the account the owner chose: read its address, then the recovery code (first time). */
    fun connected(token: String) {
        busy = true
        app.appScope.launch {
            val email = withContext(Dispatchers.IO) { runCatching { DriveStore(FixedToken(token)).account().email } }
            busy = false
            email.onSuccess { address ->
                if (on) {
                    // Signed in again: copies go on to the account chosen now.
                    cloud.turnOn(address)
                    backUpNow(force = false)
                } else {
                    step = Step.ShowCode(RecoveryCode.generate(), address)
                }
            }.onFailure { say(problemText(CloudRunner.problemOf(it as? Exception ?: IOException(it)))) }
        }
    }

    /** Google sign-in didn't give access (cancelled, or the app isn't set up with Google yet). */
    fun notConnected(why: String?) {
        busy = false
        say(why?.let { t("Google sign-in didn't work ({0})", it) } ?: t("Google sign-in was cancelled"))
    }

    /** The owner wrote the code down: keep its key, turn on if this was the first time, and make a copy now. */
    fun codeWritten(show: Step.ShowCode) {
        step = Step.None
        app.appScope.launch {
            withContext(Dispatchers.IO) { cloud.keepRecovery(show.code) }
            show.account?.let { cloud.turnOn(it) }
            backUpNow(force = show.account != null)
        }
    }

    /** A new recovery code (the old one stops working once the next copy is in Drive). */
    fun newCode() {
        step = Step.ShowCode(RecoveryCode.generate(), null)
    }

    fun backUpNow(force: Boolean = true) {
        app.appScope.launch {
            when (val r = cloud.backUp(force)) {
                is CloudRunner.Result.Done -> say(
                    if (r.outcome is CloudBackup.Outcome.Saved) {
                        t("Copy saved in Google Drive")
                    } else {
                        t("Google Drive has the latest copy")
                    },
                )

                is CloudRunner.Result.Failed -> say(problemText(r.problem))

                CloudRunner.Result.Skipped -> Unit
            }
        }
    }

    // ---------- older copies ----------

    fun showCopies() {
        val biz = Businesses.current(ctx)
        step = Step.Copies(null, biz)
        app.appScope.launch {
            // Other businesses' copies too: a business added on a new phone gets its old copies back from here.
            val list = withContext(Dispatchers.IO) {
                runCatching { cloud.engine().copies().sortedBy { it.biz != biz } }
            }
            list.onSuccess { if (step is Step.Copies) step = Step.Copies(it, biz) }
                .onFailure {
                    step = Step.None
                    say(problemText(CloudRunner.problemOf(it as? Exception ?: IOException(it))))
                }
        }
    }

    /**
     * Replaces the shop with [copy] (the shop as it is now is saved on the phone first). A copy made with another
     * password needs it ([password]); nothing changes unless the whole copy was read and checked.
     */
    fun restore(copy: CloudCopy, password: String? = null) {
        val engine = cloud.engine()
        val current = app.settings.current.backupKey
        step = Step.Restoring(null)
        app.appScope.launch {
            val result = app.backupOperations.withLock {
                val point = app.restorePoint()
                withContext(Dispatchers.IO) {
                    runCatching {
                        val key = when {
                            current.isNotBlank() && CloudBackup.keyId(current) == copy.keyId -> current
                            password != null -> engine.keyFor(copy, password)
                            else -> return@runCatching null
                        }
                        val restoring = engine.prepare(point.shop, copy, key) { p -> step = Step.Restoring(p) }
                        AutoBackup.keepBeforeRestore(point.shop, ctx, restoring.prepared, point.now)
                        restoring to point
                    }
                }
            }
            result.onSuccess { read ->
                if (read == null) {
                    step = Step.Password(copy)
                    return@onSuccess
                }
                val (r, point) = read
                runCatching { app.restorePrepared(r.prepared, point) }
                    .onSuccess {
                        step = Step.None
                        say(restoredText(copy, r.missingPhotos))
                    }.onFailure { restoreFailed(copy, it) }
            }.onFailure { e -> restoreFailed(copy, e) }
            withContext(Dispatchers.IO) { engine.clearDownloads() }
        }
    }

    private fun restoreFailed(copy: CloudCopy, e: Throwable) {
        step = Step.None
        when {
            e is BackupCrypto.WrongPassword -> step = Step.Password(copy, wrong = true)

            ShopFileReader.outOfMemory(e) ->
                say(t("This phone doesn't have enough free memory for this backup. Close other apps and try again."))

            e is CloudError -> say(problemText(e.kind.name))

            else -> say(restoreProblem(e))
        }
    }

    // ---------- turning off ----------

    /** Turns Drive backup off; with [deleteCopies] the copies in Drive are deleted first (all businesses'). */
    fun turnOff(deleteCopies: Boolean) {
        step = Step.None
        if (!deleteCopies) {
            cloud.turnOff()
            say(t("Google Drive backup is off. Your copies stay in Drive."))
            return
        }
        busy = true
        app.appScope.launch {
            val done = app.backupOperations.withLock {
                val removal = withContext(Dispatchers.IO) {
                    runCatching {
                        val store = cloud.store()
                        store.list(CloudBackup.PREFIX).forEach { store.delete(it.id) }
                    }
                }
                // Wait for any upload before deleting, then disable scheduling before releasing the reservation.
                if (removal.isSuccess) cloud.turnOff()
                removal
            }
            busy = false
            done.onSuccess {
                say(t("Google Drive backup is off and its copies are deleted"))
            }.onFailure { say(problemText(CloudRunner.problemOf(it as? Exception ?: IOException(it)))) }
        }
    }

    private fun restoredText(copy: CloudCopy, missing: Int): String {
        val done = t("Shop restored from the copy of {0}", copy.at.dateTimeStr())
        if (missing == 0) return done
        return done + " · " + tn(missing, "{0} photo was missing", "{0} photos were missing")
    }
}
