// Made with Claude.

package com.swent.polyloop.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.swent.polyloop.R
import com.swent.polyloop.model.profile.UserProfile
import com.swent.polyloop.resources.C
import com.swent.polyloop.ui.components.LocalToday
import com.swent.polyloop.ui.components.OfflineBanner
import com.swent.polyloop.ui.components.ProfileAvatar
import com.swent.polyloop.ui.components.Stars
import com.swent.polyloop.ui.components.toStarCount
import java.time.LocalDate
import java.time.ZoneId

/** The size of the stars of the rating in the header. */
private val HEADER_STAR_SIZE = 15.dp

/**
 * The Profile screen, for the signed-in user's own profile or someone else's.
 *
 * @param onListingClick opens one of the listings on the card.
 * @param onEditProfile opens Edit profile, from the own profile.
 * @param onSignedOut called once the user signed out, to leave the screen for sign-in.
 */
@Composable
fun ProfileScreen(
    viewModel: ProfileViewModel,
    onListingClick: (listingId: String) -> Unit,
    onEditProfile: () -> Unit,
    onSignedOut: () -> Unit,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  LaunchedEffect(uiState.isSignedOut) { if (uiState.isSignedOut) onSignedOut() }
  // Back from Listing detail, a listing may have been edited or deleted.
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.onScreenResumed() }
  ProfileContent(
      uiState = uiState,
      onListingClick = onListingClick,
      onEditProfile = onEditProfile,
      onSignOut = viewModel::signOut,
      onRetry = viewModel::retry,
      onRetryListings = viewModel::refreshListings,
      onRetryReviews = viewModel::retryReviews,
  )
}

/**
 * The Profile screen for a given [uiState], without a ViewModel (used by tests and previews). While
 * [uiState] says the phone is offline, the offline banner shows at the top.
 *
 * @param today the date the year of a review is compared to, and [zone] the zone its day is worked
 *   out in; tests and previews pass fixed ones.
 */
@Composable
fun ProfileContent(
    uiState: ProfileUiState,
    onListingClick: (listingId: String) -> Unit,
    onEditProfile: () -> Unit,
    onSignOut: () -> Unit,
    onRetry: () -> Unit,
    onRetryListings: () -> Unit,
    onRetryReviews: () -> Unit,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalToday.current,
    zone: ZoneId = ZoneId.systemDefault(),
) {
  Column(
      modifier =
          modifier
              .fillMaxSize()
              .background(MaterialTheme.colorScheme.background)
              .testTag(C.Tag.profile_screen)
  ) {
    if (uiState.isOffline) OfflineBanner()
    // The spinner and the error stay centred in the space under the banner.
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      val profile = uiState.profile
      when {
        uiState.isLoading ->
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).testTag(C.Tag.profile_loading)
            )
        // On the own profile, both states keep "Sign out", so a user whose profile is missing or
        // keeps failing to load is never stuck signed in.
        uiState.errorMsg != null ->
            ProfileError(
                errorMsg = uiState.errorMsg,
                onRetry = onRetry,
                onSignOut = onSignOut.takeIf { uiState.isOwnProfile },
            )
        uiState.profileNotFound || profile == null ->
            ProfileNotFound(onSignOut = onSignOut.takeIf { uiState.isOwnProfile })
        else ->
            ProfileLoaded(
                profile = profile,
                uiState = uiState,
                onListingClick = onListingClick,
                onEditProfile = onEditProfile,
                onSignOut = onSignOut,
                onRetryListings = onRetryListings,
                onRetryReviews = onRetryReviews,
                today = today,
                zone = zone,
            )
      }
    }
  }
}

/** The error with "Retry", then "Sign out" when [onSignOut] is given (own profile only). */
@Composable
private fun ProfileError(errorMsg: String, onRetry: () -> Unit, onSignOut: (() -> Unit)?) {
  Column(
      modifier = Modifier.fillMaxSize().padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
        text = errorMsg.ifBlank { stringResource(R.string.profile_error_fallback) },
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag(C.Tag.profile_error),
    )
    Button(onClick = onRetry, modifier = Modifier.testTag(C.Tag.profile_retry_button)) {
      Text(stringResource(R.string.profile_retry))
    }
    onSignOut?.let { SignOutButton(onSignOut = it) }
  }
}

/** "This profile doesn't exist.", then "Sign out" when [onSignOut] is given (own profile only). */
@Composable
private fun ProfileNotFound(onSignOut: (() -> Unit)?) {
  Column(
      modifier = Modifier.fillMaxSize().padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
      horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
        text = stringResource(R.string.profile_not_found),
        style = MaterialTheme.typography.bodyLarge,
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag(C.Tag.profile_not_found),
    )
    onSignOut?.let { SignOutButton(onSignOut = it) }
  }
}

@Composable
private fun SignOutButton(onSignOut: () -> Unit, modifier: Modifier = Modifier) {
  OutlinedButton(
      onClick = onSignOut,
      shape = MaterialTheme.shapes.medium,
      modifier = modifier.testTag(C.Tag.profile_sign_out_button),
  ) {
    Text(stringResource(R.string.profile_sign_out))
  }
}

/**
 * The header of [profile], then, on the own profile only, "Edit profile" and "Sign out" side by
 * side, then the listings card ("My listings" on the own profile, "Listings" on someone else's),
 * then the reviews card.
 */
@Composable
private fun ProfileLoaded(
    profile: UserProfile,
    uiState: ProfileUiState,
    onListingClick: (listingId: String) -> Unit,
    onEditProfile: () -> Unit,
    onSignOut: () -> Unit,
    onRetryListings: () -> Unit,
    onRetryReviews: () -> Unit,
    today: LocalDate,
    zone: ZoneId,
) {
  LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    item { ProfileHeader(profile) }
    if (uiState.isOwnProfile) {
      item { ProfileActions(onEditProfile = onEditProfile, onSignOut = onSignOut) }
    }
    item {
      MyListingsCard(
          listings = uiState.listings,
          isOwnProfile = uiState.isOwnProfile,
          ownerName = profile.name,
          isLoading = uiState.listingsLoading,
          hasError = uiState.listingsError,
          isStale = uiState.listingsStale,
          isOffline = uiState.listingsOffline,
          onListingClick = onListingClick,
          onRetry = onRetryListings,
          modifier = Modifier.padding(top = 12.dp),
      )
    }
    item {
      ReviewsCard(
          reviews = uiState.reviews,
          isLoading = uiState.reviewsLoading,
          hasError = uiState.reviewsError,
          isOffline = uiState.reviewsOffline,
          onRetry = onRetryReviews,
          today = today,
          zone = zone,
      )
    }
  }
}

/**
 * "Edit profile" and "Sign out" side by side, equally wide, as rectangles with rounded corners like
 * the "Request" button of Listing detail.
 */
@Composable
private fun ProfileActions(onEditProfile: () -> Unit, onSignOut: () -> Unit) {
  Row(
      modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    OutlinedButton(
        onClick = onEditProfile,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.weight(1f).testTag(C.Tag.profile_edit_button),
    ) {
      Text(stringResource(R.string.profile_edit))
    }
    SignOutButton(onSignOut = onSignOut, modifier = Modifier.weight(1f))
  }
}

/**
 * Avatar (the photo, or the initial), name, and rating: five stars filled to the average rounded to
 * the nearest whole star, then the average and the number of reviews; without a review, only the
 * "No reviews yet" text.
 */
@Composable
private fun ProfileHeader(profile: UserProfile) {
  Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    ProfileAvatar(photo = profile.photoUrl, name = profile.name, size = 80.dp)
    Text(
        text = profile.name.ifBlank { stringResource(R.string.profile_name_placeholder) },
        style = MaterialTheme.typography.headlineSmall,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        modifier = Modifier.testTag(C.Tag.profile_name),
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
      if (profile.reviewCount > 0) {
        Stars(
            stars = profile.averageRating.toStarCount(),
            starSize = HEADER_STAR_SIZE,
            modifier = Modifier.testTag(C.Tag.profile_rating_stars),
        )
        Spacer(Modifier.width(8.dp))
      }
      Text(
          text =
              if (profile.reviewCount > 0)
                  pluralStringResource(
                      R.plurals.profile_rating,
                      profile.reviewCount,
                      profile.averageRating,
                      profile.reviewCount,
                  )
              else stringResource(R.string.profile_no_reviews),
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.testTag(C.Tag.profile_rating),
      )
    }
  }
}
