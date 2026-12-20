plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("maven-publish")
}

// OkHttp 5.5's Android artifact requires compileSdk 37, so that is the default.
val artworkCompileSdk = (project.findProperty("sourcegatoCompileSdk") as String?)?.toIntOrNull() ?: 37

android {
    namespace = "com.grayguava.sourcegato.artwork"
    compileSdk = artworkCompileSdk

    defaultConfig {
        minSdk = 26
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = false
    }
    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
    publishing {
        singleVariant("release") {
            withSourcesJar()
        }
    }
}

kotlin {
    explicitApi()
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":api"))
    api(project(":net"))

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.test:core:1.7.0")
}

// Deferred: the "release" software component only exists once AGP has
// registered the single variant, which happens after this script runs.
afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                groupId = "com.github.grayguava.sourcegato"
                artifactId = "artwork"
                version = project.version.toString()
            }
        }
    }
}
