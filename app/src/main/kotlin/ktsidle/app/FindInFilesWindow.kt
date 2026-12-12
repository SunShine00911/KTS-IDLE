package ktsidle.app

import java.awt.BorderLayout
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.Window
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.AbstractAction
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComponent
import javax.swing.JDialog
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.KeyStroke
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities
import ktsidle.app.ui.bindWindowKey

/**
 * Ticket 01: the "search every file here" window (IDLE's Find in Files).
 *
 * Modeless on purpose — a modal dialog would freeze the editor behind it, and half of what one
 * does with a search result is look at the code while the list stays up.
 *
 * The search itself runs on its own thread: a 2000-file directory takes seconds, and a frozen
 * window during a search reads exactly like a crash.
 */
internal class FindInFilesWindow(
    owner: Window?,
    private val seed: FindInFilesRequest,
    private val preferences: SearchPreferences,
    private val onOpen: (FileHit) -> Unit
) : JDialog(owner, "查找在文件里", ModalityType.MODELESS) {

    private val directoryField = JTextField(seed.directory.absolutePath, 28)
    private val globField = JTextField(seed.glob, 8).apply { toolTipText = "文件名通配，例如 *.kts" }
    private val queryField = JTextField(seed.query, 16)
    private val caseBox = JCheckBox("区分大小写", seed.caseSensitive)
    private val wordBox = JCheckBox("整词", seed.wholeWord)
    private val regexBox = JCheckBox("正则", seed.regex)

    /** IDLE's `Recurse down subdirectories`: off unless the user ticked it last time (v8-02). */
    private val recurseBox = JCheckBox("递归子目录", seed.recurse).apply {
        toolTipText = "不勾只搜这一层；勾上再往下走，隐藏目录仍然跳过"
    }
    private val searchButton = JButton("搜索")
    private val statusLabel = JLabel(" ")
    private val model = DefaultListModel<String>()
    private val results = JList(model)
    private val hits = mutableListOf<FileHit>()
    private val cancelled = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "kts-find-in-files").apply { isDaemon = true }
    }

    private var searching = false

    init {
        results.selectionMode = ListSelectionModel.SINGLE_SELECTION
        results.cellRenderer = javax.swing.DefaultListCellRenderer().apply {
            preferredSize = Dimension(0, 20)
        }
        results.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                if (event.clickCount == 2) openSelected()
            }
        })
        results.addKeyListener(object : java.awt.event.KeyAdapter() {
            override fun keyPressed(event: java.awt.event.KeyEvent) {
                if (event.keyCode == KeyEvent.VK_ENTER) openSelected()
            }
        })

        searchButton.addActionListener { if (searching) cancelSearch() else startSearch() }
        queryField.addActionListener { if (!searching) startSearch() }

        val form = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = BorderFactory.createEmptyBorder(10, 10, 4, 10)
            add(row(JLabel("目录："), directoryField, browseButton()))
            add(row(JLabel("文件名："), globField, JLabel("查询："), queryField))
            add(row(searchButton, caseBox, wordBox, regexBox, recurseBox))
        }

        val content = JPanel(BorderLayout()).apply {
            add(form, BorderLayout.NORTH)
            add(JScrollPane(results), BorderLayout.CENTER)
            add(statusLabel.apply { border = BorderFactory.createEmptyBorder(4, 10, 8, 10) }, BorderLayout.SOUTH)
        }
        contentPane.add(content)
        defaultCloseOperation = DISPOSE_ON_CLOSE
        rootPane.defaultButton = searchButton
        closeOnEscape()
        minimumSize = Dimension(560, 380)
        setSize(680, 460)
        setLocationRelativeTo(owner)
        queryField.selectAll()
        SwingUtilities.invokeLater { queryField.requestFocusInWindow() }
    }

    /** Where a search starts from; also what the tests read back to assert the prefill. */
    internal data class FindInFilesRequest(
        val directory: File,
        val glob: String,
        val query: String,
        val caseSensitive: Boolean = false,
        val wholeWord: Boolean = false,
        val regex: Boolean = false,
        /** The subdirectory box; off by default, as in IDLE (v8-02). */
        val recurse: Boolean = false
    )

    internal fun directory(): String = directoryField.text

    internal fun glob(): String = globField.text

    internal fun query(): String = queryField.text

    internal fun status(): String = statusLabel.text

    internal fun resultCount(): Int = model.size

    internal fun openSelected() {
        val index = results.selectedIndex
        if (index in hits.indices) onOpen(hits[index])
    }

    private fun browseButton() = JButton("浏览…").apply {
        addActionListener {
            val chooser = JFileChooser(File(directoryField.text)).apply {
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                dialogTitle = "选择要搜索的目录"
            }
            if (chooser.showOpenDialog(this@FindInFilesWindow) == JFileChooser.APPROVE_OPTION) {
                directoryField.text = chooser.selectedFile.absolutePath
            }
        }
    }

    private fun row(vararg components: java.awt.Component) = JPanel(FlowLayout(FlowLayout.LEFT, 8, 4)).apply {
        isOpaque = false
        components.forEach(::add)
    }

    private fun startSearch() {
        val root = File(directoryField.text.trim()).absoluteFile
        if (!root.isDirectory) {
            statusLabel.text = "没有这个目录：${root.absolutePath}"
            return
        }
        val query = queryField.text
        if (query.isBlank()) {
            statusLabel.text = "先输入要查找的文本"
            return
        }
        // Remembered at the moment of searching, not at success: a directory the user chose is
        // what they want next time even if this query found nothing. The box travels with them
        // for the same reason.
        preferences.directory = root
        preferences.glob = globField.text
        preferences.recurse = recurseBox.isSelected

        hits.clear()
        model.clear()
        cancelled.set(false)
        searching = true
        searchButton.text = "取消"
        statusLabel.text = "搜索中…"

        val glob = globField.text
        val caseSensitive = caseBox.isSelected
        val wholeWord = wordBox.isSelected
        val regex = regexBox.isSelected
        val recurse = recurseBox.isSelected
        worker.execute {
            val outcome = SearchInFiles().run(
                root, glob, query, caseSensitive, wholeWord, regex, recurse,
                cancel = { cancelled.get() },
                onBatch = { batch -> SwingUtilities.invokeLater { if (searching) append(batch, root) } }
            )
            SwingUtilities.invokeLater { finish(outcome) }
        }
    }

    private fun cancelSearch() {
        cancelled.set(true)
        statusLabel.text = "正在停止…"
    }

    private fun append(batch: List<FileHit>, root: File) {
        for (hit in batch) {
            hits += hit
            model.addElement(label(hit, root))
        }
    }

    private fun finish(outcome: SearchOutcome) {
        searching = false
        searchButton.text = "搜索"
        statusLabel.text = when {
            outcome.error != null -> outcome.error
            outcome.cancelled -> "已取消，已找到 ${outcome.hits.size} 处"
            outcome.hits.isEmpty() -> "没有匹配（扫了 ${outcome.scannedFiles} 个文件）"
            else -> buildString {
                append("找到 ${outcome.hits.size} 处，${outcome.hits.map { it.file }.distinct().size} 个文件")
                if (outcome.truncated) append("（已到上限 ${SearchInFiles.DEFAULT_LIMIT} 条，请缩小范围）")
                if (outcome.skippedFiles > 0) append("，跳过 ${outcome.skippedFiles} 个无法读取的文件")
            }
        }
    }

    private fun label(hit: FileHit, root: File): String {
        val shown = runCatching { root.toPath().relativize(hit.file.toPath()).toString() }
            .getOrDefault(hit.file.name)
        return "$shown:${hit.line}  ${hit.preview}"
    }

    /** Esc closes; the listener lives on the root pane so it works from any field. */
    private fun closeOnEscape() {
        rootPane.bindWindowKey(KeyStroke.getKeyStroke(KeyEvent.VK_ESCAPE, 0), "ktsidle.close") {
            cancelled.set(true)
            dispose()
        }
    }

    override fun dispose() {
        cancelled.set(true)
        worker.shutdownNow()
        super.dispose()
    }
}
