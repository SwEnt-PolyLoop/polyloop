// Made with Claude.

package com.swent.polyloop.model.wallet

import com.google.firebase.Firebase
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot.ServerTimestampBehavior
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.functions.FirebaseFunctionsException
import com.swent.polyloop.model.firestore.FUNCTIONS_REGION
import com.swent.polyloop.model.firestore.isValidDocumentId
import com.swent.polyloop.model.firestore.refusalReason
import com.swent.polyloop.model.firestore.serverConfirmedSnapshotsAsFlow
import com.swent.polyloop.model.firestore.withFirebaseErrors
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await

/**
 * [WalletRepository] backed by Firestore: the balance at `wallets/{uid}` and the history at
 * `wallets/{uid}/transactions/{id}` (see "Firestore schema" in docs/ARCHITECTURE.md). The app only
 * reads them: Cloud Functions write them and the Security Rules refuse every client write.
 *
 * The wallet and the history are followed with snapshot listeners, which serve the local cache
 * first and while offline, so both stay readable offline (see "Offline mode" in AGENTS.md). A
 * wallet that is in the cache is emitted from it. A missing wallet document is read as 0 only once
 * the server has confirmed it: from the cache, "missing" cannot be told from an empty cache (after
 * a reinstall, or a first launch offline), so nothing is emitted until then. The same goes for an
 * empty history. That is deliberate: do not force a server read here.
 *
 * A recharge goes through the Cloud Function `rechargeWallet`, which alone changes the balance.
 *
 * @param db the Firestore instance; tests pass a mock.
 * @param functions gives the Cloud Functions client. A provider, not an instance, so that Firebase
 *   is only touched when a Function is called.
 */
class WalletRepositoryFirestore(
    private val db: FirebaseFirestore = Firebase.firestore,
    private val functions: () -> FirebaseFunctions = {
      FirebaseFunctions.getInstance(FUNCTIONS_REGION)
    },
) : WalletRepository {

  /**
   * The `requestId` of each recharge sent without a definite answer, by user and amount, so that
   * sending the same amount again reuses it and the server adds the PolyPoints once, even if the
   * first answer was lost. Kept in memory only: a recharge whose answer was lost before the app was
   * killed is not recognised afterwards.
   */
  private val pendingRequestIds = ConcurrentHashMap<Pair<String, Int>, String>()

  /**
   * An invalid [uid] (blank, or containing `/`) has no wallet, so it reads as an empty one without
   * touching Firestore, as for the other repositories. A user without a wallet document, a missing
   * or non-integer field, or a negative value also reads as 0 (see [walletFromDocument]).
   */
  override fun observeWallet(uid: String): Flow<Wallet> {
    if (!isValidDocumentId(uid)) return flowOf(Wallet())
    return walletDocument(uid)
        .serverConfirmedSnapshotsAsFlow { snapshot ->
          walletFromDocument(snapshot.getData(ServerTimestampBehavior.ESTIMATE))
        }
        .distinctUntilChanged()
  }

  /**
   * An invalid [uid] gives an empty history without touching Firestore. An empty history from the
   * cache is not emitted until the server has confirmed it, and a metadata-only change does not
   * emit the same list again. A malformed row is skipped instead of failing the list (see
   * [walletTransactionFromDocument]). The rows are not sorted: the caller does it.
   */
  override fun observeHistory(uid: String): Flow<List<WalletTransaction>> {
    if (!isValidDocumentId(uid)) return flowOf(emptyList())
    return walletDocument(uid)
        .collection(WalletFields.TRANSACTIONS)
        .serverConfirmedSnapshotsAsFlow { snapshot ->
          snapshot.documents.mapNotNull { document ->
            document.getData(ServerTimestampBehavior.ESTIMATE)?.let {
              walletTransactionFromDocument(document.id, it)
            }
          }
        }
        .distinctUntilChanged()
  }

  /**
   * Calls `rechargeWallet` with [chf] and a `requestId`, and returns the balances it answers. An
   * amount outside [WalletRepository.MIN_RECHARGE]..[WalletRepository.MAX_RECHARGE] fails with an
   * [IllegalArgumentException] without calling the server, and so does the server's
   * `invalid-argument`; its `OVERFLOW` refusal fails with an [ArithmeticException]. Any other
   * failure is passed on.
   *
   * The `requestId` is made once per recharge and reused when the same [uid] sends the same [chf]
   * again after a failure that may have reached the server (a lost connection, a timeout), so a
   * retry never adds the PolyPoints twice. It is forgotten once the server answers with the wallet
   * or refuses the recharge, so the next recharge gets a new one. An answer without a valid wallet
   * fails with an [IllegalStateException] and keeps the request id, so a retry with the same amount
   * cannot add the PolyPoints twice.
   */
  override suspend fun recharge(uid: String, chf: Int): Result<Wallet> {
    if (chf !in WalletRepository.MIN_RECHARGE..WalletRepository.MAX_RECHARGE) {
      return Result.failure(
          IllegalArgumentException(
              "A recharge must be from ${WalletRepository.MIN_RECHARGE} to ${WalletRepository.MAX_RECHARGE} CHF"
          )
      )
    }
    val key = uid to chf
    val requestId = pendingRequestIds.getOrPut(key) { UUID.randomUUID().toString() }
    val input = mapOf(AMOUNT to chf, REQUEST_ID to requestId)
    val result = withFirebaseErrors {
      val data = functions().getHttpsCallable(RECHARGE_WALLET).call(input).await().data
      // The recharge went through; an unreadable answer keeps the id, so a retry reads it again.
      walletFromAnswer(data)?.let { Result.success(it) }
          ?: Result.failure(IllegalStateException("$RECHARGE_WALLET returned no wallet"))
    }
    val error = result.exceptionOrNull()
    if (result.isSuccess || isRefusal(error)) pendingRequestIds.remove(key)
    return error?.let(::rechargeRefusal)?.let { Result.failure(it) } ?: result
  }

  /**
   * The [Wallet] in the answer of `rechargeWallet`. Callable results come back as JSON numbers,
   * decoded as Integer, Long or Double.
   *
   * @param data the answer's data, as the callable returned it.
   * @return the wallet, or null when [data] is not a map, or when one of its three balances is
   *   missing, not a whole number (a Double), negative or above [Int.MAX_VALUE].
   */
  private fun walletFromAnswer(data: Any?): Wallet? {
    val fields = data as? Map<*, *> ?: return null
    fun balance(field: String): Int? =
        (fields[field] as? Number)
            ?.takeIf { it is Int || it is Long }
            ?.toLong()
            ?.takeIf { it in 0..Int.MAX_VALUE.toLong() }
            ?.toInt()
    return Wallet(
        available = balance(WalletFields.AVAILABLE) ?: return null,
        heldAsDeposits = balance(WalletFields.HELD_AS_DEPOSITS) ?: return null,
        heldForRentals = balance(WalletFields.HELD_FOR_RENTALS) ?: return null,
    )
  }

  /** Whether [error] is the server refusing the recharge, so it was not applied. */
  private fun isRefusal(error: Throwable?): Boolean =
      (error as? FirebaseFunctionsException)?.code in REFUSAL_CODES

  /** The exception the interface promises for [error], or null to pass [error] on as it is. */
  private fun rechargeRefusal(error: Throwable): Exception? =
      when {
        (error as? FirebaseFunctionsException)?.code ==
            FirebaseFunctionsException.Code.INVALID_ARGUMENT ->
            IllegalArgumentException("The recharge was refused", error)
        refusalReason(error) == OVERFLOW ->
            ArithmeticException("The recharge would overflow the balance").apply {
              initCause(error)
            }
        else -> null
      }

  private fun walletDocument(uid: String): DocumentReference =
      db.collection(WalletFields.COLLECTION).document(uid)

  private companion object {
    const val RECHARGE_WALLET = "rechargeWallet"
    const val AMOUNT = "amount"
    const val REQUEST_ID = "requestId"

    /** The `details.reason` of a recharge refused because it would overflow the balance. */
    const val OVERFLOW = "OVERFLOW"

    /** The refusals the server sends after its checks, having written nothing. */
    val REFUSAL_CODES =
        setOf(
            FirebaseFunctionsException.Code.INVALID_ARGUMENT,
            FirebaseFunctionsException.Code.FAILED_PRECONDITION,
            FirebaseFunctionsException.Code.UNAUTHENTICATED,
            FirebaseFunctionsException.Code.PERMISSION_DENIED,
        )
  }
}
