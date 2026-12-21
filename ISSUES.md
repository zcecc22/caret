# ISSUES: Caret pipeline

## Protocol
1. Take the first open (`[ ]`) issue in the lowest tier whose `Depends` are all `[x]`.
2. Implement it within its scope.
3. Run the gate (see `CLAUDE.md`).
4. When it passes: tick it `[x]`, add a one-line note, and add its message to **Proposed commits**.
5. If the gate still fails after two fix attempts: mark it `[!]` with the error, skip it and anything that depends on it, and continue.
6. **Never commit.** Device-only checks go to **Manual test checklist**.

Status: `[ ]` open · `[x]` done · `[!]` blocked

Tiers 0-5 (toolchain, removals, rename, features, finish, first bug sweep) are done and released
as v0.1.0. Their scopes and notes are in this file's git history (`git log -p -- ISSUES.md`).

---

## Tier 6: v0.1.1 hardening

### [x] T6.1 Test the client against a real SSH server
- Depends: none
- Scope: an in-JVM Apache MINA SSHD server for the unit tests, and a cross-check against the
  machine's own OpenSSH `sshd`.
- Acceptance: every login type, host keys, ProxyJump, agent forwarding, exec, enrolment and the
  session lifecycle run against a real transport in `testDebugUnitTest`, with no root, Docker or
  network.
- Note: `testing/TestSshServer.kt` (scripted logins incl. multi-round keyboard-interactive, echo
  shell recording PTY sizes, `/bin/sh` exec in a scratch home, `direct-tcpip`, agent forwarding,
  drops, host-key rotation), `testing/OpenSshServer.kt` (user-level `sshd` with `ForceCommand`,
  key login only, skipped without `sshd`), 7 `LiveServer*`/`OpenSsh*` test classes (49 tests).
  `CaptureTimeoutWatchdogTest` (needed an external container and `PromiscuousVerifier`) is replaced
  by `LiveServerRemoteExecTest`. CI installs `openssh-server`.

### [x] T6.2 Session and connection bugs
- Depends: T6.1
- Acceptance: each fix has a test that fails without it.
- Note: closing a tab while a jump host logs in no longer lets the chain finish into a hidden live
  session (hops are reachable by `disconnect()` while dialling). After `exit` the transport and jump
  hosts close at once. A resize while connecting reaches the server. Reconnect stops on a rejected
  login or a refused changed host key instead of retrying forever. A double tap on Retry starts one
  attempt. A database error after connecting no longer fails the session. `publish()` is
  synchronised. A close racing the reconnect loop cannot leave an orphan connection. `RemoteExec`'s
  timeout also closes a jump host that hangs. Keyboard-interactive passes every scripted exchange
  with sshj 0.50, so the TODO is replaced by a note; a PAM run on a device is still open.

### [x] T6.3 UI bugs
- Depends: none
- Note: "Stop logging" follows the connection after a reconnect. RSA generation and key parsing
  run off the main thread (host editor, Keys import, enrolment). Hostname and username are trimmed
  on save. Switching a host to its enrolled key deletes the orphaned password. A three-finger touch
  no longer crashes the gesture handler. Columns are computed from the real glyph advance.

### [x] T6.4 Leftover names and documentation
- Depends: none
- Note: upstream names and removed features (scripts, config import, port forwarding) are gone from
  UI text, comments and tests, except the PuTTY fixture comment covered by its MAC. The README has a
  logo (`docs/logo.svg`, the launcher icon's paths) and CI, release, version, licence and Android
  badges; release steps moved to `docs/RELEASING.md`. The `org.json` test dependency is gone.
  Workflows use `setup-android@v4` and `setup-gradle@v5` (Node 24; v6 would mean accepting Gradle's
  caching terms).

## Tier 7: Dependencies (from the side conversation on MINA and weak dependencies)

### [ ] T7.1 Evaluate Apache MINA SSHD as the client, replacing sshj
- Depends: none
- Scope: a spike, not a switch. Put a MINA `SshClient` behind the operations `SshConnection`,
  `ProxyChain`, `RemoteExec` and agent forwarding use (connect via a hop, verify host key, each auth
  method, PTY shell, window change, exec, agent channel), and run the `LiveServer*` and
  `OpenSshCrossCheckTest` suites against it. Compare: APK size and method count after R8, cold
  connect time, Ed25519 certificates (sshj ignores them), keyboard-interactive, Keystore-backed ECDSA
  signing without the `KeystoreCapableEcdsaSignature` provider workaround, the BouncyCastle setup,
  and the keep rules R8 needs.
- Acceptance: a written recommendation in this file (switch or stay, with the numbers). Switch only
  in a separate issue, if the suites pass unchanged and size and speed are acceptable.
- Note: MINA wants slf4j 2, which conflicts with the 1.7.36 pin (see T7.2); its test-only use
  already runs against the pinned 1.7 API.

### [ ] T7.2 Replace slf4j-android 1.7.36
- Depends: none (do it before T7.1 lands, if MINA is chosen)
- Scope: slf4j 1.7 is end of life and `slf4j-android` has had no release since 1.7.36. Move to
  slf4j 2.x with a small in-app `SLF4JServiceProvider` that forwards to `android.util.Log` (tag per
  logger, debug and trace off in release), and drop the global `slf4j-api` force in
  `app/build.gradle.kts`. Update `NOTICE`.
- Acceptance: the gate and the release build pass; sshj's log lines still reach logcat.

### [ ] T7.3 Drop material-icons-extended
- Depends: none
- Scope: the library is no longer developed; Google points to Material Symbols. Copy the 31 icons in
  use into `res/drawable` (or small `ImageVector`s in `ui/design`), drop the dependency, and its
  keep and `NOTICE` entries if any.
- Acceptance: the gate passes and every icon looks the same; the release APK is smaller or equal.

### [ ] T7.4 Remove the stale kotlinx-serialization pins
- Depends: none
- Scope: `kotlinx-serialization` is not used by the app. The forced 1.8.1 versions in
  `app/build.gradle.kts` were for the Room migration tests deleted in T2.1, and the catalogue's
  `kotlinx-serialization-json` library and `kotlin-serialization` plugin entries are unused. Remove
  all three if the build and the androidTest compile still pass without them.
- Acceptance: the gate passes and `./gradlew :app:compileDebugAndroidTestKotlin` still compiles.

### [ ] T7.5 Keep an eye on the held-back toolchain
- Depends: none
- Scope: Kotlin 2.4.21 (blocked on Hilt reading 2.5 metadata) and Compose BOM 2026.09.00 (needs
  platform `android-37.1`). Bump when unblocked; consider moving Hilt's annotation processing to
  KSP-only if a release supports it.
- Acceptance: the gate and the release build pass on the newer versions.

## Proposed commits
Committed as:
- `fix(ssh): close jump hosts on tab close and exit, stop retrying refused reconnects` (T6.1, T6.2)
- `fix(ui): keep key work off the main thread, fix logging, gesture and column bugs, drop upstream leftovers` (T6.3, T6.4 code)
- `docs: add the logo, build badges and release guide, trim ISSUES.md` (T6.4 docs, Tier 7)

## Manual test checklist
No adb on the build machine, so these need a phone. Install the release APK from GitHub Releases
(or a debug build from `app/build/outputs/apk/debug/`) on a fresh device or profile; it installs
next to upstream Shellwave without conflict.

**Basics**
- [ ] First launch: dark from the first frame (no white flash), Caret wordmark, empty host list.
- [ ] Add a host with a password and connect. Kill the app, reopen, connect again (the vault unlocks).
- [ ] Connect with an Ed25519 key, an RSA key and over ProxyJump.
- [ ] Keyboard-interactive against OpenSSH with PAM (e.g. a TOTP module): the prompts appear and
      the login succeeds (T6.2; only tested against the in-JVM server so far).

**Biometrics**
- [ ] Turn on biometric unlock for a key and connect: one "Unlock vault to connect" prompt, then connected.
- [ ] Key with biometric unlock *and* "confirm each signature": touch the sensor the instant each
      prompt appears, 10 connects in a row: all succeed, no "Signature refused". Repeat over ProxyJump.
- [ ] Cancel the signature prompt: the connect fails as declined, with no retry loop.
- [ ] Background the app while a signature prompt is up: the connect fails as cancelled, not declined.
- [ ] Biometric-protected password host, then add a fingerprint in system settings: connecting
      says a fingerprint was added; re-entering the password in the host editor saves.

**Sessions (T6.2, T6.3)**
- [ ] Open a host and rotate the phone or open the keyboard while it is still connecting: once
      connected, `stty size` shows the visible size.
- [ ] Start logging, drop the connection (airplane mode), let it reconnect: "Stop logging" is
      offered and works.
- [ ] Type `exit`: the tab shows disconnected, and `ss -tn` on the server shows no connection left.
- [ ] Change the password on the server, then drop the connection: the tab fails once with the
      password error and does not keep retrying.
- [ ] Close a tab while "Trust this host key?" is showing: the dialog disappears.
- [ ] Two sessions, one connected and one failed: switching tabs shows each one's own screen.

**Terminal input**
- [ ] The key row reads `ESC TAB S+TAB CTRL ALT PASTE ← → ↑ ↓` plus the keyboard toggle, with no
      scroll needed at 360dp. ESC, TAB, S+TAB (`ESC [ Z`), latched CTRL/ALT, arrow repeat and
      bracketed PASTE behave as in a desktop terminal.
- [ ] Touch the terminal with three fingers, lifting the first one first: no crash.
- [ ] At each font size, the rightmost column of `htop` or a long `ls -l` line is fully visible.
- [ ] Tap an `https://` link in output: Open is offered. Tap a `market://` link: only Copy.

**Keys and enrolment (T6.3)**
- [ ] Generate an RSA key in the host editor: the screen stays responsive and the button disables
      until the key appears.
- [ ] Enrol a key on a password host, then "Use this key for this host": the host signs in with the
      key, and the old password no longer exists (Keys tab unchanged, host editor shows the key).
- [ ] With forwarding on, run `ssh-add -l` on the host, then a `git commit -S` with a forwarded key.

**Platform**
- [ ] Launcher icon under circle/squircle masks and themed icons; notification icon while a session runs.
- [ ] Android 12 (API 31-33): a session starts its foreground service and connects.
- [ ] Android 16+/API 37: the local-network permission prompt appears and LAN hosts connect.

## Open follow-ups (for the user)
- `PRIVACY.md` has a generic contact; NOTICE names you as the copyright holder of the modifications.
- Ed25519 keys with a certificate are not supported by sshj (the host editor warns).
