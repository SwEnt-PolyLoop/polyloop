// Edited with Claude.

package com.swent.polyloop

import android.Manifest
import android.net.Uri
import android.view.View
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.percentOffset
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.swent.polyloop.model.RepositoryProvider
import com.swent.polyloop.model.auth.AuthError
import com.swent.polyloop.model.auth.AuthRepository
import com.swent.polyloop.model.auth.AuthResult
import com.swent.polyloop.model.auth.AuthUser
import com.swent.polyloop.model.chat.Conversation
import com.swent.polyloop.model.chat.FakeChatRepository
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.dispute.Dispute
import com.swent.polyloop.model.dispute.DisputeStage
import com.swent.polyloop.model.dispute.FakeDisputeRepository
import com.swent.polyloop.model.dispute.Proposal
import com.swent.polyloop.model.handover.FakeHandoverRepository
import com.swent.polyloop.model.listing.BookedRange
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingAddresses
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingRepository
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.profile.FakeProfileRepository
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.model.rental.FakeRentalRepository
import com.swent.polyloop.model.rental.InMemoryServerClockStore
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.model.wallet.FakeWalletRepository
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.listingdetail.ListingDetailViewModel
import com.swent.polyloop.ui.navigation.NavigationActions
import com.swent.polyloop.ui.navigation.Screen
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PolyLoopAppTest {

  // Browse asks for the coarse location when it is not granted; granted here, no dialog opens.
  @get:Rule(order = 0)
  val locationPermissionRule = GrantPermissionRule.grant(Manifest.permission.ACCESS_COARSE_LOCATION)

  @get:Rule val composeTestRule = createComposeRule()

  private lateinit var navController: NavHostController

  private lateinit var backDispatcher: OnBackPressedDispatcher

  /** The app's view, to send it a keyboard in tests. */
  private lateinit var appView: View

  private val listing =
      Listing(
          id = "listing-1",
          ownerId = "owner-1",
          title = "Camping tent",
          description = "Light tent.",
          category = ListingCategory.SPORTS_OUTDOOR,
          photoUrls = emptyList(),
          pricePerDay = 15,
          itemValue = 180,
          availableFrom = LocalDate.of(2026, 10, 6),
          // Far ahead: Browse hides listings that ended, by the phone's real date.
          availableTo = LocalDate.of(2099, 12, 31),
          status = ListingStatus.PUBLISHED,
          pickupArea = "Ecublens",
      )

  /** How many listings the signed-in user has, as Create listing reads it. */
  private var listingCount = 0

  /** What [listingRepository] returns for [listing]'s id: [listing], until an edit is saved. */
  private var storedListing = listing

  /** In-memory listings, so screens wired to RepositoryProvider never reach Firestore. */
  private val listingRepository =
      object : ListingRepository {
        override suspend fun getListingCount(ownerId: String) = Result.success(listingCount)

        override suspend fun getListingsByOwner(
            ownerId: String,
            fromServer: Boolean,
        ): Result<List<Listing>> = Result.success(listOf(listing).filter { it.ownerId == ownerId })

        override suspend fun getAllListings(): Result<List<Listing>> =
            Result.success(listOf(listing))

        override suspend fun getListing(id: String): Result<Listing?> =
            Result.success(storedListing.takeIf { it.id == id })

        override suspend fun getAddresses(id: String): Result<ListingAddresses?> =
            Result.success(ListingAddresses("Route Cantonale 1, Ecublens", "Avenue Piccard 2"))

        override suspend fun updateListing(
            listing: Listing,
            addresses: ListingAddresses,
            photos: List<String>,
        ): Result<Unit> {
          storedListing = listing.copy(photoUrls = photos)
          return Result.success(Unit)
        }

        override suspend fun getBookedRanges(id: String) = Result.success(emptyList<BookedRange>())

        override suspend fun createListing(
            listing: Listing,
            addresses: ListingAddresses,
            photos: List<Uri>,
        ): Result<String> = error("Not used in this test")
      }

  /**
   * One accepted rental borrowed by "uid", so My rentals shows a CURRENT row, which opens Rental
   * detail, without reaching Firestore.
   */
  private val rental =
      Rental(
          id = "rental-1",
          listingId = listing.id,
          listingTitle = "Camping tent",
          ownerId = listing.ownerId,
          ownerName = "Vida",
          borrowerId = "uid",
          borrowerName = "John Doe",
          startDate = LocalDate.of(2026, 10, 8),
          endDate = LocalDate.of(2026, 10, 10),
          status = RentalStatus.ACCEPTED,
          pricePerDay = 15,
          totalPrice = 45,
          pickupArea = "Ecublens",
          dropOffArea = "Ecublens",
          createdAt = Instant.parse("2026-10-07T10:00:00Z"),
      )

  /** Online by default, so the tests never depend on the emulator's network. */
  private val connectivity = FakeConnectivityRepository(online = true)

  /** The signed-in user PolyLoopApp reads on start; null means nobody is signed in. */
  private var currentUser: AuthUser? = null

  /** Whether [currentUser] has the admin claim. */
  private var currentUserIsAdmin = false

  private val me = AuthUser("me", "me@epfl.ch", "Me")

  /** What logging in on the Sign-up / login screen returns. */
  private var signInResult: AuthResult<AuthUser> = AuthResult.Failure(AuthError.UNKNOWN)

  private val authRepository =
      object : AuthRepository {
        override suspend fun signUp(name: String, email: String, password: String) =
            AuthResult.Success(Unit)

        override suspend fun signIn(email: String, password: String): AuthResult<AuthUser> =
            signInResult

        override suspend fun resendVerificationEmail(email: String, password: String) =
            AuthResult.Success(Unit)

        override fun getCurrentUser(): AuthUser? = currentUser

        override suspend fun isAdmin(): Boolean = currentUser != null && currentUserIsAdmin

        override fun signOut() {
          currentUser = null
        }
      }

  /** In-memory profiles, so the Profile screens never reach Firestore. */
  private val profileRepository =
      FakeProfileRepository(
          listOf(
              UserProfile(uid = "me", name = "Me"),
              UserProfile(uid = "user-1", name = "User"),
              UserProfile(uid = "owner-1", name = "Owner"),
          )
      )

  /** In-memory disputes, acting as the signed-in user, so Dispute never reaches Firestore. */
  private val disputes = FakeDisputeRepository(currentUid = { currentUser?.uid })

  /** In-memory conversations, so the Chat list never reaches Firestore. */
  private val chatRepository = FakeChatRepository(currentUid = "me")

  @Before
  fun setUp() {
    RepositoryProvider.listingRepository = listingRepository
    RepositoryProvider.authRepository = authRepository
    RepositoryProvider.profileRepository = profileRepository
    RepositoryProvider.chatRepository = chatRepository
    useRentals(FakeRentalRepository(rentals = listOf(rental)))
    RepositoryProvider.connectivityRepository = connectivity
    RepositoryProvider.handoverRepository = FakeHandoverRepository()
    RepositoryProvider.walletRepository = FakeWalletRepository()
    RepositoryProvider.disputeRepository = disputes
  }

  @After
  fun tearDown() {
    RepositoryProvider.reset()
  }

  /**
   * Makes [rentals] the app's rental repository, with a server clock that reads it and saves in
   * memory, so no test writes its fake server time to the app's real preferences.
   */
  private fun useRentals(rentals: FakeRentalRepository) {
    RepositoryProvider.rentalRepository = rentals
    RepositoryProvider.serverClock =
        ServerClock(rentals, InMemoryServerClockStore(), bootCount = { 0 })
  }

  private fun openListingDetail() {
    composeTestRule.runOnUiThread {
      NavigationActions(navController).navigateTo(Screen.ListingDetail.createRoute(listing.id))
    }
    waitForTag(C.Tag.listing_detail_screen)
  }

  private fun openProfileOf(userId: String) {
    composeTestRule.runOnUiThread {
      NavigationActions(navController).navigateTo(Screen.UserProfile.createRoute(userId))
    }
    waitForTag(C.Tag.profile_screen)
  }

  private fun tapLenderCard() {
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_lender_card).performScrollTo().performClick()
  }

  /** Two taps in a row, so the second lands while Listing detail is leaving after the first. */
  private fun doubleTapLenderCard() {
    val tap =
        composeTestRule
            .onNodeWithTag(C.Tag.listing_detail_lender_card)
            .performScrollTo()
            .fetchSemanticsNode()
            .config[SemanticsActions.OnClick]
            .action
    composeTestRule.runOnUiThread {
      tap?.invoke()
      tap?.invoke()
    }
    composeTestRule.waitForIdle()
  }

  private fun tapListingOnProfile() {
    composeTestRule
        .onNodeWithTag(C.Tag.profile_listing_ + listing.id)
        .performScrollTo()
        .performClick()
  }

  /** Starts the app, which reads the signed-in user from RepositoryProvider. */
  private fun setApp() {
    composeTestRule.setContent {
      backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
      appView = LocalView.current
      navController = rememberNavController()
      PolyLoopApp(navController = navController)
    }
  }

  private fun waitForTag(tag: String) {
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
  }

  /** Starts the app with [me] already signed in, with the admin claim if [isAdmin], on Browse. */
  private fun setAppSignedIn(isAdmin: Boolean = false) {
    currentUser = me
    currentUserIsAdmin = isAdmin
    setApp()
    // The app starts on sign-in and goes on to Browse once it has read the profile.
    waitForTag(C.Tag.browse_screen)
  }

  /** Starts the app with the owner of [listing] already signed in, on Browse. */
  private fun setAppSignedInAsOwner() {
    currentUser = AuthUser(listing.ownerId, "owner@epfl.ch", "Owner")
    setApp()
    waitForTag(C.Tag.browse_screen)
  }

  /** Fills the log-in form of the Sign-up / login screen and presses "Log in". */
  private fun logIn() {
    composeTestRule
        .onNodeWithTag(C.Tag.auth_email_field)
        .performScrollTo()
        .performTextInput(me.email)
    composeTestRule
        .onNodeWithTag(C.Tag.auth_password_field)
        .performScrollTo()
        .performTextInput("pw")
    composeTestRule.onNodeWithTag(C.Tag.auth_login_button).performScrollTo().performClick()
  }

  private fun openFromMenu(screen: Screen.TopLevel) {
    composeTestRule.onNodeWithTag(C.Tag.top_bar_menu_button).performClick()
    composeTestRule.onNodeWithTag(C.Tag.drawerItem(screen.route)).performScrollTo().performClick()
  }

  private fun assertCurrentScreen(screen: Screen, shownRoute: String = screen.route) {
    composeTestRule.waitForIdle()
    assertEquals(screen.route, navController.currentDestination?.route)
    // These are wired to their real screens; the others still show DummyScreen with their route.
    val realScreenTag =
        when (screen) {
          Screen.Auth -> C.Tag.auth_login_button
          Screen.Browse -> C.Tag.browse_screen
          Screen.CreateListing,
          Screen.EditListing -> C.Tag.create_listing_screen
          Screen.MyRentals -> C.Tag.my_rentals_screen
          Screen.ChatList -> C.Tag.chat_list_screen
          Screen.Chat -> C.Tag.chat_screen
          Screen.RentalDetail -> C.Tag.rental_detail_screen
          Screen.Handover -> C.Tag.handover_screen
          Screen.Dispute -> C.Tag.dispute_screen
          Screen.AdminReview -> C.Tag.admin_review_screen
          Screen.ReviewRequest -> C.Tag.review_request_screen
          Screen.Wallet -> C.Tag.wallet_screen
          Screen.Profile,
          Screen.UserProfile -> C.Tag.profile_screen
          Screen.EditProfile -> C.Tag.edit_profile_screen
          else -> null
        }
    if (realScreenTag != null) {
      composeTestRule.onNodeWithTag(realScreenTag).assertIsDisplayed()
      return
    }
    composeTestRule.onNodeWithTag(C.Tag.dummy_screen).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.dummy_screen_text).assertTextEquals(shownRoute)
  }

  @Test
  fun createListingAtTheLimitOpensMyListingsFromItsCard() {
    listingCount = Listing.MAX_LISTINGS_PER_USER
    setAppSignedIn()

    openFromMenu(Screen.CreateListing)
    waitForTag(C.Tag.create_listing_limit_card)
    composeTestRule.onNodeWithTag(C.Tag.create_listing_limit_button).performClick()

    assertCurrentScreen(Screen.Profile)
  }

  @Test
  fun startsOnSignInWithoutTopBar() {
    setApp()

    assertCurrentScreen(Screen.Auth)
    composeTestRule.onNodeWithTag(C.Tag.top_bar).assertDoesNotExist()
  }

  @Test
  fun startingSignedInWithAProfileOpensBrowseWithNothingBehindIt() {
    setAppSignedIn()

    assertCurrentScreen(Screen.Browse)
    assertNull(navController.previousBackStackEntry)
  }

  @Test
  fun startingSignedInWithoutAProfileAsksForTheNameInsteadOfOpeningBrowse() {
    // Killed on "What's your name?": signed in, but no profile was created.
    currentUser = AuthUser("new", "new@epfl.ch", "")
    setApp()

    waitForTag(C.Tag.auth_name_field)
    assertEquals(Screen.Auth.route, navController.currentDestination?.route)
    composeTestRule.onNodeWithTag(C.Tag.top_bar).assertDoesNotExist()
  }

  @Test
  fun logInOpensBrowseAndRemovesSignInFromBackStack() {
    signInResult = AuthResult.Success(me)
    setApp()

    logIn()

    waitForTag(C.Tag.browse_screen)
    assertCurrentScreen(Screen.Browse)
    assertNull(navController.previousBackStackEntry)
    composeTestRule.onNodeWithTag(C.Tag.top_bar).assertIsDisplayed()
  }

  @Test
  fun logInNavigatesToBrowseOnce() {
    signInResult = AuthResult.Success(me)
    setApp()

    logIn()
    waitForTag(C.Tag.browse_screen)
    // Lets the sign-in route finish fading out: it must not report the sign-in a second time.
    composeTestRule.waitForIdle()

    composeTestRule.runOnIdle {
      assertEquals(
          listOf(Screen.Browse.route),
          navController.currentBackStack.value.mapNotNull { it.destination.route },
      )
    }
  }

  @Test
  fun verifiedOnCheckInboxNeverShowsTheFormWhileLeaving() {
    signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    setApp()
    logIn()
    waitForTag(C.Tag.auth_check_inbox_screen)

    signInResult = AuthResult.Success(me)
    composeTestRule.mainClock.autoAdvance = false
    composeTestRule.onNodeWithTag(C.Tag.auth_verified_button).performScrollTo().performClick()

    // Frame by frame through the fade to Browse: the sign-in route stays composed meanwhile.
    repeat(FADE_FRAMES) {
      composeTestRule.mainClock.advanceTimeByFrame()
      composeTestRule.onNodeWithTag(C.Tag.auth_login_button).assertDoesNotExist()
    }
    composeTestRule.mainClock.autoAdvance = true
    waitForTag(C.Tag.browse_screen)
  }

  @Test
  fun unverifiedLogInShowsCheckInboxOnTheSignInRoute() {
    signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    setApp()

    logIn()

    waitForTag(C.Tag.auth_check_inbox_screen)
    assertEquals(Screen.Auth.route, navController.currentDestination?.route)
    composeTestRule.onNodeWithTag(C.Tag.top_bar).assertDoesNotExist()
  }

  @Test
  fun backOnCheckInboxReturnsToTheForm() {
    signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    setApp()
    logIn()
    waitForTag(C.Tag.auth_check_inbox_screen)

    composeTestRule.onNodeWithTag(C.Tag.auth_back_to_form_button).performClick()

    assertCurrentScreen(Screen.Auth)
    composeTestRule.onNodeWithTag(C.Tag.auth_check_inbox_screen).assertDoesNotExist()
  }

  @Test
  fun verifiedOnCheckInboxOpensBrowse() {
    signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    setApp()
    logIn()
    waitForTag(C.Tag.auth_check_inbox_screen)

    signInResult = AuthResult.Success(me)
    composeTestRule.onNodeWithTag(C.Tag.auth_verified_button).performScrollTo().performClick()

    waitForTag(C.Tag.browse_screen)
    assertCurrentScreen(Screen.Browse)
    assertNull(navController.previousBackStackEntry)
  }

  @Test
  fun systemBackOnCheckInboxReturnsToTheForm() {
    signInResult = AuthResult.Failure(AuthError.EMAIL_NOT_VERIFIED)
    setApp()
    logIn()
    waitForTag(C.Tag.auth_check_inbox_screen)

    // Through the dispatcher, as Espresso.pressBack() waits for window focus and timed out on CI.
    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }

    assertCurrentScreen(Screen.Auth)
    composeTestRule.onNodeWithTag(C.Tag.auth_check_inbox_screen).assertDoesNotExist()
  }

  @Test
  fun forgotPasswordShowsItsStepOnTheSignInRoute() {
    setApp()

    composeTestRule.onNodeWithTag(C.Tag.auth_forgot_password_link).performScrollTo().performClick()

    waitForTag(C.Tag.auth_reset_screen)
    assertEquals(Screen.Auth.route, navController.currentDestination?.route)
    composeTestRule.onNodeWithTag(C.Tag.auth_login_button).assertDoesNotExist()
    composeTestRule.onNodeWithTag(C.Tag.top_bar).assertDoesNotExist()
  }

  @Test
  fun systemBackOnForgotPasswordReturnsToTheForm() {
    setApp()
    composeTestRule.onNodeWithTag(C.Tag.auth_forgot_password_link).performScrollTo().performClick()
    waitForTag(C.Tag.auth_reset_screen)

    // Through the dispatcher, as Espresso.pressBack() waits for window focus and timed out on CI.
    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }

    assertCurrentScreen(Screen.Auth)
    composeTestRule.onNodeWithTag(C.Tag.auth_reset_screen).assertDoesNotExist()
  }

  @Test
  fun menuOpensEveryTopLevelDestination() {
    setAppSignedIn(isAdmin = true)

    Screen.topLevelDestinations(isAdmin = true).forEach { screen ->
      openFromMenu(screen)
      assertCurrentScreen(screen)
    }
  }

  @Test
  fun tappingAConversationOpensItsChat() {
    chatRepository.conversations =
        listOf(
            Conversation(
                "rental-1",
                "Camping tent",
                "owner-1",
                "Ana",
                "me",
                "Me",
                "Hi",
                Instant.EPOCH,
                RentalStatus.REQUESTED,
                LocalDate.of(2026, 10, 20),
                LocalDate.of(2026, 10, 22),
            )
        )
    setAppSignedIn()
    openFromMenu(Screen.ChatList)

    waitForTag(C.Tag.chat_list_row_ + "rental-1")
    composeTestRule.onNodeWithTag(C.Tag.chat_list_row_ + "rental-1").performClick()

    assertCurrentScreen(Screen.Chat)
    // The chat of the tapped rental is open: its header shows the item.
    waitForTag(C.Tag.chat_header_item)
    composeTestRule.onNodeWithTag(C.Tag.chat_header_item).assertTextEquals("Camping tent")
  }

  @Test
  fun rentalDetailsInTheChatOpensTheRental() {
    chatRepository.conversations =
        listOf(
            Conversation(
                "rental-1",
                "Camping tent",
                "owner-1",
                "Ana",
                "me",
                "Me",
                "Hi",
                Instant.EPOCH,
                RentalStatus.REQUESTED,
                LocalDate.of(2026, 10, 20),
                LocalDate.of(2026, 10, 22),
            )
        )
    setAppSignedIn()
    currentUser = AuthUser("me", "me@epfl.ch", "Me")
    composeTestRule.runOnUiThread {
      NavigationActions(navController).navigateTo(Screen.Chat.createRoute("rental-1"))
    }

    waitForTag(C.Tag.chat_rental_details)
    composeTestRule.onNodeWithTag(C.Tag.chat_rental_details).performClick()

    assertCurrentScreen(Screen.RentalDetail)
    // The tapped rental is open: its title is the one of rental-1.
    waitForTag(C.Tag.rental_detail_title)
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_title).assertTextEquals(rental.listingTitle)
  }

  /** Signs in [me] as the lender of a request with no offer, then opens it from My rentals. */
  private fun openReviewRequest(): FakeRentalRepository {
    val rentals =
        FakeRentalRepository(
            rentals =
                listOf(
                    rental.copy(
                        ownerId = me.uid,
                        borrowerId = "user-1",
                        status = RentalStatus.REQUESTED,
                    )
                ),
            // Before the rental's first day, or the offer is refused.
            clock = { Instant.parse("2026-10-01T10:00:00Z") },
        )
    useRentals(rentals)
    seedConversation(rentals.rentals.single())
    setAppSignedIn()
    openFromMenu(Screen.MyRentals)
    waitForTag(C.Tag.my_rentals_tab_lending)
    composeTestRule.onNodeWithTag(C.Tag.my_rentals_tab_lending).performClick()
    waitForTag(C.Tag.my_rentals_review_request_button)
    composeTestRule.onNodeWithTag(C.Tag.my_rentals_review_request_button).performClick()
    waitForTag(C.Tag.review_request_send)
    return rentals
  }

  @Test
  fun reviewRequestOnLendingOpensTheReviewRequestScreen() {
    openReviewRequest()

    assertCurrentScreen(Screen.ReviewRequest)
    assertEquals(
        rental.id,
        navController.currentBackStackEntry?.arguments?.getString(Screen.ARG_RENTAL_ID),
    )
  }

  /** Fills both addresses on Review request and sends the offer. */
  private fun sendOfferOnReviewRequest() {
    waitForTag(C.Tag.review_request_send)
    composeTestRule
        .onNodeWithTag(C.Tag.review_request_pickup)
        .performScrollTo()
        .performTextReplacement("Route Cantonale 1")
    composeTestRule
        .onNodeWithTag(C.Tag.review_request_return)
        .performScrollTo()
        .performTextReplacement("Rue de Lausanne 10")
    composeTestRule.onNodeWithTag(C.Tag.review_request_send).performClick()
  }

  /** Gives [request] its conversation, so that its chat loads. */
  private fun seedConversation(request: Rental) {
    chatRepository.conversations =
        listOf(
            Conversation(
                request.id,
                request.listingTitle,
                request.ownerId,
                request.ownerName,
                request.borrowerId,
                request.borrowerName,
                "",
                request.createdAt,
                request.status,
                request.startDate,
                request.endDate,
            )
        )
  }

  /** Signs in [me] as the lender of a request with no offer, then opens [route] for it. */
  private fun openAsLender(route: String) {
    val request =
        rental.copy(ownerId = me.uid, borrowerId = "user-1", status = RentalStatus.REQUESTED)
    useRentals(
        FakeRentalRepository(
            rentals = listOf(request),
            // Before the rental's first day, or the offer is refused.
            clock = { Instant.parse("2026-10-01T10:00:00Z") },
        )
    )
    seedConversation(request)
    setAppSignedIn()
    composeTestRule.runOnUiThread { NavigationActions(navController).navigateTo(route) }
    composeTestRule.waitForIdle()
  }

  @Test
  fun anOfferSentFromTheChatsBarGoesBackToThatChat() {
    openAsLender(Screen.Chat.createRoute(rental.id))
    val chatEntry = currentEntryId()
    waitForTag(C.Tag.chat_review_request_button)
    composeTestRule.onNodeWithTag(C.Tag.chat_review_request_button).performClick()
    assertCurrentScreen(Screen.ReviewRequest)

    sendOfferOnReviewRequest()

    waitForTag(C.Tag.chat_screen)
    assertCurrentScreen(Screen.Chat)
    // The same chat, not a second copy on top of the form.
    assertEquals(chatEntry, currentEntryId())
  }

  @Test
  fun aDoubleTapOnTheChatsBarOpensOneForm() {
    openAsLender(Screen.Chat.createRoute(rental.id))

    doubleTap(C.Tag.chat_review_request_button)

    assertCurrentScreen(Screen.ReviewRequest)
    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
    assertCurrentScreen(Screen.Chat)
  }

  @Test
  fun reviewRequestOnRentalDetailOpensTheFormThenTheChat() {
    openAsLender(Screen.RentalDetail.createRoute(rental.id))
    waitForTag(C.Tag.rental_detail_action_button)
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_action_button).performClick()
    assertCurrentScreen(Screen.ReviewRequest, Screen.ReviewRequest.createRoute(rental.id))

    sendOfferOnReviewRequest()

    waitForTag(C.Tag.chat_screen)
    assertCurrentScreen(Screen.Chat)
    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
    assertCurrentScreen(Screen.RentalDetail)
  }

  @Test
  fun declineOnReviewRequestFromRentalDetailShowsTheRentalAsDeclined() {
    openAsLender(Screen.RentalDetail.createRoute(rental.id))
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    waitForTag(C.Tag.rental_detail_action_button)
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_action_button).performClick()
    assertCurrentScreen(Screen.ReviewRequest, Screen.ReviewRequest.createRoute(rental.id))
    waitForTag(C.Tag.review_request_send)

    composeTestRule.onNodeWithTag(C.Tag.review_request_decline).performClick()

    // Back on the same Rental detail, which follows the rental live and shows it as Declined.
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule
          .onAllNodes(
              hasTestTag(C.Tag.rental_detail_status) and
                  hasText(context.getString(R.string.rental_status_declined)),
              useUnmergedTree = true,
          )
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    assertCurrentScreen(Screen.RentalDetail)
  }

  @Test
  fun theChatsBarGoesBackToTheFormTheChatWasOpenedFrom() {
    openReviewRequest()
    val formEntry = currentEntryId()
    // The chat link on the borrower's card.
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_chat_button).performScrollTo().performClick()
    waitForTag(C.Tag.chat_review_request_button)

    composeTestRule.onNodeWithTag(C.Tag.chat_review_request_button).performClick()

    assertCurrentScreen(Screen.ReviewRequest)
    assertEquals(formEntry, currentEntryId())
    sendOfferOnReviewRequest()
    waitForTag(C.Tag.chat_screen)
    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
    assertCurrentScreen(Screen.MyRentals)
  }

  @Test
  fun sendOfferOpensTheChatAndBackSkipsTheForm() {
    openReviewRequest()

    sendOfferOnReviewRequest()

    waitForTag(C.Tag.chat_screen)
    assertCurrentScreen(Screen.Chat)
    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
    assertCurrentScreen(Screen.MyRentals)
  }

  @Test
  fun declineGoesBackToMyRentals() {
    val rentals = openReviewRequest()

    composeTestRule.onNodeWithTag(C.Tag.review_request_decline).performClick()

    waitForTag(C.Tag.my_rentals_screen)
    assertCurrentScreen(Screen.MyRentals)
    assertEquals(
        RentalStatus.DECLINED,
        runBlocking { rentals.getRental(rental.id).getOrThrow()?.status },
    )
  }

  @Test
  fun chatOnRentalDetailOpensTheRentalsChat() {
    useRentals(FakeRentalRepository(rentals = listOf(rental)))
    currentUser = AuthUser("uid", "john@epfl.ch", "John Doe")
    setApp()
    composeTestRule.runOnUiThread {
      NavigationActions(navController).navigateTo(Screen.RentalDetail.createRoute(rental.id))
    }

    waitForTag(C.Tag.rental_detail_chat_button)
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_chat_button).performScrollTo().performClick()

    assertCurrentScreen(Screen.Chat)
    assertEquals(
        rental.id,
        navController.currentBackStackEntry?.arguments?.getString(Screen.ARG_RENTAL_ID),
    )
  }

  /** Signs in the borrower of [rental], with its conversation, and opens [route] from Browse. */
  private fun openAsBorrower(route: String) {
    chatRepository.conversations =
        listOf(
            Conversation(
                rental.id,
                rental.listingTitle,
                rental.ownerId,
                rental.ownerName,
                rental.borrowerId,
                rental.borrowerName,
                "",
                rental.createdAt,
                rental.status,
                rental.startDate,
                rental.endDate,
            )
        )
    currentUser = AuthUser(rental.borrowerId, "john@epfl.ch", "John Doe")
    setApp()
    composeTestRule.runOnUiThread { NavigationActions(navController).navigateTo(route) }
    composeTestRule.waitForIdle()
  }

  private fun tapChatOnRentalDetail() {
    waitForTag(C.Tag.rental_detail_chat_button)
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_chat_button).performScrollTo().performClick()
    composeTestRule.waitForIdle()
  }

  private fun tapRentalDetailsInTheChat() {
    waitForTag(C.Tag.chat_rental_details)
    composeTestRule.onNodeWithTag(C.Tag.chat_rental_details).performClick()
    composeTestRule.waitForIdle()
  }

  private fun currentEntryId(): String? = navController.currentBackStackEntry?.id

  @Test
  fun openingChatFromRentalDetailTheFirstTimeNavigatesForward() {
    openAsBorrower(Screen.RentalDetail.createRoute(rental.id))
    val rentalDetailEntry = currentEntryId()

    tapChatOnRentalDetail()

    assertCurrentScreen(Screen.Chat)
    assertEquals(rentalDetailEntry, navController.previousBackStackEntry?.id)
  }

  @Test
  fun rentalDetailsFromItsChatGoesBackToTheFirstRentalDetail() {
    openAsBorrower(Screen.RentalDetail.createRoute(rental.id))
    val rentalDetailEntry = currentEntryId()
    tapChatOnRentalDetail()

    tapRentalDetailsInTheChat()

    assertCurrentScreen(Screen.RentalDetail)
    assertEquals(rentalDetailEntry, currentEntryId())
    // No second Chat was left behind: Back leaves Rental detail for the screen it was opened from.
    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
    assertCurrentScreen(Screen.Browse)
  }

  @Test
  fun chatFromItsRentalDetailGoesBackToTheFirstChat() {
    openAsBorrower(Screen.Chat.createRoute(rental.id))
    val chatEntry = currentEntryId()
    tapRentalDetailsInTheChat()
    assertCurrentScreen(Screen.RentalDetail)

    tapChatOnRentalDetail()

    assertCurrentScreen(Screen.Chat)
    assertEquals(chatEntry, currentEntryId())
  }

  /**
   * Opens Rental detail on [shown], signed in as [signedIn] (its borrower by default), and taps its
   * action button. The server's time is [serverNow], or the fake's default when null.
   */
  private fun tapActionButtonOnRentalDetail(
      shown: Rental,
      serverNow: Instant? = null,
      signedIn: AuthUser = AuthUser("uid", "john@epfl.ch", "John Doe"),
  ) {
    useRentals(
        FakeRentalRepository(rentals = listOf(shown)).also { fake ->
          serverNow?.let { fake.serverNow = it }
        }
    )
    currentUser = signedIn
    setApp()
    composeTestRule.runOnUiThread {
      NavigationActions(navController).navigateTo(Screen.RentalDetail.createRoute(shown.id))
    }
    // The screen shows before the server's date is read, so Start Pickup or Start Return can still
    // be grey at first; View Dispute is always enabled.
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule
          .onAllNodes(hasTestTag(C.Tag.rental_detail_action_button) and isEnabled())
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_action_button).performClick()
  }

  @Test
  fun startPickupOnItsPickupDayOpensTheHandover() {
    val pickupDay = LocalDate.of(2026, 10, 1)
    // Noon in Zurich on the pickup day: Start Pickup opens from the server's day.
    tapActionButtonOnRentalDetail(
        rental.copy(startDate = pickupDay, endDate = pickupDay.plusDays(2)),
        serverNow = Instant.parse("2026-10-01T10:00:00Z"),
    )

    assertCurrentScreen(Screen.Handover, shownRoute = Screen.Handover.createRoute(rental.id))
  }

  @Test
  fun startReturnOnItsReturnDayOpensTheHandover() {
    val returnDay = LocalDate.of(2026, 10, 8)
    // Noon in Zurich on the return day: Start Return opens from the server's day.
    tapActionButtonOnRentalDetail(
        rental.copy(
            status = RentalStatus.ACTIVE,
            startDate = returnDay.minusDays(2),
            endDate = returnDay,
        ),
        serverNow = Instant.parse("2026-10-08T10:00:00Z"),
    )

    assertCurrentScreen(Screen.Handover, shownRoute = Screen.Handover.createRoute(rental.id))
  }

  @Test
  fun startReturnOfAnOverdueRentalOpensTheHandover() {
    val returnDay = LocalDate.of(2026, 10, 8)
    // Two days after the return day: an overdue rental's Start Return never waits for a day.
    tapActionButtonOnRentalDetail(
        rental.copy(
            status = RentalStatus.OVERDUE,
            startDate = returnDay.minusDays(2),
            endDate = returnDay,
        ),
        serverNow = Instant.parse("2026-10-10T10:00:00Z"),
    )

    assertCurrentScreen(Screen.Handover, shownRoute = Screen.Handover.createRoute(rental.id))
  }

  /**
   * Opens Rental detail on a request borrowed by "uid", taps "Cancel request" once it shows, and
   * returns the fake holding the request, with the confirm sheet open. A request has no deadline,
   * so the server's date does not matter.
   */
  private fun openTheCancelSheetOfARequest(): FakeRentalRepository {
    val rentals =
        FakeRentalRepository(rentals = listOf(rental.copy(status = RentalStatus.REQUESTED)))
    useRentals(rentals)
    currentUser = AuthUser("uid", "john@epfl.ch", "John Doe")
    setApp()
    composeTestRule.runOnUiThread {
      NavigationActions(navController).navigateTo(Screen.RentalDetail.createRoute(rental.id))
    }
    // The button shows once the rental is loaded.
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule
          .onAllNodes(hasTestTag(C.Tag.rental_detail_cancel_button) and isEnabled())
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_cancel_button)
        .performScrollTo()
        .performClick()
    waitForTag(C.Tag.rental_detail_cancel_sheet)
    return rentals
  }

  @Test
  fun cancelRequestThenYesShowsTheRentalAsCancelled() {
    val rentals = openTheCancelSheetOfARequest()
    val context = InstrumentationRegistry.getInstrumentation().targetContext

    composeTestRule.onNodeWithTag(C.Tag.rental_detail_cancel_yes).performClick()

    // The headline's day is not checked: the fake stamps the real time as the cancel date.
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      composeTestRule
          .onAllNodes(
              hasTestTag(C.Tag.rental_detail_status) and
                  hasText(context.getString(R.string.rental_status_cancelled)),
              useUnmergedTree = true,
          )
          .fetchSemanticsNodes()
          .isNotEmpty()
    }
    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_status_body, useUnmergedTree = true)
        .assertTextEquals(context.getString(R.string.rental_detail_cancelled_body_no_deposit))
    assertEquals(
        RentalStatus.CANCELLED,
        runBlocking { rentals.getRental(rental.id).getOrThrow()?.status },
    )
  }

  @Test
  fun cancelRequestThenNoLeavesTheRentalRequested() {
    val rentals = openTheCancelSheetOfARequest()

    composeTestRule.onNodeWithTag(C.Tag.rental_detail_cancel_no).performClick()

    composeTestRule.onNodeWithTag(C.Tag.rental_detail_cancel_sheet).assertDoesNotExist()
    assertEquals(
        RentalStatus.REQUESTED,
        runBlocking { rentals.getRental(rental.id).getOrThrow()?.status },
    )
  }

  @Test
  fun anOpenKeyboardShrinksTheScreenAboveItInsteadOfPushingItUp() {
    openAsBorrower(Screen.Chat.createRoute(rental.id))
    waitForTag(C.Tag.chat_input)
    val screenBottom = composeTestRule.onRoot().fetchSemanticsNode().boundsInRoot.bottom
    // Half the screen, so it fits on any emulator (CI's is only 640 px tall).
    val keyboard = (screenBottom / 2).toInt()

    // Sent as Android does when the keyboard opens, so the test does not depend on a real one.
    composeTestRule.runOnUiThread {
      val insets =
          WindowInsetsCompat.Builder()
              .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, keyboard))
              .setVisible(WindowInsetsCompat.Type.ime(), true)
              .build()
      ViewCompat.dispatchApplyWindowInsets(appView, insets)
    }
    composeTestRule.waitForIdle()

    val field = composeTestRule.onNodeWithTag(C.Tag.chat_input).fetchSemanticsNode().boundsInRoot
    assertTrue(field.bottom <= screenBottom - keyboard)
    composeTestRule.onNodeWithTag(C.Tag.top_bar_menu_button).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.chat_header_name).assertIsDisplayed()
  }

  /**
   * Uses [rental] starting on 1 Oct 2026, with the server's clock at noon in Zurich that day: Start
   * pickup (in the chat and on Rental detail) opens from the server's day, not the phone's.
   */
  private fun useRentalOnItsPickupDay() {
    val pickupDay = LocalDate.of(2026, 10, 1)
    useRentals(
        FakeRentalRepository(
                rentals =
                    listOf(rental.copy(startDate = pickupDay, endDate = pickupDay.plusDays(2)))
            )
            .also { it.serverNow = Instant.parse("2026-10-01T10:00:00Z") }
    )
  }

  @Test
  fun startPickupInTheChatOnThePickupDayOpensTheHandover() {
    useRentalOnItsPickupDay()
    openAsBorrower(Screen.Chat.createRoute(rental.id))

    waitForTag(C.Tag.chat_start_pickup_button)
    composeTestRule.onNodeWithTag(C.Tag.chat_start_pickup_button).performClick()

    assertCurrentScreen(Screen.Handover, shownRoute = Screen.Handover.createRoute(rental.id))
  }

  /** Taps [tag] twice in a row, faster than a screen can change, as a fast double tap does. */
  private fun doubleTap(tag: String) {
    waitForTag(tag)
    val click =
        composeTestRule.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsActions.OnClick]
    composeTestRule.runOnUiThread {
      click.action!!()
      click.action!!()
    }
    composeTestRule.waitForIdle()
  }

  /** How many Handover screens the back stack holds, so how many times Back is needed. */
  private fun handoversOnTheBackStack(): Int = composeTestRule.runOnIdle {
    navController.currentBackStack.value.count { it.destination.route == Screen.Handover.route }
  }

  @Test
  fun aDoubleTapOnStartPickupOnRentalDetailOpensOneHandover() {
    useRentalOnItsPickupDay()
    currentUser = AuthUser("uid", "john@epfl.ch", "John Doe")
    setApp()
    composeTestRule.runOnUiThread {
      NavigationActions(navController).navigateTo(Screen.RentalDetail.createRoute(rental.id))
    }

    doubleTap(C.Tag.rental_detail_action_button)

    assertEquals(1, handoversOnTheBackStack())
  }

  private val returnedRental = rental.copy(status = RentalStatus.RETURNED)

  private val returnedRentalLender = AuthUser(returnedRental.ownerId, "owner@epfl.ch", "Owner")

  @Test
  fun checkTheItemOnAReturnedRentalOpensTheLendersReturnCheck() {
    tapActionButtonOnRentalDetail(returnedRental, signedIn = returnedRentalLender)

    assertCurrentScreen(
        Screen.Handover,
        shownRoute = Screen.Handover.createRoute(returnedRental.id),
    )
  }

  @Test
  fun aDoubleTapOnCheckTheItemOpensOneHandover() {
    useRentals(FakeRentalRepository(rentals = listOf(returnedRental)))
    currentUser = returnedRentalLender
    setApp()
    composeTestRule.runOnUiThread {
      NavigationActions(navController).navigateTo(Screen.RentalDetail.createRoute(rental.id))
    }

    doubleTap(C.Tag.rental_detail_action_button)

    assertEquals(1, handoversOnTheBackStack())
  }

  @Test
  fun theBorrowerOfAReturnedRentalHasNoBottomButton() {
    useRentals(FakeRentalRepository(rentals = listOf(returnedRental)))
    currentUser = AuthUser("uid", "john@epfl.ch", "John Doe")
    setApp()
    composeTestRule.runOnUiThread {
      NavigationActions(navController).navigateTo(Screen.RentalDetail.createRoute(rental.id))
    }

    // Once the status card shows, the rental is loaded and its bottom button would show too.
    waitForTag(C.Tag.rental_detail_status_headline)
    composeTestRule.onNodeWithTag(C.Tag.rental_detail_action_button).assertDoesNotExist()
  }

  /**
   * Opens Rental detail on a closed copy of [rental] as its borrower, and asserts that it is shown
   * in full, not as the placeholder, with [body] once the dispute was read.
   */
  private fun assertClosedRentalShows(body: String) {
    useRentals(FakeRentalRepository(rentals = listOf(rental.copy(status = RentalStatus.CLOSED))))
    currentUser = AuthUser("uid", "john@epfl.ch", "John Doe")
    setApp()
    composeTestRule.runOnUiThread {
      NavigationActions(navController).navigateTo(Screen.RentalDetail.createRoute(rental.id))
    }

    // The body shows once the dispute is read, after the rest of the screen.
    waitForTag(C.Tag.rental_detail_status_body)
    composeTestRule
        .onNodeWithTag(C.Tag.rental_detail_status_body, useUnmergedTree = true)
        .assertTextEquals(body)
  }

  @Test
  fun aClosedRentalWithNoDisputeSaysTheDepositWasReleased() {
    assertClosedRentalShows("The deposit was released.")
  }

  @Test
  fun aClosedRentalWithADisputeSaysTheDisputeWasSettled() {
    disputes.put(
        Dispute(
            rentalId = rental.id,
            stage = DisputeStage.SETTLE,
            proposals = listOf(Proposal(listing.ownerId, 70, Instant.now())),
            escalatesAt = Instant.now().plus(Duration.ofDays(10)),
            agreedAt = Instant.now(),
        )
    )

    assertClosedRentalShows("The dispute was settled.")
  }

  @Test
  fun aDoubleTapOnStartPickupInTheChatOpensOneHandover() {
    useRentalOnItsPickupDay()
    openAsBorrower(Screen.Chat.createRoute(rental.id))

    doubleTap(C.Tag.chat_start_pickup_button)

    assertEquals(1, handoversOnTheBackStack())
  }

  @Test
  fun borrowerCountersFromRentalDetailRetriesALostAcceptAndSettlesTheDispute() {
    val lender = listing.ownerId
    fun lenderProposes(lenderPercent: Int) =
        disputes.put(
            disputes.disputes.single().let { dispute ->
              dispute.copy(
                  proposals = dispute.proposals + Proposal(lender, lenderPercent, Instant.now())
              )
            }
        )
    disputes.put(
        Dispute(
            rentalId = rental.id,
            stage = DisputeStage.SETTLE,
            proposals = listOf(Proposal(lender, 70, Instant.now())),
            escalatesAt = Instant.now().plus(Duration.ofDays(10)),
        )
    )
    tapActionButtonOnRentalDetail(rental.copy(status = RentalStatus.DISPUTED, deposit = 60))
    waitForTag(C.Tag.dispute_counter_button)

    // I counter with 50/50 and wait for the lender.
    composeTestRule.onNodeWithTag(C.Tag.dispute_counter_button).performScrollTo().performClick()
    composeTestRule.onNodeWithTag(C.Tag.dispute_split_lender_field).performTextReplacement("50")
    composeTestRule.onNodeWithTag(C.Tag.dispute_split_send).performScrollTo().performClick()
    waitForTag(C.Tag.dispute_waiting)

    // The lender counters with 60, then changes it to 65 while my acceptance is on its way.
    lenderProposes(60)
    waitForTag(C.Tag.dispute_accept_button)
    val gate = CompletableDeferred<Unit>()
    disputes.gate = gate
    composeTestRule.onNodeWithTag(C.Tag.dispute_accept_button).performScrollTo().performClick()
    lenderProposes(65)
    gate.complete(Unit)
    waitForTag(C.Tag.dispute_proposal_error)
    assertNull(disputes.disputes.single().agreedAt)

    // I accept the new split.
    composeTestRule.onNodeWithTag(C.Tag.dispute_accept_button).performScrollTo().performClick()
    waitForTag(C.Tag.dispute_settled_pill)
    assertEquals(65, disputes.disputes.single().latestProposal?.lenderPercent)
  }

  @Test
  fun menuHidesAdminReviewFromNonAdmins() {
    setAppSignedIn(isAdmin = false)

    composeTestRule.onNodeWithTag(C.Tag.top_bar_menu_button).performClick()

    composeTestRule.onNodeWithTag(C.Tag.drawerItem(Screen.Wallet.route)).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.drawerItem(Screen.AdminReview.route)).assertDoesNotExist()
  }

  @Test
  fun menuOpensTheDrawerWithTheSignedInUsersHeader() {
    setAppSignedIn()

    composeTestRule.onNodeWithTag(C.Tag.top_bar_menu_button).performClick()

    composeTestRule.onNodeWithTag(C.Tag.drawer).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.drawer_name).assertTextEquals("Me")
  }

  @Test
  fun tappingADrawerItemClosesTheDrawer() {
    setAppSignedIn()

    openFromMenu(Screen.Wallet)

    assertCurrentScreen(Screen.Wallet)
    composeTestRule.onNodeWithTag(C.Tag.drawer).assertIsNotDisplayed()
  }

  @Test
  fun backClosesTheDrawerAndStaysOnTheScreen() {
    setAppSignedIn()
    // Not on Browse: there the NavHost has nothing to pop, so it would not compete for Back.
    openFromMenu(Screen.Wallet)
    composeTestRule.onNodeWithTag(C.Tag.top_bar_menu_button).performClick()
    composeTestRule.onNodeWithTag(C.Tag.drawer).assertIsDisplayed()

    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }

    composeTestRule.onNodeWithTag(C.Tag.drawer).assertIsNotDisplayed()
    assertCurrentScreen(Screen.Wallet)
  }

  @Test
  fun tappingTheScreenBesideTheDrawerClosesIt() {
    setAppSignedIn()
    composeTestRule.onNodeWithTag(C.Tag.top_bar_menu_button).performClick()
    composeTestRule.onNodeWithTag(C.Tag.drawer).assertIsDisplayed()

    // The drawer covers at most 80% of the screen, so this taps the scrim on its right. At 85%,
    // the tap would hit Material's 360 dp drawer on any screen narrower than about 423 dp.
    composeTestRule.onRoot().performTouchInput { click(percentOffset(0.85f, 0.5f)) }

    composeTestRule.onNodeWithTag(C.Tag.drawer).assertIsNotDisplayed()
    assertCurrentScreen(Screen.Browse)
  }

  @Test
  fun drawerHeaderFollowsTheUserWhoSignsIn() {
    signInResult = AuthResult.Success(me)
    setApp()
    // Started signed out; Firebase knows the user once they log in.
    currentUser = me

    logIn()
    waitForTag(C.Tag.browse_screen)
    composeTestRule.onNodeWithTag(C.Tag.top_bar_menu_button).performClick()

    composeTestRule.onNodeWithTag(C.Tag.drawer_name).assertTextEquals("Me")
  }

  @Test
  fun drawerListsDisputesToReviewForAnAdminWhoSignsIn() {
    signInResult = AuthResult.Success(me)
    setApp()
    // Started signed out; Firebase knows the admin once they log in.
    currentUser = me
    currentUserIsAdmin = true

    logIn()
    waitForTag(C.Tag.browse_screen)
    composeTestRule.onNodeWithTag(C.Tag.top_bar_menu_button).performClick()

    composeTestRule
        .onNodeWithTag(C.Tag.drawerItem(Screen.AdminReview.route))
        .performScrollTo()
        .assertIsDisplayed()
  }

  @Test
  fun topLevelDestinationsReturnToBrowseOnBack() {
    setAppSignedIn()

    openFromMenu(Screen.Wallet)
    openFromMenu(Screen.ChatList)

    assertCurrentScreen(Screen.ChatList)
    assertEquals(Screen.Browse.route, navController.previousBackStackEntry?.destination?.route)
  }

  @Test
  fun reselectingCurrentTopLevelDestinationDoesNotStackIt() {
    setAppSignedIn()

    openFromMenu(Screen.Wallet)
    openFromMenu(Screen.Wallet)
    composeTestRule.runOnUiThread { navController.popBackStack() }

    assertCurrentScreen(Screen.Browse)
  }

  @Test
  fun menuBrowseFromListingDetailReturnsToBrowse() {
    setAppSignedIn()
    openListingDetail()

    openFromMenu(Screen.Browse)

    assertCurrentScreen(Screen.Browse)
    assertNull(navController.previousBackStackEntry)
  }

  @Test
  fun returningToBrowseAfterListingDetailDoesNotRestoreIt() {
    setAppSignedIn()
    openListingDetail()

    openFromMenu(Screen.Wallet)
    assertEquals(Screen.Browse.route, navController.previousBackStackEntry?.destination?.route)
    openFromMenu(Screen.Browse)

    assertCurrentScreen(Screen.Browse)
    assertNull(navController.previousBackStackEntry)
  }

  @Test
  fun profileButtonOpensOwnProfile() {
    setAppSignedIn()

    composeTestRule.onNodeWithTag(C.Tag.top_bar_profile_button).performClick()

    assertCurrentScreen(Screen.Profile)
  }

  @Test
  fun savingAnEditOpensTheListingAgainAndBackSkipsTheForm() {
    // Three uploaded photos, so the form can be saved as it loads.
    storedListing = listing.copy(photoUrls = List(3) { "https://example.com/$it.jpg" })
    setAppSignedInAsOwner()
    openListingDetail()
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_edit_button).performClick()
    waitForTag(C.Tag.create_listing_title_field)

    composeTestRule
        .onNodeWithTag(C.Tag.create_listing_title_field)
        .performTextReplacement("Bigger tent")
    composeTestRule.onNodeWithTag(C.Tag.create_listing_publish_button).performClick()
    composeTestRule.waitUntil(timeoutMillis = 5_000) {
      navController.currentDestination?.route == Screen.ListingDetail.route
    }

    waitForTag(C.Tag.listing_detail_title)
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_title).assertTextEquals("Bigger tent")
    // The form and the Listing detail it came from are gone: Back leads to Browse.
    assertEquals(Screen.Browse.route, navController.previousBackStackEntry?.destination?.route)
  }

  @Test
  fun everyRouteWithAnArgumentIsRegistered() {
    setAppSignedIn()
    val routes =
        mapOf(
            Screen.EditListing to Screen.EditListing.createRoute("listing-1"),
            Screen.RentalDetail to Screen.RentalDetail.createRoute("rental-1"),
            Screen.Chat to Screen.Chat.createRoute("rental-1"),
            Screen.Handover to Screen.Handover.createRoute("rental-1"),
            Screen.Dispute to Screen.Dispute.createRoute("rental-1"),
            Screen.UserProfile to Screen.UserProfile.createRoute("user-1"),
        )

    routes.forEach { (screen, route) ->
      composeTestRule.runOnUiThread { NavigationActions(navController).navigateTo(route) }
      assertCurrentScreen(screen, shownRoute = route)
    }
  }

  @Test
  fun listingDetailRouteShowsTheListing() {
    setAppSignedIn()

    openListingDetail()

    assertEquals(Screen.ListingDetail.route, navController.currentDestination?.route)
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_title).assertTextEquals("Camping tent")
  }

  @Test
  fun requestDatesOnListingDetailOpensDatePicker() {
    setAppSignedIn()
    openListingDetail()

    composeTestRule.onNodeWithTag(C.Tag.listing_detail_request_button).performClick()

    composeTestRule.waitForIdle()
    assertEquals(Screen.ListingDetail.route, navController.currentDestination?.route)
    // The ViewModel already exists in this entry's store, so the provider returns that instance.
    val viewModel =
        ViewModelProvider(navController.currentBackStackEntry!!)[ListingDetailViewModel::class.java]
    assertTrue(viewModel.uiState.value.isDatePickerOpen)
  }

  @Test
  fun listingDetailForUnknownListingShowsNotFound() {
    setAppSignedIn()

    composeTestRule.runOnUiThread {
      NavigationActions(navController).navigateTo(Screen.ListingDetail.createRoute("missing-id"))
    }

    waitForTag(C.Tag.listing_detail_not_found)
    assertEquals(Screen.ListingDetail.route, navController.currentDestination?.route)
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_title).assertDoesNotExist()
  }

  @Test
  fun startsOnBrowseWhenAlreadySignedIn() {
    currentUser = AuthUser("uid", "john@epfl.ch", "John Doe")

    setApp()

    assertCurrentScreen(Screen.Browse)
    assertNull(navController.previousBackStackEntry)
  }

  @Test
  fun browseShowsListingsFromTheRepository() {
    setAppSignedIn()

    waitForTag(C.Tag.listing_card_ + listing.id)
    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + listing.id).assertIsDisplayed()
  }

  @Test
  fun openMyRentalsOnOfflineBrowseOpensMyRentals() {
    setAppSignedIn()
    connectivity.setOnline(false)
    waitForTag(C.Tag.browse_offline)

    composeTestRule.onNodeWithTag(C.Tag.browse_offline_my_rentals_button).performClick()

    assertCurrentScreen(Screen.MyRentals)
    // A top-level destination: Back returns to Browse.
    composeTestRule.runOnUiThread { navController.popBackStack() }
    assertCurrentScreen(Screen.Browse)
  }

  @Test
  fun tappingBrowseCardOpensItsListingDetailAndBackReturnsToBrowse() {
    setAppSignedIn()
    waitForTag(C.Tag.listing_card_ + listing.id)

    composeTestRule.onNodeWithTag(C.Tag.listing_card_ + listing.id).performClick()

    waitForTag(C.Tag.listing_detail_screen)
    assertEquals(
        listing.id,
        navController.currentBackStackEntry?.arguments?.getString(Screen.ARG_LISTING_ID),
    )
    composeTestRule.onNodeWithTag(C.Tag.listing_detail_title).assertTextEquals("Camping tent")

    composeTestRule.runOnUiThread { navController.popBackStack() }
    assertCurrentScreen(Screen.Browse)
  }

  @Test
  fun lenderCardOnListingDetailOpensOwnerProfile() {
    setAppSignedIn()
    openListingDetail()

    tapLenderCard()

    assertCurrentScreen(Screen.UserProfile, shownRoute = Screen.UserProfile.createRoute("owner-1"))
  }

  @Test
  fun listingOnSomeoneElsesProfileOpensListingDetail() {
    setAppSignedIn()
    openProfileOf(listing.ownerId)
    waitForTag(C.Tag.profile_listing_ + listing.id)

    tapListingOnProfile()

    waitForTag(C.Tag.listing_detail_screen)
    assertEquals(Screen.ListingDetail.route, navController.currentDestination?.route)
    assertEquals(
        listing.id,
        navController.currentBackStackEntry?.arguments?.getString(Screen.ARG_LISTING_ID),
    )
  }

  @Test
  fun lenderCardGoesBackToTheirProfileInsteadOfOpeningItAgain() {
    setAppSignedIn()
    openListingDetail()
    tapLenderCard()
    waitForTag(C.Tag.profile_listing_ + listing.id)
    val ownersProfile = navController.currentBackStackEntry?.id

    tapListingOnProfile()
    waitForTag(C.Tag.listing_detail_lender_card)
    tapLenderCard()
    waitForTag(C.Tag.profile_listing_ + listing.id)

    assertEquals(ownersProfile, navController.currentBackStackEntry?.id)
    // The round trip added nothing: only the first Listing detail and Browse are below.
    composeTestRule.runOnUiThread { navController.popBackStack() }
    composeTestRule.waitForIdle()
    assertEquals(Screen.ListingDetail.route, navController.currentDestination?.route)
    assertEquals(Screen.Browse.route, navController.previousBackStackEntry?.destination?.route)
  }

  @Test
  fun lenderCardOpensTheirProfileWhenSomeoneElsesIsInTheBackStack() {
    setAppSignedIn()
    openProfileOf("user-1")
    openListingDetail()

    tapLenderCard()
    waitForTag(C.Tag.profile_listing_ + listing.id)

    assertEquals(
        listing.ownerId,
        navController.currentBackStackEntry?.arguments?.getString(Screen.ARG_USER_ID),
    )
    assertEquals(
        Screen.ListingDetail.route,
        navController.previousBackStackEntry?.destination?.route,
    )
  }

  @Test
  fun doubleTapOnLenderCardOpensTheirProfileOnce() {
    setAppSignedIn()
    openListingDetail()

    doubleTapLenderCard()

    assertEquals(Screen.UserProfile.route, navController.currentDestination?.route)
    assertEquals(
        Screen.ListingDetail.route,
        navController.previousBackStackEntry?.destination?.route,
    )
  }

  @Test
  fun doubleTapOnLenderCardGoesBackToTheirProfileOnce() {
    setAppSignedIn()
    openProfileOf(listing.ownerId)
    val ownersProfile = navController.currentBackStackEntry?.id
    openListingDetail()

    doubleTapLenderCard()

    assertEquals(ownersProfile, navController.currentBackStackEntry?.id)
    assertEquals(Screen.Browse.route, navController.previousBackStackEntry?.destination?.route)
  }

  @Test
  fun lenderCardOnYourOwnListingGoesBackToYourProfile() {
    setAppSignedInAsOwner()
    openFromMenu(Screen.Profile)
    waitForTag(C.Tag.profile_listing_ + listing.id)
    val ownProfile = navController.currentBackStackEntry?.id

    tapListingOnProfile()
    waitForTag(C.Tag.listing_detail_lender_card)
    tapLenderCard()
    waitForTag(C.Tag.profile_listing_ + listing.id)

    assertEquals(ownProfile, navController.currentBackStackEntry?.id)
    // The round trip added nothing: only Browse is below, so Back does not show the profile twice.
    assertEquals(Screen.Browse.route, navController.previousBackStackEntry?.destination?.route)
  }

  @Test
  fun lenderCardOnYourOwnListingOpensYourProfileWhenItIsNotOpen() {
    setAppSignedInAsOwner()
    openListingDetail()
    waitForTag(C.Tag.listing_detail_lender_card)

    tapLenderCard()
    waitForTag(C.Tag.profile_listing_ + listing.id)

    assertCurrentScreen(Screen.Profile)
    assertEquals(
        Screen.ListingDetail.route,
        navController.previousBackStackEntry?.destination?.route,
    )
  }

  @Test
  fun someoneElsesProfileOfflineLoadsTheListingsOnceTheConnectionIsBack() {
    connectivity.setOnline(false)
    setAppSignedIn()
    openProfileOf(listing.ownerId)
    waitForTag(C.Tag.profile_listings_offline)
    composeTestRule.onNodeWithTag(C.Tag.profile_listing_ + listing.id).assertDoesNotExist()

    connectivity.setOnline(true)

    waitForTag(C.Tag.profile_listing_ + listing.id)
    composeTestRule.onNodeWithTag(C.Tag.profile_listings_offline).assertDoesNotExist()
  }

  @Test
  fun routeArgumentIsPassedToTheDestination() {
    setAppSignedIn()

    composeTestRule.runOnUiThread {
      NavigationActions(navController).navigateTo(Screen.RentalDetail.createRoute("rental-1"))
    }
    composeTestRule.waitForIdle()

    assertEquals(
        "rental-1",
        navController.currentBackStackEntry?.arguments?.getString(Screen.ARG_RENTAL_ID),
    )
  }

  @Test
  fun myRentalsShowsTheSignedInUsersRentals() {
    currentUser = AuthUser("uid", "john@epfl.ch", "John Doe")
    setApp()

    openFromMenu(Screen.MyRentals)

    waitForTag(C.Tag.my_rentals_row_ + rental.id)
    composeTestRule.onNodeWithTag(C.Tag.my_rentals_row_ + rental.id).assertIsDisplayed()
  }

  @Test
  fun tappingARentalOpensItsRentalDetail() {
    currentUser = AuthUser("uid", "john@epfl.ch", "John Doe")
    setApp()
    openFromMenu(Screen.MyRentals)
    waitForTag(C.Tag.my_rentals_row_ + rental.id)

    composeTestRule.onNodeWithTag(C.Tag.my_rentals_row_ + rental.id).performClick()

    assertCurrentScreen(Screen.RentalDetail, Screen.RentalDetail.createRoute(rental.id))
  }

  @Test
  fun editProfileSavesTheNameAndGoesBackToTheProfile() {
    setAppSignedIn()
    composeTestRule.onNodeWithTag(C.Tag.top_bar_profile_button).performClick()
    waitForTag(C.Tag.profile_edit_button)

    composeTestRule.onNodeWithTag(C.Tag.profile_edit_button).performScrollTo().performClick()
    assertCurrentScreen(Screen.EditProfile)
    waitForTag(C.Tag.edit_profile_name_field)
    composeTestRule.onNodeWithTag(C.Tag.edit_profile_name_field).performTextReplacement("New me")
    composeTestRule.onNodeWithTag(C.Tag.edit_profile_save_button).performClick()

    assertCurrentScreen(Screen.Profile)
    composeTestRule.onNodeWithTag(C.Tag.profile_name).assertTextEquals("New me")
    assertEquals("New me", profileRepository.profiles.single { it.uid == "me" }.name)
  }

  /** Opens Edit profile from the profile, as [me], over Browse and Profile, and types a name. */
  private fun openEditProfileAndTypeAName() {
    setAppSignedIn()
    composeTestRule.onNodeWithTag(C.Tag.top_bar_profile_button).performClick()
    waitForTag(C.Tag.profile_edit_button)
    composeTestRule.onNodeWithTag(C.Tag.profile_edit_button).performScrollTo().performClick()
    waitForTag(C.Tag.edit_profile_name_field)
    composeTestRule.onNodeWithTag(C.Tag.edit_profile_name_field).performTextReplacement("New me")
  }

  @Test
  fun editProfileShowsTheMenuAndProfileButtons() {
    openEditProfileAndTypeAName()

    composeTestRule.onNodeWithTag(C.Tag.top_bar_menu_button).assertIsDisplayed()
    composeTestRule.onNodeWithTag(C.Tag.top_bar_profile_button).assertIsDisplayed()
  }

  @Test
  fun discardAfterBackOnAChangedEditProfileReturnsToTheProfileWithoutSaving() {
    openEditProfileAndTypeAName()

    // Once the screen has caught up with the typed name, as a user's Back would.
    composeTestRule.waitForIdle()
    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
    composeTestRule.onNodeWithTag(C.Tag.discard_dialog_confirm).performClick()

    assertCurrentScreen(Screen.Profile)
    assertEquals(Screen.Browse.route, navController.previousBackStackEntry?.destination?.route)
    assertEquals("Me", profileRepository.profiles.single { it.uid == "me" }.name)
  }

  @Test
  fun aDrawerItemOnAChangedEditProfileAsksThenOpensItOnDiscard() {
    openEditProfileAndTypeAName()

    openFromMenu(Screen.MyRentals)

    composeTestRule.onNodeWithTag(C.Tag.discard_dialog).assertIsDisplayed()
    assertCurrentScreen(Screen.EditProfile)
    composeTestRule.onNodeWithTag(C.Tag.discard_dialog_confirm).performClick()
    assertCurrentScreen(Screen.MyRentals)
    assertEquals("Me", profileRepository.profiles.single { it.uid == "me" }.name)
  }

  @Test
  fun theProfileButtonOnAChangedEditProfileStaysOnKeepEditing() {
    openEditProfileAndTypeAName()

    composeTestRule.onNodeWithTag(C.Tag.top_bar_profile_button).performClick()
    composeTestRule.onNodeWithTag(C.Tag.discard_dialog_keep_editing).performClick()

    assertCurrentScreen(Screen.EditProfile)
    composeTestRule.onNodeWithTag(C.Tag.edit_profile_name_field).assertTextContains("New me")
  }

  @Test
  fun aDrawerItemWhileEditProfileSavesDoesNothingAndTheSaveEnds() {
    openEditProfileAndTypeAName()
    val gate = CompletableDeferred<Unit>()
    profileRepository.gate = gate
    composeTestRule.onNodeWithTag(C.Tag.edit_profile_save_button).performClick()

    openFromMenu(Screen.MyRentals)

    assertCurrentScreen(Screen.EditProfile)
    composeTestRule.onNodeWithTag(C.Tag.discard_dialog).assertDoesNotExist()
    gate.complete(Unit)
    assertCurrentScreen(Screen.Profile)
    assertEquals("New me", profileRepository.profiles.single { it.uid == "me" }.name)
  }

  @Test
  fun signOutFromProfileReturnsToSignInWithAnEmptyBackStack() {
    currentUser = AuthUser(uid = "me", email = "me@epfl.ch", name = "Me")
    setApp()
    composeTestRule.onNodeWithTag(C.Tag.top_bar_profile_button).performClick()
    waitForTag(C.Tag.profile_sign_out_button)

    composeTestRule.onNodeWithTag(C.Tag.profile_sign_out_button).performScrollTo().performClick()
    composeTestRule.waitForIdle()

    assertEquals(Screen.Auth.route, navController.currentDestination?.route)
    assertNull(navController.previousBackStackEntry)
    assertNull(currentUser)
    composeTestRule.onNodeWithTag(C.Tag.top_bar).assertDoesNotExist()
  }

  /** Opens Create listing from the drawer and types a title, so the form has changes. */
  private fun openCreateListingAndTypeATitle() {
    openFromMenu(Screen.CreateListing)
    composeTestRule
        .onNodeWithTag(C.Tag.create_listing_title_field)
        .performScrollTo()
        .performTextReplacement("Tent")
  }

  @Test
  fun backOnAnUntouchedCreateListingReturnsToBrowseAtOnce() {
    setAppSignedIn()
    openFromMenu(Screen.CreateListing)
    assertCurrentScreen(Screen.CreateListing)

    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }

    assertCurrentScreen(Screen.Browse)
    composeTestRule.onNodeWithTag(C.Tag.discard_dialog).assertDoesNotExist()
  }

  @Test
  fun aDrawerItemOnAChangedCreateListingAsksThenOpensItOnDiscard() {
    setAppSignedIn()
    openCreateListingAndTypeATitle()

    openFromMenu(Screen.MyRentals)

    composeTestRule.onNodeWithTag(C.Tag.discard_dialog).assertIsDisplayed()
    assertCurrentScreen(Screen.CreateListing)
    composeTestRule.onNodeWithTag(C.Tag.discard_dialog_confirm).performClick()
    assertCurrentScreen(Screen.MyRentals)
  }

  @Test
  fun theCreateListingDrawerItemOnAChangedFormAsksNothingAndKeepsIt() {
    setAppSignedIn()
    openCreateListingAndTypeATitle()

    openFromMenu(Screen.CreateListing)

    composeTestRule.onNodeWithTag(C.Tag.discard_dialog).assertDoesNotExist()
    assertCurrentScreen(Screen.CreateListing)
    composeTestRule.onNodeWithTag(C.Tag.create_listing_title_field).assertTextContains("Tent")
  }

  @Test
  fun theProfileButtonOnAChangedCreateListingStaysOnKeepEditing() {
    setAppSignedIn()
    openCreateListingAndTypeATitle()

    composeTestRule.onNodeWithTag(C.Tag.top_bar_profile_button).performClick()
    composeTestRule.onNodeWithTag(C.Tag.discard_dialog_keep_editing).performClick()

    assertCurrentScreen(Screen.CreateListing)
    composeTestRule.onNodeWithTag(C.Tag.create_listing_title_field).assertTextContains("Tent")
  }

  private companion object {
    // NavHost fades between routes in 700 ms; 60 frames of 16 ms cover it.
    const val FADE_FRAMES = 60
  }
}
