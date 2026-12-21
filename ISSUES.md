# ISSUES: Caret pipeline

## Protocol
1. Take the first open (`[ ]`) issue in the lowest tier whose `Depends` are all `[x]`.
2. Implement it within its scope.
3. Run the gate (see `CLAUDE.md`). Before T1.2 the gate uses the `Foss` variants.
4. When it passes: tick it `[x]`, add a one-line note, and add its message to **Proposed commits**.
5. If the gate still fails after two fix attempts: mark it `[!]` with the error, skip it and anything that depends on it, and continue.
6. **Never commit.** Device-only checks go to **Manual test checklist**.

Status: `[ ]` open · `[x]` done · `[!]` blocked

---

## Tier 0: Toolchain

### [x] T0.1 SDK 37 / build-tools 37.0.0 baseline
- Depends: none
- Scope: add `buildToolsVersion = "37.0.0"` to `app` and `terminal-core`. compile/target are already 37. Bump AGP, Gradle and the catalogue to the latest stable releases where a newer one resolves (biometric included). Get the build green.
- Files: `app/build.gradle.kts`, `terminal-core/build.gradle.kts`, `gradle/libs.versions.toml`, `gradle/wrapper/gradle-wrapper.properties`
- Acceptance: the Foss gate passes using build-tools 37.0.0.

## Tier 1: Removals (sequential)

### [x] T1.1 Strip release and store infra
- Depends: T0.1
- Scope: delete `fastlane/`, `fdroid/`, `assets/screenshots`, `cliff.toml`, `CHANGELOG.md`, the workflows `release.yml`, `close-stale.yml` and `pr-description.yml`, `tools/prepare-release.sh`, `tools/version.sh`, `tools/check-pr-body.sh`, the funding file, the PR template and the release recipes in `justfile`. Simplify `ci.yml`.
- Acceptance: the gate passes and no remaining file references the deleted ones.

### [x] T1.2 Remove billing and the play/foss flavours
- Depends: T1.1
- Scope: remove `productFlavors`, `src/play`, `src/foss`, `core/billing`, `SupportPreferences`, `SupportPromptDialog`, the supporter row in settings and the billing dependency. Update the paths in `tools/check-invariants.sh` and CI.
- Acceptance: a single variant, and the `assembleDebug` gate passes.

### [x] T1.3 Remove scripts and automation
- Depends: T1.2
- Scope: `feature/scripts`, `feature/glance`, `ScriptRunner`, `ScriptPickerDialog`, the trigger services and activities, `BackgroundTriggerPolicy`, `TriggerAuthStash` (if unused), `WakeOnLan`, the automation and widget prefs, manifest entries, widget XML, the glance dependency and the Scripts destination. The entities stay until T2.1.
- Acceptance: the gate passes and nothing in the UI or manifest references scripts.

### [x] T1.4 Remove SFTP and the remote editor
- Depends: T1.3
- Scope: the SFTP browser, remote editor, drafts, path picker, file transfer, `UriFileTransfer`, `SftpFailure`, `RemoteEntry`, overflow-menu entries, sora-editor, `assets/textmate` and the matching keep rules.
- Acceptance: the gate passes.

### [x] T1.5 Remove port forwarding
- Depends: T1.4
- Scope: `TunnelsSection`, `Socks5Forwarder`, the forwarding code in `SshConnection`/`SessionManager` and the host-editor section. The entity and DAO stay until T2.1. Keep ProxyJump.
- Acceptance: the gate passes and ProxyJump tests still pass.

### [x] T1.6 Remove the reachability probe, config import/export and the fold/split layout
- Depends: T1.5
- Scope: the probe and its prefs and marker, the lifecycle-process dependency, `ConfigExport`/`ConfigImport`, `ImportSshConfigScreen`, `SshConfigParser`, `SessionsSplitLayout`, `FoldPosture`, the navigation rail, and the window/adaptive dependencies.
- Acceptance: the gate passes.

### [x] T1.7 Remove theme and scheme options
- Depends: T1.6
- Scope: the `ColourTheme` and theme-mode prefs, the Dynamic/Schematic/Nothing schemes, light mode, the scheme editor, `SchemeHarmonizer`, the colour picker, the material dependency, the Doto font and `values-night`. The scheme entity stays until T2.1.
- Acceptance: the gate passes and the app is dark only.

## Tier 2: Reset and rename

### [x] T2.1 Fresh database (v1) and vault without legacy paths
- Depends: T1.7
- Scope: drop the unused entities (scripts, runs, port forwards, schemes, key-bar layouts). Collapse to `version = 1`, delete `Migrations.kt`, the old schemas and `MigrationTest`. Drop the legacy `ALIAS_BIOMETRIC` per-use path and the re-seal.
- Acceptance: the gate passes and `app/schemas/.../1.json` is regenerated.

### [x] T2.2 One global terminal profile
- Depends: T2.1
- Scope: replace `TerminalProfileEntity` and the per-host profile/scheme/key-bar overrides with global prefs.
- Acceptance: the gate passes and the host editor has no profile pickers.

### [x] T2.3 Rename to Caret (`xyz.frentzel.caret`)
- Depends: T2.2
- Scope: namespace and applicationId, the Kotlin package move, the class renames, DB and prefs names, channel IDs, strings, signing env vars, version 0.1.0 (code 1), README, NOTICE and PRIVACY.
- Acceptance: the gate passes, and grepping for `shellwave|lordofpolls` matches only the credit lines.

## Tier 3: Features

### [x] T3.1 Selenized Dark design system
- Depends: T2.3
- Scope: add `Selenized.kt`, make `CaretTheme` the only scheme, map the status colours, make Selenized Dark the only terminal scheme, set the window theme, sweep out hex literals.
- Acceptance: the gate passes and no `Color(0x` appears outside `Selenized.kt`.

### [x] T3.2 Termius-style single key row
- Depends: T2.3
- Scope: `KeyRow` with ESC TAB S+TAB CTRL ALT PASTE ← → ↑ ↓, plus a keyboard toggle pinned at the right. Arrows repeat. Delete the key-bar layouts and the cursor cluster.
- Acceptance: the gate passes and unit tests cover the key mappings.

### [x] T3.3 Fix the biometric-signature race on fast confirms
- Depends: T2.3
- Scope: serialise prompts in `BiometricGate`, wait for the previous `BiometricFragment` to go away, retry once on a transient `ERROR_CANCELED` we did not initiate, log error codes, and fix the `MainActivity` mapping.
- Acceptance: the gate passes and new JVM tests cover the retry/settle policy.

### [x] T3.4 App icon, notification icon and wordmark
- Depends: T3.1
- Scope: adaptive icon (bg_0 ground, cyan chevron, yellow underscore), monochrome version, `ic_stat_caret`, wordmark.
- Acceptance: the gate passes and a preview is rendered if a rasteriser is available.

## Tier 4: Finish

### [x] T4.1 Dead-code sweep
- Depends: T3.1–T3.4
- Scope: orphaned components, prefs, strings, resources and keep rules. Desugaring if unneeded. Shrink the lint baseline.
- Acceptance: the gate passes.

### [x] T4.2 Release R8 build check
- Depends: T4.1
- Acceptance: `assembleRelease -Pcaret.allowDebugSignedRelease=true` succeeds.

### [x] T4.3 Docs
- Depends: T4.2
- Scope: CLAUDE.md layout, README feature list, final checklist and proposed commits.

## Tier 5: Bug sweep

### [x] T5.1 Codebase bug sweep
- Depends: T4.3
- Scope: read the whole app for correctness and security bugs (session lifecycle, SSH connect/teardown,
  vault, host keys, agent, input, links, host editor, enrolment) and fix what is confirmed.
- Acceptance: each fix has a test where it can run on the JVM; the gate and the release build pass.

---

## Notes log
- T0.1: build-tools 37.0.0 pinned. Gradle 9.9.4, AGP 9.5.3, biometric 1.4.0, sshj 0.50.0, BC 1.87, hilt 2.61, ksp 2.3.16, core 1.20.0 and minor androidx bumps. **Held back:** Kotlin 2.4.21 (Hilt 2.61 can't read Kotlin 2.5 metadata yet) and Compose BOM 2026.09.00 (Compose 1.13 needs compileSdk 37.1, and only `android-37.0` is installed). Follow-up: install platform 37.1, then bump the BOM.
- T1.1: Removed fastlane, F-Droid, release workflows, git-cliff, changelog, funding, PR template and release recipes. justfile is now hooks/check/release-check. CI uses JDK 21 and build-tools 37. The invariant test now turns off gpg signing in its temp repo (it was blocking on the YubiKey). README image links are fixed in T2.3.
- T1.2: Single build variant. Removed Play Billing, the supporter row and prompt, and the flavour source sets. The terminal-core guard now covers only terminal-core/src (the vendored code), because pinning build-tools edits its build.gradle.kts.
- T1.3: Removed scripts, run history, widgets, QS tiles, app shortcuts, external triggers, WoL and MAC detection, and the trigger auth stash. ScriptRunner became RemoteExec, the foreground exec path that key enrolment still needs. The app error dialog moved into MainActivity. Pulled forward from T1.6: config import/export and ~/.ssh/config import (they depended on the deleted prefs), and SettingsScreen is now in its final minimal form (Terminal, Trusted host keys, About).
- T1.4: Removed the SFTP browser, remote editor, file transfer dialogs, upload/download, SshConnection's SFTP/SCP/exec helpers, sora-editor and the TextMate assets, and the FileProvider. Pulled forward from T1.6: the fold/tabletop split layout, the list-detail scaffold and the full-width toggle. SessionsScreen now shows one terminal and switches through the tab rail.
- T1.5: Removed local, remote and SOCKS5 forwarding: TunnelsSection, Socks5Forwarder, the SshConnection forwarders, SessionManager tunnel state and auto-start, the tunnel count in the notification, and the forward copy on host duplication. ProxyJump is unchanged. The entity and DAO go in T2.1.
- T1.6: Removed the reachability probe and its marker and prefs, the navigation rail, androidx.window and material3-adaptive. Config I/O and the split layout already went in T1.3/T1.4. lifecycle-process stays because SessionAlerts uses ProcessLifecycleOwner.
- T1.7: Selenized Dark is now the only theme, which pulls part of T3.1 forward: ui/design/Selenized.kt holds the palette and the M3 role mapping, ShellwaveTheme takes no parameters, StatusColors map to green/yellow/red/dim_0, the window theme is dark on bg_0, and group/host swatches use the Selenized accents. The terminal scheme is a fixed TerminalScheme object, applied once in Application.onCreate. Removed: AppearancePreferences (theme mode, colour theme, exact colours), the Schematic/Nothing/dynamic schemes, SchemeHarmonizer, ColorPickerDialog and custom colours, the scheme editor (the file is renamed TerminalProfileFields.kt), the per-host scheme override, SessionSummary.colorScheme, Doto with its licence, and values-night. ColorSchemeEntity/Dao and HostEntity.colorSchemeId stay registered with Room until the T2.1 reset.
- T2.1: Room is collapsed to version 1 with hosts, credentials, terminal_profiles and host_groups. Deleted: Migrations.kt, schemas 1-12, MigrationTest, the androidTest schema assets, the room-testing dependency, and the script, script-run, port-forward, colour-scheme and key-bar-layout entities and DAOs. HostEntity lost colorSchemeId, keyBarLayoutId and macAddress. The key-bar layout screen, the per-host layout picker and SessionSummary.keyBarLayoutId are gone, and the key bar uses the default keys until T3.2. Vault: the legacy per-use ALIAS_BIOMETRIC is gone, and with it the CryptoObject prompt form and the opportunistic re-seal, so only ALIAS_DEFAULT and ALIAS_BIOMETRIC_WINDOWED remain. The androidTest sources still compile. The new app/schemas/.../1.json is regenerated but not staged.
- T2.2: TerminalProfileEntity/Dao and the per-host profile override are gone. A plain TerminalProfile data class lives in SharedPreferences (core/prefs/TerminalProfilePreferences.kt), SessionManager reads it at connect, and SessionsScreen and Settings observe it with rememberPrefState, so font and line-height edits apply live. Host duplication is now a pure duplicatedHost() copy with a JVM test. Room is down to hosts, credentials and host_groups. AddEditHostScreen dropped the override sub-editor and its saveable-state wrapper.
- T2.3: Renamed to Caret: namespace and applicationId xyz.frentzel.caret, sources moved with git mv to xyz/frentzel/caret in main/test/androidTest. CaretApplication, CaretTheme, CaretDatabase, CaretNavigationBar, Theme.Caret, ic_stat_caret, caret.db, caret_prefs, tmux session 'caret', CARET_ENROLL_* markers, the default key comment 'caret', CARET_RELEASE_* signing variables and -Pcaret.allowDebugSignedRelease. Version 0.1.0 (1). The README is rewritten with fork credit, the NOTICE header carries the GPLv3 section 5 modification notice, PRIVACY.md is rewritten for the reduced feature set, and CONTRIBUTING.md is removed. ACCESS_NETWORK_STATE is dropped (it was for the probe only). The Wordmark is now 'caret>_' (from T3.4). Test fixtures and the optional live-container test keep their shellwave strings, because key fixtures embed them. Open items for the user: SOURCE_REPOSITORY_URL still points at upstream until the fork has its own public repository (needed before distributing, GPLv3 section 6); the PRIVACY.md contact is generic; NOTICE names the user as copyright holder.
- T3.1: Most of this landed with T1.7 (Selenized.kt, the M3 role mapping, StatusColors, the dark window theme on bg_0, Selenized swatches, the fixed TerminalScheme). This issue adds the sweep: the TerminalCanvas fallback and the session backdrop now use TerminalScheme instead of BLACK. A new check-invariants.sh rule rejects Color(0x...) and android.graphics.Color.X outside ui/design/Selenized.kt, with two new cases in test-check-invariants.sh. TerminalSchemeTest pins the ANSI 0-15, fg/bg/cursor and engine-property mapping.
- T3.2: New terminal/KeyRow.kt replaces KeyBar.kt. It is one 40dp row on bg_1 with 1dp bg_2 dividers: ESC TAB S+TAB CTRL ALT PASTE ← → ↑ ↓, then a keyboard toggle pinned outside the scroll. The cells share the width equally with a 40dp minimum and scroll once they don't fit. CTRL/ALT latch, drawn cyan and underlined, with stateDescription active/inactive. Arrows auto-repeat at the system key-repeat timing. PASTE calls connection.onPasteTextFromClipboard(), which goes through the engine's bracketed paste. S+TAB is KEYCODE_TAB with KEYMOD_SHIFT, encoded by the engine as ESC [ Z (sendSpecialKey takes extra modifiers). FloatingKeyboardToggle stays for the physical-keyboard case. terminal/KeyRowModel.kt holds RowKey/RowKeyAction plus shouldHideKeyBar. Deleted: KeyBar.kt, KeyBarLayoutModel.kt (custom layouts, macros, cursor cluster) and its test. KeyRowModelTest covers the order, the back-tab/tab/escape encodings, the repeat set and the descriptions. The cells are 40dp tall, under the 48dp touch-target guideline; they are edge to edge, so the whole cell is the target.
- T3.3: Root cause, reasoned from the code without a device to reproduce: the vault's 'Unlock vault to connect' prompt is followed at once by SignatureGate's 'Sign in with ...?' prompt. androidx.biometric reuses its activity-scoped BiometricViewModel and a BiometricFragment that is still dismissing, so after a fast tap the second authenticate() fails straight away with ERROR_CANCELED, and MainActivity's runCatching{}.isSuccess turned that into DECLINED, then SignatureRefused, then an auth failure. Fix: a new core/crypto/PromptSequencer that BiometricGate runs every prompt through, on Main, one at a time under a single Mutex. Before each prompt it waits until 'androidx.biometric.BiometricFragment' is gone and 300ms have passed since the last prompt (capped at 1.5s). A transient ERROR_CANCELED/ERROR_HW_UNAVAILABLE gets one retry after settling again, if the activity is still started. Error codes are logged with Log.w. MainActivity now rethrows CancellationException, logs BiometricAuthException codes and other failures, and maps both to a refusal. PromptSequencerTest (9 JVM tests) covers the settle wait, the stuck-fragment cap, retry once, no retry for a user decision or a gone screen, serialisation and the minimum gap. SignatureGateTest is unchanged because SignatureGate's contract did not change. Not yet confirmed on a device: see the manual checklist.
- T3.4: New adaptive icon: a bg_0 ground, a cyan chevron and a yellow underscore cursor, drawn as filled outlines (a 10-unit polyline with square ends and a mitred point, plus a 20x7.5 bar). The furthest point is 31.1 from the centre, inside the safe circle of 33. The monochrome layer is the same two paths. ic_stat_caret is the chevron alone, centred. colors.xml carries brand_icon_ground/mark/cursor from Selenized, and the old light/dark brand pair and the wave/slash mark are gone. The Wordmark 'caret>_' was done in T2.3. The geometry was computed and checked by the scratchpad script icon/icon.py (it asserts the safe-zone reach), and a preview (full square with the safe circle, circle mask, monochrome, status icon) is at /tmp/claude-1000/s/338339040408/scratchpad/icon/preview.png.
- T4.1: Dead code removed: CredentialDao.updateSealed (its only caller was the reseal dropped in T2.1) together with its fakes in 5 test files and the androidTest CredentialDaoResealTest; core/util/ContrastRatio (+ test), whose only user was the scheme audit; extractParamNames/substituteParams (scripts), leaving posixQuote and its injection tests; and the empty keepRules/rules.keep template plus the androidx.work keep rule (WorkManager is not a dependency). Desugaring is dropped: lint NewApi is clean at minSdk 31 without it. lint-baseline.xml is deleted, and the 14 findings it hid are fixed instead: InlinedApi (ACCESS_LOCAL_NETWORK gated to API 37, POST_NOTIFICATIONS to 33, foreground type specialUse only on 34+ and 0 below), LocalContextResourcesRead (LocalResources), ModifierParameter (modifier moved to the first optional parameter; every call site uses named arguments), UseKtx (toUri, edit{}), plus the 5 Autoboxing hints (mutableInt/Long/FloatStateOf). Lint now runs with no baseline and reports nothing. Kept: material-icons-extended, because 31 icons are in use, about half from the extended set; R8 strips the unused ones in release, and copying the vectors in by hand isn't worth it. Also kept: the broad sshj/BouncyCastle keep rules, which are load-bearing (name-based lookup).
- T4.2: assembleRelease -Pcaret.allowDebugSignedRelease=true passes (R8 full mode, 11.6 MB APK). From the mapping file: all of net.schmizz.sshj and org.bouncycastle are kept by name. In com.hierynomus.sshj (not covered by a keep rule, as upstream), 41 classes are kept and renamed and 9 are removed. The removed ones are only static holders (BlockCiphers, ChachaPolyCiphers, StreamCiphers, ExtendedDHGroups, ...) whose factory methods R8 inlined; every $Factory class they returned is kept. sshj negotiates algorithms by Factory.getName() strings, not by class lookup, so nothing reachable is lost. The keep rules are upstream's minus the dead androidx.work rule. A real connect with the release build is on the manual checklist.
- T4.3: CLAUDE.md now covers the final layout (PromptSequencer, KeyRow/KeyRowModel, TerminalScheme, the prefs file, the icon geometry), the no-baseline lint rule, the enforced colour invariant and the one-gate-for-all-prompts rule. The README feature list was checked against what remains. The manual test checklist and the open follow-ups are written. The last upstream-name sweep leaves only intended credit (NOTICE, README, CLAUDE.md, the licence screen), SOURCE_REPOSITORY_URL and test fixtures.

- T5.1: Bug sweep, 13 fixes, 22 new tests (310 total). **Sessions:** SessionTabBody is keyed by session id, so a tab switch no longer shows the previous session's emulator, scroll position or selection on a FAILED/reconnecting tab (upstream bug). Closing a tab now also cancels its pending host-key dialog (HostVerificationGate.cancelSession), which could otherwise stay up for 180 s and still write known_hosts. **Connections:** a failed auth or host-key rejection no longer leaks the target's socket and transport/keepalive threads (SshConnection.connect disconnects when the chain throws), and a jump host that fails partway is torn down too (it was registered only after success). **Vault:** after a new fingerprint is enrolled, the invalidated biometric key is regenerated on the next save, where before every biometric save failed until app data was cleared; the unlock error now says why. **Host editor:** editing a host onto a new credential deletes the old password row (it stayed sealed in the DB, invisible); port must be 1-65535, with an error state on the field; a double tap on Save no longer inserts the host twice. **MainActivity:** a failed quick-connect "save host" no longer crashes the app (the effect had no error handling), and cancellation is rethrown, not swallowed into a connect that drops the approved agent keys. **Enrolment:** an authorized_keys without a trailing newline had the new key glued onto its last line, corrupting the existing key; now terminated first like ssh-copy-id, tested by running the real command in /bin/sh. **Links:** "Open" is limited to http(s) and IPs; other schemes from remote output (intent:, market:, app deep links) are copy-only. **Input:** latched CTRL uses the hardware Ctrl table (^[ ^@ ^\\ ^_), CTRL+ALT latched together both apply, and a held arrow no longer sends one extra press on release. **Quick connect:** `[v6addr]:port` parses (brackets were kept in the hostname), out-of-range ports fall back to 22 like non-numeric ones. **Not fixed:** keyboard-interactive auth still fails with sshj's NPE (upstream TODO in SshAuth.kt). sshj's UserAuthImpl dereferences currentMethod after authenticate() nulls it, so a late auth packet is the likely trigger, but confirming needs a keyboard-interactive server.

## Proposed commits
- `build: pin build-tools 37.0.0 and update Gradle, AGP and dependencies` (T0.1)
- `chore: strip release and store tooling` (T1.1)
- `refactor: drop billing and the play/foss flavours` (T1.2)
- `refactor: remove scripts, widgets, tiles, shortcuts and wake-on-LAN` (T1.3)
- `refactor: remove SFTP, the remote editor and the split session layout` (T1.4)
- `refactor: remove port forwarding` (T1.5)
- `refactor: remove the reachability probe and the navigation rail` (T1.6)
- `refactor: make Selenized Dark the only theme and terminal scheme` (T1.7)
- `refactor(db): reset to schema v1 and drop the legacy vault alias` (T2.1)
- `refactor(settings): store one global terminal profile in preferences` (T2.2)
- `refactor!: rename the app to Caret (xyz.frentzel.caret)` (T2.3)
- `feat(ui): enforce the Selenized palette and test the terminal colour mapping` (T3.1)
- `feat(terminal): replace the key bar with a single Termius-style key row` (T3.2)
- `fix(biometric): serialise prompts and settle between them so a fast confirm no longer fails the signature` (T3.3)
- `feat(brand): add the Caret icon and wordmark` (T3.4)
- `chore: remove dead code, desugaring and the lint baseline` (T4.1)
- `docs: describe the Caret layout, invariants and manual test plan` (T4.3)
- `fix: session state per tab, connection leaks, vault key invalidation, enrolment newline and other sweep findings` (T5.1)

T4.2 changed no files. The google-material dependency was removed after T1.7 was ticked, so it
belongs in the T1.7 commit. If you would rather commit once, a single
`feat!: fork Shellwave as Caret, a minimal Selenized Dark SSH client` covers all of it.

## Manual test checklist
No adb on the build machine, so these need a phone. Install a debug build (`app/build/outputs/apk/debug/`)
on a fresh device or profile; it installs next to upstream Shellwave without conflict.

**Fresh install and vault (T2.1, T2.3)**
- [ ] First launch: dark from the first frame (no white flash), Caret wordmark, empty host list.
- [ ] Add a host with a password and connect. Kill the app, reopen, connect again (the vault unlocks).
- [ ] Turn on biometric unlock for a key and connect: one "Unlock vault to connect" prompt, then connected.

**Biometric signature race (T3.3), the main fix**
- [ ] Key with biometric unlock *and* "confirm each signature". Connect and touch the sensor the
      instant each prompt appears (vault prompt, then signature prompt). Repeat 10 connects in a row:
      all succeed, no "Signature refused".
- [ ] Same with ProxyJump through a host using the same key (several signatures in quick succession).
- [ ] Press Cancel on the signature prompt: the connect fails as declined, with no retry loop.
- [ ] Background the app while a signature prompt is up: the connect fails as cancelled, not declined.
- [ ] If anything fails: `adb logcat -s BiometricGate MainActivity` shows the error codes.

**Agent forwarding**
- [ ] With forwarding on, run `ssh-add -l` on the host, then a `git commit -S` signed with a
      forwarded key (each signature prompts if confirmation is on).

**Key row (T3.2), on a ~360dp-wide phone**
- [ ] The row reads `ESC TAB S+TAB CTRL ALT PASTE ← → ↑ ↓` plus the keyboard toggle at the far right,
      with no horizontal scroll needed at 360dp.
- [ ] ESC leaves insert mode in vim; TAB completes in the shell; S+TAB cycles backwards (e.g. in a
      completion menu) by sending `ESC [ Z`.
- [ ] CTRL then `c` interrupts; ALT then `b` moves back a word. A latched key shows cyan + underline
      and releases after one keypress.
- [ ] Holding an arrow auto-repeats; a short tap sends one.
- [ ] PASTE inserts the clipboard (bracketed paste: a multi-line paste into `cat` does not run lines).
- [ ] The keyboard toggle hides and brings back the IME. With a hardware keyboard attached, the row
      hides and the floating toggle remains.
- [ ] The 40dp height (under the 48dp target guideline) is comfortable to hit; TalkBack reads each key.

**Icon (T3.4)**
- [ ] Launcher icon on a light and a dark wallpaper, under circle/squircle masks, and with themed
      icons on (Android 13+). Notification icon in the status bar while a session runs.

**Platform edge cases (T4.1)**
- [ ] On an Android 12 (API 31-33) device: a session starts its foreground service (type 0 there)
      and connects. This also checks the build without core-library desugaring.
- [ ] On Android 16+/API 37: the local-network permission prompt appears and LAN hosts connect.
- [ ] Release build (T4.2): connect with password, an Ed25519 key and an RSA key, and over ProxyJump.

**Bug sweep (T5.1)**
- [ ] Two sessions, one CONNECTED and one FAILED: switching tabs shows each one's own screen, scroll position and key latches.
- [ ] Wrong password on a host: after the failure, `ss -tn` on the server shows no lingering connection from the phone.
- [ ] Close a tab while "Trust this host key?" is showing: the dialog disappears.
- [ ] Biometric-protected password host, then add a fingerprint in system settings: connecting says a fingerprint was added; re-entering the password in the host editor saves.
- [ ] Enrol a key on a host whose `authorized_keys` has no trailing newline: both keys work afterwards.
- [ ] Tap an `https://` link in output: Open is offered. Tap a `market://` link: only Copy.
- [ ] Latch CTRL then type `[`: vim leaves insert mode. Latch CTRL+ALT then `x`: the app sees M-C-x.
- [ ] Hold ↑ at a shell prompt: history steps back once per repeat, with no extra step on release.
- [ ] Quick connect `user@[::1]:22` against an IPv6-reachable host connects.

## Open follow-ups (for the user)
- `SOURCE_REPOSITORY_URL` (`feature/settings/LicenseScreen.kt`) still points at upstream. Point it at
  the fork's own public repository before distributing any build (GPLv3 section 6).
- `PRIVACY.md` has a generic contact; NOTICE names you as the copyright holder of the modifications.
- Compose BOM is held at 2026.09.00 and Kotlin at 2.4.21 (see T0.1). Install platform `android-37.1`
  to take the next BOM; move Kotlin once Hilt reads 2.5 metadata.
- `material-icons-extended` is still a dependency (T4.1). R8 strips it in release.
- Keyboard-interactive auth is broken by an NPE inside sshj (upstream TODO, see T5.1). Needs a server
  with keyboard-interactive auth to reproduce before it can be fixed.
- The app has no release signing key configured yet (`CARET_RELEASE_*`).
