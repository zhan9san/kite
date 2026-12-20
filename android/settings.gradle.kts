pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // tailcat-kotlin, built by tools/tailcat/build.sh.
        maven(file("vendor/maven")) {
            content { includeGroup("io.tailcat") }
        }
    }
}

rootProject.name = "kite"
include(":app")
