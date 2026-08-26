import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Pure-Kotlin JVM module. It must never depend on the Android SDK: keeping the
// scheduler and the config model here is what makes them unit-testable on a
// plain JVM (and testable in this repo without an Android SDK installed at all).
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        // Matches java{} above; a mismatch makes Gradle fail the build.
        jvmTarget.set(JvmTarget.JVM_17)
        allWarningsAsErrors.set(true)
    }
}

dependencies {
    // `api` so :app gets the serialization runtime transitively and does not
    // need the serialization compiler plugin itself.
    api(libs.kotlinx.serialization.json)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.junit)
}

tasks.withType<Test>().configureEach {
    useJUnit()
    testLogging { showStandardStreams = false }
}
