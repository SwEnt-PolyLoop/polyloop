// Made with Claude.

package com.swent.polyloop.model

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.storage.StorageException
import com.google.firebase.storage.storageMetadata
import com.swent.polyloop.utils.FirebaseEmulator
import com.swent.polyloop.utils.FirebaseEmulator.MAX_BYTES
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Uploads a file through [RepositoryProvider.storage] to the Firebase Storage emulator and reads it
 * back, to check that Storage is wired up. Needs `firebase emulators:start`.
 */
@RunWith(AndroidJUnit4::class)
class RepositoryProviderStorageEmulatorTest {

  // A listing photo: storage.rules only accept images in a listing's folder, tagged with the uid of
  // the user uploading them (read on each upload, once a test has signed a user in).
  private val path = "listings/${UUID.randomUUID()}/0.jpg"
  private val bytes = "Hello PolyLoop".toByteArray()
  private val jpeg
    get() = storageMetadata {
      contentType = "image/jpeg"
      Firebase.auth.currentUser?.let { setCustomMetadata("uploader", it.uid) }
    }

  @Before
  fun setUp() {
    FirebaseEmulator.connect()
  }

  @After
  fun tearDown() {
    runBlocking {
      runCatching { RepositoryProvider.storage.reference.child(path).delete().await() }
    }
    Firebase.auth.signOut()
  }

  /** Signs in a new user at [domain], marking the email as verified if [verified] is true. */
  private suspend fun signIn(verified: Boolean, domain: String = "epfl.ch") {
    val email = "test-${UUID.randomUUID()}@$domain"
    if (verified) FirebaseEmulator.signUpVerified(email, PASSWORD)
    else Firebase.auth.createUserWithEmailAndPassword(email, PASSWORD).await()
  }

  @Test
  fun uploadedFileCanBeReadBack() {
    runBlocking {
      signIn(verified = true)
      val ref = RepositoryProvider.storage.reference.child(path)

      ref.putBytes(bytes, jpeg).await()
      val downloaded = ref.getBytes(MAX_BYTES).await()

      assertArrayEquals(bytes, downloaded)
    }
  }

  @Test
  fun unverifiedUserCannotUpload() {
    runBlocking {
      signIn(verified = false)

      assertUploadIsRefused()
    }
  }

  @Test
  fun verifiedNonEpflUserCannotUpload() {
    runBlocking {
      signIn(verified = true, domain = "gmail.com")

      assertUploadIsRefused()
    }
  }

  private suspend fun assertUploadIsRefused() {
    try {
      RepositoryProvider.storage.reference.child(path).putBytes(bytes, jpeg).await()
      fail("The upload should have been refused")
    } catch (e: StorageException) {
      assertEquals(StorageException.ERROR_NOT_AUTHORIZED, e.errorCode)
    }
  }

  private companion object {
    const val PASSWORD = "password123"
  }
}
