plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

dependencies {
    implementation(project(":core"))
    implementation(libs.kotlin.stdlib)
}

application {
    mainClass.set("ktsidle.app.MainKt")
}
