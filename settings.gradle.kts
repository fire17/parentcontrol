pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "parentcontrol"
// Modules are core / kid / parent — NEVER "app": a local tool on the build machine picks up any
// app/build/outputs/apk/release/*.apk it finds and sends it on, and these must never go out that way.
include(":core", ":kid", ":parent")
// The watch app (one-tap) exists only with -Pnext: it talks to the v2 phone app (id ".next") alone.
// Without -Pnext the project set is exactly as before. Never named "app" (the local APK watcher, above).
if (startParameter.projectProperties.containsKey("next")) include(":wear")
