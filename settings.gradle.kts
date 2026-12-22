pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Termux's terminal engine, built by JitPack from termux-app at a pinned commit (Termux no
        // longer tags library releases). Nothing else may resolve from JitPack; checksums for it
        // are in gradle/verification-metadata.xml.
        maven("https://jitpack.io") {
            content { includeGroup("com.github.termux.termux-app") }
            // JitPack's Gradle module file names a plain .aar it never stores (the files are
            // -release.aar and -debug.aar), so read the POM and ask for the classifier instead.
            metadataSources {
                mavenPom()
                artifact()
            }
        }
    }
}

// No toolchain provisioning here on purpose: no foojay resolver plugin, and no
// gradle/gradle-daemon-jvm.properties. A build that fetches its own JDK from api.foojay.io
// part-way through cannot run on F-Droid's build server, which brings its own JDK and expects
// the build to use it. Gradle runs on whatever JVM launches it; each module pins its own
// source/target compatibility, which is what actually decides the bytecode. `./gradlew
// updateDaemonJvm` re-creates that properties file - don't run it.

rootProject.name = "Caret"
include(":app")
