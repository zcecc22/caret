# Caret

A minimal SSH client for Android, in Selenized Dark.

Source: <https://github.com/zcecc22/caret>

> [!WARNING]
> **Experimental, vibe-coded fork.** The changes in this fork were written largely by an AI
> coding assistant (Claude Code) under human direction. They are checked by the build, unit tests
> and lint, but they have not been audited line by line, and much of it has not yet been tested on
> a real device. There are no releases and no support. Think twice before trusting it with keys or
> passwords that matter; [Shellwave](https://github.com/LordOfPolls/Shellwave) is the maintained
> app.

Caret is a fork of [Shellwave](https://github.com/LordOfPolls/Shellwave) by the Shellwave
contributors. It keeps the SSH core and drops everything else: no scripts, widgets or tiles, no
SFTP, no port forwarding, no themes. One palette, one key row, one terminal profile.

## Credits

Almost all of the code in Caret is Shellwave's. The fork mostly removes things: the SSH stack,
credential vault, host-key verification, agent forwarding, ProxyJump, session reconnects, the
terminal view and most of the tests are the work of
[LordOfPolls](https://github.com/LordOfPolls) and the
[Shellwave contributors](https://github.com/LordOfPolls/Shellwave/graphs/contributors). If Caret
is useful to you, the credit, and any support, belongs with them.

Caret is not affiliated with or endorsed by the Shellwave project. Please report Caret's bugs
here, not upstream: they are most likely in the fork's changes.

Caret also builds on:

- [Termux](https://github.com/termux/termux-app): the terminal emulator engine (vendored in
  `:terminal-core`) and the renderer `TerminalRenderer.kt` is ported from.
- [Selenized](https://github.com/jan-warchol/selenized) by Jan Warchoł: the colour palette.
- [sshj](https://github.com/hierynomus/sshj) and [Bouncy Castle](https://www.bouncycastle.org/):
  the SSH protocol and crypto.
- The fonts and libraries listed in `NOTICE`, each under its own licence.

### What the fork changed

- Removed scripts and automation, widgets and tiles, SFTP and the remote editor, port forwarding,
  the reachability probe, config import/export, the fold/split layout, themes, billing and the
  release tooling.
- Added the Selenized Dark design system, the single key row, one global terminal profile, a new
  icon, and serialised biometric prompts to fix failed signatures when two prompts are confirmed
  quickly.
- Fixed a handful of bugs found along the way (see the git history).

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

## Install

Signed APKs are published on [GitHub Releases](https://github.com/zcecc22/caret/releases). While
the version starts with `0.`, each release is marked as a prerelease: read the warning above first.
Requires Android 12 (API 31) or later.

- To get updates, point [Obtainium](https://github.com/ImranR98/Obtainium) at
  `https://github.com/zcecc22/caret` and allow prereleases.
- Each release page lists the signing certificate's SHA-256. Check it with
  [AppVerifier](https://github.com/soupslurpr/AppVerifier) or
  `apksigner verify --print-certs caret-X.Y.Z.apk`. The certificate never changes between
  releases, and each APK ships with a `.sha256` file.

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

### Releasing

Push a signed version tag and GitHub Actions does the rest (`.github/workflows/release.yml`):

```
git tag -s v0.2.0 -m "Caret 0.2.0"
git push github v0.2.0
```

The workflow runs the tests and lint, then builds a release with `-Pcaret.versionName=0.2.0`. The
versionCode is derived from the tag: `major*1000000 + minor*1000 + patch`. It signs with the
`CARET_RELEASE_*` repository secrets, checks the certificate against the `CARET_CERT_SHA256`
repository variable, and publishes `caret-0.2.0.apk` with GitHub's generated notes. Local builds
are `0.1.0-dev`.

`tools/gen-signing-key.sh` creates the signing key once and prints the secrets to add.

## Terminal engine

`:terminal-core` vendors twelve files from termux-app's `terminal-emulator` module, and
`TerminalRenderer.kt` in `:app` is a Kotlin port of upstream's `TerminalRenderer.java`.
`terminal-core/VENDORING.md` records the upstream commit, the file list and the edits made.

## Licence

GPLv3, see `LICENSE`. Caret is a modified version of Shellwave; `NOTICE` has the attribution for
Shellwave, the vendored Termux engine, the bundled fonts and the libraries.
