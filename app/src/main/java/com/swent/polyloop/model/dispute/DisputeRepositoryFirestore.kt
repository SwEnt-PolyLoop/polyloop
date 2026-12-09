// Made with Claude.

package com.swent.polyloop.model.dispute

import com.google.firebase.Firebase
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore
import com.google.firebase.functions.FirebaseFunctions
import com.swent.polyloop.model.firestore.FUNCTIONS_REGION
import com.swent.polyloop.model.firestore.RENTAL_CHANGED
import com.swent.polyloop.model.firestore.callCloudFunction
import com.swent.polyloop.model.firestore.isValidDocumentId
import com.swent.polyloop.model.firestore.refusalReason
import com.swent.polyloop.model.firestore.serverConfirmedSnapshotsAsFlow
import com.swent.polyloop.model.firestore.withFirebaseErrors
import com.swent.polyloop.model.handover.RentalChangedException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

/**
 * [DisputeRepository] backed by Firestore: one document per dispute at `disputes/{rentalId}` (see
 * "Firestore schema" in docs/ARCHITECTURE.md). The app only reads it; proposals, agreements and
 * escalations go through the Cloud Functions `proposeSplit`, `acceptSplit` and `escalateDispute`,
 * the answers to the LLM proposal through `acceptLlmProposal`, `rejectLlmProposal` and
 * `retryLlmProposal`, opening one through `openDispute`, and an admin's decision through
 * `applyAdminDecision`, which act as the signed-in user and are the only writers of disputes. An
 * admin reads the disputes waiting for them through `getAdminReviews`, as they take no part in
 * those rentals and the Security Rules let only participants read them.
 *
 * @param db the Firestore database.
 * @param functions gives the Cloud Functions client. A provider, not an instance, so that Firebase
 *   is only touched when a Function is called.
 */
class DisputeRepositoryFirestore(
    private val db: FirebaseFirestore = Firebase.firestore,
    private val functions: () -> FirebaseFunctions = {
      FirebaseFunctions.getInstance(FUNCTIONS_REGION)
    },
) : DisputeRepository {

  /**
   * Follows `disputes/{rentalId}`, so a dispute the phone has read stays readable offline from the
   * cache. A missing dispute is emitted only once the server confirms it: offline, Firestore
   * answers "missing" from the cache for a dispute it never read, which Rental detail would show as
   * a deposit "released" for a rental closed by its dispute.
   *
   * An invalid [rentalId] (blank, or containing `/`) has no dispute, so it emits null without
   * touching Firestore. A document that breaks the schema closes the flow with an
   * [IllegalStateException] (see [disputeFromDocument]), like a read error. It is converted in the
   * flow, not in the snapshot listener, where a throw would not reach the collector.
   */
  override fun observeDispute(rentalId: String): Flow<Dispute?> {
    if (!isValidDocumentId(rentalId)) return flowOf(null)
    return db.collection(DisputeFields.COLLECTION)
        .document(rentalId)
        .serverConfirmedSnapshotsAsFlow { snapshot ->
          snapshot.getData(ServerTimestampBehavior.ESTIMATE)
        }
        .map { data -> data?.let { disputeFromDocument(rentalId, it) } }
        .distinctUntilChanged()
  }

  override suspend fun propose(rentalId: String, lenderPercent: Int): Result<Unit> =
      callFunction("proposeSplit", mapOf("rentalId" to rentalId, "lenderPercent" to lenderPercent))

  override suspend fun accept(rentalId: String, lenderPercent: Int): Result<Unit> =
      callFunction("acceptSplit", mapOf("rentalId" to rentalId, "lenderPercent" to lenderPercent))

  override suspend fun escalate(rentalId: String): Result<Unit> =
      callFunction("escalateDispute", mapOf("rentalId" to rentalId))

  override suspend fun openDispute(rentalId: String): Result<Unit> =
      callFunction("openDispute", mapOf("rentalId" to rentalId))

  override suspend fun acceptLlmProposal(rentalId: String, attempt: Int): Result<Unit> =
      callFunction("acceptLlmProposal", mapOf("rentalId" to rentalId, "attempt" to attempt))

  override suspend fun rejectLlmProposal(rentalId: String): Result<Unit> =
      callFunction("rejectLlmProposal", mapOf("rentalId" to rentalId))

  override suspend fun retryLlmProposal(rentalId: String): Result<Unit> =
      callFunction("retryLlmProposal", mapOf("rentalId" to rentalId))

  override suspend fun applyAdminDecision(rentalId: String, lenderPercent: Int): Result<Unit> =
      callFunction(
          "applyAdminDecision",
          mapOf("rentalId" to rentalId, "lenderPercent" to lenderPercent),
      )

  override suspend fun getAdminReviews(): Result<List<AdminReview>> = withFirebaseErrors {
    val data = functions().getHttpsCallable(GET_ADMIN_REVIEWS).call().await().data
    adminReviewsFromAnswer(data)?.let { Result.success(it) }
        ?: Result.failure(IllegalStateException("$GET_ADMIN_REVIEWS returned no list of reviews"))
  }

  /**
   * Calls the Cloud Function [name] with [data]. A refusal or a lost connection is a failure; a
   * request that lost a race fails with [ProposalChangedException], [StageChangedException] or
   * [LlmProposalChangedException] (`disputeRules.ts`), or with [RentalChangedException] when
   * `openDispute` finds the rental no longer Returned (`rentalRules.ts`), read from the refusal's
   * `details.reason`, never from its message.
   */
  private suspend fun callFunction(name: String, data: Map<String, Any>): Result<Unit> {
    val result = callCloudFunction(functions(), name, data)
    return result.exceptionOrNull()?.let(::lostRace)?.let { Result.failure(it) } ?: result
  }

  /** The exception the app expects when [error] says the request lost a race, or null. */
  private fun lostRace(error: Throwable): Exception? =
      when (refusalReason(error)) {
        PROPOSAL_CHANGED -> ProposalChangedException()
        STAGE_CHANGED -> StageChangedException()
        LLM_PROPOSAL_CHANGED -> LlmProposalChangedException()
        RENTAL_CHANGED -> RentalChangedException()
        else -> null
      }

  private companion object {
    const val GET_ADMIN_REVIEWS = "getAdminReviews"

    /** The reasons of a refusal (see [refusalReason] and `disputeRules.ts` in functions/src). */
    const val PROPOSAL_CHANGED = "PROPOSAL_CHANGED"
    const val STAGE_CHANGED = "STAGE_CHANGED"
    const val LLM_PROPOSAL_CHANGED = "LLM_PROPOSAL_CHANGED"
  }
}
