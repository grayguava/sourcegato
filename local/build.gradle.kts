plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("maven-publish")
}

// OkHttp 5.5's Android artifact requires compileSdk 37, so that is the default.
// JitPack publishes with -PsourcegatoCompileSdk=36: its image ships the Android
// 37.0 preview platform layout, which AGP 8.10.1 cannot resolve by target name.
// Nothing in this module uses APIs above 36, so the published AAR is unaffected.
val localCompileSdk = (project.findProperty("sourcegatoCompileSdk") as String?)?.toIntOrNull() ?: 37

android {
    namespace = "com.grayguava.sourcegato.local"
    compileSdk = localCompileSdk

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

    testImplementation("junit:junit:4.13.2")
}

// Deferred: the "release" software component only exists once AGP has
// registered the single variant, which happens after this script runs.
afterEvaluate {
    publishing {
        publications {
            create<MavenPublication>("release") {
                from(components["release"])
                groupId = "com.github.grayguava.sourcegato"
                artifactId = "local"
                version = project.version.toString()
            }
        }
    }
}
