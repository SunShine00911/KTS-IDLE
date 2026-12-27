package ktsidle.app

import ktsidle.app.i18n.AppText
import ktsidle.app.i18n.UiText

import ktsidle.app.editor.DeadlineText
import ktsidle.app.editor.Search
import ktsidle.app.editor.SearchTimeout
import ktsidle.core.Log
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.PathMatcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/** One matching line, in the terms the editor can jump to (1-based line and column). */
internal data class FileHit(
    val file: File,
    val line: Int,
    val column: Int,
    val preview: String
)

/**
 * What a search produced. Every non-hit count is here because silently returning fewer results
 * is the one failure a search tool must not have: "no matches" and "I could not read 12 files"
 * mean different things to the person deciding where the function they deleted went.
 */
internal data class SearchOutcome(
    val hits: List<FileHit> = emptyList(),
    val truncated: Boolean = false,
    val skippedFiles: Int = 0,
    val scannedFiles: Int = 0,
    val cancelled: Boolean = false,
    /** Set when the query was a pattern and the pattern does not compile; nothing was read. */
    val error: String? = null
)

/** The two patterns a walk needs, or the outcome that says why one of them was refused. */
private sealed interface Prepared {
    data class Ready(val pattern: Pattern, val matcher: PathMatcher) : Prepared
    data class Failed(val outcome: SearchOutcome) : Prepared
}

/** What one file did, so the totals in [SearchInFiles.collect] stay in one place. */
private sealed interface Scan {
    data object Skipped : Scan
    data class Cancelled(val scanned: Boolean) : Scan
    data class Hits(val hits: List<FileHit>) : Scan
}

/** What one line's regex match did. */
private sealed interface LineMatch {
    data class Matched(val column: Int) : LineMatch
    data object None : LineMatch
    data object TimedOut : LineMatch
    data object Cancelled : LineMatch
    data object Overflowed : LineMatch
}

/**
 * Ticket 01: search the text of every file under a directory (IDLE's `grep.py`).
 *
 * Deliberately not a project index. The directory is whatever the user points at, the pattern
 * is a glob on the file name, and nothing is cached between runs — a `.kts` is small enough
 * that re-reading is cheaper than owning a cache that goes stale.
 */
internal class SearchInFiles(
    private val limit: Int = DEFAULT_LIMIT,
    /** Per-line regex budget, so one backtracking line cannot hold the search worker. */
    private val matchBudgetMs: Long = DEFAULT_MATCH_BUDGET_MS
) {

    /**
     * Runs the search on the calling thread; [onBatch] receives hits file by file so a caller
     * on a worker thread can fill its list without waiting for the whole walk.
     *
     * [recurse] decides which files are candidates at all: `false` reads the chosen directory
     * only, `true` the whole tree under it (IDLE's `Recurse down subdirectories`). It defaults
     * to the tree because that is what this class is for; the dialog passes the user's box.
     *
     * [cancel] is polled before each file. It cannot interrupt a read in progress, which is
     * why the granularity is a file rather than a line: a single file read is milliseconds.
     */
    fun run(
        root: File,
        glob: String,
        query: String,
        caseSensitive: Boolean,
        wholeWord: Boolean,
        regex: Boolean = false,
        recurse: Boolean = true,
        cancel: () -> Boolean = { false },
        onBatch: (List<FileHit>) -> Unit = {},
        labels: AppText = UiText.current
    ): SearchOutcome {
        if (query.isBlank()) return SearchOutcome()
        return when (val prepared = prepare(glob, query, caseSensitive, wholeWord, regex, labels)) {
            is Prepared.Failed -> prepared.outcome
            is Prepared.Ready -> {
                var unreadableDirs = 0
                val files = candidates(root, prepared.matcher, recurse) { directory, failure ->
                    unreadableDirs += 1
                    Log.write("[find] skipped directory ${directory.absolutePath}: ${failure?.message ?: "cannot list"}")
                }
                val outcome = collect(files, prepared.pattern, cancel, onBatch, labels)
                // A directory that cannot be listed used to look like an empty one, so the
                // dialog said "no matches" while files it never saw could match. Count it
                // beside unreadable files: a skipped file count is the user's receipt (ADR-0069).
                outcome.copy(skippedFiles = outcome.skippedFiles + unreadableDirs)
            }
        }
    }

    /**
     * Compiles both patterns before walking anything. A malformed glob is as reportable as
     * a malformed regex: letting the exception escape the worker left the dialog saying
     * "searching…" forever (ADR-0061). An empty pattern is refused too — silently searching
     * every file in the tree is not what the box means.
     */
    private fun prepare(
        glob: String,
        query: String,
        caseSensitive: Boolean,
        wholeWord: Boolean,
        regex: Boolean,
        labels: AppText = UiText.current
    ): Prepared {
        val pattern = try {
            patternFor(query, caseSensitive, wholeWord, regex)
        } catch (broken: PatternSyntaxException) {
            return Prepared.Failed(SearchOutcome(error = Search.errorText(broken, labels)))
        }
        val matcher = try {
            matcherFor(glob)
        } catch (broken: PatternSyntaxException) {
            return Prepared.Failed(
                SearchOutcome(error = labels.format("files.badGlob", broken.description ?: broken.message ?: ""))
            )
        }
        return if (matcher == null) {
            Prepared.Failed(SearchOutcome(error = labels["files.emptyGlob"]))
        } else {
            Prepared.Ready(pattern, matcher)
        }
    }

    /**
     * The walk itself, split out of [run] so the two "why it stopped early" answers — cancelled
     * and truncated — stay next to the loop that produced them instead of piling up returns in
     * the entry point.
     */
    private fun collect(
        files: Sequence<File>,
        pattern: Pattern,
        cancel: () -> Boolean,
        onBatch: (List<FileHit>) -> Unit,
        labels: AppText
    ): SearchOutcome {
        val hits = mutableListOf<FileHit>()
        var skipped = 0
        var scanned = 0
        var truncated = false
        var cancelled = false

        for (file in files) {
            if (cancelled || truncated) break
            when (val step = scanFile(file, pattern, cancel, labels)) {
                is Scan.Skipped -> skipped++
                is Scan.Cancelled -> {
                    if (step.scanned) scanned++
                    cancelled = true
                }
                is Scan.Hits -> {
                    scanned++
                    val room = limit - hits.size
                    val taken = if (step.hits.size > room) step.hits.take(room) else step.hits
                    if (taken.isNotEmpty()) onBatch(taken)
                    hits += taken
                    truncated = step.hits.size > room
                }
            }
        }

        return outcome(hits, skipped, scanned, truncated = truncated, cancelled = cancelled)
    }

    /**
     * One file's share of the walk. Cancel is polled before a read (and inside [hitsIn] for
     * a huge file), so the loop above only decides what a step means for the totals.
     */
    private fun scanFile(file: File, pattern: Pattern, cancel: () -> Boolean, labels: AppText): Scan {
        if (cancel()) return Scan.Cancelled(scanned = false)
        val text = read(file, labels)
        if (text == null) return Scan.Skipped
        return hitsIn(file, text, pattern, cancel)
    }

    /**
     * [ScriptFiles.load] probes the BOM first, so UTF-8 (with or without BOM) and UTF-16 with a
     * BOM decode normally. A file that only decodes as GB18030 throws with that fallback
     * (ADR-0055), and the scan has nobody to ask, so it is skipped and counted along with files
     * that do not decode at all. The exception goes to the log because a directory that fails
     * on every file is worth diagnosing.
     */
    private fun read(file: File, labels: AppText): String? = try {
        ScriptFiles.load(file, text = labels).text
    } catch (unreadable: Exception) {
        Log.write("[find] skipped ${file.absolutePath}: ${unreadable::class.java.name}: ${unreadable.message}")
        null
    } catch (tooBig: OutOfMemoryError) {
        // An oversized file is a skipped file, not a dead worker: the error must not escape
        // the thread and leave the dialog searching forever (ADR-0061).
        Log.write("[find] skipped ${file.absolutePath}: out of memory (${tooBig::class.java.name})")
        null
    }

    private fun outcome(
        hits: List<FileHit>,
        skipped: Int,
        scanned: Int,
        truncated: Boolean,
        cancelled: Boolean
    ) = SearchOutcome(
        hits = hits.sortedWith(compareBy({ it.file.absolutePath }, { it.line })),
        truncated = truncated,
        skippedFiles = skipped,
        scannedFiles = scanned,
        cancelled = cancelled
    )

    /**
     * Every readable line, one hit per line even when the query appears twice in it.
     *
     * Each line's match runs under its own [matchBudgetMs] budget and polls [cancel] through
     * the shared [DeadlineText], so a backtracking bomb or a long line stops the file instead
     * of holding the single search worker forever. A line that times out or exhausts the stack
     * fails that file as skipped rather than pretending it had no matches.
     */
    private fun hitsIn(file: File, text: String, pattern: Pattern, cancel: () -> Boolean): Scan {
        val hits = mutableListOf<FileHit>()
        var lineNumber = 1
        var index = 0
        var result: Scan? = null
        while (result == null && index <= text.length) {
            // A single huge file must still let Cancel through, not just the next file.
            if (lineNumber % CANCEL_CHECK_LINES == 0 && cancel()) {
                result = Scan.Cancelled(scanned = true)
                continue
            }
            val next = text.indexOf('\n', index)
            val end = if (next < 0) text.length else next
            val line = text.substring(index, end)
            val match = matchLine(file, line, lineNumber, pattern, cancel)
            if (match is LineMatch.Matched) hits += FileHit(file, lineNumber, match.column, preview(line))
            result = failureOf(match) ?: if (next < 0) Scan.Hits(hits) else null
            if (result == null) {
                index = next + 1
                lineNumber++
            }
        }
        return result ?: Scan.Hits(hits)
    }

    /** Why a line's match failed, or null when the walk simply moves to the next line. */
    private fun failureOf(match: LineMatch): Scan? = when (match) {
        is LineMatch.Matched, LineMatch.None -> null
        LineMatch.Cancelled -> Scan.Cancelled(scanned = true)
        LineMatch.TimedOut, LineMatch.Overflowed -> Scan.Skipped
    }

    /**
     * First match column (1-based) on [line], or why the line could not be matched. Each line
     * gets its own budget and samples [cancel] through [DeadlineText], so a backtracking bomb
     * stops this file instead of holding the search worker.
     */
    private fun matchLine(
        file: File,
        line: String,
        lineNumber: Int,
        pattern: Pattern,
        cancel: () -> Boolean
    ): LineMatch = try {
        val deadline = System.nanoTime() + matchBudgetMs * 1_000_000
        val matcher = pattern.matcher(DeadlineText(line, deadline, cancel))
        if (matcher.find()) LineMatch.Matched(matcher.start() + 1) else LineMatch.None
    } catch (_: SearchTimeout) {
        if (cancel()) {
            LineMatch.Cancelled
        } else {
            Log.write("[find] skipped ${file.absolutePath}: line $lineNumber exceeded the match budget")
            LineMatch.TimedOut
        }
    } catch (overflow: StackOverflowError) {
        Log.write("[find] skipped ${file.absolutePath}: line $lineNumber overflowed the regex stack (${overflow::class.java.name})")
        LineMatch.Overflowed
    }

    private fun preview(line: String): String {
        val trimmed = line.trim()
        return if (trimmed.length > PREVIEW_CHARS) trimmed.take(PREVIEW_CHARS - 1) + "…" else trimmed
    }

    /**
     * Hidden directories are skipped (`.git` is not a place to search for code), but the root
     * is exempt: pointing the dialog at a hidden directory is an explicit request.
     * Symlinked directories are skipped because a link back up the tree turns the walk into a
     * loop.
     *
     * Without [recurse] only the root's own files are candidates — the same set IDLE's
     * `findfiles(..., False)` builds with `os.listdir`. Dot-files are read in both modes: the
     * dot rule above is about directories, and a `.kts` next to the code is still code.
     */
    private fun candidates(
        root: File,
        matcher: PathMatcher?,
        recurse: Boolean,
        onUnreadable: (File, Throwable?) -> Unit = { _, _ -> }
    ): Sequence<File> {
        val files = if (recurse) {
            // Junctions on Windows are not `isSymbolicLink`, so a link loop can still be
            // walked forever. A set of canonical directory paths stops both: a directory whose
            // real path was already entered is never entered twice (ADR-0061).
            val seen = mutableSetOf<String>()
            root.walkTopDown()
                .onFail { directory, failure -> onUnreadable(directory, failure) }
                .onEnter { dir ->
                    if (!dir.isDirectory) return@onEnter false
                    val real = runCatching { dir.canonicalPath }.getOrNull() ?: dir.absolutePath
                    if (!seen.add(real)) return@onEnter false
                    dir == root || (!dir.name.startsWith(".") && !Files.isSymbolicLink(dir.toPath()))
                }
        } else {
            val listed = root.listFiles()
            if (listed == null) {
                onUnreadable(root, null)
                emptySequence()
            } else {
                listed.asSequence()
            }
        }
        return files.filter { it.isFile && (matcher == null || matcher.matches(it.toPath().fileName)) }
    }

    private fun matcherFor(glob: String): PathMatcher? {
        val trimmed = glob.trim()
        if (trimmed.isEmpty()) return null
        return FileSystems.getDefault().getPathMatcher("glob:$trimmed")
    }

    /**
     * The query as a [Pattern]. Off by default the query is quoted — a file walk that treats
     * `(` as a syntax error would be unusable for looking up punctuation.
     *
     * With [regex] on, the pattern is the user's, wrapped for 整词 exactly the way the find bar
     * wraps it (`Search.compile`) so the two searches cannot disagree about what 整词 means.
     *
     * A word boundary here is the identifier alphabet, not `\b`: `$` is part of a Kotlin name,
     * and `\w` is ASCII unless asked otherwise, which would make `整词` behave differently for
     * a name with an accent.
     */
    private fun patternFor(query: String, caseSensitive: Boolean, wholeWord: Boolean, regex: Boolean): Pattern {
        val flags = if (caseSensitive) 0 else Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
        if (regex) {
            // One rule book for 整词: the find bar's own compiler decides how the query is
            // wrapped, so the two searches cannot disagree about what the box means.
            val cooked = Search.compile(query, Search.Options(caseSensitive, wholeWord, regex = true))
            return Pattern.compile(cooked.regex.pattern, flags)
        }
        val quoted = Pattern.quote(query)
        val body = if (wholeWord) Search.wholeWord(quoted) else quoted
        return Pattern.compile(body, flags)
    }

    internal companion object {
        const val DEFAULT_LIMIT = 2000
        const val DEFAULT_MATCH_BUDGET_MS = 750L
        const val PREVIEW_CHARS = 160
        private const val CANCEL_CHECK_LINES = 256
    }
}

/**
 * The three things the dialog remembers: where the user last searched, with what pattern, and
 * whether the subdirectory box was ticked.
 *
 * Its own object rather than a field on the panel because it is the same kind of thing as
 * [RunArguments]: a per-user preference with a default that must survive a restart without
 * forcing tests to write the real registry.
 *
 * The box is remembered even though IDLE forgets it, and it starts off — an untouched window
 * searches one directory, and only an explicit tick changes that for the next one. The other
 * boxes in that dialog (case, whole word, regex) belong to the find bar and are not stored;
 * this one has no find-bar twin, so the dialog keeps it itself.
 */
class SearchPreferences(private val settings: Settings = MemorySettings()) {

    var directory: File?
        get() = settings.get(KEY_DIRECTORY)?.let(::File)?.takeIf { it.isDirectory }
        set(value) {
            if (value == null) settings.remove(KEY_DIRECTORY) else settings.put(KEY_DIRECTORY, value.absolutePath)
        }

    var glob: String
        get() = settings.get(KEY_GLOB) ?: DEFAULT_GLOB
        set(value) = settings.put(KEY_GLOB, value.trim().ifEmpty { DEFAULT_GLOB })

    /** Whether the next search walks the subdirectories; off unless the user ticked it. */
    var recurse: Boolean
        get() = settings.get(KEY_RECURSE) == TRUE
        set(value) = settings.put(KEY_RECURSE, if (value) TRUE else FALSE)

    companion object {
        const val DEFAULT_GLOB = "*.kts"
        private const val KEY_DIRECTORY = "find/in-files/directory"
        private const val KEY_GLOB = "find/in-files/glob"
        private const val KEY_RECURSE = "find/in-files/recurse"
        private const val TRUE = "true"
        private const val FALSE = "false"
    }
}
