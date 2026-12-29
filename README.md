<p align="center">
  <img src="docs/logo.svg" width="112" height="112" alt="Caret SSH logo: a cyan prompt chevron and cursor on dark teal">
</p>

<h1 align="center">Caret SSH</h1>

<p align="center">
  <a href="https://github.com/zcecc22/caret/actions/workflows/ci.yml"><img src="https://github.com/zcecc22/caret/actions/workflows/ci.yml/badge.svg?branch=main" alt="CI status"></a>
  <a href="https://github.com/zcecc22/caret/actions/workflows/release.yml"><img src="https://github.com/zcecc22/caret/actions/workflows/release.yml/badge.svg" alt="Release workflow status"></a>
  <a href="https://github.com/zcecc22/caret/releases"><img src="https://img.shields.io/github/v/release/zcecc22/caret?include_prereleases&sort=semver&label=release&labelColor=103c48&color=41c7b9" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/zcecc22/caret?labelColor=103c48&color=4695f7" alt="Licence: GPLv3"></a>
  <img src="https://img.shields.io/badge/Android-12%2B-75b938?labelColor=103c48" alt="Android 12 or later">
</p>

<p align="center"><b>An SSH client for Android that keeps you in control of your credentials.</b></p>

Caret SSH connects your phone or tablet to your servers. It is a full terminal, with your keys and
passwords encrypted on the device, built around one idea: a key should be used only when you know what
for, and agree.

[Install it](#install) on Android 12 or later. It is a fork of
[Shellwave](https://github.com/LordOfPolls/Shellwave), and isn't affiliated with it ([credits](#credits)).

## Why this matters now

Your servers used to run what you typed. Now AI agents and other automated tools run commands there
too, and those commands use credentials: to push code, sign commits or log in to the next machine. A
key file on the server can be read and copied by anything running under your account, and you may
never find out.

With Caret, the key stays on your phone. A program on the server can ask to use it, through SSH agent
forwarding, and you decide:

```text
Sign In to github.com?
Requested by nas

Username: git
Key: laptop

Command, as reported by nas:
git push github main
```

- **There is no key on the server to steal.** The server gets a signature, never the key. A key made in
  the phone's security chip can't be copied at all, not even by Caret. FIDO2 security keys such as a
  YubiKey work too.
- **You see each request.** What it is for, which server asks and the command behind it. The destination
  is named only when that host's own signature proves it.
- **You approve each one.** New keys ask for your fingerprint every time, and no approval covers the
  next request. A key in the security chip can have the chip itself refuse to sign without it.
- **You are told when one waits.** With Caret in the background, a request shows as a notification and
  waits a minute for you to open Caret and answer it there.
- **You can look back.** A history on the phone lists what each key was asked to sign, and what each open
  session asked for.
- **You can take your keys back.** Stop forwarding with one tap, and the session stays open so you can see
  what the program does next. When you refuse a request, Caret offers it right there.
- **You choose what is offered.** Forwarding is off until you turn it on for a server, and then offers
  only the keys you pick.

### What it doesn't do

Caret controls your keys, not the AI agent. Whatever runs on a server can still do anything your account
there can do. An approved login opens a connection, and what is done with it is up to the server. The
command is what the server reports, so a hacked server can lie about it, but it can't fake a proven
destination. [What Caret protects, and what it doesn't](docs/SECURITY-MODEL.md) has the full list.

### Check it yourself

- [Rebuild the APK](#check-what-you-install) from this source and compare it with the published one.
- [Verify a key's proof](#check-a-keys-proof) that it was made in secure hardware.
- Read [each promise](docs/SECURITY-MODEL.md) next to the test that checks it.

There are no accounts, analytics or ads. Caret is free software under the GPLv3. It hasn't been
audited by an outside party, and it is developed with the help of an AI coding assistant.

## Screenshots

<p>
  <img src="docs/screenshots/terminal-session.png" width="200" alt="A live SSH session: the terminal in Selenized colours, edge to edge, with the key row below">
  <img src="docs/screenshots/home-sessions.png" width="200" alt="Servers: open sessions with a live preview of each screen, and servers as tiles">
  <img src="docs/screenshots/host-editor.png" width="200" alt="The server editor for a new server">
  <img src="docs/screenshots/keys.png" width="200" alt="Keys: each key with its fingerprint, signature confirmation and copy or share">
  <img src="docs/screenshots/settings.png" width="200" alt="Settings on one page: the terminal with a live preview, font and font size, then trusted host keys">
</p>

Rendered by the app's own UI tests with sample servers and keys. The sessions are real SSH
connections to Caret's test server, with scripted shell output. The key row sits above the
system keyboard, which the tests can't draw.

<!-- gallery:start -->
<details>
<summary>All screens (44)</summary>

<table>
<tr><td align="center" valign="top"><img src="docs/screenshots/home-sessions.png" width="240" alt="Servers, with open Sessions"><br><sub>Servers, with open Sessions</sub></td><td align="center" valign="top"><img src="docs/screenshots/home-servers.png" width="240" alt="Servers, alphabetical"><br><sub>Servers, alphabetical</sub></td><td align="center" valign="top"><img src="docs/screenshots/home-empty.png" width="240" alt="First start"><br><sub>First start</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/home-host-menu.png" width="240" alt="A server’s menu (long-press)"><br><sub>A server’s menu (long-press)</sub></td><td align="center" valign="top"><img src="docs/screenshots/home-session-menu.png" width="240" alt="An open Session’s menu (long-press)"><br><sub>An open Session’s menu (long-press)</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-delete-host.png" width="240" alt="Deleting a server"><br><sub>Deleting a server</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/terminal-session.png" width="240" alt="A live Session"><br><sub>A live Session</sub></td><td align="center" valign="top"><img src="docs/screenshots/terminal-session-sheet.png" width="240" alt="Sessions, from the first key of the key row"><br><sub>Sessions, from the first key of the key row</sub></td><td align="center" valign="top"><img src="docs/screenshots/terminal-scrolled-back.png" width="240" alt="Scrolled back"><br><sub>Scrolled back</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/terminal-reconnecting.png" width="240" alt="Reconnecting after a drop, with the old screen still readable"><br><sub>Reconnecting after a drop, with the old screen still readable</sub></td><td align="center" valign="top"><img src="docs/screenshots/terminal-failed.png" width="240" alt="A connection that failed"><br><sub>A connection that failed</sub></td><td align="center" valign="top"><img src="docs/screenshots/host-editor.png" width="240" alt="A new server"><br><sub>A new server</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/host-editor-existing.png" width="240" alt="Editing a server"><br><sub>Editing a server</sub></td><td align="center" valign="top"><img src="docs/screenshots/host-editor-sign-in-menu.png" width="240" alt="Sign-in methods"><br><sub>Sign-in methods</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-discard-changes.png" width="240" alt="Leaving with unsaved changes"><br><sub>Leaving with unsaved changes</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/keys.png" width="240" alt="Keys"><br><sub>Keys</sub></td><td align="center" valign="top"><img src="docs/screenshots/keys-hardware.png" width="240" alt="A Key whose fingerprint the security chip enforces"><br><sub>A Key whose fingerprint the security chip enforces</sub></td><td align="center" valign="top"><img src="docs/screenshots/keys-empty.png" width="240" alt="No Keys yet"><br><sub>No Keys yet</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/keys-add-menu.png" width="240" alt="Adding a Key"><br><sub>Adding a Key</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-generate-key.png" width="240" alt="Generating a Key"><br><sub>Generating a Key</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-import-key.png" width="240" alt="Importing a Key"><br><sub>Importing a Key</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/keys-key-menu.png" width="240" alt="A Key’s menu"><br><sub>A Key’s menu</sub></td><td align="center" valign="top"><img src="docs/screenshots/install-keys.png" width="240" alt="Adding a Key to servers, or removing it"><br><sub>Adding a Key to servers, or removing it</sub></td><td align="center" valign="top"><img src="docs/screenshots/install-keys-paste.png" width="240" alt="Adding, removing or replacing with a pasted authorized_keys file"><br><sub>Adding, removing or replacing with a pasted authorized_keys file</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/dialog-replace-keys.png" width="240" alt="Replacing the Keys on servers"><br><sub>Replacing the Keys on servers</sub></td><td align="center" valign="top"><img src="docs/screenshots/session-signatures.png" width="240" alt="What one Session asked your Keys to sign"><br><sub>What one Session asked your Keys to sign</sub></td><td align="center" valign="top"><img src="docs/screenshots/signature-history.png" width="240" alt="Signature History: what a Key signed, for which Host and command"><br><sub>Signature History: what a Key signed, for which Host and command</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/dialog-rename-key.png" width="240" alt="Renaming a Key"><br><sub>Renaming a Key</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-delete-key.png" width="240" alt="Deleting a Key"><br><sub>Deleting a Key</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-remove-unused.png" width="240" alt="Removing Unused Keys"><br><sub>Removing Unused Keys</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/settings.png" width="240" alt="Settings: one page, the terminal first"><br><sub>Settings: one page, the terminal first</sub></td><td align="center" valign="top"><img src="docs/screenshots/settings-font-menu.png" width="240" alt="Font family"><br><sub>Font family</sub></td><td align="center" valign="top"><img src="docs/screenshots/settings-known-hosts.png" width="240" alt="Settings: trusted Host Keys"><br><sub>Settings: trusted Host Keys</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/settings-known-hosts-empty.png" width="240" alt="No trusted Host Keys yet"><br><sub>No trusted Host Keys yet</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-forget-host-key.png" width="240" alt="Forgetting a Host Key"><br><sub>Forgetting a Host Key</sub></td><td align="center" valign="top"><img src="docs/screenshots/settings-about.png" width="240" alt="Settings: About and licences"><br><sub>Settings: About and licences</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/dialog-host-key-new.png" width="240" alt="Trusting a new Host Key"><br><sub>Trusting a new Host Key</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-host-key-changed.png" width="240" alt="A changed Host Key"><br><sub>A changed Host Key</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-keyboard-interactive.png" width="240" alt="Keyboard-interactive login"><br><sub>Keyboard-interactive login</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/dialog-security-key-touch.png" width="240" alt="Security Key: touch"><br><sub>Security Key: touch</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-security-key-pin.png" width="240" alt="Security Key: PIN"><br><sub>Security Key: PIN</sub></td><td align="center" valign="top"><img src="docs/screenshots/dialog-stop-forwarding.png" width="240" alt="After refusing a request: stop Agent Forwarding, or keep it"><br><sub>After refusing a request: stop Agent Forwarding, or keep it</sub></td></tr>
<tr><td align="center" valign="top"><img src="docs/screenshots/dialog-resident-keys.png" width="240" alt="Keys stored on a Security Key"><br><sub>Keys stored on a Security Key</sub></td><td align="center" valign="top"><img src="docs/screenshots/components.png" width="240" alt="Design components"><br><sub>Design components</sub></td></tr>
</table>
</details>
<!-- gallery:end -->

## Install

Signed APKs are on [GitHub Releases](https://github.com/zcecc22/caret/releases), for Android 12
(API 31) or later. To get updates, point [Obtainium](https://github.com/ImranR98/Obtainium) at
`https://github.com/zcecc22/caret` and turn on "Include prereleases": 0.x versions are marked as
such on GitHub.

**Android may block or delay the installation.** Google now asks developers to register with their
identity, and phones in a growing number of countries refuse apps from those who haven't. Caret
isn't registered. Where that applies, you can still install it: go through Android's one-time steps
for unverified apps in its developer settings, or run `adb install caret-X.Y.Z.apk` from a computer.

### Check what you install

- **The signature:** each release page lists the signing certificate's SHA-256, which never changes.
  Compare it in [AppVerifier](https://github.com/soupslurpr/AppVerifier) or with
  `apksigner verify --print-certs caret-X.Y.Z.apk`.
- **Where it was built** (from v0.15.0): `gh attestation verify caret-X.Y.Z.apk -R zcecc22/caret`
  shows the commit and workflow, in a statement signed by GitHub.
- **That it is this source:** `tools/reproduce.sh X.Y.Z` builds the version again on your computer
  and compares it with the published APK, byte for byte except the signature.

### Check a key's proof

A key generated in Secure Hardware has **Share Proof** in its menu, unless the phone can't certify
keys. It shares the phone's certificates for that key. On a computer, with this repository:

```sh
tools/verify-key-proof proof.txt "ecdsa-sha2-nistp256 AAAA…"    # the key from authorized_keys
```

It checks them against Google's roots and revocation list, and says whether the key was made in the
security chip, whether the chip enforces a fingerprint, and which Android the phone ran. Keys made
before v0.17.0 have no proof.

## Features

### Keys and sign-in

- Keys generated in the phone's security chip or in software, keys imported from a file, passwords,
  and keyboard-interactive logins such as verification codes.
- FIDO2 security keys over USB or NFC ([how to use one](#security-keys)).
- OpenSSH user certificates with imported and generated keys and with security keys, but not with keys in
  the phone's security chip.
- Everything saved is encrypted with the Android Keystore, with optional biometric unlock.
- Add or remove one public key on many servers and leave the rest of each file as it is, or replace the whole
  file, from a saved key or a pasted `authorized_keys` file. A lost phone's key can be picked from those
  found on the servers. Caret shows which keys go and come on each server first, signs in again after the
  change, and puts the old file back if that fails. On OpenWrt it uses `/etc/dropbear` for root.
- Check many servers against the same keys without changing anything, to find the ones that are out of date
  or still let an old key in.
- For a Git signature the prompt shows the commit or tag itself, once its hash proves it is what gets signed.
- Agent forwarding tells a login, Git data and data it can't identify apart. Naming the destination needs
  OpenSSH 8.9 or later on the server. Showing the command needs a `ps` that lists arguments (Linux, macOS
  and the BSDs, not BusyBox).

### Connection

- Host keys are checked on the first connection, with the fingerprint shown. A changed key blocks the
  connection, also when the server presents a key type it never used before. There is no accept-all mode.
- Post-quantum key exchange with every server that offers one: `mlkem768x25519-sha256` (OpenSSH 9.9 and
  later) and `sntrup761x25519-sha512` (OpenSSH 9.0 to 9.8). Older algorithms only for the servers you
  allow them. The session sheet shows what was negotiated.
- Jump hosts (ProxyJump), also several in a row.
- Dropped connections reconnect on their own, and stop when the server refuses the login or its host key
  changes, with a notification that says so. A connection that silently died is noticed within a minute, and
  at once when the phone changes network. While it reconnects you see why the last try failed, and can retry at once. A failed one shows which step failed, and Retry uses the server's
  settings as they are now.
- Paste an `ssh` command or `ssh://` address into Hostname, and the port and username are filled in too.
- A session that must survive drops needs tmux or screen on the server: Caret opens a plain login shell.

### Terminal

- 256 colours and truecolour, wide characters, the alternate screen, 2,000 lines of scrollback.
- Touch made for tmux: drag to scroll, tap to click, pinch to zoom, hold to select text or paste.
- One key row (`⎋ ⇥ ⇤ ^ ⌥` and arrows), each key above a letter of a HeliBoard keyboard and the same
  size. Its first key opens the sessions and closes this one.
- Inconsolata, JetBrains Mono, Fira Code, Source Code Pro, Roboto Mono or your own font file, each with
  Nerd Font icons.
- A bell in the background becomes a notification that names the session and opens it.
- One dark palette and next to no settings. Open sessions show a live preview on the home screen.
- There is no SFTP and no port forwarding.

### Privacy

- No analytics, telemetry or crash reports. Caret connects only to the servers you add
  ([PRIVACY.md](PRIVACY.md)).
- Passwords, private keys and PINs stay out of screenshots and recordings, and other apps can't draw over
  Caret's dialogs. On Android 13 or later the recent apps screen doesn't show the terminal.
- Programs on the server can copy to the clipboard (OSC 52), but only from the session on screen, and can't
  read it.

Two things are covered by the tests but still to be confirmed on real hardware: security keys (the
tests use a software authenticator, not a YubiKey) and keyboard-interactive login against OpenSSH
with PAM.

## Security keys

Make the key on a computer with the YubiKey plugged in, as usual:

```sh
ssh-keygen -t ed25519-sk                                     # touch to sign
ssh-keygen -t ed25519-sk -O resident -O verify-required      # stored on the key, PIN to sign
```

Then get it into Caret, either way:

- **Import the key file**: Keys → Add → Import a Key, and pick `id_ed25519_sk`. The file holds only
  the key handle; the private key stays on the YubiKey.
- **Load it from the YubiKey** (resident keys only): Keys → Add → Load from Security Key, enter the
  YubiKey's FIDO2 PIN, and pick the keys to save. This needs a key with FIDO 2.1 credential
  management, such as a YubiKey 5 with firmware 5.2 or later.

When you connect, Caret asks you to plug the key in or hold it against the phone, then to touch it.
Keys made with `verify-required` ask for the PIN first, which goes to the key and is never stored.
A key that needs your hand doesn't reconnect on its own: retry from the session. Forwarded through
the agent, the key asks for a touch on each signature, and the prompt names the host asking and what
for.

## Security

[`docs/SECURITY-MODEL.md`](docs/SECURITY-MODEL.md) lists what Caret protects, the test behind each
promise, and what it can't protect against. To report a vulnerability, see
[`SECURITY.md`](SECURITY.md).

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
type, host-key trust, ProxyJump, agent forwarding and reconnects. Security keys are
tested the same way, with a software FIDO2 authenticator (`SoftwareAuthenticator`) in place of the
YubiKey. If OpenSSH's `sshd` is installed, `OpenSshCrossCheckTest` also runs the client against a
real `sshd`, started as the current user on a random port; it is skipped otherwise. These tests,
and the key file tests, run twice: once on sshj, which the app ships, and once on MINA's SSH client,
which exists only in the tests to prove that Caret's own SSH interface (`ssh/port`) fits a second
library. Switching libraries would be a new backend and one line in `AppContainer`. The terminal
engine runs in the JVM tests too: input, selection, an OSC 52 copy from a live server
reaching the clipboard, inline images filtered out, and pixel-size reports. The database and clipboard tests run on the JVM through
[Robolectric](https://robolectric.org/), which downloads an Android runtime jar on its first run. The Keystore, biometric and crypto-provider tests
(`app/src/androidTest`) are instrumented: CI runs them on an emulator, together with a smoke test of
the shrunk build against a real `sshd` (`tools/device-tests.sh`).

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

Caret SSH started from Shellwave by [LordOfPolls](https://github.com/LordOfPolls) and the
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
- **Agent forwarding you can judge:** each request is read before it is signed, so the prompt names the
  destination (proven, through OpenSSH's session binding), the Git commit (proven by its hash) or the
  purpose, with the command behind it.
  Every request asks, and a history keeps what was signed.
- **Certificates:** OpenSSH user certificates for RSA, ECDSA, Ed25519 and security keys, sent
  exactly as the CA signed them.
- **Post-quantum and hardened crypto:** ML-KEM proven to negotiate, and `sntrup761x25519-sha512`
  added (sshj has no NTRU Prime), so OpenSSH 9.0 to 9.8 servers get a post-quantum exchange too.
  Caret's own algorithm policy drops what ssh-audit flags (NIST curves, group exchange, MACs
  without encrypt-then-MAC), with a per-server switch for old gear.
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
  dependency instead of a frozen copy, every dependency checked against a SHA-256 at build
  time, and releases anyone can rebuild and compare.
- **Design:** Selenized Dark throughout, a single key row, one terminal profile, a new icon.
- **Removed:** scripts and automation, widgets and tiles, SFTP and the remote editor, port
  forwarding, the reachability probe, config import/export, the fold/split layout, themes, the
  tmux-backed resilient session (run tmux or screen on the server instead),
  key enrolment, session logs, most terminal settings, billing, and upstream's store and release tooling (replaced by a tag-driven GitHub release).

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
