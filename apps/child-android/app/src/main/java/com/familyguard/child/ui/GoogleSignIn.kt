package com.familyguard.child.ui

import android.app.Activity
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/** Result of the phone's Google account picker: an ID token for our server, or an error code. */
data class GoogleResult(val idToken: String?, val code: String?)

/**
 * Shows the phone's own Google account picker (Credential Manager). The returned ID token is
 * issued for our server's web client ID, which the server checks. No password ever reaches us.
 */
suspend fun pickGoogleAccount(activity: Activity, clientId: String): GoogleResult = try {
    val option = GetSignInWithGoogleOption.Builder(clientId).build()
    val request = GetCredentialRequest.Builder().addCredentialOption(option).build()
    val credential = CredentialManager.create(activity).getCredential(activity, request).credential
    if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
        GoogleResult(GoogleIdTokenCredential.createFrom(credential.data).idToken, null)
    } else {
        GoogleResult(null, "GOOGLE_TOKEN_INVALID")
    }
} catch (e: GetCredentialCancellationException) {
    GoogleResult(null, "CANCELLED")
} catch (e: NoCredentialException) {
    GoogleResult(null, "GOOGLE_UNAVAILABLE")
} catch (e: GetCredentialException) {
    Log.w("FamilyGuard", "Google sign-in failed: ${e.type} ${e.message}")
    GoogleResult(null, "GOOGLE_TOKEN_INVALID")
}
