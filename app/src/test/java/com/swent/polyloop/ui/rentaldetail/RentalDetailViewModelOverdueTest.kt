// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.InMemoryServerClockStore
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalRepository
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.ui.listingdetail.FakeListingRepository
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The Overdue state of Rental detail, and the late day it reads from the server's date; then the
 * Lost state that ends the late days, which reads no date.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RentalDetailViewModelOverdueTest {

  private val now = Instant.parse("2026-11-04T10:00:00Z")

  private val lastDay = LocalDate.of(2026, 10, 8)

  private val active =
      Rental(
          id = "r1",
          listingId = "l1",
          listingTitle = "Ski helmet",
          ownerId = "owner",
          ownerName = "Mara",
          borrowerId = "borrower",
          borrowerName = "Loca",
          startDate = LocalDate.of(2026, 10, 1),
          endDate = lastDay,
          status = RentalStatus.ACTIVE,
          pricePerDay = 15,
          totalPrice = 120,
          pickupArea = "Ecublens",
          dropOffArea = "Renens",
          createdAt = now,
          deposit = 60,
          pickupAddress = "Route Cantonale 1",
          returnAddress = "Rue de Lausanne 10",
      )

  private val overdue = active.copy(status = RentalStatus.OVERDUE, lateFees = 17)

  /** After the three late days: each took the price per day + 2 PP from the deposit. */
  private val lost = overdue.copy(status = RentalStatus.LOST, lateFees = 51)

  private val profiles =
      listOf(
          UserProfile("owner", "Mara Rossi", "m@epfl.ch", averageRating = 4.6, reviewCount = 5),
          UserProfile("borrower", "Loca Meier", "l@epfl.ch", averageRating = 3.0, reviewCount = 2),
      )

  private lateinit var rentals: FakeRentalRepository

  // Also runs the server clock's reads, so they finish before each assertion.
  private val testDispatcher = UnconfinedTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(testDispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  /** The first late day, the day after [lastDay]. */
  private val dayOne = lastDay.plusDays(1)

  /** Noon on [day] in Zurich, as the server's time. */
  private fun noonOn(day: LocalDate): Instant =
      day.atTime(12, 0).atZone(ZoneId.of("Europe/Zurich")).toInstant()

  /**
   * The ViewModel for [rental] as [uid], with the server's day at [serverDayAt] and [wrap] around
   * the fake repository to change one of its calls.
   */
  private fun viewModel(
      rental: Rental = overdue,
      uid: String = "borrower",
      connectivity: FakeConnectivityRepository = FakeConnectivityRepository(),
      serverDayAt: LocalDate = dayOne,
      wrap: (FakeRentalRepository) -> RentalRepository = { it },
  ): RentalDetailViewModel {
    rentals = FakeRentalRepository(rentals = listOf(rental), clock = { now })
    rentals.serverNow = noonOn(serverDayAt)
    val repository = wrap(rentals)
    return RentalDetailViewModel(
        rental.id,
        repository,
        FakeListingRepository(),
        FakeProfileRepository(profiles),
        FakeDisputeRepository(currentUid = { null }),
        FakeAuthRepository(signedInUser = AuthUser(uid, "$uid@epfl.ch", uid)),
        connectivity,
        ServerClock(
            repository,
            InMemoryServerClockStore(),
            elapsedRealtime = { 0L },
            bootCount = { 0 },
            ioDispatcher = testDispatcher,
        ),
    )
  }

  /** A repository whose server time cannot be read, so the server's day is unknown. */
  private fun unreachable(fake: FakeRentalRepository): RentalRepository =
      object : RentalRepository by fake {
        override suspend fun serverNow(): Result<Instant> = Result.failure(IOException("offline"))
      }

  /** Asserts what both roles see of [overdue], apart from the other person and the late day. */
  private fun assertOverdue(state: RentalDetailUiState) {
    assertTrue(state.isSupported)
    assertFalse(state.isLoading)
    assertNull(state.errorMsg)
    assertEquals(RentalStatus.OVERDUE, state.status)
    assertEquals("Ski helmet", state.itemTitle)
    assertEquals(LocalDate.of(2026, 10, 1), state.startDate)
    assertEquals(lastDay, state.endDate)
    assertEquals(120, state.rentalPrice)
    assertEquals(60, state.deposit)
    assertEquals(17, state.lateFees)
    assertEquals("Rue de Lausanne 10", state.returnAddress)
  }

  @Test
  fun anOverdueRentalIsSupportedForTheBorrower() {
    val state = viewModel().uiState.value

    assertOverdue(state)
    assertFalse(state.isLender)
    assertEquals(
        OtherPerson(uid = "owner", name = "Mara Rossi", averageRating = 4.6, reviewCount = 5),
        state.otherPerson,
    )
  }

  @Test
  fun anOverdueRentalIsSupportedForTheLender() {
    val state = viewModel(uid = "owner").uiState.value

    assertOverdue(state)
    assertTrue(state.isLender)
    assertEquals(
        OtherPerson(uid = "borrower", name = "Loca Meier", averageRating = 3.0, reviewCount = 2),
        state.otherPerson,
    )
  }

  @Test
  fun anOverdueRentalReadsTheServersDayOnce() {
    // A week after the phone's date, so a day read from the phone would not match.
    val serverDay = LocalDate.now().plusWeeks(1)

    val state = viewModel(serverDayAt = serverDay).uiState.value

    assertEquals(serverDay, state.serverToday)
    assertFalse(state.isReadingServerToday)
    assertEquals(1, rentals.serverNowCalls)
  }

  @Test
  fun theDayAfterTheLastDayIsDayOne() {
    val state = viewModel(serverDayAt = dayOne).uiState.value

    assertEquals(1, state.daysLate)
    assertEquals(1, state.overdueDay)
  }

  @Test
  fun twoAndThreeDaysAfterTheLastDayAreDaysTwoAndThree() {
    val dayTwo = viewModel(serverDayAt = lastDay.plusDays(2)).uiState.value
    assertEquals(2, dayTwo.daysLate)
    assertEquals(2, dayTwo.overdueDay)

    val dayThree = viewModel(serverDayAt = lastDay.plusDays(3)).uiState.value
    assertEquals(3, dayThree.daysLate)
    assertEquals(3, dayThree.overdueDay)
  }

  @Test
  fun fiveDaysLateStaysOnDayThreeUntilTheItemIsMarkedLost() {
    val state = viewModel(serverDayAt = lastDay.plusDays(5)).uiState.value

    assertEquals(5, state.daysLate)
    assertEquals(3, state.overdueDay)
  }

  @Test
  fun aServerDayStillOnTheLastDayGivesDayOne() {
    val state = viewModel(serverDayAt = lastDay).uiState.value

    assertEquals(lastDay, state.serverToday)
    assertEquals(1, state.daysLate)
    assertEquals(1, state.overdueDay)
  }

  @Test
  fun anUnknownServerDayLeavesTheLateDayNullWithoutAnError() {
    val state = viewModel(wrap = ::unreachable).uiState.value

    assertOverdue(state)
    assertFalse(state.isReadingServerToday)
    assertNull(state.serverToday)
    assertNull(state.daysLate)
    assertNull(state.overdueDay)
  }

  @Test
  fun anOverdueRentalShowsWhileTheServersDayIsRead() {
    val gate = CompletableDeferred<Unit>()
    val vm = viewModel { fake ->
      object : RentalRepository by fake {
        override suspend fun serverNow(): Result<Instant> {
          gate.await()
          return fake.serverNow()
        }
      }
    }
    val reading = vm.uiState.value
    assertOverdue(reading)
    assertTrue(reading.isReadingServerToday)
    assertNull(reading.overdueDay)

    gate.complete(Unit)

    val read = vm.uiState.value
    assertFalse(read.isReadingServerToday)
    assertEquals(1, read.overdueDay)
  }

  @Test
  fun anActiveRentalTurningOverdueWhileTheScreenIsOpenKeepsTheDayAlreadyRead() {
    // The live rental is driven by hand, so it can move from Active to Overdue.
    val live = MutableStateFlow<Rental?>(active)
    val vm =
        viewModel(active) { fake ->
          object : RentalRepository by fake {
            override fun observeRental(id: String): Flow<Rental?> = live
          }
        }
    assertEquals(1, rentals.serverNowCalls)

    live.value = overdue

    val state = vm.uiState.value
    assertTrue(state.isSupported)
    assertEquals(RentalStatus.OVERDUE, state.status)
    assertEquals(17, state.lateFees)
    assertEquals(1, state.overdueDay)
    assertEquals(1, rentals.serverNowCalls)
  }

  @Test
  fun comingBackOnALaterServerDayMovesTheLateDayOn() {
    val vm = viewModel(serverDayAt = dayOne)
    assertEquals(1, vm.uiState.value.overdueDay)
    // The screen waited in memory for a day.
    rentals.serverNow = noonOn(lastDay.plusDays(2))

    vm.onScreenResumed()

    assertEquals(2, vm.uiState.value.overdueDay)
    assertEquals(2, rentals.serverNowCalls)
  }

  @Test
  fun anUnknownServerDayIsReadAgainWhenThePhoneComesBackOnline() {
    val connectivity = FakeConnectivityRepository()
    var reachable = false
    val vm =
        viewModel(connectivity = connectivity) { fake ->
          object : RentalRepository by fake {
            override suspend fun serverNow(): Result<Instant> =
                if (reachable) fake.serverNow() else Result.failure(IOException("offline"))
          }
        }
    assertNull(vm.uiState.value.overdueDay)
    connectivity.setOnline(false)

    reachable = true
    connectivity.setOnline(true)

    assertEquals(dayOne, vm.uiState.value.serverToday)
    assertEquals(1, vm.uiState.value.overdueDay)
  }

  @Test
  fun theDepositLeftIsTheDepositLessTheLateFees() {
    assertEquals(43, viewModel().uiState.value.depositLeft)
  }

  @Test
  fun theDepositLeftIsNeverBelowZero() {
    assertEquals(0, viewModel(overdue.copy(lateFees = 75)).uiState.value.depositLeft)
  }

  @Test
  fun anActiveRentalAfterItsLastDayHasNoLateDay() {
    val state = viewModel(active, serverDayAt = lastDay.plusDays(2)).uiState.value

    assertEquals(RentalStatus.ACTIVE, state.status)
    assertNull(state.daysLate)
    assertNull(state.overdueDay)
  }

  /** Asserts what both roles see of [lost], apart from the other person. */
  private fun assertLost(state: RentalDetailUiState) {
    assertTrue(state.isSupported)
    assertFalse(state.isLoading)
    assertNull(state.errorMsg)
    assertEquals(RentalStatus.LOST, state.status)
    assertEquals("Ski helmet", state.itemTitle)
    assertEquals(LocalDate.of(2026, 10, 1), state.startDate)
    assertEquals(lastDay, state.endDate)
    assertEquals(120, state.rentalPrice)
    assertEquals(60, state.deposit)
  }

  @Test
  fun aLostRentalIsSupportedForTheBorrower() {
    val state = viewModel(lost).uiState.value

    assertLost(state)
    assertFalse(state.isLender)
    assertEquals(
        OtherPerson(uid = "owner", name = "Mara Rossi", averageRating = 4.6, reviewCount = 5),
        state.otherPerson,
    )
  }

  @Test
  fun aLostRentalIsSupportedForTheLender() {
    val state = viewModel(lost, uid = "owner").uiState.value

    assertLost(state)
    assertTrue(state.isLender)
    assertEquals(
        OtherPerson(uid = "borrower", name = "Loca Meier", averageRating = 3.0, reviewCount = 2),
        state.otherPerson,
    )
  }

  @Test
  fun aLostRentalNeverReadsTheServersDayAndCannotBeCancelled() {
    val vm = viewModel(lost, serverDayAt = lastDay.plusDays(4))

    vm.onScreenResumed()

    val state = vm.uiState.value
    assertEquals(0, rentals.serverNowCalls)
    assertNull(state.serverToday)
    assertFalse(state.isReadingServerToday)
    assertNull(state.overdueDay)
    assertFalse(state.canCancel)
  }

  @Test
  fun anOverdueRentalTurningLostWhileTheScreenIsOpenShowsItAsLost() {
    // The live rental is driven by hand, so it can move from Overdue to Lost.
    val live = MutableStateFlow<Rental?>(overdue)
    val vm =
        viewModel(overdue) { fake ->
          object : RentalRepository by fake {
            override fun observeRental(id: String): Flow<Rental?> = live
          }
        }
    assertEquals(1, rentals.serverNowCalls)

    live.value = lost

    val state = vm.uiState.value
    assertLost(state)
    assertEquals(51, state.lateFees)
    assertEquals(1, rentals.serverNowCalls)
  }
}
