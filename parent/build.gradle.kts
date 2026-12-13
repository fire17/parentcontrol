import java.util.zip.ZipFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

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

// DESIGN D2: this module is not named app AND builds into out/parent, so no output can ever
// match a local tool's app/build/outputs/apk/release/*.apk pattern.
layout.buildDirectory.set(rootProject.layout.projectDirectory.dir("out/parent"))

android {
    namespace = "com.fire17.parentcontrol.parent"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.fire17.parentcontrol.parent"
        minSdk = 29
        targetSdk = 35
        versionName = "0.9.5"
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

    // Debug builds only in P1a: the default debug keystore signs them. No release signing config.
    // 0.1.2 (owner asked for a small APK): the "release" type here is only a compressed,
    // non-debuggable build. Same local debug key as before, so it installs over the earlier
    // versions. No code shrinking: iroh's native bridge (JNA) ships no keep rules, and a shrunk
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
    // -Pnext (parent v2, PARENT-V2-DESIGN §9.4 (a)): a second app beside the current one, id ".next", version
    // "-next", its own icon, label and window theme (src/next: a manifest overlay + resources, incl. the bool
    // v2_next the root reads). Without -Pnext nothing below changes and src/next is not used.
    // The label comes from a placeholder (main manifest): v2_app_name with -Pnext, else app_name exactly as before.
    // The root switch is the resource bool v2_next (false in src/main, true in src/next/res); MainActivity reads it.
    val next = providers.gradleProperty("next").isPresent
    val bundleKid = providers.gradleProperty("bundleKid").orNull
    val bundleWatch = providers.gradleProperty("bundleWatch").orNull
    defaultConfig.manifestPlaceholders["appLabel"] = if (next) "@string/v2_app_name" else "@string/app_name"
    // The build's short commit id, shown on the watch page so trials can be told apart (-PbuildId=<hash>; CI passes it).
    // Only a resource string: no BuildConfig, nothing else changes; "dev" when not given. -Pnext only uses it.
    val buildId = providers.gradleProperty("buildId").orNull?.takeIf { Regex("[0-9a-f]{7,12}").matches(it) } ?: "dev"
    defaultConfig.resValue("string", "wi_build_id", buildId)
    if (next) {
        defaultConfig.applicationIdSuffix = ".next"
        defaultConfig.versionNameSuffix = "-next"
        for (bt in listOf("debug", "release")) sourceSets.getByName(bt) {
            manifest.srcFile("src/next/AndroidManifest.xml")
            res.srcDir("src/next/res")
        }
    }
    // Code started with the process (NextHooks.start, called once from ParentApp.onCreate): -Pnext compiles
    // src/next/java (the watch link, which alone uses Play services Wearable); the old build compiles
    // src/classic/java, whose NextHooks does nothing. Exactly one of the two is ever on the classpath.
    sourceSets.getByName("main").java.srcDir(if (next) "src/next/java" else "src/classic/java")
    // Tests of -Pnext-only code (the vendored SPAKE2 under src/next/java/.../adb/spake2, the loop-back pairing): only
    // compiled with -Pnext, where that code exists. The CI test job runs the unit tests both without and with -Pnext.
    if (next) sourceSets.getByName("test").java.srcDir("src/testNext/java")
    // -PbundleKid=<path to a kid APK> (parent v2, PARENT-V2-DESIGN §4.6): the install page's file. Copied into this
    // build's generated assets as kid.apk (stored uncompressed) + a one-line kid.version taken from the file name
    // (parentcontrol-kid-<version>.apk), or from -PbundleKidVersion. Only with -Pnext; never an "owner" build. The kid
    // app is NOT built here. Without the property nothing is carried.
    if (bundleKid != null) {
        if (!next) throw GradleException("-PbundleKid needs -Pnext (only the v2 install page uses it)")
        androidResources { noCompress += "apk" }
    }
    // -PbundleWatch=<path to the watch APK> (b-watchinstall): the watch app carried inside the v2 parent app, which
    // installs it on the paired watch itself (WatchPage, "Install on the watch"). Copied into the generated assets as
    // watch.apk (stored uncompressed) + watch.version (two lines: version name, version code), both read FROM THE FILE.
    // Refused unless its package is exactly this app's ".next" id and it declares android.hardware.type.watch. Only
    // with -Pnext. Without the property nothing is carried and the install section says so.
    if (bundleWatch != null) {
        if (!next) throw GradleException("-PbundleWatch needs -Pnext (only the v2 app installs the watch app)")
        androidResources { noCompress += "apk" }
    }
    buildTypes {
        getByName("release") {
            // Code shrinking only when asked for (-Pshrink): a shrunk build has never run on a device.
            isMinifyEnabled = shrink
            isShrinkResources = shrink
            if (shrink) versionNameSuffix = "-small"
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    // Store the native libraries compressed inside the APK (smaller file; Android unpacks them on install).
    packaging { jniLibs { useLegacyPackaging = true } }
    lint { checkReleaseBuilds = false }
}

dependencies {
    implementation(project(":core"))
    implementation("computer.iroh:iroh-android:1.1.0")

    val composeBom = platform("androidx.compose:compose-bom:2025.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    // Same version a sibling app builds with (already cached): coroutines/Flow for the controller.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    // -Pnext only: the watch link (Wearable Data Layer, src/next/java). Adds no <uses-permission> (checked in
    // the AAR manifests of 20.0.1 and its base/basement/tasks); parentPermissionsCheck still guards it.
    if (providers.gradleProperty("next").isPresent) implementation("com.google.android.gms:play-services-wearable:20.0.1")

    // JVM unit tests (logic + controller against core's real KidSession). android.jar stubs org.json,
    // so tests get the real artifact (same version core tests use; cached).
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013")
    // Screenshots on the Mac (ShotsTest, only with -Pshots): Robolectric native graphics, all cached.
    testImplementation("org.robolectric:robolectric:4.17")
}

android {
    // ShotsTest needs the merged resources (Hebrew strings, supportsRtl). Unit tests only; no APK change.
    testOptions { unitTests { isIncludeAndroidResources = true } }
}

// ---- screenshots: ./bin/gb.sh shots-N --offline --continue :parent:testDebugUnitTest -Pshots --tests '*ShotsTest*'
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

// ---- parentPermissionsCheck (brief: the build fails if the MERGED manifest's permissions differ
// from permissions-baseline.txt). Same shape as the kid lane's kidPermissionsCheck. Runs before
// every assemble; also `./gradlew --no-daemon :parent:parentPermissionsCheck`.
abstract class ParentPermissionsCheck : DefaultTask() {
    @get:InputFile abstract val mergedManifest: RegularFileProperty
    @get:InputFile abstract val baseline: RegularFileProperty
    @get:Input abstract val applicationId: Property<String>
    // -Pnext only: permissions-next-extra.txt (the Genie link's three). Unset without -Pnext: exactly the baseline.
    @get:Optional @get:InputFile abstract val extraNext: RegularFileProperty

    @TaskAction
    fun check() {
        val xml = mergedManifest.get().asFile.readText().replace(Regex("<!--[\\s\\S]*?-->"), "")
        val declared = Regex("<uses-permission(?:-sdk-23)?\\b[^>]*?android:name=\"([^\"]+)\"")
            .findAll(xml).map { it.groupValues[1] }.toSortedSet()
        // androidx.core may add <applicationId>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION: a signature
        // permission the app defines for ITSELF (no capability). Listed, not counted.
        val own = declared.filter { it.startsWith(applicationId.get() + ".") }.toSortedSet()
        val counted = (declared - own).toSortedSet()
        fun list(f: java.io.File) = f.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        val extra = if (extraNext.isPresent) list(extraNext.get().asFile) else emptyList()
        val base = (list(baseline.get().asFile) + extra).toSortedSet()
        // Privacy (DESIGN D7 + brief): the parent app never reads location, contacts, SMS, calls, audio.
        val forbidden = listOf("LOCATION", "READ_SMS", "READ_CONTACTS", "READ_CALL_LOG", "RECORD_AUDIO",
            "READ_PHONE", "QUERY_ALL_PACKAGES", "BIND_ACCESSIBILITY_SERVICE", "READ_EXTERNAL_STORAGE",
            "READ_MEDIA").filter { f -> counted.any { it.contains(f) } }
        val problems = mutableListOf<String>()
        if (forbidden.isNotEmpty()) problems += "forbidden in merged manifest: $forbidden"
        if (counted != base) problems += "permissions differ from baseline: extra=${counted - base} missing=${base - counted}"
        if (problems.isNotEmpty()) throw GradleException("parentPermissionsCheck: " + problems.joinToString("; "))
        println("parentPermissionsCheck: PASS (${counted.size} permissions == baseline${if (extra.isEmpty()) "" else " + next extra $extra"}; own-defined ignored: $own)")
    }
}

androidComponents {
    onVariants { variant ->
        val cap = variant.name.replaceFirstChar { it.uppercase() }
        val t = tasks.register<ParentPermissionsCheck>("parentPermissionsCheck$cap") {
            mergedManifest.set(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST))
            baseline.set(layout.projectDirectory.file("permissions-baseline.txt"))
            applicationId.set(variant.applicationId)
            if (providers.gradleProperty("next").isPresent) extraNext.set(layout.projectDirectory.file("permissions-next-extra.txt"))
        }
        tasks.matching { it.name == "assemble$cap" }.configureEach { dependsOn(t) }
    }
}
tasks.register("parentPermissionsCheck") { dependsOn("parentPermissionsCheckDebug") }

// ---- parentComponentsCheck (OLD build only, i.e. WITHOUT -Pnext): the MERGED manifest's components
// (activity, activity-alias, service, receiver, provider: kind, name, exported) must equal
// components-baseline.txt exactly, one line each; a difference fails the build with the extra / missing lines.
// It proves that what -Pnext adds (one-tap, the watch link, Play services) never reaches the old app.
// Generated from a build WITHOUT -Pnext before NextHooks (b-watch2, 2026-12-03). Not registered under -Pnext
// (v2 legitimately adds components). Runs before every assemble and every unit-test run; also
// `:parent:parentComponentsCheck`.
abstract class ParentComponentsCheck : DefaultTask() {
    @get:InputFile abstract val mergedManifest: RegularFileProperty
    @get:InputFile abstract val baseline: RegularFileProperty

    @TaskAction
    fun check() {
        val xml = mergedManifest.get().asFile.readText().replace(Regex("<!--[\\s\\S]*?-->"), "")
        fun attr(tag: String, a: String) = Regex("android:$a=\"([^\"]*)\"").find(tag)?.groupValues?.get(1) ?: "-"
        val found = Regex("<(activity-alias|activity|service|receiver|provider)\\b[^>]*>").findAll(xml).map { m ->
            "${m.groupValues[1]} ${attr(m.value, "name")} exported=${attr(m.value, "exported")}"
        }.toSortedSet()
        val file = baseline.get().asFile
        val base = file.readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.toSortedSet()
        if (found != base) throw GradleException("parentComponentsCheck (${file.name}): components differ: " +
            "extra=${found - base} missing=${base - found}")
        println("parentComponentsCheck: PASS (${found.size} components == ${file.name})")
    }
}

if (!providers.gradleProperty("next").isPresent) {
    androidComponents {
        onVariants { variant ->
            val cap = variant.name.replaceFirstChar { it.uppercase() }
            val t = tasks.register<ParentComponentsCheck>("parentComponentsCheck$cap") {
                mergedManifest.set(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST))
                baseline.set(layout.projectDirectory.file("components-baseline.txt"))
            }
            tasks.matching { it.name == "assemble$cap" || it.name == "test${cap}UnitTest" }.configureEach { dependsOn(t) }
        }
    }
    tasks.register("parentComponentsCheck") { dependsOn("parentComponentsCheckDebug") }
}

// ---- -PbundleKid: the kid APK as generated assets (kid.apk + kid.version). Copies only; never builds the kid app.
abstract class BundleKidApk : DefaultTask() {
    @get:InputFile abstract val apk: RegularFileProperty
    @get:Input abstract val version: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val v = version.get().trim()
        if (!Regex("[A-Za-z0-9._+-]{1,40}").matches(v)) throw GradleException("bundleKid: unusable version name '$v' (set -PbundleKidVersion)")
        if (v.contains("owner", ignoreCase = true)) throw GradleException("bundleKid: '$v' is an owner build; only the ordinary kid build is carried")
        // The FILE decides too, not only its name: the owner build declares a device admin. Its binary manifest keeps
        // strings in UTF-8 or UTF-16LE, so both are searched. A renamed owner file is refused here.
        val manifest = ZipFile(apk.get().asFile).use { z: ZipFile ->
            val e = z.getEntry("AndroidManifest.xml") ?: throw GradleException("bundleKid: ${apk.get().asFile.name} has no AndroidManifest.xml; not an APK")
            z.getInputStream(e).use { input -> input.readBytes() }
        }
        fun ByteArray.has(needle: ByteArray): Boolean = needle.isNotEmpty() && (0..size - needle.size).any { i -> needle.indices.all { this[i + it] == needle[it] } }
        val found = listOf("BIND_DEVICE_ADMIN", "device_admin").filter { m ->
            manifest.has(m.toByteArray(Charsets.UTF_8)) || manifest.has(m.toByteArray(Charsets.UTF_16LE))
        }
        if (found.isNotEmpty()) throw GradleException("bundleKid: ${apk.get().asFile.name} declares a device admin ($found): that is the owner build; only the ordinary kid build is carried")
        val out = outputDir.get().asFile
        out.deleteRecursively(); out.mkdirs()
        apk.get().asFile.copyTo(File(out, "kid.apk"), overwrite = true)
        File(out, "kid.version").writeText(v + "\n")
        println("bundleKid: carried kid.apk ${apk.get().asFile.length()} bytes, version $v")
    }
}

providers.gradleProperty("bundleKid").orNull?.let { path ->
    val f = file(path)
    if (!f.isFile) throw GradleException("bundleKid: no such file: $path")
    val v = providers.gradleProperty("bundleKidVersion").orNull
        ?: Regex("parentcontrol-kid-(.+)\\.apk").matchEntire(f.name)?.groupValues?.get(1)
        ?: throw GradleException("bundleKid: cannot tell the version from '${f.name}'; set -PbundleKidVersion")
    androidComponents {
        onVariants { variant ->
            val cap = variant.name.replaceFirstChar { it.uppercase() }
            val t = tasks.register<BundleKidApk>("bundleKidApk$cap") {
                apk.set(f)
                version.set(v)
                outputDir.set(layout.buildDirectory.dir("generated/kidApk/${variant.name}"))
            }
            variant.sources.assets?.addGeneratedSourceDirectory(t, BundleKidApk::outputDir)
        }
    }
}

// ---- -PbundleWatch: the watch APK as generated assets (watch.apk + watch.version). Copies only; never builds the watch app.

/** What [ManifestReader.read] finds in a compiled AndroidManifest.xml. */
class BinaryManifest(val pkg: String?, val versionCode: Long?, val versionName: String?, val features: List<String>)

/**
 * A minimal reader of a compiled (binary XML) AndroidManifest.xml: the <manifest> element's package, versionCode and
 * versionName, and the android:name of every <uses-feature> directly under it. Attributes are matched by their
 * android resource id when the file has a resource map, else by name. Anything it does not understand fails the build.
 */
object ManifestReader {
fun read(b: ByteArray): BinaryManifest {
    val bb = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    fun u16(o: Int) = bb.getShort(o).toInt() and 0xffff
    fun u32(o: Int) = bb.getInt(o)
    if (b.size < 8 || u16(0) != 0x0003) throw GradleException("bundleWatch: AndroidManifest.xml is not binary XML")
    var strings: List<String> = emptyList()
    var resIds = IntArray(0)
    var pkg: String? = null
    var versionCode: Long? = null
    var versionName: String? = null
    val features = mutableListOf<String>()
    var depth = 0
    var off = u16(2)
    while (off + 8 <= b.size) {
        val type = u16(off)
        val hsize = u16(off + 2)
        val size = u32(off + 4)
        if (size < 8 || off + size > b.size) throw GradleException("bundleWatch: damaged binary manifest")
        when (type) {
            0x0001 -> { // string pool
                val count = u32(off + 8)
                val utf8 = (u32(off + 16) and 0x100) != 0
                val start = off + u32(off + 20)
                strings = (0 until count).map { i ->
                    var p = start + u32(off + hsize + i * 4)
                    if (utf8) {
                        fun len8(): Int {
                            val x = b[p++].toInt() and 0xff
                            return if (x and 0x80 != 0) ((x and 0x7f) shl 8) or (b[p++].toInt() and 0xff) else x
                        }
                        len8()
                        val n = len8()
                        String(b, p, n, Charsets.UTF_8)
                    } else {
                        var n = u16(p); p += 2
                        if (n and 0x8000 != 0) { n = ((n and 0x7fff) shl 16) or u16(p); p += 2 }
                        String(b, p, n * 2, Charsets.UTF_16LE)
                    }
                }
            }
            0x0180 -> resIds = IntArray((size - hsize) / 4) { u32(off + hsize + it * 4) } // resource map
            0x0102 -> { // start element
                depth++
                val element = strings.getOrNull(u32(off + hsize + 4))
                val attrStart = u16(off + hsize + 8)
                val attrSize = u16(off + hsize + 10)
                val attrCount = u16(off + hsize + 12)
                for (i in 0 until attrCount) {
                    val a = off + hsize + attrStart + i * attrSize
                    val nameIdx = u32(a + 4)
                    val name = strings.getOrNull(nameIdx)
                    val resId = resIds.getOrNull(nameIdx)
                    fun isAttr(id: Int, n: String) = if (resId != null && resId != 0) resId == id else name == n
                    val raw = u32(a + 8)
                    val dataType = b[a + 15].toInt() and 0xff
                    val data = u32(a + 16)
                    val text = if (raw != -1) strings.getOrNull(raw) else if (dataType == 0x03) strings.getOrNull(data) else null
                    if (depth == 1 && element == "manifest") when {
                        name == "package" -> pkg = text
                        isAttr(0x0101021b, "versionCode") && dataType in 0x10..0x11 -> versionCode = data.toLong() and 0xffffffffL
                        isAttr(0x0101021c, "versionName") -> versionName = text
                    }
                    if (depth == 2 && element == "uses-feature" && isAttr(0x01010003, "name")) text?.let { features += it }
                }
            }
            0x0103 -> depth-- // end element
        }
        off += size
    }
    return BinaryManifest(pkg, versionCode, versionName, features)
}
}

abstract class BundleWatchApk : DefaultTask() {
    @get:InputFile abstract val apk: RegularFileProperty
    @get:Input abstract val expectedPackage: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun copy() {
        val f = apk.get().asFile
        val bytes = ZipFile(f).use { z: ZipFile ->
            val e = z.getEntry("AndroidManifest.xml") ?: throw GradleException("bundleWatch: ${f.name} has no AndroidManifest.xml; not an APK")
            z.getInputStream(e).use { input -> input.readBytes() }
        }
        val m = ManifestReader.read(bytes)
        if (m.pkg != expectedPackage.get()) throw GradleException("bundleWatch: ${f.name} is package '${m.pkg}', not '${expectedPackage.get()}'; only this app's own watch app is carried")
        if ("android.hardware.type.watch" !in m.features) throw GradleException("bundleWatch: ${f.name} does not declare android.hardware.type.watch; not a watch app")
        val name = m.versionName?.trim() ?: throw GradleException("bundleWatch: ${f.name} has no versionName")
        if (!Regex("[A-Za-z0-9._+-]{1,40}").matches(name)) throw GradleException("bundleWatch: unusable version name '$name'")
        val code = m.versionCode ?: throw GradleException("bundleWatch: ${f.name} has no versionCode")
        if (code < 1 || code > 2_100_000_000L) throw GradleException("bundleWatch: unusable version code $code")
        val out = outputDir.get().asFile
        out.deleteRecursively(); out.mkdirs()
        f.copyTo(File(out, "watch.apk"), overwrite = true)
        File(out, "watch.version").writeText("$name\n$code\n")
        println("bundleWatch: carried watch.apk ${f.length()} bytes, package ${m.pkg}, version $name (code $code), features ${m.features}")
    }
}

providers.gradleProperty("bundleWatch").orNull?.let { path ->
    val f = file(path)
    if (!f.isFile) throw GradleException("bundleWatch: no such file: $path")
    val expected = "${android.defaultConfig.applicationId}.next"
    androidComponents {
        onVariants { variant ->
            val cap = variant.name.replaceFirstChar { it.uppercase() }
            val t = tasks.register<BundleWatchApk>("bundleWatchApk$cap") {
                apk.set(f)
                expectedPackage.set(expected)
                outputDir.set(layout.buildDirectory.dir("generated/watchApk/${variant.name}"))
            }
            variant.sources.assets?.addGeneratedSourceDirectory(t, BundleWatchApk::outputDir)
        }
    }
}

tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        showExceptions = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
