// Made with Claude.

package com.swent.polyloop.ui.createlisting

import android.net.Uri
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.connectivity.ConnectivityRepository
import com.swent.polyloop.model.listing.BookedRange
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingAddresses
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingCountUnreadableException
import com.swent.polyloop.model.listing.ListingLimitReachedException
import com.swent.polyloop.model.listing.ListingRepository
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.listing.isUploadedPhoto
import com.swent.polyloop.model.location.AddressSuggestion
import com.swent.polyloop.model.location.LocationRepository
import com.swent.polyloop.ui.components.AddressFormState
import com.swent.polyloop.ui.components.AddressKind
import com.swent.polyloop.ui.components.AddressSuggester
import com.swent.polyloop.ui.components.AddressSuggestions
import com.swent.polyloop.ui.components.cutTo
import com.swent.polyloop.ui.navigation.LeaveMode
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.TimeoutException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * State of the Create listing screen: the fields as typed, plus checks that follow the rules of
 * [Listing.canPublish].
 *
 * @property pricePerDay the price per day as typed; valid when it is a whole number of PP from 1 to
 *   [Listing.MAX_AMOUNT].
 * @property itemValue the item value as typed, shown as the suggested deposit; same rule as
 *   [pricePerDay]. The price per day must not be above it.
 * @property photos the photos in the order shown and saved: `file:` URIs of photos taken, and, when
 *   editing, the URLs of photos already uploaded (see [isUploadedPhoto]). The first one is the
 *   cover, shown on Browse, My rentals and the listing rows of Profile;
 *   [CreateListingViewModel.movePhoto] reorders them.
 * @property hasAttemptedPublish true once the user pressed "Publish", so the screen can show the
 *   errors of empty fields from then on.
 * @property isPublishing true while the listing is being published; "Publish" is disabled then.
 * @property isDatePickerOpen true while the date picker for the availability window is shown.
 * @property isCameraOpen true while the in-app camera is shown; it stays open between photos so
 *   several can be taken in a row.
 * @property publishFailed true when publishing failed, or when nobody was signed in; the screen
 *   then shows a generic error text. It is reset when a new publish starts.
 * @property saveMayApplyLater true when an edit was sent but the server did not confirm it in time
 *   (e.g. the connection dropped): it stays queued on the phone and may still be saved once it is
 *   back online, so the screen says so rather than asking to start over. Reset like
 *   [publishFailed].
 * @property publishedListingId the listing's id once it is published or saved, until the screen has
 *   opened it.
 * @property isEditing true when the form edits an existing listing instead of creating one.
 * @property isLoading true while the listing being edited is loaded into the form.
 * @property loadFailed true when the listing being edited could not be loaded (or is not the
 *   signed-in user's); the screen offers to retry.
 * @property bookedRanges the accepted rentals of the listing being edited that are not over yet:
 *   its availability window must still hold them all (see [isWindowMissingBookings]).
 * @property isOffline true while the phone is offline: "Publish" is disabled then, with the offline
 *   banner. A publish already running is not cancelled; its write times out by itself.
 * @property openedFields the form's fields as the listing being edited loaded them, which
 *   [hasChanges] compares with; null for a new listing, compared with the empty form.
 * @property isCountLoading true while a new listing's form reads how many listings the user has;
 *   the screen shows a spinner instead of the form.
 * @property isAtListingLimit true when that count says the user already has
 *   [Listing.MAX_LISTINGS_PER_USER] listings: the screen shows the limit card instead of the form.
 *   False when the count could not be read, as the server checks it again on "Publish".
 * @property countFailed true when the count can never be read as it is stored (no profile, or a
 *   malformed count): "Publish" would always fail, so the screen shows an error with "Retry"
 *   instead of the form. A count that cannot be read now (offline, a timeout) shows the form.
 * @property publishRefusedAtLimit true when "Publish" failed because the user has reached
 *   [Listing.MAX_LISTINGS_PER_USER] listings meanwhile (e.g. from another phone): the screen says
 *   so instead of the generic error, and keeps the form. Reset like [publishFailed].
 * @property addressSuggestions the addresses suggested under each address field while it is typed.
 */
data class CreateListingUiState(
    val title: String = "",
    val description: String = "",
    val category: ListingCategory? = null,
    val pricePerDay: String = "",
    val itemValue: String = "",
    val availableFrom: LocalDate? = null,
    val availableTo: LocalDate? = null,
    val pickupAddress: String = "",
    val dropOffAddress: String = "",
    val photos: List<String> = emptyList(),
    val hasAttemptedPublish: Boolean = false,
    val isPublishing: Boolean = false,
    val isDatePickerOpen: Boolean = false,
    val isCameraOpen: Boolean = false,
    val publishFailed: Boolean = false,
    val saveMayApplyLater: Boolean = false,
    val publishedListingId: String? = null,
    val isEditing: Boolean = false,
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
    val bookedRanges: List<BookedRange> = emptyList(),
    override val isOffline: Boolean = false,
    val openedFields: List<Any?>? = null,
    val isCountLoading: Boolean = false,
    val isAtListingLimit: Boolean = false,
    val countFailed: Boolean = false,
    val publishRefusedAtLimit: Boolean = false,
    override val addressSuggestions: AddressSuggestions = AddressSuggestions(),
) : AddressFormState<CreateListingUiState> {
  override fun withAddress(kind: AddressKind, address: String) =
      when (kind) {
        AddressKind.PICKUP -> copy(pickupAddress = address)
        AddressKind.DROP_OFF -> copy(dropOffAddress = address)
      }

  override fun withSuggestions(suggestions: AddressSuggestions) =
      copy(addressSuggestions = suggestions)

  val isTitleBlank: Boolean
    get() = title.isBlank()

  val isDescriptionBlank: Boolean
    get() = description.isBlank()

  /**
   * True when the title is longer than [Listing.MAX_TITLE_LENGTH], which only a listing stored
   * before the limit can load: it must be shortened before it is saved.
   */
  val isTitleTooLong: Boolean
    get() = title.length > Listing.MAX_TITLE_LENGTH

  /** Like [isTitleTooLong], for [Listing.MAX_DESCRIPTION_LENGTH]. */
  val isDescriptionTooLong: Boolean
    get() = description.length > Listing.MAX_DESCRIPTION_LENGTH

  val isCategoryMissing: Boolean
    get() = category == null

  val isPickupAddressBlank: Boolean
    get() = pickupAddress.isBlank()

  val isDropOffAddressBlank: Boolean
    get() = dropOffAddress.isBlank()

  /** How many photos are still needed to reach [Listing.MIN_PHOTOS], 0 if there are enough. */
  val missingPhotos: Int
    get() = (Listing.MIN_PHOTOS - photos.size).coerceAtLeast(0)

  /** True when the photo count is from [Listing.MIN_PHOTOS] to [Listing.MAX_PHOTOS]. */
  val hasValidPhotoCount: Boolean
    get() = photos.size in Listing.MIN_PHOTOS..Listing.MAX_PHOTOS

  val canAddPhoto: Boolean
    get() = photos.size < Listing.MAX_PHOTOS

  val isPricePerDayValid: Boolean
    get() = pricePerDay.isWholeNumberAboveZero()

  val isItemValueValid: Boolean
    get() = itemValue.isWholeNumberAboveZero()

  /**
   * True when both amounts are valid and the price per day is above the item value, which
   * [Listing.canPublish] refuses. False while either amount is missing or invalid: that field shows
   * its own error then.
   */
  val isPriceAboveItemValue: Boolean
    get() = isPricePerDayValid && isItemValueValid && pricePerDay.toInt() > itemValue.toInt()

  /**
   * True when both dates are set and the window ends after it starts, so it spans at least 2 days.
   */
  val isAvailabilityValid: Boolean
    get() = availableFrom != null && availableTo != null && availableFrom.isBefore(availableTo)

  /**
   * True when the form differs from what it opened with: the empty form for a new listing, the
   * saved listing once it is loaded for editing ([openedFields]). A field typed or picked, or a
   * photo kept, added or removed, counts; leaving then asks first, since it would be lost. The
   * screen's own flags (an open picker or camera, a publish attempt or failure, loading, offline)
   * do not count, so a listing still loading, or that failed to load, leaves at once.
   */
  val hasChanges: Boolean
    get() = formFields() != (openedFields ?: EMPTY_FORM_FIELDS)

  /** This state with its current fields kept as the ones it opened with, for [hasChanges]. */
  internal fun openedAsIs(): CreateListingUiState = copy(openedFields = formFields())

  /**
   * What leaving the form does now: [LeaveMode.WAIT] while publishing, so the upload is never cut,
   * [LeaveMode.ASK] once the form has changes, and [LeaveMode.AT_ONCE] otherwise.
   */
  val leaveMode: LeaveMode
    get() =
        when {
          isPublishing -> LeaveMode.WAIT
          hasChanges -> LeaveMode.ASK
          else -> LeaveMode.AT_ONCE
        }

  /**
   * The values the user fills in, in a fixed order, for [hasChanges]. A field added to the form
   * must be added here too, or leaving would drop it without asking.
   */
  private fun formFields(): List<Any?> =
      listOf(
          title,
          description,
          category,
          pricePerDay,
          itemValue,
          availableFrom,
          availableTo,
          pickupAddress,
          dropOffAddress,
          photos,
      )

  /**
   * True when the window is set but leaves out a day of [bookedRanges]: an edit may move or shorten
   * the window, but never drop an accepted rental.
   */
  val isWindowMissingBookings: Boolean
    get() =
        availableFrom != null &&
            availableTo != null &&
            bookedRanges.any { it.start < availableFrom || it.end > availableTo }

  /**
   * True when "Publish" (or "Save", when editing) would succeed: every check passes, the phone is
   * online, nothing is already running, and a listing being edited is loaded and its window holds
   * its bookings.
   */
  val canPublish: Boolean
    get() =
        !isPublishing &&
            !isLoading &&
            !loadFailed &&
            !isOffline &&
            !isTitleBlank &&
            !isTitleTooLong &&
            !isDescriptionBlank &&
            !isDescriptionTooLong &&
            !isCategoryMissing &&
            hasValidPhotoCount &&
            isPricePerDayValid &&
            isItemValueValid &&
            !isPriceAboveItemValue &&
            isAvailabilityValid &&
            !isWindowMissingBookings &&
            !isPickupAddressBlank &&
            !isDropOffAddressBlank

  private companion object {
    val EMPTY_FORM_FIELDS = CreateListingUiState().formFields()
  }
}

/**
 * Holds the Create listing form while the user fills it in, and publishes the listing. Given a
 * [listingId], it edits that listing instead: it loads it into the form, and "Save" stores the
 * changes. A new listing's form first reads how many listings the user has, and says so instead of
 * showing the form once they have [Listing.MAX_LISTINGS_PER_USER].
 *
 * The photo files are deleted through [photoFiles] when a photo is removed, when the form is closed
 * without publishing, and after a successful publish; they are kept when publishing fails, so the
 * user can try again.
 *
 * @param listingRepository where the listing is published, or loaded and saved when editing.
 * @param authRepository where the signed-in owner is read.
 * @param connectivityRepository where the online/offline status is read; "Publish" needs a
 *   connection.
 * @param locationRepository where the addresses suggested while typing are looked up.
 * @param photoFiles deletes the photo files off the main thread, also from [onCleared]; tests pass
 *   one that records them.
 * @param listingId the listing to edit, or null to create a new one.
 * @param today today's date on the phone, for which bookings of the listing being edited are over.
 */
class CreateListingViewModel(
    private val listingRepository: ListingRepository,
    private val authRepository: AuthRepository,
    private val connectivityRepository: ConnectivityRepository,
    private val locationRepository: LocationRepository,
    private val photoFiles: PhotoFileDeleter = PhotoFileDeleter(),
    private val listingId: String? = null,
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {

  private val _uiState = MutableStateFlow(CreateListingUiState())
  val uiState: StateFlow<CreateListingUiState> = _uiState.asStateFlow()

  private val addressFields = AddressSuggester(viewModelScope, locationRepository, _uiState)

  /** True once the listing is saved: its photos are already deleted. */
  private var published = false

  /** The listing being edited, as loaded; null when creating one, or until it is loaded. */
  private var edited: Listing? = null

  init {
    if (listingId != null) load(listingId) else loadListingCount()
  }

  /**
   * Loads the listing being edited again, after it failed to load, or reads a new listing's count
   * again, after [CreateListingUiState.countFailed]. Ignored otherwise.
   */
  fun retry() {
    if (listingId != null && _uiState.value.loadFailed) load(listingId)
    if (listingId == null && _uiState.value.countFailed) loadListingCount()
  }

  /**
   * The id of the new listing this form publishes, made at the first publish attempt and kept for
   * the retries, so a second tap, or a write that was queued and lands later, never creates a
   * second listing (the repository saves at this id, which overwrites). Forgotten once published.
   */
  private var newListingId: String? = null

  init {
    viewModelScope.launch {
      connectivityRepository.isOnline.collect { online ->
        _uiState.update { it.copy(isOffline = !online) }
        if (!online) addressFields.closeAll()
        // A listing that failed to load, e.g. opened offline, loads again with the connection, and
        // so does a count that could not be read as stored (the form is not shown then).
        if (online) retry()
      }
    }
  }

  /**
   * Reads how many listings the signed-in user has, to show the limit card instead of the form once
   * they have [Listing.MAX_LISTINGS_PER_USER]. A count that cannot be read now (offline, a timeout,
   * or nobody signed in) shows the form: the server checks the count again on "Publish". One that
   * can never be read as stored (a [ListingCountUnreadableException]: no profile, or a malformed
   * count) sets [CreateListingUiState.countFailed], since "Publish" would always fail.
   */
  private fun loadListingCount() {
    val owner = authRepository.getCurrentUser()?.uid ?: return
    _uiState.update { it.copy(isCountLoading = true, countFailed = false) }
    viewModelScope.launch {
      val result = listingRepository.getListingCount(owner)
      val count = result.getOrNull()
      _uiState.update {
        it.copy(
            isCountLoading = false,
            isAtListingLimit = count != null && count >= Listing.MAX_LISTINGS_PER_USER,
            countFailed = result.exceptionOrNull() is ListingCountUnreadableException,
        )
      }
    }
  }

  /**
   * Loads the listing [id] and its exact addresses into the form. A listing that is missing, not
   * the signed-in user's, or whose addresses cannot be read sets [CreateListingUiState.loadFailed].
   * A listing with no addresses document loads empty ones, for the owner to fill in. A title or
   * description longer than today's limits loads whole: the owner chooses what to remove.
   */
  private fun load(id: String) {
    _uiState.update { it.copy(isEditing = true, isLoading = true, loadFailed = false) }
    viewModelScope.launch {
      val uid = authRepository.getCurrentUser()?.uid
      val listing = listingRepository.getListing(id).getOrNull()?.takeIf { it.ownerId == uid }
      val addresses = listing?.let {
        listingRepository
            .getAddresses(id)
            .fold(onSuccess = { it ?: ListingAddresses("", "") }, onFailure = { null })
      }
      if (listing == null || addresses == null) {
        _uiState.update { it.copy(isLoading = false, loadFailed = true) }
        return@launch
      }
      edited = listing
      _uiState.update {
        it.copy(
                title = listing.title,
                description = listing.description,
                category = listing.category,
                pricePerDay = listing.pricePerDay.toString(),
                itemValue = listing.itemValue.toString(),
                availableFrom = listing.availableFrom,
                availableTo = listing.availableTo,
                pickupAddress = addresses.pickup,
                dropOffAddress = addresses.dropOff,
                photos = listing.photoUrls,
                isLoading = false,
                bookedRanges = bookingsLeft(listing.bookedRanges, today()),
            )
            .openedAsIs()
      }
    }
  }

  /**
   * Sets the title as typed, capped at [Listing.MAX_TITLE_LENGTH] characters (see [capped]).
   *
   * @param title the field's new text.
   */
  fun onTitleChange(title: String) = _uiState.update {
    it.copy(title = capped(title, it.title, Listing.MAX_TITLE_LENGTH))
  }

  /**
   * Sets the description as typed, capped at [Listing.MAX_DESCRIPTION_LENGTH] characters (see
   * [capped]).
   *
   * @param description the field's new text.
   */
  fun onDescriptionChange(description: String) = _uiState.update {
    it.copy(description = capped(description, it.description, Listing.MAX_DESCRIPTION_LENGTH))
  }

  /**
   * The text a field keeps when it changes from [old] to [new], with a limit of [max] characters:
   * typing or pasting stops at [max]. A text already longer (a listing stored before the limit) can
   * be shortened but not lengthened, so nothing the owner wrote is cut without them seeing it.
   */
  private fun capped(new: String, old: String, max: Int): String =
      when {
        new.length <= max || new.length < old.length -> new
        old.length > max -> old
        else -> new.cutTo(max)
      }

  fun onCategoryChange(category: ListingCategory) = _uiState.update { it.copy(category = category) }

  fun onPricePerDayChange(pricePerDay: String) = _uiState.update {
    it.copy(pricePerDay = pricePerDay)
  }

  fun onItemValueChange(itemValue: String) = _uiState.update { it.copy(itemValue = itemValue) }

  fun onPickupAddressChange(pickupAddress: String) =
      addressFields.type(AddressKind.PICKUP, pickupAddress)

  fun onDropOffAddressChange(dropOffAddress: String) =
      addressFields.type(AddressKind.DROP_OFF, dropOffAddress)

  fun onSuggestionPicked(kind: AddressKind, suggestion: AddressSuggestion) =
      addressFields.pick(kind, suggestion)

  fun dismissSuggestions(kind: AddressKind) = addressFields.close(kind)

  /** Opens the date picker. */
  fun openDatePicker() = _uiState.update { it.copy(isDatePickerOpen = true) }

  /** Closes the date picker and keeps the dates already chosen. */
  fun dismissDatePicker() = _uiState.update { it.copy(isDatePickerOpen = false) }

  /**
   * Sets the availability window to [start]..[end] and closes the date picker. The bookings it must
   * hold are worked out again for today, in case the form stayed open past midnight: the picker
   * greys out the day before, so a booking under way must not still start on it.
   */
  fun selectDates(start: LocalDate, end: LocalDate) = _uiState.update {
    it.copy(
        availableFrom = start,
        availableTo = end,
        isDatePickerOpen = false,
        bookedRanges = bookingsLeft(edited?.bookedRanges.orEmpty(), today()),
    )
  }

  /**
   * Opens the in-app camera. Ignored once there are [Listing.MAX_PHOTOS] photos, and while a
   * publish is running.
   */
  fun openCamera() = _uiState.update {
    if (it.canAddPhoto && !it.isPublishing) it.copy(isCameraOpen = true) else it
  }

  /** Closes the in-app camera and keeps the photos already taken. */
  fun closeCamera() = _uiState.update { it.copy(isCameraOpen = false) }

  /**
   * Appends the photo taken at [uri] and keeps the camera open. Once there are [Listing.MAX_PHOTOS]
   * photos, or while a publish is running, the photo is not added and its file is deleted.
   *
   * @param uri the `file:` URI of the photo the camera just saved.
   */
  fun onPhotoTaken(uri: String) {
    if (_uiState.value.canAddPhoto && !_uiState.value.isPublishing)
        _uiState.update { it.copy(photos = it.photos + uri) }
    else deleteFiles(listOf(uri))
  }

  /**
   * Deletes the file prepared for a shot that failed, which was never added to the form.
   *
   * @param uri the `file:` URI the camera had prepared for the shot.
   */
  fun onCaptureFailed(uri: String) = deleteFiles(listOf(uri))

  /**
   * Removes the photo at [index] and deletes its file. Ignored when there is no photo there, and
   * while a publish is running.
   *
   * @param index the position of the photo in the photo row, starting at 0.
   */
  fun onRemovePhoto(index: Int) {
    if (_uiState.value.isPublishing) return
    val removed = _uiState.value.photos.getOrNull(index) ?: return
    _uiState.update { it.copy(photos = it.photos.filterIndexed { i, _ -> i != index }) }
    deleteFiles(listOf(removed))
  }

  /**
   * Moves the photo at [from] to [to], shifting the photos between them by one place. Ignored when
   * either position has no photo, and while a publish is running.
   *
   * @param from the photo's position in the photo row, starting at 0.
   * @param to its new position, starting at 0.
   */
  fun movePhoto(from: Int, to: Int) = _uiState.update {
    if (it.isPublishing || from !in it.photos.indices || to !in it.photos.indices) it
    else it.copy(photos = it.photos.toMutableList().apply { add(to, removeAt(from)) })
  }

  /**
   * Marks the publish attempt, so the screen shows the errors of empty fields, then saves the
   * listing if every check passes (the photos are uploaded first). The title and description are
   * trimmed. When editing, the changes are saved on the listing, which keeps its id, owner and
   * status. On success it sets the listing's id; on failure (or when the write is not confirmed in
   * time), the error, keeping the whole form; an edit not confirmed in time sets
   * [CreateListingUiState.saveMayApplyLater] instead, and a new listing refused because the user
   * reached [Listing.MAX_LISTINGS_PER_USER] listings sets
   * [CreateListingUiState.publishRefusedAtLimit] instead. Never starts while offline, and is
   * ignored while a publish is running. A retry of a new listing saves at the same id as the first
   * attempt.
   */
  fun onPublish() {
    if (_uiState.value.isPublishing) return
    val form = _uiState.value
    _uiState.update { it.copy(hasAttemptedPublish = true) }
    if (!form.canPublish) return
    val owner = authRepository.getCurrentUser()
    if (owner == null) {
      _uiState.update { it.copy(publishFailed = true) }
      return
    }
    val base = edited
    val id = base?.id ?: newListingId ?: UUID.randomUUID().toString().also { newListingId = it }
    val listing =
        Listing(
            id = id,
            ownerId = owner.uid,
            title = form.title.trim(),
            description = form.description.trim(),
            category = requireNotNull(form.category),
            photoUrls = emptyList(),
            pricePerDay = form.pricePerDay.toInt(),
            itemValue = form.itemValue.toInt(),
            availableFrom = requireNotNull(form.availableFrom),
            availableTo = requireNotNull(form.availableTo),
            // An edit keeps the listing's status; the repository never writes it anyway.
            status = base?.status ?: ListingStatus.PUBLISHED,
        )
    val addresses = ListingAddresses(form.pickupAddress, form.dropOffAddress)
    addressFields.closeAll()
    _uiState.update {
      it.copy(
          isPublishing = true,
          publishFailed = false,
          saveMayApplyLater = false,
          publishRefusedAtLimit = false,
      )
    }
    viewModelScope.launch {
      val saved =
          if (base == null) {
            listingRepository.createListing(listing, addresses, form.photos.map(Uri::parse))
          } else {
            listingRepository.updateListing(listing, addresses, form.photos).map { listing.id }
          }
      saved
          .onSuccess { savedId ->
            published = true
            newListingId = null
            deleteFiles(form.photos)
            _uiState.update { it.copy(isPublishing = false, publishedListingId = savedId) }
          }
          .onFailure { e ->
            // A new listing shows the error and is retried at the same id; an edit says it may
            // still be saved, as the queued update has nothing to retry. Discard cannot cancel
            // that update, so its fields count as saved: leaving asks only about later changes.
            val queued = base != null && e is TimeoutException
            val atLimit = e is ListingLimitReachedException
            _uiState.update {
              val failed =
                  it.copy(
                      isPublishing = false,
                      publishFailed = !queued && !atLimit,
                      saveMayApplyLater = queued,
                      publishRefusedAtLimit = atLimit,
                  )
              if (queued) failed.openedAsIs() else failed
            }
          }
    }
  }

  /** Clears the new listing's id once the screen has opened it. */
  fun onPublishedHandled() = _uiState.update { it.copy(publishedListingId = null) }

  /** The form is closed: deletes the photos still in it, unless the listing was published. */
  override fun onCleared() {
    if (!published) deleteFiles(_uiState.value.photos)
  }

  /**
   * Deletes the photo files at [uris] through [photoFiles].
   *
   * @param uris the photos to delete, as `file:` URIs or, when editing, URLs of photos already
   *   uploaded, which have no file on the phone and are skipped.
   */
  private fun deleteFiles(uris: List<String>) {
    uris.filterNot(::isUploadedPhoto).forEach(photoFiles::delete)
  }

  /** Builds the ViewModel with its dependencies (manual constructor injection). */
  class Factory(
      private val listingRepository: ListingRepository,
      private val authRepository: AuthRepository,
      private val connectivityRepository: ConnectivityRepository,
      private val locationRepository: LocationRepository,
      private val listingId: String? = null,
  ) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      require(modelClass.isAssignableFrom(CreateListingViewModel::class.java)) {
        "Unknown ViewModel class: ${modelClass.name}"
      }
      @Suppress("UNCHECKED_CAST")
      return CreateListingViewModel(
          listingRepository,
          authRepository,
          connectivityRepository,
          locationRepository,
          listingId = listingId,
      )
          as T
    }
  }
}

/**
 * A [CreateListingViewModel] held by [store], so a test can clear it with `store.clear()` like the
 * navigation does, with the given repositories and photo deleter. Only tests use it: it exists once
 * here because `androidTest` cannot see the unit tests' folder.
 *
 * @param store the store that holds the ViewModel; clearing it calls the ViewModel's `onCleared`.
 * @param listingRepository the repository the ViewModel publishes to; tests pass a fake.
 * @param authRepository the repository the ViewModel reads the owner from; tests pass a fake.
 * @param connectivityRepository the repository the ViewModel reads the network status from; tests
 *   pass a fake.
 * @param locationRepository the repository the ViewModel looks addresses up in; tests pass a fake.
 * @param fileScope where the deletions run; by default a scope on [Dispatchers.Unconfined], so a
 *   test sees them done as soon as the call returns. Tests that control the timing pass a scope on
 *   a test dispatcher.
 * @param deletePhoto how a photo file is deleted; tests pass a recorder or a fake.
 * @return the ViewModel stored in [store] (the same one if the store already holds it).
 */
@VisibleForTesting
internal fun storedCreateListingViewModel(
    store: ViewModelStore,
    listingRepository: ListingRepository,
    authRepository: AuthRepository,
    connectivityRepository: ConnectivityRepository,
    locationRepository: LocationRepository,
    fileScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
    deletePhoto: (uri: String) -> Unit = ::deletePhotoFile,
): CreateListingViewModel =
    ViewModelProvider(
        store,
        object : ViewModelProvider.Factory {
          @Suppress("UNCHECKED_CAST")
          override fun <T : ViewModel> create(modelClass: Class<T>): T =
              CreateListingViewModel(
                  listingRepository,
                  authRepository,
                  connectivityRepository,
                  locationRepository,
                  PhotoFileDeleter(deletePhoto, fileScope),
              )
                  as T
        },
    )[CreateListingViewModel::class.java]

/** Only the digits 0-9 ("007" is 7), from 1 to [Listing.MAX_AMOUNT]. */
internal fun String.isWholeNumberAboveZero(): Boolean =
    isNotEmpty() && all { it in '0'..'9' } && (toIntOrNull() ?: 0) in 1..Listing.MAX_AMOUNT

/**
 * The days of [ranges] still to come on [today]: a booking over is dropped, and one under way keeps
 * only its days from [today] on, so the window must still hold them but may start after its first
 * day (the picker cannot pick a past day).
 */
internal fun bookingsLeft(ranges: List<BookedRange>, today: LocalDate): List<BookedRange> =
    ranges.filter { it.end >= today }.map { it.copy(start = maxOf(it.start, today)) }
