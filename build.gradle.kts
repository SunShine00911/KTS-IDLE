import org.gradle.api.plugins.JavaPluginExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    alias(libs.plugins.kotlin.jvm) apply false
}

allprojects {
    group = "ktsidle"
    version = "0.1.0-SNAPSHOT"
}

// ADR-0009: the baseline is JDK 21. Gradle runs on the locally available JDK 22,
// so pin both Java and Kotlin bytecode to 21 instead of relying on the launcher JVM.
// Configured once here so every JVM module stays consistent.
subprojects {
    plugins.withId("java") {
        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.VERSION_21
            targetCompatibility = JavaVersion.VERSION_21
        }
    }
    plugins.withId("org.jetbrains.kotlin.jvm") {
        extensions.configure<KotlinJvmProjectExtension> {
            compilerOptions {
                jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
            }
        }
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
