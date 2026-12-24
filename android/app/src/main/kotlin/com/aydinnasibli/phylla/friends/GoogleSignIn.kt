// Google's own sign-in sheet, through Android's Credential Manager.
package com.aydinnasibli.phylla.friends

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import com.aydinnasibli.phylla.core.social.FriendsError
import com.aydinnasibli.phylla.core.social.nonceHash
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.android.libraries.identity.googleid.GoogleIdTokenParsingException

/** Who the person is, signed by Google for `client`. Null: they closed the sheet. `activity` is what the sheet opens over. */
suspend fun askGoogle(activity: Context, client: String, secret: String): String? {
    val option = GetSignInWithGoogleOption.Builder(client).setNonce(nonceHash(secret)).build()
    val failed = FriendsError("Google sign-in didn’t work. Try again in a moment.", FriendsError.Kind.TROUBLE)
    try {
        val got = CredentialManager.create(activity).getCredential(activity, GetCredentialRequest.Builder().addCredentialOption(option).build()).credential
        if (got !is CustomCredential || got.type != GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) throw failed
        return GoogleIdTokenCredential.createFrom(got.data).idToken
    } catch (_: GetCredentialCancellationException) {
        return null
    } catch (_: NoCredentialException) {
        throw FriendsError("There’s no Google account to use on this phone. Add one in the phone’s settings, or sign in by email.")
    } catch (_: GetCredentialException) {
        throw failed
    } catch (_: GoogleIdTokenParsingException) {
        throw failed
    }
}
