package com.stockbook.app.data.cloud

import android.accounts.Account
import android.content.Context
import com.google.android.gms.auth.api.identity.AuthorizationClient
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Access tokens for the owner's Drive folder from Google Play services, for an account that already agreed (Settings
 * → Google Drive backup): no screen is shown, so it works in the background. If Google wants the owner to choose or
 * agree again (the account was removed, or access withdrawn) it is a [CloudError.Kind.SIGN_IN]. Call off the main
 * thread.
 */
class GoogleTokens(ctx: Context, private val account: String) : TokenSource {
    private val client: AuthorizationClient = Identity.getAuthorizationClient(ctx.applicationContext)

    @Volatile private var current: String? = null

    override fun token(): String = current ?: fetch()

    override fun refresh(expired: String): String {
        // Google keeps handing out a token until it is cleared; a failure here only means the next one is asked anyway.
        runCatching { await(client.clearToken(ClearTokenRequest.builder().setToken(expired).build())) }
        current = null
        return fetch()
    }

    private fun fetch(): String {
        val result = await(client.authorize(request(account)))
        if (result.hasResolution()) throw CloudError(CloudError.Kind.SIGN_IN, "Google asks to sign in again")
        return result.accessToken?.also { current = it }
            ?: throw CloudError(CloudError.Kind.SIGN_IN, "Google gave no access")
    }

    private fun <T> await(task: Task<T>): T = try {
        Tasks.await(task, WAIT_S, TimeUnit.SECONDS)
    } catch (e: ExecutionException) {
        val code = (e.cause as? ApiException)?.statusCode
        val kind = if (code == CommonStatusCodes.NETWORK_ERROR) CloudError.Kind.OFFLINE else CloudError.Kind.SIGN_IN
        throw CloudError(kind, "Google sign-in failed ($code)", e)
    } catch (e: TimeoutException) {
        throw CloudError(CloudError.Kind.OFFLINE, "Google didn't answer", e)
    }

    companion object {
        /** Only the app's own hidden folder in Drive: the app sees nothing else there. */
        const val SCOPE = "https://www.googleapis.com/auth/drive.appdata"
        private const val WAIT_S = 30L

        /** What the app asks Google for: Drive's app folder, for [account] if one was chosen already. */
        fun request(account: String? = null): AuthorizationRequest = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(SCOPE)))
            .apply { if (!account.isNullOrBlank()) setAccount(Account(account, "com.google")) }
            .build()
    }
}
