pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

rootProject.name = "sourcegato"
include(":api", ":net", ":lyrics", ":songinfo", ":artwork", ":youtube", ":links", ":addons")

// Module sources live under modules/; task paths (:api:test, ...) are unchanged.
project(":api").projectDir = file("modules/api")
project(":net").projectDir = file("modules/net")
project(":lyrics").projectDir = file("modules/lyrics")
project(":songinfo").projectDir = file("modules/songinfo")
project(":artwork").projectDir = file("modules/artwork")
project(":youtube").projectDir = file("modules/youtube")
project(":links").projectDir = file("modules/links")
project(":addons").projectDir = file("modules/addons")
