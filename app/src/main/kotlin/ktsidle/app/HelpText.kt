package ktsidle.app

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

    private val LIMITS = listOf(
        "只支持 UTF-8 文件。不是 UTF-8 的文件会被拒绝打开，而不是猜一个编码转过去——猜错就是永久改写。",
        "输出是整块回来的：脚本跑完才显示，所以「先打印菜单再等输入」的交互式程序在这里看不到菜单。",
        "标准输入只能一次性给完（Ctrl+F5 里填的那段就是全部），中途没有下一行。",
        "相对路径按启动器的目录解析，不是脚本目录。要读同目录文件，用 <tt>__FILE__</tt> 拼绝对路径。",
        "单次输出每路 8 MB，超出会截断并说明省略了多少，会话继续可用。"
    )

    fun html(entries: List<ShortcutEntry>, version: String): String = buildString {
        append("<html><body>")
        append("<h1>KTS IDLE</h1>")
        append("<p><b>").append(escape(version))
        append("</b> · 解压即用、能跑 .kts 也能当 Shell 用的 Kotlin 开发环境。</p>")

        append("<p>字号：<tt>Ctrl+滚轮</tt>，或 格式 → 放大/缩小/重置字号")
        append("（<tt>Ctrl+=</tt> / <tt>Ctrl+-</tt> / <tt>Ctrl+0</tt>）。")
        append("改一次，编辑器、行号、控制台和以后新建的标签都跟着变，下次启动还是这个字号。</p>")

        append("<h2>三步跑起来</h2><ol>")
        append("<li>文件 → 打开…（Ctrl+O）选一个 .kts；也可以直接写，第一次运行会先要文件名。</li>")
        append("<li>按 F5 运行。结果在上半部分控制台；错误里的 <tt>file:line</tt> 可以点击跳回那一行。</li>")
        append("<li>在控制台底部输入变量名回车——Shell 与脚本是同一个会话。</li>")
        append("</ol>")

        append("<h2>快捷键</h2>")
        append(shortcutTable(entries))

        append("<h2>已知限制</h2><ul>")
        LIMITS.forEach { limit -> append("<li>").append(limit).append("</li>") }
        append("</ul>")

        append("<p>完整说明、已知问题与发行说明在仓库 README；这个窗口是离线摘要。</p>")
        append("</body></html>")
    }

    private fun shortcutTable(entries: List<ShortcutEntry>): String = buildString {
        append("<table border=0 cellspacing=1 cellpadding=3>")
        append("<tr><td width=").append(GROUP_WIDTH).append("><b>分组</b></td>")
        append("<td width=").append(KEY_WIDTH).append("><b>快捷键</b></td>")
        append("<td><b>功能</b></td></tr>")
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
