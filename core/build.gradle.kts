plugins {
    id("org.jetbrains.kotlin.jvm")
}

// DESIGN D2: never <module>/build.
layout.buildDirectory.set(rootProject.layout.projectDirectory.dir("out/core"))

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        explicitApi()
    }
}

dependencies {
    // org.json is part of the Android platform; on Android the kid/parent apps use the
    // platform copy, so core only compiles against it. JVM tests get the real artifact.
    compileOnly("org.json:json:20231013")
    testImplementation("org.json:json:20231013")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-reflect:2.3.10")
}

tasks.test {
    useJUnit()
    testLogging {
        events("failed")
        showExceptions = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
