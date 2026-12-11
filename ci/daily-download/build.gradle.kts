// Daily check (GitHub Actions › Daily download check): does YouTube still answer the way the Android app reads it?
// Uses the same NewPipeExtractor as the app (read from android/app/build.gradle), or -PnewpipeVersion=vX to try another.
plugins {
    kotlin("jvm") version "2.2.20"
    application
}

val appGradle = file("../../android/app/build.gradle").readText()
val fromApp = Regex("NewPipeExtractor:([^'\"]+)").find(appGradle)?.groupValues?.get(1) ?: error("NewPipeExtractor not found in the app")
val newpipe = (findProperty("newpipeVersion") as String?)?.takeIf { it.isNotBlank() } ?: fromApp

dependencies {
    implementation("com.github.TeamNewPipe:NewPipeExtractor:$newpipe")
    implementation("com.squareup.okhttp3:okhttp:5.3.2")
}

// Any Java 17 or newer (the workflow sets up 17).
application { mainClass.set("CheckKt") }
