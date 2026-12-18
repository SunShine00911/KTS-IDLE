import java.time.Duration

plugins {
    alias(libs.plugins.kotlin.jvm)
}

dependencies {
    implementation(libs.kotlin.stdlib)
    implementation(libs.kotlin.reflect)
    implementation(libs.kotlin.script.runtime)
    implementation(libs.kotlin.compiler.embeddable)
    implementation(libs.kotlin.scripting.common)
    implementation(libs.kotlin.scripting.jvm)
    implementation(libs.kotlin.scripting.jvm.host)
    implementation(libs.kotlin.scripting.compiler.embeddable)
    implementation(libs.kotlin.main.kts)
    // Windows-only Job Object binding (ticket 12). Loaded reflectively by JobObject, so a
    // bundle that somehow lost the jar degrades to the two existing defenses instead of
    // failing to start.
    implementation(libs.jna)

    testImplementation(libs.junit.jupiter)
    // Supplies a junit-platform-launcher aligned with the engine version.
    testRuntimeOnly(kotlin("test"))
}

/**
 * ADR-0035: `test` still runs *everything* — a default task that silently skips the cases
 * covering the process boundary would be a worse trade than a slow build. What is new is
 * [fastTest], the same suite minus `@Tag("process")` and `@Tag("network")` cases, for the
 * inner loop.
 *
 * The split exists because of one measured number: 36 cases in one class each paid a ~4.3 s
 * cold start of a real child JVM — 310 s of this module's 444 s, and half of that was nothing
 * but the starts. Nothing about a one-line edit needs to know whether a child JVM closes
 * cleanly.
 */
val testSourceSet = sourceSets["test"]

tasks.test {
    // No tag filter on purpose (ADR-0035): `build` → `check` → `test` is the gate (ADR-0028),
    // and the gate has to reach both halves.
    useJUnitPlatform()
    // The task budget belongs to the whole suite, not to one case: a box running at half speed
    // still passes, while a deadlock — a modal dialog blocking the event thread was the real
    // one — cannot hang the build.
    timeout.set(Duration.ofMinutes(15))
    // A single hung test must name itself instead of eating the whole task budget. Running
    // each case on its own thread is what makes the timeout interruptible; 3 min is ~5x the
    // slowest measured case (33s, repeated open/close of execution processes).
    systemProperty("junit.jupiter.execution.timeout.default", "3m")
}

val fastTest = tasks.register<Test>("fastTest") {
    group = "verification"
    description = "The suite without the process-tagged and network-tagged cases (ADR-0035)."
    // A Test task registered by hand gets none of `test`'s wiring automatically; taking the
    // classes and classpath from the source set is what keeps a duplicated list from drifting.
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    useJUnitPlatform { excludeTags("process", "network") }
    timeout.set(Duration.ofMinutes(5))
    systemProperty("junit.jupiter.execution.timeout.default", "3m")
}

// Ticket 01 CLI demo entry point: ./gradlew :core:runScript --args=<script.kts>
tasks.register<JavaExec>("runScript") {
    group = "application"
    description = "Execute a .kts file through the core scripting host."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("ktsidle.core.cli.MainKt")
}
