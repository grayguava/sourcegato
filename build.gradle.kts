plugins {
    id("com.android.library") version "9.5.3" apply false
    id("org.jetbrains.kotlin.android") version "2.5.0" apply false
    id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false
    id("org.jetbrains.kotlin.plugin.serialization") version "2.5.0" apply false
}

// One master version for every module. Bump this file and tag the same
// number; a fix in any source ships as a new tag for all artifacts.
val sourcegatoVersion = rootProject.file("version").readText().trim()

subprojects {
    group = "com.github.grayguava.sourcegato"
    version = sourcegatoVersion
}
