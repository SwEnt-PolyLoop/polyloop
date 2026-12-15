// Made with Claude.

package com.swent.polyloop.model.dispute

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.swent.polyloop.model.rental.RentalFields
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.utils.FirebaseEmulator
import java.time.Duration
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Runs the real [DisputeRepositoryFirestore] against the Firestore emulator (not mocks), read by a
 * participant of the rental, so the Security Rules apply. Clients cannot write disputes, so the
 * data is seeded as an admin, as Cloud Functions would. Some calls go to the real Cloud Functions
 * on the Functions emulator, to check what the SDK gives the app when a Function answers; the other
 * cases are tested in `DisputeRepositoryFirestoreTest`, with mocks. Needs `firebase
 * emulators:start`, with the Functions built (`npm run build` in functions/).
 */
@RunWith(AndroidJUnit4::class)
class DisputeRepositoryFirestoreEmulatorTest {

  private val repository = DisputeRepositoryFirestore()

  private lateinit var uid: String
  private val rentalId = "rental-${UUID.randomUUID()}"
  private val at = Instant.parse("2026-10-14T10:00:00Z")

  @Before
  fun setUp() {
    FirebaseEmulator.connect(withFunctions = true)
    runBlocking {
      uid = FirebaseEmulator.signUpVerified("dispute-${UUID.randomUUID()}@epfl.ch", PASSWORD)
    }
    // The rules read the participants of the dispute's rental; the Functions also need it DISPUTED.
    FirebaseEmulator.createDocumentAsAdmin(
        "rentals/$rentalId",
        mapOf(
            "ownerId" to "lender",
            "borrowerId" to uid,
            "participants" to listOf("lender", uid),
            RentalFields.STATUS to RentalStatus.DISPUTED.name,
        ),
    )
  }

  @After
  fun tearDown() {
    FirebaseEmulator.deleteDocumentAsAdmin("disputes/$rentalId")
    FirebaseEmulator.deleteDocumentAsAdmin("rentals/$rentalId")
    Firebase.auth.signOut()
  }

  /**
   * Seeds the dispute at [stage], direct settlement by default, with one proposal by the lender per
   * [lenderPercents]. A Function called past [escalatesAt] escalates the dispute instead of
   * answering.
   */
  private fun seedDispute(
      vararg lenderPercents: Int,
      escalatesAt: Instant = at.plusSeconds(86_400),
      agreedAt: Instant? = null,
      stage: DisputeStage = DisputeStage.SETTLE,
  ) =
      FirebaseEmulator.createDocumentAsAdmin(
          "disputes/$rentalId",
          mapOf(
              "stage" to stage.name,
              "proposals" to
                  lenderPercents.map {
                    mapOf(
                        "authorId" to "lender",
                        "lenderPercent" to it,
                        "createdAt" to Timestamp(at),
                    )
                  },
              "escalatesAt" to Timestamp(escalatesAt),
              "escalatedBy" to null,
              "agreedAt" to agreedAt?.let { Timestamp(it) },
          ),
      )

  @Test
  fun observeDisputeReadsTheStoredDisputeAndFollowsItsChanges() {
    seedDispute(70)

    runBlocking {
      withTimeout(TIMEOUT_MS) {
        // One listener for the whole test: the dispute changes while it listens.
        val disputes = Channel<Dispute?>(Channel.UNLIMITED)
        val listener = launch { repository.observeDispute(rentalId).collect { disputes.send(it) } }

        assertEquals(
            Dispute(
                rentalId = rentalId,
                stage = DisputeStage.SETTLE,
                proposals = listOf(Proposal("lender", 70, at)),
                escalatesAt = at.plusSeconds(86_400),
            ),
            disputes.receive(),
        )

        FirebaseEmulator.deleteDocumentAsAdmin("disputes/$rentalId")
        seedDispute(70, 60)
        var latest = disputes.receive()
        while (latest?.proposals?.size != 2) latest = disputes.receive()
        assertEquals(60, latest?.latestProposal?.lenderPercent)
        listener.cancel()
      }
    }
  }

  @Test
  fun observeDisputeGivesNullForARentalWithoutDispute() {
    runBlocking {
      assertNull(withTimeout(TIMEOUT_MS) { repository.observeDispute(rentalId).first() })
    }
  }

  /**
   * Seeds a dispute with the lender's 70 % that is not due to escalate, so a Function answers it,
   * at [stage], settled at [agreedAt] if given. A settled dispute's rental is CLOSED, as the
   * Functions leave it, so these tests also check that the Function reads the dispute's state
   * before the rental's: in the other order, the app would get a generic error instead of
   * [StageChangedException].
   */
  private fun seedLiveDispute(
      agreedAt: Instant? = null,
      stage: DisputeStage = DisputeStage.SETTLE,
  ) {
    seedDispute(
        70,
        escalatesAt = Instant.now().plus(Duration.ofDays(1)),
        agreedAt = agreedAt,
        stage = stage,
    )
    if (agreedAt != null) {
      FirebaseEmulator.updateDocumentAsAdmin(
          "rentals/$rentalId",
          mapOf(RentalFields.STATUS to RentalStatus.CLOSED.name),
      )
    }
  }

  @Test
  fun proposeSplitStoresTheCallersSplit() {
    seedLiveDispute()

    runBlocking {
      withTimeout(FUNCTION_TIMEOUT_MS) {
        repository.propose(rentalId, 50).getOrThrow()
        val dispute = repository.observeDispute(rentalId).first { it?.proposals?.size == 2 }
        assertEquals(uid, dispute?.latestProposal?.authorId)
        assertEquals(50, dispute?.latestProposal?.lenderPercent)
      }
    }
  }

  /**
   * The class of the failure [call] gives once the Function answered, or null on success: a refusal
   * reaches the app only as the SDK decodes it, which the mocks of `DisputeRepositoryFirestoreTest`
   * cannot show.
   */
  private fun failureOf(call: suspend () -> Result<Unit>) = runBlocking {
    withTimeout(FUNCTION_TIMEOUT_MS) { call().exceptionOrNull()?.let { it::class } }
  }

  @Test
  fun acceptingASplitThatChangedFailsWithProposalChanged() {
    seedLiveDispute()

    // The caller saw 60 %, but the latest proposal is the lender's 70 %.
    assertEquals(ProposalChangedException::class, failureOf { repository.accept(rentalId, 60) })
  }

  @Test
  fun proposeSplitOnASettledDisputeFailsWithStageChanged() {
    seedLiveDispute(agreedAt = Instant.now())

    assertEquals(StageChangedException::class, failureOf { repository.propose(rentalId, 50) })
  }

  @Test
  fun proposeSplitOnAnEscalatedDisputeFailsWithStageChanged() {
    // The other party escalated to the LLM proposal while the caller still saw direct settlement.
    seedLiveDispute(stage = DisputeStage.LLM_PROPOSAL)

    assertEquals(StageChangedException::class, failureOf { repository.propose(rentalId, 50) })
  }

  @Test
  fun acceptSplitOnASettledDisputeFailsWithStageChanged() {
    seedLiveDispute(agreedAt = Instant.now())

    assertEquals(StageChangedException::class, failureOf { repository.accept(rentalId, 70) })
  }

  @Test
  fun escalateOnASettledDisputeFailsWithStageChanged() {
    seedLiveDispute(agreedAt = Instant.now())

    assertEquals(StageChangedException::class, failureOf { repository.escalate(rentalId) })
  }

  private companion object {
    const val PASSWORD = "password123"
    const val TIMEOUT_MS = 10_000L
    /** Longer than [TIMEOUT_MS]: the Functions emulator loads the Functions on the first call. */
    const val FUNCTION_TIMEOUT_MS = 30_000L
  }
}
