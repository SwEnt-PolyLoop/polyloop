// Made with Claude.

package com.swent.polyloop.ui.components

/**
 * The first [maxLength] characters of this text, without splitting an emoji: if the cut falls
 * between the two halves of a surrogate pair, the first half is dropped too.
 *
 * @param maxLength the most characters (UTF-16 units) to keep.
 * @return this text if it is short enough, otherwise its start, at most [maxLength] long.
 */
internal fun String.cutTo(maxLength: Int): String {
  val cut = take(maxLength)
  return if (cut.length < length && cut.lastOrNull()?.isHighSurrogate() == true) cut.dropLast(1)
  else cut
}
