package com.studiosubtitle

internal class StudioSubtitleEditRejected(message: String) : IllegalArgumentException(message)

internal fun studioSubtitleEditTextValid(text: String): Boolean =
    text.isNotBlank() && text.toByteArray(Charsets.UTF_8).size <= 4096

/** Returns the new snapshot only after the caller's verified atomic write completes successfully. */
internal fun saveStudioSubtitleEdit(
    saved: List<Cue>,
    index: Int,
    expected: Cue,
    text: String,
    writeVerified: (List<Cue>) -> Unit,
): List<Cue> {
    if (saved.getOrNull(index) != expected) {
        throw StudioSubtitleEditRejected("This cue changed. Close the editor, reopen the cue, and try again.")
    }
    if (!studioSubtitleEditTextValid(text)) {
        throw StudioSubtitleEditRejected("Enter text up to 4,096 bytes.")
    }
    val edited = saved.toMutableList().apply { set(index, expected.copy(text = text)) }
    writeVerified(edited)
    return edited
}
