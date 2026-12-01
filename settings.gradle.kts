pluginManagement {
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        maven { url = uri("https://maven.aliyun.com/repository/public/") }
    }
    // The official Gradle Plugin Portal is deliberately excluded: all plugin
    // artifacts must resolve from the configured Aliyun mirrors.
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        maven { url = uri("https://maven.aliyun.com/repository/public/") }
    }
}

rootProject.name = "kts-idle"

include(":core")
include(":app")
include(":distribution")
