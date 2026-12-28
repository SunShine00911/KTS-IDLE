pluginManagement {
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        maven { url = uri("https://maven.aliyun.com/repository/public/") }
        // ADR-0074: Aliyun stays first; official repositories are the fallback, not forbidden.
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/public/") }
        // ADR-0074: fallback when the mirror does not serve an artifact.
        mavenCentral()
    }
}

rootProject.name = "kts-idle"

include(":core")
include(":app")
include(":distribution")
