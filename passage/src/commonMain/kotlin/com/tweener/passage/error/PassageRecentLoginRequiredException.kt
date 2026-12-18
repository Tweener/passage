package com.tweener.passage.error

/**
 * Thrown when Firebase refuses a sensitive operation, such as deleting the account, because the entrant signed in too
 * long ago. Re-authenticate them, then try again.
 *
 * @author Vivien Mahe
 * @since 17/12/2026
 */
class PassageRecentLoginRequiredException : Exception("This operation requires a recent sign-in")
