plugins {
    id("com.android.library") version "8.10.1" apply false
    id("org.jetbrains.kotlin.android") version "2.4.10" apply false
    id("org.jetbrains.kotlin.jvm") version "2.4.10" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.4.10" apply false
}

// One master version for every module. Bump this file and tag the same
// number; a fix in any source ships as a new tag for all artifacts.
val sourcegatoVersion = rootProject.file("version").readText().trim()

subprojects {
    group = "com.github.grayguava.sourcegato"
    version = sourcegatoVersion
}
