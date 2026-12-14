package com.stockbook.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import com.stockbook.app.data.AppContainer
import com.stockbook.app.data.cloud.CloudBackup
import com.stockbook.app.data.cloud.CloudCopy
import com.stockbook.app.data.cloud.CloudError
import com.stockbook.app.data.cloud.CloudRunner
import com.stockbook.app.data.cloud.DriveStore
import com.stockbook.app.data.cloud.FixedToken
import com.stockbook.app.data.storage.ShopFileReader
import com.stockbook.app.util.AutoBackup
import com.stockbook.app.util.BackupCrypto
import com.stockbook.app.util.Businesses
import com.stockbook.app.util.t
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Setup → "Get my shop back" on a new phone (docs/CLOUD_BACKUP.md): sign in with the Google account the old phone
 * backed up to, choose the business, type the backup password (or the recovery code), and the newest copy replaces
 * the empty shop. Nothing changes unless the whole copy was read and checked; Drive backup then goes on from here.
 */
class CloudRestoreViewModel(private val app: AppContainer) : ViewModel() {
    sealed interface Phase {
        data object SignIn : Phase

        data object Looking : Phase

        /** The newest copy of each business in [account]'s Drive, the first business first. */
        class Found(val account: String, val copies: List<CloudCopy>) : Phase {
            var chosen by mutableStateOf(copies.first())
            var recovery by mutableStateOf(false)
        }

        class Nothing(val account: String) : Phase

        class Restoring(val progress: CloudBackup.Progress?) : Phase

        /** Back: [others] more businesses are in Drive; [missingPhotos] photos weren't there. */
        class Done(val copy: CloudCopy, val others: Int, val missingPhotos: Int) : Phase
    }

    var phase by mutableStateOf<Phase>(Phase.SignIn)
        private set

    /** Why the last try didn't work, said plainly (null: nothing to say). */
    var error by mutableStateOf<String?>(null)

    fun connected(token: String) {
        phase = Phase.Looking
        error = null
        app.appScope.launch {
            val found = withContext(Dispatchers.IO) {
                runCatching {
                    val account = DriveStore(FixedToken(token)).account().email
                    account to app.cloud.engine(account).copies()
                }
            }
            found.onSuccess { (account, copies) ->
                val newest = copies.groupBy { it.biz }.values.map { it.first() }
                    .sortedWith(compareBy<CloudCopy> { it.biz != Businesses.MAIN }.thenByDescending { it.at })
                phase = if (newest.isEmpty()) Phase.Nothing(account) else Phase.Found(account, newest)
            }.onFailure {
                phase = Phase.SignIn
                error = problemText(CloudRunner.problemOf(it as? Exception ?: IOException(it)))
            }
        }
    }

    fun notConnected(why: String?) {
        error = why?.let { t("Google sign-in didn't work ({0})", it) }
    }

    fun again() {
        phase = Phase.SignIn
        error = null
    }

    /** Gets [copy] back with the backup password, or with the recovery code when [recovery]. */
    @Suppress("TooGenericExceptionCaught") // Storage and encryption failures are all reported by the restore UI.
    fun restore(found: Phase.Found, copy: CloudCopy, secret: String, recovery: Boolean) {
        val point = app.restorePoint()
        val engine = app.cloud.engine(found.account)
        phase = Phase.Restoring(null)
        error = null
        app.appScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val key = if (recovery) engine.keyFromRecovery(copy, secret) else engine.keyFor(copy, secret)
                    engine.prepare(point.shop, copy, key) { p -> phase = Phase.Restoring(p) }
                }
            }
            withContext(Dispatchers.IO) { engine.clearDownloads() }
            result.onSuccess { r ->
                try {
                    app.restorePrepared(r.prepared, point)
                } catch (e: Throwable) {
                    phase = found
                    error = failure(e, recovery)
                    return@onSuccess
                }
                app.settings.update { it.copy(setupComplete = true) }
                // Copies go on from this phone to the same account; a code typed here is this phone's code now.
                app.cloud.turnOn(found.account)
                if (recovery) withContext(Dispatchers.IO) { app.cloud.keepRecovery(secret) }
                phase = Phase.Done(copy, found.copies.size - 1, r.missingPhotos)
            }.onFailure { e ->
                phase = found
                error = failure(e, recovery)
            }
        }
    }

    private fun failure(e: Throwable, recovery: Boolean): String = when {
        e is BackupCrypto.WrongPassword ->
            if (recovery) t("That recovery code doesn't open this copy") else t("Wrong backup password")

        e is CloudBackup.NoRecovery -> t("This copy can't be opened with a recovery code. Type the backup password.")

        ShopFileReader.outOfMemory(e) ->
            t("This phone doesn't have enough free memory for this backup. Close other apps and try again.")

        e is CloudError -> problemText(e.kind.name)

        else -> restoreProblem(e)
    }
}
