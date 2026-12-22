# CLAUDE.md

## What this is
**Caret** (`xyz.frentzel.caret`): a minimal, Selenized-dark Android SSH client, forked from
[Shellwave](https://github.com/LordOfPolls/Shellwave). GPLv3. Upstream attribution stays in
`LICENSE`, `NOTICE` and the README. The branch is `main`. Remotes:
`github` (`git@github.com:zcecc22/caret.git`, runs CI and releases) and `origin` (the user's own git
server). **Never push to upstream Shellwave.**
Source: https://github.com/zcecc22/caret (`SOURCE_REPOSITORY_URL` in `LicenseScreen.kt`).

The README, `NOTICE` and the licence screen say the fork is experimental, largely AI-written and
not affiliated with Shellwave, and credit upstream for the code. Keep that wording, and keep
`NOTICE`'s third-party list matching the real dependencies and bundled assets.

## Commit policy
- Never `git commit`, `git push`, `git tag`. The user signs commits with a YubiKey and says when.
- Leave changes in the working tree. When asked, propose conventional-commit messages
  (`feat(scope): ...`, `fix(...)`, `refactor(...)`, `chore(...)`), see `ISSUES.md` → Proposed commits.

## Build
- `ANDROID_HOME=/opt/android-sdk`, JDK 21, platform `android-37.2`, build-tools `37.0.0`.
- Single variant (no flavours). Gate, run after every change set:

```sh
./gradlew assembleDebug testDebugUnitTest lintDebug \
  && tools/check-invariants.sh HEAD \
  && test -z "$(git status --porcelain terminal-core/src)"
```

- Release R8 check: `./gradlew assembleRelease -Pcaret.allowDebugSignedRelease=true` (local only).
- No adb/device on this machine: say in the issue's note in `ISSUES.md` what still needs a device.
- SSH behaviour is tested end to end on the JVM: `app/src/test/.../testing/TestSshServer.kt` (Apache
  MINA SSHD, test-only) and `OpenSshServer.kt` (the local `/usr/sbin/sshd` as this user, skipped if
  absent). A connection bug gets a `LiveServer*Test` that fails before the fix. Security keys are
  tested through the real `SecurityKeyGate` with `SoftwareAuthenticator` and `SecurityKeyScreen`
  (`app/src/test/.../ssh/fido/SecurityKeyTesting.kt`) in place of a YubiKey and the screen. Poll with
  `waitFor`, no fixed sleeps; client tests verify host keys with `TofuKnownHostsVerifier`.
- Database tests run on Robolectric (test-only). Every Robolectric class needs
  `@ConscryptMode(ConscryptMode.Mode.OFF)`: otherwise Robolectric installs Conscrypt JVM-wide, and
  the sshj tests that run after it in the same JVM fail on Conscrypt's Ed25519 keys.
- The local SDK's binaries aren't executable for this user: run apksigner as
  `java -jar /opt/android-sdk/build-tools/37.0.0/lib/apksigner.jar`.

## Releases
- `.github/workflows/release.yml` runs on a pushed `vMAJOR.MINOR.PATCH` tag. The version comes only
  from the tag, via `-Pcaret.versionName` (`app/build.gradle.kts`). Never hard-code
  versionName/versionCode. `0.x` tags publish as prereleases.
- Never create or push a tag unless the user asks. Tags are signed: `git tag -s`.
- The signing key is the user's, made with `tools/gen-signing-key.sh` (default
  `~/.local/share/caret-signing/`), and stored in the `CARET_RELEASE_*` repository secrets. v0.1.0
  is signed with it, so it must never change, or installs can't update. Never read its password
  file or print secret values. `docs/RELEASING.md` is the user-facing release guide.

## Invariants
- `terminal-core/src/` is vendored Termux: do not modify (its `build.gradle.kts` is project glue).
- Never delete the database or drop a table (`deleteDatabase`, `DROP TABLE`: destroys the vault), and
  never `PromiscuousVerifier` (accepts any host key). Both enforced by `tools/check-invariants.sh`.
- Lint runs with `warningsAsErrors` and no baseline file: fix findings, don't baseline or suppress them.
- Stable dependencies only (no alpha/beta/rc).
- Colours come from `ui/design/Selenized.kt` via the theme. No `Color(0x...)` or
  `android.graphics.Color.X` elsewhere (enforced by `tools/check-invariants.sh`). XML that needs a
  colour before Compose draws (window background, launcher icon) uses `res/values/colors.xml`.
- The database is the platform's SQLite (`core/db/CaretDatabase`, a `SQLiteOpenHelper`), schema
  `CaretDatabase.SCHEMA` at version 1: snake_case, rowid keys, integrity in the schema (foreign keys
  with RESTRICT / SET NULL / CASCADE, CHECKs, defaults), covered by `CaretDatabaseSchemaTest`. It
  replaced the Room schema of v0.1.0 and v0.1.1 before anyone installed them (the user's call,
  2026-12-22), so a v0.1.x database is not supported. From the first release that has installs, a schema change bumps
  `VERSION`, adds an `onUpgrade` step and a test that upgrades a file from the version before.
- Crypto providers: `CryptoProviders.install()` sets the order (platform first, Ed25519/X25519 pinned
  to Bouncy Castle, Bouncy Castle last, sshj on JCA order). Don't put Bouncy Castle back at position
  1 or name it in sshj. Bouncy Castle cannot be dropped: Android has no Ed25519 `KeyFactory` at any
  API level, sshj only encodes Ed25519 keys named "EdDSA"/"Ed25519" (Conscrypt's aren't), X25519 is
  platform-only from API 33, and sshj uses it directly for encrypted PEM (bcpkix), PuTTY v3 and
  ML-KEM. Switching to Apache MINA SSHD wouldn't change that (checked 2026-12-22).
- Every biometric prompt goes through `BiometricGate`, which serialises them via `PromptSequencer`.
  Never construct an `android.hardware.biometrics.BiometricPrompt` anywhere else: back-to-back prompts race and fail spuriously.

## Layout (`app/src/main/java/xyz/frentzel/caret/`)
- `AppContainer`: the hand-wired object graph (no DI framework), one per process, owned by
  `CaretApplication`; activities and services read `context.appContainer`.
- `ssh/`: sshj connection, auth, ProxyJump (`ProxyChain`), agent forwarding, host-key verification,
  `SignatureGate` (per-signature biometric confirm bridge), `SecurityKeys` (loading `sk-*` keys
  with their signer).
- `ssh/fido/`: FIDO2 security keys. `Authenticator` (the CTAP2 calls used; `YubiKitAuthenticator`
  on a phone, `SoftwareAuthenticator` in tests), `FidoSigner` (sshj's `SecurityKeySigner`),
  `SecurityKeyGate` (blocking bridge to the screen: connect, touch, PIN; never stores the PIN),
  `YubiKeyDiscovery` (USB/NFC, only while an operation waits), `ResidentKeyImport` and
  `OpenSshKeyWriter` (resident keys to OpenSSH key files). An sk key is a `PRIVATE_KEY` credential
  recognised by its public key type; forwarded through the agent, `AgentKey.boundTo` gives it a
  signer whose touch prompt names the host asking.
- `core/crypto/`: `CredentialVault`, `VaultCrypto` (Keystore: `ALIAS_DEFAULT`, `ALIAS_BIOMETRIC_WINDOWED`),
  `BiometricGate` + `PromptSequencer` (one prompt at a time, settle between prompts, retry a spurious cancel once),
  `CryptoProviders` (JCA order: platform first, Ed25519/X25519 pinned to BouncyCastle, BouncyCastle last).
- `core/log/`: `AndroidLogProvider`, the SLF4J 2 binding sshj logs through (to `android.util.Log`).
- `core/db/`: `CaretDatabase` (platform SQLite, schema v1: hosts, credentials, host_groups) and
  its DAOs (interface + `Sqlite*Dao`).
  `core/prefs/`: SharedPreferences wrappers on one `caret_prefs` file (`Prefs.kt`), incl. the single
  global `TerminalProfilePreferences`.
- `terminal/`: renderer, input, gestures, selection, `TerminalScheme` (fixed Selenized ANSI mapping),
  `KeyRow` + `KeyRowModel` (the single key row: `ESC TAB S+TAB CTRL ALT PASTE ← → ↑ ↓` + keyboard toggle).
- `feature/`: `home` (hosts), `host` (editor), `session` (terminal), `keys`, `settings`, `nav`.
- `service/SessionService`: the foreground service that keeps sessions alive. `AppForeground`:
  whether an activity is started (toast vs notification in `SessionAlerts`).
- `ui/design/`: `CaretTheme`, `Selenized`, `Wordmark`, design tokens and shared components.
- `res/drawable/ic_sym_*`: Material Symbols Outlined icons (Apache-2.0), tinted by `Icon`.
- `res/drawable/ic_launcher_*`, `ic_stat_caret`: the icon (cyan chevron + magenta cursor on bg_0),
  filled outlines inside the 33-unit safe circle. Keep foreground and monochrome paths identical,
  and `docs/logo.svg` (the README logo) on the same paths.

## Design system: Selenized Dark only
| Token | Hex | Material 3 role |
|---|---|---|
| bg_0 | `#103c48` | background, surface |
| bg_1 | `#184956` | surfaceContainerLow, surfaceContainer, key row strip |
| bg_2 | `#2d5b69` | surfaceContainerHigh(est), outlineVariant, dividers |
| dim_0 | `#72898f` | onSurfaceVariant, outline |
| fg_0 | `#adbcbc` | onSurface, body text |
| fg_1 | `#cad8d9` | emphasis, cursor |
| cyan | `#41c7b9` | primary (onPrimary = bg_0) |
| blue | `#4695f7` | secondary |
| yellow | `#dbb32d` | warn |
| magenta | `#f275be` | tertiary, brand accent: wordmark and icon cursor, selected nav, latched modifiers (onTertiaryContainer = br magenta). Never status |
| red | `#fa5750` | error, crit |
| green | `#75b938` | ok |

Accents also: magenta `#f275be`, orange `#ed8649`, violet `#af88eb`; bright variants
`#ff665c #84c747 #ebc13d #58a3ff #ff84cd #53d6c7 #fd9456 #bd96fa`.
Terminal ANSI 0–7: bg_1 red green yellow blue magenta cyan dim_0; 8–15: bg_2 + bright accents + fg_1.

## Work pipeline
Development work is queued in `ISSUES.md`, in tiers. Follow the protocol at the top of that file.
