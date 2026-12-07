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
        // Firefox's engine (GeckoView), application-services and Glean, which Firefox for Android (the Browser) uses,
        // are published only here.
        maven("https://maven.mozilla.org/maven2/") {
            content { includeGroupAndSubgroups("org.mozilla") }
        }
    }
}

rootProject.name = "Bellatrix-Kotlin"
include(":app")
include(":owl")

// Firefox for Android (Fenix) and android-components, Mozilla's code, built here as a library of the app. Its own
// settings are Mozilla's; the app gets it as "org.mozilla.fenix:fenix-app".
includeBuild("firefox/mobile/android/fenix") {
    dependencySubstitution {
        substitute(module("org.mozilla.fenix:fenix-app")).using(project(":app"))
    }
}
