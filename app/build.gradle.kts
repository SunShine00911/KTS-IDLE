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
    systemProperty("junit.jupiter.execution.timeout.default", "3m")
    systemProperty("junit.jupiter.execution.timeout.thread.mode.default", "separate_thread")
}
