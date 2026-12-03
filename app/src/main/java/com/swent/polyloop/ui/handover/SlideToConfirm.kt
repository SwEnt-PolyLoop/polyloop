// Made with Claude.

package com.swent.polyloop.ui.handover

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import com.swent.polyloop.R
import com.swent.polyloop.resources.C
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/**
 * An armed answer (Figma 17a, 17b): a knob to drag to the end of the track, "Slide to confirm" and
 * the answer's [detail], then a cancel button behind a divider, in the current content colour.
 * [onConfirm] is called only once the knob is dragged all the way to the divider; released before,
 * it slides back and nothing happens. [onCancel] is called by the cancel button. The knob is an
 * arrow in [knobContentColor] at the head of a trail in the content colour, which runs from the
 * start and turns the text it covers [knobContentColor]. Screen readers skip the knob: a double tap
 * on the track, announced as [confirmLabel], confirms instead.
 */
@Composable
internal fun SlideToConfirm(
    detail: String,
    confirmLabel: String,
    knobContentColor: Color,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
  val cancel = stringResource(R.string.handover_slide_cancel)
  Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = modifier.fillMaxWidth().testTag(C.Tag.handover_slide),
  ) {
    SlideTrack(
        detail,
        knobContentColor,
        onConfirm,
        Modifier.weight(1f).testTag(C.Tag.handover_slide_track).semantics(mergeDescendants = true) {
          role = Role.Button
          onClick(label = confirmLabel) {
            onConfirm()
            true
          }
        },
    )
    VerticalDivider(
        color = LocalContentColor.current.copy(alpha = DIVIDER_ALPHA),
        modifier = Modifier.height(dimensionResource(R.dimen.handover_slide_divider_height)),
    )
    IconButton(onClick = onCancel, modifier = Modifier.testTag(C.Tag.handover_slide_cancel)) {
      Icon(Icons.Default.Close, contentDescription = cancel)
    }
  }
}

/**
 * The track of [SlideToConfirm]: the knob, at the start, over "Slide to confirm" and [detail]. The
 * knob follows the finger along the track and calls [onConfirm] when released at its end, then goes
 * back to the start, in case the answer is armed again at once (it failed to be sent); anywhere
 * else it slides back to the start. A new drag stops that slide where the knob is. A trail follows
 * the knob from the start, with the text it covers in [knobContentColor].
 */
@Composable
private fun SlideTrack(
    detail: String,
    knobContentColor: Color,
    onConfirm: () -> Unit,
    modifier: Modifier,
) {
  val knobSize = dimensionResource(R.dimen.handover_slide_knob_size)
  val padding = dimensionResource(R.dimen.handover_slide_padding)
  val density = LocalDensity.current
  val knobPx = with(density) { (knobSize + padding * 2).toPx() }
  var trackWidth by remember { mutableIntStateOf(0) }
  val offset = remember { Animatable(0f) }
  val scope = rememberCoroutineScope()
  // How far the knob goes: to the divider. Unknown (0) until the track is measured.
  val maxOffset = (trackWidth - knobPx).coerceAtLeast(0f)
  val dragState = rememberDraggableState { delta ->
    // Undispatched, so each move is applied before the next one and before the release.
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
      offset.snapTo((offset.value + delta).coerceIn(0f, maxOffset))
    }
  }
  val trailColor = LocalContentColor.current
  val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
  val paddingPx = with(density) { padding.toPx() }
  val knobCorner = dimensionResource(R.dimen.handover_slide_knob_corner)
  val knobCornerPx = with(density) { knobCorner.toPx() }
  // The left and right edges of the trail, from the start of a track this wide to the knob.
  val trailEdges = { width: Float ->
    val end = offset.value + knobPx - paddingPx
    if (isRtl) width - end to width - paddingPx else paddingPx to end
  }
  Box(
      contentAlignment = Alignment.CenterStart,
      modifier =
          modifier
              .onSizeChanged { trackWidth = it.width }
              .drawBehind {
                val (left, right) = trailEdges(size.width)
                // Inside the same padding as the knob (Figma 17a), and as tall as the text, so it
                // covers every line. At rest, it is the knob itself.
                drawRoundRect(
                    color = trailColor,
                    topLeft = Offset(left, paddingPx),
                    size = Size(right - left, size.height - paddingPx * 2),
                    cornerRadius = CornerRadius(knobCornerPx),
                )
              },
  ) {
    SlideText(detail, trailColor)
    // The same text in the knob's arrow colour, shown only over the trail, so it stays readable.
    Box(
        contentAlignment = Alignment.CenterStart,
        modifier =
            Modifier.matchParentSize()
                .clearAndSetSemantics {}
                .drawWithContent {
                  val (left, right) = trailEdges(size.width)
                  clipRect(left = left, right = right) { this@drawWithContent.drawContent() }
                },
    ) {
      SlideText(detail, knobContentColor)
    }
    Surface(
        // Only its arrow is drawn, over the trail, so it hides no more of the text than that.
        color = Color.Transparent,
        contentColor = knobContentColor,
        modifier =
            Modifier.padding(padding)
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .size(knobSize)
                .testTag(C.Tag.handover_slide_knob)
                .clearAndSetSemantics {}
                .draggable(
                    state = dragState,
                    orientation = Orientation.Horizontal,
                    reverseDirection = isRtl,
                    onDragStarted = { offset.stop() },
                    onDragStopped = {
                      if (maxOffset > 0f && offset.value >= maxOffset) {
                        onConfirm()
                        offset.snapTo(0f)
                      } else {
                        offset.animateTo(0f)
                      }
                    },
                ),
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = null)
      }
    }
  }
}

/**
 * "Slide to confirm" above [detail], in [color], centred between the knob of [SlideTrack] and the
 * divider (Figma 17a).
 */
@Composable
private fun SlideText(detail: String, color: Color) {
  val padding = dimensionResource(R.dimen.handover_slide_padding)
  Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      modifier =
          Modifier.fillMaxWidth()
              .padding(
                  start = dimensionResource(R.dimen.handover_slide_knob_size) + padding * 2,
                  top = padding,
                  end = padding,
                  bottom = padding,
              ),
  ) {
    Text(
        text = stringResource(R.string.handover_slide_to_confirm),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
        color = color,
    )
    Text(
        text = detail,
        style = MaterialTheme.typography.bodySmall,
        textAlign = TextAlign.Center,
        color = color,
    )
  }
}

/** How visible the divider before the cancel button is, against the content colour. */
private const val DIVIDER_ALPHA = 0.4f
