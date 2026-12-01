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
 * `checkBundle` is what keeps it honest — it compiles and runs a script inside the image.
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
    inputs.property("mainClass", mainClass)
    inputs.property("version", version)
    inputs.property("kotlinVersion", kotlinVersion)
    inputs.property("jdkVersion", resolvedJdkVersion ?: "<unknown>")
    outputs.dir(bundleDir)

    doLast {
        val root = bundleDir.get().asFile
        root.deleteRecursively()

        val batch = windowsLauncher(mainClass)
        val shell = unixLauncher(mainClass)
        check(batch.all { it.code < 128 }) {
            "bin/kts-idle.bat must stay ASCII (cmd reads it in the OEM code page)"
        }

        val lib = File(root, "lib").apply { mkdirs() }
        appRuntime.files.forEach { jar -> jar.copyTo(File(lib, jar.name), overwrite = true) }
        imageDir.get().asFile.copyRecursively(File(root, "runtime"), overwrite = true)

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
    |rem --selftest stays in this console so the exit code and output are usable (checkBundle).
    |if /i "%~1"=="--selftest" goto selftest
    |rem javaw keeps a console from flashing; this batch file returns immediately.
    |start "KTS IDLE" "%JAVA%" -Dfile.encoding=UTF-8 -cp "%APP_HOME%\lib\*" $mainClass %*
    |exit /b 0
    |
    |:selftest
    |"%JAVA_CONSOLE%" -Dfile.encoding=UTF-8 -cp "%APP_HOME%\lib\*" $mainClass %*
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
    launchers: List<File>
): String = buildString {
    val (runtimeHash, runtimeFiles) = treeHash(runtimeRoot)
    appendLine("kts-idle $version")
    appendLine("kotlin: $kotlinVersion")
    appendLine("runtime: jlink JDK ${jdkVersion ?: "unknown"}, $runtimeFiles files, sha256=$runtimeHash")
    appendLine("modules: ${modules.joinToString(",")}")
    appendLine("lib:")
    jars.sortedBy { it.name }.forEach { file -> appendLine("  ${file.name} ${file.length()} ${sha256(file)}") }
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
