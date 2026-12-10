// Made with Claude.

package com.swent.polyloop.model.connectivity

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/**
 * How long the phone stays online without an answer before the server counts as unreachable
 * although the phone reports a connection. A first answer on a working connection takes a few
 * seconds at most, even on a bad mobile one, while a captive-portal Wi-Fi or a router without
 * internet never answers, so a longer wait only keeps a spinner on dead Wi-Fi. Being wrong is
 * cheap: an answer that arrives later still shows. Shared by every screen that waits this way.
 */
const val UNREACHABLE_AFTER_MS = 10_000L

/**
 * Whether the phone has been online for [millis] in a row: false offline and until then, true
 * afterwards. The count starts again each time the phone comes back online, so a screen can wait
 * for the server with [UNREACHABLE_AFTER_MS] without counting the time spent offline.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun ConnectivityRepository.onlineFor(millis: Long): Flow<Boolean> =
    isOnline
        .transformLatest { online ->
          emit(false)
          if (online) {
            delay(millis)
            emit(true)
          }
        }
        .distinctUntilChanged()

/**
 * The phone's network status. The app reads whether it is online only through this repository, to
 * show the offline banner and disable the actions that need a connection.
 */
interface ConnectivityRepository {

  /** Whether the phone is online. Emits the current state right away, then each change. */
  val isOnline: Flow<Boolean>
}
