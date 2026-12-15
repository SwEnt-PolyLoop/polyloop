// Made with Claude.

package com.swent.polyloop.e2e

import android.Manifest
import android.util.Log
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.AccessibilityAction
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertContentDescriptionEquals as composeAssertContentDescriptionEquals
import androidx.compose.ui.test.assertIsDisplayed as composeAssertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled as composeAssertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled as composeAssertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected as composeAssertIsNotSelected
import androidx.compose.ui.test.assertIsSelected as composeAssertIsSelected
import androidx.compose.ui.test.assertTextContains as composeAssertTextContains
import androidx.compose.ui.test.assertTextEquals as composeAssertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot as composeGetUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick as composePerformClick
import androidx.compose.ui.test.performScrollTo as composePerformScrollTo
import androidx.compose.ui.test.performSemanticsAction as composePerformSemanticsAction
import androidx.compose.ui.test.performTextInput as composePerformTextInput
import androidx.compose.ui.test.performTextReplacement as composePerformTextReplacement
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.google.firebase.Firebase
import com.google.firebase.Timestamp
import com.google.firebase.auth.auth
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.firestore
import com.swent.polyloop.PolyLoopApp
import com.swent.polyloop.model.RepositoryProvider
import com.swent.polyloop.model.connectivity.FakeConnectivityRepository
import com.swent.polyloop.model.listing.BookedRange
import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingCategory
import com.swent.polyloop.model.listing.ListingFields
import com.swent.polyloop.model.listing.ListingStatus
import com.swent.polyloop.model.listing.listingToDocument
import com.swent.polyloop.model.profile.ProfileFields
import com.swent.polyloop.model.rental.InMemoryServerClockStore
import com.swent.polyloop.model.rental.Rental
import com.swent.polyloop.model.rental.RentalFields
import com.swent.polyloop.model.rental.RentalStatus
import com.swent.polyloop.model.rental.ServerClock
import com.swent.polyloop.model.wallet.WalletFields
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.navigation.Screen
import com.swent.polyloop.utils.FirebaseEmulator
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule

/**
 * What every end-to-end test shares: the whole app as merged on main, with the real repositories
 * pointed at the Firebase emulators (Auth, Firestore, Storage, Functions). Only the network status
 * is faked ([connectivity]), so a test can go offline without losing the emulators, and the server
 * clock keeps its time in memory. Needs `functions/` built and `firebase emulators:start --only
 * auth,firestore,storage,functions`, as on the CI.
 *
 * Most tests write what a Cloud Function would write (another user's data, an offer, a dispute, a
 * wallet) as an admin, to open a screen in a given state. [RentalFlowEndToEndTest] instead goes
 * through the real Functions, from the request to the accepted rental; the other steps that call a
 * Function (declining, countering, the handover scans, proposing a split...) are not covered yet.
 *
 * Each test signs up a new account ([email]), and the cleanup deletes it with everything the test
 * wrote, so runs never get in each other's way.
 */
abstract class EndToEndTestBase {

  // Browse asks for the coarse location when it is not granted; granted here, no dialog opens.
  @get:Rule(order = 0)
  val locationPermissionRule = GrantPermissionRule.grant(Manifest.permission.ACCESS_COARSE_LOCATION)

  @get:Rule val composeTestRule = createComposeRule()

  // Set to false before the cleanup, to take the app off the screen.
  private var showApp by mutableStateOf(true)

  protected lateinit var navController: NavHostController

  private lateinit var backDispatcher: OnBackPressedDispatcher

  /** The network status the app sees; Firestore itself stays online unless [goOffline] is used. */
  protected val connectivity = FakeConnectivityRepository(online = true)

  protected val context = InstrumentationRegistry.getInstrumentation().targetContext!!

  // A new account for each run, so accounts left by earlier runs never get in the way.
  protected val email = "e2e-${UUID.randomUUID().toString().take(8)}@epfl.ch"

  // Other users: only their profiles and data exist, written as an admin, never an account.
  protected val lenderId = "lender-${UUID.randomUUID()}"
  protected val borrowerId = "borrower-${UUID.randomUUID()}"

  // A made-up word in the titles, so a search finds only this test's listings.
  protected val titleWord = List(8) { ('a'..'z').random() }.joinToString("")

  // The first day a listing is available. It is tomorrow at the earliest: today is a pickup day,
  // and a run that goes past midnight still finds it selectable. The test's days, up to
  // LAST_TEST_DAY days later, fall in the same month, so the date picker shows them all at once.
  protected val firstDay: LocalDate =
      LocalDate.now().plusDays(1).let {
        if (it.plusDays(LAST_TEST_DAY).month == it.month) it else it.plusMonths(1).withDayOfMonth(1)
      }

  // Paths of the documents and collections written by the test or by the app, deleted after it.
  // Sets, in the order added: a rental the test seeded is also found among the user's requests.
  private val seededDocs = mutableSetOf<String>()
  private val seededCollections = mutableSetOf<String>()

  // The accounts of [signUpAnotherUser], deleted after the test like [email].
  private val otherAccounts = mutableListOf<String>()

  @Before
  fun setUpEndToEnd() {
    // End-to-end tests call Cloud Functions, so they need the Functions emulator too.
    FirebaseEmulator.connect(withFunctions = true)
    // A session kept by an earlier test would skip the Sign-up / login screen.
    Firebase.auth.signOut()
    RepositoryProvider.reset()
    RepositoryProvider.connectivityRepository = connectivity
    // Saves in memory, so no test writes a server time to the app's real preferences.
    RepositoryProvider.serverClock =
        ServerClock(
            RepositoryProvider.rentalRepository,
            InMemoryServerClockStore(),
            bootCount = { 0 },
        )
  }

  @After
  fun tearDownEndToEnd() {
    try {
      // Takes the app off the screen first, so its screens and auth navigation do not react to
      // the deletes and the sign-out below.
      composeTestRule.runOnIdle { showApp = false }
      composeTestRule.waitForIdle()
    } finally {
      // Only on the emulators: if connect() failed, Firebase still points at the real project.
      if (FirebaseEmulator.connected) deleteTestData()
      RepositoryProvider.reset()
    }
  }

  /** Deletes what the test wrote, then signs out. */
  private fun deleteTestData() {
    // Best effort, but bounded: a delete waits for the server, so a lost emulator would hang here.
    runBlocking {
      withTimeoutOrNull(CLEANUP_TIMEOUT_MS) {
        // A test that went offline leaves Firestore's network off for the next tests otherwise.
        bestEffort { Firebase.firestore.enableNetwork().await() }
        // The requests the app sent for the user: their ids are only known once their chat opens,
        // so a test that failed before would leave them behind.
        bestEffort {
          val uid = Firebase.auth.currentUser?.uid ?: return@bestEffort
          Firebase.firestore
              .collection(RentalFields.COLLECTION)
              .whereEqualTo(RentalFields.BORROWER_ID, uid)
              .get(Source.SERVER)
              .await()
              .documents
              .forEach { trackRental(it.id) }
        }
        // As an admin: the rules forbid the user to delete other people's data or a rental.
        seededCollections.forEach { path ->
          bestEffort {
            runInterruptible(Dispatchers.IO) { FirebaseEmulator.deleteCollectionAsAdmin(path) }
          }
        }
        seededDocs.forEach { path ->
          bestEffort {
            runInterruptible(Dispatchers.IO) { FirebaseEmulator.deleteDocumentAsAdmin(path) }
          }
        }
        deleteAccount(email)
        otherAccounts.forEach { deleteAccount(it) }
      }
    }
    Firebase.auth.signOut()
  }

  /**
   * Shows [PolyLoopApp], the screens MainActivity shows inside its theme. A [uriHandler] receives
   * the links the app opens in other apps (e.g. Navigate), instead of the phone.
   */
  protected fun setApp(uriHandler: UriHandler? = null) {
    composeTestRule.setContent {
      if (showApp) {
        backDispatcher = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
        navController = rememberNavController()
        CompositionLocalProvider(LocalUriHandler provides (uriHandler ?: LocalUriHandler.current)) {
          PolyLoopApp(navController = navController)
        }
      }
    }
    // On CI the activity is sometimes paused for a moment just after the emulator boots, and
    // Compose then reports no screen at all (#196): wait for it to come back before the first step.
    waitFor(isRoot())
  }

  /**
   * Creates the verified account [email] with its profile, without the UI, and leaves it signed in:
   * [setApp] then opens on Browse. For the tests whose subject is not signing up. Returns its uid.
   */
  protected fun signInWithoutTheUi(): String = createAccount(email, USER_NAME)

  /**
   * Creates a second verified account, [otherEmail], with the profile of [name], without the UI,
   * and signs it out again: the test logs in as that user through the app, with [PASSWORD]. For the
   * tests where another user acts, not only owns data. Returns its uid.
   */
  protected fun signUpAnotherUser(otherEmail: String, name: String): String {
    val uid = createAccount(otherEmail, name)
    otherAccounts += otherEmail
    Firebase.auth.signOut()
    return uid
  }

  /** Creates the verified account [accountEmail] with the profile of [name]; it stays signed in. */
  private fun createAccount(accountEmail: String, name: String): String {
    val uid = runBlocking { FirebaseEmulator.signUpVerified(accountEmail, PASSWORD) }
    // The profile the first verified log-in would have created; deleted with the account.
    FirebaseEmulator.createDocumentAsAdmin(
        "${ProfileFields.COLLECTION}/$uid",
        profileFields(name),
    )
    return uid
  }

  /** Writes the profile of another user [uid], as the app would have saved it. */
  protected fun seedProfile(uid: String, name: String, rating: Double = 0.0, reviews: Int = 0) {
    val path = "${ProfileFields.COLLECTION}/$uid"
    FirebaseEmulator.createDocumentAsAdmin(
        path,
        profileFields(name, rating, reviews),
    )
    seededDocs += path
    // The wallet `createWalletOnProfile` creates for the new profile.
    seededDocs += walletPath(uid)
    seededCollections += walletHistoryPath(uid)
  }

  /**
   * A listing of [ownerId], as the app and the Cloud Functions would have saved it, available from
   * [from] to [to]. Called before [setApp] when Browse must show it: Browse loads the listings when
   * it opens.
   */
  protected fun seedListing(
      ownerId: String = lenderId,
      title: String = "Camping tent $titleWord",
      status: ListingStatus = ListingStatus.PUBLISHED,
      from: LocalDate = firstDay,
      to: LocalDate = firstDay.plusDays(3),
      bookedRanges: List<BookedRange> = emptyList(),
  ): Listing {
    val listing =
        Listing(
            id = UUID.randomUUID().toString(),
            ownerId = ownerId,
            title = title,
            description = "Light 2-person tent.",
            category = ListingCategory.SPORTS_OUTDOOR,
            photoUrls = emptyList(),
            pricePerDay = PRICE_PER_DAY,
            itemValue = ITEM_VALUE,
            availableFrom = from,
            availableTo = to,
            status = status,
            pickupArea = "Ecublens",
            dropOffArea = "Renens",
            bookedRanges = bookedRanges,
        )
    val path = "${ListingFields.COLLECTION}/${listing.id}"
    FirebaseEmulator.createDocumentAsAdmin(
        path,
        listingToDocument(listing) +
            (ListingFields.BOOKED_RANGES to bookedRangesFields(bookedRanges)),
    )
    seededDocs += path
    return listing
  }

  /** The Firestore value of [ranges], as the Cloud Function that accepts rentals writes it. */
  protected fun bookedRangesFields(ranges: List<BookedRange>) = ranges.map {
    mapOf(
        ListingFields.RANGE_START to it.start.toString(),
        ListingFields.RANGE_END to it.end.toString(),
    )
  }

  /**
   * A rental of [listing] by [borrower] from [start] to [end], as the app and the Cloud Functions
   * would have saved it at [status]. [createdAt] orders the rentals on My rentals; [extra] adds or
   * replaces fields, e.g. an offer or a deposit. Returns its id.
   */
  protected fun seedRental(
      listing: Listing,
      borrower: String,
      borrowerName: String,
      ownerName: String,
      start: LocalDate,
      end: LocalDate,
      status: RentalStatus,
      createdAt: Instant = Instant.now(),
      extra: Map<String, Any?> = emptyMap(),
  ): String {
    val id = UUID.randomUUID().toString()
    val created = timestamp(createdAt)
    val fields =
        mapOf(
            RentalFields.LISTING_ID to listing.id,
            RentalFields.LISTING_TITLE to listing.title,
            RentalFields.LISTING_PHOTO_URL to "",
            RentalFields.OWNER_ID to listing.ownerId,
            RentalFields.OWNER_NAME to ownerName,
            RentalFields.BORROWER_ID to borrower,
            RentalFields.BORROWER_NAME to borrowerName,
            RentalFields.PARTICIPANTS to listOf(listing.ownerId, borrower),
            RentalFields.START_DATE to start.toString(),
            RentalFields.END_DATE to end.toString(),
            RentalFields.STATUS to status.name,
            RentalFields.PRICE_PER_DAY to listing.pricePerDay,
            RentalFields.TOTAL_PRICE to Rental.totalPrice(listing.pricePerDay, start, end),
            RentalFields.PICKUP_AREA to listing.pickupArea,
            RentalFields.DROP_OFF_AREA to listing.dropOffArea,
            RentalFields.PICKUP_ADDRESS to "",
            RentalFields.RETURN_ADDRESS to "",
            RentalFields.CREATED_AT to created,
            RentalFields.LAST_MESSAGE to "",
            RentalFields.LAST_MESSAGE_AT to created,
        ) + extra
    FirebaseEmulator.createDocumentAsAdmin("${RentalFields.COLLECTION}/$id", fields)
    trackRental(id)
    return id
  }

  /**
   * Deletes the rental [id] after the test, including one the app created, with its messages and
   * what the Cloud Functions keep under it (the addresses of an offer, the handover codes).
   */
  protected fun trackRental(id: String) {
    val path = "${RentalFields.COLLECTION}/$id"
    seededDocs += path
    RENTAL_SUBCOLLECTIONS.forEach { seededCollections += "$path/$it" }
  }

  /**
   * The wallet of [uid], in PP, as the Cloud Functions write it. Returns its path, under which the
   * history goes. It replaces the wallet that `createWalletOnProfile` (#412) creates for a new
   * profile when the Functions emulator runs.
   */
  protected fun seedWallet(
      uid: String,
      available: Int,
      heldAsDeposits: Int = 0,
      heldForRentals: Int = 0,
  ): String {
    val path = walletPath(uid)
    FirebaseEmulator.setDocumentAsAdmin(
        path,
        mapOf(
            WalletFields.AVAILABLE to available,
            WalletFields.HELD_AS_DEPOSITS to heldAsDeposits,
            WalletFields.HELD_FOR_RENTALS to heldForRentals,
        ),
    )
    trackDocument(path)
    return path
  }

  /** Deletes the document at [path], written by the test as an admin, after the test. */
  protected fun trackDocument(path: String) {
    seededDocs += path
  }

  /** Cuts Firestore off the network and tells the app it is offline, like a phone losing it. */
  protected fun goOffline() {
    runBlocking { Firebase.firestore.disableNetwork().await() }
    connectivity.setOnline(false)
    composeTestRule.waitForIdle()
  }

  /** Undoes [goOffline]. */
  protected fun goOnline() {
    runBlocking { Firebase.firestore.enableNetwork().await() }
    connectivity.setOnline(true)
    composeTestRule.waitForIdle()
  }

  protected fun timestamp(instant: Instant) = Timestamp(instant.epochSecond, instant.nano)

  protected fun openFromMenu(screen: Screen.TopLevel) {
    // Just after setApp, a signed-in user still waits on Auth's profile check, which has no top
    // bar: on a slow device the first step would look for the menu before Browse shows it.
    waitForTag(C.Tag.top_bar_menu_button)
    composeTestRule.onNodeWithTag(C.Tag.top_bar_menu_button).performClick()
    composeTestRule.onNodeWithTag(C.Tag.drawerItem(screen.route)).performScrollTo().performClick()
  }

  /** Presses the system Back button. */
  protected fun pressBack() {
    composeTestRule.runOnUiThread { backDispatcher.onBackPressed() }
    composeTestRule.waitForIdle()
  }

  protected fun assertRoute(screen: Screen) {
    composeTestRule.waitForIdle()
    assertEquals(screen.route, navController.currentDestination?.route)
  }

  protected fun fillField(tag: String, text: String) {
    composeTestRule.onNodeWithTag(tag).performScrollTo().performTextInput(text)
  }

  /** The node [tag] inside the node [parentTag], e.g. a text merged into its row. */
  protected fun inNode(parentTag: String, tag: String): SemanticsNodeInteraction =
      composeTestRule.onNode(
          hasTestTag(tag) and hasAnyAncestor(hasTestTag(parentTag)),
          useUnmergedTree = true,
      )

  /** Waits for [tag] to be shown; Firebase calls take longer than in-memory fakes. */
  protected fun waitForTag(tag: String) = waitFor(hasTestTag(tag))

  protected fun waitForText(tag: String, text: String) = waitFor(hasTestTag(tag) and hasText(text))

  protected fun waitUntilEnabled(tag: String) = waitFor(hasTestTag(tag) and isEnabled())

  /** Waits for the button [tag] to accept a press, e.g. after a request ends, then presses it. */
  protected fun pressWhenEnabled(tag: String) {
    waitUntilEnabled(tag)
    composeTestRule.onNodeWithTag(tag).performScrollTo().performClick()
    composeTestRule.waitForIdle()
  }

  /**
   * Waits for a node matching [matcher]. While the activity is paused there is no screen at all,
   * which counts as not found yet instead of failing the test (#196).
   */
  protected fun waitFor(matcher: SemanticsMatcher, timeoutMillis: Long = TIMEOUT_MS) =
      composeTestRule.waitForNode(matcher, timeoutMillis)

  /**
   * Waits until no node matches [matcher] on a screen that is shown: while the activity is paused
   * there is no screen at all, which would otherwise pass for no such node (#196). After a Cloud
   * Function call, pass [FUNCTION_TIMEOUT_MS] as [timeoutMillis].
   */
  protected fun waitForNone(matcher: SemanticsMatcher, timeoutMillis: Long = TIMEOUT_MS) {
    composeTestRule.waitUntil(timeoutMillis = timeoutMillis) {
      composeTestRule.hasScreen() &&
          composeTestRule
              .onAllNodes(matcher, useUnmergedTree = true)
              .fetchSemanticsNodes(atLeastOneRootRequired = false)
              .isEmpty()
    }
  }

  /** See [retryWhenPaused]. */
  protected fun <T> whenResumed(step: () -> T): T = composeTestRule.retryWhenPaused(step)

  /**
   * Like Compose's `assertDoesNotExist`, which a pause would let pass without a screen (#196). A
   * member of Compose, it cannot be replaced under the same name like the steps below.
   */
  protected fun SemanticsNodeInteraction.assertAbsent() = composeTestRule.checkWhileShown {
    assertDoesNotExist()
  }

  // The Compose actions and assertions the tests use, run through whenResumed so that every step
  // survives a pause. As members, they take precedence over Compose's own, which the tests do not
  // import.

  protected fun SemanticsNodeInteraction.performClick() = whenResumed { composePerformClick() }

  protected fun SemanticsNodeInteraction.performScrollTo() = whenResumed {
    composePerformScrollTo()
  }

  protected fun SemanticsNodeInteraction.performSemanticsAction(
      key: SemanticsPropertyKey<AccessibilityAction<() -> Boolean>>
  ) = whenResumed { composePerformSemanticsAction(key) }

  protected fun SemanticsNodeInteraction.performTextInput(text: String) = whenResumed {
    composePerformTextInput(text)
  }

  protected fun SemanticsNodeInteraction.performTextReplacement(text: String) = whenResumed {
    composePerformTextReplacement(text)
  }

  protected fun SemanticsNodeInteraction.assertIsDisplayed() = whenResumed {
    composeAssertIsDisplayed()
  }

  protected fun SemanticsNodeInteraction.assertIsEnabled() = whenResumed {
    composeAssertIsEnabled()
  }

  protected fun SemanticsNodeInteraction.assertIsNotEnabled() = whenResumed {
    composeAssertIsNotEnabled()
  }

  protected fun SemanticsNodeInteraction.assertIsSelected() = whenResumed {
    composeAssertIsSelected()
  }

  protected fun SemanticsNodeInteraction.assertIsNotSelected() = whenResumed {
    composeAssertIsNotSelected()
  }

  protected fun SemanticsNodeInteraction.assertTextEquals(vararg values: String) = whenResumed {
    composeAssertTextEquals(*values)
  }

  protected fun SemanticsNodeInteraction.assertTextContains(
      value: String,
      substring: Boolean = false,
  ) = whenResumed { composeAssertTextContains(value, substring = substring) }

  protected fun SemanticsNodeInteraction.assertContentDescriptionEquals(vararg values: String) =
      whenResumed {
        composeAssertContentDescriptionEquals(*values)
      }

  protected fun SemanticsNodeInteraction.getUnclippedBoundsInRoot() = whenResumed {
    composeGetUnclippedBoundsInRoot()
  }

  /** Taps [start] then [end] in the open date picker. */
  protected fun pickDays(start: LocalDate, end: LocalDate) {
    pickDay(start)
    pickDay(end)
  }

  /**
   * Taps [day] in the open date picker, moving to its month with the arrows. Fails with a clear
   * message if the picker cannot show that month, i.e. [day] is outside the window.
   */
  protected fun pickDay(day: LocalDate) {
    showMonthOf(day)
    composeTestRule.onNodeWithTag(C.Tag.datePickerDay(day)).performScrollTo().performClick()
  }

  /** Moves the open date picker to the month of [day] with its arrows. */
  protected fun showMonthOf(day: LocalDate) {
    val target = YearMonth.from(day)
    var shown = shownMonth()
    var moves = 0
    while (shown != target) {
      // A click that does not change the month would otherwise loop forever.
      if (moves++ == MAX_MONTH_MOVES) fail("The date picker never reached the month of $day")
      val arrow = if (shown < target) C.Tag.date_picker_next_month else C.Tag.date_picker_prev_month
      if (
          whenResumed {
            composeTestRule
                .onAllNodes(hasTestTag(arrow) and isEnabled())
                .fetchSemanticsNodes()
                .isEmpty()
          }
      ) {
        fail("The date picker shows $shown and cannot move towards $day")
      }
      composeTestRule.onNodeWithTag(arrow).performClick()
      shown = shownMonth()
    }
  }

  /** The month the open date picker shows, read from the tag of one of its days. */
  private fun shownMonth(): YearMonth {
    val dayTag = C.Tag.datePickerDay(firstDay).removeSuffix(firstDay.toString())
    val tag = whenResumed {
      composeTestRule
          .onAllNodes(SemanticsMatcher("is a day") { it.testTag()?.startsWith(dayTag) == true })
          .fetchSemanticsNodes()
          .first()
          .testTag()!!
    }
    return YearMonth.from(LocalDate.parse(tag.removePrefix(dayTag)))
  }

  private fun SemanticsNode.testTag(): String? = config.getOrNull(SemanticsProperties.TestTag)

  /** What the end-to-end tests share, including the ones that cannot extend this class. */
  internal companion object {
    const val TAG = "EndToEndTest"
    // Roles, not first names: the signed-in user, and the other users of the test data.
    const val USER_NAME = "Signed-in user"
    const val LENDER_NAME = "Lender"
    const val BORROWER_NAME = "Borrower"
    const val PASSWORD = "Password123!"
    const val PRICE_PER_DAY = 5
    const val ITEM_VALUE = 120
    const val TIMEOUT_MS = 15_000L
    const val CLEANUP_TIMEOUT_MS = 30_000L

    /**
     * How long a step that calls a Cloud Function may take: the Functions emulator loads the code
     * at its first call, which takes much longer than the calls after it.
     */
    const val FUNCTION_TIMEOUT_MS = 60_000L

    /** What the Cloud Functions keep under a rental, besides its messages. */
    val RENTAL_SUBCOLLECTIONS = listOf("messages", "private", "handoverCodes")

    fun walletPath(uid: String) = "${WalletFields.COLLECTION}/$uid"

    fun walletHistoryPath(uid: String) = "${walletPath(uid)}/${WalletFields.TRANSACTIONS}"

    /** How many pauses of the activity one step survives (#196). */
    const val MAX_PAUSES = 3

    /** The start of the error Compose throws while the activity is paused (#196). */
    const val NO_SCREEN = "No compose hierarchies found"

    /** How many days after [firstDay] the tests use at most. */
    const val LAST_TEST_DAY = 9L

    /** The test's days are at most two months away; a year leaves plenty of room. */
    const val MAX_MONTH_MOVES = 12

    /**
     * Deletes the account [email], its profile and the wallet `createWalletOnProfile` created for
     * it, if the test got as far as signing up. Signs in again only if [email] is not the signed-in
     * user.
     */
    suspend fun deleteAccount(email: String) {
      bestEffort {
        val user =
            Firebase.auth.currentUser?.takeIf { it.email == email }
                ?: Firebase.auth.signInWithEmailAndPassword(email, PASSWORD).await().user
        if (user != null) {
          // Separate steps, so a failed profile or wallet delete still deletes the account.
          bestEffort {
            runInterruptible(Dispatchers.IO) {
              FirebaseEmulator.deleteDocumentAsAdmin("${ProfileFields.COLLECTION}/${user.uid}")
            }
          }
          bestEffort {
            runInterruptible(Dispatchers.IO) {
              FirebaseEmulator.deleteCollectionAsAdmin(walletHistoryPath(user.uid))
              FirebaseEmulator.deleteDocumentAsAdmin(walletPath(user.uid))
            }
          }
          user.delete().await()
        }
      }
    }

    /** The fields of a profile, as the app saves it. */
    fun profileFields(name: String, rating: Double = 0.0, reviews: Int = 0) =
        mapOf(
            ProfileFields.NAME to name,
            ProfileFields.PHOTO_URL to "",
            ProfileFields.AVERAGE_RATING to rating,
            ProfileFields.REVIEW_COUNT to reviews,
        )

    /**
     * Waits for a node matching [matcher]. While the activity is paused there is no screen at all,
     * which counts as not found yet instead of failing the test (#196).
     */
    fun ComposeTestRule.waitForNode(matcher: SemanticsMatcher, timeoutMillis: Long = TIMEOUT_MS) {
      waitUntil(timeoutMillis = timeoutMillis) {
        onAllNodes(matcher, useUnmergedTree = true)
            .fetchSemanticsNodes(atLeastOneRootRequired = false)
            .isNotEmpty()
      }
    }

    /** True while the app shows a screen, i.e. its activity is not paused (#196). */
    fun ComposeTestRule.hasScreen() =
        onAllNodes(isRoot()).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

    /**
     * Runs [check] on a shown screen, and again if the activity was paused meanwhile: a check that
     * a node is missing would otherwise pass without any screen (#196).
     */
    fun ComposeTestRule.checkWhileShown(check: () -> Unit) {
      repeat(MAX_PAUSES + 1) {
        waitForNode(isRoot())
        check()
        if (hasScreen()) return
      }
      fail("The app stayed paused")
    }

    /** Checks that no node matches [matcher], on a shown screen (see [checkWhileShown]). */
    fun ComposeTestRule.assertAbsent(matcher: SemanticsMatcher) = checkWhileShown {
      onNode(matcher, useUnmergedTree = true).assertDoesNotExist()
    }

    /**
     * Runs [step] again once the app is back if the activity was paused when it looked for the
     * screen (#196). The step had not touched anything yet: Compose looks for the screen before
     * acting, and fails with "No compose hierarchies" when there is none.
     */
    fun <T> ComposeTestRule.retryWhenPaused(step: () -> T): T {
      repeat(MAX_PAUSES) {
        try {
          return step()
        } catch (e: IllegalStateException) {
          if (e.message?.startsWith(NO_SCREEN) != true) throw e
          Log.w(TAG, "The app was paused, waiting for it to come back", e)
          waitForNode(isRoot())
        }
      }
      return step()
    }

    /**
     * Runs [block] and ignores its failure, but not a cancellation: the cleanup timeout must still
     * stop the remaining steps.
     */
    suspend fun bestEffort(block: suspend () -> Unit) {
      try {
        block()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.w(TAG, "Cleanup step failed", e)
      }
    }
  }
}
