import java.time.Duration

plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlin.stdlib)

    testImplementation(libs.junit.jupiter)
    // Supplies a junit-platform-launcher aligned with the engine version.
    testRuntimeOnly(kotlin("test"))
}

application {
    // Declared once in gradle.properties so launchers, self-check and this module agree.
    mainClass.set(providers.gradleProperty("ktsidle.mainClass").getOrElse("ktsidle.app.MainKt"))
}

tasks.test {
    useJUnitPlatform()
    // 49s measured on an idle machine, but AcceptanceTest carries a 180s per-step wait
    // constant, so the task budget has to clear that with room to spare.
    timeout.set(Duration.ofMinutes(6))
    // The acceptance scenario drives five scripts end to end and carries its own 180s
    // per-step wait, so a 3m cap would kill a slow-but-working run before it could explain
    // itself. Ordinary cases finish in well under a second.
    systemProperty("junit.jupiter.execution.timeout.default", "5m")
    systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "separate_thread")
}
