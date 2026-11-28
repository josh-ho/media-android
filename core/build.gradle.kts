plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Bytecode for Java 17, which Android understands; any JDK 17+ can build it.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // 5.5+ requires compileSdk 37, which needs AGP 9; keep in step with the app.
    api("com.squareup.okhttp3:okhttp:5.4.0")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    // The live-server test runs only when these are set (see ServerIntegrationTest).
    listOf("PHOTOPI_TEST_HOST", "PHOTOPI_TEST_PORT", "PHOTOPI_TEST_P12", "PHOTOPI_TEST_P12_PASSWORD", "PHOTOPI_TEST_ROGUE_P12")
        .forEach { name -> System.getenv(name)?.let { environment(name, it) } }
    testLogging { events("passed", "skipped", "failed"); showStandardStreams = false; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
