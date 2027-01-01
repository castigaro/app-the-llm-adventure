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

rootProject.name = "TheLlmAdventure"
include(":app")

// Shared library of the AppSonar apps (base theme, AI settings,
// update detection). It sits as a sibling repo next to this repository and is included here as a
// module.
include(":common")
project(":common").projectDir = file("../android-apps-common/android")
