package com.tweener.passage.gatekeeper.google

import com.tweener.kmpkit.thread.suspendCatching
import com.tweener.passage.error.PassageGatekeeperUnknownEntrantException
import com.tweener.passage.gatekeeper.PassageGatekeeper
import com.tweener.passage.mapper.toEntrant
import com.tweener.passage.mapper.toPassageAuthThrowable
import com.tweener.passage.model.Entrant
import com.tweener.passage.model.PassageGoogleCredential
import dev.gitlive.firebase.auth.AuthCredential
import dev.gitlive.firebase.auth.FirebaseAuth
import dev.gitlive.firebase.auth.GoogleAuthProvider

/**
 * An abstract Gatekeeper for handling authentication with Google in the Passage library.
 *
 * This class provides the foundation for managing Google Sign-In and re-authentication operations.
 * It extends the [PassageGatekeeper] with [Unit] as the generic parameter type, as no additional
 * parameters are required for Google Sign-In by default.
 *
 * Responsibilities:
 * - Facilitating Google Sign-In to authenticate users.
 * - Supporting re-authentication for previously signed-in users.
 *
 * @param firebaseAuth The Firebase authentication instance used for managing authenticated users.
 * @param serverClientId The server client ID associated with the Google Sign-In configuration.
 *
 * @author Vivien Mahe
 * @since 01/12/2024
 */
internal abstract class PassageGoogleGatekeeper(
    protected val firebaseAuth: FirebaseAuth,
    protected val serverClientId: String,
) : PassageGatekeeper<Unit>() {

    /**
     * Re-authenticates a previously authenticated user using Google Sign-In.
     *
     * This method is intended to refresh the authentication session or validate the user's credentials
     * again.
     *
     * @return A [Result] indicating the success or failure of the re-authentication process.
     */
    abstract suspend fun reauthenticate(): Result<Unit>

    /**
     * Runs the native Google Sign-In UI and returns the raw [PassageGoogleCredential], without signing into Firebase.
     *
     * @return A [Result] with the raw [PassageGoogleCredential], or an error if it fails.
     */
    abstract suspend fun retrieveCredential(): Result<PassageGoogleCredential>

    /**
     * Signs in to Firebase with a credential that was already retrieved, without showing any UI.
     *
     * @param credential The credential returned by [retrieveCredential].
     * @return A [Result] containing the authenticated [Entrant], or an error if the sign-in fails.
     */
    suspend fun signIn(credential: PassageGoogleCredential): Result<Entrant> = suspendCatching {
        signInToFirebase(credential = credential)
    }.fold(
        onSuccess = { Result.success(it) },
        onFailure = { throwable ->
            println("Couldn't sign in the user with the Google credential: $throwable")
            Result.failure(throwable.toPassageAuthThrowable())
        }
    )

    /**
     * Re-authenticates the current user with a credential that was already retrieved, without showing any UI.
     *
     * @param credential The credential returned by [retrieveCredential].
     */
    suspend fun reauthenticate(credential: PassageGoogleCredential): Result<Unit> = suspendCatching {
        reauthenticateToFirebase(credential = credential)
    }.fold(
        onSuccess = { Result.success(it) },
        onFailure = { throwable ->
            println("Couldn't reauthenticate the user with the Google credential: $throwable")
            Result.failure(throwable.toPassageAuthThrowable())
        }
    )

    protected suspend fun signInToFirebase(credential: PassageGoogleCredential): Entrant =
        firebaseAuth.signInWithCredential(authCredential = credential.toFirebaseCredential()).user?.toEntrant()
            ?: throw PassageGatekeeperUnknownEntrantException()

    protected suspend fun reauthenticateToFirebase(credential: PassageGoogleCredential) {
        firebaseAuth.currentUser?.reauthenticate(credential = credential.toFirebaseCredential())
            ?: throw PassageGatekeeperUnknownEntrantException()
    }

    private fun PassageGoogleCredential.toFirebaseCredential(): AuthCredential =
        GoogleAuthProvider.credential(idToken = idToken, accessToken = accessToken)
}
