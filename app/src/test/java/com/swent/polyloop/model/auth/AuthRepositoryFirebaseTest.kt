// Edited with Claude.

package com.swent.polyloop.model.auth

import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseException
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.AuthCredential
import com.google.firebase.auth.AuthResult as FirebaseAuthResult
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GetTokenResult
import com.google.firebase.auth.UserProfileChangeRequest
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import io.mockk.verify
import io.mockk.verifyOrder
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AuthRepositoryFirebaseTest {

  private lateinit var auth: FirebaseAuth
  private lateinit var user: FirebaseUser
  private lateinit var repository: AuthRepositoryFirebase

  @Before
  fun setUp() {
    // relaxed = true: calls we did not stub return a default value instead of crashing
    auth = mockk(relaxed = true)
    user = mockk(relaxed = true)
    every { user.uid } returns "uid123"
    every { user.email } returns "john@epfl.ch"
    every { user.displayName } returns "John Doe"
    every { user.updateProfile(any()) } returns Tasks.forResult(null)
    every { user.sendEmailVerification() } returns Tasks.forResult(null)

    repository = AuthRepositoryFirebase(auth)
  }

  @After
  fun tearDown() {
    unmockkStatic(EmailAuthProvider::class)
  }

  /** Builds the object Firebase returns after a sign-up or sign-in. */
  private fun firebaseResultWith(firebaseUser: FirebaseUser?): FirebaseAuthResult {
    val result = mockk<FirebaseAuthResult>()
    every { result.user } returns firebaseUser
    return result
  }

  // ---------- signUp ----------

  @Test
  fun signUpWithEpflEmailSendsVerificationAndSignsOut() = runTest {
    every { auth.createUserWithEmailAndPassword(any(), any()) } returns
        Tasks.forResult(firebaseResultWith(user))

    val result = repository.signUp(" John Doe ", "John@EPFL.ch", "password")

    assertEquals(AuthResult.Success(Unit), result)
    verify { auth.createUserWithEmailAndPassword("john@epfl.ch", "password") }
    val savedProfile = slot<UserProfileChangeRequest>()
    verify { user.updateProfile(capture(savedProfile)) }
    assertEquals("John Doe", savedProfile.captured.displayName)
    verify { user.sendEmailVerification() }
    verify { auth.signOut() }
  }

  @Test
  fun signUpWithBlankNameReturnsNameRequired() = runTest {
    val result = repository.signUp(" ", "john@epfl.ch", "password")

    assertEquals(AuthResult.Failure(AuthError.NAME_REQUIRED), result)
    verify(exactly = 0) { auth.createUserWithEmailAndPassword(any(), any()) }
  }

  @Test
  fun signUpWhenSavingNameFailsStillSendsEmailAndReturnsNameNotSaved() = runTest {
    every { auth.createUserWithEmailAndPassword(any(), any()) } returns
        Tasks.forResult(firebaseResultWith(user))
    every { user.updateProfile(any()) } returns
        Tasks.forException(FirebaseNetworkException("offline"))

    val result = repository.signUp("John Doe", "john@epfl.ch", "password")

    assertEquals(AuthResult.Failure(AuthError.NAME_NOT_SAVED), result)
    verify { user.sendEmailVerification() }
    verify { auth.signOut() }
  }

  @Test
  fun signUpWithNonEpflEmailReturnsInvalidDomain() = runTest {
    val result = repository.signUp("John Doe", "john@gmail.com", "password")

    assertEquals(AuthResult.Failure(AuthError.INVALID_DOMAIN), result)
    verify(exactly = 0) { auth.createUserWithEmailAndPassword(any(), any()) }
  }

  @Test
  fun signUpWithExistingEmailReturnsEmailAlreadyInUse() = runTest {
    every { auth.createUserWithEmailAndPassword(any(), any()) } returns
        Tasks.forException(FirebaseAuthUserCollisionException("code", "message"))

    val result = repository.signUp("John Doe", "john@epfl.ch", "password")

    assertEquals(AuthResult.Failure(AuthError.EMAIL_ALREADY_IN_USE), result)
  }

  @Test
  fun signUpWithWeakPasswordReturnsWeakPassword() = runTest {
    every { auth.createUserWithEmailAndPassword(any(), any()) } returns
        Tasks.forException(FirebaseAuthWeakPasswordException("code", "message", "reason"))

    val result = repository.signUp("John Doe", "john@epfl.ch", "simple")

    assertEquals(AuthResult.Failure(AuthError.WEAK_PASSWORD), result)
    verify { auth.signOut() }
  }

  @Test
  fun signUpWithTooLongPasswordReturnsPasswordTooLongWithoutCallingFirebase() = runTest {
    val result = repository.signUp("John Doe", "john@epfl.ch", "Secret12!".padEnd(4097, 'x'))

    assertEquals(AuthResult.Failure(AuthError.PASSWORD_TOO_LONG), result)
    verify(exactly = 0) { auth.createUserWithEmailAndPassword(any(), any()) }
  }

  @Test
  fun signUpRefusedByPasswordPolicyReturnsWeakPassword() = runTest {
    // The SDK throws a plain FirebaseException when the password policy refuses a password; only
    // the server's error code in its message matters, the rest of the text is an example.
    every { auth.createUserWithEmailAndPassword(any(), any()) } returns
        Tasks.forException(
            FirebaseException(
                "An internal error has occurred. [ PASSWORD_DOES_NOT_MEET_REQUIREMENTS:Missing " +
                    "password requirements: [Password must contain a non-alphanumeric character] ]"
            )
        )

    val result = repository.signUp("John Doe", "john@epfl.ch", "Secret12€")

    assertEquals(AuthResult.Failure(AuthError.WEAK_PASSWORD), result)
  }

  @Test
  fun signUpWithoutNetworkReturnsNetwork() = runTest {
    every { auth.createUserWithEmailAndPassword(any(), any()) } returns
        Tasks.forException(FirebaseNetworkException("offline"))

    val result = repository.signUp("John Doe", "john@epfl.ch", "simple")

    assertEquals(AuthResult.Failure(AuthError.NETWORK), result)
    verify { auth.signOut() }
  }

  @Test
  fun signUpWithNoUserReturnedReturnsUnknown() = runTest {
    every { auth.createUserWithEmailAndPassword(any(), any()) } returns
        Tasks.forResult(firebaseResultWith(null))

    val result = repository.signUp("John Doe", "john@epfl.ch", "pass")

    assertEquals(AuthResult.Failure(AuthError.UNKNOWN), result)
  }

  @Test
  fun signUpWithBlankPasswordReturnsWeakPassword() = runTest {
    val result = repository.signUp("John Doe", "john@epfl.ch", " ")

    assertEquals(AuthResult.Failure(AuthError.WEAK_PASSWORD), result)
    verify(exactly = 0) { auth.createUserWithEmailAndPassword(any(), any()) }
  }

  @Test
  fun signUpWhenVerificationEmailFailsReturnsVerificationEmailNotSent() = runTest {
    every { auth.createUserWithEmailAndPassword(any(), any()) } returns
        Tasks.forResult(firebaseResultWith(user))
    every { user.sendEmailVerification() } returns
        Tasks.forException(FirebaseNetworkException("offline"))

    val result = repository.signUp("John Doe", "john@epfl.ch", "password")

    assertEquals(AuthResult.Failure(AuthError.VERIFICATION_EMAIL_NOT_SENT), result)
    verify { auth.signOut() }
  }

  // ---------- signIn ----------

  @Test
  fun signInWithVerifiedEmailReturnsUser() = runTest {
    every { user.isEmailVerified } returns true
    every { auth.signInWithEmailAndPassword(any(), any()) } returns
        Tasks.forResult(firebaseResultWith(user))

    val result = repository.signIn("john@epfl.ch", "password")

    assertEquals(AuthResult.Success(AuthUser("uid123", "john@epfl.ch", "John Doe")), result)
    verify(exactly = 0) { auth.signOut() }
  }

  @Test
  fun signInWithUnverifiedEmailReturnsEmailNotVerifiedAndSignsOut() = runTest {
    every { user.isEmailVerified } returns false
    every { auth.signInWithEmailAndPassword(any(), any()) } returns
        Tasks.forResult(firebaseResultWith(user))

    val result = repository.signIn("john@epfl.ch", "password")

    assertEquals(AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED), result)
    verify { auth.signOut() }
  }

  @Test
  fun signInNormalizesTheEmail() = runTest {
    every { user.isEmailVerified } returns true
    every { auth.signInWithEmailAndPassword(any(), any()) } returns
        Tasks.forResult(firebaseResultWith(user))

    repository.signIn("  John@EPFL.ch ", "password")

    verify { auth.signInWithEmailAndPassword("john@epfl.ch", "password") }
  }

  @Test
  fun signInWithBlankPasswordReturnsWrongCredentials() = runTest {
    val result = repository.signIn("john@epfl.ch", "")

    assertEquals(AuthResult.Failure(AuthError.WRONG_CREDENTIALS), result)
    verify(exactly = 0) { auth.signInWithEmailAndPassword(any(), any()) }
  }

  @Test
  fun signInWithWrongPasswordReturnsWrongCredentials() = runTest {
    every { auth.signInWithEmailAndPassword(any(), any()) } returns
        Tasks.forException(FirebaseAuthInvalidCredentialsException("code", "message"))

    val result = repository.signIn("john@epfl.ch", "wrong")

    assertEquals(AuthResult.Failure(AuthError.WRONG_CREDENTIALS), result)
    verify { auth.signOut() }
  }

  @Test
  fun signInWithWrongDomainReturnsInvalidDomain() = runTest {
    val result = repository.signIn("john@gmail.com", "pass")

    assertEquals(AuthResult.Failure(AuthError.INVALID_DOMAIN), result)
    verify(exactly = 0) { auth.signInWithEmailAndPassword(any(), any()) }
  }

  @Test
  fun signInWithTooManyAttemptsReturnsTooManyRequests() = runTest {
    every { auth.signInWithEmailAndPassword(any(), any()) } returns
        Tasks.forException(FirebaseTooManyRequestsException("code"))

    val result = repository.signIn("john@epfl.ch", "pass")

    assertEquals(AuthResult.Failure(AuthError.TOO_MANY_REQUESTS), result)
  }

  @Test
  fun signInWithDisabledUserReturnsWrongCredentials() = runTest {
    every { auth.signInWithEmailAndPassword(any(), any()) } returns
        Tasks.forException(FirebaseAuthInvalidUserException("code", "mess"))

    val result = repository.signIn("john@epfl.ch", "pass")

    assertEquals(AuthResult.Failure(AuthError.WRONG_CREDENTIALS), result)
  }

  @Test
  fun signInWithNoUserReturnedReturnsUnknown() = runTest {
    every { auth.signInWithEmailAndPassword(any(), any()) } returns
        Tasks.forResult(firebaseResultWith(null))

    val result = repository.signIn("john@epfl.ch", "pass")

    assertEquals(AuthResult.Failure(AuthError.UNKNOWN), result)
  }

  // ---------- resendVerificationEmail ----------

  @Test
  fun resendForUnverifiedUserSendsEmailAndSignsOut() = runTest {
    every { user.isEmailVerified } returns false
    every { auth.signInWithEmailAndPassword(any(), any()) } returns
        Tasks.forResult(firebaseResultWith(user))

    val result = repository.resendVerificationEmail("John@EPFL.ch", "password")

    assertEquals(AuthResult.Success(Unit), result)
    verify { auth.signInWithEmailAndPassword("john@epfl.ch", "password") }
    verify { user.sendEmailVerification() }
    verify { auth.signOut() }
  }

  @Test
  fun resendForVerifiedUserDoesNothing() = runTest {
    every { user.isEmailVerified } returns true
    every { auth.signInWithEmailAndPassword(any(), any()) } returns
        Tasks.forResult(firebaseResultWith(user))

    val result = repository.resendVerificationEmail("John@EPFL.ch", "password")

    assertEquals(AuthResult.Success(Unit), result)
    verify { auth.signInWithEmailAndPassword("john@epfl.ch", "password") }
    verify(exactly = 0) { user.sendEmailVerification() }
    verify { auth.signOut() }
  }

  @Test
  fun resendWithWrongPasswordReturnsWrongCredentials() = runTest {
    every { auth.signInWithEmailAndPassword(any(), any()) } returns
        Tasks.forException(FirebaseAuthInvalidCredentialsException("code", "message"))

    val result = repository.resendVerificationEmail("john@epfl.ch", "wrong")

    assertEquals(AuthResult.Failure(AuthError.WRONG_CREDENTIALS), result)
    verify(exactly = 0) { user.sendEmailVerification() }
    verify { auth.signOut() }
  }

  @Test
  fun resendWithNoUserReturnedReturnsUnknown() = runTest {
    every { auth.signInWithEmailAndPassword(any(), any()) } returns
        Tasks.forResult(firebaseResultWith(null))

    val result = repository.resendVerificationEmail("john@epfl.ch", "password")

    assertEquals(AuthResult.Failure(AuthError.UNKNOWN), result)
    verify { auth.signOut() }
  }

  @Test
  fun resendWithNonEpflEmailReturnsInvalidDomain() = runTest {
    val result = repository.resendVerificationEmail("john@gmail.com", "password")

    assertEquals(AuthResult.Failure(AuthError.INVALID_DOMAIN), result)
    verify(exactly = 0) { auth.signInWithEmailAndPassword(any(), any()) }
  }

  @Test
  fun resendWithBlankPasswordReturnsWrongCredentials() = runTest {
    val result = repository.resendVerificationEmail("john@epfl.ch", "")

    assertEquals(AuthResult.Failure(AuthError.WRONG_CREDENTIALS), result)
    verify(exactly = 0) { auth.signInWithEmailAndPassword(any(), any()) }
  }

  // ---------- sendPasswordResetEmail ----------

  @Test
  fun sendPasswordResetEmailSendsToTheNormalizedAddress() = runTest {
    every { auth.sendPasswordResetEmail(any()) } returns Tasks.forResult(null)

    val result = repository.sendPasswordResetEmail("  John@EPFL.ch ")

    assertEquals(AuthResult.Success(Unit), result)
    verify { auth.sendPasswordResetEmail("john@epfl.ch") }
  }

  @Test
  fun sendPasswordResetEmailWithNonEpflEmailReturnsInvalidDomainWithoutCallingFirebase() = runTest {
    val result = repository.sendPasswordResetEmail("john@gmail.com")

    assertEquals(AuthResult.Failure(AuthError.INVALID_DOMAIN), result)
    verify(exactly = 0) { auth.sendPasswordResetEmail(any()) }
  }

  @Test
  fun sendPasswordResetEmailForAnAddressWithoutAccountSucceedsLikeASentEmail() = runTest {
    // What Firebase says when email enumeration protection is off and nobody has this address.
    every { auth.sendPasswordResetEmail(any()) } returns
        Tasks.forException(FirebaseAuthInvalidUserException("ERROR_USER_NOT_FOUND", "message"))

    val result = repository.sendPasswordResetEmail("nobody@epfl.ch")

    assertEquals(AuthResult.Success(Unit), result)
  }

  @Test
  fun sendPasswordResetEmailForARefusedAddressReturnsInvalidDomain() = runTest {
    every { auth.sendPasswordResetEmail(any()) } returns
        Tasks.forException(
            FirebaseAuthInvalidCredentialsException("ERROR_INVALID_EMAIL", "message")
        )

    val result = repository.sendPasswordResetEmail("john@epfl.ch")

    assertEquals(AuthResult.Failure(AuthError.INVALID_DOMAIN), result)
  }

  @Test
  fun sendPasswordResetEmailWithoutNetworkReturnsNetwork() = runTest {
    every { auth.sendPasswordResetEmail(any()) } returns
        Tasks.forException(FirebaseNetworkException("offline"))

    val result = repository.sendPasswordResetEmail("john@epfl.ch")

    assertEquals(AuthResult.Failure(AuthError.NETWORK), result)
  }

  @Test
  fun sendPasswordResetEmailWithTooManyAttemptsReturnsTooManyRequests() = runTest {
    every { auth.sendPasswordResetEmail(any()) } returns
        Tasks.forException(FirebaseTooManyRequestsException("code"))

    val result = repository.sendPasswordResetEmail("john@epfl.ch")

    assertEquals(AuthResult.Failure(AuthError.TOO_MANY_REQUESTS), result)
  }

  @Test
  fun sendPasswordResetEmailWithUnknownFirebaseErrorReturnsUnknown() = runTest {
    every { auth.sendPasswordResetEmail(any()) } returns
        Tasks.forException(FirebaseException("msg"))

    val result = repository.sendPasswordResetEmail("john@epfl.ch")

    assertEquals(AuthResult.Failure(AuthError.UNKNOWN), result)
  }

  // ---------- changePassword ----------

  /** Signs [user] in, verified; checking the current password and saving the new one succeed. */
  private fun signInForPasswordChange(): AuthCredential {
    val credential = mockk<AuthCredential>()
    mockkStatic(EmailAuthProvider::class)
    every { EmailAuthProvider.getCredential("john@epfl.ch", OLD_PASSWORD) } returns credential
    every { user.isEmailVerified } returns true
    every { user.reauthenticate(any()) } returns Tasks.forResult(null)
    every { user.updatePassword(any()) } returns Tasks.forResult(null)
    every { auth.currentUser } returns user
    return credential
  }

  @Test
  fun changePasswordChecksTheCurrentPasswordThenSavesTheNewOne() = runTest {
    val credential = signInForPasswordChange()

    val result = repository.changePassword(OLD_PASSWORD, NEW_PASSWORD)

    assertEquals(AuthResult.Success(Unit), result)
    verifyOrder {
      user.reauthenticate(credential)
      user.updatePassword(NEW_PASSWORD)
    }
    verify(exactly = 0) { auth.signOut() }
  }

  @Test
  fun changePasswordWithAWrongCurrentPasswordReturnsWrongCredentialsAndSavesNothing() = runTest {
    signInForPasswordChange()
    every { user.reauthenticate(any()) } returns
        Tasks.forException(FirebaseAuthInvalidCredentialsException("code", "wrong password"))

    val result = repository.changePassword(OLD_PASSWORD, NEW_PASSWORD)

    assertEquals(AuthResult.Failure(AuthError.WRONG_CREDENTIALS), result)
    verify(exactly = 0) { user.updatePassword(any()) }
  }

  @Test
  fun changePasswordForADisabledAccountReturnsUnknown() = runTest {
    signInForPasswordChange()
    every { user.reauthenticate(any()) } returns
        Tasks.forException(FirebaseAuthInvalidUserException("code", "disabled"))

    val result = repository.changePassword(OLD_PASSWORD, NEW_PASSWORD)

    assertEquals(AuthResult.Failure(AuthError.UNKNOWN), result)
  }

  @Test
  fun changePasswordBreakingARuleOrTooLongReturnsItsErrorWithoutCallingFirebase() = runTest {
    signInForPasswordChange()

    val weak = repository.changePassword(OLD_PASSWORD, "password")
    val tooLong = repository.changePassword(OLD_PASSWORD, NEW_PASSWORD.padEnd(4097, 'x'))
    val blankCurrent = repository.changePassword(" ", NEW_PASSWORD)

    assertEquals(AuthResult.Failure(AuthError.WEAK_PASSWORD), weak)
    assertEquals(AuthResult.Failure(AuthError.PASSWORD_TOO_LONG), tooLong)
    assertEquals(AuthResult.Failure(AuthError.WRONG_CREDENTIALS), blankCurrent)
    verify(exactly = 0) { user.reauthenticate(any()) }
  }

  @Test
  fun changePasswordWhenNobodyVerifiedIsSignedInReturnsUnknown() = runTest {
    signInForPasswordChange()
    every { user.isEmailVerified } returns false
    val unverified = repository.changePassword(OLD_PASSWORD, NEW_PASSWORD)
    every { auth.currentUser } returns null
    val signedOut = repository.changePassword(OLD_PASSWORD, NEW_PASSWORD)
    every { user.isEmailVerified } returns true
    every { user.email } returns null
    every { auth.currentUser } returns user
    val noEmail = repository.changePassword(OLD_PASSWORD, NEW_PASSWORD)

    assertEquals(AuthResult.Failure(AuthError.UNKNOWN), unverified)
    assertEquals(AuthResult.Failure(AuthError.UNKNOWN), signedOut)
    assertEquals(AuthResult.Failure(AuthError.UNKNOWN), noEmail)
    verify(exactly = 0) { user.reauthenticate(any()) }
  }

  @Test
  fun changePasswordRefusedWhenSavedReturnsTheMatchingError() = runTest {
    signInForPasswordChange()
    val expected =
        mapOf(
            FirebaseAuthWeakPasswordException("code", "message", "reason") to
                AuthError.WEAK_PASSWORD,
            FirebaseException("[ PASSWORD_DOES_NOT_MEET_REQUIREMENTS ]") to AuthError.WEAK_PASSWORD,
            FirebaseNetworkException("offline") to AuthError.NETWORK,
            FirebaseTooManyRequestsException("code") to AuthError.TOO_MANY_REQUESTS,
        )

    val results =
        expected.keys.associateWith { exception ->
          every { user.updatePassword(any()) } returns Tasks.forException(exception)
          repository.changePassword(OLD_PASSWORD, NEW_PASSWORD)
        }

    assertEquals(expected.mapValues { AuthResult.Failure(it.value) }, results)
  }

  // ---------- getCurrentUser ----------

  @Test
  fun getCurrentUserWhenNobodySignedInReturnsNull() {
    every { auth.currentUser } returns null

    assertNull(repository.getCurrentUser())
  }

  @Test
  fun getCurrentUserWhenVerifiedReturnsUser() {
    every { user.isEmailVerified } returns true
    every { auth.currentUser } returns user

    assertEquals(AuthUser("uid123", "john@epfl.ch", "John Doe"), repository.getCurrentUser())
  }

  @Test
  fun getCurrentUserWhenUnverifiedReturnsNull() {
    every { user.isEmailVerified } returns false
    every { auth.currentUser } returns user

    assertNull(repository.getCurrentUser())
  }

  // ---------- isAdmin ----------

  /** Signs [user] in, verified, with an ID token carrying [claims]. */
  private fun signInWithClaims(claims: Map<String, Any>) {
    val token = mockk<GetTokenResult>()
    every { token.claims } returns claims
    every { user.isEmailVerified } returns true
    every { user.getIdToken(true) } returns Tasks.forResult(token)
    every { auth.currentUser } returns user
  }

  @Test
  fun isAdminWhenTheClaimIsTrueReturnsTrueFromAFreshToken() = runTest {
    signInWithClaims(mapOf("admin" to true))

    assertTrue(repository.isAdmin())
    verify { user.getIdToken(true) }
  }

  @Test
  fun isAdminWhenTheClaimIsFalseReturnsFalse() = runTest {
    signInWithClaims(mapOf("admin" to false))

    assertFalse(repository.isAdmin())
  }

  @Test
  fun isAdminWhenTheClaimIsMissingReturnsFalse() = runTest {
    signInWithClaims(mapOf("email_verified" to true))

    assertFalse(repository.isAdmin())
  }

  @Test
  fun isAdminWhenTheClaimIsNotTheBooleanTrueReturnsFalse() = runTest {
    signInWithClaims(mapOf("admin" to "true"))

    assertFalse(repository.isAdmin())
  }

  @Test
  fun isAdminWhenTheTokenCannotBeReadReturnsFalse() = runTest {
    signInWithClaims(mapOf("admin" to true))
    every { user.getIdToken(true) } returns Tasks.forException(FirebaseNetworkException("offline"))

    assertFalse(repository.isAdmin())
  }

  @Test
  fun isAdminWhenNobodySignedInReturnsFalse() = runTest {
    every { auth.currentUser } returns null

    assertFalse(repository.isAdmin())
  }

  @Test
  fun isAdminWhenUnverifiedReturnsFalseWithoutReadingTheToken() = runTest {
    signInWithClaims(mapOf("admin" to true))
    every { user.isEmailVerified } returns false

    assertFalse(repository.isAdmin())
    verify(exactly = 0) { user.getIdToken(any()) }
  }

  // ---------- signOut ----------

  @Test
  fun signOutSignsOutOfFirebase() {
    repository.signOut()

    verify { auth.signOut() }
  }

  // ---------- errors ----------

  @Test
  fun signInWithUnknownFirebaseErrorReturnsUnknown() = runTest {
    every { auth.signInWithEmailAndPassword(any(), any()) } returns
        Tasks.forException(FirebaseException("msg"))

    val result = repository.signIn("john@epfl.ch", "pass")

    assertEquals(AuthResult.Failure(AuthError.UNKNOWN), result)
  }

  private companion object {
    const val OLD_PASSWORD = "OldSecret1!"
    const val NEW_PASSWORD = "NewSecret2!"
  }
}
