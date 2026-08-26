// Root build file. Plugins are declared here without applying them so that the
// version catalog resolves a single version for every module.
//
// Note: there is deliberately no `org.jetbrains.kotlin.android` plugin. AGP 9
// ships built-in Kotlin support and applying the old plugin is a hard error.
// See CLAUDE.md and https://developer.android.com/build/migrate-to-built-in-kotlin
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.compiler) apply false
}
