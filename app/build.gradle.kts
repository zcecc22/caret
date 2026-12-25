import org.gradle.api.tasks.testing.logging.TestExceptionFormat

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

// Signing config comes from CARET_RELEASE_STORE_FILE / _STORE_PASSWORD / _KEY_ALIAS /
// _KEY_PASSWORD, as env vars or in ~/.gradle/gradle.properties. Nothing inside the checkout.
//
// Unset, release builds unsigned. Do not "fix" that by falling back to the debug key: it is a
// well-known key, and a real signed APK will not install over one signed with it, so the user
// uninstalls and loses their vault. Unsigned at least cannot be installed by accident.
//
// -Pcaret.allowDebugSignedRelease=true debug-signs a release for local R8 testing. Throwaway
// devices only.

// The release workflow passes -Pcaret.versionName from the tag (v1.2.3 -> 1.2.3). versionCode is
// derived from it so it always increases with the version: major*1_000_000 + minor*1_000 + patch.
// Local builds without the property are 0.1.0-dev / 1, below every release.
val caretVersionName: String? = project.findProperty("caret.versionName") as String?
val caretVersionCode: Int =
    caretVersionName?.let { name ->
        val parts = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""").matchEntire(name)?.destructured
            ?: throw GradleException(
                "caret.versionName must be MAJOR.MINOR.PATCH with each part 0-999, got '$name'"
            )
        val (major, minor, patch) = parts
        (major.toInt() * 1_000_000 + minor.toInt() * 1_000 + patch.toInt()).also {
            if (it < 2) throw GradleException("caret.versionName must be above 0.0.1, got '$name'")
        }
    } ?: 1

// Generated, not hand-copied: a stale copy means LicenseScreen shows wrong attribution, which is
// a GPLv3 problem. (license_gplv3.txt stays manual; that text does not change.)
val copyNoticeToRes =
    tasks.register<Copy>("copyNoticeToRes") {
        from(rootProject.file("NOTICE"))
        into(layout.buildDirectory.dir("generated/notice/res/raw"))
        rename { "notice.txt" }
    }

// builtBy alone is too late: AGP wires the per-variant resource-merge tasks only after android {}
// evaluates. preBuild is an ancestor of every preXBuild, so it covers them without naming any.
tasks.named("preBuild") {
    dependsOn(copyNoticeToRes)
}

fun releaseSigningProp(name: String): String? =
    System.getenv(name) ?: (project.findProperty(name) as String?)

val releaseStoreFilePath = releaseSigningProp("CARET_RELEASE_STORE_FILE")
val releaseStorePassword = releaseSigningProp("CARET_RELEASE_STORE_PASSWORD")
val releaseKeyAlias = releaseSigningProp("CARET_RELEASE_KEY_ALIAS")
val releaseKeyPassword = releaseSigningProp("CARET_RELEASE_KEY_PASSWORD")

val hasReleaseSigningConfig =
    releaseStoreFilePath != null &&
            File(releaseStoreFilePath).exists() &&
            releaseStorePassword != null &&
            releaseKeyAlias != null &&
            releaseKeyPassword != null

val allowDebugSignedRelease =
    (project.findProperty("caret.allowDebugSignedRelease") as String?)?.toBoolean() == true

if (!hasReleaseSigningConfig) {
    if (allowDebugSignedRelease) {
        logger.warn(
            "Caret: caret.allowDebugSignedRelease=true and no real release signing config is " +
                    "set (CARET_RELEASE_* as an env var or a ~/.gradle/gradle.properties entry) - this " +
                    "release build will be signed with the DEBUG key (~/.android/debug.keystore, well-known " +
                    "password). This artifact is for LOCAL VERIFICATION ONLY and must never be distributed: " +
                    "installing it locks that install to the debug key, and a later properly-signed release " +
                    "will then fail to install over it (signature mismatch) until it's uninstalled, which " +
                    "destroys that install's saved hosts, keys and vault.",
        )
    } else {
        logger.warn(
            "Caret: no release signing config found (CARET_RELEASE_* as an env var or a " +
                    "~/.gradle/gradle.properties entry) - the release build will be UNSIGNED and cannot be " +
                    "installed as-is. Pass -Pcaret.allowDebugSignedRelease=true for a debug-signed, " +
                    "local-verification-only build instead.",
        )
    }
}

android {
    namespace = "xyz.frentzel.caret"
    buildToolsVersion = "37.0.0"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "xyz.frentzel.caret"
        minSdk = 31
        targetSdk = 37
        versionCode = caretVersionCode
        versionName = caretVersionName ?: "0.1.0-dev"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // The licence screen names the engine's commit: read from the catalogue, so it can't drift.
        buildConfigField("String", "TERMUX_COMMIT", "\"${libs.versions.termux.get()}\"")
    }

    // A dependency list only Google can read, in the APK's signing block: nobody else could check it,
    // and a rebuild (tools/reproduce.sh) should differ from a release in nothing but the signature.
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    signingConfigs {
        if (hasReleaseSigningConfig) {
            create("release") {
                storeFile = File(releaseStoreFilePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // Keep rules are load-bearing here; see proguard-rules.pro.
            optimization {
                enable = true
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigningConfig) {
                signingConfig = signingConfigs.getByName("release")
            } else if (allowDebugSignedRelease) {
                signingConfig = signingConfigs.getByName("debug")
            }
        }
    }

    // -Pcaret.testShrunk runs the device tests against the R8 build instead (tools/device-tests.sh):
    // debug-signed, with the few extra keeps a test APK needs from the app it is tested against.
    if (project.hasProperty("caret.testShrunk")) {
        testBuildType = "release"
        buildTypes.getByName("release") {
            proguardFiles("proguard-device-tests.pro")
            testProguardFiles("proguard-device-tests.pro")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    sourceSets {
        // Ordering comes from the preBuild hook above, not from a builtBy: `directories` takes
        // plain paths and cannot carry a task dependency.
        getByName("main").res.directories.add(
            layout.buildDirectory.dir("generated/notice/res").get().asFile.path
        )
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests {
            // Without this, constructing an sshj SSHClient on the JVM dies in DefaultConfig:
            // AndroidLogProvider logs sshj's cipher list through android.util.Log, which the stub
            // android.jar throws from.
            isReturnDefaultValues = true
            // Robolectric reads the merged manifest and resources: Compose UI tests need the
            // ComponentActivity that ui-test-manifest registers there.
            isIncludeAndroidResources = true
            // Design screenshots (testing/Screenshots.kt) render only when asked:
            // ./gradlew testDebugUnitTest --tests '*Screenshots*' -Pcaret.screenshots
            all { test ->
                // In full: a CI failure once left only "AssertionError", with nothing to go on.
                test.testLogging.exceptionFormat = TestExceptionFormat.FULL
                test.systemProperty("caret.screenshots", project.hasProperty("caret.screenshots"))
                test.systemProperty("caret.screenshotDir", layout.buildDirectory.dir("screenshots").get().asFile.path)
            }
        }
    }

    lint {
        warningsAsErrors = true
        // Keyed on $HOME/dependency-version paths that don't exist on a CI runner and drift
        // whenever upstream publishes - not worth pinning in a baseline.
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency", "NewerVersionAvailable")
    }

    packaging {
        // Termux's local-shell JNI. Only TerminalSession/JNI load it, and Caret uses neither: it
        // drives the engine from an SSH channel.
        jniLibs {
            excludes += "**/libtermux.so"
        }
        resources {
            excludes += setOf(
                "META-INF/LICENSE.md",
                "META-INF/LICENSE-notice.md",
                // Picnic post-quantum tables, 1.2 MB nothing in SSH can use.
                "org/bouncycastle/pqc/legacy/picnic/**",
                // Messages of the X.509 path reviewer, which nothing in SSH calls.
                "org/bouncycastle/**/CertPathReviewerMessages*.properties",
            )
        }
    }
}

dependencies {
    // The release build of the engine, by classifier: see the JitPack note in settings.gradle.kts.
    implementation(variantOf(libs.termux.terminal.emulator) {
        classifier("release")
        artifactType("aar")
    })

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.activity.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.core)
    implementation(platform(libs.kotlinx.coroutines.bom))
    implementation(libs.kotlinx.coroutines.android)

    // Stable releases only: this catalogue stays off alpha and beta unless there is no stable
    // release at all.

    implementation(libs.bouncycastle.bcprov)
    implementation(libs.bouncycastle.bcpkix)
    implementation(libs.sshj)
    implementation(libs.slf4j.api)
    implementation(libs.yubikit.android)
    implementation(libs.yubikit.fido)

    testImplementation(libs.junit)
    testImplementation(libs.sshd.core)
    testImplementation(libs.sshd.putty)
    testImplementation(libs.robolectric)
    // Compose UI tests and screenshots on Robolectric, from the same BOM as the app.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    testImplementation(platform(libs.kotlinx.coroutines.bom))
    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
}
