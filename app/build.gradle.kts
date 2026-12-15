import java.lang.management.ManagementFactory
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlinx.kover")
}

/** SHA-256 of a keystore's certificate, so the app can tell its own builds from changed copies (GenuineApp.kt). */
fun certificateOf(store: File, password: String, alias: String): String {
    val certificate = KeyStore.getInstance(store, password.toCharArray()).getCertificate(alias)
    return MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
        .joinToString("") { "%02x".format(it) }
}

/** This PC's debug key, or "" when it has none yet (a fresh PC or CI before its first debug build). */
fun debugCertificate(debug: com.android.build.api.dsl.ApkSigningConfig): String {
    val store = debug.storeFile ?: File(System.getProperty("user.home"), ".android/debug.keystore")
    if (!store.exists()) return ""
    return runCatching {
        certificateOf(store, debug.storePassword ?: "android", debug.keyAlias ?: "androiddebugkey")
    }.getOrDefault("")
}

android {
    namespace = "com.stockbook.app"
    compileSdk = 37

    defaultConfig {
        // A separate, disposable install for first-run trials on an owner's phone; never shares the live app's data.
        // stockbook.proTrial is the same for the Free / Pro copy (docs/FREE_PRO.md): its own install, Pro only pretended.
        applicationId = when {
            providers.gradleProperty("stockbook.qaTrial").orNull == "true" -> "com.stockbook.app.qatrial"
            providers.gradleProperty("stockbook.proTrial").orNull == "true" -> "com.stockbook.app.freepro"
            else -> "com.stockbook.app"
        }
        minSdk = 26
        targetSdk = 37
        versionCode = 4
        versionName = "3.1"
    }

    // Release signing: create keystore.properties next to settings.gradle.kts (see publish/PUBLISHING.md).
    // It is git-ignored; never share it or the .jks file. Without it, release builds are left unsigned (CI still checks
    // that they build): a release signed with this PC's debug key could never be updated by the real one.
    val keyProps = Properties().apply {
        val f = rootProject.file("keystore.properties")
        if (f.exists()) f.inputStream().use { load(it) }
    }
    signingConfigs {
        if (keyProps.getProperty("storeFile") != null) {
            create("upload") {
                storeFile = rootProject.file(keyProps.getProperty("storeFile"))
                storePassword = keyProps.getProperty("storePassword")
                keyAlias = keyProps.getProperty("keyAlias")
                keyPassword = keyProps.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // Shrinks and obfuscates the release build. Keep rules are in proguard-rules.pro.
            // After changing libraries, install the release build on a phone and try PDF statements,
            // the barcode scanner and printing: shrinking problems only show at run time.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            val upload = signingConfigs.findByName("upload")
            signingConfig = upload
            // The key a genuine copy is signed with (GenuineApp.kt). Without a release key, trial copies are signed by
            // hand with this PC's debug key; once keystore.properties exists, only the release key counts.
            val makerKey = if (upload != null) {
                certificateOf(upload.storeFile!!, upload.storePassword!!, upload.keyAlias!!)
            } else {
                debugCertificate(signingConfigs.getByName("debug"))
            }
            resValue("string", "maker_key", makerKey)
            // Play Console → Test and release → App integrity → App signing key certificate, SHA-256.
            resValue("string", "play_key", keyProps.getProperty("playKeySha256").orEmpty().replace(":", "").lowercase())
            // Stock Book Pro (docs/FREE_PRO.md): the real app buys on Google Play; the trial copies only pretend, with a
            // switch in Settings, so testing never needs a payment. playLicenceKey (Play Console → Monetise → Licensing)
            // lets the app check each purchase's signature.
            val trialCopy = listOf("stockbook.qaTrial", "stockbook.proTrial")
                .any { providers.gradleProperty(it).orNull == "true" }
            resValue("bool", "play_billing", (!trialCopy).toString())
            resValue("string", "play_licence_key", keyProps.getProperty("playLicenceKey").orEmpty())
        }
        debug {
            resValue("string", "maker_key", "any")
            resValue("string", "play_key", "")
            resValue("bool", "play_billing", "false")
            resValue("string", "play_licence_key", "")
        }
        create("benchmark") {
            // A locally installable release-like app with isolated data. It must never replace the owner's app.
            initWith(getByName("release"))
            isDebuggable = false
            applicationIdSuffix = ".perf"
            // -Pstockbook.profileCapture=true: readable names, to record the baseline profile (docs/ANDROID_PERFORMANCE.md).
            if (providers.gradleProperty("stockbook.profileCapture").orNull == "true") {
                isMinifyEnabled = false
                isShrinkResources = false
            }
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            // Never sold from: the speed copy pretends to buy, like the QA copy.
            resValue("bool", "play_billing", "false")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        resValues = true
    }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.maxHeapSize = "2g"
                // Each test class in a fresh JVM: one heavy UI test can't starve the others of memory.
                it.forkEvery = 1
                // Test classes run side by side: half the CPU cores, at most 4, and no more than memory allows
                // (each test JVM may use 2 GB; about 3 GB is left for Gradle and the system).
                // Override with -Pstockbook.testForks=N (CI uses 2; use 1 on a machine with little memory).
                it.maxParallelForks = providers.gradleProperty("stockbook.testForks").orNull?.toInt()
                    ?: minOf((Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4), testForksForMemory())
                // -Pstockbook.recordMissing=true: TranslationsTest writes its lists of untranslated phrases again.
                val record = providers.gradleProperty("stockbook.recordMissing").getOrElse("")
                it.systemProperty("stockbook.recordMissing", record)
                providers.gradleProperty("stockbook.performanceFixture").orNull?.let { enabled ->
                    it.systemProperty("stockbook.performanceFixture", enabled)
                }
                // -Pstockbook.propertyCases=N: the random-case (property) tests try N cases each instead of 300.
                providers.gradleProperty("stockbook.propertyCases").orNull?.let { n ->
                    it.systemProperty("stockbook.propertyCases", n)
                }
                // Timing tests that use every core run alone afterwards (see testDebugTimingTests below).
                if (it.name == "testDebugUnitTest") {
                    timingTestClasses.forEach(it.filter::excludeTestsMatching)
                    it.filter.excludeTestsMatching(bigShopTestClasses)
                    it.finalizedBy("testDebugTimingTests", "testDebugBigShopTests")
                }
            }
        }
    }
}

dependencies {
    // Business rules and models without Android (A9).
    implementation(project(":core"))
    kover(project(":core"))
    val bom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(bom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.navigation:navigation-compose:2.10.2")
    // ViewModels for the screens (A7); the same version navigation-compose already brings in.
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.core:core-ktx:1.19.1")
    // Reports, exports, sync and loading run in coroutines (A14); the version the AndroidX libraries already use.
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0")
    // Google Drive backup (docs/CLOUD_BACKUP.md): Google's account chooser and consent for the app's own Drive folder,
    // and copies made in the background even when the app isn't opened.
    implementation("com.google.android.gms:play-services-auth:22.0.0")
    // Stock Book Pro, bought once on Google Play (docs/FREE_PRO.md). Only the release build talks to Play.
    implementation("com.android.billingclient:billing-ktx:9.2.1")
    implementation("androidx.work:work-runtime-ktx:2.12.0")
    implementation("androidx.biometric:biometric:1.1.0")
    implementation("androidx.fragment:fragment-ktx:1.9.1")
    implementation("androidx.exifinterface:exifinterface:1.4.2")
    // BouncyCastle is only needed for certificate-encrypted PDFs (never used for bank statements). Leaving it out removes
    // an "accept any certificate" class that Play's security scan flags, and about 8 MB.
    implementation("com.tom-roush:pdfbox-android:2.0.27.0") {
        exclude(group = "org.bouncycastle")
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")
    testImplementation("org.robolectric:robolectric:4.18")
    testImplementation("androidx.test:core-ktx:1.7.0")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    testImplementation(bom)
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// ---------- supply chain (SEC4) ----------
// The libraries that ship inside the release app, for CI's vulnerability scan (.github/workflows/security.yml):
//   gradlew :app:dependencies --configuration releaseRuntimeClasspath --write-locks -Pstockbook.lockRuntime=true
// writes app/gradle.lockfile, which OSV-Scanner checks against the public vulnerability database. Only with the
// property: the list is made fresh in CI each time, so a library update never has to edit a lock file by hand.
// (Every downloaded file, build tools included, is also checked against gradle/verification-metadata.xml.)
if (providers.gradleProperty("stockbook.lockRuntime").orNull == "true") {
    configurations.matching { it.name == "releaseRuntimeClasspath" }.configureEach {
        resolutionStrategy.activateDependencyLocking()
    }
}

// ---------- test coverage (Kover) ----------
// gradlew koverHtmlReportAll writes app/build/reports/kover/htmlAll/index.html (app and :core). koverVerifyAll fails if line
// coverage drops more than one point below what it was when the gate was set (82.2% on 18 Nov 2026). Raise the
// number when coverage goes up; never lower it to make a change pass.
kover {
    // "all" = the app's debug unit tests plus :core's tests (core has an "all" variant too).
    currentProject {
        createVariant("all") {
            add("debug")
        }
    }
    reports {
        variant("all") {
            verify {
                rule("Line coverage") {
                    minBound(81)
                }
            }
        }
    }
}

// ---------- code style (ktlint) ----------
// gradlew ktlintCheck reports style problems (CI runs it); gradlew ktlintFormat fixes the ones it can.
// Rules and the 120-character line limit are in .editorconfig.
val ktlint = configurations.create("ktlint")

dependencies {
    ktlint("com.pinterest.ktlint:ktlint-cli:1.8.0") {
        attributes { attribute(Bundling.BUNDLING_ATTRIBUTE, objects.named(Bundling.EXTERNAL)) }
    }
}

// Run from the project root: on Windows ktlint does not follow patterns that start with "../".
val ktlintSources = listOf("app/src/**/*.kt", "app/*.kts", "*.kts", "core/src/**/*.kt", "core/*.kts")

tasks.register<JavaExec>("ktlintCheck") {
    group = "verification"
    description = "Checks Kotlin code style."
    workingDir = rootDir
    classpath = ktlint
    mainClass.set("com.pinterest.ktlint.Main")
    args = ktlintSources
}

tasks.register<JavaExec>("ktlintFormat") {
    group = "formatting"
    description = "Fixes Kotlin code style where it can."
    workingDir = rootDir
    classpath = ktlint
    mainClass.set("com.pinterest.ktlint.Main")
    // ktlint 1.x reads files directly; this flag is needed on Java 16+.
    jvmArgs("--add-opens=java.base/java.lang=ALL-UNNAMED")
    args = listOf("-F") + ktlintSources
}

// ---------- static analysis (detekt) ----------
// gradlew detekt checks complexity, long functions and long parameter lists (rules in config/detekt/detekt.yml).
// Problems already in the code are listed in config/detekt/baseline.xml; only new ones fail. After fixing old ones,
// gradlew detektBaseline writes the list again. Run from the project root, like ktlint.
val detektCli = configurations.create("detekt")

dependencies {
    detektCli("io.gitlab.arturbosch.detekt:detekt-cli:1.23.8")
}

val detektArgs =
    listOf(
        "--input", "app/src/main/java,core/src/main/kotlin",
        "--config", "config/detekt/detekt.yml",
        "--build-upon-default-config",
        "--jvm-target", "17",
        "--baseline", "config/detekt/baseline.xml",
    )

tasks.register<JavaExec>("detekt") {
    group = "verification"
    description = "Checks complexity and size of the code (new problems only)."
    workingDir = rootDir
    classpath = detektCli
    mainClass.set("io.gitlab.arturbosch.detekt.cli.Main")
    args = detektArgs
}

tasks.register<JavaExec>("detektBaseline") {
    group = "verification"
    description = "Lists the problems detekt finds today, so only new ones fail."
    workingDir = rootDir
    classpath = detektCli
    mainClass.set("io.gitlab.arturbosch.detekt.cli.Main")
    args = detektArgs + "--create-baseline"
}

// StorageTest times opening a year of data, which spreads over every CPU core: next to other test JVMs it takes
// twice as long. It runs on its own once the other tests are done (testDebugUnitTest starts it), with the same
// classes, classpath and memory, so its time limits keep their meaning.
// PinSpeedTest checks that PINs are checked at once on every core, which other test JVMs would slow down too.
val timingTestClasses = listOf("com.stockbook.app.StorageTest", "com.stockbook.app.PinSpeedTest")

tasks.register<Test>("testDebugTimingTests") {
    group = "verification"
    description = "Runs the timing tests that need every CPU core, one at a time, after testDebugUnitTest."
    val unit = tasks.named<Test>("testDebugUnitTest")
    testClassesDirs = files(unit.map { it.testClassesDirs })
    classpath = files(unit.map { it.classpath })
    dependsOn("compileDebugUnitTestKotlin", "bundleDebugClassesToRuntimeJar", "processDebugResources")
    timingTestClasses.forEach(filter::includeTestsMatching)
    maxHeapSize = "2g"
    maxParallelForks = 1
    mustRunAfter(unit)
    // "Alone" also means not beside the heavy build steps of the same run (CI builds the APKs and runs lint in the
    // same command): on 23 Nov 2026 CI timed a bill save while R8 was shrinking the release APK and it took >150 ms.
    // None of these steps depend on the tests, so they simply go first. Names only (looking tasks up by name would
    // create every task, and some can't be created for this build).
    val heavy = listOf(
        "minifyReleaseWithR8", "lintDebug", "lintAnalyzeDebug", "lintAnalyzeDebugUnitTest",
        "lintAnalyzeDebugAndroidTest", "lintVitalAnalyzeRelease", "lintReportDebug", "dexBuilderDebug",
        "mergeProjectDexDebug", "packageDebug", "packageRelease", "assembleDebug", "assembleRelease",
        "compileReleaseKotlin", "optimizeReleaseResources",
    )
    mustRunAfter(project.provider { heavy.filter { it in project.tasks.names } })
}

// BigShopTest and BigSyncTest: four years of a busy shop must open, save, back up, encrypt and restore, and go
// between phones (sync, staff phones), inside a phone-sized heap. They run on their own with that heap (not the 2 GB
// the other tests get), each in a fresh JVM, so needing the whole shop in memory twice again fails them.
// -Pstockbook.bigShopHeap=... changes the limit (e.g. to measure with more).
val bigShopTestClasses = "com.stockbook.app.Big*Test"

tasks.register<Test>("testDebugBigShopTests") {
    group = "verification"
    description = "Four years of a busy shop inside a phone-sized heap, after testDebugUnitTest."
    val unit = tasks.named<Test>("testDebugUnitTest")
    testClassesDirs = files(unit.map { it.testClassesDirs })
    classpath = files(unit.map { it.classpath })
    dependsOn("compileDebugUnitTestKotlin", "bundleDebugClassesToRuntimeJar", "processDebugResources")
    filter.includeTestsMatching(bigShopTestClasses)
    maxHeapSize = providers.gradleProperty("stockbook.bigShopHeap").getOrElse("384m")
    maxParallelForks = 1
    forkEvery = 1
    providers.gradleProperty("stockbook.performanceFixture").orNull?.let { enabled ->
        systemProperty("stockbook.performanceFixture", enabled)
    }
    mustRunAfter(unit, "testDebugTimingTests")
}

// Robolectric's Android library (android-all, about 150 MB) for the SDK in src/test/resources/robolectric.properties.
// Gradle downloads it once, with its retries and its cache (kept between CI runs), and every test JVM reads it from
// there with Robolectric offline. Left to Robolectric, each test JVM fetched it on its own, without retrying: on
// 30 Nov 2026 one network hiccup in CI failed 34 test classes at once. Changing the SDK or the Robolectric version
// changes this name; Robolectric then stops with "Unable to find" and the name it wanted.
val robolectricAndroid: Configuration by configurations.creating { isTransitive = false }
dependencies { robolectricAndroid("org.robolectric:android-all-instrumented:14-robolectric-10818077-i7") }
val robolectricJarsDir = layout.buildDirectory.dir("robolectric-jars")
val robolectricJars = tasks.register<Sync>("robolectricJars") {
    from(robolectricAndroid)
    into(robolectricJarsDir)
}
tasks.withType<Test>().configureEach {
    dependsOn(robolectricJars)
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", robolectricJarsDir.get().asFile.absolutePath)
    // Test JVMs put their temporary files (the shops tests make with createTempDirectory, Conscrypt's native library,
    // Robolectric's files) in build/tmp/<task>/files, not the computer's temp folder: there nothing removed them, and
    // on 6 Dec 2026 about 65 GB of them had filled the disk. Emptied when the task starts, removed when it passes
    // (kept after a failure, to look at).
    val testTmp = temporaryDir.resolve("files")
    systemProperty("java.io.tmpdir", testTmp.absolutePath)
    doFirst {
        testTmp.deleteRecursively()
        testTmp.mkdirs()
    }
    doLast { testTmp.deleteRecursively() }
}

/** How many 2 GB test JVMs fit in this machine's memory, leaving about 3 GB for Gradle and the system. */
fun testForksForMemory(): Int {
    val os = ManagementFactory.getOperatingSystemMXBean()
    val totalGb = (os as? com.sun.management.OperatingSystemMXBean)?.totalMemorySize?.div(1 shl 30) ?: return 1
    return ((totalGb - 3) / 2).toInt().coerceAtLeast(1)
}
