// Made with Claude.

package com.swent.polyloop.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState

/**
 * Lets the screen on top stop the app's own navigation (the drawer's items and the top bar's
 * profile button), which [com.swent.polyloop.PolyLoopApp] runs outside the screen, and ask first.
 *
 * The app passes each such navigation to [leave]. With no screen guarding, it runs at once. While a
 * screen guards (see [GuardLeaving]), it is handed to that screen instead, which runs it once the
 * user agrees, or drops it. It holds one guard at a time: a second [GuardLeaving] would replace the
 * first, so only one part of the screen on top may guard.
 */
class LeaveGuard {
  private var onLeave: ((leave: () -> Unit) -> Unit)? = null

  /** Runs [navigate] now, or hands it to the screen guarding, if any. */
  fun leave(navigate: () -> Unit) {
    val guard = onLeave
    if (guard == null) navigate() else guard(navigate)
  }

  internal fun guard(onLeave: (leave: () -> Unit) -> Unit) {
    this.onLeave = onLeave
  }

  internal fun release(onLeave: (leave: () -> Unit) -> Unit) {
    // Only the screen that guards releases it, so a screen leaving never drops the next one's
    // guard.
    if (this.onLeave === onLeave) this.onLeave = null
  }
}

/**
 * What leaving a form does now, as its UI state says: Create listing's
 * ([com.swent.polyloop.ui.createlisting.CreateListingUiState.leaveMode]) and Edit profile's
 * ([com.swent.polyloop.ui.profile.EditProfileUiState.leaveMode]).
 */
enum class LeaveMode {
  /** Nothing would be lost: leave at once. */
  AT_ONCE,
  /** The form has changes: ask first whether to discard them. */
  ASK,
  /** Something is being sent: stay until it ends, so it is never cut. */
  WAIT,
}

/** The app's [LeaveGuard]; [com.swent.polyloop.PolyLoopApp] provides it. */
val LocalLeaveGuard = staticCompositionLocalOf { LeaveGuard() }

/**
 * While [enabled] and the screen is resumed, hands the app's navigation to [onLeave] instead of
 * running it: the screen asks first, then calls the navigation it was given, or drops it to stay.
 * Stops when [enabled] turns false, or as soon as the screen is no longer resumed, as a
 * `BackHandler` does: a screen fading out after it was left stays composed for a moment, but must
 * not catch a tap meant for the next one.
 */
@Composable
fun GuardLeaving(enabled: Boolean, onLeave: (leave: () -> Unit) -> Unit) {
  val guard = LocalLeaveGuard.current
  val latestOnLeave by rememberUpdatedState(onLeave)
  val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
  val active = enabled && lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
  DisposableEffect(guard, active) {
    val handler: (() -> Unit) -> Unit = { leave -> latestOnLeave(leave) }
    if (active) guard.guard(handler)
    onDispose { guard.release(handler) }
  }
}

/**
 * The question a form asks before leaving: while [isAsking], the screen shows its "Discard …?"
 * dialog, whose buttons call [keepEditing] and [discard]. See [rememberLeaveConfirmation].
 */
@Stable
class LeaveConfirmation {
  // The navigation waiting for the user's answer.
  private var pending by mutableStateOf<(() -> Unit)?>(null)

  /** True while a navigation waits for the user's answer. */
  val isAsking: Boolean
    get() = pending != null

  /** Asks before running [leave]: it runs only on [discard]. */
  fun ask(leave: () -> Unit) {
    pending = leave
  }

  /** Stays: the navigation waiting is dropped. */
  fun keepEditing() {
    pending = null
  }

  /** Leaves: the navigation waiting runs, once. */
  fun discard() {
    val leave = pending
    pending = null
    leave?.invoke()
  }
}

/**
 * Makes a form ask before it is left, by Back ([onNavigateBack] then leaves) and by the app's own
 * navigation ([GuardLeaving]), as its [leaveMode] says: [LeaveMode.ASK] asks through the returned
 * [LeaveConfirmation], [LeaveMode.WAIT] does nothing until the mode changes, and
 * [LeaveMode.AT_ONCE] lets both leave at once.
 */
@Composable
fun rememberLeaveConfirmation(leaveMode: LeaveMode, onNavigateBack: () -> Unit): LeaveConfirmation {
  val confirmation = remember { LeaveConfirmation() }
  val latestMode by rememberUpdatedState(leaveMode)
  val guards = leaveMode != LeaveMode.AT_ONCE
  BackHandler(enabled = guards) {
    if (latestMode == LeaveMode.ASK) confirmation.ask(onNavigateBack)
  }
  GuardLeaving(enabled = guards) { leave ->
    if (latestMode == LeaveMode.ASK) confirmation.ask(leave)
  }
  return confirmation
}
