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

tasks.test {
    useJUnitPlatform()
    // 6m27s–6m40s measured on an idle machine across two runs (30 of 90 cases spawn a child
    // JVM). 15 min is ~2.3x, so a box running at half speed still passes while a deadlock —
    // a modal dialog blocking the event thread was the real one — cannot hang the build.
    timeout.set(Duration.ofMinutes(15))
    // A single hung test must name itself instead of eating the whole task budget. Running
    // each case on its own thread is what makes the timeout interruptible; 3 min is ~5x the
    // slowest measured case (33s, repeated open/close of execution processes).
    systemProperty("junit.jupiter.execution.timeout.default", "3m")
    systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "separate_thread")
}

// Ticket 01 CLI demo entry point: ./gradlew :core:runScript --args=<script.kts>
tasks.register<JavaExec>("runScript") {
    group = "application"
    description = "Execute a .kts file through the core scripting host."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("ktsidle.core.cli.MainKt")
}
