// Made with Claude.

package com.swent.polyloop.model.listing

/**
 * A new listing was refused because its owner already has [Listing.MAX_LISTINGS_PER_USER] listings,
 * drafts included.
 */
class ListingLimitReachedException :
    Exception("You already have ${Listing.MAX_LISTINGS_PER_USER} listings")
