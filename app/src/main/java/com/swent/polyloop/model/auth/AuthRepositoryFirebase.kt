// Edited with Claude.

package com.swent.polyloop.model.auth

import com.google.firebase.Firebase
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.UserProfileChangeRequest
import com.google.firebase.auth.auth
import kotlinx.coroutines.tasks.await

/** [AuthRepository] backed by Firebase Auth. */
class AuthRepositoryFirebase(private val auth: FirebaseAuth = Firebase.auth) : AuthRepository {

  override suspend fun signUp(name: String, email: String, password: String): AuthResult<Unit> {
    if (name.isBlank()) return AuthResult.Failure(AuthError.NAME_REQUIRED)
    if (!EpflEmail.isValid(email)) return AuthResult.Failure(AuthError.INVALID_DOMAIN)
    // Firebase throws (and crashes the app) on an empty password instead of failing the task.
    if (password.isBlank()) return AuthResult.Failure(AuthError.WEAK_PASSWORD)
    if (password.length > PasswordRule.MAX_LENGTH_CHARS) {
      return AuthResult.Failure(AuthError.PASSWORD_TOO_LONG)
    }

    return try {
      // Firebase signs the new user in automatically; `finally` signs them out again.
      val user =
          auth.createUserWithEmailAndPassword(EpflEmail.normalize(email), password).await().user
              ?: return AuthResult.Failure(AuthError.UNKNOWN)
      // The account exists now, so a failed step must not look like a failed sign-up.
      val nameSaved =
          try {
            val profile = UserProfileChangeRequest.Builder().setDisplayName(name.trim()).build()
            user.updateProfile(profile).await()
            true
          } catch (e: FirebaseException) {
            false
          }
      val emailSent =
          try {
            user.sendEmailVerification().await()
            true
          } catch (e: FirebaseException) {
            false
          }

      // A missing email blocks the user more than a missing name, so it is reported first.
      when {
        !emailSent -> AuthResult.Failure(AuthError.VERIFICATION_EMAIL_NOT_SENT)
        !nameSaved -> AuthResult.Failure(AuthError.NAME_NOT_SAVED)
        else -> AuthResult.Success(Unit)
      }
    } catch (e: FirebaseException) {
      AuthResult.Failure(toAuthError(e))
    } finally {
      auth.signOut()
    }
  }

  override suspend fun signIn(email: String, password: String): AuthResult<AuthUser> {
    if (!EpflEmail.isValid(email)) return AuthResult.Failure(AuthError.INVALID_DOMAIN)
    if (password.isBlank()) return AuthResult.Failure(AuthError.WRONG_CREDENTIALS)

    // Stays false on every other path (errors, unverified, cancelled), so `finally` signs out.
    var signedIn = false
    return try {
      val user =
          auth.signInWithEmailAndPassword(EpflEmail.normalize(email), password).await().user
              ?: return AuthResult.Failure(AuthError.UNKNOWN)
      if (user.isEmailVerified) {
        signedIn = true
        AuthResult.Success(user.toAuthUser())
      } else {
        AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
      }
    } catch (e: FirebaseException) {
      AuthResult.Failure(toAuthError(e))
    } finally {
      if (!signedIn) auth.signOut()
    }
  }

  override suspend fun resendVerificationEmail(email: String, password: String): AuthResult<Unit> {
    if (!EpflEmail.isValid(email)) return AuthResult.Failure(AuthError.INVALID_DOMAIN)
    if (password.isBlank()) return AuthResult.Failure(AuthError.WRONG_CREDENTIALS)

    return try {
      // Only a signed-in user can receive the email, so sign in briefly; `finally` signs out.
      val user =
          auth.signInWithEmailAndPassword(EpflEmail.normalize(email), password).await().user
              ?: return AuthResult.Failure(AuthError.UNKNOWN)
      // Already verified: nothing to send, and nothing went wrong.
      if (!user.isEmailVerified) user.sendEmailVerification().await()
      AuthResult.Success(Unit)
    } catch (e: FirebaseException) {
      AuthResult.Failure(toAuthError(e))
    } finally {
      auth.signOut()
    }
  }

  override suspend fun sendPasswordResetEmail(email: String): AuthResult<Unit> {
    if (!EpflEmail.isValid(email)) return AuthResult.Failure(AuthError.INVALID_DOMAIN)

    return try {
      auth.sendPasswordResetEmail(EpflEmail.normalize(email)).await()
      AuthResult.Success(Unit)
    } catch (e: FirebaseAuthInvalidUserException) {
      // No account for this address, said only when email enumeration protection is off. Nothing
      // was sent, but the answer is the same as for a sent email, so that nobody can find out who
      // has an account (toAuthError would call it wrong credentials).
      AuthResult.Success(Unit)
    } catch (e: FirebaseAuthInvalidCredentialsException) {
      // Firebase found the address malformed. EpflEmail.isValid has already passed, so this should
      // not happen in practice; toAuthError would call it wrong credentials too.
      AuthResult.Failure(AuthError.INVALID_DOMAIN)
    } catch (e: FirebaseException) {
      AuthResult.Failure(toAuthError(e))
    }
  }

  override suspend fun changePassword(
      currentPassword: String,
      newPassword: String,
  ): AuthResult<Unit> {
    // Firebase throws (and crashes the app) on an empty password instead of failing the task.
    if (currentPassword.isBlank()) return AuthResult.Failure(AuthError.WRONG_CREDENTIALS)
    if (newPassword.length > PasswordRule.MAX_LENGTH_CHARS) {
      return AuthResult.Failure(AuthError.PASSWORD_TOO_LONG)
    }
    if (PasswordRule.failedRules(newPassword).isNotEmpty()) {
      return AuthResult.Failure(AuthError.WEAK_PASSWORD)
    }
    // Unverified users count as signed out, as in getCurrentUser.
    val user = auth.currentUser?.takeIf { it.isEmailVerified }
    val email = user?.email ?: return AuthResult.Failure(AuthError.UNKNOWN)

    return try {
      // Firebase changes a password only after a recent sign-in, so the current one is checked
      // first. The user stays signed in: Firebase gives this phone new tokens.
      user.reauthenticate(EmailAuthProvider.getCredential(email, currentPassword)).await()
      user.updatePassword(newPassword).await()
      AuthResult.Success(Unit)
    } catch (e: FirebaseAuthInvalidUserException) {
      // The account was disabled or deleted meanwhile: the current password was not wrong.
      AuthResult.Failure(AuthError.UNKNOWN)
    } catch (e: FirebaseException) {
      AuthResult.Failure(toAuthError(e))
    }
  }

  override fun getCurrentUser(): AuthUser? {
    val user = auth.currentUser ?: return null
    // An unverified user is only left over if the app was killed in the middle of a sign-in step.
    return if (user.isEmailVerified) user.toAuthUser() else null
  }

  override suspend fun isAdmin(): Boolean {
    // Unverified users count as signed out, as in getCurrentUser.
    val user = auth.currentUser?.takeIf { it.isEmailVerified } ?: return false
    return try {
      // A fresh token from the server, so a claim set or removed by the script shows at once.
      user.getIdToken(true).await().claims[ADMIN_CLAIM] == true
    } catch (e: FirebaseException) {
      false
    }
  }

  override fun signOut() {
    auth.signOut()
  }

  private fun FirebaseUser.toAuthUser() =
      AuthUser(uid = uid, email = email.orEmpty(), name = displayName.orEmpty())

  private fun toAuthError(e: FirebaseException): AuthError =
      when (e) {
        // Must come before InvalidCredentials, because it is a special case of it.
        is FirebaseAuthWeakPasswordException -> AuthError.WEAK_PASSWORD
        is FirebaseAuthInvalidCredentialsException -> AuthError.WRONG_CREDENTIALS
        is FirebaseAuthInvalidUserException -> AuthError.WRONG_CREDENTIALS
        is FirebaseAuthUserCollisionException -> AuthError.EMAIL_ALREADY_IN_USE
        is FirebaseNetworkException -> AuthError.NETWORK
        is FirebaseTooManyRequestsException -> AuthError.TOO_MANY_REQUESTS
        // The SDK has no exception for the password policy: it throws a plain FirebaseException
        // whose message carries the server's error code.
        else ->
            if (e.message.orEmpty().contains(PASSWORD_POLICY_ERROR)) AuthError.WEAK_PASSWORD
            else AuthError.UNKNOWN
      }

  private companion object {
    /** The error code the server returns when a password breaks the Firebase password policy. */
    const val PASSWORD_POLICY_ERROR = "PASSWORD_DOES_NOT_MEET_REQUIREMENTS"

    /** The custom claim that makes a user an admin when it is set to true. */
    const val ADMIN_CLAIM = "admin"
  }
}
