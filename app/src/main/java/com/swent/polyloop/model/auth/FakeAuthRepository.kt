// Made with Claude.

package com.swent.polyloop.model.auth

import kotlinx.coroutines.CompletableDeferred

/**
 * In-memory [AuthRepository] for tests and previews; the app itself never uses it. It lives in
 * `main` so that unit tests, Compose tests and `@Preview`s can all share it.
 *
 * Each call returns the matching result, which tests set beforehand. When [gate] is set, calls wait
 * for it to complete, so tests can see the loading state. When [exception] is set, calls throw it
 * instead of returning. Every call is recorded in [calls].
 */
class FakeAuthRepository(
    var signUpResult: AuthResult<Unit> = AuthResult.Success(Unit),
    var signInResult: AuthResult<AuthUser> =
        AuthResult.Success(AuthUser(uid = "uid1", email = "john@epfl.ch", name = "John")),
    var resendResult: AuthResult<Unit> = AuthResult.Success(Unit),
    var resetResult: AuthResult<Unit> = AuthResult.Success(Unit),
    var changePasswordResult: AuthResult<Unit> = AuthResult.Success(Unit),
    var gate: CompletableDeferred<Unit>? = null,
    var exception: Exception? = null,
    // The user returned by getCurrentUser; null means nobody is signed in.
    var signedInUser: AuthUser? = null,
    // What isAdmin returns while someone is signed in.
    var admin: Boolean = false,
) : AuthRepository {

  // The calls received, e.g. "signIn(john@epfl.ch, secret)", in order.
  val calls = mutableListOf<String>()

  override suspend fun signUp(name: String, email: String, password: String): AuthResult<Unit> {
    calls += "signUp($name, $email, $password)"
    gate?.await()
    exception?.let { throw it }
    return signUpResult
  }

  override suspend fun signIn(email: String, password: String): AuthResult<AuthUser> {
    calls += "signIn($email, $password)"
    gate?.await()
    exception?.let { throw it }
    return signInResult
  }

  override suspend fun resendVerificationEmail(email: String, password: String): AuthResult<Unit> {
    calls += "resendVerificationEmail($email, $password)"
    gate?.await()
    exception?.let { throw it }
    return resendResult
  }

  override suspend fun sendPasswordResetEmail(email: String): AuthResult<Unit> {
    calls += "sendPasswordResetEmail($email)"
    gate?.await()
    exception?.let { throw it }
    return resetResult
  }

  override suspend fun changePassword(
      currentPassword: String,
      newPassword: String,
  ): AuthResult<Unit> {
    calls += "changePassword($currentPassword, $newPassword)"
    gate?.await()
    exception?.let { throw it }
    return changePasswordResult
  }

  override fun getCurrentUser(): AuthUser? = signedInUser

  override suspend fun isAdmin(): Boolean {
    gate?.await()
    return signedInUser != null && admin
  }

  override fun signOut() {
    calls += "signOut()"
  }
}
