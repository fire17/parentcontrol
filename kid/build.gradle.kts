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

// DESIGN D2: this module is not named app AND builds into out/kid, so no output can ever
// match a local tool's app/build/outputs/apk/release/*.apk pattern.
layout.buildDirectory.set(rootProject.layout.projectDirectory.dir("out/kid"))

android {
    namespace = "com.fire17.parentcontrol.kid"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.fire17.parentcontrol.kid"
        minSdk = 29
        targetSdk = 35
        versionName = "0.9.7"
        versionCode = 26
        // Same as a sibling app: arm64 only (the Mac's emulator images are arm64).
        ndk { abiFilters += "arm64-v8a" }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    packaging {
        // Native libraries stored compressed inside the APK (smaller file; Android unpacks on install).
        jniLibs { useLegacyPackaging = true }
        resources {
            excludes += setOf("/META-INF/{AL2.0,LGPL2.1}")
            // iroh-ffi ships JNA desktop binaries inside the AAR that Android never loads.
            excludes += setOf(
                "/win32-x86-64/**", "/win32-x86/**",
                "/darwin-aarch64/**", "/darwin-x86-64/**", "/darwin/**",
                "/linux-x86-64/**", "/linux-aarch64/**", "/linux-arm/**",
            )
        }
    }

    // 0.2.0 (owner asked for a small APK): "release" here is a compressed, non-debuggable build
    // signed with the same local debug key, so it installs over 0.1.0. Code shrinking is opt-in
    // (-Pshrink) and NOT used for what is sent: this app is the child's home screen, and a shrunk
    // build has never run on a device.
    // -Pshrink (2026-12-03, trial "small" build): R8 code + resource shrinking, only en/he strings, and
    // the version name gets "-small". Same id and key, so it installs over the normal build. Without
    // -Pshrink nothing below changes.
    val shrink = providers.gradleProperty("shrink").isPresent
    if (shrink) {
        // Hebrew is the app's default (values/); English is values-en. Library translations of other
        // languages are dropped. Android's Hebrew is "iw" on older resource sets, so both are listed.
        androidResources { localeFilters += setOf("en", "he", "iw") }
    }
    buildTypes {
        getByName("release") {
            isMinifyEnabled = shrink
            isShrinkResources = shrink
            if (shrink) versionNameSuffix = "-small"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "../parent/proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
        // The same app plus the device-owner declaration (src/owner). Same id and key, so the two
        // builds install over each other. Before going from this one back to the ordinary one, the
        // device-owner status must be given up in the app first.
        create("owner") {
            initWith(getByName("release"))
            versionNameSuffix = if (shrink) "-owner-small" else "-owner"
            matchingFallbacks += "release"
        }
    }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(project(":core"))
    implementation("computer.iroh:iroh-android:1.1.0")
    // P1b: same version a sibling app uses (already in the local Gradle cache).
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // P1b: pairing QR (pure-JVM encoder; already in the local Gradle cache).
    implementation("com.google.zxing:core:3.5.3")

    val composeBom = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")

    // JVM unit tests of the pure logic in com.fire17.parentcontrol.kid.logic (no Android in them).
    // android.jar's org.json is a stub in unit tests, so the tests use the real artifact (as core does).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
    // Screenshots on the Mac (KidShotsTest, only with -Pshots): Robolectric native graphics, all cached (as parent).
    testImplementation("org.robolectric:robolectric:4.17")
}

android {
    // KidShotsTest needs the merged resources (Hebrew strings, supportsRtl). Unit tests only; no APK change.
    testOptions { unitTests { isIncludeAndroidResources = true } }
}

// ---- screenshots: ./bin/gb.sh kidshots-N --offline --continue :kid:testDebugUnitTest -Pshots --tests '*ShotsTest*'
// Without -Pshots the class is excluded, so the normal test run stays as it was. Offline only: Robolectric
// reads the android-all jar from ~/.m2 and never fetches.
val shots = providers.gradleProperty("shots").isPresent
tasks.withType<Test>().configureEach {
    if (shots) {
        systemProperty("pc.shots", "true")
        systemProperty("pc.shots.dir", rootProject.layout.projectDirectory.dir("../notes/verify/shots").asFile.absolutePath)
        systemProperty("robolectric.offline", "true")
        systemProperty("robolectric.dependency.dir",
            System.getProperty("user.home") + "/.m2/repository/org/robolectric/android-all-instrumented/15-robolectric-13954326-i7")
        systemProperty("robolectric.pixelCopyRenderMode", "hardware")
        maxHeapSize = "2g"
        outputs.upToDateWhen { false }
    } else {
        filter { excludeTestsMatching("*ShotsTest") }
    }
}

tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        showExceptions = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// ---- kidPermissionsCheck (brief: build fails if the MERGED manifest's permissions differ from
// permissions-baseline.txt, or if it contains a forbidden permission). Runs before every assemble.
abstract class KidPermissionsCheck : DefaultTask() {
    @get:InputFile abstract val mergedManifest: RegularFileProperty
    @get:InputFile abstract val baseline: RegularFileProperty
    @get:Input abstract val applicationId: Property<String>

    @TaskAction
    fun check() {
        val xml = mergedManifest.get().asFile.readText().replace(Regex("<!--[\\s\\S]*?-->"), "")
        val declared = Regex("<uses-permission(?:-sdk-23)?\\b[^>]*?android:name=\"([^\"]+)\"")
            .findAll(xml).map { it.groupValues[1] }.toSortedSet()
        // androidx.core adds <applicationId>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION: a signature
        // permission the app defines for ITSELF (no capability). Listed, not counted.
        val own = declared.filter { it.startsWith(applicationId.get() + ".") }.toSortedSet()
        val counted = (declared - own).toSortedSet()
        val base = baseline.get().asFile.readLines().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }.toSortedSet()
        val forbidden = listOf("BIND_ACCESSIBILITY_SERVICE", "LOCATION", "READ_SMS", "READ_CONTACTS",
            "READ_CALL_LOG", "RECORD_AUDIO", "MEDIA_PROJECTION", "mediaProjection", "AccessibilityService")
            .filter { xml.contains(it) }
        val problems = mutableListOf<String>()
        if (forbidden.isNotEmpty()) problems += "forbidden in merged manifest: $forbidden"
        if (counted != base) problems += "permissions differ from baseline: extra=${counted - base} missing=${base - counted}"
        if (problems.isNotEmpty()) throw GradleException("kidPermissionsCheck: " + problems.joinToString("; "))
        println("kidPermissionsCheck: PASS (${counted.size} permissions == baseline; own-defined ignored: $own)")
    }
}

androidComponents {
    onVariants { variant ->
        val cap = variant.name.replaceFirstChar { it.uppercase() }
        val t = tasks.register<KidPermissionsCheck>("kidPermissionsCheck$cap") {
            mergedManifest.set(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST))
            baseline.set(layout.projectDirectory.file("permissions-baseline.txt"))
            applicationId.set(variant.applicationId)
        }
        tasks.matching { it.name == "assemble$cap" }.configureEach { dependsOn(t) }
    }
}
tasks.register("kidPermissionsCheck") { dependsOn("kidPermissionsCheckDebug") }
