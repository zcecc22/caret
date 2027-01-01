# CLAUDE.md

## What this is
**Caret SSH** (`xyz.frentzel.caret`): a minimal, Selenized-dark Android SSH client, forked from
[Shellwave](https://github.com/LordOfPolls/Shellwave). GPLv3. Upstream attribution stays in
`LICENSE`, `NOTICE` and the README. The branch is `main`. Remotes:
`github` (`git@github.com:zcecc22/caret.git`, runs CI and releases) and `origin` (the user's own git
server). **Never push to upstream Shellwave.**
The full name is "Caret SSH" (the user's call, 2026-12-25): titles, About, the store and release
titles. "Caret" in running text after that, and as the installed app's name (`app_name`, under the
icon; the user's call, 2026-12-30). The README leads with control over credentials when AI agents
work on your servers, claims only what a test or the code shows, and never "maximum" or "most secure".
Source: https://github.com/zcecc22/caret (`SOURCE_REPOSITORY_URL` in `feature/settings/LicenceSections.kt`).

The README, `NOTICE` and the licence screen credit Shellwave for the foundation and say Caret is
not affiliated with it; the README and `NOTICE` also say, in one line, that Caret is developed with
the help of an AI coding assistant (the user's call, 2026-12-22: stated plainly, not as a warning).
The README lists what Caret improves; keep it and `NOTICE`'s change summary current, and keep
`NOTICE`'s third-party list matching the real dependencies and bundled assets.

## Commit policy
- Never `git commit`, `git push`, `git tag`. The user signs commits with a YubiKey and says when.
- Leave changes in the working tree. When asked, propose conventional-commit messages
  (`feat(scope): ...`, `fix(...)`, `refactor(...)`, `chore(...)`).

## Build
- `ANDROID_HOME=/opt/android-sdk`, JDK 21, platform `android-37.2`, build-tools `37.0.0`.
- Single variant (no flavours). Gate, run after every change set:

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug && tools/check-invariants.sh
```

- Reproducible build: `tools/reproduce.sh X.Y.Z` (a release) or `--twice` (the current commit, committed
  files only). Anything that puts a date, path or random value in the APK breaks it, and CI.
- Release R8 check: `./gradlew assembleRelease -Pcaret.allowDebugSignedRelease=true` (local only).
- No adb/device on this machine: say in the report what still needs a device, and list it under Open checks below.
- SSH behaviour is tested end to end on the JVM: `app/src/test/.../testing/TestSshServer.kt` (Apache
  MINA SSHD, test-only) and `OpenSshServer.kt` (the local `/usr/sbin/sshd` as this user, skipped if
  absent). A connection bug gets a `LiveServer*Test` that fails before the fix. Security keys are
  tested through the real `SecurityKeyGate` with `SoftwareAuthenticator` and `SecurityKeyScreen`
  (`app/src/test/.../ssh/fido/SecurityKeyTesting.kt`) in place of a YubiKey and the screen. Poll with
  `waitFor`, no fixed sleeps; client tests verify host keys with `TofuKnownHostsVerifier`.
- The live tests and `KeyFormatsContractTest` run once per backend (`testing/EachBackend`): sshj,
  which ships, and `ssh/mina/MinaBackend` (MINA's client, test sources only), which proves the port
  fits a second library. New SSH behaviour goes into `ssh/port` and passes on both; a case one
  backend can't do is `skipOn(name, reason)`, never a silent pass.
- Database tests run on Robolectric (test-only). Every Robolectric class needs
  `@ConscryptMode(ConscryptMode.Mode.OFF)`: otherwise Robolectric installs Conscrypt JVM-wide, and
  the sshj tests that run after it in the same JVM fail on Conscrypt's Ed25519 keys.
- Device tests (`app/src/androidTest`) and `ShrunkSmokeTest` (the R8 build signing in to a real
  `sshd`) run in CI's `device` job through `tools/device-tests.sh`, emulator only: a test run
  uninstalls the app. `-Pcaret.testShrunk` points them at the release build. Compile them after
  changing a DAO or the Vault: `./gradlew compileDebugAndroidTestKotlin`.
- Workflow actions are pinned to commit SHAs, with the tag in a comment.
- The local SDK's binaries aren't executable for this user: run apksigner as
  `java -jar /opt/android-sdk/build-tools/37.0.0/lib/apksigner.jar`.

## Releases
- `.github/workflows/release.yml` runs on a pushed `vMAJOR.MINOR.PATCH` tag. The version comes only
  from the tag, via `-Pcaret.versionName` (`app/build.gradle.kts`). Never hard-code
  versionName/versionCode. `0.x` tags publish as prereleases.
- Two jobs: `build` (Gradle, tests; no secrets, read only) and `publish` (signs with `apksigner`, attests,
  releases). Never give `build` a secret or write access. Tags must be signed by a key in
  `.github/release-signers`.
- Never create or push a tag unless the user asks. Tags are signed: `git tag -s`.
- Before every pre-release, do a deep bug search first (the user's rule, 2026-12-26): read the code, start with
  what the last search skipped, prove each bug with a test that fails, fix it, run the gate. Then tag.
- The signing key is the user's, made with `tools/gen-signing-key.sh` (default
  `~/.local/share/caret-signing/`), and stored in the `CARET_RELEASE_*` repository secrets. v0.1.0
  is signed with it, so it must never change, or installs can't update. Never read its password
  file or print secret values. `docs/RELEASING.md` is the user-facing release guide.

## Invariants
- Sane defaults, less is more (the user's rule, 2026-12-24): Caret works perfectly without opening
  Settings, which holds only the Font, Font size, trusted Host Keys and About. Don't add a setting
  where a good default will do, or bring back what was removed for this: Key Enrolment, Session
  logs, the Recent row, line height, Cursor style and blink, Scrollback lines, Wheel speed, the
  Clipboard and Bell switches, hiding the Key Row. Ask the user first.
- Terminal Fonts: Inconsolata (default), JetBrains Mono, Fira Code, Source Code Pro, Roboto Mono or a
  File, each with Nerd Fonts' symbols (`symbols_nerd_font.ttf`) as its fallback (the user's call,
  2026-12-24). The renderer shrinks an icon evenly to its cell; Powerline's symbols fill theirs.
- Fixed terminal behaviour: a blinking bar Cursor (a program may change its shape), 2,000 lines of
  Scrollback, one wheel step per 2 rows, with mouse tracking a tap clicks and a drag is the wheel,
  while holding always selects on the phone and pinching always zooms, a held arrow key repeats at
  most 3 times faster when dragged, a Bell that vibrates at most once a second.
- The terminal engine is Termux's `terminal-emulator`, a dependency built by JitPack from termux-app
  at a pinned commit (`termux` in `gradle/libs.versions.toml`; the user's call, 2026-12-22: no
  vendored copy). JitPack may serve only `com.github.termux.termux-app` (the `includeGroup` filter
  in `settings.gradle.kts`, enforced by `tools/check-invariants.sh`). Its `libtermux.so` (local
  shell JNI) is excluded from the APK. Engine behaviour is tested on the JVM, Robolectric where the
  engine calls Android (`android.util.Base64` for OSC 52, `BitmapFactory` for images).
- Dependency verification is on (`gradle/verification-metadata.xml`, SHA-256). Any dependency
  change regenerates it from an empty Gradle home, or metadata already cached locally (BOMs,
  parent POMs) goes unrecorded and a fresh CI runner fails: `GRADLE_USER_HOME=$(mktemp -d)
  ./gradlew --no-daemon --write-verification-metadata sha256 --no-configuration-cache
  assembleDebug assembleRelease testDebugUnitTest lintDebug :app:compileDebugAndroidTestKotlin
  -Pcaret.allowDebugSignedRelease=true`. Review the diff, then build once more from another empty
  Gradle home to confirm.
- Never delete the database or drop a table (`deleteDatabase`, `DROP TABLE`: destroys the vault), and
  never `PromiscuousVerifier` (accepts any host key). Both enforced by `tools/check-invariants.sh`.
- Lint runs with `warningsAsErrors` and no baseline file: fix findings, don't baseline or suppress them.
- Stable dependencies only (no alpha/beta/rc). One exception: the Termux engine is a commit pin,
  because Termux stopped tagging its libraries (last release 0.118.3, May 2025).
- Colours come from `ui/design/Selenized.kt` via the theme. No `Color(0x...)` or
  `android.graphics.Color.X` elsewhere (enforced by `tools/check-invariants.sh`). XML that needs a
  colour before Compose draws (window background, launcher icon) uses `res/values/colors.xml`.
- The database is the platform's SQLite (`core/db/CaretDatabase`, a `SQLiteOpenHelper`), schema
  `CaretDatabase.SCHEMA` at version 2, the final layout: snake_case, rowid keys, integrity in the
  schema (foreign keys with RESTRICT / CASCADE, CHECKs, defaults), covered by
  `CaretDatabaseSchemaTest`. A saved Key must survive every update. If the
  layout ever has to change, one release raises `VERSION` and converts the file, tested with the old
  layout; once the user confirms it on the phone (the only install), the next release removes the
  conversion. None stays in the codebase (the user's call, 2026-12-24). The phone's file still has
  `credentials.signature_period_seconds`, removed from `SCHEMA` without a conversion (2026-12-25):
  don't reuse that name.
- Crypto providers: `CryptoProviders.install()` sets the order (platform first, Ed25519/X25519 pinned
  to Bouncy Castle, Bouncy Castle last; sshj is put on JCA order in `ssh/sshj/SshjConfig.kt`). Don't
  put Bouncy Castle back at position 1 or name it in sshj. Bouncy Castle cannot be dropped: Android has no Ed25519 `KeyFactory` at any
  API level, sshj only encodes Ed25519 keys named "EdDSA"/"Ed25519" (Conscrypt's aren't), X25519 is
  platform-only from API 33, and sshj uses it directly for encrypted PEM (bcpkix), PuTTY v3 and
  ML-KEM; Caret's `sntrup761x25519-sha512` (`ssh/sshj/Sntrup761X25519Sha512.kt`) is on its NTRU
  Prime. Switching to Apache MINA SSHD wouldn't change that (checked 2026-12-22).
- Algorithms are Caret's policy, not the library's: `CryptoPolicy` (`ssh/port`) lists the key
  exchanges, ciphers and MACs by SSH name, and every backend offers exactly those, in that order
  (`SshjConfigTest`, `LiveServerCryptoTest`). MODERN (the default) puts the post-quantum hybrids
  first (ML-KEM for OpenSSH 9.9+, sntrup761 for 9.0 to 9.8), then X25519 and DH group16/18; AEAD
  ciphers, CTR only with ETM MACs. LEGACY adds the older ones and is a per-server switch (Allow
  Legacy Algorithms), never global. A server sharing nothing is `SshNegotiationFailed`, which
  names that switch. Post-quantum key exchange is proven end to end against MINA's server and the
  real OpenSSH (`OpenSshCryptoTest`).
- The SSH library sits behind `ssh/port`: `net.schmizz`/`com.hierynomus` only in `ssh/sshj/`, and
  `AppContainer.sshBackend` the one line that picks it; `org.apache.sshd` only in unit test sources
  (enforced by `tools/check-invariants.sh`). OpenSSH formats (keys, certificates, signatures,
  known_hosts, the agent protocol) are Caret's own code, not the library's.
- A Host Key is checked against every plain known_hosts line for that host, whatever its type: a
  known host presenting another type is a changed host (the OVERRIDE dialog), never a first
  connection. Overriding drops all its plain lines, never `@revoked` or `@cert-authority`.
  A Host Certificate no CA line vouches for counts for nothing, as in OpenSSH: the Host Key in it is what
  is asked about, shown and saved. Caret checks certificates itself (sshj's check is off), and writes no CA lines.
- Secrets typed or generated in the server editor live in `HostEditors` (a `ViewModel`), never in
  saved instance state. Types that hold one redact `toString()`.
- What a forwarded agent signs is read first (`ssh/AgentRequest.kt`) and everything in it is hostile
  text: `describe` words the prompt, a destination is named only through `AgentBindings` (the
  Host's signature over the login's own session id), names must pass `isPlainText`. `PUBLISHED_HOST_KEYS` only names, never trusts.
- The command behind a request comes from the server's `ps` (`ssh/RemoteCommand.kt`), run over the
  Session's own connection only when a prompt is due: 2 seconds at most, not again after a failure.
  It is the server's word: through `shownText`, always marked as reported, never used to decide.
- A Signature prompt (`describe`) has one order: the title is the question, the subtitle who asks, then a warning if any, the
  checked facts and the Key, and last, in its own paragraph, the command as the Host reports it. Only what helps decide: a
  Host Key only for a Host without a name, the process only when the purpose isn't proven.
- A Git Signature's commit or tag (`ssh/GitContent.kt`) is read from the buffer file `ssh-keygen` names in
  the same `ps` list, and shown only if its hash is the one in the request. Its path goes into a shell
  command: `GIT_FILE` allows only characters that mean nothing there.
- Stop Agent Forwarding (`SessionManager.stopForwarding`) keeps the Session, for good until a new one: it takes the Keys
  away but closes no channel (`SessionAgent.stop`). A refused channel gets Caret's own message (`refuseChannel`):
  sshj's lacks the language field, and OpenSSH ends the connection over it (`OpenSshStopForwardingTest`).
- A request the user refuses (`isUsersRefusal`, never a timeout or a Session that ended) is refused at once, then
  `StopForwardingDialog` asks whether to stop forwarding: Android's prompt has one button of its own before API 36.1's
  `addFallbackOption`. For 15 s after a refusal
  requests wait for that answer (`SessionAgent.question`), or a prompt would cover it; not longer, as the user may have left.
- A Session's Signature History is `SignatureRecord.session`, in memory only: Session ids start over with the app.
- Public Keys on servers (`ssh/KeyInstaller`, `feature/keys/InstallKeysScreen`): `KeyEdit` adds or removes Keys, every other
  byte kept (Files are "raw", a character per byte), or replaces
  `authorized_keys` with a saved Key. The Keys can also be a pasted `authorized_keys` File, reviewed on the
  phone, for all three (the user's call, 2026-12-29: no URL, the app downloads nothing). The first connection stays open until a second login ran a command, or it puts the
  old File back. OpenWrt's Dropbear reads root's Keys from `/etc/dropbear`; Debian's has that folder too but
  reads `~/.ssh`, so being Dropbear isn't enough. The commands run in `sh -c '…'`: no single quote,
  backslash or exclamation mark in them. A change needs `LiveServerKeyInstallTest`.
- Nothing is replaced unread (`ssh/KeyChanges`): `KeyInstaller.check` reads a server's File, the screen shows what goes,
  comes or changes (a line Caret can't read counts as going), and `install` gets that `KeyCheckResult.Found` and stops if the File is another by then.
  The check's connection waits up to 5 minutes for the replacement, so that is two logins, not three; whoever takes it closes it.
- Confirm Signatures is one switch per Key, on for new Keys: every Signature asks. No approval
  periods or timers (the user's call, 2026-12-25).
- Off the screen, only a forwarded agent's request waits (`AwayNotice`: 60 seconds for Caret to open, then
  the prompt's own 60); Caret's own logins are refused and retried when it opens. `SessionAlerts` posts
  it: one waiting per Session, a sound at most every 5 minutes until Caret opens, no action to approve
  from the notification, and never the command (it can hold a secret). A background Bell is a
  notification under the same limit, and on screen a vibration. Each has its own channel, no setting.
- A Secure Hardware Key may need a fingerprint for every Signature, enforced by the chip (off by
  default, fixed when generated; a fingerprint added to the phone ends the Key). It always asks:
  `gatedSigner` begins the signature, `SignPrompt.unlocks` carries it into the prompt, and only that
  one is signed. The emulator can't test it: a change needs the phone.
- A Key's proof (`hardwareKeyProof`: Public Key line, then the attestation chain) is checked by
  `tools/verify-key-proof` against `tools/attestation-roots.pem` (from
  https://android.googleapis.com/attestation/root; Google adds roots, the last in October 2026).
- sshj has no type for a security key's certificate: `SshjSigning` picks its algorithm itself.
- `SignatureHistory` (`noBackupFilesDir`, no database) records what for, never the data. It must
  never stop a Signature.
- A server sets the Clipboard (OSC 52) only from the Session on screen (`shownSessionId`).
- Connections must notice a dead path. Every backend honours `SshTimings` (`ssh/port`): connect
  timeout, KEX timeout, and keepalives that expect a reply (`keepalive@openssh.com`, want-reply;
  a failure reply counts as alive) closing the transport after `keepAliveMaxMissed` unanswered.
  Never a heartbeat that needs no answer (sshj's and MINA's default). `SessionManager` probes
  every connected session when the default network changes (`core/net/NetworkMonitor`).
  Reconnect delays grow (2 s to 30 s, then 5 minutes once 10 have passed, the user's call, 2026-12-26: `Backoff`)
  across drops too, and start over only once a connection has lasted 30 s, or on a network change, Retry Now or opening Caret. A change to connection behaviour gets a `LiveServerResilienceTest` case (`testing/FaultyLink`: blackhole,
  reset, stalled connect) on both backends. `tools/bakeoff.sh` compares the backends over many runs.
- A manual retry goes through `ServerConnector.reconnect`: the server as it is saved now, with only those of the
  Session's Keys the server still forwards, never an added one. Automatic reconnects keep the old
  spec: they must never prompt.
- A Session is one immutable `LiveSession` with one `SessionState` (`ssh/SessionState.kt`), replaced only in
  `SessionManager.change`, under its lock. Every event names what it belongs to (its connection, its wait), so
  a late one finds something else and does nothing: no flags or counters beside the state. Copy a concurrent
  collection with `ArrayList(...)`, not `toList()`, which throws if the only element goes meanwhile.
- Keys outlive a failed connection too, so Retry still forwards them (the user's call, 2026-12-26). While a
  Session reconnects, `ReconnectingBar` says why the last try failed and offers Retry Now.
- Every biometric prompt goes through `BiometricGate`, which serialises them via `PromptSequencer`.
  Never construct an `android.hardware.biometrics.BiometricPrompt` anywhere else: back-to-back prompts race and fail spuriously.

## Layout (`app/src/main/java/xyz/frentzel/caret/`)
- `AppContainer`: the hand-wired object graph (no DI framework), one per process, owned by
  `CaretApplication`; activities and services read `context.appContainer`.
- `MainActivity` (window, permissions) → `CaretApp` (navigation, prompt dialogs) → `ServerConnector`
  (resolve Credentials and Jump Hosts, open a Session).
- `ssh/`: connection (`SshConnection`, with `SessionBell` and `SessionAgent`), auth (`SshAuth`), ProxyJump (`ProxyChain`),
  agent forwarding (`AgentForwarding`: the agent protocol), host-key verification
  (`TofuKnownHostsVerifier`), `SignatureGate` (biometric confirm bridge for signatures), `RemoteCommands` (what a server runs while it asks),
  `SecurityKeys`. All on the port, none on the library.
- `ssh/port/`: the SSH library's interface. `SshBackend` (`newClient`, `keyFormats`), `SshClient`
  (connect, connectVia, password/public key/keyboard-interactive login, tunnel, shell with an
  optional `AgentHandler`, `exec` for one command, `serverVersion`), `HostKeyCheck`, `Prompter`, `KeyFormats` (private key files to
  `DecodedKey`), and the neutral errors (`SshAuthFailed`, `SshHostKeyRejected`,
  `KeyDecryptionFailed`, `UnsupportedKeyFormat`).
- `ssh/sshj/`: the sshj backend, the only code that imports sshj. `SshjSigning` lets sshj sign
  through Caret's signers (its algorithm choice kept, the key sent as Caret's exact blob).
- `ssh/wire/`: the SSH wire codec, `SshPublicKey` (types, lines, fingerprints, JCA) and
  `SshCertificate`. `ssh/knownhosts/`: known_hosts (hashed, plain, `@revoked`, `@cert-authority`).
- `ssh/sign/`: `SshSigner` (public key, algorithms, full signature blob), `JcaSigner` (software and
  Keystore keys), `CertificateSigner`, `verifySshSignature`.
- `ssh/fido/`: FIDO2 security keys. `Authenticator` (the CTAP2 calls used; `YubiKitAuthenticator`
  on a phone, `SoftwareAuthenticator` in tests), `FidoSigner` (an `SshSigner` for an `SkKey`),
  `SecurityKeyGate` (blocking bridge to the screen: connect, touch, PIN; never stores the PIN),
  `YubiKeyDiscovery` (USB/NFC, only while an operation waits), `ResidentKeyImport` and
  `OpenSshKeyWriter` (resident keys to OpenSSH key files). An sk key is a `PRIVATE_KEY` credential
  recognised by its public key type; forwarded through the agent, `AgentKey.signerFor` gives it a
  signer whose touch prompt says who asks and what for.
- `core/crypto/`: `CredentialVault`, `VaultCrypto` (Keystore: `ALIAS_DEFAULT`, `ALIAS_BIOMETRIC_WINDOWED`),
  `BiometricGate` + `PromptSequencer` (one prompt at a time, settle between prompts, retry a spurious cancel once),
  `CryptoProviders` (JCA order: platform first, Ed25519/X25519 pinned to BouncyCastle, BouncyCastle last).
- `core/log/`: `AndroidLogProvider`, the SLF4J 2 binding sshj logs through (to `android.util.Log`).
- `core/db/`: `CaretDatabase` (platform SQLite: hosts, credentials) and its DAOs (interface +
  `Sqlite*Dao`).
  `core/prefs/`: SharedPreferences wrappers on one `caret_prefs` file (`Prefs.kt`), incl. the single
  global `TerminalProfilePreferences`.
- `terminal/`: renderer, input, gestures, selection, `CellMetrics` (`TerminalGrid.kt`: the only
  touch-to-cell mapping), `TerminalViewState` (scroll, zoom, selection, latches; survives rotation), `TerminalScheme` (fixed Selenized ANSI mapping),
  `KeyRow` + `KeyRowModel` (the single key row: `SessionKey`, then `⎋ ⇥ ⇤ ^ ⌥ ← → ↑ ↓`, every key a
  vector icon (Material Symbols; `ic_key_escape` is Caret's own). Ten equal columns, one above each
  letter Q to P, sized and drawn as HeliBoard's rounded theme, to the pixel (`KeyRowMetrics`, `KeyRowTest`): no eleventh key.
  No keyboard button and no Paste key (the user's call, 2026-12-24): a tap on the terminal brings the
  keyboard back, and holding it offers Paste).
- `feature/`: `home` (servers and open sessions, the one root), `host` (editor: `HostEditorState`, sections, save), `session`
  (terminal), `keys`, `settings`, `nav` (the screen stack: `pushNav`, `popNav`).
- `service/SessionService`: the foreground service that keeps sessions alive. `AppForeground`:
  whether an activity is started (toast vs notification in `SessionAlerts`).
- `ui/design/`: `CaretTheme` (with `CaretTypography`, `CaretShapes`), `Selenized`,
  design tokens and shared components (see Design system).
- `res/drawable/ic_sym_*`: Material Symbols Outlined icons (Apache-2.0), tinted by `Icon`.
- `res/drawable/ic_launcher_*`, `ic_stat_caret`: the icon (cyan chevron + cyan cursor on bg_0),
  filled outlines inside the 33-unit safe circle. Keep foreground and monochrome paths identical,
  and `docs/logo.svg` (the README logo) on the same paths.

## Design system: Selenized Dark only
| Token | Hex | Material 3 role |
|---|---|---|
| bg_0 | `#103c48` | background, surface |
| bg_1 | `#184956` | surfaceContainerLow, surfaceContainer, surfaceContainerHigh (dialogs), key row strip |
| bg_2 | `#2d5b69` | surfaceContainerHighest (key caps, wells, pills), outlineVariant, dividers |
| dim_0 | `#72898f` | onSurfaceVariant, outline |
| fg_0 | `#adbcbc` | onSurface, body text |
| fg_1 | `#cad8d9` | emphasis, cursor |
| cyan | `#41c7b9` | primary and tertiary: the one UI accent (buttons, links, switches, selection, latched modifiers; onPrimary = bg_0), and the logo. At least 4.5:1 on bg_0 and bg_1 (`AccentContrastTest`) |
| blue | `#4695f7` | secondary |
| yellow | `#dbb32d` | warn |
| magenta | `#f275be` | terminal ANSI and server tags only |
| red | `#fa5750` | error, crit |
| green | `#75b938` | ok |

Accents also: magenta `#f275be`, orange `#ed8649`, violet `#af88eb`; bright variants
`#ff665c #84c747 #ebc13d #58a3ff #ff84cd #53d6c7 #fd9456 #bd96fa`.
Terminal ANSI 0–7: bg_1 red green yellow blue magenta cyan dim_0; 8–15: bg_2 + bright accents + fg_1.
Server colours are six tag accents (`Selenized.tagAccents`): orange, yellow, cyan, blue,
violet, magenta. No red or green: beside a server they read as failed and live (the user's call,
2026-12-23). The terminal grid keeps `TerminalSideInset` (4dp) on each side.

Layout and type (Tier 14, a Prompt-like feel: never another app's artwork, icons or branding):
- One root, no tab bar: Home ("Servers") holds open sessions as `LiveSessionCard`s, and
  servers as `HostTile`s in an adaptive grid, always alphabetical (no search, no sort, no
  manual order: the user's call, 2026-12-23; no groups: 2026-12-24). Keys and Settings are top-bar
  actions; Settings is one page. Every other screen is a push with `ScreenScaffold`
  (collapsing `LargeTitleBar`, 112dp expanded, + back). The terminal has no top bar: the
  `SessionKey` (initials, the status square in its corner), first in the key row, opens `SessionSheet` (sessions, Servers,
  Signature History, Stop Agent Forwarding, Close; no Scrollback search: the user's call, 2026-12-27); the system back also goes to Servers.
  A Shell that ends (`exit`, Ctrl+D) closes its Session (2027-01-01): none stays listed as closed.
  When the Session on screen closes either way, the sheet opens as a switcher (`choosing`): Sessions and Servers only.
  Until the user picks one, nothing typed is sent (`takesInput`): a second Ctrl+D must not end the next Session.
- Type: the system sans for all chrome (`CaretTypography`, bold large titles). Mono
  (`ChromeMonoFontFamily`, `MachineText`) only for machine text: `user@host`, fingerprints, key
  types, versions, the terminal and its key row.
- Shape (`CaretShapes`): 20dp tiles and cards, 14dp grouped sections, 10dp badges, `PillShape`
  for session tabs and chips; key caps 10dp.
- One choice from a few is a `PickerRow` (`SettingsPicker`), or a segmented row for three short
  options; not a column of radios. Pickers beside outlined fields are inset 16dp to the fields' text.
- Lists of settings are `GroupedSection`s of `GroupedRow`s (bg_1 cards, inset hairlines in bg_2,
  small-capitals labels). A server's badge is `HostBadge` (initials in its accent).
- A field that takes a secret needs `SecureWindow()` beside it on a screen, or `secure = true` on its
  `AlertDialog` (`ui/design/WindowProtection.kt`, enforced by `tools/check-invariants.sh`). Every
  `AlertDialog` hides other apps' overlays. The terminal can be captured, on purpose.
- Dialogs use `ui/design/AlertDialog` (body in fg_0; Material's dim_0 body is under 3:1 on bg_1,
  enforced by `tools/check-invariants.sh`). It scrolls its body: no `verticalScroll` inside one. A confirm button that destroys something uses
  `destructiveButtonColors()`.
- Technical terms are capitalised in UI text, mid-sentence too (the user's rule, 2026-12-23):
  Key (and Keys), Security Key, Host Key, Jump Host, Agent Forwarding, Private Key, Public Key, Passphrase,
  Certificate, Fingerprint (a key's; not the finger), Key Type, Key Row, Scrollback,
  Secure Hardware, Biometric Unlock, Signature, Physical Keyboard, Password, Username, Hostname,
  Credential, Vault, Shell, Clipboard, Verification Code, Authenticator, Authentication, Key
  Exchange, Legacy Algorithms, Quantum-safe, the terminal settings Font, Cursor, Bell,
  and (2026-12-24) Host, Session, File, Channel, Unused Keys, Signature History, Git, Key Handle, Secret, Columns × Rows,
  and (2026-12-27) Server (and Servers), Sign In ("signs in" and "signing in" stay lowercase),
  and (2026-12-28) Commit and Tag (Git's; not `git commit`, the command).
  Button labels capitalise every main word ("Copy Public Key"); titles, menu items and switches don't (but "Add or Remove on Servers", the user's call, 2026-12-28). The app's everyday objects stay lowercase:
  label, connection. Not in internal exception or log text, SQL, or text
  matched against a library's messages.
- Saved entries are "Servers" in the UI (titles, buttons, dialogs); "host" is for the remote
  machine (host keys, "on the host") and in code.
- Surfaces on bg_2 set `contentColor` explicitly too: bg_2 is also `primaryContainer`, so Material's
  default there is the accent (which made fingerprints the accent colour).
- Containers on bg_1 set `contentColor = onSurface` explicitly: bg_1 is also `surfaceVariant`, so
  Material's default content colour there is dim_0.
- Screenshots for design review: `tools/screenshots.sh` renders every `*Screenshots` test
  (`-Pcaret.screenshots`), copies the PNGs to `docs/screenshots/` and rewrites the README gallery
  between `<!-- gallery:start -->` and `<!-- gallery:end -->`. Menus and dialogs are captured from the real screen with `openedScreenshot` (`savePopup` for menus). Its `SHOTS` list is the gallery's order
  and captions; a new screenshot needs an entry or the script fails. Review only, not golden tests.
  The README's five highlights are `terminal-session` (a real session to the test server,
  `LiveSessionScreenshots`), `home-sessions`, `host-editor`, `keys` and `settings`. Run the
  script when a screen changes.

## Security documents
`docs/SECURITY-MODEL.md` lists each security promise with the test that checks it, and what Caret
can't protect against. A change that touches one updates it; a new promise needs a test first.
`SECURITY.md` is the reporting policy. `.github/workflows/advisories.yml` looks the shipped libraries up
in OSV weekly (`tools/check-advisories.py`).

## Open checks
There is no issue file (removed 2026-12-25; the history is in `git log -p -- ISSUES.md`). Still to confirm:
- On the phone: a request and a Bell with Caret in the background and the phone locked (the notification,
  its sound, and the fingerprint prompt right after the tap), also with a chip-enforced Key.
- On the phone: the chip-enforced fingerprint and Share Proof with a new test Key, a Session that
  dropped in the background asking at once when Caret opens, and a real YubiKey over USB and NFC.
- On an Android 17 phone: with the local network permission refused, a local server's failure says so, and
  Allow Access asks, or opens the system settings once Android has stopped asking.
- Installing Public Keys on a real OpenWrt router (`/etc/dropbear`), and pasting a long `authorized_keys` File on the phone.
- On the phone: `exit` with the keyboard open gives way to the Session switcher, and the keyboard comes back after picking a Session.
- On the phone: cancelling a Signature prompt brings up "Stop Agent Forwarding?", with no other prompt over it.
- A login with a Verification Code against OpenSSH with PAM.
- A test that failed rarely, on MINA only (test-only, not in the app): `exit closes the Session and its connection`
  (then `exit ends the tab as disconnected`) in `LiveServerSessionManagerTest`. If it fails again, CI keeps the report that names the cause.
