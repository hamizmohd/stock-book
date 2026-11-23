// Business rules and models that compile and test without Android (work brief 2, A9): records, Paise and Qty,
// AccessPolicy, Totals, HybridClock and the sync merge rules. The app depends on it; it depends on nothing of the app.
plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlinx.kover")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    // Android has org.json built in; plain JVM code and tests need the library (the same one the app's tests use).
    compileOnly("org.json:json:20260814")
    testImplementation("org.json:json:20260814")
    testImplementation("junit:junit:4.13.2")
}

// Coverage: an "all" variant with the same name as the app's, so the app's koverVerifyAll and koverHtmlReportAll
// count both modules.
kover {
    currentProject {
        createVariant("all") {
            add("jvm")
        }
    }
}
