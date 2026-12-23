# ISSUES: Caret pipeline

## Protocol
1. Take the first open (`[ ]`) issue in the lowest tier whose `Depends` are all `[x]`.
2. Implement it within its scope.
3. Run the gate (see `CLAUDE.md`).
4. When it passes: tick it `[x]`, add a one-line note, and add its message to **Proposed commits**.
5. If the gate still fails after two fix attempts: mark it `[!]` with the error, skip it and anything that depends on it, and continue.
6. **Never commit.** Anything that needs a device to verify is said in the issue's note.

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

## Tier 7: Dependencies, platform first

Goal: use the Android platform (minSdk 31, compileSdk 37.2) and the Kotlin standard library
wherever they do the job, above all for crypto and security code. Afterwards the runtime libraries
are Compose (BOM), activity-compose, kotlinx-coroutines, sshj, BouncyCastle (fallback provider
only) and slf4j-api. Versions as of 2026-12-21.

### [x] T7.1 Platform android-37.2, Compose BOM, coroutines, stale pins
- Depends: none
- Scope: `compileSdk { version = release(37) { minorApiLevel = 2 } }` in `app/` and
  `terminal-core/build.gradle.kts` (targetSdk stays 37). Set `platforms;android-37.2` in
  `.github/workflows/ci.yml` and `release.yml`, and in CLAUDE.md → Build. Compose BOM to 2026.12.00.
  Declare kotlinx-coroutines explicitly (`kotlinx-coroutines-bom` 1.11.0 +
  `kotlinx-coroutines-android`; the test library through the same BOM). Remove the forced
  kotlinx-serialization 1.8.1 versions and the catalogue's `kotlinx-serialization-json` and
  `kotlin-serialization` entries (unused since T2.1). Drop the unused `lifecycle-runtime-ktx` entry.
- Acceptance: the gate and the release build pass, and `:app:compileDebugAndroidTestKotlin`
  compiles.
- Note: compileSdk 37.2 in both modules and both workflows, Compose BOM 2026.12.00, coroutines
  1.11.0 through the BOM (declared, with `-android`), serialization pins and catalogue entries gone.
  Coroutines 1.11 resolves `Dispatchers.Main.immediate` when read, so `SessionAlerts`' scope is lazy
  (the JVM tests' no-op subclass never touches it).

### [x] T7.2 Replace slf4j-android with an in-app provider
- Depends: none
- Scope: sshj needs `slf4j-api` at runtime; `slf4j-android` 1.7.36 is end of life. Move to
  `slf4j-api` 2.0.20 with an in-app `SLF4JServiceProvider` (registered in `META-INF/services`) that
  forwards to `android.util.Log`: tag per logger, at most 23 characters, debug and trace off in
  release. Drop the `slf4j-api` force. Add a keep rule if R8 strips the provider. Re-check
  `unitTests.isReturnDefaultValues` and its comment. Update `NOTICE`.
- Acceptance: the gate and the release build pass; there is no "No SLF4J providers" warning; sshj's
  log lines reach logcat (needs a device).
- Note: `core/log/AndroidLogProvider` + `META-INF/services`, `slf4j-api` 2.0.20. R8 renames the
  provider and rewrites the services file to match (checked in the release APK and mapping), so no
  keep rule. `isReturnDefaultValues` is still needed (the provider calls `android.util.Log`). Device:
  sshj lines in logcat.

### [x] T7.3 Replace material-icons-extended with Material Symbols XML
- Depends: none
- Scope: replace the 28 icons with Material Symbols Outlined (weight 400, grade 0, 24 dp) vector
  drawables `res/drawable/ic_sym_*.xml`, from google/material-design-icons (Apache-2.0). Use
  `android:fillColor="@android:color/white"` so `Icon(painterResource(...), tint = ...)` takes the
  colour from the theme, and `android:autoMirrored="true"` where the icon was AutoMirrored. Same
  contentDescriptions. Drop the dependency and update `NOTICE`.
- Acceptance: the gate passes, no `androidx.compose.material.icons` import is left, and the release
  APK is smaller or the same size. Glyphs change slightly: check every screen on a device.
- Note: 31 icons (not 28: the count missed the AutoMirrored ones) as `ic_sym_*.xml`, the
  repository's own Android files with the theme tint stripped. Release APK +3.5 KB (R8 had already
  dropped the unused icons; resource entries cost a little). Device: check every screen's glyphs.

### [x] T7.4 Replace Hilt with manual DI, then Kotlin 2.5
- Depends: none
- Scope: Hilt 2.61 reads Kotlin metadata only up to 2.4, so it blocks Kotlin 2.5. Replace it with
  an `AppContainer` created in `CaretApplication.onCreate`, built lazily, one instance per current
  `@Singleton`. `DatabaseModule`'s `@Provides` move into it. `MainActivity` and `SessionService`
  read `(application as CaretApplication).container`. Remove `@Inject`, `@HiltAndroidApp`,
  `@AndroidEntryPoint`, the Hilt plugin, `hilt-android`, `hilt-compiler` and their catalogue
  entries. Bump Kotlin to 2.5.0, and KSP if Room still needs it and 2.3.16 doesn't run on 2.5.
  Update `NOTICE` and CLAUDE.md.
- Acceptance: the gate and the release build pass on Kotlin 2.5.0; `grep -ri 'dagger\|hilt' app/`
  finds nothing; the app starts and a session survives backgrounding (needs a device).
- Note: `AppContainer` (lazy singletons), `context.appContainer`; Kotlin 2.5.0 with KSP 2.3.16
  (KSP then went in T7.5). Device: start-up and a session surviving backgrounding.

### [x] T7.5 Replace Room with platform SQLite
- Depends: T7.4
- Scope: replace Room with `android.database.sqlite.SQLiteOpenHelper` (name and version 1 as
  today). The tables, columns and indices are exactly `app/schemas/.../1.json`'s `createSql`.
  `onCreate` runs that SQL; Room's leftover `room_master_table` stays untouched in existing installs.
  The DAOs become small classes in `core/db/` using `ContentValues`/`Cursor` inside transactions,
  keeping their public signatures (suspend through `Dispatchers.IO`). The `Flow` queries get an
  in-process invalidation signal: a per-table `MutableStateFlow` counter that each write bumps.
  `onUpgrade` and `onDowngrade` throw; they never drop tables or delete the file. Remove Room,
  room-ktx, room-compiler, the KSP plugin and `ksp {}`. Keep `1.json` as the frozen v1 reference.
- Tests: JVM tests with Robolectric (test-only; the stub android.jar has no SQLite):
  (a) a v1 database built from `1.json`'s SQL plus a `room_master_table` row, holding a host, a
  group and a credential blob, opens with the new helper and reads back byte for byte;
  (b) a database the helper creates fresh matches `1.json` (`PRAGMA table_info` and `index_list`);
  (c) the DAO behaviour `HostDaoDeleteTest` covers, moved from androidTest.
- Invariants: in CLAUDE.md, replace the Room notes with "schema v1 = `app/schemas/.../1.json`; a
  change bumps the version, adds an `onUpgrade` step and a test". `tools/check-invariants.sh` also
  bans `deleteDatabase` and `DROP TABLE` in `app/src/main`. Update `NOTICE`.
- Acceptance: the gate and the release build pass; `grep -r androidx.room app/src` finds nothing;
  installed over v0.1.0 with saved hosts and keys, the vault unlocks and the data is all there
  (needs a device).
- Note: `CaretDatabase` is a `SQLiteOpenHelper` (foreign keys and WAL on, as Room had them), DAOs
  are interfaces + `Sqlite*Dao`, `Flow`s re-query on a per-table counter bumped after each commit.
  Robolectric 4.18.1 (test-only) runs `CaretDatabaseV1Test` (schema text equals Room's `1.json`,
  fresh file matches a Room-built one pragma for pragma, a Room-written file opens and reads back)
  and `DaoTest` (replaces the androidTest `HostDaoDeleteTest`). Robolectric needs
  `@ConscryptMode(OFF)`, or it installs Conscrypt JVM-wide and breaks the sshj tests. No KSP left.
  Device: install over v0.1.0 with saved hosts and keys.

### [x] T7.6 Platform BiometricPrompt, drop androidx.biometric and fragment
- Depends: none
- Scope: `BiometricGate` uses `android.hardware.biometrics.BiometricPrompt`
  (`setAllowedAuthenticators`, `authenticate(CryptoObject, CancellationSignal, Executor, callback)`)
  with the same authenticators and Keystore keys (`ALIAS_DEFAULT`, `ALIAS_BIOMETRIC_WINDOWED`).
  `PromptSequencer` stays the only way to show a prompt, and its settle and spurious-cancel retry
  now map platform error codes. `FragmentActivity` becomes `ComponentActivity`; update the call
  sites (`CredentialVault`, `ProxyChain`, `AgentKeyResolution`, the keys and host screens). Remove
  `androidx.biometric` and `fragment-ktx`. Update the CLAUDE.md invariant to name the platform class.
- Acceptance: the gate passes. On a device: unlock, a windowed key, a per-signature confirm, cancel,
  lockout, and two prompts in a row.
- Note: platform `BiometricPrompt`, Cancel button mapped to `ERROR_NEGATIVE_BUTTON` (13, as
  androidx had it), "previous prompt gone" = its callback has arrived. `USE_BIOMETRIC` is now
  declared in the manifest (androidx merged it before); `USE_FINGERPRINT` is gone. Device: the full
  prompt list above.

### [x] T7.7 Foreground detection without lifecycle-process
- Depends: none
- Scope: replace `ProcessLifecycleOwner` (5 uses, for `SessionAlerts`' choice between a toast and
  a notification) with an `Application.ActivityLifecycleCallbacks` started-activity counter exposed
  as a `StateFlow<Boolean>`. Remove `lifecycle-process` and its catalogue comment.
- Acceptance: the gate passes, with a unit test for the counter; disconnect alerts show a toast in
  the foreground and a notification in the background (needs a device).
- Note: `service/AppForeground` + `AppForegroundTest`; the start-up key sweep runs on a plain
  process scope. Device: toast vs notification.

### [x] T7.8 Platform crypto first, BouncyCastle as fallback only
- Depends: T7.2
- Scope: stop `CaretApplication` from putting BC at provider position 1. Register it last, so that
  Conscrypt and AndroidKeyStore handle AES, GCM, SHA, HMAC, RSA, ECDSA, ECDH and SecureRandom, and
  BC handles only what API 31 lacks (expected: Ed25519, X25519, chacha20-poly1305; check each).
  Configure sshj to look providers up through JCA order (`SecurityUtils.setRegisterBouncyCastle(false)`
  and no named provider) instead of naming "BC". In `ssh/KeyGenerator.kt`, replace BC's ASN.1
  classes with platform encodings (`Key.getEncoded()` PKCS#8/X.509, `KeyFactory`) where they cover
  the key type; keep BC only for Ed25519 if the platform can't do it. Check whether `bcpkix` is still
  needed (sshj's PEM/PKCS#8 reader) and drop it if not. Narrow the
  `-keep class org.bouncycastle.**` rule to what is still reached.
- Tests: an instrumented test (androidTest) that prints the provider serving each algorithm sshj
  negotiates and fails if BC serves one the platform offers. The JVM LiveServer tests still pass.
  JVM providers differ from Android's, so the device run is the real check.
- Acceptance: the gate and the release build pass; the release APK is smaller or the same size. On
  a device: connect with ed25519, ecdsa and rsa keys, curve25519 and ecdh kex, chacha20 and aes-gcm
  ciphers; ProxyJump; agent forwarding; import a passphrase-protected OpenSSH key.
- Note: `core/crypto/CryptoProviders`: BC last, sshj on JCA order, Ed25519/X25519 pinned to BC by a
  small provider at position 1, because sshj cannot encode a Conscrypt Ed25519 key (seen in the
  JVM tests when Robolectric put Conscrypt first). `KeyGenerator` needs no BC classes now (fixed
  RFC 8410 Ed25519 layout, hand-built P-256 PKCS8). `bcpkix` stays: sshj reads encrypted PEM with
  it. The BC keep rule stays whole: its provider maps algorithms to class names. Release APK
  10,752,980 bytes vs 11,655,319 at T7.1 (−902 KB, mostly Room, Hilt and biometric). Device: run
  `CryptoProvidersDeviceTest`, then the connection list above.

### [x] T7.9 An idiomatic schema
- Depends: T7.5
- Scope: there are no installs yet, so the schema needn't stay Room's v1. Redesign it as idiomatic
  SQLite, still `caret.db` at version 1: snake_case columns; `INTEGER PRIMARY KEY` rowids (no
  AUTOINCREMENT); a `host_agent_keys` join table (`ON DELETE CASCADE`, ordered by `position`) in
  place of `agentKeyIdsJson`; `group_id` a foreign key with `ON DELETE SET NULL` (drops
  `HostDao.clearGroup`); CHECKs on booleans, credential type and port; defaults; an index on every
  foreign key. `HostEntity.agentKeyIds` becomes a `List<Long>`. Remove `app/schemas/`, the Room
  comparison test and the JSON helpers; update CLAUDE.md's schema invariant.
- Acceptance: the gate passes; `CaretDatabaseSchemaTest` covers keys, delete rules, indices, checks
  and defaults; `DaoTest` covers agent key order, cascade and dropped ids.
- Note: done as scoped. The credential type CHECK is generated from `CredentialType.entries`. Saving
  a host with an agent key deleted meanwhile drops that id (`INSERT ... SELECT FROM credentials`)
  instead of failing. A v0.1.0 `caret.db` would not open (accepted: no installs). Device: a fresh
  install, add hosts, groups and keys, delete a group and a forwarded key.

## Tier 8: Security keys

### [x] T8.1 Sign in with an sk key from a YubiKey (USB and NFC, PIN)
- Depends: none
- Scope: `sk-ssh-ed25519@openssh.com` and `sk-ecdsa-sha2-nistp256@openssh.com` key files from
  `ssh-keygen` import like any key and sign through the security key. yubikit-android 3.4.0
  (`android`, `fido`) for USB/NFC and CTAP2. `ssh/fido/`: `Authenticator`, `YubiKitAuthenticator`,
  `FidoSigner` (sshj's `SecurityKeySigner`), `SecurityKeyGate` (connect/touch/PIN prompts, never
  stores the PIN), `YubiKeyDiscovery`. No schema change: an sk key is a `PRIVATE_KEY` recognised by
  its public key type; the per-signature fingerprint confirm is hidden for it. NFC permission,
  yubikit's unused activities removed from the manifest.
- Acceptance: the gate and the release build pass; `LiveServerSecurityKeyTest` (MINA, incl. a jump
  host) and `OpenSshCrossCheckTest` sign in with both types through a software authenticator.
- Note: done as scoped (agent forwarding of sk keys followed in T8.3), plus: the PIN is also asked when the key answers PIN_REQUIRED, or
  NO_CREDENTIALS for a resident key (credProtect 3); a security-key failure stops reconnect retries
  (each attempt needs a hand on the key). Passphrase-protected sk files work (the passphrase field
  stays). Release APK +99 KB. Device: import an `id_ed25519_sk` and sign in over USB-C and over NFC;
  a verify-required key asks for the PIN and a wrong one shows the retries left; ProxyJump; unplug
  or cancel mid-login fails cleanly; a reconnect with Caret in the background stops with "needs your
  security key".

### [x] T8.2 Load resident keys from the security key
- Depends: T8.1
- Scope: Keys → Add → "Load from security key": PIN, CTAP 2.1 credential management, keep the
  `ssh:*` credentials, write each as an OpenSSH key file (`OpenSshKeyWriter`, the layout
  `ssh-keygen -K` writes), pick which to save; already-saved keys can't be ticked.
- Acceptance: the gate passes; `ResidentKeyImportTest`, and `OpenSshKeyWriterTest` checks the files
  with sshj and with the local `ssh-keygen -y`.
- Note: done as scoped. yubikit doesn't report credProtect, so a downloaded key's file lacks the
  verify-required flag; the signer asks for the PIN when the key wants it. Device: "Load from
  security key" lists the YubiKey's resident keys, and one saved that way signs in.

### [x] T8.3 Agent forwarding of security keys
- Depends: T8.1
- Scope: offer sk keys through the forwarded agent (the agent answers sk sign requests through
  `FidoSigner`, with the touch prompt naming the remote host). Today they are left out of the
  host editor's list and the consent dialog.
- Acceptance: the gate passes; `LiveServerSessionTest` signs through a forwarded sk key.
- Note: done as scoped. sshj's sk signature already encodes the agent reply (signature, flags,
  counter), so `AgentKey.boundTo` only rebinds the key to a `FidoSigner` owned by the connection
  (ending forwarding cancels a waiting touch) and labelled "<key>, for the agent on <host>". The
  exclusions (`isForwardableKey`) are gone. Tests verify both key types' agent signatures with
  sshj, and that an off-screen refusal fails the request but keeps the session. Device: from a
  forwarded session, `ssh` onward (or `git commit -S`) with an sk key asks for a touch naming the
  host; with Caret in the background the request is refused.

## Tier 9: Look

### [x] T9.1 A pink caret and a magenta accent
- Scope: the logo's cursor (launcher icon, `docs/logo.svg`, wordmark) becomes Selenized magenta,
  and magenta becomes the theme's tertiary: the selected bottom-navigation tab and latched
  CTRL/ALT in the key row. Status colours (green/yellow/red) and cyan `primary` stay.
- Acceptance: the gate passes; no brand use of yellow is left.
- Note: done as scoped. Device: the launcher icon (adaptive and themed), the wordmark, the selected
  tab, and CTRL latched in the key row.

## Tier 10: Caret's own SSH layer (sshj behind a port, MINA proving the swap)

Goal: switching the SSH library is a new backend plus one line in `AppContainer`. Format and policy
(wire codec, public keys, certificates, known_hosts, agent protocol, signing) are Caret's own,
library-free code; only the transport, auth exchange, channels and private key file decoding sit
behind `ssh/port`. sshj lives only in `ssh/sshj/`; a MINA client backend in the test sources runs
the live-server tests too.

### [x] T10.1 `ssh/wire`: public keys, certificates, public key lines
- Depends: none
- Scope: `SshWire` (reader/writer), `SshPublicKey` (blob, type, `toJca`, line, fingerprint),
  `SshCertificate` (minimal parse). Replace every `Buffer`/`KeyType` use outside sshj
  (`KeyImport`, `KeyGenerator`, `HostKeyVerifier`, `HardwareKey`, `AgentForwarding`,
  `AddEditHostScreen`, `OpenSshKeyWriter`).
- Acceptance: the gate passes; public key lines and fingerprints are byte-identical to before for
  every key type (tested against sshj's encoding and `ssh-keygen`).
- Note: done. `SshWire` (RFC 4251, mpint zero as the empty string), `SshPublicKey` (rsa, ecdsa
  p256/384/521, ed25519, both sk types, certificates of each; full layout check), `SshCertificate`.
  Key generation, key import lines, fingerprints, the Keys screen and the certificate picker use
  them; the picker now matches a certificate to its key by the key it certifies, so it no longer
  needs sshj or the private key's certificate load. Keys sshj produced cross the line through
  `ssh/sshj/SshjKeys.kt`. `HostKeyVerifier` (T10.2), `AgentForwarding` and `HardwareKey` (T10.3)
  still use sshj types. `SshPublicKeyTest` checks the encoding against sshj's and `ssh-keygen -l`.

### [x] T10.2 `ssh/knownhosts`: own known_hosts
- Depends: T10.1
- Scope: parse and write known_hosts (plain, `[host]:port`, hashed `|1|`, `@revoked`,
  `@cert-authority` kept but unused) under `TofuKnownHostsVerifier`, `listKnownHosts`,
  `removeKnownHost`.
- Acceptance: the gate passes; `KnownHostsStoreTest` and `HostKeyRevokeTest` pass unchanged; a file
  hashed by `ssh-keygen -H` matches.
- Note: done. `ssh/knownhosts/KnownHosts.kt` ports sshj's rules one for one (lowercased host,
  `[host]:port` off port 22, comma lists with `!`, `*`/`?`, hashed `|1|`, a revoked key refused
  outright, CA lines trusting certificates they signed, unparseable lines kept verbatim);
  `TofuKnownHostsVerifier` is now a `ssh/port/HostKeyCheck` and reaches sshj through
  `ssh/sshj/SshjHostKeyVerifier`. The two tests changed only in how they write fixture lines and
  pass keys (`SshPublicKey`); their assertions are unchanged. `KnownHostsTest` adds patterns, broken
  lines, markers and a file hashed by `ssh-keygen -H`. Device: a known host, a new host (TOFU) and
  a changed key behave as before.

### [x] T10.3 `ssh/sign` and `ssh/agent`: Caret's signers
- Depends: T10.1
- Scope: `SshSigner` with `JcaSigner`, `KeystoreSigner`, `FidoSigner` (whole sk blob),
  `CertificateSigner`; the biometric gate and security-key binding as decorators; the agent
  protocol on `SshWire` and `SshSigner`. sshj consumes signers through `SshjSigning`.
- Acceptance: the gate passes; agent and login signatures verify for every key type.
- Note: done. `ssh/sign/SshSigner.kt`: `JcaSigner` (software and Keystore keys alike: a
  provider-less `Signature` picks AndroidKeyStore at `initSign`, so `KeystoreCapableEcdsaSignature`
  is gone), `CertificateSigner`, `verifySshSignature`; `FidoSigner` builds the whole sk signature
  from an `SkKey`; the biometric gate wraps any signer. The agent speaks `SshWire` and signs through
  signers. sshj gets them via `ssh/sshj/SshjSigning.kt`: its own algorithm choice is kept, the
  signature it creates asks the signer, and the key goes on the wire as Caret's exact blob. That
  fixed two certificate bugs: sshj re-encoded a certificate from its parsed fields (not what the CA
  signed, so every server rejected it), and dropped the certificate of an ed25519 key; the warning
  about the latter in the host editor is gone. New: `SshSignerTest` (every algorithm, verified by
  sshj and by Caret), a certificate login per key type against MINA, and against the real `sshd`
  with certificates `ssh-keygen -s` made. Key files are decoded through `ssh/port/KeyFormats`
  (`SshjKeyFormats`), pulled forward from T10.5. Device: log in with a Keystore key, a key with a
  certificate, and a YubiKey; agent signing.

### [x] T10.4 `ssh/port` and `ssh/sshj`: the client port
- Depends: T10.3
- Scope: `SshBackend`, `SshClient`, `SshTunnel`, `SshShell`, `SshExec`, `HostKeyCheck`,
  `AgentHandler`, `Prompter`, neutral errors; `SshjBackend`. `SshConnection`, `RemoteExec`,
  `ProxyChain`, `SshAuth`, `SessionManager`, `KeyboardInteractiveGate`, `ConnectFailure` move onto
  it; `AppContainer` owns the backend.
- Acceptance: the gate passes; no sshj import outside `ssh/sshj/` except key file decoding.
- Note: done. `ssh/port/SshBackend.kt`: `SshBackend`, `SshClient` (connect, connectVia, the three
  logins, banner, tunnel, shell with an optional `AgentHandler`, exec), `SshShell`, `SshExec`,
  `SshTunnel`, `Prompter`, and the neutral `SshAuthFailed(rejected)` / `SshHostKeyRejected`, which
  `ConnectFailure` matches instead of sshj types and its "Exhausted..." string (now read only inside
  the backend). `ssh/sshj/SshjBackend.kt` implements it; the agent channel classes moved to
  `ssh/sshj/SshjAgent.kt`. `AuthMethod.KeyboardInteractive` holds a `Prompter`. `AppContainer.sshBackend`
  is the one place the library is named; `SessionManager`, `SshConnection`, `RemoteExec` and
  `ProxyChain` get it passed in. Tests use `testing/testBackend`. Device: connect, ProxyJump, agent
  forwarding (accepted and refused), keyboard-interactive, resizing, a host key prompt.

### [x] T10.5 `KeyFormats`: private key files behind the port
- Depends: T10.4
- Scope: `KeyFormats.decode` / `isEncrypted`, `SshjKeyFormats`; `KeyImport`, `SecurityKeys`,
  `CredentialVault`, `KeyImportError`, `CryptoProviders` stop importing sshj.
- Acceptance: the gate passes; no sshj import outside `ssh/sshj/`.
- Note: done. Every decode takes the backend's `KeyFormats` explicitly: `keyFormats.publicKeyLineOf`,
  `.signerFor`, `.agentKeyFrom`, `.resolveAgentKeys`; the key screens get it as a parameter, the
  connection code from its backend. sshj's `SecurityUtils` setup moved from `CryptoProviders` to
  `ssh/sshj/SshjConfig.kt` (once, before sshj's first use; tested in `SshjConfigTest`), and the
  sshj fallback in `sha256Fingerprint` is gone. `isEncrypted` wasn't needed: nothing asks before
  decoding, a wrong or missing passphrase is `KeyDecryptionFailed`. Outside `ssh/sshj/`, only
  `AppContainer` names sshj (`SshjBackend`). Device: import a key (plain, encrypted, PuTTY), and
  agent forwarding with a stored key.

### [x] T10.6 MINA test backend
- Depends: T10.5
- Scope: `MinaBackend`, `MinaClient`, `MinaKeyFormats` in the test sources (`sshd-putty` test-only);
  the live-server and key format tests run on both backends; any MINA gap is a named skip.
- Acceptance: the gate passes with both backends.
- Note: done. `app/src/test/.../ssh/mina/`: `MinaBackend` (MINA's client; it signs through an
  `SshAgent` over Caret's signer, serves agent channels to the `AgentHandler`, reaches the next
  hop through a loopback relay, and reports a stream that ends without the server's EOF as a lost
  connection) and `MinaKeyFormats` (MINA's readers plus `sshd-putty`; sk key files read by hand,
  as MINA has no reader for them). `testing/EachBackend` runs the 8 live test classes and the new
  `KeyFormatsContractTest` once per backend: 498 unit tests, one skipped, the agent refusal on MINA
  (its client sends `auth-agent-req` without want-reply, so it never hears a refusal).

### [x] T10.7 Close-out
- Depends: T10.6
- Scope: the import invariant in `tools/check-invariants.sh`, CLAUDE.md, README test paragraph,
  release-build size check.
- Acceptance: the gate and the release build pass.
- Note: done. `tools/check-invariants.sh` refuses sshj outside `app/src/main/.../ssh/sshj/` and
  MINA outside the unit test sources. CLAUDE.md describes `ssh/port`, `sshj`, `wire`,
  `knownhosts`, `sign` and the two-backend tests; the README's testing paragraph and features say
  the same (certificates for any key, Ed25519 included). Release build passes R8; the APK is
  10,900,972 bytes, 16 KB over v0.3.2.

## Tier 11: leave session persistence to client and server

### [x] T11.1 Remove the tmux resilient session
- Scope: the host editor's "Resilient session" switch, `RESILIENT_SESSION_BOOTSTRAP`, the
  `resilientSession` field (host, spec, `connect`), the `resilient_session` column, tests, docs.
- Acceptance: the gate passes; no tmux integration left.
- Note: done. Caret opens a plain login shell; the README points to tmux or screen set up on the
  user's side. The column left version 1 in place with no migration (the user's call: 0.x schema
  changes need none, now in CLAUDE.md); a database that still has it keeps it unused. Device:
  connect to a host saved before this change, and edit and save it.

## Tier 12: the terminal engine as a dependency

### [x] T12.1 Terminal engine as a pinned Termux dependency
- Scope: replace the vendored `terminal-core` (12 files from termux-app at `3df69d1`) with
  `com.github.termux.termux-app:terminal-emulator:e61a5bec9c` from JitPack; JitPack limited to that
  group; Gradle dependency verification (SHA-256) for every dependency; `libtermux.so` left out of
  the APK; Caret adapted to the full `TerminalSessionClient`; image cells left blank by the renderer.
- Acceptance: the gate and the release build pass; no vendored code; a wrong checksum fails the
  build; engine behaviour that calls Android is tested on the JVM.
- Note: done. Picks up upstream's fixes since August (line-wrap reset, control-argument limit, OSC
  52 size, SysRq) and image parsing. JitPack's Gradle module file names a plain `.aar` it never
  stores, so the repository reads the POM and the app asks for the `release` classifier. New
  tests: `LiveServerTerminalTest` (OSC 52 from the remote reaches the clipboard, Robolectric) and
  `TerminalImageCellTest` (an inline image becomes image cells; native graphics). The engine stubs
  moved to `testing/TerminalFakes.kt`. `check-invariants.sh` takes no argument any more: its only
  range-based rule was the vendored-copy one. Device: a session renders; typing, the key row,
  resize, search and selection work; OSC 52 copy from tmux or vim reaches the clipboard; the bell
  fires; an image (e.g. `imgcat`) leaves a blank area rather than coloured noise.
- Follow-up: v0.6.0's CI and release failed on six BOM/parent-POM checksums missing from
  `verification-metadata.xml`, which had been generated from a warm Gradle cache. Regenerated
  from an empty Gradle home and confirmed with a second one; CLAUDE.md now says to do that.

## Tier 13: fixes from a deep bug search

### [x] T13.1 Keep inline images away from the engine
- Scope: upstream's engine buffers an iTerm2 (OSC 1337) or Sixel image of up to 100 MB or more and
  decodes it on the main thread; Caret never draws images. `terminal/ImageSequenceFilter` drops both
  from the shell output before `emulator.append`, keeping state across reads.
- Acceptance: images never reach the engine, everything else passes byte for byte, a long image
  costs no memory.
- Note: done. The filter follows OSC, DCS and APC strings as the engine reads them, so an introducer
  inside a title or an APC is left alone; CAN and SUB abort, as in the engine. The session log keeps
  the raw bytes. Tests: `ImageSequenceFilterTest` (every split point, 8 MB unterminated image) and
  `LiveServerTerminalTest` (an inline image from a live server leaves no image cells). Device:
  `imgcat` of a large image keeps the UI responsive and memory flat.

### [x] T13.2 Keyboard paste gets bracketed paste and escape stripping
- Scope: the IME's own paste (clipboard chip, long-press Paste) arrived as typed text and went to the
  server raw, so pasted lines ran on arrival and ESC/C1 bytes passed through.
- Acceptance: such text goes through `emulator.paste()`; typing and Enter are unchanged.
- Note: done. `isPasteLike` (`terminal/TerminalInput.kt`): several lines, or any ESC or C1 control.
  One trailing newline is still typing, since some keyboards commit a word and Enter together. A
  pending CTRL/ALT latch is spent, not applied. Tests: `IsPasteLikeTest`. Device: a Gboard clipboard
  paste of two lines into bash doesn't run them.

### [x] T13.3 The engine learns the real cell size
- Scope: the emulator was built with a 0x0 cell and `resize` skipped an unchanged grid, so CSI
  14t/16t pixel reports answered 0 for the whole session.
- Acceptance: reports give the measured cell size and follow a font change.
- Note: done. `connect` takes the cell size; `resize` also acts when only the pixels change, and
  now reads the emulator on Main. Test: `LiveServerTerminalTest`. Device: `printf '\e[16t'` reports
  the real cell size, and again after pinch-zoom.

### [x] T13.4 An engine failure ends one session, not the app
- Scope: the reader loop caught only `IOException`; anything else from `emulator.append` escaped
  into a scope with no handler and killed the process with every session.
- Acceptance: the session is reported dropped and reconnects; the app keeps running.
- Note: done. The reader catches `Exception` (cancellation rethrown) and reports an unclean drop;
  `SessionManager.managerScope` logs instead of crashing as a last resort. Test:
  `LiveServerTerminalTest` with an append that throws.

### [x] T13.5 Host certificates checked in Caret's code
- Scope: a `@cert-authority` line trusted any certificate naming the CA's key; the CA signature,
  type, principals and validity were left to sshj's default `verifyHostKeyCertificates`.
- Acceptance: Caret refuses a forged signature, a user certificate, another host or an expired
  window, whatever the backend checks.
- Note: done. `KnownHostsEntry.trusts(key, hostname)` checks as OpenSSH does (no principals means
  any host); `SshCertificate` keeps the signed bytes and the signature. Tests:
  `HostCertificateTrustTest` (hand-built certificates plus one from `ssh-keygen -h`). The check is
  in Caret's own verifier, so it's the same on every backend; a live forged-certificate test can't
  reach it on sshj, which refuses first.

### [x] T13.6 A stale failed attempt leaves the entry alone
- Scope: `attemptConnect`'s catch set `retryPointless` and dropped agent keys before checking the
  attempt was still current.
- Acceptance: only the current attempt writes them.
- Note: done. Test: `SessionManagerTest.aStaleAttemptFailingLate_leavesTheAgentKeysAlone`.

### [x] T13.7 Stale comments
- Note: done. `CredentialVault` and `AddEditHostScreen` no longer mention the removed config import.

## Tier 14: a Prompt-like redesign

Decisions (2026-12-22): Prompt-like feel; sans-serif chrome with mono only for machine text; one
home screen and no tab bar; Selenized Dark kept. Caret takes the feel, never Prompt's or ShellFish's
artwork, icons or branding. Screens are reviewed as PNGs rendered on Robolectric
(`testing/Screenshots.kt`, `-Pcaret.screenshots`).

### [x] T14.1 Foundation: type, shape, components
- Scope: `CaretTypography` (system sans, bold large titles), `CaretShapes` (20/14/10dp radii,
  pills), wired into `CaretTheme`; `LargeTitleBar`, `PillSearchField`, `GroupedSection` +
  `GroupedRow`, `HostBadge`; Compose UI test libraries for Robolectric, and the screenshot harness.
- Note: done. Mono was already limited to machine text (`MachineText`, the wordmark, key labels,
  the quick-connect field), so the font audit found nothing to move. `ui-test-junit4` and
  `ui-test-manifest` come from the Compose BOM; checksums regenerated from an empty Gradle home and
  confirmed from a second. Robolectric now reads merged resources (`isIncludeAndroidResources`),
  which Compose tests need for their activity. Tests: `HostBadgeInitialsTest`; `DesignScreenshots`
  (review only, skipped in the gate).

### [x] T14.2 Navigation: one home, no tab bar
- Scope: the four tabs and the bottom bar go; Home is the root and every other screen is pushed on
  one stack (`feature/nav/NavStack.kt`, replacing `AppDestination`). Keys and Settings open from
  Home's top bar and have back buttons. The Sessions list screen goes. Pushes and pops animate.
- Note: done. The terminal isn't animated: an animation composes the old and new screen together for
  a moment, and two live views of one session must not overlap. Home's live-session strip opens the
  terminal, whose rail switches sessions; the notification still opens the terminal. Unused
  `ic_sym_terminal` removed (lint). Tests: `NavStackTest` (replaces `AppDestinationTest`).
### [x] T14.3 Home: search with quick connect, live session cards, server tiles
- Scope: Home becomes a lazy grid under a collapsing "Servers" title: a pill search field that also
  quick-connects, open sessions as live cards, recents, then servers as tiles in groups.
- Note: done. The search field is always shown and replaces the separate quick-connect field; it
  offers "Connect to user@host" when the text has an `@` or matches no saved server (any word
  parses, so a saved name must find the server, not offer a new one). `LiveSessionCard` replaces
  `SessionCard` and the strip: status, uptime, and the last lines of the screen up to the cursor,
  live on the output tick; long-press for Reconnect/Close, which the removed Sessions list used to
  hold. `HostTile` replaces `HostCard` (badge, name, `user@host`, status while live; menu
  unchanged). Tiles are at least 160dp wide: two columns on a phone, more on wider windows.
  Explicit content colours, since bg_1 is also `surfaceVariant` and Material's default picked dim_0.
  Unused `ic_sym_dns` and `ic_sym_refresh` removed (lint). Tests: `HomeScreenTest` (tile tap,
  search filter, quick connect), `PreviewLinesTest`; `HomeScreenshots` (review: empty, servers, with
  live sessions against the test server). Device: scrolling and the collapsing title, the grid on a
  tablet or unfolded foldable.
### [x] T14.4 Terminal chrome: floating session header, rounded key row
- Note: done. The rail starts with a back button to Servers (the terminal is a push now, so back
  must be visible, not only the system gesture); session chips are sans-serif pill tabs, the
  selected one raised on bg_2, the others plain text; status square and agent marker kept, and
  the TalkBack tab semantics unchanged. Key row: rounded 8dp caps on the bg_1 strip, no dividers,
  44dp tall; a latched CTRL/ALT is tinted magenta (cap and label) instead of underlined, and still
  says "active". Labels 11sp so PASTE fits a 36dp cell. Keys, order and bytes unchanged
  (`KeyRowModel` untouched). Screenshot harness now draws on a themed `Surface`, as the app does.
  `TerminalChromeScreenshots` for review. Device: the rail with many sessions (scrolls, back and
  overflow stay put), key caps under a thumb, the IME and insets.
### [x] T14.5 Secondary screens on grouped sections
- Note: done. `ScreenScaffold` (new) gives every pushed screen the same collapsing large title,
  back and actions; `BackTopBar` is gone. Settings is two grouped sections of `GroupedRow`s
  (`SettingsRow` removed); Terminal settings groups Profile, Key row and Sessions; Trusted host
  keys has a pill filter and the entries in one grouped section; Licences uses grouped cards. Keys
  and the host editor take the new header; their cards and fields are unchanged. Section labels
  are small capitals everywhere. The Licences screen no longer says the engine is a vendored
  `:terminal-core` at an old commit: it names the JitPack module and its commit, read from the
  version catalogue through `BuildConfig.TERMUX_COMMIT`. No behaviour changes. `SettingsScreenshots`
  for review. Device: the collapsing title with the IME up in the host editor.
### [x] T14.6 Docs: CLAUDE.md design system
- Note: done. CLAUDE.md: layout (`home` as the one root, `nav` as the screen stack), and a "Layout
  and type" part of the design system (one root, sans chrome and mono machine text, shapes,
  grouped sections, the bg_1 content-colour rule, how to render review screenshots); magenta is no
  longer "selected nav". README: one line on the home screen in Features.

### [x] T14.7 Redesign follow-through: Keys, host editor, terminal search, stale wording
- Scope: the parts T14.5 left as they were.
- Note: done. `KeyCard` is a bg_1 tile-radius card with a cyan key badge; Rename and Delete moved
  into an overflow menu ("More for <name>"), Delete in the error colour. `CollapsibleSection` is a
  grouped card that opens in place (animated). Host editor: section labels (Server,
  Authentication), Save in the top bar (back is Cancel, with the unsaved-changes check), the save
  error at the top of the form; the bottom Cancel/Save row is gone. Terminal search uses
  `PillSearchField` (Enter goes to the next match; the count stays "1 of 3" for TalkBack). Text
  that still named tabs or the host list now names Keys and Servers (`KeyEnrolmentSection`,
  `AddEditHostScreen`, `SessionManager`). `KeysScreenshots`, `HostEditorScreenshots` and a search
  shot for review. Device: Save in the bar with the IME up, the overflow menu on a key card.

## Tier 15: a screenshot gallery, fixes, one violet accent, a terminal without a top bar

From Prompt's "less is more": the whole UI in a README gallery to review by eye, the fixes it shows,
violet as the one UI accent (cyan and magenta stay in the terminal and the logo), and the terminal's
top bar folded into a session pill in the key row. The status bar stays.

### [x] T15.1 The gallery
`tools/screenshots.sh` renders every `*Screenshots` test, copies the PNGs to `docs/screenshots/` and
rewrites the README gallery (`<!-- gallery:start -->`…`<!-- gallery:end -->`, a collapsed table of
captioned thumbnails). Captions and order are one list in the script; a PNG missing from it, or an
entry with no PNG, fails the script. New states: Home searching and with a collapsed group, every
dialog (`core/ui/DialogScreenshots`), editing a saved host, Keys and Known hosts empty, the lower
Terminal settings, and the terminal failed, searching, scrolled back and with a hardware keyboard
(real sessions to the test server). Sample data is in `testing/SampleData`.
Note: the sort menu, key menus and other popups aren't drawn: Robolectric doesn't capture popup
windows. The system keyboard can't be drawn either.

### [x] T15.2 Fixes found in the gallery
- Key row overflow: on a 412dp phone ↓ was off-screen. TAB and S+TAB draw `⇥` `⇤`, PASTE a clipboard
  icon (descriptions and bytes unchanged), cells are at least 30dp, the toggle 40dp. `KeyRowTest`
  checks every key is on screen beside the session pill, and that each still sends what it did.
- Large titles: 112dp expanded instead of Material's 152dp.
- Radio columns became pickers: font family, bell and the host editor's "Sign in with" are
  `SettingsPicker` rows (one row, a menu); cursor style is a segmented row. The font-size slider
  keeps whole steps without a row of tick dots.
- Host editor: Group, Sign in with, Algorithm and Require biometric unlock are inset 16dp, in line
  with the fields' text and the section labels.
- Dialogs were on bg_2, where even body text (fg_0) is 3.8:1. `surfaceContainerHigh` is bg_1 now
  (5.0:1); key caps, the fingerprint well and the badge fallback moved to `surfaceContainerHighest`.
- Keys on a security key: the checkboxes sat against their labels; 12dp gap and 8dp row padding.
Left for later (small, not bugs): Home's "OPEN SESSIONS" label and the group headers sit at different
insets; the slider still draws Material's end-stop dot.

### [x] T15.3 One violet accent
Bright violet (`#bd96fa`) is `primary` and `tertiary`. Plain violet is 4.3:1 on bg_0, under 4.5:1
for text; bright violet is 5.1:1, and bg_0 on it is 5.1:1 (`AccentContrastTest`, which also holds
body text in dialogs to 4.5:1 and the accent on bg_1 to 3:1; it is 4.2:1 there). Cyan and magenta
stay in the terminal and the icon. The unused `Wordmark` is gone.

### [x] T15.4 The terminal without a top bar
`SessionChipRail` and `TerminalOverflowMenu` are gone, so the terminal starts under the status bar
(about three more lines). `SessionPill` (status, initials in the host's accent, the session count)
leads the key row, or floats beside the keyboard toggle with a hardware keyboard; TalkBack reads
"Production, live, 2 sessions". It opens `SessionSheet`: the sessions (tap switches, x closes, with
status and uptime), New session, then Search, Bell (cycles in place), Log to file / Stop logging and
Close session. Back to Servers is the system back. `SessionSheetTest` covers the sheet and pill.
Note (device): system back from the terminal; the sheet over the soft keyboard; 30dp caps under a
thumb; how `⇥` `⇤` draw in the phone's fonts (Robolectric's fallback draws them small).

### [x] T15.6 Key row icons, and bugs from the second gallery pass
- Every key is a vector icon, one size and weight on any phone (the text ⇥ ⇤ fell back to another font
  and came out small): `⎋` (Caret's own drawing), `⇥` `⇤` `^` `⌥` and the arrows from Material Symbols
  (not auto-mirrored: an arrow key sends its direction), paste as the clipboard. Descriptions and
  bytes unchanged; `RowKey.label` is the same glyph in text.
- Fingerprints were violet: bg_2 is also `primaryContainer`, so Material drew content on it in the
  accent. `FingerprintBlock` sets fg_1; only its copy icon is violet.
- The changed-host-key dialog's OVERRIDE box had no label: now "Type OVERRIDE", with "Connect anyway
  unlocks once this matches."
- Home's "OPEN SESSIONS" label sits at 16dp, like the group headers.
- The session-sheet screenshot is cropped to the sheet (the capture can't draw the screen behind it).
Note (device): whether ⎋ reads as escape rather than "refresh" at 18dp.
- Key cards: "Confirm each signature" is one line; its explanation is said once, under the list.
- Keys top bar: "Remove unused keys" moved from a text button into a ⋮ menu, shown only when there
  are unused keys.
- A failed session shows a centred card over the terminal: "Couldn't connect", the reason, a filled
  Retry and a Close session button, instead of a red line at the top.
- Terminal settings sliders draw no tick or end-stop dots (`PlainSlider`, the state-based Slider:
  only it takes a custom track in this Material version).
- Trusted host keys: host patterns and key types in mono, as machine text.
- Key cards: Copy/Share pulled up 12dp into the switch row's touch padding.
- Home: "Ungrouped" is a header like the groups' (hollow dot, name, count), not a small-caps label.
- Server tiles: no ⋮ on each tile; long-press opens the same menu (TalkBack: "Host options").
  `HostTileTest` (tap connects; long-press opens the menu; no overflow button) and
  `FailedSessionCardTest` (reason shown; Retry and Close) added.

### [x] T15.7 A gallery of every screen, menu and dialog, and fixes from it
The gallery grew from 31 to 50 images: every menu (`savePopup`) and every dialog that a tap opens
(`openedScreenshot`) is now rendered from the real screen, not a stand-in. Not covered: the
terminal's link dialog (needs a tapped URL) and the generic error dialog in `MainActivity`.
Found and fixed:
- Contrast: Material sets a dialog's body in onSurfaceVariant (dim_0), 2.7:1 on the dialog's bg_1,
  below even 3:1. Every dialog now uses `ui/design/AlertDialog` (body in fg_0); Material's is
  banned by `tools/check-invariants.sh`. This also lifted switch titles in dialogs that looked
  disabled.
- Destructive confirms (Delete, Remove, Forget, Discard) are in the error colour, as the menus are.
- Home's ⋮ held one item, "Sort by", that opened a submenu: it is now a sort button.
- Generate a key: a segmented row (Ed25519 / RSA / ECDSA) in place of a column of radios;
  "ed25519" is capitalised.
- Group colours: the 8 swatches sit in an even 4×2 grid (they wrapped 7 + 1), the editor's 9 in
  5 + 4; the chosen one shows a check, not only a faint ring.
- Picker checks are in the accent; the session menu has icons, like the other object menus.
- Wording: saved entries are "servers" in titles, buttons and dialogs, as on Home ("Add server",
  "Delete server?"); "host" stays where it means the remote machine. Curly quotes and "…" in
  place of straight quotes and "...".
- Test data: the editor's sample key had no sealed secret, so the screenshot showed "Import key".
Device: check the swatch grid and segmented row with large font scales.

### [x] T15.5 Re-render and docs
Gallery re-rendered (31 screens, with the session sheet). CLAUDE.md: the design table (violet, the
dialog surface, cyan and magenta only in the terminal and icon), the terminal layout, pickers, the
gallery script. README: the key-row feature line and the highlight's caption.

## Tier 16: reliability first, a connection checklist, haptics
The user's focus for Caret is absolute reliability with a minimal feel; they asked for suggestions 4
(a connection timeline) and 6 (haptics) and for advice on MINA. Exploring found reliability gaps that
matter more than the library, all in Caret's library-neutral layer. Advice taken: sshj keeps shipping;
MINA is decided by the bake-off (T16.4) against criteria fixed before running it.

### [x] T16.1 Dead-peer detection
sshj's `DefaultConfig` uses `KeepAliveProvider.HEARTBEAT` (checked in the 0.50.0 jar): an
`SSH_MSG_IGNORE` that nothing answers, so a path that silently died (NAT timeout, Wi-Fi to cellular)
left the session "connected" until TCP gave up, many minutes later. MINA's default heartbeat is the
same. Now the port has `SshTimings` (connect 15 s, KEX 180 s, keepalive 15 s, 3 missed) and requires
keepalives that expect a reply; sshj uses `KEEP_ALIVE` (`KeepAliveRunner`), MINA
`HEARTBEAT_REQUEST`/`REPLY_WAIT`/`NO_REPLY_MAX`. A dead path now ends the session within about 45 s
(4 s at the tests' 1 s interval) and the existing reconnect takes over. `backend.withTimings(...)`
lets tests shorten them. Checked against real sshd: its failure reply to `keepalive@openssh.com`
counts as alive, so an idle healthy session stays up (`OpenSshCrossCheckTest`).
- The blackhole test failed on both backends before the fix (still "connected" after 10 s).

### [x] T16.2 Connect timeout and network changes
- TCP connect is bounded (`SshTimings.connectTimeoutMs`, 15 s); before, nothing set it and an
  address that drops packets waited for the OS (about 2 minutes). MINA's own timeout is mapped to
  the `SocketTimeoutException` sshj throws, so the message is the same.
- `SshClient.probe(timeoutMs)`: one `keepalive@openssh.com` with want-reply; any reply is alive.
- `core/net/AndroidNetworkMonitor` (`registerDefaultNetworkCallback`, `ACCESS_NETWORK_STATE`)
  reports a changed default network. `SessionManager.onNetworkChanged` probes every CONNECTED
  session (5 s) and treats a dead one as a drop, cuts a waiting reconnect backoff short, and leaves
  FAILED sessions for the user's Retry.
Note (device): airplane mode on and off, and Wi-Fi to cellular, with a session open: it should
reconnect within seconds. The callback itself has no JVM test (`SessionManagerTest` drives
`onNetworkChanged` through a fake monitor).

### [x] T16.3 Fault-injection tests
`testing/FaultyLink`: a TCP relay in front of the test server that can blackhole (stop relaying,
keep sockets open), reset, or offer a port whose full backlog drops SYNs. `LiveServerResilienceTest`
(both backends): a blackholed path is noticed and the session reconnects once the path is back; an
idle healthy session stays connected through six keepalive periods; a reset reconnects; an
unanswered connect fails within the connect timeout; `probe` hears a live server and not a dead
path. Each case prints a `resilience` line with its timing.

### [x] T16.4 Bake-off: sshj or MINA
`tools/bakeoff.sh [runs]` runs the live tests (and the OpenSSH cross-check) N times and tallies
failures per backend, skipped cases, and the resilience timings.
Criteria, fixed before running: switch to MINA only if, across the runs, it has zero client-side
failures, every resilience case passes with no `skipOn` on a path the app ships, its detection
times are no worse than sshj's, and its APK size increase has been measured and accepted.
Result (100 runs, 2026-12-23, this machine): **sshj stays.**

| Backend | Test cases run | Failed |
|---|---|---|
| sshj | 7500 | 0 |
| mina | 7300 | 0 |

| Resilience case | sshj median / max ms | MINA median / max ms |
|---|---|---|
| blackhole-detect (1 s × 3) | 3998 / 3999 | 3955 / 3959 |
| connect-timeout (2 s) | 2413 / 2415 | 2405 / 2406 |
| probe-dead (1 s) | 1000 / 1000 | 1000 / 1000 |
| reset-reconnect | 70 / 76 | 84 / 207 |

Both are equally reliable here: no failures in 100 runs each, and the same detection times (set by
Caret's timings, not the library). MINA fails the "no `skipOn` on a path the app ships" criterion
twice: it never hears a server refuse agent forwarding (`auth-agent-req` without want-reply), and it
doesn't fail opening a shell the server refuses. So switching would buy nothing measurable and lose two
behaviours, plus APK size. Revisit if MINA closes those gaps; `tools/bakeoff.sh` reruns the comparison.

### [x] T16.5 The connection checklist
`ssh/ConnectTrace.kt`: `ConnectTracer` records, around Caret's own calls into the port, how far an
attempt got: reach server, secure channel, host key, sign in, open shell, per hop. The host-key
callback marks the first three; a failure before it is REACH for TCP-level errors and SECURE_CHANNEL
otherwise; jump hosts are planned up front so a failing hop still lists the target as not reached.
`SshConnection.connectTrace` → `SessionSummary.trace` (FAILED only). The failed card shows all five
steps (✓ ok green, ✗ red, ○ dim) with the reason under the failed step, and a jump host as one line
unless it is the hop that failed. `LiveServerConnectTraceTest` (both backends) covers every step and
a failing jump host; `FailedSessionCardTest` the rows.
- MINA's client doesn't fail opening a shell the server refuses (even with `REQUEST_SHELL_REPLY`):
  that case is `skipOn("mina")` and counts against MINA in T16.4. MINA's unresolved-name error is
  mapped to `UnknownHostException`, as the port expects.

### [x] T16.6 Haptics
- ^ and ⌥ give `ToggleOn`/`ToggleOff` instead of the plain key tap (`KeyRowTest`).
- The bell rings at most once a second (`BellThrottle`, `BellThrottleTest`): a burst of BELs
  vibrated or notified once per BEL.
- `Confirm` when the shown session finishes connecting, `Reject` when it fails, only from
  CONNECTING or RECONNECTING and only on the terminal screen.
Note (device): how each feels; the system's touch-feedback setting applies.

## Tier 17: polish from a full gallery review, a cyan accent, capitalised terms
The user asked for a deep bug search from the screenshots, for a polished, professional result.
Every one of the 50 gallery images was reviewed (contact sheets of four). Mid-tier the user also
asked for cyan instead of violet (the logo too), technical terms capitalised in the UI, and the
keyboard button styled like the other keys.

### [x] T17.1 Blank gallery images
`keys-empty` and `settings-known-hosts-empty` were blank `#fafafa`: in a long run the capture
sometimes landed before the first frame and saved Robolectric's bare window. Alone they render
fine. `captureDrawn` now retries until the theme background shows and fails loudly otherwise.

### [x] T17.2 Search highlights matches
Search said "1 of 3" but nothing on screen showed where: it only scrolled to the row.
`TerminalMatch` carries the column and length; `TerminalCanvas` paints every hit in translucent
yellow and the current one in the accent (`TerminalScheme.searchMatch` / `searchCurrent`).
Columns are characters of the row, so a hit after a wide (CJK, emoji) character on the same row
sits a cell early.

- The highlight, and the existing selection highlight, were drawn a fraction of a row high:
  TerminalRenderer starts row 0 at `fontLineSpacingAndAscent`, not 0. Both use `rowTop` now.

### [x] T17.3 Cyan accent and logo
Primary and tertiary are Selenized cyan `#41c7b9` (5.7:1 on bg_0, 4.8:1 on bg_1, better than the
violet; `AccentContrastTest` now asks 4.5:1 on cards and dialogs too). The logo's cursor is cyan
like its chevron (`brand_icon_cursor`, `docs/logo.svg`).

### [x] T17.4 Capitalised technical terms
The user's rule: technical terms are capitalised in UI text, e.g. "Security Key". Applied to
Security Key, Host Key, Jump Host, Agent Forwarding, Private Key, Public Key, Passphrase,
Certificate, Fingerprint (a key's, not the finger), Key Type, Key Enrolment, Key Row, Scrollback,
Secure Hardware and Biometric Unlock; then, at the user's word, Signature and Physical Keyboard
("hardware keyboard" in the Key Row setting became Physical Keyboard too). Then the rest of the jargon:
Password, Username, Hostname, Credential, Vault, Shell, Clipboard, Verification Code, Authenticator,
Authentication, Font, Cursor, Bell; server, host, session, group, label, file and connection stay
lowercase as the app's everyday objects. SQL, string templates and the sshj message Caret matches
are excluded. Internal exception and
log text is left alone.

### [x] T17.5 Wording, contrast and small fixes from the gallery
- Dialog prose in dim_0 on bg_1 (2.7:1) is fg_0: the new-Host-Key footer, the resident keys note,
  "Adds it to your servers."
- Leftover "host"/"tab": "saved hosts", "close the tab", "hosts with forwarding off", "Agent
  Forwarding is off for this tab", and the Jump Host help ("acting as a bastion. Jump settings
  chain").
- "Delete Laptop?" is "Delete key?", naming the key in the body like servers and groups.
- Sign-in options match the Keys menu: Saved key, Import a key, Generate a key.
- " - " dashes in sentences replaced; "14 sp", "1.0×", "100–50,000 lines"; scrollback note shortened.
- Security Key prompts: a progress bar while waiting for the key or a touch, a "PIN" label on the
  PIN field, the server line dimmed like other dialogs' metadata.
- `settings-terminal-lower` scrolls to the end (it had moved a few pixels).

### [x] T17.6 The keyboard button is a key cap
It was a bare icon in dim_0 beside rounded bg_2 caps. Now the same cap, icon size and colour.
- Follow-up (the user saw an artefact by the button): widening it to 42dp pushed the ten caps a
  few dp past a 412dp phone, so the strip scrolled and clipped the ↓ cap flat against the
  divider. The button is 38dp, and caps may shrink to 28dp (was 30) before the strip scrolls, so
  the pill's real font width no longer tips it. `KeyRowTest` checks unclipped bounds against the
  button's real position (clipped bounds stop at the strip's edge and hid this), but its pill
  renders narrower than on the real screen, so the gallery's `terminal-session` is the check.
- Second follow-up (the user still saw an artefact, now between ↓ and the button, and the button
  looked squarer than the keys): the artefact was the 1dp divider. Gone: the button is one more
  cell of the same width as the keys (eleven cells), pinned outside the scroll. Its icon is the
  keyboard with an arrow beneath: `keyboard_hide` while the keyboard is up, and Caret's own
  `ic_key_keyboard_show` (the same with the arrow flipped; Material has no keyboard_show) while it
  is down. The plain `ic_sym_keyboard` is removed.

## Tier 18: post-quantum key exchange everywhere, a hardened algorithm set
The user asked what the crypto setup misses to be best in class, and about post-quantum. Found:
sshj's DEFAULT profile was used unchanged. It offered `mlkem768x25519-sha256` first, but nothing
proved it negotiated, and OpenSSH 9.0 to 9.8 (most servers today: Debian 12, Ubuntu 22.04/24.04)
only offer `sntrup761x25519-sha512`, which sshj lacks, so they got a classical exchange. The list
also carried what ssh-audit flags. Keys, Vault, Keystore and FIDO needed no change. The user chose:
prove ML-KEM and add sntrup761, harden with a per-server escape hatch, show what was negotiated.

### [x] T18.1 Caret's algorithm policy
`ssh/port/CryptoPolicy`: MODERN (default) and LEGACY, by SSH name. Both backends offer exactly
those lists (`SshjConfigTest` for sshj; MINA in `LiveServerCryptoTest`). A server sharing nothing
is `SshNegotiationFailed` (sshj's "Unable to reach a settlement", matched like its auth message;
MINA from the exchanged proposals); the checklist marks the secure channel, the message names
Allow Legacy Algorithms, and retrying on a backoff stops.

### [x] T18.2 sntrup761x25519-sha512 for sshj
`ssh/sshj/Sntrup761X25519Sha512.kt`, a `KeyExchangeBase` like sshj's ML-KEM one, on Bouncy
Castle's lightweight NTRU Prime and X25519 (no JCA, no `javax.crypto.KEM`). Registered under both
names. Its four tests fail without it and pass with it.

### [x] T18.3 What was negotiated
`SshClient.negotiated` (sshj: an `AlgorithmsVerifier`, every key exchange; MINA: the negotiated
parameters). The session sheet's Connection row shows key exchange, cipher, MAC (only beside a
non-AEAD cipher) and host key in short mono names, a Quantum-safe badge when hybrid, and copies
the full names on tap.

### [x] T18.4 Allow Legacy Algorithms, per server
`hosts.allow_legacy_algorithms` (schema v1 edited in place, prerelease), a switch in the server
editor's advanced section. Each jump host uses its own setting; through a legacy jump host the
target still negotiates its own modern exchange (`LiveServerConnectTraceTest`).

### [x] T18.5 Tests
`LiveServerCryptoTest` (MINA's server, both backends): sntrup761 and ML-KEM end to end, AEAD
reports no MAC, an old-algorithms server refused under MODERN and reached under LEGACY, LEGACY
still prefers the hybrids. `OpenSshCryptoTest` (the real OpenSSH 10): ML-KEM by default, ML-KEM
on Bouncy Castle's implementation with SunJCE removed, and sntrup761 when sshd is limited to it.
- Device: a phone has no `javax.crypto.KEM`, so sshj reaches Bouncy Castle's ML-KEM through its
  own fallback branch, which the JVM (that always has the API) cannot take. Connect once to an
  OpenSSH 9.9+ server and once to a 9.0 to 9.8 server and check the sheet says Quantum-safe.
- Not done: a test that a rekey updates `negotiated` (the port has no rekey call).

Ideas, not planned: hashing new known_hosts entries; a per-server "Require post-quantum"; ML-DSA
user keys once OpenSSH supports them.

## Tier 19: less to look at, from use on a phone

The user's report (2026-12-23): the connecting progress was hidden by a keyboard remembered from
the last run; the Agent Forwarding prompt on every connect; arrows that only repeat at one speed;
Settings spread over four screens; a search field and sort control on Servers; a gap between the
Key Row and the keyboard; and "key" is a technical term.

### [x] T19.1 The keyboard waits for the session
Down while connecting or failed, up once, when the session connects (`SessionTabBody`); the
activity starts with `stateHidden`, so Android no longer restores it from the last run.
- Device: open a session and watch the progress stay visible, then the keyboard rise on connect.

### [x] T19.2 No Agent Forwarding prompt
Turning Agent Forwarding on and picking its Keys in the server's settings is the consent; the
session shows AGENT while they are offered (session sheet, Home's live card), and a Key that
confirms each Signature still asks, naming the host. `AgentForwardingDialog` and its saved state
are gone; `offeredAgentKeys` still drops a deleted or de-selected Key.

### [x] T19.3 Drag away from an arrow to repeat faster
Holding ← → ↑ ↓ repeats at the system rate; dragging the finger away speeds it up, one step per
24dp, at most 8× (never under 8 ms). A short tap sends once; a hold that repeated sends nothing on
release. `KeyRepeatTest` (the rate) and `KeyRowTest` (holding, dragging, tapping the real row).
- Device: feel of the speed-up, and that the strip doesn't scroll during the drag.

### [x] T19.4 Settings on one page
Terminal (preview, Font, Cursor, Scrollback), Key Row, Bell, trusted Host Keys (with the filter
from six up), Version, and the licences, in one scrolling page; the three child screens and their
routes are gone. The duplicate source link in About was dropped: the GPL card has it.

### [x] T19.5 Servers: no search, no sort, always alphabetical
Groups by name, servers by the name their tile shows, both ignoring case; ungrouped last. Gone:
the search field and with it quick connect (`user@host`, its password and save-as-server
dialogs), the sort menu, Move up/down, the `position` columns, and `connect_count`, which only
the "Most used" sort read (schema v1 edited in place; PRIVACY.md no longer lists the count).

### [x] T19.6 No gap under the Key Row
The terminal screen didn't consume the navigation bar inset it was padded for, so the Key Row's
`imePadding` counted that bar twice. Consumed now, as on every other screen.
- Device: the Key Row sits directly on the keyboard, with 3-button and gesture navigation.

### [x] T19.7 Key is a technical term
Key and Keys capitalised in UI text (buttons, dialogs, messages), not in code, logs or a Key's
default label; added to CLAUDE.md's list.

### [x] T19.8 Inconsolata, the default Font
Bundled from Google Fonts (variable, SIL OFL 1.1, 347 KB; licence in `licenses/fonts/`, credited
in NOTICE) and the default for new installs and for an unknown or unreadable stored Font. A Font
already picked stays.

### [x] T19.9 Columns × rows under the Font size
Settings shows the grid a session gets on this phone, upright and sideways, keyboard hidden, and
updates as the Font, size or line height change. It measures with the terminal's own renderer and
the same `terminalGrid` the terminal now uses (`TerminalGridTest`), from the window less the
status and navigation bars and the Key Row.
- Device: compare with a session's real size (`stty size`) at two Font sizes; sideways is close,
  not exact, where the navigation bar moves to the side.

### [x] T19.10 Confirm Signatures for a period
The Key card's switch is a picker: Never, Every time, or once per host for 1, 5 or 15 minutes or
1 hour (the user's call, 2026-12-23: per Key, the same Key and the same destination). One
fingerprint then covers that Key's Signatures for that destination until the period ends: a
server login, a Jump Host, or a host asking through Agent Forwarding, each its own. Another
destination asks; a refusal starts nothing; every period ends when the screen goes off
(`forgetApprovalsOnScreenOff`); choosing fewer prompts needs the fingerprint, like turning it off.
The prompt says how long it will cover. The period runs on `elapsedRealtime`, which counts deep
sleep. A changed period, or a new Key reusing a deleted one's id, starts with no approvals.
- Schema: `credentials.signature_period_seconds` (CHECK against the listed periods).
- Tests: `SignatureGateTest` (period, other host, refusal, every time, reset, no screen needed),
  `ApprovalResetTest` (the real screen-off broadcast), `LiveServerSessionTest` (three agent
  Signatures, one prompt, both backends), DAO and schema tests.
- Device: pick 5 minutes, connect twice to one server (one prompt), then another (a prompt), then
  turn the screen off and on and connect again (a prompt).

## Tier 20: scrolling that works in tmux

The user's report (2026-12-23): scrolling in tmux (always on; their config has `mouse on`,
`mode-keys vi`, tmux 3.5a, 5 lines per wheel step in copy mode) is unreliable and not sensitive
enough.

### [x] T20.1 A fast swipe reached the input field, not the terminal
The root cause of "unreliable". `TerminalInputCapture`'s invisible field sits inside the gesture
area; only the down was claimed on the Initial pass, so a quick swipe's moves went to the field
first and the terminal saw none. Every event is claimed on the Initial pass now. A 300 px swipe in
six quick moves sent 0 rows before and 22 after (`LiveSessionScrollTest`).

### [x] T20.2 Wheel speed
Settings → Sessions: a wheel step per 5 rows (tmux, the default), 3 (vim) or 1 of finger travel,
for programs that take the mouse. At a step per row, tmux ran five rows ahead of the finger.

### [x] T20.3 Arrows on the alternate screen
Without mouse tracking, a drag on the alternate screen (less, man, vim; tmux with mouse off) sends
↑/↓ a row at a time in the program's cursor-key mode, as other terminals do; it used to do nothing,
there being no scrollback there.

### [x] T20.4 Momentum, and a fresh start each touch
A flick carries on and slows, for the scrollback, arrows and wheel alike; a finger landing stops
it. Each touch drops the previous swipe's leftover fraction of a row, which could swallow most of
a row of a swipe the other way. `TerminalGesturesTouchTest`, `LiveSessionScrollTest`.
- Device: feel of the fling (friction 2, from 400 dp/s, capped at 8000), and tmux with the
  default Wheel speed tracking the finger.

## Tier 21: bugs, clutter and missed points from a deep gallery and code review

The user's request (2026-12-23): look for bugs deeply, screenshots included, catching formatting,
clutter and missed points. All 45 gallery images were reviewed and every suspect checked in code.
Items marked *(the user's call)* are open questions, not implemented.

### [x] T21.1 Floating controls cover the terminal
With a Physical Keyboard hiding the Key Row, the pill, keyboard toggle and jump-to-bottom badge
floated over the grid's bottom rows. The grid now ends above a 60dp strip that holds them; the
badge moved to the strip's start, clear of the pill. `FloatingControlsTest` (fails without the fix).
- Device: with a real Physical Keyboard, a full screen's last row stays visible.

### [x] T21.2 A changed Host Key shows what was trusted before
The mismatch dialog showed only the new Fingerprint. `HostVerificationRequest.previousFingerprints`
carries the plain known_hosts entries for that host and key type; the dialog shows "Trusted before"
and "Presented now". `LiveServerHostKeyTest` asserts it on both backends.

### [x] T21.3 Resident Keys rows don't repeat themselves
With no user name the title fell back to the application, which the subtitle showed again, and the
default `ssh:` was shown bare. `residentKeyLines`, `ResidentKeyLinesTest`.

### [x] T21.4 Security Key prompts: the subtitle is prose, not machine text
The Key's label (or "…, for the agent on host") is now sans; the fixture shows the real form. "the
Key's FIDO2 PIN" and "before the Key locks" now name the Security Key.

### [x] T21.5 The terminal clears the display cutout
The root Scaffold's insets leave out the cutout, so sideways the first columns could sit under the
camera. The terminal pads for `WindowInsets.displayCutout` beyond what the bars already padded.
- Device: sideways on a phone with a cutout, column 0 is visible.

### [x] T21.6 Formatting and consistency
Open sessions row bleeds to the screen edges (cards no longer cut at the margin). LIVE sits on a
tile's badge row, so tiles in a row keep one height. The import hint is one text in Keys and the
server editor, dim like other hints; the Keys footer is inset like a section footer. The Key card
sets its Key Type in mono (`keySubtitle`). "Forget this Host Key?" names the host; "Host Key" in the
mismatch text; "Jump Host" in its help. Quotes match the straight apostrophes. New group and Edit
group share `GroupDialog`, colours included. The Font picker draws each name in its Font. The
session sheet's badges fall back to the group colour like the tiles (it ignored groups); the Keys
and live-session fixtures use Home's sample servers. Not done: icons for the add-Key menu (no
fitting Material Symbols in the project; it would need new icon files).

### [x] T21.7 Clutter and missed points
Shorter help: Agent Forwarding (the risk in one sentence), Allow Legacy Algorithms, Wheel speed,
the Keys footer, and Remove unused Keys (it claimed use was tracked; it isn't). "Unused" is now
"Not on any server", and usage counts say servers, not hosts. The server editor asks Hostname,
Port and Username first, then Label and Group; "This host has no saved…" says server. The Key Row
dims and sends nothing while the session isn't connected; the pill and toggle still work
(`KeyRowTest`). Checked, no change: the session card's menu already adds Reconnect once a session
ends; the jump-to-bottom badge already has a full content description; the pill's count is the
number of sessions (the failed picture had one); Generate a Key offers Secure Hardware only for
ECDSA; the lighter Appearance header was the press highlight captured after the tap.

### [x] T21.8 Three calls (the user's, 2026-12-23: all three)
- The terminal keeps `TerminalSideInset` (4dp) on each side, applied before the gestures so touch
  offsets are measured from the grid; the Settings estimate subtracts it.
- About is one group: Version, the source URL (always in sight, for GPLv3 §6), and a Licences row
  that opens the Caret, terminal engine, third-party and GPLv3 texts. The separate Source code card
  is gone; Settings stays one page.
- Server and group colours are six: orange, yellow, cyan, blue, violet, magenta. Red and green
  read as failed and live. A colour already saved stays; the pickers no longer offer it.

## Proposed commits

Not yet committed:
- (nothing)

Committed as:
- `fix(ui): a deep gallery review: floating controls below the grid, old and new Host Key Fingerprints, cutout padding, Security Key and resident Key labels, consistent hints, wording, group colours and shorter help; a 4dp terminal inset, licences folded into About, no red or green tags` (T21.1-T21.8)
- `fix(terminal): scrolling that works in tmux: fast swipes no longer lost to the input field, a Wheel speed setting, arrows on the alternate screen, momentum` (T20.1-T20.4)
- `feat(ui): one-page Settings, alphabetical Servers without search or sort, drag-to-speed-up arrows, no Agent Forwarding prompt, the keyboard waits for the session, no gap under the Key Row, Key capitalised, Inconsolata by default, columns × rows in Settings, Signatures confirmed once per host for a chosen period` (T19.1-T19.10)
- `feat(ssh): post-quantum key exchange everywhere (ML-KEM proven, sntrup761 added), a hardened algorithm policy with a per-server legacy switch, and the negotiated algorithms in the session sheet` (T18.1-T18.5)
- `fix(ui): key row of equal caps with a keyboard-and-arrow button, and capitalise the remaining technical terms` (T17.4, T17.6 follow-ups)
- `fix(terminal): keep every key cap whole beside the keyboard button` (T17.6 follow-up)
- `fix(ui): polish from a full gallery review: search highlights, cyan accent and logo, capitalised technical terms, wording and contrast` (T17.1-T17.6)
- `feat: reliability first (dead-peer keepalives, connect timeout, network-change probes), a connection checklist, haptics, and a full-screen gallery with one violet accent` (T15.1-T15.7, T16.1-T16.6; one commit, the tiers share files)
- `feat(ui): a Prompt-like redesign: one home with live session cards and server tiles, sans chrome, grouped settings` (T14.1–T14.7, README screenshots)
- `docs: add a live terminal session to the README screenshots`
- `docs: publish the README screenshots (docs/screenshots was ignored)`
- `test: wait for the test shell to start before reading its PTY size and environment`
- `fix(ssh): check host certificates in Caret's code, ignore a stale attempt's failure` (T13.5, T13.6, T13.7)
- `fix(input): send the keyboard's own paste as a bracketed, escape-stripped paste` (T13.2)
- `fix(terminal): keep inline images away from the engine, report the real cell size, survive engine failures` (T13.1, T13.3, T13.4)
- `fix(build): record the BOM and parent-POM checksums a fresh Gradle cache downloads` (T12.1 follow-up)
- `build(terminal): take Termux's terminal-emulator from JitPack at a pinned commit, drop the vendored copy` (T12.1)
- `refactor: remove the tmux resilient session; leave session persistence to client and server` (T11.1)
- `docs: credit Shellwave for the foundation, list what Caret improves, state AI assistance plainly`
- `refactor(ssh): put the SSH library behind Caret's own port, with OpenSSH formats in Caret's code` (T10.1-T10.7)
- `feat(ui): pink caret and a magenta accent for the wordmark, navigation and latched keys` (T9.1)
- `feat(ssh): sign in with FIDO2 security keys over USB and NFC, load resident keys, forward them through the agent` (T8.1-T8.3, plus the CI flake fix in `TestSshServer.agentFor`)
- `refactor: depend on the platform instead of Room, Hilt, biometric, icons and slf4j-android` (T7.1-T7.9)
- `fix(ssh): close jump hosts on tab close and exit, stop retrying refused reconnects` (T6.1, T6.2)
- `fix(ui): keep key work off the main thread, fix logging, gesture and column bugs, drop upstream leftovers` (T6.3, T6.4 code)
- `docs: add the logo, build badges and release guide, trim ISSUES.md` (T6.4 docs, Tier 7)

## Open follow-ups (for the user)
- Touch-to-cell mapping (selection, link taps, mouse reporting) divides `y` by the line spacing
  without the renderer's `fontLineSpacingAndAscent` offset, so a tap in the top fifth of a row
  lands on the row above. Needs the offset passed into `TerminalSelectionState`, `TerminalGestures`
  and the mouse report in `SessionsScreen`, then a check on a device.
- Flaky test, MINA only: `LiveServerSessionManagerTest > exit ends the tab as disconnected and closes
  the connection [mina]` failed once in the v0.6.2 release run (2026-12-22) at the `awaitStatus` in
  line 59, then passed on rerun, 8 times locally, and 30 times under CPU load. An exit test on the
  same path (`LiveServerSessionTest > exit on the server reports a clean end`) failed once before
  (run 50909031386). The cause is unknown: CI printed only `AssertionError`, without the message
  naming the status the tab was stuck in, and kept no test report. MINA's server sends EOF before
  CLOSE and its client handles them in order, so `EofChecked` in `ssh/mina/MinaBackend.kt` should
  see a clean end. To catch it next time: have Gradle print full test exceptions
  (`testLogging.exceptionFormat = FULL`) and upload `app/build/reports/tests` and
  `app/build/test-results` from CI and the release when a run fails. MINA is test-only, so the app is
  not affected.
- Stress run, 2026-12-22: the unit test suite 100 times in a row. 5 runs failed, all on MINA and all
  one test-server race: `TestSshServer.awaitShell` returned a shell MINA had created but not yet
  started, so `TERM` or the first PTY size could be missing (`LiveServerSessionTest`'s xterm PTY test
  3x, `LiveServerSessionManagerTest`'s connect and resize tests 1x each). Fixed: `awaitShell` waits
  for `start`; the two classes then passed 100 runs out of 100. No app bug showed up, and the exit
  flake above did not recur.
- `PRIVACY.md` has a generic contact; NOTICE names you as the copyright holder of the modifications.
