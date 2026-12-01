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
    mainClass.set("ktsidle.app.MainKt")
}

tasks.test {
    useJUnitPlatform()
}
