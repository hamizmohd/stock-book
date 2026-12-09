package com.stockbook.app.data.cloud

import com.stockbook.app.data.DemoShop
import com.stockbook.app.data.storage.BackupHost

/**
 * One Drive backup of the open business, as the background work and "Back up now" run it: skipped where copies
 * don't belong, and every outcome recorded in the business's [CloudState] for Home and Settings. A good copy (or one
 * still in Drive for an unchanged shop) counts as the shop's copy off this phone (`lastSafeBackup`).
 */
class CloudRunner(
    private val setup: CloudSetup,
    /** Drive for the account copies go to. */
    private val store: (account: String) -> CloudStore,
    private val temp: java.io.File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    sealed interface Result {
        /** Not run: Drive backup is off, or this shop isn't backed up from here (a staff phone, the demo shop). */
        data object Skipped : Result

        class Done(val outcome: CloudBackup.Outcome) : Result

        /** Failed with [problem] ([problemOf]); [later] if trying again later may work without the owner. */
        class Failed(val problem: String, val error: Exception) : Result {
            val later: Boolean get() = problem in LATER
        }
    }

    /** Whether business [biz] of [shop] is backed up from this phone. */
    fun backsUp(shop: BackupHost, biz: String): Boolean =
        setup.on && shop.settings.staffLink == null && biz != DemoShop.ID

    /** The business's backup state as last recorded (Home and Settings show it). */
    fun state(biz: String) = CloudState(setup.stateFile(biz))

    /**
     * Backs up [shop] (business [biz]; its [BackupHost.backupLines] already taken on the main thread) if it changed, or
     * always with [force]. Call off the main thread.
     */
    fun run(
        shop: BackupHost,
        biz: String,
        force: Boolean = false,
        progress: (CloudBackup.Progress) -> Unit = {},
    ): Result {
        if (!backsUp(shop, biz)) return Result.Skipped
        val state = state(biz)
        return try {
            val cloud = CloudBackup(store(setup.account), temp, now)
            val outcome = cloud.backup(shop, biz, state, setup.recoveryKey, force, progress)
            shop.updateSettings { it.copy(lastSafeBackup = now()) }
            if (state.problem.isNotEmpty()) {
                state.fine()
                state.save()
            }
            Result.Done(outcome)
        } catch (e: CloudBackup.NoPassword) {
            failed(state, e)
        } catch (e: java.io.IOException) {
            failed(state, e)
        } catch (e: IllegalStateException) {
            // A copy that didn't read back the same ([CloudBackup]'s check).
            failed(state, e)
        }
    }

    private fun failed(state: CloudState, e: Exception): Result {
        state.failed(problemOf(e), now())
        state.save()
        return Result.Failed(state.problem, e)
    }

    companion object {
        /** No backup password: the owner sets one. */
        const val PASSWORD = "PASSWORD"

        /** The copy couldn't be written or read back on the phone (storage full, or a fault). */
        const val PHONE = "PHONE"

        /** Problems that may go away by themselves: the next run tries again. */
        private val LATER =
            setOf(CloudError.Kind.OFFLINE.name, CloudError.Kind.SERVER.name, CloudError.Kind.DAMAGED.name, PHONE)

        /** What went wrong, as [CloudState.problem] keeps it. */
        fun problemOf(e: Exception): String = when (e) {
            is CloudBackup.NoPassword -> PASSWORD
            is CloudError -> e.kind.name
            else -> PHONE
        }
    }
}
