# Only with -Pcaret.testShrunk: the shrunk app the device tests run against (tools/device-tests.sh).
#
# A test APK shares the app's classes, and R8 can't see what the tests call. So Caret's own code and
# the Kotlin runtime stay whole here. sshj, Bouncy Castle and the rest are shrunk by the shipping
# rules (proguard-rules.pro), which is what the smoke test is for.
-keep class xyz.frentzel.caret.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
# The test runner's own needs that the app also has on its classpath: they are left out of the test
# APK, and R8 drops them from the app, which never calls them. Without them the runner crashes
# before the first test ("Process crashed").
-keep class androidx.tracing.** { *; }
-keep class androidx.concurrent.futures.** { *; }
-keep class com.google.common.util.concurrent.ListenableFuture { *; }
# How ShrunkSmokeTest reads the screen; the app itself never asks for the whole transcript.
-keepclassmembers class com.termux.terminal.TerminalEmulator { public *** getScreen(); }
-keepclassmembers class com.termux.terminal.TerminalBuffer { public *** getTranscriptText(); }
-dontwarn **
