# Only with -Pcaret.testShrunk: the shrunk app the device tests run against (tools/device-tests.sh).
#
# A test APK shares the app's classes, and R8 can't see what the tests call. So Caret's own code and
# the Kotlin runtime stay whole here. sshj, Bouncy Castle and the rest are shrunk by the shipping
# rules (proguard-rules.pro), which is what the smoke test is for.
-keep class xyz.frentzel.caret.** { *; }
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-dontwarn **
