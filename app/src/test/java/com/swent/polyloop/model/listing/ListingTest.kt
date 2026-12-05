// Made with Claude.

package com.swent.polyloop.model.listing

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ListingTest {

  private fun photos(n: Int) = List(n) { "https://example.com/photo$it.jpg" }

  private val addresses =
      ListingAddresses(
          pickup = "Route Cantonale 1, Ecublens",
          dropOff = "Route Cantonale 1, Ecublens",
      )

  private val valid =
      Listing(
          id = "listing1",
          ownerId = "user1",
          title = "Camping tent, 2 people",
          description = "Light 2-person tent, used three times.",
          category = ListingCategory.SPORTS_OUTDOOR,
          photoUrls = photos(3),
          pricePerDay = 15,
          itemValue = 180,
          availableFrom = LocalDate.of(2026, 10, 6),
          availableTo = LocalDate.of(2026, 10, 20),
          status = ListingStatus.DRAFT,
          pickupArea = "Ecublens",
          dropOffArea = "Ecublens",
      )

  @Test fun validListingCanBePublished() = assertTrue(valid.canPublish(addresses))

  @Test
  fun tooFewPhotosCannotBePublished() =
      assertFalse(valid.copy(photoUrls = photos(2)).canPublish(addresses))

  @Test
  fun maxPhotosCanBePublished() =
      assertTrue(valid.copy(photoUrls = photos(10)).canPublish(addresses))

  @Test
  fun tooManyPhotosCannotBePublished() =
      assertFalse(valid.copy(photoUrls = photos(11)).canPublish(addresses))

  @Test
  fun blankTitleCannotBePublished() = assertFalse(valid.copy(title = "  ").canPublish(addresses))

  @Test
  fun emptyTitleCannotBePublished() = assertFalse(valid.copy(title = "").canPublish(addresses))

  @Test
  fun blankDescriptionCannotBePublished() =
      assertFalse(valid.copy(description = "").canPublish(addresses))

  @Test
  fun titleAtTheCapCanBePublished() =
      assertTrue(valid.copy(title = "a".repeat(Listing.MAX_TITLE_LENGTH)).canPublish(addresses))

  @Test
  fun titleOverTheCapCannotBePublished() =
      assertFalse(
          valid.copy(title = "a".repeat(Listing.MAX_TITLE_LENGTH + 1)).canPublish(addresses)
      )

  @Test
  fun descriptionAtTheCapCanBePublished() =
      assertTrue(
          valid.copy(description = "a".repeat(Listing.MAX_DESCRIPTION_LENGTH)).canPublish(addresses)
      )

  @Test
  fun descriptionOverTheCapCannotBePublished() =
      assertFalse(
          valid
              .copy(description = "a".repeat(Listing.MAX_DESCRIPTION_LENGTH + 1))
              .canPublish(addresses)
      )

  @Test
  fun zeroPriceCannotBePublished() = assertFalse(valid.copy(pricePerDay = 0).canPublish(addresses))

  @Test
  fun zeroItemValueCannotBePublished() =
      assertFalse(valid.copy(itemValue = 0).canPublish(addresses))

  @Test
  fun endBeforeStartCannotBePublished() =
      assertFalse(valid.copy(availableTo = LocalDate.of(2026, 10, 5)).canPublish(addresses))

  @Test
  fun singleDayAvailabilityCannotBePublished() =
      assertFalse(valid.copy(availableTo = valid.availableFrom).canPublish(addresses))

  @Test
  fun twoDayAvailabilityCanBePublished() =
      assertTrue(valid.copy(availableTo = valid.availableFrom.plusDays(1)).canPublish(addresses))

  @Test
  fun maxAmountCanBePublished() =
      assertTrue(
          valid
              .copy(pricePerDay = Listing.MAX_AMOUNT, itemValue = Listing.MAX_AMOUNT)
              .canPublish(addresses)
      )

  @Test
  fun priceEqualToTheItemValueCanBePublished() =
      assertTrue(valid.copy(pricePerDay = 30, itemValue = 30).canPublish(addresses))

  @Test
  fun priceAboveTheItemValueCannotBePublished() =
      assertFalse(valid.copy(pricePerDay = 31, itemValue = 30).canPublish(addresses))

  @Test
  fun amountAboveMaxCannotBePublished() {
    assertFalse(valid.copy(pricePerDay = Listing.MAX_AMOUNT + 1).canPublish(addresses))
    assertFalse(valid.copy(itemValue = Listing.MAX_AMOUNT + 1).canPublish(addresses))
  }

  @Test
  fun blankPickupAddressCannotBePublished() =
      assertFalse(valid.canPublish(addresses.copy(pickup = "")))

  @Test
  fun blankDropOffAddressCannotBePublished() =
      assertFalse(valid.canPublish(addresses.copy(dropOff = "")))

  @Test
  fun whitespaceDescriptionCannotBePublished() =
      assertFalse(valid.copy(description = "   ").canPublish(addresses))

  @Test
  fun whitespacePickupAddressCannotBePublished() =
      assertFalse(valid.canPublish(addresses.copy(pickup = "   ")))

  @Test
  fun whitespaceDropOffAddressCannotBePublished() =
      assertFalse(valid.canPublish(addresses.copy(dropOff = "   ")))

  @Test
  fun missingAreasDoNotBlockPublishing() =
      assertTrue(valid.copy(pickupArea = "", dropOffArea = "").canPublish(addresses))

  @Test
  fun negativePriceCannotBePublished() =
      assertFalse(valid.copy(pricePerDay = -5).canPublish(addresses))

  @Test
  fun negativeItemValueCannotBePublished() =
      assertFalse(valid.copy(itemValue = -1).canPublish(addresses))

  @Test
  fun noPhotosCannotBePublished() =
      assertFalse(valid.copy(photoUrls = emptyList()).canPublish(addresses))

  @Test
  fun bookedDaysListsEveryDayOfEachRange() {
    fun oct(day: Int) = LocalDate.of(2026, 10, day)
    val ranges = listOf(BookedRange(oct(1), oct(3)), BookedRange(oct(8), oct(8)))
    assertEquals(setOf(oct(1), oct(2), oct(3), oct(8)), bookedDays(ranges))
    assertEquals(emptySet<LocalDate>(), bookedDays(emptyList()))
  }

  @Test
  fun aListingIsLockedUntilTheLastDayOfItsLastBookingIncluded() {
    fun oct(day: Int) = LocalDate.of(2026, 10, day)
    val booked =
        valid.copy(bookedRanges = listOf(BookedRange(oct(1), oct(3)), BookedRange(oct(8), oct(9))))

    assertTrue(booked.isLockedOn(oct(4))) // between two bookings: the last one is still ahead
    assertTrue(booked.isLockedOn(oct(9)))
    assertFalse(booked.isLockedOn(oct(10)))
    assertFalse(valid.isLockedOn(oct(1))) // no booking
  }

  @Test
  fun onlyHttpUrlsAreUploadedPhotos() {
    assertTrue(isUploadedPhoto("https://firebasestorage.googleapis.com/v0/b/x/o/a.jpg"))
    assertTrue(isUploadedPhoto("http://10.0.2.2:9199/v0/b/x/o/a.jpg"))
    assertFalse(isUploadedPhoto("file:///data/listing_photos/a.jpg"))
  }
}
