# R8 keep rules.
#
# sshj and BouncyCastle pick implementations by name at runtime, so a class reached only that way
# looks unused to R8 and gets shrunk away. It fails silently: an auth failure, a missing algorithm
# or a hang, never a clean ClassNotFoundException. Keep the rules narrow and tied to something that
# actually broke.

# Transport, cipher, kex, mac, compression, signature and key-file formats are all resolved by
# algorithm name through NamedFactory registries, never by a `new` R8 can trace.
-keep class net.schmizz.sshj.** { *; }
-keep interface net.schmizz.sshj.** { *; }

# The JCA provider is resolved by name through java.security.Security, and the PEM/OpenSSH key
# parsers (including passphrase-encrypted keys) are instantiated the same way. Not narrowed with
# BouncyCastle moved to the back (core/crypto/CryptoProviders): its provider maps every algorithm to
# an SPI class *name*, which CryptoProviders' pinned Ed25519/X25519 services reuse, and which ones a
# server negotiates is only known at runtime.
-keep class org.bouncycastle.** { *; }
-keep interface org.bouncycastle.** { *; }

# minifyRelease failed outright with "Missing classes detected" for javax.naming.* (BouncyCastle's
# JNDI/LDAP cert stores), org.ietf.jgss.* and javax.security.auth.login.LoginContext (sshj's GSSAPI
# auth). None of it exists on Android and none of it is reachable from here, so -dontwarn rather
# than -keep: there is nothing to keep.
-dontwarn javax.naming.**
-dontwarn javax.security.auth.login.LoginContext
-dontwarn org.ietf.jgss.**

# R8 9.5.29 gives the continuation parameter of this method and its accessor one of two types, varying
# from one process to the next (with one thread too), so a rebuilt release matched only sometimes.
# Keeping R8's optimiser off them makes the build reproducible: 60 of 60 runs were identical, against
# 6 of 10 builds before. They may still be renamed, or removed if unused.
-keepclassmembers,allowshrinking,allowobfuscation class kotlinx.coroutines.flow.FlowKt__LimitKt {
    *** *emitAbort*(...);
}
