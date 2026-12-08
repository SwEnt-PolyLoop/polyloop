// Made with Claude.

package com.swent.polyloop.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.chat.ChatRepository
import com.swent.polyloop.model.chat.Message
import com.swent.polyloop.model.chat.MessageType
import com.swent.polyloop.model.connectivity.ConnectivityRepository
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalRepository
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.model.wallet.Wallet
import com.swent.polyloop.model.wallet.WalletRepository
import com.swent.polyloop.ui.components.cutTo
import com.swent.polyloop.ui.components.isOfferExpired
import com.swent.polyloop.ui.components.withNowAtExpiries
import com.swent.polyloop.ui.createlisting.isWholeNumberAboveZero
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Who a message comes from, which decides where and how it is drawn. */
enum class MessageKind {
  /** Sent by the signed-in user: on the right. */
  MINE,
  /** Sent by the other person: on the left. */
  THEIRS,
  /** Written by the app, e.g. when the rental is accepted (later sprint): centred. */
  SYSTEM,
}

/** One message, ready to display. */
data class ChatMessageRow(
    val id: String,
    val text: String,
    val sentAt: Instant,
    val kind: MessageKind,
)

/**
 * The header of the chat.
 *
 * @property otherPersonName "" when the name is missing; the screen then shows a placeholder.
 * @property endDate the return date; both days are part of the rental.
 */
data class ChatHeader(
    val otherPersonName: String,
    val itemTitle: String,
    val startDate: LocalDate,
    val endDate: LocalDate,
)

/**
 * The deposit offer waiting for an answer, as seen by the signed-in user.
 *
 * @property amount the deposit offered, in PolyPoints.
 * @property previousAmount on a counteroffer, the amount the lender offered first.
 * @property isMine true when the signed-in user wrote it: they then wait, with no action.
 * @property isCounter true for the borrower's counteroffer.
 * @property expiresAt when it stops being valid.
 * @property overlappingRequests how many other requests accepting it would decline; only counted
 *   for the lender, who is the one to see them.
 * @property isExpired true once [expiresAt] has passed by the phone's clock: it can no longer be
 *   answered, even before the hourly `expireOffers` job removes it.
 */
data class ChatOffer(
    val amount: Int,
    val previousAmount: Int?,
    val isMine: Boolean,
    val isCounter: Boolean,
    val expiresAt: Instant,
    val overlappingRequests: Int,
    val isExpired: Boolean = false,
) {
  /** True when the signed-in user can answer with a counteroffer: only once, on the first offer. */
  val canCounter: Boolean
    get() = !isMine && !isCounter && !isExpired
}

/** Why the amount typed for a counteroffer cannot be sent. */
enum class CounterError {
  /** Not a whole number from 1 to the cap of one amount, `Listing.MAX_AMOUNT`. */
  NOT_IN_RANGE,
  /** More than the borrower's available balance, which the server would refuse. */
  ABOVE_BALANCE,
}

/**
 * State of the Chat screen. [messages] are oldest first (the newest is shown at the bottom).
 *
 * [errorMsg] is non-null when the chat cannot be loaded (or nobody is signed in, or the rental does
 * not exist); it is blank when there is no message to show, and the screen then shows a generic
 * text. [draft] is the text being typed: Send clears it right away, and puts it back if the message
 * could not be sent ([sendFailed]), so pressing Send again retries it.
 *
 * [offer] is the deposit offer waiting for an answer, if any. [isCountering] is true while the
 * borrower writes a counteroffer, whose amount is [counterDraft]. [availableBalance] is the
 * signed-in user's available balance, which a counteroffer cannot exceed, or null while it is
 * unknown (loading, or the wallet cannot be read); the server checks it anyway. [isAnswering] is
 * true while an answer is being sent. [offerError] is non-null when an answer failed; it is blank
 * when the failure carried no message. [isOffline] is true while the phone has no connection, which
 * disables Send and the answers, and shows the offline banner.
 *
 * [pickupDate] is the rental's first day while it is accepted, and null otherwise. [serverToday] is
 * today by the server's clock, read only for an accepted rental, and null until it is read or when
 * it is unknown (the server was not reached since the phone booted). The screen shows "Start
 * pickup" when they are the same day ([isPickupDay]). [canReviewRequest] is true for the lender of
 * a request that has no offer yet: the screen then offers to open Review request, where it is
 * answered.
 */
data class ChatUiState(
    val header: ChatHeader? = null,
    val messages: List<ChatMessageRow> = emptyList(),
    val draft: String = "",
    val sendFailed: Boolean = false,
    val isLoading: Boolean = true,
    val errorMsg: String? = null,
    val offer: ChatOffer? = null,
    val isCountering: Boolean = false,
    val counterDraft: String = "",
    val availableBalance: Int? = null,
    val isAnswering: Boolean = false,
    val offerError: String? = null,
    val isOffline: Boolean = false,
    val pickupDate: LocalDate? = null,
    val serverToday: LocalDate? = null,
    val canReviewRequest: Boolean = false,
) {
  /**
   * True on the pickup day by the server's clock, never by the phone's, whose date the user can
   * change. False while the server's day is unknown.
   */
  val isPickupDay: Boolean
    get() = pickupDate != null && pickupDate == serverToday

  /**
   * True when Send can be pressed: there is some text and the phone is online. Offline, the draft
   * is kept until the connection is back: a message queued offline would be written with the
   * server's time only once it syncs, which would also mark as read the replies received meanwhile.
   */
  val canSend: Boolean
    get() = draft.isNotBlank() && !isOffline

  /** True when the offer can be accepted, declined or countered. */
  val canAnswerOffer: Boolean
    get() = offer != null && !offer.isMine && !offer.isExpired && !isOffline && !isAnswering

  /**
   * What is wrong with the amount typed for the counteroffer, or null when it is fine or nothing
   * was typed yet. The balance is checked only once it is known.
   */
  val counterError: CounterError?
    get() =
        when {
          counterDraft.isEmpty() -> null
          !counterDraft.isWholeNumberAboveZero() -> CounterError.NOT_IN_RANGE
          availableBalance != null && counterDraft.toInt() > availableBalance ->
              CounterError.ABOVE_BALANCE
          else -> null
        }

  /** True when the counteroffer can be sent: an amount is typed and [counterError] is null. */
  val canSendCounter: Boolean
    get() =
        canAnswerOffer &&
            offer?.canCounter == true &&
            counterDraft.isNotEmpty() &&
            counterError == null
}

/**
 * The conversation of one rental: its header, the messages live, sending new ones as the signed-in
 * user, and answering the deposit offer waiting on the rental.
 *
 * @param rentalId the rental whose conversation this is.
 * @param chatRepository reads and sends the messages.
 * @param authRepository tells who the signed-in user is.
 * @param rentalRepository gives the offer and sends the answers.
 * @param connectivityRepository tells whether the phone is online.
 * @param walletRepository gives the available balance, which a counteroffer cannot exceed.
 * @param serverClock gives today by the server's clock, for Start pickup; an unknown day is read
 *   again when the phone comes back online, and online when the screen comes back to the front.
 * @param clock the current time, which tells when the offer has expired; tests pass their own.
 */
class ChatViewModel(
    private val rentalId: String,
    private val chatRepository: ChatRepository,
    private val authRepository: AuthRepository,
    private val rentalRepository: RentalRepository,
    private val connectivityRepository: ConnectivityRepository,
    private val walletRepository: WalletRepository,
    private val serverClock: ServerClock,
    private val clock: () -> Instant = Instant::now,
) : ViewModel() {

  private val _uiState = MutableStateFlow(ChatUiState())
  val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

  private var observing: Job? = null
  private var serverTodayRead: Job? = null

  // True while the Chat screen is visible: only then does it count the messages as seen.
  private var isStarted = false

  // The newest message already counted as seen, so the same messages are not saved twice.
  private var markedId: String? = null

  // Asks to check the offer's expiry again by [clock], when the screen comes back.
  private val offerRechecks = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

  init {
    // Apart from the chat job, so that retry() neither stops nor duplicates it.
    viewModelScope.launch {
      var wasOnline: Boolean? = null
      connectivityRepository.isOnline.collect { online ->
        _uiState.update { it.copy(isOffline = !online) }
        if (online) markAsRead() // what was shown offline is saved once the connection is back
        // An unknown day may be known once online.
        if (online && wasOnline == false) readServerTodayIfUnknown()
        wasOnline = online
      }
    }
    observeBalance()
    observe()
  }

  /**
   * Follows the available balance, which a counteroffer cannot exceed. A read error only makes it
   * unknown: the counteroffer can still be sent, and the server checks the balance.
   */
  private fun observeBalance() {
    val uid = authRepository.getCurrentUser()?.uid ?: return
    viewModelScope.launch {
      walletRepository
          .observeWallet(uid)
          .map<Wallet, Int?> { it.available }
          .catch { emit(null) }
          .collect { balance -> _uiState.update { it.copy(availableBalance = balance) } }
    }
  }

  /** Reads today from [serverClock] for Start pickup, unless a read is already running. */
  private fun readServerToday() {
    if (serverTodayRead?.isActive == true) return
    serverTodayRead = viewModelScope.launch {
      val today = serverClock.today()
      _uiState.update { it.copy(serverToday = today) }
    }
  }

  /**
   * Reads the server's day again when it is unknown for an accepted rental (only it has a pickup
   * date). Ignored offline: coming back online reads it.
   */
  private fun readServerTodayIfUnknown() {
    val state = _uiState.value
    if (state.pickupDate != null && state.serverToday == null && !state.isOffline) readServerToday()
  }

  /**
   * The screen is visible again (opened, or back from another screen or the background). An unknown
   * server day is read again, in case the server failed to answer while the phone was online.
   */
  fun onStarted() {
    isStarted = true
    markAsRead()
    readServerTodayIfUnknown()
    // The wait for the offer's expiry stops while the phone sleeps: check it again now.
    offerRechecks.tryEmit(Unit)
  }

  /** The screen is hidden: another screen is on top of it, or the app is in the background. */
  fun onStopped() {
    isStarted = false
  }

  /** Loads the chat again, e.g. after an error. */
  fun retry() = observe()

  /**
   * Updates the text being typed, cut to [Message.MAX_TEXT_LENGTH] characters so typing or pasting
   * stops there; typing again hides the "not sent" error.
   */
  fun onDraftChange(text: String) = _uiState.update {
    it.copy(draft = text.cutTo(Message.MAX_TEXT_LENGTH), sendFailed = false)
  }

  /**
   * Sends the text being typed; does nothing unless [ChatUiState.canSend] is true. The field is
   * cleared right away: Firestore shows the message at once but only confirms it when the server
   * answers, which may take long on a slow network, so waiting would leave the text in the field
   * and block the next message. If sending fails, the text comes back, unless the user has started
   * typing a new one.
   */
  fun send() {
    val state = _uiState.value
    if (!state.canSend) return
    val text = state.draft
    _uiState.update { it.copy(draft = "", sendFailed = false) }
    viewModelScope.launch {
      if (chatRepository.sendMessage(rentalId, text).isFailure) {
        _uiState.update { it.copy(sendFailed = true, draft = it.draft.ifBlank { text }) }
      }
    }
  }

  /** Opens the counteroffer form, empty. */
  fun startCounter() {
    if (_uiState.value.offer?.canCounter != true) return
    _uiState.update { it.copy(isCountering = true, counterDraft = "", offerError = null) }
  }

  /** Closes the counteroffer form without sending anything. */
  fun cancelCounter() = _uiState.update { it.copy(isCountering = false, offerError = null) }

  fun onCounterDraftChange(amount: String) = _uiState.update { it.copy(counterDraft = amount) }

  /** Accepts the offer; does nothing unless [ChatUiState.canAnswerOffer] is true. */
  fun acceptOffer() {
    if (_uiState.value.canAnswerOffer) answer { rentalRepository.acceptOffer(rentalId) }
  }

  /** Declines the offer; does nothing unless [ChatUiState.canAnswerOffer] is true. */
  fun declineOffer() {
    if (_uiState.value.canAnswerOffer) answer { rentalRepository.declineOffer(rentalId) }
  }

  /** Sends the counteroffer; does nothing unless [ChatUiState.canSendCounter] is true. */
  fun sendCounter() {
    val state = _uiState.value
    if (!state.canSendCounter) return
    answer { rentalRepository.counterOffer(rentalId, state.counterDraft.toInt()) }
  }

  /**
   * Sends an answer. On success the form closes, and the card follows the rental, which the Cloud
   * Function has changed. On failure the error shows and the form keeps its content.
   */
  private fun answer(call: suspend () -> Result<Unit>) {
    _uiState.update { it.copy(isAnswering = true, offerError = null) }
    viewModelScope.launch {
      call()
          .onSuccess { _uiState.update { it.copy(isAnswering = false, isCountering = false) } }
          .onFailure { e ->
            _uiState.update { it.copy(isAnswering = false, offerError = e.message ?: "") }
          }
    }
  }

  private fun observe() {
    observing?.cancel()
    _uiState.update { it.copy(isLoading = true, errorMsg = null) }
    val uid = authRepository.getCurrentUser()?.uid
    if (uid == null) {
      showError("")
      return
    }
    observing = viewModelScope.launch {
      launch { observeRental(uid) }
      val conversation =
          chatRepository.getConversation(rentalId).getOrElse {
            showError(it.message ?: "")
            return@launch
          }
      if (conversation == null) {
        showError("")
        return@launch
      }
      _uiState.update {
        it.copy(
            header =
                ChatHeader(
                    otherPersonName = conversation.otherPersonName(uid),
                    itemTitle = conversation.listingTitle,
                    startDate = conversation.startDate,
                    endDate = conversation.endDate,
                )
        )
      }
      chatRepository
          .observeMessages(rentalId)
          .map { messages -> messages.map { it.toRow(uid) } }
          .catch { e -> showError(e.message ?: "") }
          .collect { rows ->
            _uiState.update { it.copy(messages = rows, isLoading = false, errorMsg = null) }
            markAsRead()
          }
    }
  }

  /**
   * Saves that the user has seen the messages on screen, each time they change while the chat is
   * visible, so a message received meanwhile does not leave a red dot in the chat list. Nothing is
   * saved while the screen is hidden (e.g. behind Rental detail), so a message arriving then keeps
   * its dot, nor while no message is shown (still loading, or none in the cache offline).
   *
   * Nothing is saved offline either: the save would get the server's time only once the phone
   * reconnects, which would also cover messages received meanwhile and never seen; it is saved when
   * the connection comes back instead. The same newest message is saved only once, and not at all
   * when it is the user's own, since sending saves their read time with it. Launched on its own,
   * since offline the save waits up to 10 seconds and must not hold back the next messages. A
   * failure only leaves the dot, which is not worth an error on the chat: the save is tried again
   * when the screen shows again or the connection comes back, unless a newer message was saved.
   */
  private fun markAsRead() {
    val state = _uiState.value
    val newest = state.messages.lastOrNull() ?: return
    if (!isStarted || state.isOffline || newest.id == markedId) return
    markedId = newest.id
    if (newest.kind == MessageKind.MINE) return
    viewModelScope.launch {
      chatRepository.markAsRead(rentalId).onFailure { if (markedId == newest.id) markedId = null }
    }
  }

  /**
   * Follows the rental: its offer, its pickup date and whether the user can review the request.
   * Without them the conversation still works, so a read error only hides the card, the pickup and
   * the review request bar. The form closes if the offer it answers is gone or expires. Once the
   * rental is accepted, today is read from the server for Start pickup, once, so an unknown day is
   * not asked again at every change of the rental.
   */
  private suspend fun observeRental(uid: String) {
    var serverTodayAsked = false
    combine(
            rentalRepository.observeRental(rentalId).catch { emit(null) },
            rentalRepository.observeRentalsAsLender(uid).catch { emit(emptyList()) },
        ) { rental, lent ->
          rental to lent
        }
        .withNowAtExpiries(
            { (rental, _) -> listOfNotNull(rental?.offer?.expiresAt) },
            clock,
            offerRechecks,
        )
        .collect { (rentalAndLent, now) ->
          val (rental, lent) = rentalAndLent
          val offer = rental?.toChatOffer(uid, lent, now)
          _uiState.update {
            it.copy(
                offer = offer,
                isCountering = it.isCountering && offer?.canCounter == true,
                pickupDate = rental?.startDate?.takeIf { rental.status == RentalStatus.ACCEPTED },
                canReviewRequest = rental?.isUnansweredRequestOf(uid) == true,
            )
          }
          if (rental?.status == RentalStatus.ACCEPTED && !serverTodayAsked) {
            serverTodayAsked = true
            readServerToday()
          }
        }
  }

  private fun showError(message: String) = _uiState.update {
    it.copy(isLoading = false, errorMsg = message)
  }

  /** Builds the ViewModel with its dependencies (manual constructor injection). */
  class Factory(
      private val rentalId: String,
      private val chatRepository: ChatRepository,
      private val authRepository: AuthRepository,
      private val rentalRepository: RentalRepository,
      private val connectivityRepository: ConnectivityRepository,
      private val walletRepository: WalletRepository,
      private val serverClock: ServerClock,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      require(modelClass.isAssignableFrom(ChatViewModel::class.java)) {
        "Unknown ViewModel class: ${modelClass.name}"
      }
      @Suppress("UNCHECKED_CAST")
      return ChatViewModel(
          rentalId,
          chatRepository,
          authRepository,
          rentalRepository,
          connectivityRepository,
          walletRepository,
          serverClock,
      )
          as T
    }
  }

  private companion object {
    /** True if [uid] lends this rental and it is a request with no offer yet. */
    fun Rental.isUnansweredRequestOf(uid: String): Boolean =
        ownerId == uid && status == RentalStatus.REQUESTED && offer == null

    /** The offer of this rental for the user [uid], who lends the rentals [lent], at [now]. */
    fun Rental.toChatOffer(uid: String, lent: List<Rental>, now: Instant): ChatOffer? = offer?.let {
      ChatOffer(
          amount = it.amount,
          previousAmount = it.previousAmount,
          isMine = it.authorId == uid,
          isCounter = it.isCounter,
          expiresAt = it.expiresAt,
          overlappingRequests = lent.count { other -> other.isDeclinedByAccepting(this) },
          isExpired = isOfferExpired(it.expiresAt, now),
      )
    }

    fun Message.toRow(uid: String) =
        ChatMessageRow(
            id = id,
            text = text,
            sentAt = sentAt,
            kind =
                when {
                  type == MessageType.SYSTEM -> MessageKind.SYSTEM
                  senderId == uid -> MessageKind.MINE
                  else -> MessageKind.THEIRS
                },
        )
  }
}
