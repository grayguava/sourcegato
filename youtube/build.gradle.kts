plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("maven-publish")
}

// OkHttp 5.5's Android artifact requires compileSdk 37, so that is the default.
// JitPack publishes with -PsourcegatoCompileSdk=36: its image ships the Android
// 37.0 preview platform layout, which AGP 8.10.1 cannot resolve by target name.
// Nothing in this module uses APIs above 36, so the published AAR is unaffected.
val youtubeCompileSdk = (project.findProperty("sourcegatoCompileSdk") as String?)?.toIntOrNull() ?: 37

android {
    namespace = "com.grayguava.sourcegato.youtube"
    compileSdk = youtubeCompileSdk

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

/*
 * NewPipeExtractor ships its own org.schabi.newpipe.extractor.utils.Utils, and
 * src/main/java carries a patched copy at the same package path (see that
 * file for why). A release build merges every input into one dex set, where
 * D8 rejects the duplicate type outright, so the library's copy is stripped
 * from its jar before it reaches dexing, leaving exactly one definition.
 * The stripped jar is the `:youtube-newpipe` module's published artifact;
 * this module depends on it normally so it lands in the POM.
 */

dependencies {
    api(project(":api"))
    api(project(":net"))

    // Innertube client. Ktor stays inside this module: consumers never see it.
    api("io.ktor:ktor-client-core:3.6.2")
    api("io.ktor:ktor-client-okhttp:3.6.2")
    api("io.ktor:ktor-client-content-negotiation:3.6.2")
    api("io.ktor:ktor-serialization-kotlinx-json:3.6.2")

    implementation("androidx.core:core-ktx:1.18.0")

    // InnerTubeX: a second stream extractor (client catalog, cipher tiers, PoTokens).
    implementation("com.github.MetrolistGroup.innertubex:innertubex-android:v0.13.2")

    // Stream resolution: NewPipe solves YouTube's signature + `n` throttling.
    // The stripped artifact (and NewPipe's own transitives) come via here.
    implementation(project(":youtube-newpipe"))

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
                artifactId = "youtube"
                version = project.version.toString()
            }
        }
    }
}
