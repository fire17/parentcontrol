plugins {
    id("com.android.application") version "8.9.2" apply false
    id("org.jetbrains.kotlin.android") version "2.3.10" apply false
    id("org.jetbrains.kotlin.jvm") version "2.3.10" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.10" apply false
}
// Belt and braces against the local APK watcher (DESIGN D2): every module builds under out/<module>,
// never <module>/build. Each module also sets this itself.
allprojects {
    layout.buildDirectory.set(rootProject.layout.projectDirectory.dir("out/${project.name}"))
}
