// Made with Claude.

package com.swent.polyloop.model.chat

import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.EventListener
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.QuerySnapshot
import com.google.firebase.firestore.WriteBatch
import com.swent.polyloop.model.rental.RentalStatus
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** Checks the Firestore calls with mocks; the emulator test checks the real behaviour. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatRepositoryFirestoreTest {

  private val db = mockk<FirebaseFirestore>()
  private val auth = mockk<FirebaseAuth>()
  private val rentals = mockk<CollectionReference>()
  private val rental = mockk<DocumentReference>()
  private val messages = mockk<CollectionReference>()
  private val newMessage = mockk<DocumentReference>()
  private val messagesQuery = mockk<Query>()
  private val myRentals = mockk<Query>()
  private val batch = mockk<WriteBatch>()
  private val registration = mockk<ListenerRegistration>(relaxed = true)
  private val repository = ChatRepositoryFirestore(db, auth)

  private val messageData = slot<Any>()
  private val rentalUpdate = slot<Map<String, Any>>()
  private val listener = slot<EventListener<QuerySnapshot>>()

  private val notFound =
      FirebaseFirestoreException("no rental", FirebaseFirestoreException.Code.NOT_FOUND)

  private val sentAt = Instant.parse("2026-10-13T15:02:00Z")
  private val timestamp = Timestamp(sentAt.epochSecond, sentAt.nano)

  @Before
  fun setUp() {
    val user = mockk<FirebaseUser>()
    every { user.uid } returns "u1"
    every { auth.currentUser } returns user

    every { db.collection("rentals") } returns rentals
    every { rentals.document("r1") } returns rental
    every { rental.collection("messages") } returns messages
    every { messages.document() } returns newMessage
    every { messages.orderBy("sentAt") } returns messagesQuery
    every { rentals.whereArrayContains("participants", "u1") } returns myRentals

    every { db.batch() } returns batch
    every { batch.set(newMessage, capture(messageData)) } returns batch
    every { batch.update(rental, capture(rentalUpdate)) } returns batch
    every { batch.commit() } returns Tasks.forResult(null)
    every { rental.update(any<String>(), any(), *anyVararg()) } returns Tasks.forResult(null)
  }

  // ---------- sendMessage ----------

  @Test
  fun sendWritesTheMessageAndTheLastMessageInOneBatch() = runTest {
    assertTrue(repository.sendMessage("r1", " See you at 5? ").isSuccess)

    assertEquals(
        mapOf(
            "senderId" to "u1",
            "text" to " See you at 5? ", // kept exactly as typed
            "sentAt" to FieldValue.serverTimestamp(),
            "type" to "USER",
        ),
        messageData.captured,
    )
    assertEquals(
        mapOf(
            "lastMessage" to " See you at 5? ",
            "lastMessageAt" to FieldValue.serverTimestamp(),
            "lastReadAt.u1" to FieldValue.serverTimestamp(), // my own message is not unread
        ),
        rentalUpdate.captured,
    )
    verify(exactly = 1) { batch.commit() }
  }

  @Test
  fun blankMessagesAreRefusedWithoutWriting() = runTest {
    for (text in listOf("", "   ", "\n\t")) {
      assertTrue(repository.sendMessage("r1", text).exceptionOrNull() is IllegalArgumentException)
    }
    verify(exactly = 0) { db.batch() }
  }

  @Test
  fun invalidRentalIdsAreRefusedWithoutWriting() = runTest {
    for (id in listOf("", " ", "r1/messages")) {
      assertTrue(repository.sendMessage(id, "Hi").exceptionOrNull() is IllegalArgumentException)
    }
    verify(exactly = 0) { db.batch() }
  }

  @Test
  fun sendingWhileSignedOutIsRefusedWithoutWriting() = runTest {
    every { auth.currentUser } returns null
    assertTrue(repository.sendMessage("r1", "Hi").exceptionOrNull() is IllegalStateException)
    verify(exactly = 0) { db.batch() }
  }

  @Test
  fun firestoreErrorIsReturnedAsAFailure() = runTest {
    every { batch.commit() } returns Tasks.forException(notFound)
    assertSame(notFound, repository.sendMessage("r1", "Hi").exceptionOrNull())
  }

  @Test
  fun aTaskCancelledByFirebaseIsReturnedAsAFailure() = runTest {
    every { batch.commit() } returns Tasks.forCanceled()
    assertTrue(repository.sendMessage("r1", "Hi").isFailure)
  }

  @Test
  fun sendIsASuccessEvenWhenTheServerNeverConfirms() = runTest {
    every { batch.commit() } returns TaskCompletionSource<Void>().task
    // Queued offline: Firestore sends it later, so the caller must not see a failure.
    assertTrue(repository.sendMessage("r1", "Hi").isSuccess)
    verify(exactly = 1) { batch.commit() }
  }

  // ---------- markAsRead ----------

  @Test
  fun markAsReadSavesOnlyMyEntryAtTheServerTime() = runTest {
    assertTrue(repository.markAsRead("r1").isSuccess)
    verify(exactly = 1) { rental.update("lastReadAt.u1", FieldValue.serverTimestamp()) }
  }

  @Test
  fun markAsReadIsRefusedWithoutWritingForAnInvalidIdOrWhenSignedOut() = runTest {
    for (id in listOf("", " ", "r1/messages")) {
      assertTrue(repository.markAsRead(id).exceptionOrNull() is IllegalArgumentException)
    }
    every { auth.currentUser } returns null
    assertTrue(repository.markAsRead("r1").exceptionOrNull() is IllegalStateException)
    verify(exactly = 0) { rental.update(any<String>(), any(), *anyVararg()) }
  }

  @Test
  fun markAsReadReturnsTheFirestoreErrorButNotAMissingConfirmation() = runTest {
    every { rental.update(any<String>(), any(), *anyVararg()) } returns Tasks.forException(notFound)
    assertSame(notFound, repository.markAsRead("r1").exceptionOrNull())

    // Queued offline: Firestore sends it later, and the cache already shows the chat as read.
    every { rental.update(any<String>(), any(), *anyVararg()) } returns
        TaskCompletionSource<Void>().task
    assertTrue(repository.markAsRead("r1").isSuccess)
  }

  // ---------- observeMessages ----------

  private fun document(id: String, data: Map<String, Any?>): DocumentSnapshot {
    val doc = mockk<DocumentSnapshot>()
    every { doc.id } returns id
    every { doc.getData(ServerTimestampBehavior.ESTIMATE) } returns data
    return doc
  }

  private fun snapshotOf(vararg docs: DocumentSnapshot): QuerySnapshot {
    val snapshot = mockk<QuerySnapshot>()
    every { snapshot.documents } returns docs.toList()
    return snapshot
  }

  private fun messageDoc(id: String, text: String) =
      document(
          id,
          mapOf("senderId" to "u1", "text" to text, "sentAt" to timestamp, "type" to "USER"),
      )

  private fun message(id: String, text: String) = Message(id, "u1", text, sentAt, MessageType.USER)

  @Test
  fun messagesAreEmittedInOrderSkippingBrokenOnesAndEachChange() = runTest {
    every { messagesQuery.addSnapshotListener(capture(listener)) } returns registration
    val emitted = mutableListOf<List<Message>>()
    val collector =
        launch(UnconfinedTestDispatcher(testScheduler)) {
          repository.observeMessages("r1").toList(emitted)
        }

    val hi = messageDoc("m1", "Hi")
    val broken = document("m2", mapOf("text" to "no sender"))
    listener.captured.onEvent(snapshotOf(hi, broken), null)
    listener.captured.onEvent(snapshotOf(hi, broken), null) // same data: not emitted again
    listener.captured.onEvent(snapshotOf(hi, broken, messageDoc("m3", "Ok")), null)
    collector.cancelAndJoin()

    assertEquals(
        listOf(listOf(message("m1", "Hi")), listOf(message("m1", "Hi"), message("m3", "Ok"))),
        emitted,
    )
    verify { registration.remove() } // stops listening when the screen stops collecting
  }

  @Test
  fun messagesFlowFailsWithTheFirestoreError() = runTest {
    every { messagesQuery.addSnapshotListener(capture(listener)) } answers
        {
          listener.captured.onEvent(null, notFound)
          registration
        }
    try {
      repository.observeMessages("r1").first()
      fail("The flow should fail")
    } catch (e: FirebaseFirestoreException) {
      assertSame(notFound, e)
    }
    verify { registration.remove() }
  }

  @Test
  fun invalidRentalIdHasNoMessagesAndNoListener() = runTest {
    for (id in listOf("", " ", "r1/messages")) {
      assertEquals(emptyList<Message>(), repository.observeMessages(id).first())
    }
    verify(exactly = 0) { db.collection(any()) }
  }

  // ---------- observeConversations ----------

  private val rentalData =
      mapOf(
          "listingTitle" to "Camping tent",
          "ownerId" to "u1",
          "ownerName" to "Ana",
          "borrowerId" to "u2",
          "borrowerName" to "Ben",
          "lastMessage" to "Hi",
          "lastMessageAt" to timestamp,
          "status" to "ACCEPTED",
          "startDate" to "2026-10-20",
          "endDate" to "2026-10-22",
      )

  @Test
  fun conversationsComeFromTheUsersRentals() = runTest {
    every { myRentals.addSnapshotListener(capture(listener)) } answers
        {
          listener.captured.onEvent(
              snapshotOf(document("r1", rentalData), document("r9", mapOf("ownerId" to "u1"))),
              null,
          )
          registration
        }

    assertEquals(
        listOf(
            Conversation(
                "r1",
                "Camping tent",
                "u1",
                "Ana",
                "u2",
                "Ben",
                "Hi",
                sentAt,
                RentalStatus.ACCEPTED,
                LocalDate.of(2026, 10, 20),
                LocalDate.of(2026, 10, 22),
            )
        ),
        repository.observeConversations("u1").first(),
    )
    // The query does the filtering (checked for real on the emulator).
    verify { rentals.whereArrayContains("participants", "u1") }
  }

  @Test
  fun conversationsAreSortedNewestFirstWithoutAskingFirestoreToSort() = runTest {
    fun rentalAt(id: String, minutes: Long) =
        document(
            id,
            rentalData + ("lastMessageAt" to Timestamp(sentAt.epochSecond + minutes * 60, 0)),
        )
    every { myRentals.addSnapshotListener(capture(listener)) } answers
        {
          listener.captured.onEvent(
              snapshotOf(rentalAt("old", 0), rentalAt("new", 10), rentalAt("middle", 5)),
              null,
          )
          registration
        }

    assertEquals(
        listOf("new", "middle", "old"),
        repository.observeConversations("u1").first().map { it.rentalId },
    )
    // Sorting by Firestore would need a composite index on the real database.
    verify(exactly = 0) { myRentals.orderBy(any<String>(), any()) }
  }

  @Test
  fun invalidUserIdHasNoConversationsAndNoListener() = runTest {
    for (uid in listOf("", " ", "u1/x")) {
      assertEquals(emptyList<Conversation>(), repository.observeConversations(uid).first())
    }
    verify(exactly = 0) { db.collection(any()) }
  }

  // ---------- getConversation ----------

  /** A rental read with its server times estimated, as the repository must read it. */
  private fun rentalSnapshot(data: Map<String, Any?>?): DocumentSnapshot {
    val snapshot = mockk<DocumentSnapshot>()
    every { snapshot.getData(ServerTimestampBehavior.ESTIMATE) } returns data
    every { rental.get() } returns Tasks.forResult(snapshot)
    return snapshot
  }

  @Test
  fun getConversationReadsARentalWhoseLastMessageIsNotSyncedYet() = runTest {
    // A message sent offline leaves lastMessageAt pending: null unless its time is estimated.
    val snapshot = rentalSnapshot(rentalData)
    every { snapshot.data } returns rentalData + ("lastMessageAt" to null)

    assertEquals("Camping tent", repository.getConversation("r1").getOrThrow()?.listingTitle)
  }

  @Test
  fun getConversationReadsTheRental() = runTest {
    rentalSnapshot(rentalData)

    val conversation = repository.getConversation("r1").getOrThrow()

    assertEquals("Camping tent", conversation?.listingTitle)
    assertEquals(LocalDate.of(2026, 10, 20), conversation?.startDate)
    assertEquals(RentalStatus.ACCEPTED, conversation?.status)
  }

  @Test
  fun getConversationOfAMissingRentalIsNull() = runTest {
    rentalSnapshot(null)
    assertNull(repository.getConversation("r1").getOrThrow())
  }

  @Test
  fun getConversationOfABrokenRentalIsNull() = runTest {
    rentalSnapshot(rentalData - "ownerName")
    assertNull(repository.getConversation("r1").getOrThrow())
  }

  @Test
  fun getConversationWithAnInvalidIdIsNullWithoutReading() = runTest {
    for (id in listOf("", " ", "r1/messages")) {
      assertNull(repository.getConversation(id).getOrThrow())
    }
    verify(exactly = 0) { db.collection(any()) }
  }

  @Test
  fun getConversationReturnsTheFirestoreError() = runTest {
    every { rental.get() } returns Tasks.forException(notFound)
    assertSame(notFound, repository.getConversation("r1").exceptionOrNull())
  }
}
