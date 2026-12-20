import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.testing.Test
import org.gradle.jvm.toolchain.JavaLanguageVersion
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    // ADR-0028: static analysis is a single gate, applied to every Kotlin module below.
    alias(libs.plugins.detekt) apply false
}

allprojects {
    group = "ktsidle"
    version = "0.2.0-beta.3"
}

// ADR-0009/0049: the baseline is JDK 21 and this repository stays there. Gradle may run on a
// newer JDK than the bytecode target, so pin both Java and Kotlin bytecode to 21 instead of
// relying on the launcher JVM. Configured once here so every JVM module stays consistent.
subprojects {
    plugins.withId("java") {
        extensions.configure<JavaPluginExtension> {
            // ADR-0049: the compilers and test JVMs run on JDK 21 even when the Gradle
            // launcher itself is a newer JDK; Kotlin 2.4's JavaVersion parsing rejects
            // JDK 25 outright, and a toolchain makes the 21 baseline explicit instead of
            // relying on whichever JAVA_HOME happened to start Gradle.
            toolchain {
                languageVersion.set(JavaLanguageVersion.of(21))
            }
            sourceCompatibility = JavaVersion.VERSION_21
            targetCompatibility = JavaVersion.VERSION_21
        }
    }
    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<KotlinJvmProjectExtension> {
            compilerOptions {
                jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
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
    // No `detekt-formatting` on purpose: its ktlint rules demand one argument per line,
    // which fights this repo's compact call style. See ADR-0028 for the measurement.
}

// ADR-0035: the wall clock is what a feedback loop feels, and classes are the unit Gradle hands
// out — one fork means `ProcessSessionTest` alone sets the floor. Four workers on this 16-core
// box; floored at two because waiting on a child JVM still dominates on a 4-core runner, capped
// at four because the per-class numbers do inflate under contention (5.3 s → 21.5 s measured),
// and a big fork count on a small box would only buy that inflation.
//
// ADR-0049: class files are 21, so the JVM that runs Gradle (and therefore the test JVMs) is
// enough. The machine needs one JDK again, not two.
subprojects {
    tasks.withType<Test>().configureEach {
        maxParallelForks = (Runtime.getRuntime().availableProcessors() / 4).coerceIn(2, 4)
        // A hung case must name itself instead of eating the task budget; a timeout only
        // interrupts when the case has its own thread.
        systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "separate_thread")
        // The suite's assertions were written against the Chinese UI. Pin the test JVM's
        // locale instead of letting each case inherit whatever the machine happens to use;
        // language detection itself is tested by constructing Locale values explicitly.
        systemProperty("user.language", "zh")
        systemProperty("user.country", "CN")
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
