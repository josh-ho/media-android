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
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "PhotoPi"

// :core is plain Kotlin (networking, TLS pinning, setup codes, upload ledger)
// and builds without the Android SDK. Set PHOTOPI_CORE_ONLY=1 to build and
// test just that part, e.g. on a machine without the SDK.
include(":core")
if (System.getenv("PHOTOPI_CORE_ONLY") == null) {
    include(":app")
}
