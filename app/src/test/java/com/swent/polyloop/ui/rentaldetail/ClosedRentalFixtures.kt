// Made with Claude.

package com.swent.polyloop.ui.rentaldetail

import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.ConnectivityRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.DisputeRepository
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.ProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.InMemoryServerClockStore
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.ui.listingdetail.FakeListingRepository
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * The rental and the people shared by the tests of a closed rental on Rental detail
 * ([RentalDetailViewModelClosedTest] and [RentalDetailViewModelReviewTest]): the rental [returned]
 * on 8 Oct and the same rental [closed] on 9 Oct, between its lender `owner` and its borrower
 * `borrower`, both with a profile in [profiles].
 */
internal object ClosedRentalFixtures {

  /** The phone's clock: 10 Oct 2026, the day after the rental closed. */
  val now: Instant = Instant.parse("2026-10-10T10:00:00Z")

  val closedAt: Instant = Instant.parse("2026-10-09T09:15:00Z")

  val returned =
      Rental(
          id = "r1",
          listingId = "l1",
          listingTitle = "Ski helmet",
          ownerId = "owner",
          ownerName = "Mara",
          borrowerId = "borrower",
          borrowerName = "Loca",
          startDate = LocalDate.of(2026, 10, 1),
          endDate = LocalDate.of(2026, 10, 8),
          status = RentalStatus.RETURNED,
          pricePerDay = 15,
          totalPrice = 120,
          pickupArea = "Ecublens",
          dropOffArea = "Renens",
          pickupAddress = "Route Cantonale 1",
          returnAddress = "Rue de Lausanne 10",
          deposit = 60,
          lateFees = 17,
          returnedAt = Instant.parse("2026-10-08T16:40:00Z"),
          createdAt = Instant.parse("2026-09-20T10:00:00Z"),
      )

  val closed = returned.copy(status = RentalStatus.CLOSED, closedAt = closedAt)

  val profiles =
      listOf(
          UserProfile("owner", "Mara Rossi", "m@epfl.ch", averageRating = 4.6, reviewCount = 5),
          UserProfile("borrower", "Loca Meier", "l@epfl.ch", averageRating = 3.0, reviewCount = 2),
      )

  /**
   * A rental repository holding [rental], on the phone's clock [now], whose server's day is 10 Oct
   * 2026 in Zurich, so reading it would succeed.
   */
  fun rentalsWith(rental: Rental): FakeRentalRepository {
    val rentals = FakeRentalRepository(rentals = listOf(rental), clock = { now })
    rentals.serverNow =
        LocalDate.of(2026, 10, 10).atTime(12, 0).atZone(ZoneId.of("Europe/Zurich")).toInstant()
    return rentals
  }

  /**
   * The ViewModel of the rental [rentalId] held by [rentals], as [uid], with the other repositories
   * given (empty fakes by default) and a server clock running on [dispatcher].
   */
  fun newViewModel(
      rentals: FakeRentalRepository,
      rentalId: String,
      uid: String,
      dispatcher: TestDispatcher,
      profileRepository: ProfileRepository = FakeProfileRepository(profiles),
      disputeRepository: DisputeRepository = FakeDisputeRepository(currentUid = { null }),
      connectivity: ConnectivityRepository = FakeConnectivityRepository(),
  ): RentalDetailViewModel =
      RentalDetailViewModel(
          rentalId,
          rentals,
          FakeListingRepository(),
          profileRepository,
          disputeRepository,
          FakeAuthRepository(signedInUser = AuthUser(uid, "$uid@epfl.ch", uid)),
          connectivity,
          ServerClock(
              rentals,
              InMemoryServerClockStore(),
              elapsedRealtime = { 0L },
              bootCount = { 0 },
              ioDispatcher = dispatcher,
          ),
      )
}

/**
 * Runs each test on [dispatcher] as the main dispatcher, and resets it afterwards. Unconfined by
 * default, so the ViewModel's reads finish before each assertion.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val dispatcher: TestDispatcher = UnconfinedTestDispatcher(),
) : TestWatcher() {

  override fun starting(description: Description) {
    Dispatchers.setMain(dispatcher)
  }

  override fun finished(description: Description) {
    Dispatchers.resetMain()
  }
}
