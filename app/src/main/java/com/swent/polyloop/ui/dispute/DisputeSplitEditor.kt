// Made with Claude.

package com.swent.polyloop.ui.dispute

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import com.swent.polyloop.R
import com.swent.polyloop.resources.C
import kotlin.math.roundToInt

/**
 * The split bar, always laid out the same so the card does not move when editing starts: it takes
 * the bar's height only, the handle drawn over the space around it. With [onLenderPercent], a
 * handle sits on the line between the two shares: dragging it, or tapping the bar, moves the line
 * by 1% and calls [onLenderPercent]. The bar is a visual shortcut, hidden from screen readers:
 * their users set the split with the percent fields of [SplitPercentFields].
 */
@Composable
internal fun ProposalSplitBar(lenderPercent: Int, onLenderPercent: ((Int) -> Unit)? = null) {
  val onChange by rememberUpdatedState(onLenderPercent)
  val thumbSize = dimensionResource(R.dimen.dispute_split_thumb_size)
  val barHeight = dimensionResource(R.dimen.dispute_split_bar_height)
  val gestures =
      if (onLenderPercent == null) Modifier
      else
          Modifier.testTag(C.Tag.dispute_split_slider)
              .pointerInput(Unit) {
                detectTapGestures {
                  onChange?.invoke(percentAt(it.x, size.width, thumbSize.toPx() / 2))
                }
              }
              .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                  change.consume()
                  onChange?.invoke(percentAt(change.position.x, size.width, thumbSize.toPx() / 2))
                }
              }
  BoxWithConstraints(
      modifier =
          Modifier.fillMaxWidth()
              .semantics { hideFromAccessibility() }
              // Takes only the bar's height in the card; the handle overflows above and below it.
              .layout { measurable, constraints ->
                val thumb = thumbSize.roundToPx()
                val placeable =
                    measurable.measure(constraints.copy(minHeight = thumb, maxHeight = thumb))
                val height = barHeight.roundToPx()
                layout(placeable.width, height) {
                  placeable.place(0, (height - placeable.height) / 2)
                }
              }
              .then(gestures)
  ) {
    val track = maxWidth - thumbSize
    SplitBar(
        lenderPercent = lenderPercent,
        modifier = Modifier.align(Alignment.CenterStart).padding(horizontal = thumbSize / 2),
    )
    if (onLenderPercent != null) {
      Box(
          modifier =
              Modifier.align(Alignment.CenterStart)
                  .offset(x = track * lenderPercent / 100)
                  .size(thumbSize)
                  .clip(CircleShape)
                  .background(MaterialTheme.colorScheme.surface)
                  .border(
                      dimensionResource(R.dimen.dispute_split_thumb_border),
                      MaterialTheme.colorScheme.primary,
                      CircleShape,
                  )
      )
    }
  }
}

/** Where the bar's handle sits while no split is set: the middle. */
private const val UNSET_BAR_PERCENT = 50

/**
 * Which percent fields of [SplitPercentFields] the user emptied and has not filled again. Only that
 * is kept here, so that a field can stay empty while they type; the split itself is the caller's.
 */
@Stable
internal class SplitFieldsState(lenderEmptied: Boolean = false, borrowerEmptied: Boolean = false) {
  var lenderEmptied by mutableStateOf(lenderEmptied)
  var borrowerEmptied by mutableStateOf(borrowerEmptied)

  /** Whether a field is empty by the user's doing, so the split shown is not what they mean. */
  val hasEmptiedField: Boolean
    get() = lenderEmptied || borrowerEmptied

  companion object {
    /** Keeps the state across a rotation or the app being killed in the background. */
    val Saver: Saver<SplitFieldsState, Any> =
        listSaver(
            save = { listOf(it.lenderEmptied, it.borrowerEmptied) },
            restore = { SplitFieldsState(lenderEmptied = it[0], borrowerEmptied = it[1]) },
        )
  }
}

/**
 * A [SplitFieldsState] kept with the screen, with no field emptied at first and again each time
 * [key] changes, such as the dispute whose split is edited.
 */
@Composable
internal fun rememberSplitFieldsState(key: Any? = null): SplitFieldsState =
    rememberSaveable(key, saver = SplitFieldsState.Saver) { SplitFieldsState() }

/**
 * The editor of a split, shared by Dispute and Admin review: the bar, then a percent field for the
 * lender and one for the borrower. Dragging the bar or typing in either field moves the other, and
 * gives the lender's new share to [onLenderPercent].
 *
 * @param lenderPercent the lender's share, or null while no split is set: both fields are then
 *   empty and the bar's handle waits in the middle.
 * @param onLenderPercent called with the lender's share, from 0 to 100, each time the user moves
 *   it.
 * @param state which fields the user emptied: such a field stays empty until a number is typed, the
 *   bar moves or the field loses the focus, which shows [lenderPercent] again. Callers read
 *   [SplitFieldsState.hasEmptiedField] to keep the split from being sent meanwhile.
 */
@Composable
internal fun SplitPercentFields(
    lenderPercent: Int?,
    onLenderPercent: (Int) -> Unit,
    modifier: Modifier = Modifier,
    state: SplitFieldsState = rememberSplitFieldsState(),
) {
  fun move(percent: Int) {
    state.lenderEmptied = false
    state.borrowerEmptied = false
    onLenderPercent(percent)
  }
  Column(
      modifier = modifier,
      verticalArrangement = Arrangement.spacedBy(dimensionResource(R.dimen.dispute_split_spacing)),
  ) {
    ProposalSplitBar(lenderPercent = lenderPercent ?: UNSET_BAR_PERCENT, onLenderPercent = ::move)
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
      InlinePercent(
          label = stringResource(R.string.dispute_lender),
          description = stringResource(R.string.dispute_lender_share_description),
          text = percentText(lenderPercent, state.lenderEmptied),
          // InlinePercent only passes on a valid percentage or an emptied field.
          onText = { typed ->
            parsePercent(typed)?.let(::move) ?: run { state.lenderEmptied = true }
          },
          onBlur = { state.lenderEmptied = false },
          modifier = Modifier.testTag(C.Tag.dispute_split_lender_field),
      )
      InlinePercent(
          label = stringResource(R.string.dispute_borrower),
          description = stringResource(R.string.dispute_borrower_share_description),
          text = percentText(lenderPercent?.let { 100 - it }, state.borrowerEmptied),
          onText = { typed ->
            parsePercent(typed)?.let { move(100 - it) } ?: run { state.borrowerEmptied = true }
          },
          onBlur = { state.borrowerEmptied = false },
          modifier = Modifier.testTag(C.Tag.dispute_split_borrower_field),
      )
    }
  }
}

/** The text of a percent field: [percent], or nothing when it is null or the user [emptied] it. */
private fun percentText(percent: Int?, emptied: Boolean): String =
    if (emptied || percent == null) "" else "$percent"

/**
 * "[label] 70%", laid out the same whether it can be edited or not; [modifier] goes on the number,
 * which screen readers name [description]. With [onText], the number is underlined and can be typed
 * in: [onText] gets every accepted keystroke (a whole number from 0 to 100, or an empty field), and
 * [onBlur] runs when the field loses the focus.
 */
@Composable
internal fun InlinePercent(
    label: String,
    text: String,
    description: String,
    modifier: Modifier = Modifier,
    onText: ((String) -> Unit)? = null,
    onBlur: () -> Unit = {},
) {
  val style =
      MaterialTheme.typography.bodyMedium.copy(
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
          textAlign = TextAlign.Center,
      )
  val measurer = rememberTextMeasurer()
  val width =
      with(LocalDensity.current) { measurer.measure(text.ifEmpty { "0" }, style).size.width.toDp() }
  Row(verticalAlignment = Alignment.CenterVertically) {
    Text(text = "$label ", style = style)
    BasicTextField(
        value = text,
        onValueChange = { typed ->
          if (typed.isEmpty() || parsePercent(typed) != null) onText?.invoke(typed)
        },
        enabled = onText != null,
        singleLine = true,
        textStyle = style,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier =
            modifier
                .semantics { contentDescription = description }
                .width(width + dimensionResource(R.dimen.dispute_percent_extra_width))
                .onFocusChanged { if (!it.isFocused) onBlur() },
        decorationBox = { inner ->
          Column {
            inner()
            HorizontalDivider(
                thickness = dimensionResource(R.dimen.dispute_percent_underline),
                color =
                    if (onText != null) MaterialTheme.colorScheme.onSurface else Color.Transparent,
            )
          }
        },
    )
    Text(text = stringResource(R.string.dispute_percent_sign), style = style)
  }
}

/**
 * The lender's percentage at [x] on a bar [width] pixels wide whose ends are [inset] pixels in from
 * each side, rounded to 1% and kept from 0 to 100; 0 when the bar is no wider than its two insets,
 * so there is no track to move along.
 */
internal fun percentAt(x: Float, width: Int, inset: Float): Int =
    if (width <= 2 * inset) 0
    else ((x - inset) / (width - 2 * inset) * 100).roundToInt().coerceIn(0, 100)

/** [text] as a whole percentage from 0 to 100, or null if it is anything else. */
internal fun parsePercent(text: String): Int? =
    if (text.length in 1..3 && text.all { it.isDigit() }) text.toInt().takeIf { it <= 100 }
    else null

/** The split as a bar: the lender's share in red on the left, the borrower's in grey. */
@Composable
internal fun SplitBar(lenderPercent: Int, modifier: Modifier = Modifier) {
  Row(
      modifier =
          modifier
              .fillMaxWidth()
              .height(dimensionResource(R.dimen.dispute_split_bar_height))
              .clip(RoundedCornerShape(dimensionResource(R.dimen.dispute_split_bar_corner)))
              .background(MaterialTheme.colorScheme.outline)
              .testTag(C.Tag.dispute_split_bar)
  ) {
    if (lenderPercent > 0) {
      Box(
          modifier =
              Modifier.fillMaxHeight()
                  .weight(lenderPercent.toFloat())
                  .background(MaterialTheme.colorScheme.primary)
      )
    }
    if (lenderPercent < 100) Box(modifier = Modifier.weight((100 - lenderPercent).toFloat()))
  }
}

/**
 * [label] on the left, and [amount] PolyPoints in bold on the right; see [amountText] for a null
 * [amount].
 */
@Composable
internal fun GetBackRow(label: String, amount: Int?, modifier: Modifier = Modifier) {
  Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        text = amountText(amount),
        style = MaterialTheme.typography.bodyMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.unknownAmountDescription(amount == null),
    )
  }
}
