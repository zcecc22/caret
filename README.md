<p align="center">
  <img src="docs/logo.svg" width="112" height="112" alt="Caret logo: a cyan prompt chevron and a pink cursor on dark teal">
</p>

<h1 align="center">Caret</h1>

<p align="center">
  <a href="https://github.com/zcecc22/caret/actions/workflows/ci.yml"><img src="https://github.com/zcecc22/caret/actions/workflows/ci.yml/badge.svg?branch=main" alt="CI status"></a>
  <a href="https://github.com/zcecc22/caret/actions/workflows/release.yml"><img src="https://github.com/zcecc22/caret/actions/workflows/release.yml/badge.svg" alt="Release workflow status"></a>
  <a href="https://github.com/zcecc22/caret/releases"><img src="https://img.shields.io/github/v/release/zcecc22/caret?include_prereleases&sort=semver&label=release&labelColor=103c48&color=41c7b9" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/zcecc22/caret?labelColor=103c48&color=4695f7" alt="Licence: GPLv3"></a>
  <img src="https://img.shields.io/badge/Android-12%2B-75b938?labelColor=103c48" alt="Android 12 or later">
</p>

<p align="center">A minimal SSH client for Android, in Selenized Dark.</p>

Caret is a fork of [Shellwave](https://github.com/LordOfPolls/Shellwave) by the Shellwave
contributors, cut down to an SSH client and rebuilt around it: no scripts, widgets or tiles, no
SFTP, no port forwarding, no themes. One palette, one key row, one terminal profile, and security
keys, certificates and agent forwarding done properly.

> [!NOTE]
> Caret is at version 0.x and its releases are prereleases. It is developed with the help of an AI
> coding assistant and checked by the build, lint and a suite of end-to-end tests against real SSH
> servers, but parts of it have not yet been tried on a phone (listed below).

## Screenshots

<p>
  <img src="docs/screenshots/terminal-session.png" width="200" alt="A live SSH session: the terminal in Selenized colours, edge to edge, with the session pill and key row below">
  <img src="docs/screenshots/home-sessions.png" width="200" alt="Servers: search, open sessions with a live preview of each screen, and servers as tiles in groups">
  <img src="docs/screenshots/host-editor.png" width="200" alt="The host editor for a new server">
  <img src="docs/screenshots/keys.png" width="200" alt="Keys: each key with its fingerprint, signature confirmation and copy or share">
  <img src="docs/screenshots/settings-terminal.png" width="200" alt="Terminal settings: a live preview, font, size, line height and cursor">
</p>

Rendered by the app's own UI tests with sample servers and keys. The sessions are real SSH
connections to Caret's test server, with scripted shell output. The key row sits above the
system keyboard, which the tests can't draw.

<!-- gallery:start -->
<details>
<summary>All screens (50)</summary>

<table>
<tr><td align="center" valign="top"><img src="docs/screenshots/home-sessions.png" width="240" alt="Servers, with open sessions"><br><sub>Servers, with open sessions</sub></td><td align="center" valign="top"><img src="docs/screenshots/home-servers.png" width="240" alt="Servers in groups"><br><sub>Servers in groups</sub></td><td align="center" valign="top"><img src="docs/screenshots/home-search.png" width="240" alt="Search that also connects to user@host"><br><sub>Search that also connects to user@host</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/home-collapsed-group.png" width="240" alt="A collapsed group"><br><sub>A collapsed group</sub></td><td align="center" valign="top"><img src="docs/screenshots/home-empty.png" width="240" alt="First start"><br><sub>First start</sub></td><td align="center" valign="top"><img src="docs/screenshots/home-sort-menu.png" width="240" alt="Sorting servers"><br><sub>Sorting servers</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/home-host-menu.png" width="240" alt="A server’s menu (long-press)"><br><sub>A server’s menu (long-press)</sub></td><td align="center" valign="top"><img src="docs/screenshots/home-session-menu.png" width="240" alt="An open session’s menu (long-press)"><br><sub>An open session’s menu (long-press)</sub></td><td align="center" valign="top"><img src="docs/screenshots/home-group-menu.png" width="240" alt="A group’s menu"><br><sub>A group’s menu</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/dialog-edit-group.png" width="240" alt="Editing a group"><br><sub>Editing a group</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-delete-group.png" width="240" alt="Deleting a group"><br><sub>Deleting a group</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-delete-host.png" width="240" alt="Deleting a server"><br><sub>Deleting a server</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/terminal-session.png" width="240" alt="A live session"><br><sub>A live session</sub></td><td align="center" valign="top"><img src="docs/screenshots/terminal-session-sheet.png" width="240" alt="Sessions, from the pill in the key row"><br><sub>Sessions, from the pill in the key row</sub></td><td align="center" valign="top"><img src="docs/screenshots/terminal-search.png" width="240" alt="Scrollback search"><br><sub>Scrollback search</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/terminal-scrolled-back.png" width="240" alt="Scrolled back"><br><sub>Scrolled back</sub></td><td align="center" valign="top"><img src="docs/screenshots/terminal-failed.png" width="240" alt="A connection that failed"><br><sub>A connection that failed</sub></td><td align="center" valign="top"><img src="docs/screenshots/terminal-hardware-keyboard.png" width="240" alt="With a hardware keyboard"><br><sub>With a hardware keyboard</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/host-editor.png" width="240" alt="A new server"><br><sub>A new server</sub></td><td align="center" valign="top"><img src="docs/screenshots/host-editor-existing.png" width="240" alt="Editing a server"><br><sub>Editing a server</sub></td><td align="center" valign="top"><img src="docs/screenshots/host-editor-sign-in-menu.png" width="240" alt="Sign-in methods"><br><sub>Sign-in methods</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/dialog-new-group.png" width="240" alt="A new group, from the editor"><br><sub>A new group, from the editor</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-discard-changes.png" width="240" alt="Leaving with unsaved changes"><br><sub>Leaving with unsaved changes</sub></td><td align="center" valign="top"><img src="docs/screenshots/keys.png" width="240" alt="Keys"><br><sub>Keys</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/keys-empty.png" width="240" alt="No keys yet"><br><sub>No keys yet</sub></td><td align="center" valign="top"><img src="docs/screenshots/keys-add-menu.png" width="240" alt="Adding a key"><br><sub>Adding a key</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-generate-key.png" width="240" alt="Generating a key"><br><sub>Generating a key</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/dialog-import-key.png" width="240" alt="Importing a key"><br><sub>Importing a key</sub></td><td align="center" valign="top"><img src="docs/screenshots/keys-key-menu.png" width="240" alt="A key’s menu"><br><sub>A key’s menu</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-rename-key.png" width="240" alt="Renaming a key"><br><sub>Renaming a key</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/dialog-delete-key.png" width="240" alt="Deleting a key"><br><sub>Deleting a key</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-remove-unused.png" width="240" alt="Removing unused keys"><br><sub>Removing unused keys</sub></td><td align="center" valign="top"><img src="docs/screenshots/settings.png" width="240" alt="Settings"><br><sub>Settings</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/settings-terminal.png" width="240" alt="Terminal settings"><br><sub>Terminal settings</sub></td><td align="center" valign="top"><img src="docs/screenshots/settings-terminal-lower.png" width="240" alt="Terminal settings: key row and bell"><br><sub>Terminal settings: key row and bell</sub></td><td align="center" valign="top"><img src="docs/screenshots/settings-font-menu.png" width="240" alt="Font family"><br><sub>Font family</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/settings-known-hosts.png" width="240" alt="Trusted host keys"><br><sub>Trusted host keys</sub></td><td align="center" valign="top"><img src="docs/screenshots/settings-known-hosts-empty.png" width="240" alt="No trusted host keys yet"><br><sub>No trusted host keys yet</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-forget-host-key.png" width="240" alt="Forgetting a host key"><br><sub>Forgetting a host key</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/settings-licences.png" width="240" alt="Licences"><br><sub>Licences</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-host-key-new.png" width="240" alt="Trusting a new host key"><br><sub>Trusting a new host key</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-host-key-changed.png" width="240" alt="A changed host key"><br><sub>A changed host key</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/dialog-quick-connect-password.png" width="240" alt="Quick connect: password"><br><sub>Quick connect: password</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-quick-connect-saved.png" width="240" alt="Quick connect: a saved server matches"><br><sub>Quick connect: a saved server matches</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-keyboard-interactive.png" width="240" alt="Keyboard-interactive login"><br><sub>Keyboard-interactive login</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/dialog-agent-forwarding.png" width="240" alt="Agent forwarding"><br><sub>Agent forwarding</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-security-key-touch.png" width="240" alt="Security key: touch"><br><sub>Security key: touch</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-security-key-pin.png" width="240" alt="Security key: PIN"><br><sub>Security key: PIN</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/dialog-resident-keys.png" width="240" alt="Keys stored on a security key"><br><sub>Keys stored on a security key</sub></td><td align="center" valign="top"><img src="docs/screenshots/components.png" width="240" alt="Design components"><br><sub>Design components</sub></td></tr>
</table>
</details>
<!-- gallery:end -->

## Features

- Password, private key (imported or generated on device), hardware-backed Keystore keys and
  keyboard-interactive auth. OpenSSH user certificates can be stored with any key, Ed25519
  included.
- FIDO2 security keys such as a YubiKey, over USB or NFC: `ed25519-sk` and `ecdsa-sk` keys from
  `ssh-keygen`, imported from their key file or read off the key (resident keys), with the key's
  PIN for `verify-required` ones. They can be forwarded through the agent too, a touch per signature.
- Credentials encrypted with the Android Keystore, with optional biometric unlock, and optional
  biometric confirmation for each key signature.
- Host key verification on first connect, with the fingerprint shown. A changed key blocks the
  connection; there is no accept-all mode.
- ProxyJump chains and SSH agent forwarding from the keys stored in the app.
- Key enrolment: generate a key, install it in the host's `authorized_keys`, replace the saved
  credential. The private key never leaves the device.
- Dropped connections reconnect on their own, and stop retrying when the server refuses the login
  or the host key changes. A connection that silently died (a NAT timeout, Wi-Fi to cellular) is
  noticed within a minute by keepalives that expect an answer, and at once when the phone's
  network changes. A failed connection shows which step failed: reaching the server, the secure
  channel, the host key, signing in, or the shell. Caret opens a plain login shell: for a session that survives drops, run
  tmux or screen yourself, from your shell profile or `RemoteCommand` in `~/.ssh/config`.
- One home screen: search that also connects to `user@host`, open sessions as live previews, and
  servers as tiles in groups. Keys and settings are a tap away; there is no tab bar.
- No top bar in the terminal: a single key row of icons (`⎋ ⇥ ⇤ ^ ⌥`, paste, arrows and a keyboard toggle)
  starts with a session pill that opens the open sessions, search, bell, logging and close.
- 256-colour and truecolour output, wide characters, alternate screen.
- No analytics, no telemetry, no crash reporting. See [PRIVACY.md](PRIVACY.md).

Keyboard-interactive auth passes the tests against the in-JVM server but has not yet been tried
against OpenSSH with PAM on a phone. Security keys pass the tests against both servers with a
software authenticator standing in for the key, but have not yet been tried with a real YubiKey.

### Security keys

Make the key on a computer with the YubiKey plugged in, as usual:

```sh
ssh-keygen -t ed25519-sk                                     # touch to sign
ssh-keygen -t ed25519-sk -O resident -O verify-required      # stored on the key, PIN to sign
```

Then get it into Caret, either way:

- **Import the key file**: Keys → Add → Import a key, and pick `id_ed25519_sk`. The file holds only
  the key handle; the private key stays on the YubiKey.
- **Load it from the YubiKey** (resident keys only): Keys → Add → Load from security key, enter the
  YubiKey's FIDO2 PIN, and pick the keys to save. This needs a key with FIDO 2.1 credential
  management, such as a YubiKey 5 with firmware 5.2 or later.

When you connect, Caret asks you to plug the key in or hold it against the phone, then to touch it.
Keys made with `verify-required` also ask for the PIN, which goes to the key and is never stored.
A key that needs your hand doesn't reconnect on its own: retry from the session. Forwarded through
the agent, the key asks for a touch on each signature, and the prompt names the host asking.

## Install

Signed APKs are published on [GitHub Releases](https://github.com/zcecc22/caret/releases). While
the version starts with `0.`, each release is marked as a prerelease.
Requires Android 12 (API 31) or later.

From v0.2.0, Caret stores its data in a new database layout and cannot read what v0.1.0 or v0.1.1
saved. If you installed either, uninstall it before installing v0.2.0 or later (its hosts and keys
do not carry over).

- To get updates, point [Obtainium](https://github.com/ImranR98/Obtainium) at
  `https://github.com/zcecc22/caret` and allow prereleases.
- Each release page lists the signing certificate's SHA-256. Check it with
  [AppVerifier](https://github.com/soupslurpr/AppVerifier) or
  `apksigner verify --print-certs caret-X.Y.Z.apk`. The certificate never changes between
  releases, and each APK ships with a `.sha256` file.

## Building

JDK 21 and an Android SDK with platform `android-37.2` and build-tools `37.0.0`.

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug
tools/check-invariants.sh
```

The build checks every dependency against the SHA-256 in `gradle/verification-metadata.xml`.
After changing a dependency, regenerate that file from an empty Gradle home, so nothing already
cached locally is skipped:

```sh
GRADLE_USER_HOME=$(mktemp -d) ./gradlew --no-daemon --no-configuration-cache \
  --write-verification-metadata sha256 assembleDebug assembleRelease testDebugUnitTest lintDebug \
  :app:compileDebugAndroidTestKotlin -Pcaret.allowDebugSignedRelease=true
```

The unit tests include end-to-end tests of the SSH client (`app/src/test/.../ssh/LiveServer*Test.kt`)
against an in-JVM [Apache MINA SSHD](https://mina.apache.org/sshd-project/) server: every login
type, host-key trust, ProxyJump, agent forwarding, reconnects and key enrolment. Security keys are
tested the same way, with a software FIDO2 authenticator (`SoftwareAuthenticator`) in place of the
YubiKey. If OpenSSH's `sshd` is installed, `OpenSshCrossCheckTest` also runs the client against a
real `sshd`, started as the current user on a random port; it is skipped otherwise. These tests,
and the key file tests, run twice: once on sshj, which the app ships, and once on MINA's SSH client,
which exists only in the tests to prove that Caret's own SSH interface (`ssh/port`) fits a second
library. Switching libraries would be a new backend and one line in `AppContainer`. The terminal
engine runs in the JVM tests too: input, selection, search, an OSC 52 copy from a live server
reaching the clipboard, inline images filtered out, and pixel-size reports. The database and clipboard tests run on the JVM through
[Robolectric](https://robolectric.org/), which downloads an Android runtime jar on its first run. The Keystore, biometric and crypto-provider tests
(`app/src/androidTest`) are instrumented and need a real device.

The app leans on the Android platform rather than libraries: the platform's SQLite, its
`BiometricPrompt`, its crypto providers and Keystore, and a hand-wired object graph instead of a
DI framework. Bouncy Castle is registered last, as the fallback for what the platform lacks
(Ed25519, X25519 and chacha20-poly1305 for SSH). The OpenSSH formats (keys, certificates,
signatures, known_hosts, the agent protocol) are Caret's own code; the SSH library does only the
transport, logins, channels and key file decryption. The runtime libraries are Jetpack Compose, sshj,
Bouncy Castle, kotlinx.coroutines, the SLF4J API and Yubico's yubikit (for security keys).

For a local R8 check without the release key:

```sh
./gradlew assembleRelease -Pcaret.allowDebugSignedRelease=true
```

Releases are built and signed by GitHub Actions from a version tag: see
[docs/RELEASING.md](docs/RELEASING.md).

## Credits

Caret started from Shellwave by [LordOfPolls](https://github.com/LordOfPolls) and the
[Shellwave contributors](https://github.com/LordOfPolls/Shellwave/graphs/contributors). Its
foundation is theirs: the session and reconnect handling, the credential vault, host-key trust,
ProxyJump and agent forwarding, the terminal view and the first tests. Thank you.

Caret is not affiliated with or endorsed by the Shellwave project. Please report Caret's bugs
[here](https://github.com/zcecc22/caret/issues), not upstream.

Caret also builds on:

- [Termux](https://github.com/termux/termux-app): the terminal emulator engine (a dependency) and
  the renderer `TerminalRenderer.kt` is ported from.
- [Selenized](https://github.com/jan-warchol/selenized) by Jan Warchoł: the colour palette.
- [sshj](https://github.com/hierynomus/sshj): the SSH protocol, with
  [Bouncy Castle](https://www.bouncycastle.org/) as the fallback crypto provider.
- [Material Symbols](https://github.com/google/material-design-icons): the icons.
- The fonts and libraries listed in [`NOTICE`](NOTICE), each under its own licence.

### What Caret improves on

- **Security keys:** FIDO2 keys such as a YubiKey over USB and NFC, `ed25519-sk` and `ecdsa-sk`,
  resident keys read off the key, PIN for `verify-required` keys, and forwarding through the agent
  with a touch prompt that names the host asking.
- **Certificates:** OpenSSH user certificates for every key type, Ed25519 included, sent exactly
  as the CA signed them.
- **Its own SSH layer:** keys, certificates, signatures, known_hosts and the agent protocol are
  Caret's own code behind an interface (`ssh/port`); the SSH library (sshj) only carries the
  connection, and every live test also runs on a second library (Apache MINA) to keep it that way.
- **Platform first:** Room, Hilt, androidx.biometric, Material Icons and slf4j-android replaced by
  the platform's SQLite (with an integrity-checked schema), a hand-wired container, the platform
  `BiometricPrompt`, Material Symbols and an in-app log binding. Platform crypto providers come
  first, Bouncy Castle only for what the platform lacks.
- **Reliability:** dead connections noticed (both SSH libraries' default keepalive expects no
  answer, so a silently dropped session stayed "connected" for many minutes), sessions probed when
  the network changes, a 15 s connect timeout, biometric prompts serialised (two quick
  confirmations no longer fail a signature), jump hosts closed when a tab closes, refused
  reconnects stop retrying, and end-to-end tests against an in-JVM server, the real OpenSSH
  `sshd` and a faulty network (silent drops, resets, unanswered connects).
- **Terminal engine and build:** Termux's current engine taken unmodified as a pinned
  dependency instead of a frozen copy, and every dependency checked against a SHA-256 at build
  time.
- **Design:** Selenized Dark throughout, a single key row, one terminal profile, a new icon.
- **Removed:** scripts and automation, widgets and tiles, SFTP and the remote editor, port
  forwarding, the reachability probe, config import/export, the fold/split layout, themes, the
  tmux-backed resilient session (run tmux or screen on the server instead),
  billing, and upstream's store and release tooling (replaced by a tag-driven GitHub release).

## Terminal engine

The engine is termux-app's `terminal-emulator` module, unmodified, taken as a dependency that
JitPack builds at a pinned commit (Termux no longer tags library releases). The build checks it
against a SHA-256 in `gradle/verification-metadata.xml`, like every other dependency.
`TerminalRenderer.kt` is a Kotlin port of upstream's `TerminalRenderer.java`. Caret doesn't draw
images: it removes Sixel and iTerm2 inline images from the server's output before the engine
sees them, so a large or hostile image can't stall the app or run it out of memory.

## Licence

GPLv3, see [`LICENSE`](LICENSE). Caret is a modified version of Shellwave; [`NOTICE`](NOTICE) has
the attribution for Shellwave, the Termux engine, the bundled fonts and the libraries.
