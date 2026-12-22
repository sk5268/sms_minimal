package com.example.finance

import android.app.Activity
import android.content.Context
import com.example.R
import com.microsoft.identity.client.AcquireTokenSilentParameters
import com.microsoft.identity.client.AuthenticationCallback
import com.microsoft.identity.client.IAuthenticationResult
import com.microsoft.identity.client.ISingleAccountPublicClientApplication
import com.microsoft.identity.client.PublicClientApplication
import com.microsoft.identity.client.SignInParameters
import com.microsoft.identity.client.exception.MsalException
import com.microsoft.identity.client.exception.MsalUiRequiredException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Microsoft sign-in through MSAL. Tokens live in MSAL's own encrypted cache. */
object OutlookAuth {
    private val scopes = listOf("Mail.Read")

    class SignInNeeded : Exception("Sign in to Outlook again")

    @Volatile
    private var client: ISingleAccountPublicClientApplication? = null

    /** Blocking; call off the main thread. */
    @Synchronized
    private fun client(context: Context): ISingleAccountPublicClientApplication =
        client ?: PublicClientApplication.createSingleAccountPublicClientApplication(context.applicationContext, R.raw.msal_config)
            .also { client = it }

    /** Blocking; call off the main thread. */
    fun accessToken(context: Context): String {
        val app = client(context)
        val account = app.currentAccount.currentAccount ?: throw SignInNeeded()
        val params = AcquireTokenSilentParameters.Builder()
            .forAccount(account)
            .fromAuthority(account.authority)
            .withScopes(scopes)
            .build()
        return try {
            app.acquireTokenSilent(params).accessToken
        } catch (e: MsalUiRequiredException) {
            throw SignInNeeded()
        }
    }

    /** Shows Microsoft's sign-in page. Returns false if the user backed out. */
    suspend fun signIn(activity: Activity): Boolean {
        val app = withContext(Dispatchers.IO) {
            client(activity).also { if (it.currentAccount.currentAccount != null) it.signOut() }
        }
        return suspendCancellableCoroutine { cont ->
            val callback = object : AuthenticationCallback {
                override fun onSuccess(result: IAuthenticationResult) = cont.resume(true)
                override fun onError(exception: MsalException) = cont.resumeWithException(exception)
                override fun onCancel() = cont.resume(false)
            }
            app.signIn(SignInParameters.builder().withActivity(activity).withScopes(scopes).withCallback(callback).build())
        }
    }

    suspend fun signOut(context: Context) = withContext(Dispatchers.IO) { client(context).signOut() }
}
