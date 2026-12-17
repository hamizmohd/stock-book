pluginManagement {
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralGoogleCopy" }
        mavenCentral()
        gradlePluginPortal()
    }
}
// Maven Central libraries come first from Google's copy of Maven Central. On 17 Dec 2026 Maven Central refused
// GitHub's test machines ("429 Too Many Requests", for Robolectric's 151 MB Android jar), and Gradle does not try the
// next repository after a refusal. Something the copy doesn't have yet (a version out a few hours) is "not found"
// there, and then Gradle does go on to Maven Central itself. Every file is still checked against
// gradle/verification-metadata.xml, so a copy can't swap in anything different.
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        maven("https://maven-central.storage-download.googleapis.com/maven2/") { name = "MavenCentralGoogleCopy" }
        mavenCentral()
    }
}
rootProject.name = "StockBook"
include(":app")
include(":core")
