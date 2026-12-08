plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 9 has built-in Kotlin; this plugin also pins the Kotlin version it uses
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21" apply false
}
