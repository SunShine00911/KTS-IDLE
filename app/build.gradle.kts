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

/**
 * ADR-0036: the About box has to say which version this copy is, and the version lives in
 * one place — the root `version`. Writing it into the manifest keeps `About.version` from
 * being a second copy that drifts on release day; running from classes (tests, an IDE) has
 * no manifest, and `About` reports "开发构建" there.
 */
tasks.jar {
    manifest {
        attributes(
            "Implementation-Title" to "KTS IDLE",
            "Implementation-Version" to project.version
        )
    }
}

/**
 * ADR-0035, the same split as `:core` with a smaller payload: `test` runs everything, and
 * [fastTest] drops the `@Tag("process")` cases — [AcceptanceTest] and [SelfTestProcessTest],
 * which drive real execution processes — plus anything tagged `network`. Everything left is
 * panel logic answered in a few seconds.
 */
val testSourceSet = sourceSets["test"]

tasks.test {
    useJUnitPlatform()
    // 49s measured on an idle machine, but the task budget also has to clear the 180s per-step
    // wait constant the acceptance scenario carries, with room to spare.
    timeout.set(Duration.ofMinutes(6))
    // The acceptance scenario drives five scripts end to end and carries its own 180s
    // per-step wait, so a 3m cap would kill a slow-but-working run before it could explain
    // itself. Ordinary cases finish in well under a second.
    systemProperty("junit.jupiter.execution.timeout.default", "5m")
}

val fastTest = tasks.register<Test>("fastTest") {
    group = "verification"
    description = "The suite without the CPU-heavy process cases and remote-Maven cases (ADR-0035)."
    testClassesDirs = testSourceSet.output.classesDirs
    classpath = testSourceSet.runtimeClasspath
    useJUnitPlatform { excludeTags("process", "network") }
    timeout.set(Duration.ofMinutes(6))
    systemProperty("junit.jupiter.execution.timeout.default", "5m")
}
