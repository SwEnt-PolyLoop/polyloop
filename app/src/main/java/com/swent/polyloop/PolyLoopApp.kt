// Edited with Claude.

package com.swent.polyloop

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.swent.polyloop.model.RepositoryProvider
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.admin.AdminReviewScreen
import com.swent.polyloop.ui.admin.AdminReviewViewModel
import com.swent.polyloop.ui.authentication.AuthScreen
import com.swent.polyloop.ui.authentication.AuthViewModel
import com.swent.polyloop.ui.authentication.CheckInboxScreen
import com.swent.polyloop.ui.authentication.ForgotPasswordScreen
import com.swent.polyloop.ui.browse.BrowseScreen
import com.swent.polyloop.ui.browse.BrowseViewModel
import com.swent.polyloop.ui.chat.ChatScreen
import com.swent.polyloop.ui.chat.ChatViewModel
import com.swent.polyloop.ui.chatlist.ChatListScreen
import com.swent.polyloop.ui.chatlist.ChatListViewModel
import com.swent.polyloop.ui.components.ProvideToday
import com.swent.polyloop.ui.createlisting.CreateListingScreen
import com.swent.polyloop.ui.createlisting.CreateListingViewModel
import com.swent.polyloop.ui.dispute.DisputeScreen
import com.swent.polyloop.ui.dispute.DisputeViewModel
import com.swent.polyloop.ui.handover.HandoverScreen
import com.swent.polyloop.ui.handover.HandoverViewModel
import com.swent.polyloop.ui.listingdetail.ListingDetailScreen
import com.swent.polyloop.ui.listingdetail.ListingDetailViewModel
import com.swent.polyloop.ui.myrentals.MyRentalsScreen
import com.swent.polyloop.ui.myrentals.MyRentalsViewModel
import com.swent.polyloop.ui.navigation.DrawerViewModel
import com.swent.polyloop.ui.navigation.LeaveGuard
import com.swent.polyloop.ui.navigation.LocalLeaveGuard
import com.swent.polyloop.ui.navigation.NavigationActions
import com.swent.polyloop.ui.navigation.PolyLoopDrawerContent
import com.swent.polyloop.ui.navigation.PolyLoopTopBar
import com.swent.polyloop.ui.navigation.Screen
import com.swent.polyloop.ui.profile.EditProfileScreen
import com.swent.polyloop.ui.profile.EditProfileViewModel
import com.swent.polyloop.ui.profile.ProfileScreen
import com.swent.polyloop.ui.profile.ProfileViewModel
import com.swent.polyloop.ui.rentaldetail.RentalDetailScreen
import com.swent.polyloop.ui.rentaldetail.RentalDetailViewModel
import com.swent.polyloop.ui.reviewrequest.ReviewRequestScreen
import com.swent.polyloop.ui.reviewrequest.ReviewRequestViewModel
import com.swent.polyloop.ui.wallet.WalletScreen
import com.swent.polyloop.ui.wallet.WalletViewModel
import kotlinx.coroutines.launch

/**
 * The app's navigation: the navigation drawer, the top bar and a NavHost holding every route.
 *
 * The app always starts on sign-up / login, even for a user already signed in: [AuthViewModel]
 * checks that their profile exists before letting them on to Browse.
 */
@Composable
fun PolyLoopApp(navController: NavHostController = rememberNavController()) {
  val navigationActions = remember(navController) { NavigationActions(navController) }
  // Lets a screen with unsaved changes ask before the drawer or the top bar leaves it.
  val leaveGuard = remember { LeaveGuard() }
  val currentBackStackEntry by navController.currentBackStackEntryAsState()
  val currentRoute = currentBackStackEntry?.destination?.route

  // Lives as long as the app, shared by every screen's drawer.
  val drawerViewModel: DrawerViewModel =
      viewModel(
          factory =
              DrawerViewModel.Factory(
                  RepositoryProvider.profileRepository,
                  RepositoryProvider.authRepository,
              )
      )
  val drawerUiState by drawerViewModel.uiState.collectAsStateWithLifecycle()
  // Every sign-in and sign-out changes the route, so the drawer follows the signed-in user.
  LaunchedEffect(currentRoute) { drawerViewModel.refresh() }
  val drawerState = rememberDrawerState(DrawerValue.Closed)
  val scope = rememberCoroutineScope()
  // Added only while the drawer opens or is open, so it is registered after the NavHost's handler
  // and called first: Back closes the drawer instead of leaving the screen under it.
  if (drawerState.targetValue == DrawerValue.Open) {
    BackHandler { scope.launch { drawerState.close() } }
  }

  ModalNavigationDrawer(
      drawerState = drawerState,
      // Opened only by the menu button, so swipes on carousels never open it; swiping closes it.
      gesturesEnabled = drawerState.isOpen,
      drawerContent = {
        PolyLoopDrawerContent(
            profile = drawerUiState.profile,
            destinations = Screen.topLevelDestinations(drawerUiState.isAdmin),
            currentRoute = currentRoute,
            onDestinationClick = { screen ->
              scope.launch { drawerState.close() }
              // The current screen's own item goes nowhere, so it has nothing to ask about.
              if (screen.route != currentRoute) {
                leaveGuard.leave { navigationActions.navigateTo(screen) }
              }
            },
        )
      },
  ) {
    // Today's date for every screen, kept up to date across midnight (see LocalToday).
    ProvideToday {
      CompositionLocalProvider(LocalLeaveGuard provides leaveGuard) {
        PolyLoopScaffold(navController, navigationActions, currentRoute) {
          scope.launch { drawerState.open() }
        }
      }
    }
  }
}

/** The top bar over a NavHost holding every route; [onMenuClick] opens the drawer. */
@Composable
private fun PolyLoopScaffold(
    navController: NavHostController,
    navigationActions: NavigationActions,
    currentRoute: String?,
    onMenuClick: () -> Unit,
) {
  val leaveGuard = LocalLeaveGuard.current
  Scaffold(
      topBar = {
        if (currentRoute != null && currentRoute != Screen.Auth.route) {
          PolyLoopTopBar(
              onMenuClick = onMenuClick,
              onProfileClick = {
                leaveGuard.leave { navigationActions.navigateTo(Screen.Profile) }
              },
          )
        }
      }
  ) { innerPadding ->
    NavHost(
        navController = navController,
        startDestination = Screen.Auth.route,
        // The screens end above the keyboard instead of being pushed up by it (the manifest's
        // adjustResize stops that). The keyboard covers the navigation bar, which innerPadding
        // already leaves room for, so that part is not counted twice.
        modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding(),
    ) {
      composable(Screen.Auth.route) {
        val authViewModel: AuthViewModel =
            viewModel(factory = AuthViewModel.Factory(RepositoryProvider.authRepository))
        val authState by authViewModel.uiState.collectAsStateWithLifecycle()
        // The route navigates, once: this entry stays composed while it fades out to Browse.
        LaunchedEffect(authState.isSignedIn) {
          if (authState.isSignedIn) navigationActions.navigateAfterSignIn()
        }
        // "Check your inbox" is a step of this screen, not a route: both share the ViewModel, which
        // holds the email and password needed to resend the email and to log in again. So is
        // "Forgot password", which uses the typed email.
        when {
          // Nothing while leaving for Browse, so the form does not flash during the fade.
          authState.isSignedIn -> Unit
          authState.isCheckingProfile ->
              Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.testTag(C.Tag.auth_checking_profile))
              }
          authState.isAwaitingVerification -> CheckInboxScreen(viewModel = authViewModel)
          authState.isResettingPassword -> ForgotPasswordScreen(viewModel = authViewModel)
          else -> AuthScreen(viewModel = authViewModel)
        }
      }

      composable(Screen.Browse.route) {
        // Scoped to this back-stack entry: cleared when Browse leaves the back stack.
        val browseViewModel: BrowseViewModel =
            viewModel(
                factory =
                    BrowseViewModel.Factory(
                        RepositoryProvider.listingRepository,
                        RepositoryProvider.authRepository,
                        RepositoryProvider.connectivityRepository,
                        RepositoryProvider.locationRepository,
                    )
            )
        BrowseScreen(
            viewModel = browseViewModel,
            onListingClick = { id -> navController.navigate(Screen.ListingDetail.createRoute(id)) },
            onOpenMyRentals = { navigationActions.navigateTo(Screen.MyRentals) },
        )
      }
      composable(Screen.CreateListing.route) {
        val createListingViewModel: CreateListingViewModel =
            viewModel(
                factory =
                    CreateListingViewModel.Factory(
                        listingRepository = RepositoryProvider.listingRepository,
                        authRepository = RepositoryProvider.authRepository,
                        connectivityRepository = RepositoryProvider.connectivityRepository,
                        locationRepository = RepositoryProvider.locationRepository,
                    )
            )
        CreateListingScreen(
            viewModel = createListingViewModel,
            onListingPublished = { id ->
              // Leaves the filled form off the back stack, so Back cannot publish a duplicate.
              navController.navigate(Screen.ListingDetail.createRoute(id)) {
                popUpTo(Screen.CreateListing.route) { inclusive = true }
              }
            },
            onNavigateBack = { navController.popBackStack() },
            onGoToMyListings = { navigationActions.navigateTo(Screen.Profile) },
        )
      }
      composable(Screen.MyRentals.route) {
        val myRentalsViewModel: MyRentalsViewModel =
            viewModel(
                factory =
                    MyRentalsViewModel.Factory(
                        rentalRepository = RepositoryProvider.rentalRepository,
                        authRepository = RepositoryProvider.authRepository,
                        connectivityRepository = RepositoryProvider.connectivityRepository,
                    )
            )
        MyRentalsScreen(
            viewModel = myRentalsViewModel,
            onRentalClick = { id -> navController.navigate(Screen.RentalDetail.createRoute(id)) },
            onReviewRequest = { id ->
              navController.navigate(Screen.ReviewRequest.createRoute(id))
            },
            onOpenChat = { id -> navController.navigate(Screen.Chat.createRoute(id)) },
        )
      }
      composable(Screen.ChatList.route) {
        val chatListViewModel: ChatListViewModel =
            viewModel(
                factory =
                    ChatListViewModel.Factory(
                        RepositoryProvider.chatRepository,
                        RepositoryProvider.authRepository,
                        RepositoryProvider.connectivityRepository,
                    )
            )
        ChatListScreen(
            viewModel = chatListViewModel,
            onConversationClick = { rentalId ->
              navController.navigate(Screen.Chat.createRoute(rentalId))
            },
        )
      }
      composable(Screen.Wallet.route) {
        val walletViewModel: WalletViewModel =
            viewModel(
                factory =
                    WalletViewModel.Factory(
                        walletRepository = RepositoryProvider.walletRepository,
                        authRepository = RepositoryProvider.authRepository,
                        connectivityRepository = RepositoryProvider.connectivityRepository,
                    )
            )
        WalletScreen(viewModel = walletViewModel)
      }
      composable(Screen.Profile.route) {
        ProfileRoute(userId = null, navController = navController, navigationActions)
      }
      composable(Screen.EditProfile.route) {
        val editProfileViewModel: EditProfileViewModel =
            viewModel(
                factory =
                    EditProfileViewModel.Factory(
                        profileRepository = RepositoryProvider.profileRepository,
                        authRepository = RepositoryProvider.authRepository,
                        connectivityRepository = RepositoryProvider.connectivityRepository,
                    )
            )
        // Back to the profile, which follows the repository live and so shows the new name and
        // photo. Pops Edit profile by its route, so a second call cannot also pop the profile.
        EditProfileScreen(
            viewModel = editProfileViewModel,
            onSaved = { navController.popBackStack(Screen.EditProfile.route, inclusive = true) },
            onNavigateBack = { navController.popBackStack() },
        )
      }
      composable(Screen.AdminReview.route) {
        val adminReviewViewModel: AdminReviewViewModel =
            viewModel(
                factory =
                    AdminReviewViewModel.Factory(
                        disputeRepository = RepositoryProvider.disputeRepository,
                        connectivityRepository = RepositoryProvider.connectivityRepository,
                    )
            )
        AdminReviewScreen(adminReviewViewModel)
      }

      composable(Screen.ListingDetail.route, stringArgument(Screen.ARG_LISTING_ID)) { entry ->
        val listingDetailViewModel: ListingDetailViewModel =
            viewModel(
                factory =
                    ListingDetailViewModel.Factory(
                        listingId = entry.stringArg(Screen.ARG_LISTING_ID),
                        listingRepository = RepositoryProvider.listingRepository,
                        rentalRepository = RepositoryProvider.rentalRepository,
                        authRepository = RepositoryProvider.authRepository,
                        profileRepository = RepositoryProvider.profileRepository,
                        connectivityRepository = RepositoryProvider.connectivityRepository,
                        walletRepository = RepositoryProvider.walletRepository,
                    )
            )
        // The owner's profile, someone else's or your own (route Profile), opens this screen too,
        // so the two must not pile up in the back stack. The second tap of a double tap comes from
        // a screen already leaving, so it is ignored.
        fun openProfile(route: String) {
          if (entry.lifecycle.currentState == Lifecycle.State.RESUMED) {
            navigationActions.navigateToOrBackTo(route)
          }
        }
        ListingDetailScreen(
            viewModel = listingDetailViewModel,
            onLenderClick = { ownerId -> openProfile(Screen.UserProfile.createRoute(ownerId)) },
            onOwnProfileClick = { openProfile(Screen.Profile.route) },
            onRequestSent = { id -> navController.navigate(Screen.Chat.createRoute(id)) },
            onEdit = { id ->
              // Like openProfile: the second tap of a double tap would push a second form.
              if (entry.lifecycle.currentState == Lifecycle.State.RESUMED) {
                navController.navigate(Screen.EditListing.createRoute(id))
              }
            },
            // Back to where the listing was opened from, such as the profile's listings.
            onDeleted = { navController.popBackStack() },
        )
      }
      composable(Screen.EditListing.route, stringArgument(Screen.ARG_LISTING_ID)) { entry ->
        val editListingViewModel: CreateListingViewModel =
            viewModel(
                factory =
                    CreateListingViewModel.Factory(
                        listingRepository = RepositoryProvider.listingRepository,
                        authRepository = RepositoryProvider.authRepository,
                        connectivityRepository = RepositoryProvider.connectivityRepository,
                        locationRepository = RepositoryProvider.locationRepository,
                        listingId = entry.stringArg(Screen.ARG_LISTING_ID),
                    )
            )
        CreateListingScreen(
            viewModel = editListingViewModel,
            onListingPublished = { id ->
              // Replaces the form and the Listing detail it came from with a new one, which reads
              // the listing again, so Back skips the form and the old detail.
              navController.navigate(Screen.ListingDetail.createRoute(id)) {
                popUpTo(Screen.ListingDetail.route) { inclusive = true }
              }
            },
            onNavigateBack = { navController.popBackStack() },
        )
      }
      composable(Screen.RentalDetail.route, stringArgument(Screen.ARG_RENTAL_ID)) { entry ->
        val rentalId = entry.stringArg(Screen.ARG_RENTAL_ID)
        val rentalDetailViewModel: RentalDetailViewModel =
            viewModel(
                factory =
                    RentalDetailViewModel.Factory(
                        rentalId = rentalId,
                        rentalRepository = RepositoryProvider.rentalRepository,
                        listingRepository = RepositoryProvider.listingRepository,
                        profileRepository = RepositoryProvider.profileRepository,
                        disputeRepository = RepositoryProvider.disputeRepository,
                        authRepository = RepositoryProvider.authRepository,
                        connectivityRepository = RepositoryProvider.connectivityRepository,
                        serverClock = RepositoryProvider.serverClock,
                    )
            )
        RentalDetailScreen(
            viewModel = rentalDetailViewModel,
            onChatClick = { navController.navigateOrGoBack(Screen.Chat.createRoute(rentalId)) },
            onPersonClick = { uid -> navController.navigate(Screen.UserProfile.createRoute(uid)) },
            onStartPickupClick = { navController.openHandover(rentalId) },
            onStartReturnClick = { navController.openHandover(rentalId) },
            onViewDisputeClick = { navController.navigate(Screen.Dispute.createRoute(rentalId)) },
            // The lender's return check lives on Handover.
            onCheckItemClick = { navController.openHandover(rentalId) },
            onReviewRequestClick = {
              navController.navigate(Screen.ReviewRequest.createRoute(rentalId)) {
                launchSingleTop = true
              }
            },
        )
      }
      composable(Screen.ReviewRequest.route, stringArgument(Screen.ARG_RENTAL_ID)) { entry ->
        val rentalId = entry.stringArg(Screen.ARG_RENTAL_ID)
        val reviewRequestViewModel: ReviewRequestViewModel =
            viewModel(
                factory =
                    ReviewRequestViewModel.Factory(
                        rentalId = rentalId,
                        rentalRepository = RepositoryProvider.rentalRepository,
                        listingRepository = RepositoryProvider.listingRepository,
                        profileRepository = RepositoryProvider.profileRepository,
                        authRepository = RepositoryProvider.authRepository,
                        connectivityRepository = RepositoryProvider.connectivityRepository,
                        locationRepository = RepositoryProvider.locationRepository,
                    )
            )
        ReviewRequestScreen(
            viewModel = reviewRequestViewModel,
            onOfferSent = {
              // The chat replaces this form, so Back cannot send a second answer. Opened from that
              // chat, the form just closes, so the chat is not stacked twice.
              val chat = Screen.Chat.createRoute(rentalId)
              if (navController.previousRoute() == chat) {
                navController.popBackStack()
              } else {
                navController.navigate(chat) {
                  popUpTo(Screen.ReviewRequest.route) { inclusive = true }
                }
              }
            },
            onDeclined = { navController.popBackStack() },
            onChatClick = { navController.navigateOrGoBack(Screen.Chat.createRoute(rentalId)) },
            onPersonClick = { uid -> navController.navigate(Screen.UserProfile.createRoute(uid)) },
        )
      }
      composable(Screen.Chat.route, stringArgument(Screen.ARG_RENTAL_ID)) { entry ->
        val rentalId = entry.stringArg(Screen.ARG_RENTAL_ID)
        val chatViewModel: ChatViewModel =
            viewModel(
                factory =
                    ChatViewModel.Factory(
                        rentalId = rentalId,
                        chatRepository = RepositoryProvider.chatRepository,
                        authRepository = RepositoryProvider.authRepository,
                        rentalRepository = RepositoryProvider.rentalRepository,
                        connectivityRepository = RepositoryProvider.connectivityRepository,
                        walletRepository = RepositoryProvider.walletRepository,
                        serverClock = RepositoryProvider.serverClock,
                    )
            )
        ChatScreen(
            viewModel = chatViewModel,
            onRentalDetailsClick = {
              navController.navigateOrGoBack(Screen.RentalDetail.createRoute(rentalId))
            },
            onStartPickupClick = { navController.openHandover(rentalId) },
            // Back to the form when the chat was opened from it, so no stale form stays behind.
            // Single top otherwise: a fast double tap opens the form once, not twice.
            onReviewRequestClick = {
              val form = Screen.ReviewRequest.createRoute(rentalId)
              if (navController.previousRoute() == form) {
                navController.popBackStack()
              } else {
                navController.navigate(form) { launchSingleTop = true }
              }
            },
        )
      }
      composable(Screen.Handover.route, stringArgument(Screen.ARG_RENTAL_ID)) { entry ->
        val handoverViewModel: HandoverViewModel =
            viewModel(
                factory =
                    HandoverViewModel.Factory(
                        rentalId = entry.stringArg(Screen.ARG_RENTAL_ID),
                        rentalRepository = RepositoryProvider.rentalRepository,
                        handoverRepository = RepositoryProvider.handoverRepository,
                        disputeRepository = RepositoryProvider.disputeRepository,
                        authRepository = RepositoryProvider.authRepository,
                        connectivityRepository = RepositoryProvider.connectivityRepository,
                        serverClock = RepositoryProvider.serverClock,
                    )
            )
        HandoverScreen(viewModel = handoverViewModel)
      }
      composable(Screen.Dispute.route, stringArgument(Screen.ARG_RENTAL_ID)) { entry ->
        val disputeViewModel: DisputeViewModel =
            viewModel(
                factory =
                    DisputeViewModel.Factory(
                        rentalId = entry.stringArg(Screen.ARG_RENTAL_ID),
                        disputeRepository = RepositoryProvider.disputeRepository,
                        rentalRepository = RepositoryProvider.rentalRepository,
                        handoverRepository = RepositoryProvider.handoverRepository,
                        authRepository = RepositoryProvider.authRepository,
                        connectivityRepository = RepositoryProvider.connectivityRepository,
                    )
            )
        DisputeScreen(disputeViewModel)
      }
      composable(Screen.UserProfile.route, stringArgument(Screen.ARG_USER_ID)) { entry ->
        ProfileRoute(entry.stringArg(Screen.ARG_USER_ID), navController, navigationActions)
      }
    }
  }
}

/**
 * The Profile screen, for the own profile ([userId] null or the user's own id) or someone else's.
 */
@Composable
private fun ProfileRoute(
    userId: String?,
    navController: NavHostController,
    navigationActions: NavigationActions,
) {
  // Scoped to this back-stack entry: cleared when the profile leaves the back stack.
  val profileViewModel: ProfileViewModel =
      viewModel(
          factory =
              ProfileViewModel.Factory(
                  userId = userId,
                  profileRepository = RepositoryProvider.profileRepository,
                  listingRepository = RepositoryProvider.listingRepository,
                  rentalRepository = RepositoryProvider.rentalRepository,
                  authRepository = RepositoryProvider.authRepository,
                  connectivityRepository = RepositoryProvider.connectivityRepository,
              )
      )
  ProfileScreen(
      viewModel = profileViewModel,
      onListingClick = { id -> navController.navigate(Screen.ListingDetail.createRoute(id)) },
      onEditProfile = { navController.navigate(Screen.EditProfile.route) },
      onSignedOut = navigationActions::navigateAfterSignOut,
  )
}

private fun stringArgument(name: String): List<NamedNavArgument> =
    listOf(navArgument(name) { type = NavType.StringType })

private fun NavBackStackEntry.stringArg(name: String): String =
    requireNotNull(arguments?.getString(name)) { "Missing navigation argument $name" }

/**
 * Opens [route] (a route with a rental id, such as Chat or Rental detail), or goes back when the
 * screen right behind is that same route for the same rental.
 */
private fun NavHostController.navigateOrGoBack(route: String) {
  // Going back and forth between Chat and Rental detail would otherwise stack a new copy of each
  // screen on every hop, and Back would replay them all.
  if (previousRoute() == route) popBackStack() else navigate(route)
}

/** Opens Handover for [rentalId]. Single top: a fast double tap opens it once, not twice. */
private fun NavHostController.openHandover(rentalId: String) {
  navigate(Screen.Handover.createRoute(rentalId)) { launchSingleTop = true }
}

/** The route of the screen right behind, with its rental id, or null if it has none. */
private fun NavHostController.previousRoute(): String? {
  val previous = previousBackStackEntry
  // The entry keeps the route pattern (e.g. "chat/{rentalId}"), so its rental id is put back in.
  return previous?.arguments?.getString(Screen.ARG_RENTAL_ID)?.let { rentalId ->
    previous.destination.route?.replace("{${Screen.ARG_RENTAL_ID}}", rentalId)
  }
}
