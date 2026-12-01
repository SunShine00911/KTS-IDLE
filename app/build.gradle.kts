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
}
