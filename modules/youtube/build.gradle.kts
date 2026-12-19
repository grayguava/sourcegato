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
        consumerProguardFiles("consumer-rules.pro")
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
 *
 * The stripped jar is bundled into this module's AAR (`jniLibs`-style jar
 * packaging below) rather than published as a dependency, so consumers never
 * resolve the unstripped upstream artifact. NewPipe's own transitives are
 * declared here so they land in the POM.
 *
 * The artifact is resolved on its own and non-transitive purely to re-jar it.
 */
val newPipeExtractorRaw: Configuration by configurations.creating {
    isTransitive = false
    isCanBeConsumed = false
}
dependencies {
    newPipeExtractorRaw("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
}

val newPipeExtractorStripped = tasks.register<org.gradle.api.tasks.bundling.Jar>(
    "stripNewPipeExtractorUtils"
) {
    archiveFileName.set("NewPipeExtractor-v0.27.1-noutils.jar")
    destinationDirectory.set(layout.buildDirectory.dir("stripped-libs"))
    // `elements` keeps resolution lazy: the jar is only opened when this task runs,
    // not while Gradle configures the build.
    from(newPipeExtractorRaw.elements.map { jars -> jars.map { zipTree(it.asFile) } }) {
        exclude("org/schabi/newpipe/extractor/utils/Utils.class")
        exclude("org/schabi/newpipe/extractor/utils/Utils\$*.class")
    }
}

// The stripped jar is a files() dependency: AGP bundles it into the AAR's
// libs/ (so it dexes with the module) and Gradle simply omits files() deps
// from the published POM. Consumers never resolve the upstream artifact.
dependencies {
    api(project(":api"))
    api(project(":net"))

    implementation(files(newPipeExtractorStripped.map { it.archiveFile.get().asFile }))

    // Innertube client. Ktor stays inside this module: no public signature
    // leaks its types, so it is implementation-only, not api.
    implementation("io.ktor:ktor-client-core:3.6.2")
    implementation("io.ktor:ktor-client-okhttp:3.6.2")
    implementation("io.ktor:ktor-client-content-negotiation:3.6.2")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.6.2")

    implementation("androidx.core:core-ktx:1.18.0")

    // InnerTubeX: a second stream extractor (client catalog, cipher tiers, PoTokens).
    implementation("com.github.MetrolistGroup.innertubex:innertubex-android:v0.13.2")

    // NewPipeExtractor's own dependencies (declared by hand since the raw
    // artifact is resolved non-transitive purely to re-jar it).
    implementation("com.github.TeamNewPipe:nanojson:e9d656ddb49a412a5a0a5d5ef20ca7ef09549996")
    implementation("com.google.code.findbugs:jsr305:3.0.2")
    implementation("com.google.protobuf:protobuf-javalite:4.36.2")
    implementation("org.mozilla:rhino:1.8.1")
    implementation("org.mozilla:rhino-engine:1.8.1")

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
