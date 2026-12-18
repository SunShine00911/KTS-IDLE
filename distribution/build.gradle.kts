import java.security.MessageDigest
import java.util.Locale

plugins {
    base
}

// ADR-0004/0021: ship a jlink-trimmed runtime plus the application on the classpath.
// The image is built by a JDK 21 so the bundled runtime matches the bytecode target
// (ADR-0009); a different JDK would silently change what users actually run.

/**
 * Where the JDK 21 for jlink lives, in order: `-Pktsidle.jlinkJdk`, the machine-local
 * `local.properties` (git-ignored), then nothing — in which case packaging fails loudly.
 */
val jdkHome: File? = run {
    val fromProperties = providers.gradleProperty("ktsidle.jlinkJdk").orNull
    val fromLocal = rootProject.file("local.properties")
        .takeIf { it.isFile }
        ?.readLines()
        ?.firstOrNull { it.trimStart().startsWith("ktsidle.jlinkJdk=") }
        ?.substringAfter('=')
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    (fromProperties ?: fromLocal)?.let(::file)
}

/** Single source of truth for the entry point: launchers, self-check and `:app` all read it. */
val mainClass: String = providers.gradleProperty("ktsidle.mainClass").getOrElse("ktsidle.app.MainKt")

val bundleDir = layout.buildDirectory.dir("bundle/kts-idle")
val imageDir = layout.buildDirectory.dir("jlink-image")

/** Scripts shipped for the acceptance scenario (ADR-0022); copied next to the launchers. */
val examplesDir = rootProject.file("examples")

/** Application jars come from `:app`'s runtime classpath, never from a hand-kept list. */
val appRuntime: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    attributes {
        attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
        attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
        attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL))
        attribute(
            TargetJvmEnvironment.TARGET_JVM_ENVIRONMENT_ATTRIBUTE,
            objects.named(TargetJvmEnvironment.STANDARD_JVM)
        )
        attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 21)
    }
}

dependencies {
    appRuntime(project(":app"))
}

/**
 * Modules the bundled runtime must carry. Taken from `jdeps --print-module-deps
 * --ignore-missing-deps --multi-release 21` over `:app`'s runtime classpath on
 * 2026-12-01, plus `java.compiler`, `java.xml`, `java.logging` and `jdk.zipfs`, which
 * the script compiler reaches reflectively. The list is not computed during the build:
 * jdeps cannot see reflection, so a human decision is needed either way.
 * `jdk.accessibility` is here for another reason: the toolkit discovers the Windows Java
 * Access Bridge through the `javax.accessibility.AccessibilityProvider` service, which
 * jdeps cannot see either (ADR-0056). `checkBundle` is what keeps the list honest — it
 * compiles and runs a script inside the image and asserts the module is present.
 *
 * Careful: a line ending in a backslash inside a Kotlin block comment silently swallows
 * the rest of the script, so command lines in comments are never wrapped with one.
 */
val runtimeModules = listOf(
    "java.base",
    "java.compiler",
    "java.desktop",
    "java.instrument",
    "java.logging",
    "java.management",
    "java.naming",
    "java.scripting",
    "java.security.jgss",
    "java.sql",
    "java.xml",
    "jdk.accessibility",
    "jdk.compiler",
    "jdk.unsupported",
    "jdk.zipfs"
)

val jlinkImage = tasks.register<Exec>("jlinkImage") {
    group = "distribution"
    description = "Builds the trimmed JDK 21 runtime image with jlink."

    inputs.property("jdk", jdkHome?.absolutePath ?: "<unset>")
    inputs.property("modules", runtimeModules)
    outputs.dir(imageDir)

    doFirst {
        requireJdk21(jdkHome)
        // jlink refuses to write into an existing image.
        imageDir.get().asFile.deleteRecursively()
    }

    commandLine(
        buildList {
            add((jdkTool(jdkHome, "jlink") ?: File(jdkHome ?: File("."), "bin/jlink")).absolutePath)
            add("--module-path")
            add(File(jdkHome ?: File("."), "jmods").absolutePath)
            add("--add-modules")
            add(runtimeModules.joinToString(","))
            add("--output")
            add(imageDir.get().asFile.absolutePath)
            add("--strip-debug")
            add("--no-header-files")
            add("--no-man-pages")
            add("--compress=zip-6")
        }
    )
}

val bundle = tasks.register("bundle") {
    group = "distribution"
    description = "Assembles build/bundle/kts-idle: runtime, lib/, launchers."
    dependsOn(jlinkImage)
    // Read at configuration time: reaching for `project` during execution is deprecated.
    val version = project.version.toString()
    val kotlinVersion = libs.versions.kotlin.get()
    // Mostly a final guard: requireJdk21 already checked this before jlink ran.
    val resolvedJdk = requireNotNull(jdkHome) { "未配置 jlink 用的 JDK 21，见 ADR-0021。" }
    val resolvedJdkVersion = jdkVersion(resolvedJdk)
    inputs.files(appRuntime)
    inputs.dir(imageDir)
    inputs.dir(examplesDir)
    inputs.property("mainClass", mainClass)
    inputs.property("version", version)
    inputs.property("kotlinVersion", kotlinVersion)
    inputs.property("jdkVersion", resolvedJdkVersion ?: "<unknown>")
    outputs.dir(bundleDir)

    doLast {
        val root = bundleDir.get().asFile
        clearBundleDir(root)

        val batch = windowsLauncher(mainClass)
        val shell = unixLauncher(mainClass)
        check(batch.all { it.code < 128 }) {
            "bin/kts-idle.bat must stay ASCII (cmd reads it in the OEM code page)"
        }

        val lib = File(root, "lib").apply { mkdirs() }
        appRuntime.files.forEach { jar -> jar.copyTo(File(lib, jar.name), overwrite = true) }
        imageDir.get().asFile.copyRecursively(File(root, "runtime"), overwrite = true)
        examplesDir.copyRecursively(File(root, "examples"), overwrite = true)

        File(root, "bin").mkdirs()
        val batchFile = File(root, "bin/kts-idle.bat").apply { writeText(batch, Charsets.UTF_8) }
        val shellFile = File(root, "bin/kts-idle").apply {
            writeText(shell, Charsets.UTF_8)
            setExecutable(true)
        }
        File(root, "bundle-manifest.txt").writeText(
            manifest(
                version = version,
                kotlinVersion = kotlinVersion,
                jdkVersion = resolvedJdkVersion,
                modules = runtimeModules,
                runtimeRoot = File(root, "runtime"),
                jars = appRuntime.files,
                examples = examplesDir,
                launchers = listOf(batchFile, shellFile)
            )
        )
    }
}

val bundleZip = tasks.register<Zip>("bundleZip") {
    group = "distribution"
    description = "Zips the launch bundle for distribution."
    dependsOn(bundle)
    archiveFileName.set("kts-idle-${project.version}.zip")
    destinationDirectory.set(layout.buildDirectory.dir("dist"))
    from(bundleDir) {
        into("kts-idle")
        eachFile {
            if (path.endsWith("bin/kts-idle")) permissions { unix("rwxr-xr-x") }
        }
    }
}

/**
 * Runs the packaged launcher — not `runtime/bin/java` directly — so the batch/sh script,
 * the relative paths inside it and the image are all exercised the way a user runs them.
 */
val checkBundle = tasks.register<Exec>("checkBundle") {
    group = "verification"
    description = "Runs the bundle's own launcher to prove scripting works inside the image."
    dependsOn(bundle)

    val root = bundleDir.get().asFile
    val windows = System.getProperty("os.name").startsWith("Windows")
    workingDir(root)
    if (windows) {
        commandLine("cmd", "/c", File(root, "bin/kts-idle.bat").absolutePath, "--selftest")
    } else {
        commandLine(File(root, "bin/kts-idle").absolutePath, "--selftest")
    }
    doFirst {
        val java = File(root, if (windows) "runtime/bin/java.exe" else "runtime/bin/java")
        val process = ProcessBuilder(java.absolutePath, "--list-modules")
            .directory(root)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val status = process.waitFor()
        // ADR-0056: the package carries Java Access Bridge so Windows screen readers can
        // read the accessibility tree; jdeps cannot see this service provider module.
        if (status != 0 || output.lineSequence().none { it.trim().startsWith("jdk.accessibility@") }) {
            throw GradleException(
                "bundled runtime is missing jdk.accessibility (ADR-0056); java --list-modules said:\n$output"
            )
        }
    }
}

/**
 * Ticket 07 / ADR-0022: the "machine without a JDK" demonstration, minus the second
 * machine. The zip is unpacked into an empty directory and the bundled launcher runs
 * with a sanitized environment (no JAVA_HOME, PATH limited to the system directories).
 * Before anything else, `where java` must fail in exactly that environment — a green
 * acceptance in a dirty environment would prove nothing.
 */
val acceptance = tasks.register("acceptance") {
    group = "verification"
    description = "Runs --acceptance from a freshly unpacked bundle with no JDK on PATH."
    dependsOn(bundleZip)

    val archive = bundleZip.flatMap { it.archiveFile }
    val root = layout.buildDirectory.dir("acceptance")
    // Ticket 22: a screenshot is evidence for a human, not a proof of anything. It is taken
    // only when asked for, by `-Pktsidle.screenshot=<path>`.
    val screenshotPath = providers.gradleProperty("ktsidle.screenshot").orNull
        ?.takeIf { it.isNotBlank() }
        ?.let { rootProject.file(it).absolutePath }

    doLast {
        // ADR-0029 / ticket 22: this task still requires a desktop session (the driver calls
        // panel actions directly; a window is opened and Robot used only for the optional screenshot).
        // HeadlessException stack from the child process, which reads like a code defect.
        // Both checks matter: `isHeadless()` only sees a property set on *this* JVM, and on
        // Windows it defaults to false even in a session with no interactive desktop.
        val headless = System.getProperty("java.awt.headless").toBoolean() ||
            java.awt.GraphicsEnvironment.isHeadless()
        check(!headless) {
            "acceptance 需要桌面会话（运行前检查非 headless 环境；步骤直调面板动作，Robot 只用于可选截图）。" +
                "当前 JVM 处于 headless 模式。请在带桌面的机器上运行，" +
                "或改用 :distribution:checkBundle（不需要桌面，验证包内运行时与自检）。"
        }

        val windows = System.getProperty("os.name").startsWith("Windows")
        val work = root.get().asFile
        work.deleteRecursively()
        val unpacked = File(work, "unpacked")
        copy {
            from(zipTree(archive.get().asFile))
            into(unpacked)
        }
        val bundle = File(unpacked, "kts-idle")
        val launcher = File(bundle, if (windows) "bin/kts-idle.bat" else "bin/kts-idle")
        check(launcher.isFile) { "解压后的启动包里没有 $launcher" }

        val cleaned = sanitizedEnvironment(windows)
        val foundJava = javaOnPath(cleaned, bundle, windows)
        check(foundJava == null) {
            "净化环境里仍能执行 java（$foundJava）；这台机器上的验收说明不了「没装 JDK」"
        }
        println("acceptance: no java on PATH in the sanitized environment")

        val arguments = listOf(
            "--acceptance",
            if (windows) "examples\\demo.kts" else "examples/demo.kts",
            "--dep=" + if (windows) "examples\\dependencies.kts" else "examples/dependencies.kts"
        ) + listOfNotNull(screenshotPath?.let { "--screenshot=$it" })
        val command = if (windows) {
            // Absolute, because PATH deliberately carries no JDK and cmd.exe resolves
            // differently once JAVA_HOME is gone.
            listOf(comSpec(), "/c", launcher.absolutePath)
        } else {
            listOf(launcher.absolutePath)
        } + arguments

        // Plain ProcessBuilder rather than an Exec task: `environment().clear()` is the
        // only way to guarantee the child sees no inherited JAVA_HOME / CLASSPATH.
        val process = ProcessBuilder(command)
            .directory(bundle)
            .redirectErrorStream(true)
            .apply {
                environment().clear()
                environment().putAll(cleaned)
            }
            .start()
        process.inputStream.bufferedReader().forEachLine { println(it) }
        val exitCode = process.waitFor()
        check(exitCode == 0) { "启动包的验收返回 $exitCode，见上方输出" }
    }
}

/**
 * Ticket 06 left one thing without automated evidence: the launcher's double-click
 * path (`start javaw`) actually opening a window. This starts the bundled launcher the
 * way Explorer does, waits for a window whose title is the script name, prints it and
 * closes it again. Windows-only: the POSIX launcher runs in the foreground.
 */
val guiSmoke = tasks.register("guiSmoke") {
    group = "verification"
    description = "Starts the bundle like a double-click and checks the window appears."
    dependsOn(bundle)

    doLast {
        if (!System.getProperty("os.name").startsWith("Windows")) {
            println("guiSmoke: skipped (the POSIX launcher blocks the terminal)")
            return@doLast
        }
        val bundle = bundleDir.get().asFile
        val cleaned = sanitizedEnvironment(windows = true)
        val startedAt = java.time.Instant.now().minusSeconds(5)
        val launcher = File(bundle, "bin/kts-idle.bat")
        val log = layout.buildDirectory.file("gui-smoke/launcher.log").get().asFile
        log.parentFile.mkdirs()
        // Redirect to a file: `start` hands the same handle to javaw, so reading a pipe
        // here would block until the app exits.
        val process = ProcessBuilder(
            comSpec(),
            "/c",
            launcher.absolutePath,
            "examples\\demo.kts"
        )
            .directory(bundle)
            .redirectErrorStream(true)
            .redirectOutput(log)
            .apply {
                environment().clear()
                environment().putAll(cleaned)
            }
            .start()
        process.waitFor()
        val launcherOutput = log.takeIf { it.isFile }?.readText()?.trim().orEmpty()

        try {
            val deadline = System.currentTimeMillis() + 60_000
            var title: String? = null
            while (title == null && System.currentTimeMillis() < deadline) {
                title = windowTitles(startedAt).firstOrNull()
                if (title == null) Thread.sleep(1000)
            }
            check(title != null) {
                "启动后 60 秒内没有出现窗口。启动器输出：${launcherOutput.ifEmpty { "<none>" }}"
            }
            check(title.contains("KTS IDLE")) { "窗口标题是 '$title'，不是 KTS IDLE 的窗口" }
            // The em dash in the title is not representable in the OEM code page.
            println("guiSmoke: window opened: " + title.map { if (it.code in 0x20..0x7E) it else '-' }.joinToString(""))
        } finally {
            javawProcesses(startedAt, "Stop-Process -Id {0} -Force")
        }
    }
}

/** cmd.exe by absolute path: the sanitized PATH carries no JDK, so nothing else is assumed. */
fun comSpec(): String = File(System.getenv("ComSpec") ?: "C:\\Windows\\System32\\cmd.exe").absolutePath

/** Windows FILETIME as a plain number, so the shell needs no date parsing. */
fun fileTime(instant: java.time.Instant): Long = (instant.toEpochMilli() + 11_644_473_600_000L) * 10_000L

/** Window titles of javaw processes that started after [since]. */
fun windowTitles(since: java.time.Instant): List<String> =
    powershell(
        "Get-Process javaw -ErrorAction SilentlyContinue | " +
            "Where-Object { \$_.StartTime.ToFileTime() -gt ${fileTime(since)} -and \$_.MainWindowTitle } | " +
            "Select-Object -ExpandProperty MainWindowTitle"
    ).lines().map { it.trim() }.filter { it.isNotEmpty() }

fun javawProcesses(since: java.time.Instant, action: String) {
    val ids = powershell(
        "Get-Process javaw -ErrorAction SilentlyContinue | " +
            "Where-Object { \$_.StartTime.ToFileTime() -gt ${fileTime(since)} } | " +
            "Select-Object -ExpandProperty Id"
    ).lines().map { it.trim() }.filter { it.isNotEmpty() }
    ids.forEach { id -> powershell(action.replace("{0}", id)) }
}

fun powershell(script: String): String {
    val executable = File(
        System.getenv("SystemRoot") ?: "C:\\Windows",
        "System32/WindowsPowerShell/v1.0/powershell.exe"
    )
    return try {
        val process = ProcessBuilder(executable.absolutePath, "-NoProfile", "-NonInteractive", "-Command", script)
            .redirectErrorStream(true)
            .start()
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8)
        process.waitFor()
        output
    } catch (unavailable: java.io.IOException) {
        ""
    }
}

/** System directories only: a JDK has to be installed and on PATH to be found. */
fun sanitizedEnvironment(windows: Boolean): Map<String, String> {
    if (!windows) {
        return mapOf(
            "PATH" to "/usr/bin:/bin:/usr/sbin:/sbin",
            "HOME" to (System.getenv("HOME") ?: "")
        )
    }
    val kept = listOf(
        "SystemRoot", "windir", "ComSpec", "PATHEXT", "TEMP", "TMP", "USERPROFILE",
        "APPDATA", "LOCALAPPDATA", "HOMEDRIVE", "HOMEPATH", "SystemDrive"
    )
    val environment = kept.mapNotNull { name -> System.getenv(name)?.let { name to it } }
        .toMap()
        .toMutableMap()
    val systemRoot = environment["SystemRoot"] ?: "C:\\Windows"
    environment["PATH"] = "$systemRoot\\System32;$systemRoot"
    // JAVA_HOME, JDK_HOME and CLASSPATH are deliberately not passed through.
    return environment
}

/** Path of a `java` reachable from [cleaned], or null. Probes with that environment. */
fun javaOnPath(cleaned: Map<String, String>, workingDir: File, windows: Boolean): String? {
    val command = if (windows) {
        listOf(File(System.getenv("SystemRoot") ?: "C:\\Windows", "System32/where.exe").absolutePath, "java")
    } else {
        listOf("/bin/sh", "-c", "command -v java")
    }
    return try {
        val process = ProcessBuilder(command)
            .directory(workingDir)
            .redirectErrorStream(true)
            .apply {
                this.environment().clear()
                this.environment().putAll(cleaned)
            }
            .start()
        val output = process.inputStream.readBytes().toString(Charsets.UTF_8).trim()
        val exitCode = process.waitFor()
        output.takeIf { exitCode == 0 && it.isNotEmpty() }
    } catch (unavailable: java.io.IOException) {
        null
    }
}

fun requireJdk21(home: File?) {
    if (home == null) {
        throw GradleException(
            "未配置 jlink 用的 JDK 21：请在 gradle.properties 或 -P 传 ktsidle.jlinkJdk，" +
                "或在 local.properties 里写 ktsidle.jlinkJdk=<jdk-21 路径>。"
        )
    }
    if (jdkTool(home, "jlink") == null || !File(home, "jmods").isDirectory) {
        throw GradleException("$home 不是完整 JDK：缺少 bin/jlink 或 jmods。")
    }
    val major = jdkVersion(home)?.substringBefore('.')
    if (major != "21") {
        throw GradleException("$home 的版本是 ${jdkVersion(home) ?: "未知"}，但分发运行时必须是 JDK 21（ADR-0009/0021）。")
    }
}

fun jdkVersion(home: File?): String? {
    val release = home?.let { File(it, "release") }?.takeIf { it.isFile } ?: return null
    return Regex("JAVA_VERSION=\"([^\"]+)\"").find(release.readText())?.groupValues?.get(1)
}

/** Windows JDK tools are `.exe`; Unix ones are not. */
fun jdkTool(home: File?, name: String): File? {
    if (home == null) return null
    return listOf(name, "$name.exe")
        .map { File(home, "bin/$it") }
        .firstOrNull { it.isFile }
}

/** ASCII only: cmd.exe reads batch files in the OEM code page on Chinese Windows. */
fun windowsLauncher(mainClass: String): String = """
    |@echo off
    |setlocal
    |set "APP_HOME=%~dp0.."
    |set "JAVA_CONSOLE=%APP_HOME%\runtime\bin\java.exe"
    |set "JAVA=%APP_HOME%\runtime\bin\javaw.exe"
    |if not exist "%JAVA%" set "JAVA=%JAVA_CONSOLE%"
    |if not exist "%JAVA_CONSOLE%" (
    |    echo Cannot find the bundled runtime at "%APP_HOME%\runtime".
    |    pause
    |    exit /b 1
    |)
    |rem Console modes (--selftest, --acceptance, --console) stay in this window: their output
    |rem and exit code are the result, and javaw would swallow both. --console is the escape
    |rem hatch when the window does not appear at all (ADR-0041).
    |if /i "%~1"=="--selftest" goto console
    |if /i "%~1"=="--acceptance" goto console
    |if /i "%~1"=="--console" goto console
    |rem javaw keeps a console from flashing; this batch file returns immediately.
    |start "KTS IDLE" "%JAVA%" -Dfile.encoding=UTF-8 -Djavax.accessibility.assistive_technologies=com.sun.java.accessibility.AccessBridge -cp "%APP_HOME%\lib\*" $mainClass %*
    |exit /b 0
    |
    |:console
    |"%JAVA_CONSOLE%" -Dfile.encoding=UTF-8 -Djavax.accessibility.assistive_technologies=com.sun.java.accessibility.AccessBridge -cp "%APP_HOME%\lib\*" $mainClass %*
    |exit /b %ERRORLEVEL%
""".trimMargin().replace("\n", "\r\n")

fun unixLauncher(mainClass: String): String = """
    |#!/bin/sh
    |APP_HOME=${'$'}(cd "${'$'}(dirname "${'$'}0")/.." && pwd)
    |exec "${'$'}APP_HOME/runtime/bin/java" -Dfile.encoding=UTF-8 -cp "${'$'}APP_HOME/lib/*" $mainClass "${'$'}@"
""".trimMargin()

/**
 * Reproducibility lives in this file: the same manifest means the same JDK, the same
 * Kotlin version (version catalog), byte-identical jars and an identical runtime tree.
 * File timestamps are not part of the hash, so unpacking on another machine still holds.
 */
fun manifest(
    version: String,
    kotlinVersion: String,
    jdkVersion: String?,
    modules: List<String>,
    runtimeRoot: File,
    jars: Set<File>,
    examples: File,
    launchers: List<File>
): String = buildString {
    val (runtimeHash, runtimeFiles) = treeHash(runtimeRoot)
    appendLine("kts-idle $version")
    appendLine("kotlin: $kotlinVersion")
    appendLine("runtime: jlink JDK ${jdkVersion ?: "unknown"}, $runtimeFiles files, sha256=$runtimeHash")
    appendLine("modules: ${modules.joinToString(",")}")
    appendLine("lib:")
    jars.sortedBy { it.name }.forEach { file -> appendLine("  ${file.name} ${file.length()} ${sha256(file)}") }
    appendLine("examples:")
    examples.walkTopDown()
        .filter { it.isFile }
        .sortedBy { it.relativeTo(examples).invariantSeparatorsPath }
        .forEach { file -> appendLine("  ${file.relativeTo(examples).invariantSeparatorsPath} ${file.length()} ${sha256(file)}") }
    appendLine("bin:")
    launchers.sortedBy { it.name }.forEach { file -> appendLine("  ${file.name} ${file.length()} ${sha256(file)}") }
}

/** Content hash of a directory: relative paths plus bytes, no timestamps. */
fun treeHash(root: File): Pair<String, Int> {
    val digest = MessageDigest.getInstance("SHA-256")
    var count = 0
    root.walkTopDown()
        .filter { it.isFile }
        .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
        .forEach { file ->
            digest.update(file.relativeTo(root).invariantSeparatorsPath.toByteArray())
            hashInto(digest, file)
            count++
        }
    return digest.hex() to count
}

/**
 * Wipes the bundle output, or says why it cannot (ticket 17).
 *
 * `deleteRecursively()` reports failure by returning `false`, and the next `copyTo` then dies
 * with `FileAlreadyExistsException` — a message pointing at the leftover file instead of the
 * process holding it. The usual cause is a launcher started from this very directory: its JVM
 * keeps the jars under `lib` mapped, so Windows refuses the delete without an error worth
 * reading.
 */
fun clearBundleDir(root: File) {
    if (!root.exists()) return
    if (!root.deleteRecursively() && root.exists()) {
        throw GradleException(
            "无法清空 ${root.absolutePath}：目录仍被占用。" +
                "最常见的原因是上一轮从该目录启动的 kts-idle 还在运行（bin\\kts-idle.bat 拉起的 javaw.exe），" +
                "占着 lib 下的 jar。先关掉它（或 taskkill /F /IM javaw.exe），再重跑这个任务。"
        )
    }
}

fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    hashInto(digest, file)
    return digest.hex()
}

/** Streams the file: the compiler jar alone is 58MB and must not land on the heap. */
fun hashInto(digest: MessageDigest, file: File) {
    file.inputStream().use { stream ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
}

fun MessageDigest.hex(): String = digest().joinToString("") { "%02x".format(Locale.ROOT, it) }