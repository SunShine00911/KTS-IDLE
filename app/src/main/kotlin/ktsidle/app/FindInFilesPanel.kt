package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText
import ktsidle.core.Log
import java.awt.BorderLayout
import java.awt.Component
import java.awt.Dimension
import java.awt.FlowLayout
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.BorderFactory
import javax.swing.BoxLayout
import javax.swing.DefaultListCellRenderer
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JFileChooser
import javax.swing.JLabel
import javax.swing.JList
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JTextField
import javax.swing.ListSelectionModel
import javax.swing.SwingUtilities

/**
 * The controls and the search of the "search every file here" window (ticket 01, v13-03).
 *
 * Split from the dialog so the layout, the accessible names and the label relations can
 * be checked without a display; [FindInFilesWindow] keeps only modality, size and close
 * handling. The search itself still runs on its own thread: a 2000-file directory takes
 * seconds, and a frozen window during a search reads exactly like a crash.
 */
internal class FindInFilesPanel(
    seed: FindInFilesWindow.FindInFilesRequest,
    private val preferences: SearchPreferences,
    private val onOpen: (FileHit) -> Unit,
    private val labels: AppText = UiText.current,
    /** One search thread, created on first use; a test can hand in a shut-down one (ADR-0070). */
    private val workerFactory: () -> ExecutorService = {
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "kts-find-in-files").apply { isDaemon = true }
        }
    },
    private val log: (String) -> Unit = { line -> Log.write(line) }
) : JPanel(BorderLayout()) {

    private val directoryField = JTextField(seed.directory.absolutePath, 28).apply {
        accessibleContext.accessibleName = labels["files.directory"]
    }
    private val globField = JTextField(seed.glob, 8).apply {
        toolTipText = labels["files.globTooltip"]
        accessibleContext.accessibleName = labels["files.glob"]
    }
    private val queryField = JTextField(seed.query, 16).apply {
        accessibleContext.accessibleName = labels["files.query"]
    }
    private val caseBox = JCheckBox(labels["files.caseSensitive"], seed.caseSensitive)
    private val wordBox = JCheckBox(labels["files.wholeWord"], seed.wholeWord)
    private val regexBox = JCheckBox(labels["files.regex"], seed.regex)

    /** IDLE's `Recurse down subdirectories`: off unless the user ticked it last time (v8-02). */
    private val recurseBox = JCheckBox(labels["files.recurse"], seed.recurse).apply {
        toolTipText = labels["files.recurseTooltip"]
    }
    internal val searchButton = JButton(labels["files.search"])
    private val statusLabel = JLabel(" ")
    private val model = DefaultListModel<String>()
    private val results = JList(model).apply {
        accessibleContext.accessibleName = labels["files.searchResults"]
    }
    private val hits = mutableListOf<FileHit>()
    private val cancelled = AtomicBoolean(false)
    private val workerLock = Any()

    /**
     * Created on the first search, not with the window: opening the dialog to look at it must
     * not start a thread, and the one search thread is reused by later searches (a reused
     * window keeps its panel until the window is disposed).
     */
    private var worker: ExecutorService? = null
    /** Written on the EDT, read by the search worker's cancel predicate: must be volatile. */
    @Volatile
    private var searchGeneration = 0

    private var searching = false

    init {
        results.selectionMode = ListSelectionModel.SINGLE_SELECTION
        results.cellRenderer = DefaultListCellRenderer().apply {
            preferredSize = Dimension(0, 20)
        }
        results.addMouseListener(object : MouseAdapter() {
            override fun mouseClicked(event: MouseEvent) {
                if (event.clickCount == 2) openSelected()
            }
        })
        results.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(event: KeyEvent) {
                if (event.keyCode == KeyEvent.VK_ENTER) openSelected()
            }
        })

        searchButton.addActionListener { if (searching) cancelSearch() else startSearch() }
        queryField.addActionListener { if (!searching) startSearch() }

        val directoryLabel = JLabel(labels["files.directoryLabel"]).apply { labelFor = directoryField }
        val globLabel = JLabel(labels["files.globLabel"]).apply { labelFor = globField }
        val queryLabel = JLabel(labels["files.queryLabel"]).apply { labelFor = queryField }
        val form = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            border = BorderFactory.createEmptyBorder(10, 10, 4, 10)
            add(row(directoryLabel, directoryField, browseButton()))
            add(row(globLabel, globField, queryLabel, queryField))
            add(row(searchButton, caseBox, wordBox, regexBox, recurseBox))
        }

        add(form, BorderLayout.NORTH)
        add(JScrollPane(results), BorderLayout.CENTER)
        add(statusLabel.apply { border = BorderFactory.createEmptyBorder(4, 10, 8, 10) }, BorderLayout.SOUTH)
    }

    internal fun directory(): String = directoryField.text

    internal fun glob(): String = globField.text

    internal fun query(): String = queryField.text

    internal fun status(): String = statusLabel.text

    internal fun resultCount(): Int = model.size

    fun openSelected() {
        val index = results.selectedIndex
        if (index in hits.indices) onOpen(hits[index])
    }

    /** Gives the keyboard to the query field once the dialog is on screen. */
    fun focusQuery() {
        queryField.selectAll()
        SwingUtilities.invokeLater { queryField.requestFocusInWindow() }
    }

    /** Esc in the dialog: stop the worker without writing anything new in the status line. */
    fun abort() {
        cancelled.set(true)
    }

    /** Dialog disposed: stop the worker and release its thread. */
    fun close() {
        cancelled.set(true)
        synchronized(workerLock) {
            worker?.shutdownNow()
            worker = null
        }
    }

    private fun worker(): ExecutorService = worker ?: synchronized(workerLock) {
        worker ?: workerFactory().also { worker = it }
    }

    /** Test seam: whether a search has started the one worker thread yet. */
    internal fun hasSearchWorker(): Boolean = synchronized(workerLock) { worker != null }

    /**
     * Re-seeds this reused window for a fresh Alt+F3. Any search in flight belongs to the old
     * generation and its batches/completion are dropped; its worker is left to finish or be
     * cancelled through the generation check.
     */
    internal fun reseed(seed: FindInFilesWindow.FindInFilesRequest) {
        cancelled.set(true)
        searchGeneration += 1
        searching = false
        searchButton.text = labels["files.search"]
        hits.clear()
        model.clear()
        statusLabel.text = " "
        directoryField.text = seed.directory.absolutePath
        globField.text = seed.glob
        queryField.text = seed.query
        caseBox.isSelected = seed.caseSensitive
        wordBox.isSelected = seed.wholeWord
        regexBox.isSelected = seed.regex
        recurseBox.isSelected = seed.recurse
    }

    private fun browseButton() = JButton(labels["files.browse"]).apply {
        addActionListener {
            val chooser = JFileChooser(File(directoryField.text)).apply {
                dialogTitle = labels["files.browseTitle"]
                fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
            }
            if (chooser.showOpenDialog(this@FindInFilesPanel) == JFileChooser.APPROVE_OPTION) {
                directoryField.text = chooser.selectedFile.absolutePath
            }
        }
    }

    private fun row(vararg components: Component) = JPanel(FlowLayout(FlowLayout.LEFT, 8, 4)).apply {
        isOpaque = false
        components.forEach(::add)
    }

    private fun startSearch() {
        val root = File(directoryField.text.trim()).absoluteFile
        if (!root.isDirectory) {
            statusLabel.text = labels.format("files.noSuchDirectory", root.absolutePath)
            return
        }
        val query = queryField.text
        if (query.isBlank()) {
            statusLabel.text = labels["files.emptyQuery"]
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
        val generation = ++searchGeneration
        cancelled.set(false)
        searching = true
        searchButton.text = labels["files.cancel"]
        statusLabel.text = labels["files.searching"]

        val glob = globField.text
        val caseSensitive = caseBox.isSelected
        val wholeWord = wordBox.isSelected
        val regex = regexBox.isSelected
        val recurse = recurseBox.isSelected
        val task = {
            // Every way out of the search — including a malformed glob or an Error — must reach
            // finish(): an exception that kills the worker leaves the button stuck on "Cancel"
            // and the window saying "Searching…" forever (ADR-0061).
            val outcome = try {
                SearchInFiles().run(
                    root, glob, query, caseSensitive, wholeWord, regex, recurse,
                    cancel = { generation != searchGeneration || cancelled.get() },
                    onBatch = { batch ->
                        SwingUtilities.invokeLater {
                            if (generation == searchGeneration && searching) append(batch, root)
                        }
                    },
                    labels = labels
                )
            } catch (failure: Throwable) {
                log("[find] search failed: ${failure::class.java.name}: ${failure.message}")
                SearchOutcome(error = labels.format("files.searchFailed", failure.message ?: failure::class.java.simpleName))
            }
            SwingUtilities.invokeLater { if (generation == searchGeneration) finish(outcome) }
        }
        try {
            worker().execute(task)
        } catch (rejected: RuntimeException) {
            // A closed worker (dialog disposed while the click was queued) must not leave the
            // button saying "Cancel" and the status saying "Searching…" after the refusal (ADR-0070).
            log("[find] search could not be scheduled: ${rejected.javaClass.name}: ${rejected.message}")
            finish(SearchOutcome(error = labels.format("files.searchFailed", rejected.message ?: rejected.javaClass.simpleName)))
        }
    }

    private fun cancelSearch() {
        cancelled.set(true)
        statusLabel.text = labels["files.stopping"]
    }

    private fun append(batch: List<FileHit>, root: File) {
        for (hit in batch) {
            hits += hit
            model.addElement(label(hit, root))
        }
    }

    private fun finish(outcome: SearchOutcome) {
        searching = false
        searchButton.text = labels["files.search"]
        statusLabel.text = when {
            outcome.error != null -> outcome.error
            outcome.cancelled -> labels.format("files.cancelled", outcome.hits.size)
            outcome.hits.isEmpty() -> labels.format("files.noMatch", outcome.scannedFiles)
            else -> buildString {
                append(
                    labels.format(
                        "files.found",
                        outcome.hits.size,
                        outcome.hits.map { it.file }.distinct().size
                    )
                )
                if (outcome.truncated) append(labels.format("files.limitReached", 0, 0, SearchInFiles.DEFAULT_LIMIT, 0))
                if (outcome.skippedFiles > 0) append(labels.format("files.skipped", 0, 0, 0, outcome.skippedFiles))
            }
        }
    }

    private fun label(hit: FileHit, root: File): String {
        val shown = runCatching { root.toPath().relativize(hit.file.toPath()).toString() }
            .getOrDefault(hit.file.name)
        return "$shown:${hit.line}  ${hit.preview}"
    }
}
