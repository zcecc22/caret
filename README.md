# Caret

A minimal SSH client for Android, in Selenized Dark.

Caret is a fork of [Shellwave](https://github.com/LordOfPolls/Shellwave) by the Shellwave
contributors. It keeps the SSH core and drops everything else: no scripts, widgets or tiles, no
SFTP, no port forwarding, no themes. One palette, one key row, one terminal profile.

## Features

- Password, private key (imported or generated on device), hardware-backed Keystore keys and
  keyboard-interactive auth.
- Credentials encrypted with the Android Keystore, with optional biometric unlock, and optional
  biometric confirmation for each key signature.
- Host key verification on first connect, with the fingerprint shown. A changed key blocks the
  connection; there is no accept-all mode.
- ProxyJump chains and SSH agent forwarding from the keys stored in the app.
- Key enrolment: generate a key, install it in the host's `authorized_keys`, replace the saved
  credential. The private key never leaves the device.
- Dropped connections reconnect on their own; optional `tmux`-backed sessions reattach with
  scrollback intact.
- A single key row: `ESC TAB S+TAB CTRL ALT PASTE ← → ↑ ↓` and a keyboard toggle.
- 256-colour and truecolour output, wide characters, alternate screen.
- No analytics, no telemetry, no crash reporting.

## Building

JDK 21 and an Android SDK with platform `android-37.0` and build-tools `37.0.0`.

```
./gradlew assembleDebug testDebugUnitTest lintDebug
tools/check-invariants.sh HEAD
```

A release build is signed from `CARET_RELEASE_STORE_FILE`, `CARET_RELEASE_STORE_PASSWORD`,
`CARET_RELEASE_KEY_ALIAS` and `CARET_RELEASE_KEY_PASSWORD` (environment variables or
`~/.gradle/gradle.properties`). For a local R8 check without a release key:

```
./gradlew assembleRelease -Pcaret.allowDebugSignedRelease=true
```

The Keystore and Room tests are instrumented and need a real device.

## Terminal engine

`:terminal-core` vendors twelve files from termux-app's `terminal-emulator` module, and
`TerminalRenderer.kt` in `:app` is a Kotlin port of upstream's `TerminalRenderer.java`.
`terminal-core/VENDORING.md` records the upstream commit, the file list and the edits made.

## Licence

GPLv3, see `LICENSE`. Caret is a modified version of Shellwave; `NOTICE` has the attribution for
Shellwave, the vendored Termux engine, the bundled fonts and the libraries.
