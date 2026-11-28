// Plugins are loaded once, here, so the Kotlin and Android plugins share a
// class loader (applying them separately per module is unsupported).
buildscript {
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
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.3.21")
        classpath("org.jetbrains.kotlin:kotlin-serialization:2.4.21")
        classpath("org.jetbrains.kotlin:compose-compiler-gradle-plugin:2.3.21")
        if (System.getenv("PHOTOPI_CORE_ONLY") == null) {
            classpath("com.android.tools.build:gradle:8.13.2")
        }
    }
}
