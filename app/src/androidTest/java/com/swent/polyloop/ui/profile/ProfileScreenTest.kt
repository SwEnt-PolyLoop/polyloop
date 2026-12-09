// Made with Claude.

package com.swent.polyloop.ui.profile

import android.net.Uri
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.width
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.swent.polyloop.R
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.auth.AuthResult
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.auth.FakeAuthRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.listing.BookedRange
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingAddresses
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingRepository
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.Review
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.createlisting.UnusedListingRepository
import com.swent.polyloop.ui.theme.PolyLoopTheme
import com.swent.polyloop.utils.FakePhotoServerRule
import com.swent.polyloop.utils.assertNoOfflineBanner
import com.swent.polyloop.utils.assertOfflineBannerAbove
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ProfileScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  // Keeps the example.com listing photos off the network.
  @get:Rule val fakePhotoServer = FakePhotoServerRule()

  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  private val john =
      UserProfile(
          uid = "me",
          name = "John",
          averageRating = 4.5,
          reviewCount = 2,
      )

  private fun listing(
      id: String,
      status: ListingStatus = ListingStatus.PUBLISHED,
      ownerId: String = "me",
  ) =
      Listing(
          id = id,
          ownerId = ownerId,
          title = "Item $id",
          description = "Description of $id",
          category = ListingCategory.OTHER,
          photoUrls = List(3) { "https://example.com/$id-$it.jpg" },
          pricePerDay = 10,
          itemValue = 100,
          availableFrom = LocalDate.of(2026, 10, 1),
          availableTo = LocalDate.of(2026, 10, 31),
          status = status,
          pickupArea = "Ecublens",
      )

  private val tent = listing("tent")

  private val ownProfile =
      ProfileUiState(
          isOwnProfile = true,
          profile = john,
          listings = listOf(MyListing(tent, ListingRentalState.AVAILABLE)),
          isLoading = false,
      )

  private val jane = UserProfile(uid = "jane", name = "Jane")

  // Someone else's rentals are not read, so their listings do not know where they stand.
  private val janesProfile =
      ProfileUiState(
          isOwnProfile = false,
          profile = jane,
          listings = listOf(MyListing(listing("bike", ownerId = "jane"), rentalState = null)),
          isLoading = false,
      )

  private var openedListing: String? = null
  private var signOutClicks = 0
  private var editClicks = 0
  private var retryClicks = 0
  private var retryListingsClicks = 0
  private var retryReviewsClicks = 0

  private fun setContent(state: ProfileUiState) = setContent { state }

  /** Shows [state], read again whenever a state it reads changes. */
  private fun setContent(state: () -> ProfileUiState) {
    composeTestRule.setContent {
      PolyLoopTheme {
        ProfileContent(
            uiState = state(),
            onListingClick = { openedListing = it },
            onEditProfile = { editClicks++ },
            onSignOut = { signOutClicks++ },
            onRetry = { retryClicks++ },
            onRetryListings = { retryListingsClicks++ },
            onRetryReviews = { retryReviewsClicks++ },
            today = LocalDate.of(2026, 12, 2),
            zone = ZoneId.of("Europe/Zurich"),
        )
      }
    }
  }

  private fun node(tag: String) = composeTestRule.onNodeWithTag(tag)

  // ---------- own profile ----------

  @Test
  fun ownProfileShowsTheHeaderMyListingsAndSignOut() {
    setContent(ownProfile)

    node(C.Tag.profile_avatar).assertTextEquals("J")
    node(C.Tag.profile_name).assertTextEquals("John")
    node(C.Tag.profile_rating)
        .assertTextEquals(context.resources.getQuantityString(R.plurals.profile_rating, 2, 4.5, 2))
    node(C.Tag.profile_listings_title).assertIsDisplayed()
    node(C.Tag.profile_listing_ + "tent").assertIsDisplayed()
    node(C.Tag.profile_sign_out_button).performScrollTo().assertIsDisplayed()
  }

  @Test
  fun listingsShowTheirCountAndWhereEachStands() {
    setContent(
        ownProfile.copy(
            listings =
                listOf(
                    MyListing(tent, ListingRentalState.ON_LOAN),
                    MyListing(listing("bike"), ListingRentalState.REQUESTED),
                )
        )
    )

    // The clickable row merges its texts, so the pill is found in the unmerged tree.
    fun pillOf(id: String) =
        composeTestRule.onNodeWithTag(C.Tag.profile_listing_status_ + id, useUnmergedTree = true)

    node(C.Tag.profile_listings_count).assertTextEquals("2 / ${Listing.MAX_LISTINGS_PER_USER}")
    pillOf("tent").assertTextEquals(context.getString(R.string.profile_listing_status_on_loan))
    pillOf("bike").assertTextEquals(context.getString(R.string.rental_status_requested))
  }

  @Test
  fun ownListingsAtTheLimitReadTheMostOutOfTheMost() {
    val max = Listing.MAX_LISTINGS_PER_USER
    setContent(
        ownProfile.copy(
            listings = List(max) { MyListing(listing("item$it"), ListingRentalState.AVAILABLE) }
        )
    )

    node(C.Tag.profile_listings_count).assertTextEquals("$max / $max")
  }

  @Test
  fun draftShowsItsLabelInsteadOfAvailableButARentalUnderWayWins() {
    fun draft(id: String) = listing(id, ListingStatus.DRAFT)
    setContent(
        ownProfile.copy(
            listings =
                listOf(
                    MyListing(draft("tent"), ListingRentalState.AVAILABLE),
                    MyListing(draft("bike"), ListingRentalState.ON_LOAN),
                )
        )
    )

    fun tagged(tag: String) = composeTestRule.onNodeWithTag(tag, useUnmergedTree = true)

    tagged(C.Tag.profile_listing_draft_ + "tent")
        .assertTextEquals(context.getString(R.string.profile_listing_status_draft))
    tagged(C.Tag.profile_listing_status_ + "tent").assertDoesNotExist()
    tagged(C.Tag.profile_listing_draft_ + "bike").assertDoesNotExist()
    tagged(C.Tag.profile_listing_status_ + "bike")
        .assertTextEquals(context.getString(R.string.profile_listing_status_on_loan))
  }

  @Test
  fun loadingListingsShowsASpinnerUnderTheProfile() {
    setContent(ownProfile.copy(listings = emptyList(), listingsLoading = true))

    node(C.Tag.profile_name).assertIsDisplayed()
    node(C.Tag.profile_listings_loading).assertIsDisplayed()
    node(C.Tag.profile_listings_count).assertDoesNotExist()
    node(C.Tag.profile_listings_empty).assertDoesNotExist()
  }

  @Test
  fun listingsErrorShowsAGenericMessageUnderTheProfileAndRetries() {
    setContent(ownProfile.copy(listings = emptyList(), listingsError = true))

    node(C.Tag.profile_name).assertIsDisplayed()
    node(C.Tag.profile_listings_error)
        .assertTextEquals(context.getString(R.string.profile_listings_error))
    node(C.Tag.profile_listings_retry_button).performClick()

    assertEquals(1, retryListingsClicks)
    assertEquals(0, retryClicks)
  }

  @Test
  fun staleListingsStayShownWithANoteUnderThem() {
    setContent(ownProfile.copy(listingsStale = true))

    node(C.Tag.profile_listing_ + "tent").assertIsDisplayed()
    node(C.Tag.profile_listings_stale)
        .assertTextEquals(context.getString(R.string.profile_listings_stale))
  }

  @Test
  fun staleWithNoListingShowsTheShortNoteUnderTheEmptyText() {
    setContent(ownProfile.copy(listings = emptyList(), listingsStale = true))

    node(C.Tag.profile_listings_empty).assertIsDisplayed()
    node(C.Tag.profile_listings_stale)
        .assertTextEquals(context.getString(R.string.profile_listings_stale_empty))
  }

  @Test
  fun tappingAListingOpensIt() {
    setContent(ownProfile)

    node(C.Tag.profile_listing_ + "tent").performClick()

    assertEquals("tent", openedListing)
  }

  @Test
  fun signOutButtonSignsOut() {
    setContent(ownProfile)

    node(C.Tag.profile_sign_out_button).performScrollTo().performClick()

    assertEquals(1, signOutClicks)
  }

  @Test
  fun ownProfileWithoutListingsSaysSo() {
    setContent(ownProfile.copy(listings = emptyList()))

    node(C.Tag.profile_listings_empty).assertIsDisplayed()
    node(C.Tag.profile_listings_count).assertDoesNotExist()
  }

  // ---------- someone else's profile ----------

  @Test
  fun otherProfileShowsTheirListingsWithoutPillsEditOrSignOut() {
    setContent(janesProfile)

    node(C.Tag.profile_name).assertTextEquals("Jane")
    node(C.Tag.profile_listings_title)
        .assertTextEquals(context.getString(R.string.profile_other_listings))
    node(C.Tag.profile_listings_count).assertTextEquals("1")
    node(C.Tag.profile_listing_ + "bike").assertIsDisplayed()
    // The clickable row merges its texts, so the pills are looked for in the unmerged tree.
    composeTestRule
        .onNodeWithTag(C.Tag.profile_listing_status_ + "bike", useUnmergedTree = true)
        .assertDoesNotExist()
    composeTestRule
        .onNodeWithTag(C.Tag.profile_listing_draft_ + "bike", useUnmergedTree = true)
        .assertDoesNotExist()
    node(C.Tag.profile_sign_out_button).assertDoesNotExist()
    node(C.Tag.profile_edit_button).assertDoesNotExist()
  }

  @Test
  fun otherProfileWithoutListingsSaysTheyHaveNone() {
    setContent(janesProfile.copy(listings = emptyList()))

    node(C.Tag.profile_listings_empty)
        .assertTextEquals(context.getString(R.string.profile_other_no_listings, "Jane"))
    node(C.Tag.profile_listings_count).assertDoesNotExist()
  }

  @Test
  fun otherProfileWithoutNameOrListingsSaysThisUserHasNone() {
    setContent(janesProfile.copy(profile = jane.copy(name = " "), listings = emptyList()))

    node(C.Tag.profile_listings_empty)
        .assertTextEquals(context.getString(R.string.profile_other_no_listings_unnamed))
  }

  @Test
  fun otherProfileListingsErrorIsNotAboutYourListingsAndRetries() {
    setContent(janesProfile.copy(listings = emptyList(), listingsError = true))

    node(C.Tag.profile_listings_error)
        .assertTextEquals(context.getString(R.string.profile_other_listings_error))
    node(C.Tag.profile_listings_retry_button).performClick()

    assertEquals(1, retryListingsClicks)
    assertEquals(0, retryClicks)
  }

  @Test
  fun otherProfileStaleListingsStayShownWithTheirNote() {
    setContent(janesProfile.copy(listingsStale = true))

    node(C.Tag.profile_listing_ + "bike").assertIsDisplayed()
    node(C.Tag.profile_listings_stale)
        .assertTextEquals(context.getString(R.string.profile_other_listings_stale))
  }

  @Test
  fun otherProfileStaleWithNoListingShowsTheShortNoteUnderTheEmptyText() {
    setContent(janesProfile.copy(listings = emptyList(), listingsStale = true))

    node(C.Tag.profile_listings_empty).assertIsDisplayed()
    node(C.Tag.profile_listings_stale)
        .assertTextEquals(context.getString(R.string.profile_other_listings_stale_empty))
  }

  @Test
  fun otherProfileOfflineSaysTheListingsAreUnavailableInsteadOfShowingThem() {
    // The listings read before going offline stay in the state, but are not shown.
    setContent(janesProfile.copy(listingsOffline = true))

    node(C.Tag.profile_listings_title)
        .assertTextEquals(context.getString(R.string.profile_other_listings))
    node(C.Tag.profile_listings_offline)
        .assertTextEquals(context.getString(R.string.profile_other_listings_offline))
    node(C.Tag.profile_listing_ + "bike").assertDoesNotExist()
    node(C.Tag.profile_listings_count).assertDoesNotExist()
    node(C.Tag.profile_listings_empty).assertDoesNotExist()
    node(C.Tag.profile_listings_retry_button).assertDoesNotExist()
  }

  // ---------- rating stars in the header ----------

  private fun headerStars(average: Double, count: Int = 12, base: ProfileUiState = ownProfile) =
      setContent(base.copy(profile = john.copy(averageRating = average, reviewCount = count)))

  private fun assertHeaderStars(filled: Int) =
      node(C.Tag.profile_rating_stars)
          .assert(
              hasContentDescription(
                  context.resources.getQuantityString(
                      R.plurals.profile_review_stars,
                      filled,
                      filled,
                  )
              )
          )

  @Test
  fun anAverageOfFourPointEightFillsFiveStarsInTheHeader() {
    headerStars(4.8)

    assertHeaderStars(filled = 5)
    node(C.Tag.profile_rating).assertIsDisplayed()
  }

  @Test
  fun anAverageOfThreeFillsThreeStarsAndLeavesTwoEmpty() {
    headerStars(3.0)

    assertHeaderStars(filled = 3)
  }

  @Test
  fun anAverageOfTwoPointFiveRoundsUpToThreeStars() {
    headerStars(2.5)

    assertHeaderStars(filled = 3)
  }

  @Test
  fun otherProfilesHeaderShowsTheSameStars() {
    headerStars(4.4, base = janesProfile)

    assertHeaderStars(filled = 4)
  }

  /** Checks that [filled] stars are drawn filled and the others empty, under [starsTag]. */
  private fun assertDrawnStars(starsTag: String, filled: Int) {
    for ((tag, count) in
        listOf(C.Tag.profile_star_filled to filled, C.Tag.profile_star_empty to 5 - filled)) {
      composeTestRule
          .onAllNodes(
              hasTestTag(tag) and hasAnyAncestor(hasTestTag(starsTag)),
              useUnmergedTree = true,
          )
          .assertCountEquals(count)
    }
  }

  @Test
  fun theHeaderAndAReviewRowDrawAsManyFilledStarsAsTheRating() {
    var stars by mutableStateOf(0)
    setContent {
      ownProfile.copy(
          profile = john.copy(averageRating = stars.toDouble(), reviewCount = 12),
          reviews = listOf(review("r1", stars = stars)),
      )
    }

    for (rating in 0..5) {
      stars = rating
      composeTestRule.waitForIdle()

      assertDrawnStars(C.Tag.profile_rating_stars, filled = rating)
      assertDrawnStars(C.Tag.profile_review_stars_ + "r1", filled = rating)
    }
  }

  @Test
  fun noReviewsDrawsNoStarsInTheHeader() {
    headerStars(average = 0.0, count = 0)

    node(C.Tag.profile_rating_stars).assertDoesNotExist()
    node(C.Tag.profile_rating).assertTextEquals(context.getString(R.string.profile_no_reviews))
  }

  @Test
  fun theHeaderStarsSitLeftOfTheRatingTextWithAnEightDpGap() {
    headerStars(4.8)

    val stars = node(C.Tag.profile_rating_stars).getUnclippedBoundsInRoot()
    val text = node(C.Tag.profile_rating).getUnclippedBoundsInRoot()
    assertEquals(8f, (text.left - stars.right).value, 0.5f)
    // 5 stars of 15 dp and 4 gaps of 2 dp; the tolerance covers the rounding to whole pixels.
    assertEquals(83f, stars.width.value, 1.5f)
  }

  // ---------- reviews ----------

  private fun review(
      rentalId: String,
      authorName: String = "Alice",
      stars: Int = 4,
      itemTitle: String = "Projector",
      createdAt: String = "2026-10-02T10:00:00Z",
  ) =
      Review(
          rentalId = rentalId,
          authorId = "author-$rentalId",
          authorName = authorName,
          stars = stars,
          itemTitle = itemTitle,
          createdAt = Instant.parse(createdAt),
      )

  private fun detailOf(rentalId: String) = node(C.Tag.profile_review_detail_ + rentalId)

  private fun assertReviewsCardIsBelowTheListingsCard() {
    val listingsBottom = node(C.Tag.profile_listings_card).getUnclippedBoundsInRoot().bottom
    val reviewsTop = node(C.Tag.profile_reviews_card).getUnclippedBoundsInRoot().top
    assertTrue(reviewsTop >= listingsBottom)
    node(C.Tag.profile_reviews_title).assertTextEquals(context.getString(R.string.profile_reviews))
  }

  @Test
  fun ownProfileShowsTheReviewsCardBelowMyListings() {
    setContent(ownProfile)

    assertReviewsCardIsBelowTheListingsCard()
  }

  @Test
  fun otherProfileShowsTheReviewsCardBelowTheirListings() {
    setContent(janesProfile)

    assertReviewsCardIsBelowTheListingsCard()
  }

  @Test
  fun aReviewRowShowsTheInitialTheNameTheItemAndDateAndTheStars() {
    setContent(ownProfile.copy(reviews = listOf(review("r1", stars = 4))))

    node(C.Tag.profile_review_ + "r1").performScrollTo().assertIsDisplayed()
    node(C.Tag.profile_review_name_ + "r1").assertTextEquals("Alice")
    detailOf("r1").assertTextEquals("Projector · 2 Oct")
    node(C.Tag.profile_review_stars_ + "r1")
        .assert(
            hasContentDescription(
                context.resources.getQuantityString(R.plurals.profile_review_stars, 4, 4)
            )
        )
    composeTestRule
        .onNode(
            hasTestTag(C.Tag.profile_avatar) and
                hasAnyAncestor(hasTestTag(C.Tag.profile_review_ + "r1")),
            useUnmergedTree = true,
        )
        .assertTextEquals("A")
  }

  @Test
  fun reviewsShowInTheOrderTheyAreGiven() {
    setContent(ownProfile.copy(reviews = listOf(review("new", "Zoe"), review("old", "Bob"))))

    val top = { id: String -> node(C.Tag.profile_review_ + id).getUnclippedBoundsInRoot().top }
    node(C.Tag.profile_review_ + "old").performScrollTo()
    assertTrue(top("new") < top("old"))
  }

  @Test
  fun theYearShowsOnlyWhenItIsNotThisYear() {
    setContent(
        ownProfile.copy(
            reviews =
                listOf(
                    review("now", createdAt = "2026-10-02T10:00:00Z"),
                    review("before", createdAt = "2025-09-21T10:00:00Z"),
                )
        )
    )

    detailOf("now").performScrollTo().assertTextEquals("Projector · 2 Oct")
    detailOf("before").performScrollTo().assertTextEquals("Projector · 21 Sep 2025")
  }

  @Test
  fun theDayIsWorkedOutInTheGivenZone() {
    // 23:30 UTC on 1 Oct is already 2 Oct in Zurich.
    setContent(ownProfile.copy(reviews = listOf(review("r1", createdAt = "2026-10-01T23:30:00Z"))))

    detailOf("r1").performScrollTo().assertTextEquals("Projector · 2 Oct")
  }

  @Test
  fun aReviewWithoutAnItemShowsOnlyTheDate() {
    setContent(ownProfile.copy(reviews = listOf(review("r1", itemTitle = ""))))

    detailOf("r1").performScrollTo().assertTextEquals("2 Oct")
  }

  @Test
  fun aReviewWithoutAuthorNameShowsNoNameYetAndTheHeadersFallbackInitial() {
    setContent(ownProfile.copy(reviews = listOf(review("r1", authorName = "  "))))

    node(C.Tag.profile_review_name_ + "r1")
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.profile_name_placeholder))
    composeTestRule
        .onNode(
            hasTestTag(C.Tag.profile_avatar) and
                hasAnyAncestor(hasTestTag(C.Tag.profile_review_ + "r1")),
            useUnmergedTree = true,
        )
        .assertTextEquals("?")
  }

  @Test
  fun noReviewsSaysSoInTheCardAndKeepsTheHeader() {
    setContent(ownProfile)

    node(C.Tag.profile_reviews_empty)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.profile_no_reviews))
    node(C.Tag.profile_rating).assertIsDisplayed()
  }

  @Test
  fun loadingReviewsShowsASpinnerInTheCardOnly() {
    setContent(ownProfile.copy(reviewsLoading = true))

    node(C.Tag.profile_reviews_loading).performScrollTo().assertIsDisplayed()
    node(C.Tag.profile_reviews_empty).assertDoesNotExist()
    node(C.Tag.profile_name).assertIsDisplayed()
    node(C.Tag.profile_listing_ + "tent").assertIsDisplayed()
  }

  @Test
  fun reviewsErrorShowsAMessageWithoutHidingTheProfileAndRetries() {
    setContent(ownProfile.copy(reviewsError = true))

    node(C.Tag.profile_reviews_error)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.profile_reviews_error))
    node(C.Tag.profile_name).assertIsDisplayed()
    node(C.Tag.profile_listing_ + "tent").assertIsDisplayed()
    node(C.Tag.profile_reviews_retry_button).performClick()
    assertEquals(1, retryReviewsClicks)
    assertEquals(0, retryClicks)
  }

  @Test
  fun offlineSaysTheReviewsAreUnavailableInsteadOfShowingThem() {
    setContent(janesProfile.copy(reviews = listOf(review("r1")), reviewsOffline = true))

    node(C.Tag.profile_reviews_offline)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.profile_reviews_offline))
    node(C.Tag.profile_review_ + "r1").assertDoesNotExist()
    node(C.Tag.profile_reviews_empty).assertDoesNotExist()
    node(C.Tag.profile_reviews_retry_button).assertDoesNotExist()
  }

  @Test
  fun editProfileAndSignOutSitSideBySideAboveMyListings() {
    setContent(ownProfile)

    val edit = node(C.Tag.profile_edit_button).getUnclippedBoundsInRoot()
    val signOut = node(C.Tag.profile_sign_out_button).getUnclippedBoundsInRoot()
    val listingsTitle = node(C.Tag.profile_listings_title).getUnclippedBoundsInRoot()

    // One row: same top, Edit profile on the left, both as wide.
    assertEquals(edit.top, signOut.top)
    assertTrue(edit.right <= signOut.left)
    // Within 1 dp: splitting the row in two can round each half differently.
    assertEquals(edit.width.value, signOut.width.value, 1f)
    // The row comes before "My listings".
    assertTrue(edit.bottom <= listingsTitle.top)
  }

  @Test
  fun editProfileButtonOpensEditProfile() {
    setContent(ownProfile)

    node(C.Tag.profile_edit_button)
        .performScrollTo()
        .assertTextEquals(context.getString(R.string.profile_edit))
        .performClick()

    composeTestRule.runOnIdle {
      assertEquals(1, editClicks)
      assertEquals(0, signOutClicks)
    }
  }

  @Test
  fun aProfilePhotoThatNoLongerLoadsShowsTheInitial() {
    // e.g. a URL that stopped working because a newer photo replaced it
    setContent(ownProfile.copy(profile = john.copy(photoUrl = "file:///data/missing.jpg")))

    composeTestRule.waitUntil(5_000) {
      composeTestRule.onAllNodesWithTag(C.Tag.profile_avatar).fetchSemanticsNodes().isNotEmpty()
    }
    node(C.Tag.profile_avatar).assertTextEquals("J")
  }

  @Test
  fun profileWithoutNameOrReviewsShowsPlaceholders() {
    setContent(ownProfile.copy(profile = UserProfile(uid = "me", name = " ")))

    node(C.Tag.profile_avatar).assertTextEquals("?")
    node(C.Tag.profile_name).assertTextEquals(context.getString(R.string.profile_name_placeholder))
    node(C.Tag.profile_rating).assertTextEquals(context.getString(R.string.profile_no_reviews))
  }

  // ---------- loading, errors, not found ----------

  @Test
  fun loadingShowsASpinner() {
    setContent(ProfileUiState(isLoading = true))

    node(C.Tag.profile_loading).assertIsDisplayed()
    node(C.Tag.profile_name).assertDoesNotExist()
  }

  @Test
  fun offlineBannerShowsOnlyWhileOffline() {
    var state by mutableStateOf(ownProfile.copy(isOffline = true))
    setContent { state }

    assertOfflineBannerAbove(composeTestRule, C.Tag.profile_avatar)
    node(C.Tag.profile_name).assertTextEquals("John")
    node(C.Tag.profile_listing_ + "tent").assertIsDisplayed()

    state = ownProfile

    assertNoOfflineBanner(composeTestRule)
  }

  @Test
  fun loadingShowsTheSpinnerUnderTheOfflineBanner() {
    setContent(ProfileUiState(isLoading = true, isOffline = true))

    node(C.Tag.profile_loading).assertIsDisplayed()
    assertOfflineBannerAbove(composeTestRule, C.Tag.profile_loading)
  }

  @Test
  fun errorShowsTheMessageAndRetries() {
    setContent(ProfileUiState(isLoading = false, errorMsg = "No connection"))

    node(C.Tag.profile_error).assertTextEquals("No connection")
    node(C.Tag.profile_retry_button).performClick()

    assertEquals(1, retryClicks)
    // Someone else's profile: nothing to sign out of from here.
    node(C.Tag.profile_sign_out_button).assertDoesNotExist()
  }

  @Test
  fun theOwnProfileThatCannotLoadOffersSignOutUnderRetry() {
    setContent(ProfileUiState(isOwnProfile = true, isLoading = false, errorMsg = ""))

    node(C.Tag.profile_retry_button).assertIsDisplayed()
    node(C.Tag.profile_sign_out_button).performClick()

    assertEquals(1, signOutClicks)
  }

  @Test
  fun theOwnMissingProfileOffersSignOut() {
    setContent(ProfileUiState(isOwnProfile = true, isLoading = false, profileNotFound = true))

    node(C.Tag.profile_not_found).assertIsDisplayed()
    node(C.Tag.profile_sign_out_button).performClick()

    assertEquals(1, signOutClicks)
  }

  @Test
  fun blankErrorShowsAGenericMessage() {
    setContent(ProfileUiState(isLoading = false, errorMsg = ""))

    node(C.Tag.profile_error).assertTextEquals(context.getString(R.string.profile_error_fallback))
  }

  @Test
  fun missingProfileSaysItDoesNotExist() {
    setContent(ProfileUiState(isLoading = false, profileNotFound = true))

    node(C.Tag.profile_not_found).assertIsDisplayed()
    node(C.Tag.profile_sign_out_button).assertDoesNotExist()
  }

  // ---------- with the ViewModel ----------

  @Test
  fun signingOutFromTheScreenCallsOnSignedOut() {
    var signedOut = false
    val auth =
        object : AuthRepository {
          var user: AuthUser? = AuthUser(uid = "me", email = "john@epfl.ch", name = "John")

          override suspend fun signUp(name: String, email: String, password: String) =
              AuthResult.Success(Unit)

          override suspend fun signIn(email: String, password: String): AuthResult<AuthUser> =
              AuthResult.Success(user!!)

          override suspend fun resendVerificationEmail(email: String, password: String) =
              AuthResult.Success(Unit)

          override fun getCurrentUser(): AuthUser? = user

          override fun signOut() {
            user = null
          }
        }
    val viewModel =
        ProfileViewModel(
            null,
            FakeProfileRepository(listOf(john)),
            ownListings(),
            FakeRentalRepository(),
            auth,
            FakeConnectivityRepository(),
        )
    composeTestRule.setContent {
      PolyLoopTheme {
        ProfileScreen(
            viewModel = viewModel,
            onListingClick = {},
            onEditProfile = {},
            onSignedOut = { signedOut = true },
        )
      }
    }

    node(C.Tag.profile_sign_out_button).performScrollTo().performClick()
    composeTestRule.waitForIdle()

    assertTrue(signedOut)
    assertEquals(null, auth.getCurrentUser())
  }

  @Test
  fun comingBackToTheScreenLoadsTheListingsAgain() {
    var reads = 0
    val owner =
        object : LifecycleOwner {
          override val lifecycle = LifecycleRegistry(this)
        }
    composeTestRule.runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
    val viewModel =
        ProfileViewModel(
            null,
            FakeProfileRepository(listOf(john)),
            ownListings(onRead = { reads++ }),
            FakeRentalRepository(),
            FakeAuthRepository(
                signedInUser = AuthUser(uid = "me", email = "john@epfl.ch", name = "John")
            ),
            FakeConnectivityRepository(),
        )
    var shown by mutableStateOf(true)
    composeTestRule.setContent {
      CompositionLocalProvider(LocalLifecycleOwner provides owner) {
        PolyLoopTheme {
          if (shown)
              ProfileScreen(viewModel, onListingClick = {}, onEditProfile = {}, onSignedOut = {})
        }
      }
    }
    composeTestRule.runOnIdle { assertEquals(1, reads) }

    // Like Navigation opening Listing detail: the screen leaves the composition, then comes back.
    composeTestRule.runOnUiThread {
      owner.lifecycle.currentState = Lifecycle.State.CREATED
      shown = false
    }
    composeTestRule.waitForIdle()
    composeTestRule.runOnUiThread {
      owner.lifecycle.currentState = Lifecycle.State.RESUMED
      shown = true
    }

    composeTestRule.runOnIdle { assertEquals(2, reads) }
  }

  @Test
  fun retryOnTheScreenLoadsTheListingsAfterAnError() {
    var failure: Throwable? = IllegalStateException("No connection")
    val viewModel =
        ProfileViewModel(
            null,
            FakeProfileRepository(listOf(john)),
            ownListings(failure = { failure }),
            FakeRentalRepository(),
            FakeAuthRepository(
                signedInUser = AuthUser(uid = "me", email = "john@epfl.ch", name = "John")
            ),
            FakeConnectivityRepository(),
        )
    composeTestRule.setContent {
      PolyLoopTheme {
        ProfileScreen(viewModel, onListingClick = {}, onEditProfile = {}, onSignedOut = {})
      }
    }
    composeTestRule.waitUntil(5_000) {
      composeTestRule
          .onAllNodesWithTag(C.Tag.profile_listings_retry_button)
          .fetchSemanticsNodes()
          .isNotEmpty()
    }

    failure = null
    node(C.Tag.profile_listings_retry_button).performClick()

    composeTestRule.waitUntil(5_000) {
      composeTestRule
          .onAllNodesWithTag(C.Tag.profile_listing_ + "tent")
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    node(C.Tag.profile_listings_error).assertDoesNotExist()
  }

  /**
   * A listing repository holding only [tent], calling [onRead] at each read of the own listings,
   * which fails with [failure] while it gives one.
   */
  private fun ownListings(onRead: () -> Unit = {}, failure: () -> Throwable? = { null }) =
      object : ListingRepository by UnusedListingRepository() {
        override suspend fun getAllListings() = Result.success(emptyList<Listing>())

        override suspend fun getListing(id: String) = Result.success<Listing?>(null)

        override suspend fun getListingsByOwner(
            ownerId: String,
            fromServer: Boolean,
        ): Result<List<Listing>> {
          onRead()
          return failure()?.let { Result.failure(it) } ?: Result.success(listOf(tent))
        }

        override suspend fun getBookedRanges(id: String) = Result.success(emptyList<BookedRange>())

        override suspend fun createListing(
            listing: Listing,
            addresses: ListingAddresses,
            photos: List<Uri>,
        ): Result<String> = error("Not used in these tests")
      }
}
