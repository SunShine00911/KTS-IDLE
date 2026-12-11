import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.testing.Test
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    // ADR-0028: static analysis is a single gate, applied to every Kotlin module below.
    alias(libs.plugins.detekt) apply false
}

allprojects {
    group = "ktsidle"
    version = "0.2.0-alpha.3"
}

// ADR-0048: the baseline is JDK 25 LTS (it was 21 under ADR-0009). Gradle may run on a
// newer JDK than the bytecode target, so pin both Java and Kotlin bytecode to 25 instead
// of relying on the launcher JVM. Configured once here so every JVM module stays consistent.
subprojects {
    plugins.withId("java") {
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.VERSION_25
            targetCompatibility = JavaVersion.VERSION_25
        }
    }
    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<KotlinJvmProjectExtension> {
            compilerOptions {
                jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_25)
                // ADR-0028: detekt cannot see a redundant `!!` without type resolution
                // (`UnnecessaryNotNullOperator` silently passes `"x"!!` under PSI-only
                // analysis). The compiler already reports it, so the warning is promoted
                // to an error instead of being left in scrollback. Baseline is zero
                // warnings, verified with --rerun-tasks.
                allWarningsAsErrors.set(true)
            }
        }
    }
}

// ADR-0048: the bytecode target is 25 and the tests must run on the same JDK line as the
// runtime we ship. The Gradle daemon itself stays on JDK 21: detekt 1.23.8 bundles a Kotlin
// compiler whose JavaVersion parser refuses anything past 24, so it cannot even initialize
// on a 25 JVM (2.x would, but the Aliyun mirror does not carry it — ADR-0028).

// ADR-0028: detekt is the static-analysis gate (the compiler's own warnings, promoted to
// errors above, cover what needs type resolution). It runs on the whole module (main and
// test), not just production sources: the four redundant `!!` this baseline found were in
// tests, and a test that cannot pass without a needless assertion is worth flagging too.
subprojects {
    apply(plugin = "io.gitlab.arturbosch.detekt")
    configure<io.gitlab.arturbosch.detekt.extensions.DetektExtension> {
        buildUponDefaultConfig = true
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
        // No baseline: `maxIssues: 0` in the config is the point (ADR-0028).
        baseline = null
    }
    // ADR-0048: detekt 1.23.8 bundles a Kotlin compiler that stops at `--jvm-target 22`
    // (2.x, which would know 25, is absent from the Aliyun mirror). Analysis is PSI-first
    // and the target only decides how the analysis compiler reads its inputs, so 21 is
    // enough; the bytecode we ship is still built for 25.
    tasks.withType<io.gitlab.arturbosch.detekt.Detekt>().configureEach {
        jvmTarget = "21"
    }
    // No `detekt-formatting` on purpose: its ktlint rules demand one argument per line,
    // which fights this repo's compact call style. See ADR-0028 for the measurement.
}

// ADR-0035: the wall clock is what a feedback loop feels, and classes are the unit Gradle hands
// out — one fork means `ProcessSessionTest` alone sets the floor. Four workers on this 16-core
// box; floored at two because waiting on a child JVM still dominates on a 4-core runner, capped
// at four because the per-class numbers do inflate under contention (5.3 s → 21.5 s measured),
// and a big fork count on a small box would only buy that inflation.
//
// ADR-0048: class files are 25, so the test JVM must be 25 as well — a 21 JVM cannot load
// them. One machine-local path serves both this and jlink (`ktsidle.jlinkJdk`, from `-P` or
// `local.properties`), because in practice they are the same JDK 25.
val jdk25Home: File? = run {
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
val runningOnJdk25 = JavaVersion.current().isCompatibleWith(JavaVersion.VERSION_25)
val java25Executable = jdk25Home?.let { File(it, if (it.resolve("bin/java.exe").isFile) "bin/java.exe" else "bin/java") }

subprojects {
    tasks.withType<Test>().configureEach {
        maxParallelForks = (Runtime.getRuntime().availableProcessors() / 4).coerceIn(2, 4)
        // A hung case must name itself instead of eating the task budget; a timeout only
        // interrupts when the case has its own thread.
        systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "separate_thread")
        if (!runningOnJdk25) {
            if (java25Executable == null) {
                doFirst {
                    throw GradleException(
                        "测试类编译到 JVM 25，需要一个 JDK 25 来跑：在 local.properties 里写" +
                            "ktsidle.jlinkJdk=<jdk-25 路径>，或用 -Pktsidle.jlinkJdk=<路径> 传入（ADR-0048）。"
                    )
                }
            } else {
                executable = java25Executable.absolutePath
            }
        }
    }
}

// ADR-0021: the launch bundle is reproducible, so archives must not embed timestamps.
// Same sources + same toolchains ⇒ byte-identical jars ⇒ identical bundle manifest.
subprojects {
    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }
}
