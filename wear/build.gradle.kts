plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

// Like every module here: never "app", builds into out/wear (the local APK watcher, settings.gradle.kts).
layout.buildDirectory.set(rootProject.layout.projectDirectory.dir("out/wear"))

/*
 * The watch app for one-tap (included only with -Pnext, settings.gradle.kts). The Wearable Data Layer connects
 * ONLY apps with the same application id AND the same signing key, so: the id is EXACTLY the v2 phone app's
 * (parent's id + ".next"), and release is signed with the local debug key, like parent's release build.
 */
android {
    namespace = "com.fire17.parentcontrol.wear"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.fire17.parentcontrol.parent.next"
        minSdk = 30
        targetSdk = 35
        versionName = "0.4.0-next"
        versionCode = 4
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    packaging { resources { excludes += setOf("/META-INF/{AL2.0,LGPL2.1}") } }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    lint { checkReleaseBuilds = false }
}

dependencies {
    // Data Layer: MessageClient (the tap), DataClient (buttons / mode / switch from the phone), NodeClient.
    implementation("com.google.android.gms:play-services-wearable:20.0.1")
    // Compose for Wear OS 1.5.6: the newest that builds with compileSdk 35 (1.7.x needs compileSdk 37, AGP 9.1).
    val composeBom = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(composeBom)
    implementation("androidx.wear.compose:compose-material:1.5.6")
    implementation("androidx.wear.compose:compose-foundation:1.5.6")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // Tile: tiles 1.5.0 + protolayout 1.3.0 (minCompileSdk 34); the tile's future via concurrent-futures (no guava).
    implementation("androidx.wear.tiles:tiles:1.5.0")
    implementation("androidx.wear.protolayout:protolayout:1.3.0")
    implementation("androidx.wear.protolayout:protolayout-expression:1.3.0")
    implementation("androidx.concurrent:concurrent-futures:1.1.0")
    // The pure parts (Wire, TilePick, ScreenPlan) are tested on the JVM.
    testImplementation("junit:junit:4.13.2")
    // Pictures of the watch screen (WatchShotsTest, only with -Pwatchshots): Robolectric native graphics. TEST CLASSPATH
    // ONLY: nothing of it enters the watch APK (its manifest, permissions and components are unchanged).
    testImplementation("org.robolectric:robolectric:4.17")
}

android {
    // WatchShotsTest needs the merged resources (Hebrew strings, the round qualifier). Unit tests only; no APK change.
    testOptions { unitTests { isIncludeAndroidResources = true } }
}

// ---- watch pictures: -Pwatchshots (CI's picture step). Without it the class is skipped, so the normal test run is unchanged.
val watchShots = providers.gradleProperty("watchshots").isPresent
tasks.withType<Test>().configureEach {
    if (watchShots) {
        systemProperty("pc.watchshots", "true")
        systemProperty("pc.watchshots.dir", layout.buildDirectory.dir("watch-shots").get().asFile.absolutePath)
        maxHeapSize = "2g"
        outputs.upToDateWhen { false }
        testLogging { events("passed", "skipped", "failed"); showStandardStreams = true }
    } else {
        filter { excludeTestsMatching("*WatchShotsTest") }
    }
}
