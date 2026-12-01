import java.security.MessageDigest

plugins {
    base
}

// ADR-0004/0021: ship a jlink-trimmed runtime plus the application on the classpath.
// The image is built by a JDK 21 so the bundled runtime matches the bytecode target
// (ADR-0009); a different JDK would silently change what users actually run.

val jdkHome: String? =
    providers.gradleProperty("ktsidle.jlinkJdk").orNull
        ?: providers.environmentVariable("KTSIDLE_JLINK_JDK").orNull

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
 * Modules the bundled runtime must carry. `jdeps --print-module-deps` over the app
 * classpath yields the static set; `jdk.compiler`, `jdk.zipfs`, `java.xml` and
 * `java.logging` are added because the script compiler reaches them reflectively.
 * `checkBundle` keeps this honest: it compiles and runs a script inside the image,
 * so a missing module fails the build instead of the user.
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

    val home = jdkHome?.let(::file)
    inputs.property("jdk", home?.absolutePath ?: "<unset>")
    inputs.property("modules", runtimeModules)
    outputs.dir(imageDir)

    doFirst {
        requireJdk21(home)
        // jlink refuses to write into an existing image.
        imageDir.get().asFile.deleteRecursively()
    }

    commandLine(
        buildList {
            add((tool(home, "jlink") ?: File(home ?: File("."), "bin/jlink")).absolutePath)
            add("--module-path")
            add(File(home ?: File("."), "jmods").absolutePath)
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
    inputs.files(appRuntime)
    inputs.dir(imageDir)
    outputs.dir(bundleDir)

    doLast {
        val root = bundleDir.get().asFile
        root.deleteRecursively()
        val lib = File(root, "lib").apply { mkdirs() }

        appRuntime.files.forEach { jar -> jar.copyTo(File(lib, jar.name), overwrite = true) }
        imageDir.get().asFile.copyRecursively(File(root, "runtime"), overwrite = true)

        File(root, "bin").mkdirs()
        File(root, "bin/kts-idle.bat").writeText(windowsLauncher(), Charsets.UTF_8)
        File(root, "bin/kts-idle").apply {
            writeText(unixLauncher(), Charsets.UTF_8)
            setExecutable(true)
        }
        File(root, "bundle-manifest.txt").writeText(
            manifest(
                version = version,
                jdkVersion = jdkVersion(jdkHome?.let(::file)),
                modules = runtimeModules,
                jars = appRuntime.files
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
    from(bundleDir) { into("kts-idle") }
}

val checkBundle = tasks.register<Exec>("checkBundle") {
    group = "verification"
    description = "Runs the bundle's own runtime to prove scripting works inside the image."
    dependsOn(bundle)

    val root = bundleDir.get().asFile
    val exe = if (System.getProperty("os.name").startsWith("Windows")) "java.exe" else "java"
    workingDir(root)
    commandLine(
        File(root, "runtime/bin/$exe").absolutePath,
        "-Dfile.encoding=UTF-8",
        "-cp",
        "lib/*",
        "ktsidle.app.MainKt",
        "--selftest"
    )
}

fun requireJdk21(home: File?) {
    if (home == null) {
        throw GradleException(
            "未配置 jlink 用的 JDK 21：请设置 gradle.properties 的 ktsidle.jlinkJdk，" +
                "或传 -Pktsidle.jlinkJdk=<jdk-21 路径>。"
        )
    }
    if (tool(home, "jlink") == null || !File(home, "jmods").isDirectory) {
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
fun tool(home: File?, name: String): File? {
    if (home == null) return null
    return listOf(name, "$name.exe")
        .map { File(home, "bin/$it") }
        .firstOrNull { it.isFile }
}

/** ASCII only: cmd.exe reads batch files in the OEM code page on Chinese Windows. */
fun windowsLauncher(): String = """
    |@echo off
    |setlocal
    |set "APP_HOME=%~dp0.."
    |set "JAVA=%APP_HOME%\runtime\bin\javaw.exe"
    |if not exist "%JAVA%" set "JAVA=%APP_HOME%\runtime\bin\java.exe"
    |if not exist "%JAVA%" (
    |    echo Cannot find the bundled runtime at "%APP_HOME%\runtime".
    |    pause
    |    exit /b 1
    |)
    |rem javaw keeps a console from flashing; this batch file returns immediately.
    |start "KTS IDLE" "%JAVA%" -Dfile.encoding=UTF-8 -cp "%APP_HOME%\lib\*" ktsidle.app.MainKt %*
""".trimMargin().replace("\n", "\r\n")

fun unixLauncher(): String = """
    |#!/bin/sh
    |APP_HOME=${'$'}(cd "${'$'}(dirname "${'$'}0")/.." && pwd)
    |exec "${'$'}APP_HOME/runtime/bin/java" -Dfile.encoding=UTF-8 -cp "${'$'}APP_HOME/lib/*" ktsidle.app.MainKt "${'$'}@"
""".trimMargin()

/**
 * Reproducibility lives in this file: the same manifest means the same JDK, the same
 * Kotlin version (version catalog) and byte-identical jars. jlink stamps timestamps
 * into the image, so the directory itself is not byte-identical across builds.
 */
fun manifest(version: String, jdkVersion: String?, modules: List<String>, jars: Set<File>): String =
    buildString {
        appendLine("kts-idle $version")
        appendLine("runtime: jlink JDK ${jdkVersion ?: "unknown"}")
        appendLine("modules: ${modules.joinToString(",")}")
        appendLine("lib:")
        jars.sortedBy { it.name }.forEach { jar ->
            appendLine("  ${jar.name} ${jar.length()} ${sha256(jar)}")
        }
    }

fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { stream ->
        val buffer = ByteArray(1 shl 16)
        while (true) {
            val read = stream.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
