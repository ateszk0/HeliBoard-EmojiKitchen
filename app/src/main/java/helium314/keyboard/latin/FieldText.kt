// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin

/** Reading a piece of the text field and putting something else in its place. */
object FieldText {
    /** the selected text, or else up to [limit] characters on each side of the cursor */
    fun read(latinIME: LatinIME, limit: Int): String? {
        val connection = latinIME.currentInputConnection ?: return null
        val selected = connection.getSelectedText(0)?.toString().orEmpty()
        if (selected.isNotEmpty()) return selected
        return connection.getTextBeforeCursor(limit, 0)?.toString().orEmpty() +
                connection.getTextAfterCursor(limit, 0)?.toString().orEmpty()
    }

    /**
     * Replaces [original] by [result] if it still is where the cursor is, else returns false.
     * With [keepCursor] the cursor stays where it was, for a result as long as the original.
     */
    fun replace(latinIME: LatinIME, original: String, result: String, keepCursor: Boolean = false): Boolean {
        val connection = latinIME.currentInputConnection ?: return false
        val selected = connection.getSelectedText(0)?.toString().orEmpty()
        if (selected.isNotEmpty()) {
            if (selected != original) return false
            latinIME.replaceTextAroundCursor(0, 0, result)
            return true
        }
        val before = connection.getTextBeforeCursor(original.length, 0)?.toString() ?: return false
        val after = connection.getTextAfterCursor(original.length, 0)?.toString() ?: return false
        // where the text starts in the surroundings of the cursor, which must be inside or at an end of it
        val surroundings = before + after
        // the place closest to the cursor, in case the text occurs more than once
        val start = (maxOf(0, before.length - original.length)..before.length)
            .lastOrNull { surroundings.startsWith(original, it) } ?: return false
        val behindCursor = start + original.length - before.length
        latinIME.replaceTextAroundCursor(before.length - start, behindCursor, result)
        if (keepCursor) latinIME.moveCursorBack(behindCursor)
        return true
    }
}
