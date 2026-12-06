pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "shomer-settings"

// nine-core (vendored, GPL-3.0-or-later): the Nine suite's shared UI pieces.
include(":core")
project(":core").projectDir = file("nine-core/core")

include(":app")
