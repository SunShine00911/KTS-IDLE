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

    testImplementation(libs.junit.jupiter)
    // Supplies a junit-platform-launcher aligned with the engine version.
    testRuntimeOnly(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
}

// Ticket 01 CLI demo entry point: ./gradlew :core:runScript --args=<script.kts>
tasks.register<JavaExec>("runScript") {
    group = "application"
    description = "Execute a .kts file through the core scripting host."
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("ktsidle.core.cli.MainKt")
}
