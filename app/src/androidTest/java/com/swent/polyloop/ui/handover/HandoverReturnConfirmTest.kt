// Made with Claude.

package com.swent.polyloop.ui.handover

import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.handover.FakeHandoverRepository
import com.swent.polyloop.model.handover.FakeHandoverRepository.StoredPhoto
import com.swent.polyloop.model.handover.HandoverPhase
import com.swent.polyloop.model.handover.HandoverPhoto
import com.swent.polyloop.model.handover.RentalChangedException
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.InMemoryServerClockStore
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalRepository
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.resources.C
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The lender's check of the returned item on Handover, and the borrower waiting for it. */
@RunWith(AndroidJUnit4::class)
class HandoverReturnConfirmTest {

  @get:Rule val composeTestRule = createComposeRule()

  private val returnDay = LocalDate.of(2026, 10, 8)

  private val check =
      HandoverUiState(
          isLoading = false,
          isLender = true,
          itemTitle = "Camping tent",
          otherPersonName = "Borrower",
          isReturned = true,
          deposit = 80,
          pickupPhotos = photos(3, HandoverPhase.PICKUP),
          photos = photos(4, HandoverPhase.RETURN),
      )

  private val armed = mutableListOf<ReturnCheck>()
  private var sends = 0
  private var disarms = 0
  private var retries = 0

  private fun setContent(uiState: HandoverUiState) {
    composeTestRule.setContent {
      HandoverContent(
          uiState = uiState,
          onRetry = { retries++ },
          onAddPhoto = {},
          onRetryUpload = {},
          onArmCheck = { armed += it },
          onSendCheck = { sends++ },
          onDisarmCheck = { disarms++ },
          zone = ZoneOffset.UTC,
      )
    }
  }

  /** [count] photos of [phase], one minute apart from 16:31 UTC. */
  private fun photos(count: Int, phase: HandoverPhase) =
      List(count) {
        HandoverPhoto(
            "$phase$it",
            phase,
            Instant.parse("2026-10-08T16:31:00Z").plusSeconds(60L * it),
            "https://example.com/$phase$it.jpg",
        )
      }

  /** The app's text [id], so the new check texts are read from strings.xml. */
  private fun string(id: Int, vararg args: Any): String =
      InstrumentationRegistry.getInstrumentation().targetContext.getString(id, *args)

  private fun text(tag: String, expected: String) =
      composeTestRule.onNodeWithTag(tag).assertTextEquals(expected)

  // ---------- the lender's check ----------

  @Test
  fun theLenderSeesTheScanTheirPhotosBeforeAndAfterAndTheDepositHeld() {
    setContent(check)

    text(C.Tag.handover_title, "Return")
    text(C.Tag.handover_other_person, "from Borrower")
    text(C.Tag.handover_return_scanned, "Return scanned")
    composeTestRule.onAllNodesWithTag(C.Tag.handover_before_photo).assertCountEquals(3)
    composeTestRule.onAllNodesWithTag(C.Tag.handover_after_photo).assertCountEquals(4)
    text(C.Tag.handover_deposit_label, "Deposit held")
    text(C.Tag.handover_deposit, "80 PP")
    composeTestRule
        .onNodeWithTag(C.Tag.handover_item_fine_button)
        .performScrollTo()
        .assert(hasText("Closes the rental, deposit is released"))
  }

  @Test
  fun aSectionWithoutPhotosSaysSo() {
    setContent(check.copy(pickupPhotos = emptyList()))

    composeTestRule.onNodeWithTag(C.Tag.handover_no_before_photos).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.handover_no_after_photos).assertDoesNotExist()
  }

  @Test
  fun photosStillLoadingShowASpinnerAndNotNoPhotos() {
    setContent(check.copy(photos = emptyList(), pickupPhotos = emptyList(), isLoadingPhotos = true))

    composeTestRule.onNodeWithTag(C.Tag.handover_check_photos_loading).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.handover_no_before_photos).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.handover_no_after_photos).assertDoesNotExist()
  }

  @Test
  fun photosThatCannotBeLoadedShowAnErrorWhoseRetryRetries() {
    setContent(check.copy(photosFailed = true))

    composeTestRule.onNodeWithTag(C.Tag.handover_photos_error).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.handover_before_photo).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.handover_photos_retry_button).performClick()
    assertEquals(1, retries)
  }

  @Test
  fun neitherAnswerSaysItIsNotAvailableYet() {
    setContent(check)
    val notAvailable =
        InstrumentationRegistry.getInstrumentation()
            .targetContext
            .getString(R.string.not_available_yet)

    composeTestRule.onNodeWithTag(C.Tag.handover_item_fine_button).assertExists()
    composeTestRule.onAllNodesWithText(notAvailable).assertCountEquals(0)
  }

  @Test
  fun tappingAnAnswerArmsItWithoutSendingIt() {
    setContent(check)

    composeTestRule
        .onNodeWithTag(C.Tag.handover_flag_damage_button)
        .performScrollTo()
        .performClick()
    composeTestRule.runOnIdle {
      assertEquals(listOf(ReturnCheck.DAMAGE_FLAGGED), armed)
      assertEquals(0, sends)
    }
  }

  @Test
  fun anArmedAnswerShowsItsSlideWhileTheOtherCanStillBeTapped() {
    setContent(check.copy(armedCheck = ReturnCheck.ITEM_FINE))

    composeTestRule
        .onNodeWithTag(C.Tag.handover_item_fine_button)
        .performScrollTo()
        .assert(hasAnyDescendant(hasText(string(R.string.handover_slide_to_confirm))))
        .assert(hasAnyDescendant(hasText(string(R.string.handover_item_fine_slide_detail))))
    composeTestRule.onNodeWithTag(C.Tag.handover_slide_cancel).performClick()
    composeTestRule
        .onNodeWithTag(C.Tag.handover_flag_damage_button)
        .performScrollTo()
        .assertIsEnabled()
        .performClick()
    composeTestRule.runOnIdle {
      assertEquals(1, disarms)
      assertEquals(listOf(ReturnCheck.DAMAGE_FLAGGED), armed)
    }
  }

  @Test
  fun theSlideOfEachAnswerSaysWhatItsButtonSays() {
    // The slide has its own copy of the button's text, on two lines: one must not change alone.
    val texts =
        mapOf(
            R.string.handover_item_fine_detail to R.string.handover_item_fine_slide_detail,
            R.string.handover_flag_damage_detail to R.string.handover_flag_damage_slide_detail,
        )
    for ((button, slide) in texts) {
      val (first, second) = string(button).split(", ", limit = 2)
      assertEquals("$first\n${second.replaceFirstChar { it.uppercase() }}", string(slide))
    }
  }

  @Test
  fun backIsBlockedWhileTheAnswerIsSent() {
    var backs = 0
    lateinit var backDispatcher: OnBackPressedDispatcher
    var uiState by mutableStateOf(check.copy(sendingCheck = ReturnCheck.ITEM_FINE))
    composeTestRule.setContent {
      backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
      BackHandler { backs++ } // stands for the navigation, which would leave the screen
      HandoverContent(uiState = uiState, onRetry = {}, onAddPhoto = {}, onRetryUpload = {})
    }

    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
    composeTestRule.runOnIdle { assertEquals(0, backs) }

    // Once the server answered, Back leaves again.
    uiState = check.copy(checkSent = ReturnCheck.ITEM_FINE)
    composeTestRule.waitForIdle()
    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
    composeTestRule.runOnIdle { assertEquals(1, backs) }
  }

  @Test
  fun backDisarmsTheArmedAnswer() {
    var backs = 0
    lateinit var backDispatcher: OnBackPressedDispatcher
    composeTestRule.setContent {
      backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
      BackHandler { backs++ } // stands for the navigation, which would leave the screen
      HandoverContent(
          uiState = check.copy(armedCheck = ReturnCheck.ITEM_FINE),
          onRetry = {},
          onAddPhoto = {},
          onRetryUpload = {},
          onDisarmCheck = { disarms++ },
      )
    }

    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
    composeTestRule.runOnIdle {
      assertEquals(1, disarms)
      assertEquals(0, backs)
    }
  }

  @Test
  fun whileAnAnswerIsSentItsButtonSpinsAndBothAreDisabled() {
    setContent(check.copy(sendingCheck = ReturnCheck.DAMAGE_FLAGGED))

    composeTestRule.onNodeWithTag(C.Tag.handover_item_fine_button).assertIsNotEnabled()
    composeTestRule
        .onNodeWithTag(C.Tag.handover_flag_damage_button)
        .performScrollTo()
        .assertIsNotEnabled()
    composeTestRule
        .onNodeWithTag(C.Tag.handover_check_progress, useUnmergedTree = true)
        .assertIsDisplayed()
        .assertContentDescriptionEquals("Sending your answer")
  }

  @Test
  fun onceItemIsFineIsSentItsButtonAndTheDepositReadReleased() {
    setContent(check.copy(checkSent = ReturnCheck.ITEM_FINE))

    composeTestRule
        .onNodeWithTag(C.Tag.handover_item_fine_button)
        .performScrollTo()
        .assertIsNotEnabled()
        .assertTextEquals(string(R.string.handover_deposit_released))
    composeTestRule.onNodeWithTag(C.Tag.handover_flag_damage_button).assertIsNotEnabled()
    composeTestRule.onNodeWithText("The deposit was released to Borrower.").assertIsDisplayed()
    composeTestRule.onNodeWithText("The deposit stays held until you decide.").assertDoesNotExist()
    text(C.Tag.handover_deposit_label, "Deposit released")
    text(C.Tag.handover_deposit, "80 PP")
  }

  @Test
  fun onceItemIsFineIsSentWithoutTheBorrowersNameTheDepositIsReleasedToTheBorrower() {
    setContent(check.copy(otherPersonName = "", checkSent = ReturnCheck.ITEM_FINE))

    composeTestRule.onNodeWithText("The deposit was released to the borrower.").assertIsDisplayed()
  }

  @Test
  fun onceDamageIsFlaggedItsButtonSaysSoAndTheDepositStaysHeldUntilTheDisputeIsSettled() {
    setContent(check.copy(checkSent = ReturnCheck.DAMAGE_FLAGGED))

    composeTestRule
        .onNodeWithText(string(R.string.handover_deposit_held_until_settled))
        .assertIsDisplayed()
    text(C.Tag.handover_deposit_label, "Deposit held")
    composeTestRule
        .onNodeWithTag(C.Tag.handover_flag_damage_button)
        .performScrollTo()
        .assertTextEquals(string(R.string.handover_dispute_opened))
    composeTestRule.onNodeWithTag(C.Tag.handover_check_error).assertDoesNotExist()
  }

  @Test
  fun anAnswerRefusedAsTheRentalChangedSaysSoUnderItAndShowsTheOtherAsSent() {
    // "Item is fine" was refused: "Flag damage" was applied first.
    val changed = FailedCheck(ReturnCheck.ITEM_FINE, CheckError.RENTAL_CHANGED)
    setContent(check.copy(failedCheck = changed, checkSent = ReturnCheck.DAMAGE_FLAGGED))

    val error = composeTestRule.onNodeWithTag(C.Tag.handover_check_error).performScrollTo()
    error.assertTextEquals(string(R.string.handover_check_rental_changed))
    text(C.Tag.handover_return_subtitle, string(R.string.handover_deposit_held_until_settled))
    text(C.Tag.handover_deposit_label, "Deposit held")
    val other =
        composeTestRule
            .onNodeWithTag(C.Tag.handover_flag_damage_button)
            .assertTextEquals(string(R.string.handover_dispute_opened))
            .assertIsNotEnabled()
    val button = composeTestRule.onNodeWithTag(C.Tag.handover_item_fine_button)
    button.assertIsNotEnabled()
    // Under the button that failed, so above the other one.
    val bounds = error.getUnclippedBoundsInRoot()
    assertTrue(bounds.top >= button.getUnclippedBoundsInRoot().bottom)
    assertTrue(bounds.bottom <= other.getUnclippedBoundsInRoot().top)
  }

  @Test
  fun offlineOrAfterAFailureTheButtonsShowWhyAndWhen() {
    var uiState by mutableStateOf(check.copy(isOffline = true))
    composeTestRule.setContent {
      HandoverContent(uiState = uiState, onRetry = {}, onAddPhoto = {}, onRetryUpload = {})
    }
    composeTestRule.onNodeWithTag(C.Tag.offline_banner).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.handover_item_fine_button).assertIsNotEnabled()

    uiState = check.copy(failedCheck = FailedCheck(ReturnCheck.ITEM_FINE, CheckError.NOT_SENT))
    composeTestRule.onNodeWithTag(C.Tag.handover_item_fine_button).assertIsEnabled()
    val error = composeTestRule.onNodeWithTag(C.Tag.handover_check_error).performScrollTo()
    error.assertTextEquals(string(R.string.handover_check_failed))
    // An answer that can be sent again leaves the deposit to decide.
    composeTestRule
        .onNodeWithTag(C.Tag.handover_return_subtitle)
        .assertTextEquals(string(R.string.handover_deposit_stays_held))
    // Under "Item is fine", which failed, so above "Flag damage".
    val flagDamage = composeTestRule.onNodeWithTag(C.Tag.handover_flag_damage_button)
    assertTrue(error.getUnclippedBoundsInRoot().bottom <= flagDamage.getUnclippedBoundsInRoot().top)
  }

  @Test
  fun tappingABeforePhotoShowsItFullScreen() {
    setContent(check)

    composeTestRule.onAllNodesWithTag(C.Tag.handover_before_photo).onFirst().performClick()
    text(C.Tag.handover_photo_viewer_label, "Pickup · 16:31")
  }

  // ---------- the borrower waiting ----------

  @Test
  fun theBorrowerWaitsForTheLendersCheckWithTheirDepositHeld() {
    setContent(check.copy(isLender = false, otherPersonName = "Lender"))

    text(C.Tag.handover_other_person, "to Lender")
    text(
        C.Tag.handover_waiting_check,
        "The return was scanned. Lender now checks the item against the pickup photos.",
    )
    text(C.Tag.handover_deposit_label, "Your deposit, held")
    composeTestRule.onNodeWithTag(C.Tag.handover_return_check).assertDoesNotExist()
  }

  @Test
  fun aBorrowerWhoseLenderHasNoNameWaitsForTheLender() {
    setContent(check.copy(isLender = false, otherPersonName = ""))

    text(
        C.Tag.handover_waiting_check,
        "The return was scanned. The lender now checks the item against the pickup photos.",
    )
  }

  // ---------- the whole check, through the ViewModel ----------

  private val rental =
      Rental(
          id = "rental1",
          listingId = "listing1",
          listingTitle = "Camping tent",
          ownerId = "owner",
          ownerName = "Lender",
          borrowerId = "borrower",
          borrowerName = "Borrower",
          startDate = returnDay.minusDays(2),
          endDate = returnDay,
          status = RentalStatus.RETURNED,
          pricePerDay = 15,
          totalPrice = 45,
          pickupArea = "Ecublens",
          dropOffArea = "Renens",
          createdAt = Instant.parse("2026-10-01T09:30:00Z"),
      )

  /** The rentals, with [live] standing for [rental] as the server changes it. */
  private class LiveRental(initial: Rental, base: RentalRepository) : RentalRepository by base {
    val live = MutableStateFlow<Rental?>(initial)

    override fun observeRental(id: String): Flow<Rental?> = live
  }

  /**
   * The ViewModel of the returned [rental], seen by its lender, with [handovers], [rentals] and
   * [disputes].
   */
  private fun lenderViewModel(
      handovers: FakeHandoverRepository,
      rentals: RentalRepository = FakeRentalRepository(listOf(rental)),
      disputes: FakeDisputeRepository = FakeDisputeRepository(currentUid = { "owner" }),
  ): HandoverViewModel {
    return HandoverViewModel(
        rental.id,
        rentals,
        handovers,
        disputes,
        FakeAuthRepository(signedInUser = AuthUser("owner", "lender@epfl.ch", "Lender")),
        FakeConnectivityRepository(),
        ServerClock(rentals, InMemoryServerClockStore(), bootCount = { 0 }),
    )
  }

  @Test
  fun aReturnedRentalOpensTheLendersCheckFromTheViewModel() {
    val handovers = FakeHandoverRepository(currentUid = "owner")
    handovers.photos =
        photos(3, HandoverPhase.PICKUP).map { StoredPhoto(rental.id, "owner", it) } +
            photos(2, HandoverPhase.RETURN).map { StoredPhoto(rental.id, "borrower", it) }
    val viewModel = lenderViewModel(handovers)
    composeTestRule.setContent { HandoverScreen(viewModel) }

    composeTestRule.onNodeWithTag(C.Tag.handover_return_check).assertIsDisplayed()
    composeTestRule.onAllNodesWithTag(C.Tag.handover_before_photo).assertCountEquals(3)
    composeTestRule.onNodeWithTag(C.Tag.handover_no_after_photos).assertExists()
  }

  /** Slides the knob of the armed answer to the end. */
  private fun slide() {
    val width = composeTestRule.onNodeWithTag(C.Tag.handover_slide).fetchSemanticsNode().size.width
    composeTestRule
        .onNodeWithTag(C.Tag.handover_slide_knob, useUnmergedTree = true)
        .performTouchInput { swipeRight(startX = centerX, endX = centerX + width) }
  }

  /** Taps the button tagged [tag], then slides its knob to the end. */
  private fun armAndSlide(tag: String) {
    composeTestRule.onNodeWithTag(tag).performScrollTo().performClick()
    slide()
  }

  @Test
  fun theLenderRetriesAnAnswerWhoseReplyWasLostThenSeesItSentAndTheDepositReleased() {
    val handovers =
        FakeHandoverRepository(currentUid = "owner", confirmFailure = RuntimeException("lost"))
    handovers.photos = photos(3, HandoverPhase.PICKUP).map { StoredPhoto(rental.id, "owner", it) }
    val rentals = LiveRental(rental, FakeRentalRepository(listOf(rental)))
    composeTestRule.setContent { HandoverScreen(lenderViewModel(handovers, rentals)) }
    composeTestRule.onAllNodesWithTag(C.Tag.handover_before_photo).assertCountEquals(3)

    armAndSlide(C.Tag.handover_item_fine_button)
    // The server closed the rental, but its reply was lost: the lender keeps the check and the
    // error, with the answer armed again.
    composeTestRule.runOnIdle { rentals.live.value = rental.copy(status = RentalStatus.CLOSED) }
    composeTestRule.onNodeWithTag(C.Tag.handover_check_error).performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.handover_slide).assertIsDisplayed()
    composeTestRule.runOnIdle { assertEquals(emptyList<String>(), handovers.confirmedReturns) }

    handovers.confirmFailure = null
    slide()
    composeTestRule.onNodeWithTag(C.Tag.handover_check_error).assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(C.Tag.handover_item_fine_button)
        .performScrollTo()
        .assertTextEquals(string(R.string.handover_deposit_released))
        .assertIsNotEnabled()
    composeTestRule.onNodeWithTag(C.Tag.handover_flag_damage_button).assertIsNotEnabled()
    composeTestRule.onNodeWithText("The deposit was released to Borrower.").assertExists()
    text(C.Tag.handover_deposit_label, "Deposit released")
    composeTestRule.runOnIdle { assertEquals(listOf(rental.id), handovers.confirmedReturns) }
  }

  @Test
  fun aLostItemIsFineThenAFlagDamageRefusedAsTheRentalMovedOnShowTheDepositReleased() {
    val handovers =
        FakeHandoverRepository(currentUid = "owner", confirmFailure = IOException("dropped"))
    val disputes =
        FakeDisputeRepository(currentUid = { "owner" }, failure = RentalChangedException())
    val rentals = LiveRental(rental, FakeRentalRepository(listOf(rental)))
    composeTestRule.setContent {
      HandoverScreen(lenderViewModel(handovers, rentals, disputes = disputes))
    }

    armAndSlide(C.Tag.handover_item_fine_button)
    composeTestRule
        .onNodeWithTag(C.Tag.handover_check_error)
        .performScrollTo()
        .assertTextEquals(string(R.string.handover_check_failed))
    // The server applied "Item is fine" and closed the rental, but its reply was lost.
    composeTestRule.runOnIdle { rentals.live.value = rental.copy(status = RentalStatus.CLOSED) }

    // Tapping the other answer arms it instead; the error stays until it is sent, and the server
    // refuses it, as the rental moved on: "Item is fine" was applied, so the deposit was released.
    armAndSlide(C.Tag.handover_flag_damage_button)
    composeTestRule
        .onNodeWithTag(C.Tag.handover_check_error)
        .performScrollTo()
        .assertTextEquals(string(R.string.handover_check_rental_changed))
    composeTestRule.onNodeWithTag(C.Tag.handover_slide).assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(C.Tag.handover_item_fine_button)
        .assertTextEquals(string(R.string.handover_deposit_released))
        .assertIsNotEnabled()
    composeTestRule.onNodeWithTag(C.Tag.handover_flag_damage_button).assertIsNotEnabled()
    text(C.Tag.handover_return_subtitle, "The deposit was released to Borrower.")
    text(C.Tag.handover_deposit_label, "Deposit released")
    composeTestRule.runOnIdle { assertEquals(emptyList<String>(), handovers.confirmedReturns) }
  }
}
