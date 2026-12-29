package app.nativeguide.audio

import java.text.Normalizer

/** What the listening sheet shows, top to bottom (spec 14.1). */
internal enum class SheetControl { SPEAK, TYPE, LISTENING_NOTE, DONE, TEXT_FIELD, SEND, CANCEL }

internal object ListenSheetLayout {
    /**
     * Without [typingAllowed] (the person's own setting, off by default) nothing about typing shows.
     * With it, "Type" sits beside "Tap to speak" until the person picks one: [listening] once they
     * speak, [typing] once they open the field.
     */
    fun controls(typingAllowed: Boolean, listening: Boolean, typing: Boolean): List<SheetControl> = when {
        listening -> listOf(SheetControl.LISTENING_NOTE, SheetControl.DONE, SheetControl.CANCEL)
        typingAllowed && typing -> listOf(SheetControl.TEXT_FIELD, SheetControl.SEND, SheetControl.CANCEL)
        typingAllowed -> listOf(SheetControl.SPEAK, SheetControl.TYPE, SheetControl.CANCEL)
        else -> listOf(SheetControl.SPEAK, SheetControl.CANCEL)
    }

    /**
     * The sheet's title. Feature B: a sheet opened during a task ([newTask]) asks "Start a new task?"
     * until the person picks Speak or Type; it is then an ordinary sheet.
     */
    fun title(labels: SheetLabels, controls: List<SheetControl>, newTask: Boolean): String = when {
        newTask && SheetControl.SPEAK in controls -> labels.newTaskTitle
        SheetControl.TYPE in controls || SheetControl.TEXT_FIELD in controls -> labels.titleTyping
        else -> labels.title
    }

    /**
     * Feature B: before a choice, the new-task sheet's Cancel keeps the task going and says so. After
     * Speak or Type the old task has ended, and Cancel is the ordinary Cancel of the new request.
     */
    fun cancelLabel(labels: SheetLabels, newTask: Boolean, listening: Boolean, typing: Boolean): String =
        if (newTask && !listening && !typing) labels.keepGoing else labels.cancel
}

/**
 * The person's typed request (spec 14.1). It is held in memory for its turn only: never logged,
 * never written to disk, and never put in saved instance state.
 */
internal object TypedRequest {
    /** The backend's limit (spec 14.2), counted after trimming and NFC. */
    const val MAX_CHARS = 500

    /** Unicode categories with nothing to see: controls, formats, surrogates, private use, unassigned, spaces. */
    private val invisible = setOf(
        Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED,
        Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
    ).map { it.toInt() }.toSet()

    /**
     * What Send sends: [text] in NFC, trimmed, at most [MAX_CHARS] characters, without half of a split
     * emoji. NFC first, as the backend counts after it and it can split a letter in two. Null when
     * nothing visible is left, so Send stays disabled (the backend would refuse it).
     */
    fun toSend(text: String): String? {
        val whole = buildString {
            text.codePoints().forEach { if (Character.getType(it) != Character.SURROGATE.toInt()) appendCodePoint(it) }
        }
        var words = Normalizer.normalize(whole, Normalizer.Form.NFC).trim()
        if (words.length > MAX_CHARS) {
            words = words.take(MAX_CHARS)
            if (words.last().isHighSurrogate()) words = words.dropLast(1)
            words = words.trim()
        }
        return words.takeIf { kept -> kept.codePoints().anyMatch { Character.getType(it) !in invisible } }
    }
}
