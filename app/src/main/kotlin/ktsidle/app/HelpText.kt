package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

/**
 * The offline help document (ticket 41). IDLE renders a 65 KB `help.html` into a Tk window;
 * this is the digest that answers "what is this, how do I run something, what will bite me"
 * without a browser and without a network.
 *
 * The shortcut table is generated from [ShortcutEntry], the same list the reference dialog
 * reads off the menu bar, so a rebound key shows up in both places or neither. The prose is
 * short enough to keep in step with the README by hand — the README stays the authority.
 */
internal object HelpText {

    /** Column widths, in pixels; Swing's HTML3.2 renderer has no other way to size a table. */
    private const val GROUP_WIDTH = 60
    private const val KEY_WIDTH = 130

    private val LIMIT_KEYS = listOf(
        "help.limit.encoding",
        "help.limit.streaming",
        "help.limit.stdin",
        "help.limit.relative",
        "help.limit.overflow"
    )

    fun html(entries: List<ShortcutEntry>, version: String, text: AppText = UiText.current): String = buildString {
        append("<html><body>")
        append("<h1>KTS IDLE</h1>")
        append("<p><b>").append(escape(version))
        append("</b> · ").append(text["help.productTagline"]).append("</p>")

        append("<p>").append(text["help.zoomIntro"]).append("</p>")

        append("<h2>").append(text["help.quickStartTitle"]).append("</h2><ol>")
        append("<li>").append(text["help.step1"]).append("</li>")
        append("<li>").append(text["help.step2"]).append("</li>")
        append("<li>").append(text["help.step3"]).append("</li>")
        append("</ol>")

        append("<p>").append(text["help.consoleMenu"]).append("</p>")

        append("<h2>").append(text["help.shortcutsTitle"]).append("</h2>")
        append(shortcutTable(entries, text))

        append("<h2>").append(text["help.limitsTitle"]).append("</h2><ul>")
        LIMIT_KEYS.forEach { key -> append("<li>").append(text[key]).append("</li>") }
        append("</ul>")

        append("<p>").append(text["help.footer"]).append("</p>")
        append("</body></html>")
    }

    private fun shortcutTable(entries: List<ShortcutEntry>, text: AppText): String = buildString {
        append("<table border=0 cellspacing=1 cellpadding=3>")
        append("<tr><td width=").append(GROUP_WIDTH).append("><b>").append(text["help.tableGroup"]).append("</b></td>")
        append("<td width=").append(KEY_WIDTH).append("><b>").append(text["help.tableKeys"]).append("</b></td>")
        append("<td><b>").append(text["help.tableWhat"]).append("</b></td></tr>")
        entries.forEach { entry ->
            append("<tr><td>").append(escape(entry.group)).append("</td>")
            append("<td><tt>").append(escape(entry.keys)).append("</tt></td>")
            append("<td>").append(escape(entry.what)).append("</td></tr>")
        }
        append("</table>")
    }

    /** Swing's HTML renderer, like any parser, treats `&`, `<` and `>` as markup. */
    private fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
