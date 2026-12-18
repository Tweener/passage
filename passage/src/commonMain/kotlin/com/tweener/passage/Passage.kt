package com.tweener.passage

import androidx.compose.runtime.Composable
import com.tweener.kmpkit.thread.suspendCatching
import com.tweener.passage.error.PassageGatekeeperNotConfiguredException
import com.tweener.passage.error.PassageRecentLoginRequiredException
import com.tweener.passage.gatekeeper.apple.PassageAppleGatekeeper
import com.tweener.passage.gatekeeper.email.EmailAddress
import com.tweener.passage.gatekeeper.email.PassageEmailGatekeeper
import com.tweener.passage.gatekeeper.email.model.PassageEmailAuthParams
import com.tweener.passage.gatekeeper.email.model.PassageEmailVerificationParams
import com.tweener.passage.gatekeeper.email.model.PassageForgotPasswordParams
import com.tweener.passage.gatekeeper.email.model.PassageResetPasswordParams
import com.tweener.passage.gatekeeper.email.model.PassageSignInLinkToEmailParams
import com.tweener.passage.gatekeeper.google.PassageGoogleGatekeeper
import com.tweener.passage.mapper.toEntrant
import com.tweener.passage.mapper.toPassageAuthThrowable
import com.tweener.passage.model.AppleGatekeeperConfiguration
import com.tweener.passage.model.EmailPasswordGatekeeperConfiguration
import com.tweener.passage.model.Entrant
import com.tweener.passage.model.GatekeeperType
import com.tweener.passage.model.GoogleGatekeeperConfiguration
import com.tweener.passage.model.PassageAppleCredential
import com.tweener.passage.model.PassageGatekeeperConfiguration
import com.tweener.passage.model.PassageGoogleCredential
import com.tweener.passage.model.PassageUniversalLink
import com.tweener.passage.universallink.PassageUniversalLinkHandler
import dev.gitlive.firebase.Firebase
import dev.gitlive.firebase.auth.FirebaseAuth
import dev.gitlive.firebase.auth.auth
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map

/**
 * Handles Firebase authentication operations.
 *
 * The **Passage** represents the authentication entry point—a secure gateway through which users (Entrants)
 * must pass to access the system. To navigate the Passage, Entrants are verified by Gatekeepers,
 * which act as authentication providers (e.g., Google, Apple, or Email/Password).
 *
 * ### Key concepts
 * - **Passage**: The entry point for authentication. It facilitates interactions between Entrants and Gatekeepers.
 * - **Gatekeeper**: An authentication provider that verifies an Entrant's identity (e.g., Google, Apple, Email/Password).
 * - **Entrant**: A user who has been successfully authenticated and granted access to the system.
 *
 * ### Usage
 * 1. Initialize the service with the necessary configuration for each Gatekeeper.
 * 2. Use methods like `authenticateWithGoogle`, `authenticateWithApple`, or `authenticateWithEmailAndPassword` to allow Entrants to pass through the Passage.
 * 3. Retrieve the current Entrant or observe authentication state changes as needed.
 *
 * @author Vivien Mahe
 * @since 30/11/2024
 */
abstract class Passage {
    private val universalLinkHandler = PassageUniversalLinkHandler()

    val universalLinkToHandle: StateFlow<PassageUniversalLink?> = universalLinkHandler.linkToHandle

    protected lateinit var firebaseAuth: FirebaseAuth

    private var googleGatekeeper: PassageGoogleGatekeeper? = null
    private var appleGatekeeper: PassageAppleGatekeeper? = null
    private var emailGatekeeper: PassageEmailGatekeeper? = null

    /**
     * Initializes the Passage library with the specified list of Gatekeeper configurations.
     *
     * This method sets up the required Gatekeepers by initializing Firebase and passing the
     * configurations along with the default Firebase instance.
     *
     * Use this method if your app does not already use a Firebase instance.
     *
     * @param gatekeeperConfigurations A list of Gatekeeper configurations implementing [PassageGatekeeperConfiguration].
     *
     * @see PassageGatekeeperConfiguration
     */
    fun initialize(gatekeeperConfigurations: List<PassageGatekeeperConfiguration>) {
        initializeFirebase()
        initialize(gatekeeperConfigurations = gatekeeperConfigurations, firebase = Firebase)
    }

    /**
     * Initializes the Passage library with the specified list of Gatekeeper configurations and Firebase instance.
     *
     * This method sets up the required Gatekeepers (e.g., Google, Apple, Email/Password) using the provided configurations
     * and the specified Firebase instance.
     *
     * Use this method if your app already uses a Firebase instance.
     *
     * @param gatekeeperConfigurations A list of Gatekeeper configurations implementing [PassageGatekeeperConfiguration].
     * @param firebase The Firebase instance used to initialize Firebase Authentication.
     *
     * @see PassageGatekeeperConfiguration
     */
    fun initialize(gatekeeperConfigurations: List<PassageGatekeeperConfiguration>, firebase: Firebase) {
        firebaseAuth = firebase.auth

        gatekeeperConfigurations.forEach { configuration ->
            if (configuration is GoogleGatekeeperConfiguration) googleGatekeeper = createGoogleGatekeeper(configuration = configuration, firebaseAuth = firebaseAuth)
            if (configuration is AppleGatekeeperConfiguration) appleGatekeeper = createAppleGatekeeper(configuration = configuration)
            if (configuration is EmailPasswordGatekeeperConfiguration) emailGatekeeper = createEmailGatekeeper(configuration = configuration)
        }

        println("Passage is initialized.")
    }

    /**
     * Binds Passage to the current view associated with this Composable.
     * This method is necessary when using the Google gatekeeper on Android, as Google Sign-In requires access to the current Activity-based context.
     */
    @Composable
    abstract fun bindToView()

    /**
     * Retrieves the currently authenticated user as an [Entrant], or `null` if no user is authenticated.
     *
     * @return The current [Entrant], or `null` if no user is logged in.
     */
    fun getCurrentUser(): Entrant? =
        firebaseAuth.currentUser?.toEntrant()

    /**
     * Observes changes to the authenticated user as a [Flow] of [Entrant].
     *
     * @return A [Flow] that emits the current [Entrant], or `null` if no user is logged in.
     */
    fun getCurrentUserAsFlow(): Flow<Entrant?> =
        firebaseAuth.authStateChanged.map { it?.toEntrant() }

    /**
     * Indicates whether a user is currently logged in.
     */
    fun isUserLoggedIn(): Boolean =
        getCurrentUser() != null

    /**
     * Observes whether a user is logged in as a [Flow] of [Boolean].
     *
     * @return A [Flow] that emits `true` if a user is logged in, or `false` otherwise.
     */
    fun isUserLoggedInAsFlow(): Flow<Boolean> =
        getCurrentUserAsFlow().map { it != null }

    /**
     * Signs out the current user from all configured Gatekeepers and Firebase.
     */
    suspend fun signOut() {
        googleGatekeeper?.signOut()
        appleGatekeeper?.signOut()
        emailGatekeeper?.signOut()

        firebaseAuth.signOut()
    }

    /**
     * Deletes the currently authenticated user from Firebase.
     *
     * @throws PassageRecentLoginRequiredException if the user signed in too long ago: re-authenticate them, then call this again.
     */
    suspend fun deleteCurrentUser() {
        suspendCatching { firebaseAuth.currentUser?.delete() }
            .onFailure { throwable -> throw throwable.toPassageAuthThrowable() }
    }

    /**
     * Retrieves the ID token for the currently authenticated user.
     *
     * @param forceRefresh If `true`, forces a refresh of the ID token. Defaults to `false`.
     * @return A [Result] containing the ID token as a [String], or an error if no user is authenticated.
     */
    suspend fun getIdToken(forceRefresh: Boolean = false): Result<String> =
        firebaseAuth.currentUser
            ?.getIdToken(forceRefresh = forceRefresh)
            ?.let { token -> Result.success(token) }
            ?: Result.failure(IllegalStateException("No authenticated user found to retrieve ID token."))

    /**
     * Platform-specific initialization for Firebase.
     */
    protected abstract fun initializeFirebase()

    // region Google gatekeeper

    /**
     * Authenticates a user with Google.
     *
     * @return A [Result] containing the authenticated [Entrant] or an error if the operation fails.
     */
    suspend fun authenticateWithGoogle(): Result<Entrant> =
        googleGatekeeper
            ?.signIn(Unit)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.GOOGLE))

    /**
     * Signs in to Firebase with a Google credential already returned by [retrieveGoogleCredential], without showing any UI.
     *
     * @param credential The Google credential.
     * @return A [Result] containing the authenticated [Entrant] or an error if the operation fails.
     */
    suspend fun authenticateWithGoogle(credential: PassageGoogleCredential): Result<Entrant> =
        googleGatekeeper
            ?.signIn(credential = credential)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.GOOGLE))

    /**
     * Re-authenticates the currently authenticated user with Google.
     *
     * @return A [Result] indicating success or failure.
     */
    suspend fun reauthenticateWithGoogle(): Result<Unit> =
        googleGatekeeper
            ?.reauthenticate()
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.GOOGLE))

    /**
     * Re-authenticates the current user with a Google credential already returned by [retrieveGoogleCredential], without showing any UI.
     *
     * @param credential The Google credential.
     * @return A [Result] indicating success or failure.
     */
    suspend fun reauthenticateWithGoogle(credential: PassageGoogleCredential): Result<Unit> =
        googleGatekeeper
            ?.reauthenticate(credential = credential)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.GOOGLE))

    /**
     * Runs the native Google Sign-In UI and returns the raw Google credential without signing into Firebase.
     *
     * Use this to authenticate against a first-party backend that verifies the Google ID token itself; for a
     * Firebase session, use [authenticateWithGoogle]. On Android, [bindToView] is still required beforehand.
     *
     * @return A [Result] with the raw [PassageGoogleCredential], or an error if it fails.
     */
    suspend fun retrieveGoogleCredential(): Result<PassageGoogleCredential> =
        googleGatekeeper
            ?.retrieveCredential()
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.GOOGLE))

    /**
     * Creates the Google Gatekeeper for handling authentication.
     *
     * @param configuration The configuration for the Google Gatekeeper.
     * @param firebaseAuth The Firebase authentication instance.
     * @return The created [PassageGoogleGatekeeper].
     */
    internal abstract fun createGoogleGatekeeper(configuration: GoogleGatekeeperConfiguration, firebaseAuth: FirebaseAuth): PassageGoogleGatekeeper

    // endregion Google gatekeeper

    // region Apple gatekeeper

    /**
     * Authenticates a user with Apple.
     *
     * @return A [Result] containing the authenticated [Entrant] or an error if the operation fails.
     */
    suspend fun authenticateWithApple(): Result<Entrant> =
        appleGatekeeper
            ?.signIn(Unit)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.APPLE))

    /**
     * Signs in to Firebase with an Apple credential already returned by [retrieveAppleCredential], without showing any UI.
     *
     * @param credential The Apple credential.
     * @return A [Result] containing the authenticated [Entrant] or an error if the operation fails.
     */
    suspend fun authenticateWithApple(credential: PassageAppleCredential): Result<Entrant> =
        appleGatekeeper
            ?.signIn(credential = credential)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.APPLE))

    /**
     * Re-authenticates the currently authenticated user with Apple.
     *
     * To also revoke the authorization afterwards, use [retrieveAppleCredential] and the other overload: it needs the
     * authorization code this one does not return.
     *
     * @return A [Result] indicating success or failure.
     */
    suspend fun reauthenticateWithApple(): Result<Unit> =
        appleGatekeeper
            ?.reauthenticate()
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.APPLE))

    /**
     * Re-authenticates the current user with an Apple credential already returned by [retrieveAppleCredential], without showing any UI.
     *
     * @param credential The Apple credential.
     * @return A [Result] indicating success or failure.
     */
    suspend fun reauthenticateWithApple(credential: PassageAppleCredential): Result<Unit> =
        appleGatekeeper
            ?.reauthenticate(credential = credential)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.APPLE))

    /**
     * Revokes the user's Sign in with Apple authorization for this app. Apple requires it when the user deletes their account
     * (App Store Review Guideline 5.1.1(v)). Call it before [deleteCurrentUser].
     *
     * @param authorizationCode The [PassageAppleCredential.authorizationCode] of a credential just retrieved: it works once, for five minutes.
     * @return A [Result] indicating success or failure.
     */
    suspend fun revokeAppleAuthorization(authorizationCode: String): Result<Unit> =
        appleGatekeeper
            ?.revokeAuthorization(authorizationCode = authorizationCode)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.APPLE))

    /**
     * Runs the native Apple Sign-In UI and returns the raw Apple credential without signing into Firebase.
     *
     * Use this to authenticate against a first-party backend that verifies the Apple identity token itself; for a
     * Firebase session, use [authenticateWithApple].
     *
     * @return A [Result] with the raw [PassageAppleCredential], or an error if it fails.
     */
    suspend fun retrieveAppleCredential(): Result<PassageAppleCredential> =
        appleGatekeeper
            ?.retrieveCredential()
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.APPLE))

    /**
     * Creates the Apple Gatekeeper for handling authentication.
     *
     * @param configuration The configuration for the Apple Gatekeeper.
     * @return The created [PassageAppleGatekeeper].
     */
    internal abstract fun createAppleGatekeeper(configuration: AppleGatekeeperConfiguration): PassageAppleGatekeeper

    // endregion Apple gatekeeper

    // region Email & Password gatekeeper

    /**
     * Creates the Email/Password Gatekeeper for handling authentication.
     *
     * @param configuration The configuration for the Email/Password Gatekeeper.
     * @return The created [PassageEmailGatekeeper].
     */
    private fun createEmailGatekeeper(configuration: EmailPasswordGatekeeperConfiguration): PassageEmailGatekeeper = PassageEmailGatekeeper(firebaseAuth = firebaseAuth)

    /**
     * Authenticates a user with an email and password.
     *
     * @param params TThe parameters required for authentication.
     * @return The authenticated entrant.
     */
    suspend fun authenticateWithEmailAndPassword(params: PassageEmailAuthParams): Result<Entrant> =
        emailGatekeeper
            ?.signIn(params = params)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.EMAIL_PASSWORD))

    /**
     * Creates a new user with the given email and password.
     *
     * @param params TThe parameters required for authentication.
     * @return The created entrant.
     */
    suspend fun createUserWithEmailAndPassword(params: PassageEmailAuthParams): Result<Entrant> =
        emailGatekeeper
            ?.signUp(params = params)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.EMAIL_PASSWORD))

    /**
     * Re-authenticates the currently logged-in user using email and password credentials.
     *
     * @param params The parameters required for re-authentication.
     */
    suspend fun reauthenticateWithEmailAndPassword(params: PassageEmailAuthParams): Result<Unit> =
        emailGatekeeper
            ?.reauthenticate(params = params)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.EMAIL_PASSWORD))

    /**
     * Sends a password reset email with specified settings.
     *
     * @param params The parameters required for sending a password reset email.
     */
    suspend fun sendPasswordResetEmail(params: PassageForgotPasswordParams): Result<Unit> =
        emailGatekeeper
            ?.sendPasswordResetEmail(params = params)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.EMAIL_PASSWORD))

    /**
     * Sends a password reset email with no link settings: the user picks the new password on Firebase's own page, in the browser.
     * This needs neither a custom domain nor Firebase Hosting.
     *
     * @param email The email address to send the password reset email to.
     */
    suspend fun sendPasswordResetEmail(email: String): Result<Unit> =
        emailGatekeeper
            ?.sendPasswordResetEmail(email = email)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.EMAIL_PASSWORD))

    /**
     * Handles the password reset process using the provided out-of-band (OOB) code.
     *
     * This method verifies the password reset action code, applies it to confirm the password reset,
     * and reloads the current user to reflect the updated password.
     *
     * @param oobCode The out-of-band code received from the password reset link.
     * @return The user's [EmailAddress] for the password reset process.
     */
    suspend fun handlePasswordResetCode(oobCode: String): Result<EmailAddress> =
        emailGatekeeper
            ?.handlePasswordResetCode(oobCode = oobCode)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.EMAIL_PASSWORD))

    /**
     * Confirms a password reset operation using the provided reset parameters.
     *
     * This method completes the password reset flow by validating the provided parameters
     * and updating the user's password to the specified value.
     *
     * @param params The parameters required for resetting the password.
     */
    suspend fun confirmResetPassword(params: PassageResetPasswordParams): Result<Unit> =
        emailGatekeeper
            ?.confirmResetPassword(oobCode = params.oobCode, newPassword = params.newPassword)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.EMAIL_PASSWORD))

    /**
     * Sends an email address verification email with specified settings.
     *
     * @param params The parameters required for sending an email address verification email.
     */
    suspend fun sendEmailVerification(params: PassageEmailVerificationParams): Result<Unit> =
        emailGatekeeper
            ?.sendEmailVerification(params = params)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.EMAIL_PASSWORD))

    /**
     * Sends the current user an email address verification email with no link settings: the link opens Firebase's own page, in
     * the browser. This needs neither a custom domain nor Firebase Hosting.
     *
     * The app is not told when it is done: the user has to sign in again for [Entrant.isEmailVerified] to change.
     */
    suspend fun sendEmailVerification(): Result<Unit> =
        emailGatekeeper
            ?.sendEmailVerification()
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.EMAIL_PASSWORD))

    /**
     * Handles the email verification process using the provided out-of-band (OOB) code.
     *
     * This method verifies the email verification action code, applies it to confirm the user's email,
     * and reloads the current user to reflect the updated email verification status.
     * If the email is successfully verified, the [Entrant.isEmailVerified] property will be set to `true`.
     *
     * @param oobCode The out-of-band code received from the email verification link.
     * @return A [Result] containing the success or failure of the email verification process.
     */
    suspend fun handleEmailVerificationCode(oobCode: String): Result<Unit> =
        emailGatekeeper
            ?.handleEmailVerificationCode(oobCode = oobCode)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.EMAIL_PASSWORD))

    // endregion Email & Password gatekeeper

    // region Sign in link to email

    /**
     * Sends a sign-in link to the specified email address.
     *
     * @param params The parameters required for sending the sign-in link to email.
     */
    suspend fun sendSignInLinkToEmail(params: PassageSignInLinkToEmailParams): Result<Unit> =
        emailGatekeeper
            ?.sendSignInLinkToEmail(params = params)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.EMAIL_PASSWORD))

    /**
     * Handles the sign-in process using the provided email and sign-in link.
     *
     * @param email The email address of the user.
     * @param emailLink The sign-in link sent to the user's email.
     * @return A [Result] containing the signed-in user or an error if the sign-in fails.
     */
    suspend fun handleSignInLinkToEmail(email: String, emailLink: String): Result<Entrant> =
        emailGatekeeper
            ?.handleSignInLinkToEmail(email = email, emailLink = emailLink)
            ?: Result.failure(PassageGatekeeperNotConfiguredException(gatekeeper = GatekeeperType.EMAIL_PASSWORD))

    // region Universal Links

    /**
     * Handles a Universal Link by passing the provided URL to the link handler.
     *
     * Call this method whenever your app receives a universal link (iOS) or App Link (Android) to allow Passage to process it.
     * This is typically used to handle deep linking for authentication flows, such as email verification or password reset links.
     *
     * @param url The URL from the universal or App Link.
     */
    fun handleLink(url: String): Boolean =
        universalLinkHandler.handle(url = url)

    /**
     * Notifies Passage that a universal link has been handled.
     *
     * Call this method whenever a universal link or App Link is successfully handled in your app.
     * This ensures that Passage processes the link appropriately, allowing it to update the
     * authentication state or perform other related tasks.
     */
    fun onLinkHandled() {
        universalLinkHandler.onLinkHandled()
    }

    // endregion Universal Links
}
