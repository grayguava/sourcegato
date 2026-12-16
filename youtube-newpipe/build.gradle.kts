plugins {
    id("java-library")
    id("maven-publish")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

/*
 * NewPipeExtractor with its `org.schabi.newpipe.extractor.utils.Utils`
 * stripped out. The consumer (`:youtube`) carries a patched copy of that one
 * class at the same package path (see the note in that file for why the copy
 * exists), and two definitions of one class cannot both reach dex merging in
 * a release build — D8 rejects the duplicate outright.
 *
 * Published as its own artifact so the stripped jar lands in POMs: a
 * `files(...)` dependency cannot be published, and JitPack consumers would
 * otherwise resolve the unstripped upstream jar and hit the duplicate.
 *
 * The artifact is resolved on its own and non-transitive purely to re-jar it;
 * NewPipe's transitive dependencies are declared by hand below, since
 * dropping the module drops them too.
 */
val newPipeExtractorRaw: Configuration by configurations.creating {
    isTransitive = false
    isCanBeConsumed = false
}
dependencies {
    newPipeExtractorRaw("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")

    // NewPipeExtractor's own dependencies.
    api("com.github.TeamNewPipe:nanojson:e9d656ddb49a412a5a0a5d5ef20ca7ef09549996")
    api("com.google.code.findbugs:jsr305:3.0.2")
    api("com.google.protobuf:protobuf-javalite:4.36.2")
    api("org.mozilla:rhino:1.8.1")
    api("org.mozilla:rhino-engine:1.8.1")
}

// The stripped jar IS this module's artifact: the standard `jar` task produces
// it, so project consumers (`:youtube`) resolve it on their compile classpath,
// not just when publishing. The publication below uses the same task.
tasks.named<org.gradle.api.tasks.bundling.Jar>("jar") {
    archiveFileName.set("NewPipeExtractor-v0.27.1-noutils.jar")
    destinationDirectory.set(layout.buildDirectory.dir("stripped-libs"))
    // `elements` keeps resolution lazy: the jar is only opened when this task runs,
    // not while Gradle configures the build.
    from(newPipeExtractorRaw.elements.map { jars -> jars.map { zipTree(it.asFile) } }) {
        exclude("org/schabi/newpipe/extractor/utils/Utils.class")
        exclude("org/schabi/newpipe/extractor/utils/Utils\$*.class")
    }
}

publishing {
    publications {
        create<MavenPublication>("release") {
            groupId = "com.github.grayguava.sourcegato"
            artifactId = "youtube-newpipe"
            version = project.version.toString()
            artifact(tasks.named("jar").get())
            // The bare-artifact publication does not pick up the configuration's
            // api deps as POM dependencies, so they are declared here.
            pom.withXml {
                asNode().appendNode("dependencies").apply {
                    fun dep(group: String, name: String, version: String) {
                        appendNode("dependency").apply {
                            appendNode("groupId", group)
                            appendNode("artifactId", name)
                            appendNode("version", version)
                            appendNode("scope", "compile")
                        }
                    }
                    dep("com.github.TeamNewPipe", "nanojson", "e9d656ddb49a412a5a0a5d5ef20ca7ef09549996")
                    dep("com.google.code.findbugs", "jsr305", "3.0.2")
                    dep("com.google.protobuf", "protobuf-javalite", "4.36.2")
                    dep("org.mozilla", "rhino", "1.8.1")
                    dep("org.mozilla", "rhino-engine", "1.8.1")
                }
            }
        }
    }
}
