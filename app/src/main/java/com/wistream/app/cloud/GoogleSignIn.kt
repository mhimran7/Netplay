package com.wistream.app.cloud

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetCredentialResponse
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

sealed interface GoogleTokenResult {
    data class Success(val idToken: String) : GoogleTokenResult
    object Cancelled : GoogleTokenResult
    object NoAccount : GoogleTokenResult

    /** default_web_client_id missing: Google provider/SHA-1 not set up. */
    object NotReady : GoogleTokenResult
    object Failure : GoogleTokenResult
}

/**
 * Google Sign-In through Credential Manager. The web client ID is
 * read from the `default_web_client_id` string that the
 * google-services plugin generates from google-services.json once
 * the Google provider is enabled in Firebase and the app's SHA-1
 * fingerprint is added. It is looked up by name (not R.string) so
 * the app still compiles and runs as a guest app when the file or
 * the OAuth client is absent.
 *
 * Two-step flow: the one-tap [GetGoogleIdOption] first (filter off,
 * so accounts never used with this app are included). On many
 * phones that still answers [NoCredentialException] even though
 * Google accounts exist on the device, so we then fall back to
 * [GetSignInWithGoogleOption], the explicit "Sign in with Google"
 * button flow, which always shows the full account picker.
 */
object GoogleSignIn {

    suspend fun requestIdToken(context: Context): GoogleTokenResult {
        val webClientId = webClientId(context)
            ?: return GoogleTokenResult.NotReady
        val manager = CredentialManager.create(context)

        // Step 1: one-tap / bottom-sheet account picker.
        val googleIdOption = GetGoogleIdOption.Builder()
            .setFilterByAuthorizedAccounts(false)
            .setAutoSelectEnabled(false)
            .setServerClientId(webClientId)
            .build()
        when (val first = request(context, manager, googleIdOption)) {
            is Step.Done -> return first.result
            Step.NoCredential -> Unit // fall through to step 2
        }

        // Step 2: explicit Sign-in-with-Google flow (full picker).
        val signInOption = GetSignInWithGoogleOption.Builder(webClientId)
            .build()
        return when (val second = request(context, manager, signInOption)) {
            is Step.Done -> second.result
            Step.NoCredential -> GoogleTokenResult.NoAccount
        }
    }

    private sealed interface Step {
        data class Done(val result: GoogleTokenResult) : Step
        object NoCredential : Step
    }

    private suspend fun request(
        context: Context,
        manager: CredentialManager,
        option: androidx.credentials.CredentialOption
    ): Step {
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(option)
            .build()
        return try {
            Step.Done(parse(manager.getCredential(context, request)))
        } catch (error: NoCredentialException) {
            Step.NoCredential
        } catch (error: GetCredentialCancellationException) {
            Step.Done(GoogleTokenResult.Cancelled)
        } catch (error: GetCredentialException) {
            Step.Done(GoogleTokenResult.Failure)
        } catch (error: Exception) {
            Step.Done(GoogleTokenResult.Failure)
        }
    }

    private fun parse(response: GetCredentialResponse): GoogleTokenResult {
        val credential = response.credential
        return if (credential is CustomCredential &&
            credential.type ==
            GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL
        ) {
            val googleCredential =
                GoogleIdTokenCredential.createFrom(credential.data)
            GoogleTokenResult.Success(googleCredential.idToken)
        } else {
            GoogleTokenResult.Failure
        }
    }

    private fun webClientId(context: Context): String? {
        val id = context.resources.getIdentifier(
            "default_web_client_id", "string", context.packageName
        )
        if (id == 0) return null
        return runCatching { context.getString(id) }
            .getOrNull()?.takeIf { it.isNotBlank() }
    }
}
