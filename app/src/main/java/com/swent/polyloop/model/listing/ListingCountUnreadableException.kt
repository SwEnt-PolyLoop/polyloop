// Made with Claude.

package com.swent.polyloop.model.listing

/**
 * The listing count of [ownerId] cannot be read as stored: they have no profile, or its count is
 * not stored as an integer from 0 up (only the console could write one). Unlike a read that fails
 * now (offline, a timeout), reading again does not help, so a new listing would always be refused.
 */
class ListingCountUnreadableException(ownerId: String, reason: String) :
    Exception("$reason for $ownerId")
