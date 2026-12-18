package com.tweener.passage.mapper

import com.tweener.passage.error.PassageEmailAddressAlreadyExistsException
import com.tweener.passage.error.PassageInvalidCredentialsException
import com.tweener.passage.error.PassageNoUserMatchingEmailException
import com.tweener.passage.error.PassageRecentLoginRequiredException
import com.tweener.passage.error.PassageTooManyRequestsException
import com.tweener.passage.error.PassageWeakPasswordException
import dev.gitlive.firebase.FirebaseTooManyRequestsException
import dev.gitlive.firebase.auth.FirebaseAuthException
import dev.gitlive.firebase.auth.FirebaseAuthInvalidCredentialsException
import dev.gitlive.firebase.auth.FirebaseAuthInvalidUserException
import dev.gitlive.firebase.auth.FirebaseAuthRecentLoginRequiredException
import dev.gitlive.firebase.auth.FirebaseAuthUserCollisionException
import dev.gitlive.firebase.auth.FirebaseAuthWeakPasswordException
import dev.gitlive.firebase.auth.code

/**
 * iOS error codes that GitLive 2.8.0 reports as a plain [FirebaseAuthException], while Android gives them their own type.
 * See [AuthErrors.swift](https://github.com/firebase/firebase-ios-sdk/blob/main/FirebaseAuth/Sources/Swift/Utilities/AuthErrors.swift).
 */
private const val IOS_ERROR_CODE_TOO_MANY_REQUESTS = "17010"
private const val IOS_ERROR_CODE_USER_MISMATCH = "17024"

/**
 * Converts an error thrown by Firebase Auth to the matching Passage exception, or returns it unchanged when there is none.
 *
 * @author Vivien Mahe
 * @since 17/12/2026
 */
internal fun Throwable.toPassageAuthThrowable(): Throwable =
    when (this) {
        is FirebaseAuthRecentLoginRequiredException -> PassageRecentLoginRequiredException()
        is FirebaseAuthInvalidUserException -> PassageNoUserMatchingEmailException()
        // The weak password exception is a subclass of the invalid credentials one, so it must be tested first
        is FirebaseAuthWeakPasswordException -> PassageWeakPasswordException()
        is FirebaseAuthInvalidCredentialsException -> PassageInvalidCredentialsException()
        is FirebaseAuthUserCollisionException -> PassageEmailAddressAlreadyExistsException()
        is FirebaseTooManyRequestsException -> PassageTooManyRequestsException()
        is FirebaseAuthException -> when (code) {
            IOS_ERROR_CODE_TOO_MANY_REQUESTS -> PassageTooManyRequestsException()
            IOS_ERROR_CODE_USER_MISMATCH -> PassageInvalidCredentialsException()
            else -> this
        }

        else -> this
    }

/**
 * Logs a failure with [failure] as its description, and converts its error with [toPassageAuthThrowable].
 */
internal fun <T> Result<T>.toPassageAuthResult(failure: String): Result<T> =
    fold(
        onSuccess = { Result.success(it) },
        onFailure = { throwable ->
            println("$failure: $throwable")
            Result.failure(throwable.toPassageAuthThrowable())
        },
    )
