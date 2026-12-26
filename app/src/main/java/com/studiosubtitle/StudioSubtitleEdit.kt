package com.studiosubtitle

internal class StudioSubtitleEditRejected(message: String) : IllegalArgumentException(message)

internal fun studioSubtitleEditTextValid(text: String): Boolean =
    text.isNotBlank() && text.toByteArray(Charsets.UTF_8).size <= 4096

/** Change only the selected text. This proposal is not the saved Japanese track. */
internal fun proposeStudioSubtitleEdit(
    visible: List<Cue>, index: Int, expected: Cue, text: String,
): List<Cue> {
    if (visible.getOrNull(index) != expected) {
        throw StudioSubtitleEditRejected("This cue changed. Close the editor, reopen the cue, and try again.")
    }
    if (!studioSubtitleEditTextValid(text)) throw StudioSubtitleEditRejected("Enter text up to 4,096 bytes.")
    return visible.toMutableList().apply { set(index, expected.copy(text = text)) }
}

/** Under the store lock: accept an already committed target, otherwise require the exact base. */
internal fun commitStudioEditIfCurrent(
    onDisk: List<Cue>, previous: List<Cue>, proposed: List<Cue>, writeVerified: (List<Cue>) -> Unit,
): Boolean {
    if (onDisk == proposed) return true
    if (onDisk != previous) return false
    writeVerified(proposed)
    return true
}
