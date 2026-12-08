// Made with Claude.

package com.swent.polyloop.ui.createlisting

import com.swent.polyloop.model.listing.Listing
import com.swent.polyloop.model.listing.ListingCategory
import java.time.LocalDate

/** Fills every field and takes the fewest photos allowed, so "Publish" can go through. */
fun CreateListingViewModel.fillCompleteForm() {
  onTitleChange("Tent")
  onDescriptionChange("Light tent.")
  onCategoryChange(ListingCategory.SPORTS_OUTDOOR)
  onPricePerDayChange("15")
  onItemValueChange("180")
  selectDates(LocalDate.of(2026, 10, 2), LocalDate.of(2026, 10, 16))
  onPickupAddressChange("Route Cantonale 1, Ecublens")
  onDropOffAddressChange("Avenue Piccard 2, Lausanne")
  repeat(Listing.MIN_PHOTOS) { onPhotoTaken("file:///photo$it.jpg") }
}
