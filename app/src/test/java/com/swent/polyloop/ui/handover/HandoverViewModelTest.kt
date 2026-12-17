// Made with Claude.

package com.swent.polyloop.ui.handover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.DisputeStage
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.handover.FakeHandoverRepository
import com.swent.polyloop.model.handover.FakeHandoverRepository.StoredPhoto
import com.swent.polyloop.model.handover.HandoverCode
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.handover.HandoverPhoto
import com.swent.polyloop.model.handover.HandoverRepository
import com.swent.polyloop.model.handover.NotPickupDayException
import com.swent.polyloop.model.handover.PhotoSync
import com.swent.polyloop.model.handover.QueuedScan
import com.swent.polyloop.model.handover.ScanRefusedException
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.InMemoryServerClockStore
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalChangedException
import com.swent.polyloop.model.rental.RentalRepository
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HandoverViewModelTest {

  private val pickupDay = LocalDate.of(2026, 10, 6)
  private val returnDay = pickupDay.plusDays(2)

  private val rental =
      Rental(
          id = "rental1",
          listingId = "listing1",
          listingTitle = "Camping tent",
          ownerId = "owner",
          ownerName = "Mara",
          borrowerId = "borrower",
          borrowerName = "Loca",
          startDate = pickupDay,
          endDate = returnDay,
          status = RentalStatus.ACCEPTED,
          pricePerDay = 15,
          totalPrice = 45,
          pickupArea = "Ecublens",
          dropOffArea = "Renens",
          deposit = 80,
          createdAt = Instant.parse("2026-10-01T09:30:00Z"),
      )

  private val borrower = AuthUser(uid = "borrower", email = "loca@epfl.ch", name = "Loca")

  private lateinit var rentalRepository: FakeRentalRepository
  private lateinit var handoverRepository: FakeHandoverRepository
  private lateinit var disputeRepository: FakeDisputeRepository
  private lateinit var authRepository: FakeAuthRepository
  private lateinit var connectivity: FakeConnectivityRepository
  private val deleted = mutableListOf<String>()

  // The time since the phone booted, sleep included, as the ViewModel reads it.
  private var elapsed = 0L

  // The phone's boot count; changing it drops the pair the server clock saved.
  private var boot = 0

  // Also runs the server clock's reads, so they finish before each assertion.
  private val testDispatcher = UnconfinedTestDispatcher()

  /** Noon on [day] in Zurich, as the server's clock gives it. */
  private fun noonOn(day: LocalDate): Instant =
      day.atTime(12, 0).atZone(ZoneId.of("Europe/Zurich")).toInstant()

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
    rentalRepository = FakeRentalRepository(rentals = listOf(rental))
    rentalRepository.serverNow = noonOn(pickupDay)
    handoverRepository = FakeHandoverRepository(currentUid = "borrower")
    authRepository = FakeAuthRepository(signedInUser = borrower)
    disputeRepository =
        FakeDisputeRepository(
            currentUid = { authRepository.getCurrentUser()?.uid },
            clock = { Instant.parse("2026-10-08T17:00:00Z") },
        )
    connectivity = FakeConnectivityRepository()
  }

  /** The files of the photos whose adding failed, oldest first. */
  private val HandoverViewModel.failedUris: List<String>
    get() = uiState.value.failedPhotos.map { it.uri }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private fun viewModel(
      id: String = rental.id,
      repository: RentalRepository = rentalRepository,
      rentals: RentalRepository = repository,
      handover: HandoverRepository = handoverRepository,
  ) =
      HandoverViewModel(
          id,
          rentals,
          handover,
          disputeRepository,
          authRepository,
          connectivity,
          serverClock(repository),
          deletePhoto = { deleted += it },
          elapsedRealtime = { elapsed },
      )

  private fun serverClock(repository: RentalRepository) =
      ServerClock(
          repository,
          InMemoryServerClockStore(),
          // The same time since boot as the ViewModel's, so offline the clock moves on with it.
          elapsedRealtime = { elapsed },
          bootCount = { boot },
          ioDispatcher = testDispatcher,
      )

  /** [rentalRepository] with a server that cannot be reached until [reachable] returns true. */
  private fun unreachableServer(reachable: () -> Boolean = { false }) =
      object : RentalRepository by rentalRepository {
        override suspend fun serverNow(): Result<Instant> =
            if (reachable()) rentalRepository.serverNow()
            else Result.failure(IOException("offline"))
      }

  /**
   * The rentals and the server of [base], but the server answers only once [gate] completes, when
   * one is set; [reads] counts the times it is asked.
   */
  private class GatedServer(private val base: RentalRepository) : RentalRepository by base {
    var gate: CompletableDeferred<Unit>? = null
    var reads = 0

    override suspend fun serverNow(): Result<Instant> {
      reads++
      gate?.await()
      return base.serverNow()
    }
  }

  /** Stores [rental] in [status] as the only rental, on the same server's day. */
  private fun useStatus(status: RentalStatus) {
    rentalRepository =
        FakeRentalRepository(listOf(rental.copy(status = status))).apply {
          serverNow = rentalRepository.serverNow
        }
  }

  /**
   * The rentals of [base] but [observeRental] follows [live], so a test can change the status, and
   * fails while [error] is set, as a listener that breaks.
   */
  private class LiveRental(initial: Rental, base: RentalRepository) : RentalRepository by base {
    val live = MutableStateFlow<Rental?>(initial)
    val error = MutableStateFlow<Throwable?>(null)

    override fun observeRental(id: String): Flow<Rental?> =
        combine(live, error) { rental, error -> if (error != null) throw error else rental }
  }

  private fun liveRental() = LiveRental(rental, rentalRepository)

  @Test
  fun theBorrowerSeesTheItemTheLenderAndThePickupPhaseOnceLoaded() {
    val vm = viewModel()
    val state = vm.uiState.value
    assertFalse(state.isLoading)
    assertFalse(state.isLender)
    assertEquals("Camping tent", state.itemTitle)
    assertEquals("Mara", state.otherPersonName)
    assertEquals(HandoverPhase.PICKUP, state.phase)
    assertEquals(pickupDay, state.pickupDate)
    assertEquals(returnDay, state.returnDate)
    assertTrue(state.isPickupDay)
    assertEquals(80, state.deposit)
  }

  @Test
  fun theOwnerIsTheLenderAndSeesTheBorrower() {
    authRepository.signedInUser = AuthUser(uid = "owner", email = "mara@epfl.ch", name = "Mara")
    val state = viewModel().uiState.value

    assertTrue(state.isLender)
    assertEquals("Loca", state.otherPersonName)
  }

  @Test
  fun itIsThePickupDayOnlyOnTheRentalsFirstDay() {
    rentalRepository.serverNow = noonOn(pickupDay.minusDays(1))
    val dayBefore = viewModel().uiState.value
    assertFalse(dayBefore.isPickupDay)
    assertFalse(dayBefore.canAddPhoto)
    rentalRepository.serverNow = noonOn(pickupDay.plusDays(1))
    assertFalse(viewModel().uiState.value.isPickupDay)
  }

  @Test
  fun theRentalShowsWhileTheServersDayIsRead() {
    val gate = CompletableDeferred<Unit>()
    val gated =
        object : RentalRepository by rentalRepository {
          override suspend fun serverNow(): Result<Instant> {
            gate.await()
            return rentalRepository.serverNow()
          }
        }
    val vm = viewModel(repository = gated)
    val reading = vm.uiState.value
    assertFalse(reading.isLoading)
    assertEquals(HandoverPhase.PICKUP, reading.phase)
    assertTrue(reading.isReadingServerToday)
    assertNull(reading.serverToday)
    assertFalse(reading.canAddPhoto)

    gate.complete(Unit)

    val read = vm.uiState.value
    assertFalse(read.isReadingServerToday)
    assertEquals(pickupDay, read.serverToday)
    assertTrue(read.canAddPhoto)
  }

  @Test
  fun anUnknownServerDayTakesNoPhotoAndShowsNoError() {
    val vm = viewModel(repository = unreachableServer())

    val state = vm.uiState.value
    assertFalse(state.loadFailed)
    assertFalse(state.isReadingServerToday)
    assertNull(state.serverToday)
    assertFalse(state.isPickupDay)
    vm.addPhoto("file1")
    assertEquals(listOf("file1"), deleted)
    assertEquals(0, handoverRepository.addPhotoCalls)
  }

  @Test
  fun anUnknownServerDayIsReadAgainWhenThePhoneComesBackOnline() {
    connectivity.setOnline(false)
    var reachable = false
    val vm = viewModel(repository = unreachableServer { reachable })
    assertNull(vm.uiState.value.serverToday)

    reachable = true
    connectivity.setOnline(true)

    assertEquals(pickupDay, vm.uiState.value.serverToday)
    assertTrue(vm.uiState.value.canAddPhoto)
  }

  @Test
  fun aKnownServerDayIsNotReadAgainWhenThePhoneComesBackOnline() {
    viewModel()

    connectivity.setOnline(false)
    connectivity.setOnline(true)

    assertEquals(1, rentalRepository.serverNowCalls)
  }

  @Test
  fun aDayTheServerFailedToGiveOnlineIsReadAgainOnRetry() {
    var reachable = false
    val vm = viewModel(repository = unreachableServer { reachable })
    assertFalse(vm.uiState.value.isOffline)
    assertNull(vm.uiState.value.serverToday)

    reachable = true
    vm.retryServerToday()

    assertEquals(pickupDay, vm.uiState.value.serverToday)
    assertTrue(vm.uiState.value.canAddPhoto)
  }

  @Test
  fun aRetryReadsNothingWhenTheDayIsKnownOrThePhoneIsOffline() {
    viewModel().retryServerToday()
    assertEquals(1, rentalRepository.serverNowCalls)

    connectivity.setOnline(false)
    var reads = 0
    val vm =
        viewModel(
            repository =
                unreachableServer {
                  reads++
                  false
                }
        )
    vm.retryServerToday()
    assertEquals(1, reads)
  }

  @Test
  fun aRentalThatTakesNoPhotosDoesNotReadTheServersDay() {
    useStatus(RentalStatus.CLOSED)
    connectivity.setOnline(false)
    val vm = viewModel()
    connectivity.setOnline(true)
    vm.retryServerToday()

    assertNull(vm.uiState.value.phase)
    assertNull(vm.uiState.value.serverToday)
    assertEquals(0, rentalRepository.serverNowCalls)
  }

  @Test
  fun aRetryAfterAFailedReadReadsTheServersDay() {
    rentalRepository.failure = RuntimeException("offline")
    val vm = viewModel()
    assertNull(vm.uiState.value.serverToday)

    rentalRepository.failure = null
    vm.retry()

    assertEquals(pickupDay, vm.uiState.value.serverToday)
    assertTrue(vm.uiState.value.isPickupDay)
  }

  @Test
  fun theReturnCanBeDoneFromTheLastDayOn() {
    useStatus(RentalStatus.ACTIVE)
    rentalRepository.serverNow = noonOn(returnDay.minusDays(1))
    assertFalse(viewModel().uiState.value.isHandoverDay)

    rentalRepository.serverNow = noonOn(returnDay)
    assertTrue(viewModel().uiState.value.isHandoverDay)

    // Still Active the day after, before the late-fee job marks it Overdue.
    rentalRepository.serverNow = noonOn(returnDay.plusDays(1))
    assertTrue(viewModel().uiState.value.isHandoverDay)

    useStatus(RentalStatus.OVERDUE)
    rentalRepository.serverNow = noonOn(returnDay.plusDays(2))
    assertTrue(viewModel().uiState.value.isHandoverDay)
  }

  @Test
  fun anAcceptedEarlyReturnCanBeDoneBeforeTheLastDay() {
    rentalRepository =
        FakeRentalRepository(
            listOf(rental.copy(status = RentalStatus.ACTIVE, earlyReturnAccepted = true))
        )
    rentalRepository.serverNow = noonOn(returnDay.minusDays(2))

    val state = viewModel().uiState.value

    assertTrue(state.earlyReturnAccepted)
    assertTrue(state.isReturnDay)
    assertTrue(state.isHandoverDay)
    // Nor does it wait for the server's day.
    assertTrue(state.copy(serverToday = null).isHandoverDay)
    assertFalse(state.copy(serverToday = null, earlyReturnAccepted = false).isHandoverDay)
  }

  @Test
  fun theDepositHeldIsWhatTheLateFeesLeave() {
    val late = rental.copy(status = RentalStatus.OVERDUE, lateFees = 17)
    rentalRepository = FakeRentalRepository(listOf(late))
    assertEquals(63, viewModel().uiState.value.depositHeld)

    rentalRepository = FakeRentalRepository(listOf(late.copy(lateFees = 100)))
    assertEquals(0, viewModel().uiState.value.depositHeld)
  }

  // ---------- the day changing while the screen is open ----------

  @Test
  fun aScreenLeftOpenPastMidnightReadsTheNewDay() {
    rentalRepository.serverNow = noonOn(pickupDay.minusDays(1))
    val vm = viewModel()
    assertFalse(vm.uiState.value.isPickupDay)

    rentalRepository.serverNow = noonOn(pickupDay)
    testDispatcher.scheduler.advanceTimeBy(HALF_A_DAY_MS - 1)
    assertEquals(1, rentalRepository.serverNowCalls) // not before midnight
    testDispatcher.scheduler.advanceTimeBy(2)
    assertTrue(vm.uiState.value.isPickupDay)
  }

  @Test
  fun aKnownDayStaysShownButTakesNothingWhileItIsReadAgainAtMidnight() {
    val server = GatedServer(rentalRepository)
    handoverRepository.photos = photos(3)
    val vm = viewModel(repository = server)
    assertTrue(vm.uiState.value.canScan)
    val gate = CompletableDeferred<Unit>()
    server.gate = gate

    testDispatcher.scheduler.advanceTimeBy(HALF_A_DAY_MS + 1)
    assertEquals(2, server.reads) // read again at midnight
    val state = vm.uiState.value
    assertFalse(state.isReadingServerToday)
    assertEquals(pickupDay, state.serverToday)
    assertTrue(state.isDayOver)
    assertFalse(state.canAddPhoto)
    assertFalse(state.canScan)

    rentalRepository.serverNow = noonOn(pickupDay.plusDays(1))
    gate.complete(Unit)
    assertEquals(pickupDay.plusDays(1), vm.uiState.value.serverToday)
    assertFalse(vm.uiState.value.isDayOver)
  }

  @Test
  fun theLenderShowsNoCodeWhileTheDayIsReadAgainAtMidnight() {
    val server = GatedServer(rentalRepository)
    handoverRepository.photos = photos(3, takenBy = "owner")
    signInLender()
    val vm = viewModel(repository = server)
    assertTrue(vm.uiState.value.canShowCode)
    val gate = CompletableDeferred<Unit>()
    server.gate = gate

    testDispatcher.scheduler.advanceTimeBy(HALF_A_DAY_MS + 1)
    assertTrue(vm.uiState.value.isDayOver)
    assertFalse(vm.uiState.value.canShowCode)
    gate.complete(Unit)
  }

  @Test
  fun aRentalChangeDoesNotReadAnUnknownDayAgain() {
    var reads = 0
    val live = liveRental()
    val vm =
        viewModel(
            repository =
                unreachableServer {
                  reads++
                  false
                },
            rentals = live,
        )
    assertEquals(1, reads)

    live.live.value = rental.copy(lastMessage = "See you at noon")
    assertEquals(1, reads)
    assertFalse(vm.uiState.value.isReadingServerToday)
  }

  @Test
  fun aMidnightPassedWhileThePhoneSleptBlocksPhotosUntilTheNewDayIsRead() {
    val server = GatedServer(rentalRepository)
    handoverRepository.photos = photos(3)
    val vm = viewModel(repository = server)
    assertTrue(vm.uiState.value.canScan)

    // Deep sleep stops the wait for midnight, not the time since boot.
    elapsed += HALF_A_DAY_MS + 1
    val gate = CompletableDeferred<Unit>()
    server.gate = gate
    rentalRepository.serverNow = noonOn(pickupDay.plusDays(1))
    vm.retryServerToday()
    val state = vm.uiState.value
    assertTrue(state.isDayOver)
    assertEquals(pickupDay, state.serverToday)
    assertFalse(state.canAddPhoto)
    assertFalse(state.canScan)

    gate.complete(Unit)
    assertEquals(pickupDay.plusDays(1), vm.uiState.value.serverToday)
    assertFalse(vm.uiState.value.isDayOver)
  }

  @Test
  fun aMidnightPassedWhileThePhoneSleptIsWorkedOutOffline() {
    var reachable = true
    val vm = viewModel(repository = unreachableServer { reachable })

    reachable = false
    connectivity.setOnline(false)
    elapsed += HALF_A_DAY_MS + 1
    vm.retryServerToday()

    // Worked out from the last answer and the time since boot.
    assertEquals(pickupDay.plusDays(1), vm.uiState.value.serverToday)
    assertFalse(vm.uiState.value.isDayOver)
  }

  @Test
  fun aSleepBeforeMidnightDoesNotDelayTheNextRead() {
    val vm = viewModel()

    // An hour of sleep in the evening: the wait stops, the time since boot goes on.
    elapsed += HOUR_MS
    vm.retryServerToday()
    assertEquals(1, rentalRepository.serverNowCalls)

    testDispatcher.scheduler.advanceTimeBy(HALF_A_DAY_MS - HOUR_MS + 1)
    assertEquals(2, rentalRepository.serverNowCalls)
  }

  @Test
  fun aRentalThatNoLongerTakesPhotosForgetsTheDayAtMidnight() {
    val live = liveRental()
    val vm = viewModel(rentals = live)
    // Cancelled: a pickup confirmed stays on screen, so only this takes the phase away.
    live.live.value = rental.copy(status = RentalStatus.CANCELLED)

    testDispatcher.scheduler.advanceTimeBy(HALF_A_DAY_MS + 1)
    assertNull(vm.uiState.value.serverToday)
    assertEquals(1, rentalRepository.serverNowCalls)
  }

  // ---------- loading ----------

  @Test
  fun theScreenLoadsUntilTheRentalArrives() {
    val silent =
        object : RentalRepository by rentalRepository {
          override fun observeRental(id: String): Flow<Rental?> = MutableSharedFlow()
        }
    val state = viewModel(rentals = silent).uiState.value

    assertTrue(state.isLoading)
    assertFalse(state.loadFailed)
    assertNull(state.phase)
  }

  @Test
  fun aMissingRentalIsNotFoundAndNobodySignedInFails() {
    assertTrue(viewModel(id = "unknown").uiState.value.notFound)

    authRepository.signedInUser = null
    assertTrue(viewModel().uiState.value.loadFailed)
  }

  @Test
  fun aRentalMissingOfflineIsAnErrorUntilThePhoneIsBackOnline() {
    // Offline, a rental missing from the phone's cache may still exist.
    connectivity.setOnline(false)
    val vm = viewModel(id = "unknown")
    assertTrue(vm.uiState.value.loadFailed)
    assertFalse(vm.uiState.value.notFound)

    connectivity.setOnline(true)
    assertTrue(vm.uiState.value.notFound)
  }

  @Test
  fun aFailedReadIsRetriedButALoadedRentalIsNotReadAgain() {
    rentalRepository.failure = RuntimeException("offline")
    val vm = viewModel()
    assertTrue(vm.uiState.value.loadFailed)

    rentalRepository.failure = null
    vm.retry()
    assertEquals("Camping tent", vm.uiState.value.itemTitle)

    rentalRepository.failure = RuntimeException("would fail a new read")
    vm.retry()
    assertFalse(vm.uiState.value.loadFailed)
  }

  @Test
  fun aReturnOnScreenMovesOnWhenTheReturnIsScanned() {
    val active = rental.copy(status = RentalStatus.ACTIVE)
    val live = LiveRental(active, rentalRepository)
    handoverRepository.photos = photos(3) + photos(2, phase = HandoverPhase.RETURN)
    val vm = viewModel(rentals = live)
    assertEquals(HandoverPhase.RETURN, vm.uiState.value.phase)
    assertEquals(listOf(HandoverPhase.RETURN), vm.uiState.value.photos.map { it.phase }.distinct())

    live.live.value = active.copy(status = RentalStatus.RETURNED)
    assertNull(vm.uiState.value.phase)
    assertEquals(emptyList<HandoverPhoto>(), vm.uiState.value.photos)

    live.live.value = null
    assertTrue(vm.uiState.value.notFound)
  }

  // ---------- following the rental ----------

  @Test
  fun theBorrowerSeesThePickupOnceTheServerConfirmsIt() {
    handoverRepository.photos = photos(3)
    val vm = viewModel()
    assertTrue(vm.uiState.value.canScan)
    assertTrue(vm.uiState.value.canAddPhoto)

    rentalRepository.setStatus(rental.id, RentalStatus.ACTIVE)

    val state = vm.uiState.value
    assertTrue(state.isPickedUp)
    assertEquals(HandoverPhase.PICKUP, state.phase) // the screen stays on the pickup
    assertFalse(state.canScan)
    assertFalse(state.canAddPhoto) // the rules would refuse a pickup photo now
  }

  @Test
  fun theLenderSeesThePickupWithoutLeavingTheScreen() {
    handoverRepository.photos = photos(3, takenBy = "owner")
    signInLender()
    val vm = viewModel()
    assertTrue(vm.uiState.value.canShowCode)

    rentalRepository.setStatus(rental.id, RentalStatus.ACTIVE)

    assertTrue(vm.uiState.value.isPickedUp)
    assertFalse(vm.uiState.value.canShowCode)
  }

  @Test
  fun aPickupDoneStaysOnScreenAfterAReload() {
    val live = liveRental()
    val vm = viewModel(rentals = live)

    // The listener breaks, the rental is picked up meanwhile, and Retry follows it again.
    live.error.value = RuntimeException("listener broke")
    live.live.value = rental.copy(status = RentalStatus.ACTIVE)
    live.error.value = null
    vm.retry()

    assertEquals(HandoverPhase.PICKUP, vm.uiState.value.phase)
    assertTrue(vm.uiState.value.isPickedUp)
  }

  @Test
  fun aPickupDoneKeepsItsDayAtMidnightAndAfterASleep() {
    val vm = viewModel()
    rentalRepository.setStatus(rental.id, RentalStatus.ACTIVE)
    rentalRepository.serverNow = noonOn(pickupDay.plusDays(1))

    testDispatcher.scheduler.advanceTimeBy(HALF_A_DAY_MS + 1)
    elapsed += 2 * HALF_A_DAY_MS
    vm.retryServerToday() // the screen comes back after a sleep past the next midnight

    assertEquals(pickupDay, vm.uiState.value.serverToday)
    assertFalse(vm.uiState.value.isDayOver)
    assertEquals(1, rentalRepository.serverNowCalls)
  }

  @Test
  fun aLaterStatusKeepsThePickupDone() {
    val vm = viewModel()
    rentalRepository.setStatus(rental.id, RentalStatus.ACTIVE)
    rentalRepository.setStatus(rental.id, RentalStatus.DISPUTED)

    assertTrue(vm.uiState.value.isPickedUp)
    assertEquals(HandoverPhase.PICKUP, vm.uiState.value.phase)
  }

  @Test
  fun theCameraOpensAndCloses() {
    val vm = viewModel()
    assertFalse(vm.uiState.value.isCameraOpen)

    vm.openCamera()
    assertTrue(vm.uiState.value.isCameraOpen)

    vm.closeCamera()
    assertFalse(vm.uiState.value.isCameraOpen)
  }

  @Test
  fun aPhotoTakenLeavesTheCameraOpenForItsFlash() {
    val vm = viewModel()
    vm.openCamera()

    vm.addPhoto("file1")

    assertEquals(1, handoverRepository.addPhotoCalls)
    // The camera closes itself through closeCamera once the flash is over.
    assertTrue(vm.uiState.value.isCameraOpen)
  }

  @Test
  fun aLoadErrorAndARetryLeaveTheCameraOpen() {
    val live = liveRental()
    val vm = viewModel(rentals = live)
    vm.openCamera()

    live.error.value = RuntimeException("listener broke")
    assertTrue(vm.uiState.value.loadFailed)
    assertTrue(vm.uiState.value.isCameraOpen)
    live.error.value = null
    vm.retry()

    assertFalse(vm.uiState.value.loadFailed)
    assertTrue(vm.uiState.value.isCameraOpen)
  }

  @Test
  fun aMissingRentalLeavesTheCameraOpen() {
    val vm = viewModel()
    vm.openCamera()

    rentalRepository.remove(rental.id)

    assertTrue(vm.uiState.value.notFound)
    assertTrue(vm.uiState.value.isCameraOpen)
  }

  @Test
  fun aFailedPhotoIsDroppedAndItsFileDeletedOncePickedUp() {
    val vm = viewModel()
    handoverRepository.failure = RuntimeException("offline")
    vm.addPhoto("file1")
    assertEquals(listOf("file1"), vm.failedUris)

    rentalRepository.setStatus(rental.id, RentalStatus.ACTIVE)

    assertEquals(emptyList<String>(), vm.failedUris) // no retry tile left that would do nothing
    assertEquals(listOf("file1"), deleted)
  }

  @Test
  fun anUploadThatFailsAfterThePickupIsDroppedToo() {
    // The scan is allowed while a 4th photo uploads; the pickup is confirmed before it ends.
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate
    val vm = viewModel()
    vm.addPhoto("file1")
    rentalRepository.setStatus(rental.id, RentalStatus.ACTIVE)

    handoverRepository.failure = RuntimeException("refused: the rental is ACTIVE")
    gate.complete(Unit)

    assertFalse(vm.uiState.value.isUploading)
    assertEquals(emptyList<String>(), vm.failedUris)
    assertEquals(listOf("file1"), deleted)
  }

  @Test
  fun aRentalCancelledWhileOpenHasNothingLeftToHandOver() {
    val vm = viewModel()
    rentalRepository.setStatus(rental.id, RentalStatus.CANCELLED)

    assertNull(vm.uiState.value.phase)
    assertFalse(vm.uiState.value.isPickedUp)
  }

  @Test
  fun aRentalDeletedWhileOpenIsNotFound() {
    val vm = viewModel()
    rentalRepository.remove(rental.id)

    assertTrue(vm.uiState.value.notFound)
  }

  // ---------- photos ----------

  /** [count] photos of the rental in [phase] by [takenBy], one second apart. */
  private fun photos(
      count: Int,
      takenBy: String = "borrower",
      rentalId: String = rental.id,
      phase: HandoverPhase = HandoverPhase.PICKUP,
  ) =
      List(count) {
        val photo =
            HandoverPhoto(
                "$takenBy$it",
                takenBy,
                phase,
                Instant.ofEpochSecond(it.toLong()),
                "url$it",
            )
        StoredPhoto(rentalId, photo)
      }

  @Test
  fun followsMyPickupPhotosAndCountsTheOnesStillNeeded() {
    handoverRepository.photos = photos(5, takenBy = "owner") + photos(5, rentalId = "other")
    val vm = viewModel()
    assertEquals(emptyList<HandoverPhoto>(), vm.uiState.value.photos)
    assertEquals(3, vm.uiState.value.photosNeeded)

    handoverRepository.photos = photos(2)
    assertEquals(listOf("borrower0", "borrower1"), vm.uiState.value.photos.map { it.id })
    assertEquals(1, vm.uiState.value.photosNeeded)

    handoverRepository.photos = photos(HandoverPhoto.MAX_PHOTOS)
    assertEquals(0, vm.uiState.value.photosNeeded)
  }

  @Test
  fun photosThatCannotBeLoadedAreReportedAndCanBeRetried() {
    handoverRepository.failure = RuntimeException("offline")
    handoverRepository.photos = photos(2)
    val vm = viewModel()
    assertTrue(vm.uiState.value.photosFailed)
    assertEquals(3, vm.uiState.value.photosNeeded)

    handoverRepository.failure = null
    vm.retry()
    assertFalse(vm.uiState.value.photosFailed)
    assertEquals(2, vm.uiState.value.photos.size)
    assertEquals(1, vm.uiState.value.photosNeeded)
  }

  @Test
  fun noPhotosAreReadWhenTheRentalTakesNone() {
    useStatus(RentalStatus.CLOSED)
    handoverRepository.failure = RuntimeException("would be reported if read")

    assertFalse(viewModel().uiState.value.photosFailed)
  }

  // ---------- adding photos ----------

  @Test
  fun photosTakenInARowWaitTheirTurnThenAreAllAddedInOrder() {
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate
    val vm = viewModel()

    vm.addPhoto("file1")
    vm.addPhoto("file2")
    vm.addPhoto("file3")
    // One at a time: the first is being added, the others wait, and the camera can go on.
    assertEquals(1, handoverRepository.addPhotoCalls)
    assertEquals(listOf("file1", "file2", "file3"), vm.uiState.value.addingPhotos.map { it.uri })
    assertEquals(3, vm.uiState.value.photoCount)
    assertTrue(vm.uiState.value.canAddPhoto)

    gate.complete(Unit)
    assertFalse(vm.uiState.value.isUploading)
    assertEquals(
        listOf("borrower_PICKUP_0", "borrower_PICKUP_1", "borrower_PICKUP_2"),
        vm.uiState.value.photos.map { it.id },
    )
    assertEquals(listOf("file1", "file2", "file3"), deleted)
  }

  @Test
  fun aPhotoTakesTheServersTimeFromTheSavedPairWithoutAskingTheServer() {
    val vm = viewModel()
    val asked = rentalRepository.serverNowCalls
    elapsed += 5 * 60_000L

    vm.addPhoto("file1")

    assertEquals(noonOn(pickupDay).plusSeconds(5 * 60), vm.uiState.value.photos.single().takenAt)
    assertEquals(asked, rentalRepository.serverNowCalls)
  }

  @Test
  fun aPhotoWhoseTimeIsUnknownFailsWithoutBeingQueued() {
    val vm = viewModel()
    boot = 1 // no saved pair for this boot

    vm.addPhoto("file1")

    assertEquals(listOf("file1"), vm.failedUris)
    assertEquals(0, handoverRepository.addPhotoCalls)
  }

  @Test
  fun aReturnPhotoIsUploadedAsAReturnPhoto() {
    useStatus(RentalStatus.ACTIVE)
    rentalRepository.serverNow = noonOn(returnDay)
    val vm = viewModel()

    vm.addPhoto("file1")
    assertEquals(HandoverPhase.RETURN, handoverRepository.photos.single().photo.phase)
    assertEquals(1, vm.uiState.value.photos.size)
  }

  @Test
  fun aFailedUploadKeepsItsFileToTryAgain() {
    val vm = viewModel()
    handoverRepository.failure = RuntimeException("offline")

    vm.addPhoto("file1")
    assertEquals(listOf("file1"), vm.failedUris)
    assertEquals(emptyList<String>(), deleted)

    handoverRepository.failure = null
    vm.retryUpload("file1")
    assertEquals(emptyList<String>(), vm.failedUris)
    assertEquals(listOf("file1"), deleted)
    assertEquals(2, handoverRepository.addPhotoCalls)
  }

  @Test
  fun aFailedPhotoIsDeletedOnceItsDayIsOver() {
    val vm = viewModel()
    handoverRepository.failure = RuntimeException("down")
    vm.addPhoto("file1")

    rentalRepository.serverNow = noonOn(pickupDay.plusDays(1))
    testDispatcher.scheduler.advanceTimeBy(HALF_A_DAY_MS + 1)
    assertEquals(emptyList<String>(), vm.failedUris)
    assertEquals(listOf("file1"), deleted)
  }

  @Test
  fun aBrokenRentalListenerKeepsTheFailedPhotoForARetry() {
    val live = liveRental()
    val vm = viewModel(rentals = live)
    handoverRepository.failure = RuntimeException("down")
    vm.addPhoto("file1")

    live.error.value = RuntimeException("listener broke")
    assertTrue(vm.uiState.value.loadFailed)
    assertEquals(listOf("file1"), vm.failedUris)

    live.error.value = null
    handoverRepository.failure = null
    vm.retry()
    vm.retryUpload("file1")
    assertEquals(emptyList<String>(), vm.failedUris)
    assertEquals(HandoverPhase.PICKUP, handoverRepository.photos.single().photo.phase)
    assertEquals(listOf("file1"), deleted) // deleted once uploaded, never before
  }

  @Test
  fun aMissingRentalKeepsTheFailedPhotoUntilItComesBack() {
    val live = liveRental()
    val vm = viewModel(rentals = live)
    handoverRepository.failure = RuntimeException("down")
    vm.addPhoto("file1")

    live.live.value = null
    assertTrue(vm.uiState.value.notFound)
    assertEquals(listOf("file1"), vm.failedUris)

    live.live.value = rental
    handoverRepository.failure = null
    vm.retryUpload("file1")
    assertEquals(HandoverPhase.PICKUP, handoverRepository.photos.single().photo.phase)
    assertEquals(listOf("file1"), deleted)
  }

  @Test
  fun anUploadThatFailsWhileTheRentalIsMissingKeepsItsPhoto() {
    val live = liveRental()
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate
    val vm = viewModel(rentals = live)
    vm.addPhoto("file1")

    live.live.value = null
    handoverRepository.failure = RuntimeException("down")
    gate.complete(Unit)

    assertEquals(listOf("file1"), vm.failedUris)
    assertEquals(emptyList<String>(), deleted)
  }

  @Test
  fun aReloadKeepsTheUploadRunning() {
    val live = liveRental()
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate
    val vm = viewModel(rentals = live)
    vm.addPhoto("file1")

    live.error.value = RuntimeException("listener broke")
    live.error.value = null
    vm.retry()
    assertTrue(vm.uiState.value.isUploading)

    gate.complete(Unit)
    assertFalse(vm.uiState.value.isUploading)
    assertEquals(listOf("file1"), deleted)
  }

  @Test
  fun aFailedShotHasItsFileDeletedAndAddsNothing() {
    val vm = viewModel()

    vm.onCaptureFailed("file1")
    assertEquals(listOf("file1"), deleted)
    assertEquals(0, handoverRepository.addPhotoCalls)
  }

  @Test
  fun aPhotoThatFailsInTheMiddleDoesNotStopTheNextOnes() {
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate
    val failsOnFile2 =
        object : HandoverRepository by handoverRepository {
          override suspend fun addPhoto(
              rentalId: String,
              phase: HandoverPhase,
              photoUri: String,
              takenAt: Instant,
          ): Result<Unit> =
              if (photoUri == "file2") Result.failure(IOException("disk full"))
              else handoverRepository.addPhoto(rentalId, phase, photoUri, takenAt)
        }
    val vm = viewModel(handover = failsOnFile2)
    listOf("file1", "file2", "file3").forEach(vm::addPhoto)

    gate.complete(Unit)
    assertEquals(listOf("file2"), vm.failedUris)
    assertEquals(2, vm.uiState.value.photos.size)
    assertEquals(3, vm.uiState.value.photoCount) // the failed one keeps its place in the count
    assertTrue(vm.uiState.value.canAddPhoto)
    assertEquals(listOf("file1", "file3"), deleted)

    // Each failed photo is tried again on its own, after any photo still waiting.
    vm.retryUpload("file2")
    assertEquals(listOf("file2"), vm.failedUris)
    assertEquals(listOf("file1", "file3"), deleted)
  }

  @Test
  fun aWaitingPhotoIsDeletedWithoutBeingAddedOnceThePickupIsConfirmed() {
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate
    val vm = viewModel()
    vm.addPhoto("file1")
    vm.addPhoto("file2")

    rentalRepository.setStatus(rental.id, RentalStatus.ACTIVE)
    gate.complete(Unit)

    assertEquals(1, handoverRepository.addPhotoCalls) // only the one already being added
    assertFalse(vm.uiState.value.isUploading)
    assertEquals(listOf("file1", "file2"), deleted)
  }

  @Test
  fun leavingTheScreenDeletesThePhotosNotAddedYet() {
    val store = ViewModelStore()
    val factory =
        object : ViewModelProvider.Factory {
          @Suppress("UNCHECKED_CAST")
          override fun <T : ViewModel> create(modelClass: Class<T>): T = viewModel() as T
        }
    val vm = ViewModelProvider(store, factory)[HandoverViewModel::class.java]
    handoverRepository.failure = RuntimeException("offline")
    vm.addPhoto("failed")
    handoverRepository.gate = CompletableDeferred()
    vm.addPhoto("adding")
    vm.addPhoto("waiting")

    store.clear()
    // The photo being added may be copied by the queue right now: its file is left.
    assertEquals(listOf("waiting", "failed"), deleted)
  }

  @Test
  fun anAddedPhotoStaysCountedUntilTheQueuesListShowsIt() {
    val lag = 500L
    handoverRepository.photos = photos(HandoverPhoto.MAX_PHOTOS - 1)
    val lagging =
        object : HandoverRepository by handoverRepository {
          override fun observeMyPhotos(rentalId: String, phase: HandoverPhase) =
              handoverRepository.observeMyPhotos(rentalId, phase).onEach { delay(lag) }
        }
    val vm = viewModel(handover = lagging)
    testDispatcher.scheduler.advanceTimeBy(lag + 1)

    vm.addPhoto("20th") // in the queue at once, in its list only later
    assertEquals(HandoverPhoto.MAX_PHOTOS, vm.uiState.value.photoCount)
    assertFalse(vm.uiState.value.canAddPhoto)

    testDispatcher.scheduler.advanceTimeBy(lag + 1)
    assertEquals(HandoverPhoto.MAX_PHOTOS, vm.uiState.value.photos.size)
    assertFalse(vm.uiState.value.isUploading)
  }

  @Test
  fun offlineAPhotoStillGoesIntoTheUploadQueue() {
    val vm = viewModel()
    connectivity.setOnline(false)
    assertTrue(vm.uiState.value.isOffline)

    handoverRepository.failure = RuntimeException("disk full")
    vm.addPhoto("file1")
    handoverRepository.failure = null
    vm.retryUpload("file1")
    vm.addPhoto("file2")

    assertEquals(emptyList<String>(), vm.failedUris)
    assertEquals(3, handoverRepository.addPhotoCalls)
    assertEquals(2, vm.uiState.value.photos.size)
  }

  @Test
  fun waitingPhotosCountTowardThreeAndRefusedOnesAreOnlyCounted() {
    val (sent, waiting, refused) = photos(3)
    handoverRepository.photos =
        listOf(
            sent,
            waiting.copy(photo = waiting.photo.copy(sync = PhotoSync.WAITING)),
            refused.copy(photo = refused.photo.copy(sync = PhotoSync.REFUSED)),
        )
    val vm = viewModel()

    assertEquals(listOf("borrower0", "borrower1"), vm.uiState.value.photos.map { it.id })
    assertEquals(1, vm.uiState.value.photosNeeded)
    assertEquals(1, vm.uiState.value.refusedPhotos)
  }

  @Test
  fun reloadingKeepsTheOfflineState() {
    connectivity.setOnline(false)
    rentalRepository.failure = RuntimeException("down")
    val vm = viewModel()
    assertTrue(vm.uiState.value.isOffline)

    rentalRepository.failure = null
    vm.retry()
    assertEquals("Camping tent", vm.uiState.value.itemTitle)
    assertTrue(vm.uiState.value.isOffline)
  }

  @Test
  fun photosAreRefusedAndDeletedOffTheHandoverDayOrPastTwentyCountingTheOnesBeingAdded() {
    rentalRepository.serverNow = noonOn(pickupDay.plusDays(1))
    viewModel().addPhoto("late")

    rentalRepository.serverNow = noonOn(pickupDay)
    handoverRepository.photos = photos(HandoverPhoto.MAX_PHOTOS - 1)
    handoverRepository.gate = CompletableDeferred()
    val vm = viewModel()
    vm.addPhoto("20th") // being added: the 20 are reached
    assertFalse(vm.uiState.value.canAddPhoto)
    vm.addPhoto("21st")
    vm.retryUpload("20th") // nothing failed: ignored

    useStatus(RentalStatus.ACTIVE)
    viewModel().addPhoto("early") // before the return day

    assertEquals(listOf("late", "21st", "early"), deleted)
    assertEquals(1, handoverRepository.addPhotoCalls)
  }

  @Test
  fun aRentalThatTakesNoPhotosRefusesThem() {
    useStatus(RentalStatus.CLOSED)
    viewModel().addPhoto("file1")

    assertEquals(listOf("file1"), deleted)
    assertEquals(0, handoverRepository.addPhotoCalls)
  }

  // ---------- the lender's check ----------

  /** Signs in as the lender, for the repositories too. */
  private fun signInAsLender() {
    authRepository.signedInUser = AuthUser(uid = "owner", email = "lender@epfl.ch", name = "Lender")
    handoverRepository.currentUid = "owner"
  }

  /** The ViewModel of the returned rental, seen by its lender. */
  private fun lenderCheck(): HandoverViewModel {
    useStatus(RentalStatus.RETURNED)
    signInAsLender()
    return viewModel()
  }

  /** The lender's pickup and return photos, plus the borrower's return photos, never shown. */
  private fun checkPhotos() =
      photos(3, takenBy = "owner") +
          photos(4, takenBy = "owner", phase = HandoverPhase.RETURN) +
          photos(5, phase = HandoverPhase.RETURN)

  @Test
  fun onlyAReturnedRentalIsMarkedReturned() {
    useStatus(RentalStatus.RETURNED)
    assertTrue(viewModel().uiState.value.isReturned)
    useStatus(RentalStatus.CLOSED)
    assertFalse(viewModel().uiState.value.isReturned)
  }

  @Test
  fun theLenderChecksTheirPickupAndReturnPhotosOfAReturnedItem() {
    handoverRepository.photos = checkPhotos()
    val state = lenderCheck().uiState.value

    assertTrue(state.isReturnCheck)
    assertFalse(state.isLoadingPhotos)
    assertEquals(3, state.pickupPhotos.size)
    assertEquals(listOf(HandoverPhase.PICKUP), state.pickupPhotos.map { it.phase }.distinct())
    assertEquals(4, state.photos.size)
    assertEquals(listOf(HandoverPhase.RETURN), state.photos.map { it.phase }.distinct())
    assertFalse(state.canAddPhoto)
  }

  @Test
  fun theLenderMovesToTheCheckLiveOnceTheReturnIsScanned() {
    val live = LiveRental(rental.copy(status = RentalStatus.ACTIVE), rentalRepository)
    signInAsLender()
    handoverRepository.photos = checkPhotos()
    val vm = viewModel(rentals = live)
    assertFalse(vm.uiState.value.isReturnCheck)
    assertEquals(emptyList<HandoverPhoto>(), vm.uiState.value.pickupPhotos)

    live.live.value = rental.copy(status = RentalStatus.RETURNED)
    val state = vm.uiState.value
    assertTrue(state.isReturnCheck)
    assertEquals(3, state.pickupPhotos.size)
    assertEquals(4, state.photos.size)
  }

  @Test
  fun theBorrowerOfAReturnedItemOnlyWaitsAndReadsNoPhotos() {
    useStatus(RentalStatus.RETURNED)
    handoverRepository.photos = checkPhotos()
    val state = viewModel().uiState.value

    assertTrue(state.isReturned)
    assertFalse(state.isReturnCheck)
    assertFalse(state.canSendCheck)
    assertFalse(state.isLoadingPhotos)
    assertEquals(emptyList<HandoverPhoto>(), state.photos)
  }

  @Test
  fun theChecksPhotosAreLoadingUntilBothPhasesAreRead() {
    useStatus(RentalStatus.RETURNED)
    signInAsLender()
    handoverRepository.photos = checkPhotos()
    val pickup = MutableSharedFlow<List<HandoverPhoto>>(replay = 1)
    // The return photos are read at once, the pickup ones only when the test sends them.
    val slowPickup =
        object : HandoverRepository by handoverRepository {
          override fun observeMyPhotos(rentalId: String, phase: HandoverPhase) =
              if (phase == HandoverPhase.PICKUP) pickup
              else handoverRepository.observeMyPhotos(rentalId, phase)
        }
    val vm = viewModel(handover = slowPickup)
    assertTrue(vm.uiState.value.isLoadingPhotos)
    assertEquals(4, vm.uiState.value.photos.size)

    pickup.tryEmit(emptyList())
    assertFalse(vm.uiState.value.isLoadingPhotos)
  }

  @Test
  fun itemIsFineShowsItsSpinnerThenIsSent() {
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate
    val vm = lenderCheck()
    assertTrue(vm.uiState.value.canSendCheck)

    vm.answer(ReturnCheck.ITEM_FINE)
    assertEquals(ReturnCheck.ITEM_FINE, vm.uiState.value.sendingCheck)
    assertFalse(vm.uiState.value.canSendCheck)
    vm.answer(ReturnCheck.DAMAGE_FLAGGED) // ignored while the first answer is sent
    assertEquals(emptyList<Any>(), disputeRepository.disputes)

    gate.complete(Unit)
    assertNull(vm.uiState.value.sendingCheck)
    assertEquals(ReturnCheck.ITEM_FINE, vm.uiState.value.checkSent)
    assertEquals(listOf(rental.id), handoverRepository.confirmedReturns)
  }

  @Test
  fun theCheckStaysWithItsPhotosWhileItsAnswerIsSentEvenIfTheRentalMovesOn() {
    val live = LiveRental(rental.copy(status = RentalStatus.RETURNED), rentalRepository)
    signInAsLender()
    handoverRepository.photos = photos(3, takenBy = "owner")
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate
    val vm = viewModel(rentals = live)

    vm.answer(ReturnCheck.ITEM_FINE)
    live.live.value = rental.copy(status = RentalStatus.CLOSED) // before the answer's result
    assertTrue(vm.uiState.value.isReturnCheck)
    assertEquals(3, vm.uiState.value.pickupPhotos.size)

    gate.complete(Unit)
    assertTrue(vm.uiState.value.isReturnCheck)
    assertEquals(ReturnCheck.ITEM_FINE, vm.uiState.value.checkSent)
  }

  @Test
  fun aRentalReloadedWhileTheAnswerIsSentLetsNoSecondAnswerGo() {
    val live = LiveRental(rental.copy(status = RentalStatus.RETURNED), rentalRepository)
    signInAsLender()
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate
    val vm = viewModel(rentals = live)

    vm.answer(ReturnCheck.ITEM_FINE)
    live.error.value = RuntimeException("listener broke")
    assertTrue(vm.uiState.value.loadFailed)
    assertEquals(ReturnCheck.ITEM_FINE, vm.uiState.value.sendingCheck)

    live.error.value = null
    vm.retry()
    assertFalse(vm.uiState.value.canSendCheck)
    vm.answer(ReturnCheck.DAMAGE_FLAGGED) // the first answer is still being sent
    assertEquals(emptyList<Any>(), disputeRepository.disputes)

    gate.complete(Unit)
    assertEquals(ReturnCheck.ITEM_FINE, vm.uiState.value.checkSent)
  }

  @Test
  fun photosThatFailedOnTheLendersCheckAreRetriedForBothPhases() {
    handoverRepository.failure = RuntimeException("down")
    handoverRepository.photos = checkPhotos()
    val vm = lenderCheck()
    assertTrue(vm.uiState.value.photosFailed)
    assertFalse(vm.uiState.value.isLoadingPhotos)

    handoverRepository.failure = null
    vm.retry()
    assertFalse(vm.uiState.value.photosFailed)
    assertEquals(3, vm.uiState.value.pickupPhotos.size)
    assertEquals(4, vm.uiState.value.photos.size)
  }

  @Test
  fun aFailedAnswerShowsAnErrorAndAnotherCanBeSent() {
    val vm = lenderCheck()
    disputeRepository.failure = RuntimeException("down")

    vm.answer(ReturnCheck.DAMAGE_FLAGGED)
    assertNotNull(vm.uiState.value.failedCheck)
    assertNull(vm.uiState.value.checkSent)
    assertTrue(vm.uiState.value.canSendCheck)

    disputeRepository.failure = null
    vm.answer(ReturnCheck.DAMAGE_FLAGGED)
    assertNull(vm.uiState.value.failedCheck)
    assertEquals(ReturnCheck.DAMAGE_FLAGGED, vm.uiState.value.checkSent)
    assertEquals(DisputeStage.SETTLE, disputeRepository.disputes.single().stage)
  }

  @Test
  fun aFailedAnswerKeepsItsErrorWhenTheRentalIsReloaded() {
    val live = LiveRental(rental.copy(status = RentalStatus.RETURNED), rentalRepository)
    signInAsLender()
    val vm = viewModel(rentals = live)
    disputeRepository.failure = RuntimeException("down")

    vm.answer(ReturnCheck.DAMAGE_FLAGGED)
    live.live.value = rental.copy(status = RentalStatus.RETURNED, lastMessage = "Any news?")
    assertNotNull(vm.uiState.value.failedCheck)
    assertTrue(vm.uiState.value.canSendCheck)
  }

  @Test
  fun anItemFineWhoseReplyWasLostStaysOnTheCheckAndCanBeSentAgain() {
    val live = LiveRental(rental.copy(status = RentalStatus.RETURNED), rentalRepository)
    signInAsLender()
    val vm = viewModel(rentals = live)
    handoverRepository.confirmFailure = RuntimeException("reply lost")
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate

    vm.answer(ReturnCheck.ITEM_FINE)
    live.live.value = rental.copy(status = RentalStatus.CLOSED) // the server closed it
    gate.complete(Unit)
    assertNotNull(vm.uiState.value.failedCheck)
    assertTrue(vm.uiState.value.isReturnCheck)
    assertTrue(vm.uiState.value.canSendCheck)

    handoverRepository.confirmFailure = null
    vm.answer(ReturnCheck.ITEM_FINE)
    assertEquals(ReturnCheck.ITEM_FINE, vm.uiState.value.checkSent)
    assertTrue(vm.uiState.value.isReturnCheck)
  }

  @Test
  fun aFlaggedDamageThatFailedBeforeTheRentalMovedOnStaysOnTheCheckAndCanBeSentAgain() {
    val live = LiveRental(rental.copy(status = RentalStatus.RETURNED), rentalRepository)
    signInAsLender()
    val vm = viewModel(rentals = live)
    disputeRepository.failure = RuntimeException("reply lost")

    // Fails before the new status arrives, unlike Item is fine above.
    vm.answer(ReturnCheck.DAMAGE_FLAGGED)
    live.live.value = rental.copy(status = RentalStatus.DISPUTED) // the server opened it
    assertNotNull(vm.uiState.value.failedCheck)
    assertTrue(vm.uiState.value.isReturnCheck)
    assertTrue(vm.uiState.value.canSendCheck)

    disputeRepository.failure = null
    vm.answer(ReturnCheck.DAMAGE_FLAGGED)
    assertEquals(ReturnCheck.DAMAGE_FLAGGED, vm.uiState.value.checkSent)
  }

  @Test
  fun noAnswerIsSentOfflineByTheBorrowerOrTwice() {
    useStatus(RentalStatus.RETURNED)
    viewModel().answer(ReturnCheck.ITEM_FINE) // the borrower

    val vm = lenderCheck()
    connectivity.setOnline(false)
    vm.answer(ReturnCheck.ITEM_FINE)
    assertEquals(emptyList<String>(), handoverRepository.confirmedReturns)

    connectivity.setOnline(true)
    vm.answer(ReturnCheck.ITEM_FINE)
    vm.answer(ReturnCheck.DAMAGE_FLAGGED) // already answered
    assertEquals(listOf(rental.id), handoverRepository.confirmedReturns)
    assertEquals(emptyList<Any>(), disputeRepository.disputes)
  }

  /** Arms [answer] then slides it, as the lender does on the check. */
  private fun HandoverViewModel.answer(answer: ReturnCheck) {
    armCheck(answer)
    sendCheck()
  }

  @Test
  fun anArmedAnswerIsNotSentAndTappingTheOtherArmsItInstead() {
    val vm = lenderCheck()

    vm.armCheck(ReturnCheck.ITEM_FINE)
    assertEquals(ReturnCheck.ITEM_FINE, vm.uiState.value.armedCheck)
    vm.armCheck(ReturnCheck.DAMAGE_FLAGGED)
    assertEquals(ReturnCheck.DAMAGE_FLAGGED, vm.uiState.value.armedCheck)
    vm.disarmCheck()
    vm.sendCheck() // nothing armed any more
    assertNull(vm.uiState.value.armedCheck)
    assertEquals(emptyList<String>(), handoverRepository.confirmedReturns)
    assertEquals(emptyList<Any>(), disputeRepository.disputes)
  }

  @Test
  fun anAnswerNotSentIsArmedAgainAndKeepsItsErrorUntilTheNextSend() {
    val vm = lenderCheck()
    handoverRepository.confirmFailure = IOException("connection dropped")

    vm.answer(ReturnCheck.ITEM_FINE)
    val failed = FailedCheck(ReturnCheck.ITEM_FINE, CheckError.NOT_SENT)
    assertEquals(failed, vm.uiState.value.failedCheck)
    assertEquals(ReturnCheck.ITEM_FINE, vm.uiState.value.armedCheck)
    vm.disarmCheck()
    vm.armCheck(ReturnCheck.DAMAGE_FLAGGED)
    assertEquals(failed, vm.uiState.value.failedCheck)

    vm.sendCheck()
    assertNull(vm.uiState.value.failedCheck)
    assertEquals(ReturnCheck.DAMAGE_FLAGGED, vm.uiState.value.checkSent)
  }

  @Test
  fun anAnswerRefusedAsTheRentalChangedCountsTheOtherAsSentAndLetsNoAnswerGo() {
    for (answer in ReturnCheck.entries) {
      val vm = lenderCheck()
      handoverRepository.confirmFailure = RentalChangedException()
      disputeRepository.failure = RentalChangedException()

      vm.answer(answer)
      val state = vm.uiState.value
      assertEquals(FailedCheck(answer, CheckError.RENTAL_CHANGED), state.failedCheck)
      // Only the other answer can have moved the rental on from Returned.
      assertEquals(answer.other, state.checkSent)
      assertNull(state.armedCheck)
      assertTrue(state.isReturnCheck)
      assertFalse(state.canSendCheck)
      vm.armCheck(ReturnCheck.ITEM_FINE)
      assertNull(vm.uiState.value.armedCheck)
    }
  }

  @Test
  fun theArmedAnswerIsDisarmedOfflineAndStaysDisarmedOnceOnline() {
    val vm = lenderCheck()
    vm.armCheck(ReturnCheck.ITEM_FINE)

    connectivity.setOnline(false)
    assertNull(vm.uiState.value.armedCheck)
    vm.armCheck(ReturnCheck.ITEM_FINE)
    assertNull(vm.uiState.value.armedCheck)
    connectivity.setOnline(true)
    assertNull(vm.uiState.value.armedCheck)
  }

  @Test
  fun anAnswerNotSentIsNotArmedAgainOnceOffline() {
    val vm = lenderCheck()
    handoverRepository.confirmFailure = IOException("connection dropped")
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate

    vm.answer(ReturnCheck.ITEM_FINE)
    connectivity.setOnline(false)
    gate.complete(Unit)
    assertNull(vm.uiState.value.armedCheck)
    assertEquals(CheckError.NOT_SENT, vm.uiState.value.failedCheck?.error)
  }

  @Test
  fun theArmedAnswerIsDisarmedWhenTheRentalMovesOnElsewhere() {
    val live = LiveRental(rental.copy(status = RentalStatus.RETURNED), rentalRepository)
    signInAsLender()
    val vm = viewModel(rentals = live)
    vm.armCheck(ReturnCheck.DAMAGE_FLAGGED)

    live.live.value = rental.copy(status = RentalStatus.CLOSED) // answered on another phone
    assertNull(vm.uiState.value.armedCheck)
    assertFalse(vm.uiState.value.isReturnCheck)
  }

  @Test
  fun theArmedAnswerStaysArmedWhenTheRentalIsShownAgain() {
    val returned = rental.copy(status = RentalStatus.RETURNED)
    val live = LiveRental(returned, rentalRepository)
    signInAsLender()
    val vm = viewModel(rentals = live)
    vm.armCheck(ReturnCheck.DAMAGE_FLAGGED)

    live.live.value = returned.copy(lastMessage = "See you") // a chat message re-emits the rental
    assertEquals(ReturnCheck.DAMAGE_FLAGGED, vm.uiState.value.armedCheck)
  }

  // ---------- factory ----------

  private fun factory() =
      HandoverViewModel.Factory(
          rental.id,
          rentalRepository,
          handoverRepository,
          disputeRepository,
          authRepository,
          connectivity,
          serverClock(rentalRepository),
      )

  // ---------- the QR code ----------

  /** Signs in the lender, who shows the code at pickup. */
  private fun signInLender() {
    authRepository.signedInUser = AuthUser(uid = "owner", email = "mara@epfl.ch", name = "Mara")
    handoverRepository.currentUid = "owner"
  }

  @Test
  fun theLenderShowsTheCodeOnceTheyHaveThreePhotos() {
    signInLender()
    handoverRepository.photos = photos(2, takenBy = "owner")
    val vm = viewModel()
    val state = vm.uiState.value
    assertTrue(state.showsCode)
    assertEquals("secret-code", state.code)
    assertNull(state.codeFingerprint)
    assertFalse(state.canShowCode) // 2 photos only
    assertFalse(state.canScan)

    handoverRepository.photos = photos(3, takenBy = "owner")
    assertTrue(vm.uiState.value.canShowCode)
    assertFalse(vm.uiState.value.canScan) // the lender never scans at pickup
  }

  @Test
  fun theBorrowerScansOnceTheyHaveThreePhotos() {
    handoverRepository.photos = photos(2)
    val vm = viewModel()
    val state = vm.uiState.value
    assertFalse(state.showsCode)
    assertNull(state.code) // the borrower never gets the code itself
    assertEquals(HandoverCode.fingerprint("secret-code"), state.codeFingerprint)
    assertFalse(state.canScan)

    handoverRepository.photos = photos(3)
    assertTrue(vm.uiState.value.canScan)
    assertFalse(vm.uiState.value.canShowCode)
  }

  @Test
  fun theLendersPhotosDoNotCountForTheBorrower() {
    handoverRepository.photos = photos(3, takenBy = "owner")
    assertFalse(viewModel().uiState.value.canScan)
  }

  @Test
  fun neitherTheCodeNorTheScanAreAvailableOffThePickupDay() {
    handoverRepository.photos = photos(3) + photos(3, takenBy = "owner")
    for (day in listOf(pickupDay.minusDays(1), pickupDay.plusDays(1))) {
      rentalRepository.serverNow = noonOn(day)
      assertFalse(viewModel().uiState.value.canScan)
      signInLender()
      assertFalse(viewModel().uiState.value.canShowCode)
      authRepository.signedInUser = borrower
      handoverRepository.currentUid = "borrower"
    }
  }

  @Test
  fun offlineTheCodeStaysShownAndTheScanStaysEnabled() {
    handoverRepository.photos = photos(3) + photos(3, takenBy = "owner")
    val borrowerVm = viewModel()
    signInLender()
    val lenderVm = viewModel()

    connectivity.setOnline(false)
    assertTrue(borrowerVm.uiState.value.canScan)
    assertTrue(lenderVm.uiState.value.canShowCode)
  }

  @Test
  fun aCodeNotMadeYetIsReportedLikeAFailure() {
    handoverRepository.code = null
    handoverRepository.photos = photos(3) + photos(3, takenBy = "owner")
    val borrowerState = viewModel().uiState.value
    assertNull(borrowerState.codeFingerprint)
    assertTrue(borrowerState.codeFailed)
    assertFalse(borrowerState.canScan)

    signInLender()
    val lenderState = viewModel().uiState.value
    assertNull(lenderState.code)
    assertTrue(lenderState.codeFailed)
    assertFalse(lenderState.canShowCode)
  }

  @Test
  fun retryReadsACodeMadeSince() {
    handoverRepository.code = null
    handoverRepository.photos = photos(3, takenBy = "owner")
    signInLender()
    val vm = viewModel()

    handoverRepository.code = "made-since"
    vm.retry()

    assertEquals("made-since", vm.uiState.value.code)
    assertFalse(vm.uiState.value.codeFailed)
    assertTrue(vm.uiState.value.canShowCode)
  }

  @Test
  fun aCodeThatFailedIsReadAgainWhenBackOnline() {
    // Offline with no copy on the phone: the read fails.
    connectivity.setOnline(false)
    handoverRepository.codeFailure = RuntimeException("no copy offline")
    handoverRepository.photos = photos(3)
    val vm = viewModel()
    assertTrue(vm.uiState.value.codeFailed)

    handoverRepository.codeFailure = null
    connectivity.setOnline(true)

    assertFalse(vm.uiState.value.codeFailed)
    assertEquals(HandoverCode.fingerprint("secret-code"), vm.uiState.value.codeFingerprint)
    assertTrue(vm.uiState.value.canScan)
  }

  @Test
  fun theLendersCodeIsReadAgainWhenBackOnline() {
    connectivity.setOnline(false)
    handoverRepository.codeFailure = RuntimeException("no copy offline")
    handoverRepository.photos = photos(3, takenBy = "owner")
    signInLender()
    val vm = viewModel()
    assertTrue(vm.uiState.value.codeFailed)

    handoverRepository.codeFailure = null
    connectivity.setOnline(true)

    assertEquals("secret-code", vm.uiState.value.code)
    assertTrue(vm.uiState.value.canShowCode)
  }

  @Test
  fun aCodeAlreadyReadIsNotReadAgainWhenBackOnline() {
    handoverRepository.photos = photos(3, takenBy = "owner")
    signInLender()
    val vm = viewModel()
    handoverRepository.code = "changed-since"

    connectivity.setOnline(false)
    connectivity.setOnline(true)

    assertEquals("secret-code", vm.uiState.value.code)
  }

  @Test
  fun goingOfflineDoesNotReadTheCodeAgain() {
    handoverRepository.codeFailure = RuntimeException("down")
    handoverRepository.photos = photos(3)
    val vm = viewModel()
    handoverRepository.codeFailure = null

    connectivity.setOnline(false)

    assertTrue(vm.uiState.value.codeFailed)
  }

  @Test
  fun aCodeThatCannotBeReadIsReportedAndCanBeRetried() {
    handoverRepository.codeFailure = RuntimeException("down")
    handoverRepository.photos = photos(3)
    val vm = viewModel()
    assertTrue(vm.uiState.value.codeFailed)
    assertFalse(vm.uiState.value.canScan)

    handoverRepository.codeFailure = null
    vm.retry()
    assertFalse(vm.uiState.value.codeFailed)
    assertTrue(vm.uiState.value.canScan)
  }

  @Test
  fun retryReadsAgainBothThePhotosAndTheCodeWhenBothFailed() {
    handoverRepository.failure = RuntimeException("photos down")
    handoverRepository.codeFailure = RuntimeException("code down")
    handoverRepository.photos = photos(3)
    val vm = viewModel()
    assertTrue(vm.uiState.value.photosFailed)
    assertTrue(vm.uiState.value.codeFailed)

    handoverRepository.failure = null
    handoverRepository.codeFailure = null
    vm.retry()
    assertFalse(vm.uiState.value.photosFailed)
    assertFalse(vm.uiState.value.codeFailed)
    assertTrue(vm.uiState.value.canScan)
  }

  @Test
  fun aCodeStillReadForThePickupDoesNotLandOnceTheRentalIsCancelled() {
    val lateFingerprint = CompletableDeferred<Unit>()
    val handover =
        object : HandoverRepository by handoverRepository {
          override suspend fun getCodeFingerprint(
              rentalId: String,
              phase: HandoverPhase,
          ): Result<String?> {
            lateFingerprint.await()
            return Result.failure(IOException("late"))
          }
        }
    val live = liveRental()
    val vm = viewModel(rentals = live, handover = handover)

    live.live.value = rental.copy(status = RentalStatus.CANCELLED)
    assertNull(vm.uiState.value.phase)

    lateFingerprint.complete(Unit)
    assertFalse(vm.uiState.value.codeFailed)
  }

  @Test
  fun aLoadedCodeIsNotReadAgainOnRetry() {
    handoverRepository.failure = RuntimeException("photos down")
    val vm = viewModel()
    handoverRepository.codeFailure = RuntimeException("would be reported if read again")
    vm.retry()
    assertFalse(vm.uiState.value.codeFailed)
  }

  @Test
  fun noCodeIsReadWhenTheRentalTakesNone() {
    rentalRepository = FakeRentalRepository(listOf(rental.copy(status = RentalStatus.CLOSED)))
    handoverRepository.codeFailure = RuntimeException("would be reported if read")
    val state = viewModel().uiState.value

    assertFalse(state.codeFailed)
    assertFalse(state.showsCode)
    assertFalse(state.canScan)
  }

  // ---------- the return code ----------

  /**
   * The handover of [handoverRepository], recording the phase of each code read and each scan sent.
   */
  private class PhaseRecorder(private val base: HandoverRepository) : HandoverRepository by base {
    val codePhases = mutableListOf<HandoverPhase>()
    val scanPhases = mutableListOf<HandoverPhase>()

    override suspend fun getCodeToShow(rentalId: String, phase: HandoverPhase): Result<String?> {
      codePhases += phase
      return base.getCodeToShow(rentalId, phase)
    }

    override suspend fun getCodeFingerprint(
        rentalId: String,
        phase: HandoverPhase,
    ): Result<String?> {
      codePhases += phase
      return base.getCodeFingerprint(rentalId, phase)
    }

    override suspend fun confirmScan(
        rentalId: String,
        phase: HandoverPhase,
        code: String,
        scannedAt: Instant?,
    ): Result<Unit> {
      scanPhases += phase
      return base.confirmScan(rentalId, phase, code, scannedAt)
    }
  }

  /** Stores the rental in [status] with the server's clock at noon on [day]. */
  private fun atReturn(status: RentalStatus = RentalStatus.ACTIVE, day: LocalDate = returnDay) {
    useStatus(status)
    rentalRepository.serverNow = noonOn(day)
  }

  @Test
  fun theBorrowerShowsTheReturnCodeFromTheReturnDayOnLateIncluded() {
    handoverRepository.photos = photos(3, phase = HandoverPhase.RETURN)
    for ((day, status, expected) in
        listOf(
            Triple(returnDay.minusDays(1), RentalStatus.ACTIVE, false),
            Triple(returnDay, RentalStatus.ACTIVE, true),
            Triple(returnDay.plusDays(1), RentalStatus.OVERDUE, true),
        )) {
      atReturn(status, day)
      val handover = PhaseRecorder(handoverRepository)
      val state = viewModel(handover = handover).uiState.value

      assertEquals(listOf(HandoverPhase.RETURN), handover.codePhases)
      assertTrue(state.showsCode)
      assertEquals("secret-code", state.code)
      assertEquals(expected, state.canShowCode)
    }
  }

  @Test
  fun theBorrowerNeedsThreeReturnPhotosToShowTheCode() {
    atReturn()
    // Pickup photos do not count at return.
    handoverRepository.photos = photos(3) + photos(2, phase = HandoverPhase.RETURN)
    val vm = viewModel()
    assertFalse(vm.uiState.value.canShowCode)

    handoverRepository.photos = photos(3, phase = HandoverPhase.RETURN)
    assertTrue(vm.uiState.value.canShowCode)
  }

  @Test
  fun aReturnCodeThatCannotBeReadIsReported() {
    atReturn()
    handoverRepository.codeFailure = RuntimeException("down")
    handoverRepository.photos = photos(3, phase = HandoverPhase.RETURN)
    val state = viewModel().uiState.value

    assertTrue(state.codeFailed)
    assertFalse(state.canShowCode)
  }

  @Test
  fun theLenderScansTheReturnFromTheReturnDayOnLateIncluded() {
    signInLender()
    handoverRepository.photos = photos(3, takenBy = "owner", phase = HandoverPhase.RETURN)
    for ((day, status, expected) in
        listOf(
            Triple(returnDay.minusDays(1), RentalStatus.ACTIVE, false),
            Triple(returnDay, RentalStatus.ACTIVE, true),
            Triple(returnDay.plusDays(1), RentalStatus.OVERDUE, true),
        )) {
      atReturn(status, day)
      val handover = PhaseRecorder(handoverRepository)
      val state = viewModel(handover = handover).uiState.value

      assertEquals(listOf(HandoverPhase.RETURN), handover.codePhases)
      assertFalse(state.showsCode)
      assertNull(state.code) // the lender never gets the return code itself
      assertEquals(HandoverCode.fingerprint("secret-code"), state.codeFingerprint)
      assertEquals(expected, state.canScan)
    }
  }

  @Test
  fun theLenderScansTheReturnOnlyWithThreeReturnPhotosAndOnline() {
    atReturn()
    signInLender()
    handoverRepository.photos = photos(2, takenBy = "owner", phase = HandoverPhase.RETURN)
    val vm = viewModel()
    assertFalse(vm.uiState.value.canScan)

    handoverRepository.photos = photos(3, takenBy = "owner", phase = HandoverPhase.RETURN)
    assertTrue(vm.uiState.value.canScan)

    connectivity.setOnline(false)
    assertFalse(vm.uiState.value.canScan)
  }

  @Test
  fun theLenderScansTheReturnUntilTheServerTakesItThenChecksTheItem() {
    atReturn()
    signInLender()
    handoverRepository.photos =
        photos(3, takenBy = "owner") + photos(3, takenBy = "owner", phase = HandoverPhase.RETURN)
    val handover = PhaseRecorder(handoverRepository)
    val vm = viewModel(handover = handover)

    // A wrong code is refused on the phone and never sent.
    vm.onCodeScanned("not-the-code")
    assertEquals(ScanError.WRONG_CODE, vm.uiState.value.scanError)
    assertTrue(handoverRepository.scannedCodes.isEmpty())

    // The server refuses the right code once, e.g. its day is not the return day yet.
    handoverRepository.scanFailure = ScanRefusedException()
    vm.onCodeScanned("secret-code")
    assertEquals(ScanError.REFUSED, vm.uiState.value.scanError)
    assertTrue(vm.uiState.value.canScan)

    handoverRepository.scanFailure = null
    vm.onCodeScanned("secret-code")
    assertEquals(listOf(HandoverPhase.RETURN, HandoverPhase.RETURN), handover.scanPhases)
    assertTrue(vm.uiState.value.scanConfirmed)
    assertNull(vm.uiState.value.scanError)

    // The Function moves the rental on: the scan is over and the lender checks the item.
    rentalRepository.setStatus(rental.id, RentalStatus.RETURNED)
    val state = vm.uiState.value
    assertNull(state.phase)
    assertFalse(state.scanConfirmed)
    assertNull(state.codeFingerprint)
    assertFalse(state.canScan)
    assertTrue(state.isReturnCheck)
    assertEquals(3, state.pickupPhotos.size)
    assertEquals(3, state.photos.size)
  }

  @Test
  fun theRolesSwapAtReturn() {
    val pickup = HandoverUiState(phase = HandoverPhase.PICKUP, isLender = true)
    val atReturn = pickup.copy(phase = HandoverPhase.RETURN)
    assertTrue(pickup.showsCode)
    assertFalse(atReturn.showsCode)
    assertTrue(atReturn.copy(isLender = false).showsCode)
  }

  // ---------- scanning ----------

  /** The borrower's ViewModel with 3 photos, ready to scan. */
  private fun readyToScan(): HandoverViewModel {
    handoverRepository.photos = photos(3)
    return viewModel().also { assertTrue(it.uiState.value.canScan) }
  }

  @Test
  fun offlineOnlyThePickupCanBeScanned() {
    val pickup = readyToScan().uiState.value.copy(isOffline = true)
    assertTrue(pickup.canScan)

    // At return the lender scans, from the return day on; offline the scan is not queued.
    val atReturn =
        pickup.copy(phase = HandoverPhase.RETURN, isLender = true, returnDate = pickup.serverToday)
    assertFalse(atReturn.canScan)
    assertTrue(atReturn.copy(isOffline = false).canScan)
  }

  @Test
  fun theRightCodeIsSentAndConfirmed() {
    val vm = readyToScan()
    vm.onCodeScanned("secret-code")

    val state = vm.uiState.value
    assertEquals(listOf("secret-code"), handoverRepository.scannedCodes)
    assertTrue(state.scanConfirmed)
    assertNull(state.scanError)
    assertFalse(state.isSendingScan)
    assertFalse(state.canScan) // done: nothing more to scan
  }

  @Test
  fun aWrongCodeIsRefusedOnThePhoneWithoutBeingSent() {
    val vm = readyToScan()
    vm.onCodeScanned("not-the-code")

    assertEquals(ScanError.WRONG_CODE, vm.uiState.value.scanError)
    assertTrue(handoverRepository.scannedCodes.isEmpty())
    assertTrue(vm.uiState.value.canScan) // can try again
  }

  @Test
  fun anEmptyScanIsAWrongCode() {
    val vm = readyToScan()
    vm.onCodeScanned("")

    assertEquals(ScanError.WRONG_CODE, vm.uiState.value.scanError)
    assertTrue(handoverRepository.scannedCodes.isEmpty())
  }

  @Test
  fun whileSendingScanIsDisabledAndASecondScanIsIgnored() {
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate
    val vm = readyToScan()
    vm.onCodeScanned("secret-code")
    assertTrue(vm.uiState.value.isSendingScan)
    assertFalse(vm.uiState.value.canScan)

    vm.onCodeScanned("secret-code")
    assertEquals(1, handoverRepository.scannedCodes.size)

    gate.complete(Unit)
    assertFalse(vm.uiState.value.isSendingScan)
    assertTrue(vm.uiState.value.scanConfirmed)
  }

  @Test
  fun aCodeTheServerRefusesIsAWrongCode() {
    val vm = readyToScan()
    // The phone's fingerprint is out of date: the server knows another code now.
    handoverRepository.code = "new-code"
    vm.onCodeScanned("secret-code")

    assertEquals(ScanError.WRONG_CODE, vm.uiState.value.scanError)
    assertFalse(vm.uiState.value.scanConfirmed)
  }

  @Test
  fun aRentalThatChangedIsReportedAndTurnsTheScanOff() {
    handoverRepository.scanFailure = RentalChangedException()
    val vm = readyToScan()
    vm.onCodeScanned("secret-code")

    assertEquals(ScanError.RENTAL_CHANGED, vm.uiState.value.scanError)
    assertFalse(vm.uiState.value.scanConfirmed)
    assertFalse(vm.uiState.value.canScan)
    // Scanning again sends nothing: the server would refuse it the same way.
    vm.onCodeScanned("secret-code")
    assertEquals(1, handoverRepository.scannedCodes.size)
  }

  @Test
  fun aScanTheServerRefusesWithoutAReasonIsReportedAsRefused() {
    handoverRepository.scanFailure = ScanRefusedException()
    val vm = readyToScan()
    vm.onCodeScanned("secret-code")

    assertEquals(ScanError.REFUSED, vm.uiState.value.scanError)
    assertFalse(vm.uiState.value.scanConfirmed)
    // Not turned off: once the cause is fixed (e.g. PolyPoints added), scanning again can work.
    assertTrue(vm.uiState.value.canScan)
  }

  @Test
  fun aScanThatCannotBeSentCanBeScannedAgain() {
    handoverRepository.scanFailure = RuntimeException("connection dropped")
    val vm = readyToScan()
    vm.onCodeScanned("secret-code")
    assertEquals(ScanError.NOT_SENT, vm.uiState.value.scanError)
    assertTrue(vm.uiState.value.canScan)

    handoverRepository.scanFailure = null
    vm.onCodeScanned("secret-code")
    assertNull(vm.uiState.value.scanError) // a new scan clears the old error
    assertTrue(vm.uiState.value.scanConfirmed)
  }

  @Test
  fun aScanRefusedAfterMidnightKeepsItsMessage() {
    // Sent just before midnight, it reaches the server on the next day, which refuses it.
    val gate = CompletableDeferred<Unit>()
    handoverRepository.gate = gate
    handoverRepository.scanFailure = ScanRefusedException()
    val vm = readyToScan()
    vm.onCodeScanned("secret-code")

    rentalRepository.serverNow = noonOn(pickupDay.plusDays(1))
    testDispatcher.scheduler.advanceTimeBy(HALF_A_DAY_MS + 1)
    assertFalse(vm.uiState.value.isPickupDay)
    assertTrue(vm.uiState.value.isSendingScan)

    gate.complete(Unit)
    assertEquals(ScanError.REFUSED, vm.uiState.value.scanError)
    assertFalse(vm.uiState.value.canScan)
  }

  @Test
  fun midnightClearsTheDaysScanMessage() {
    // A message from the pickup day would otherwise keep the card on the next day.
    val vm = readyToScan()
    vm.onCodeScanned("not-the-code")
    assertEquals(ScanError.WRONG_CODE, vm.uiState.value.scanError)

    rentalRepository.serverNow = noonOn(pickupDay.plusDays(1))
    testDispatcher.scheduler.advanceTimeBy(HALF_A_DAY_MS + 1)
    assertNull(vm.uiState.value.scanError)
  }

  @Test
  fun midnightNoticedAfterASleepAlsoClearsTheScanMessage() {
    val vm = readyToScan()
    vm.onCodeScanned("not-the-code")

    elapsed += HALF_A_DAY_MS + 1 // the phone slept past midnight
    vm.retryServerToday() // the screen comes back
    assertNull(vm.uiState.value.scanError)
  }

  @Test
  fun offlineARightCodeIsQueuedWithTheServersTimeAndEndsTheScan() {
    val vm = readyToScan()
    connectivity.setOnline(false)
    val asked = rentalRepository.serverNowCalls
    elapsed += 60_000L
    vm.onCodeScanned("secret-code")

    val state = vm.uiState.value
    // The server's time a minute after the day was read, from the saved pair: no server call.
    assertEquals(noonOn(pickupDay).plusSeconds(60), handoverRepository.queuedScan?.scannedAt)
    assertEquals(asked, rentalRepository.serverNowCalls)
    assertTrue(handoverRepository.scannedCodes.isEmpty()) // the queue sends it, not the screen
    assertTrue(state.scanQueued)
    assertNull(state.scanError)
    assertFalse(state.canScan)
    assertFalse(state.canAddPhoto) // the user is done, as after a confirmed scan

    // Sent by the queue: nothing waits any more, and the rental moves on by itself.
    handoverRepository.queuedScan = null
    assertFalse(vm.uiState.value.scanQueued)
  }

  @Test
  fun offlineAScanThatCannotBeQueuedCanBeScannedAgain() {
    val vm = readyToScan()
    connectivity.setOnline(false)
    handoverRepository.currentUid = null // the queue refuses it
    vm.onCodeScanned("secret-code")

    assertEquals(ScanError.NOT_SENT, vm.uiState.value.scanError)
    assertTrue(vm.uiState.value.canScan)
  }

  @Test
  fun aPickupRefusedForItsDaySaysSo() {
    val vm = readyToScan()

    handoverRepository.scanFailure = NotPickupDayException()
    vm.onCodeScanned("secret-code")
    assertEquals(ScanError.NOT_PICKUP_DAY, vm.uiState.value.scanError)
  }

  @Test
  fun aQueuedScanTheServerRefusedIsReportedWhenHandoverOpens() {
    handoverRepository.queuedScan = QueuedScan(noonOn(pickupDay), ScanRefusedException())
    val vm = readyToScan() // the cause may be fixed, so it can be scanned again

    assertEquals(ScanError.REFUSED, vm.uiState.value.scanError)
    assertFalse(vm.uiState.value.scanQueued)
  }

  @Test
  fun aScanIsIgnoredWhenScanCannotBePressed() {
    handoverRepository.photos = photos(2)
    viewModel().onCodeScanned("secret-code") // 2 photos only
    signInLender()
    handoverRepository.photos = photos(3, takenBy = "owner")
    viewModel().onCodeScanned("secret-code") // the lender shows, never scans

    assertTrue(handoverRepository.scannedCodes.isEmpty())
  }

  @Test
  fun aScannerThatCannotOpenIsReportedAndScanningAgainClearsIt() {
    val vm = readyToScan()
    vm.onScannerFailed()
    assertEquals(ScanError.SCANNER_UNAVAILABLE, vm.uiState.value.scanError)
    assertTrue(vm.uiState.value.canScan) // the user can try again

    vm.onCodeScanned("secret-code")
    assertNull(vm.uiState.value.scanError)
    assertTrue(vm.uiState.value.scanConfirmed)
  }

  @Test
  fun aScannerFailureIsIgnoredWhenScanCannotBePressed() {
    handoverRepository.photos = photos(2)
    val vm = viewModel()
    vm.onScannerFailed()
    assertNull(vm.uiState.value.scanError)
  }

  @Test
  fun aScanIsIgnoredOnceConfirmed() {
    val vm = readyToScan()
    vm.onCodeScanned("secret-code")
    vm.onCodeScanned("secret-code")

    assertEquals(1, handoverRepository.scannedCodes.size)
  }

  @Test
  fun aScanIsIgnoredWithoutAFingerprint() {
    handoverRepository.code = null
    handoverRepository.photos = photos(3)
    val vm = viewModel()
    vm.onCodeScanned("secret-code")

    assertTrue(handoverRepository.scannedCodes.isEmpty())
    assertNull(vm.uiState.value.scanError)
  }

  @Test
  fun factoryCreatesTheViewModelForTheRental() {
    val vm = factory().create(HandoverViewModel::class.java)

    assertEquals("Camping tent", vm.uiState.value.itemTitle)
  }

  @Test(expected = IllegalArgumentException::class)
  fun factoryRejectsOtherViewModels() {
    factory().create(OtherViewModel::class.java)
  }

  private class OtherViewModel : ViewModel()

  private companion object {
    const val HALF_A_DAY_MS = 12 * 60 * 60_000L
    const val HOUR_MS = 60 * 60_000L
  }
}
