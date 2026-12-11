package ktsidle.app.ui

import java.awt.Color

/**
 * The window's neutral colours, in one place.
 *
 * Before this file the same value lived in up to eight files as a literal: `0x6B6B6B` was
 * the console's `FADED`, the status labels' foreground, the context strip's text, the
 * settings dialog's hint and the tab close button's idle colour, all independently. Nothing
 * went wrong yet, but "make the secondary text a shade darker" was a global find-and-replace
 * over hex strings, and the sixth copy somebody missed would have been invisible.
 *
 * Only *roles* are named, never widgets: `MUTED` says "less important than body text", not
 * "the status bar's grey". A widget that needs an unusual shade keeps its literal.
 *
 * Deliberately not every colour in the app. The syntax theme in
 * [ktsidle.app.editor.KotlinHighlighter] is one coherent table that is read as a unit, and
 * pulling six token colours out one at a time would scatter a theme to make a palette look
 * complete.
 */
internal object Palette {

    /** Body text: the editor's default, and what a black-on-white surface writes in. */
    val INK: Color = Color(0x1F1F1F)

    /** Secondary text: status labels, hints, the context strip, an idle close button. */
    val MUTED: Color = Color(0x6B6B6B)

    /** Tertiary: the line-number gutter and library frames, one step past [MUTED]. */
    val FAINT: Color = Color(0x9A9A9A)

    /** Anything the user is meant to click: links in the console, the REPL prompt. */
    val LINK: Color = Color(0x1565C0)

    /** Failure text, in the console and in diagnostics. */
    val DANGER: Color = Color(0xB3261E)

    /** The tab strip's close button while the pointer is on it — redder than [DANGER]. */
    val DANGER_HOVER: Color = Color(0xC42B1C)

    /** The console's and the REPL line's paper. */
    val SURFACE: Color = Color(0xFBFBFB)

    /** The editor's paper, slightly brighter than the console's so the split is visible. */
    val SURFACE_EDITOR: Color = Color(0xFDFDFD)

    /** Chrome strips: the status bar. */
    val SURFACE_STRIP: Color = Color(0xF7F7F7)

    /** Recessed: the gutter, and an input the window has disabled. */
    val SURFACE_RECESSED: Color = Color(0xF2F2F2)

    /** The block-context strip above the text. */
    val SURFACE_CONTEXT: Color = Color(0xF4F4F4)

    /** The REPL input while a script is waiting for a line (ADR-0046 §5). */
    val SURFACE_WAITING: Color = Color(0xFFFDF6E3.toInt())

    /** The call tip's paper, warmer than any surface above. */
    val SURFACE_POPUP: Color = Color(0xFFFFF8DC.toInt())

    /** Hairlines between regions: the status bar's top edge, the REPL's separator. */
    val RULE: Color = Color(0xE0E0E0)

    /** A popup's outline. */
    val BORDER: Color = Color(0xC8C8C8)

    /** A popup's shadow-side outline, one step stronger than [BORDER]. */
    val BORDER_STRONG: Color = Color(0xB0B0B0)

    /** Search hits, in the editor and in the console (ADR-0047). */
    val MATCH: Color = Color(0xFFF2B0)

    /** The range a diagnostic points at. */
    val ERROR_RANGE: Color = Color(0xFFE5E9)

    /** The one line a jump just revealed. */
    val REVEAL_RANGE: Color = Color(0xFFCDD2)

    /** The bracket pair next to the caret (ticket 44). */
    val BRACKET_RANGE: Color = Color(0xDDE8F6)
}
