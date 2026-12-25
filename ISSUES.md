# ISSUES: Caret pipeline

## Protocol
1. Take the first open (`[ ]`) issue in the lowest tier whose `Depends` are all `[x]`.
2. Implement it within its scope.
3. Run the gate (see `CLAUDE.md`).
4. When it passes: tick it `[x]`, add a one-line note, and add its message to **Proposed commits**.
5. If the gate still fails after two fix attempts: mark it `[!]` with the error, skip it and anything that depends on it, and continue.
6. **Never commit.** Anything that needs a device to verify is said in the issue's note.

Status: `[ ]` open · `[x]` done · `[!]` blocked

Tiers 0-21 are done and committed. Their scopes, notes and commit messages are in this file's git
history (`git log -p -- ISSUES.md`).

---

Tiers 22-27 come from a critical review of the whole project (2026-12-24). The user's calls: do
all of it, and only document the v0.10.0 database break.

## Tier 22: bugs

### [x] T22.1 Touches land on the right cell
One mapping, `CellMetrics` (`TerminalGrid.kt`), for drawing, taps, selection, handles and mouse
reports. It fixes the vertical miss: rows are drawn a little lower than taps assumed. The feared
sideways drift did not show with the two fonts tried, whose advance is a whole number of pixels
here. Device: tap and select at the right edge, and just inside a row's top and bottom.
### [x] T22.2 Permissions on a first start
Local network and notifications are one request; two back to back lost the second. The banner
follows system settings and opens them. No test: device, first start on Android 17.
### [x] T22.3 The server editor keeps its Key
State and Secrets live in a `ViewModel`, so rotating or folding keeps a generated Key
(`HostEditorsTest`). "Save to Keys" covers process death. Device: rotate and fold in the editor.
### [x] T22.4 A Certificate must match its Key
Checked against the stored public line, so no Vault unlock and no decoding on the main thread.
### [x] T22.5 Reconnecting keeps the screen
The old screen stays until the new connection is up, and retries stay RECONNECTING.
### [x] T22.6 Typing jumps to the bottom
### [x] T22.7 Links and search across wrapped rows
### [x] T22.8 The PIN before the tap
For `verify-required` Keys and resident Keys. A Security Key without a PIN, or without credential
management, now says so only after a PIN is typed. Device: a real YubiKey over NFC.
### [x] T22.9 The log File survives rotation in the picker

## Tier 23: trust and safety

### [x] T23.1 Another Key Type is a changed Host Key
It used to read as a first connection. `LiveServerHostKeyTest`, both backends.
### [x] T23.2 A Host Key that can't be saved says so
### [x] T23.3 Clipboard writes from a server (OSC 52)
Only from the Session on screen, with a switch in Settings (on). No size cap of our own: the engine
already stops at 16 KB.
### [x] T23.4 No Secrets in `toString()`

## Tier 24: performance

### [x] T24.1 Database flows remembered, with a loading state
### [x] T24.2 TalkBack text only while an accessibility service is on
### [x] T24.3 Search in chunks, off the main thread
### [x] T24.4 32 KB reads
8 MB of output, JVM, three rounds each: 1,905 hops to the main thread down to 239, and about 190 ms
down to about 150 ms.
### [x] T24.5 Reconnect waits for a network
### [x] T24.6 Home's previews refresh at most four times a second

## Tier 25: structure

### [x] T25.1 Large files split
`AddEditHostScreen`, `SessionsScreen`, `MainActivity`, `SshConnection` and `KeysScreen`. Imports
sorted in every file.
### [x] T25.2 Server groups removed (the user's call, 2026-12-24)
A server that took its colour from its group is now uncoloured. Older files keep the unused table
(`CaretDatabaseSchemaTest`).

## Tier 26: build, CI and release

### [x] T26.1 CI builds with R8
### [x] T26.2 Device tests and a smoke test of the shrunk build
CI's `device` job, `tools/device-tests.sh`; there is no emulator on this machine. The device tests
passed in CI (2026-12-24). The first run was green without proof that the shrunk build signed in, so
the script now fails unless `sshd` logged a login. The device tests had not compiled
since `setSignatureConfirmation` was added.
### [x] T26.3 Full exceptions, and reports kept from failed runs
### [x] T26.4 Actions pinned to commits
### [x] T26.5 Release notes use the README's wording
### [ ] T26.6 A smaller APK
- Depends: a green `device` job
- The X.509 reviewer's message files are out (31 KB). Open: narrow
  `-keep class org.bouncycastle.** { *; }`, most likely the largest part of the 10.3 MB of code.
  Revert if the smoke test or a device test fails.
### [x] T26.7 `justfile` no longer checks a deleted folder

## Tier 27: docs and wording

### [x] T27.1 The v0.10.0 database break is in the README
### [x] T27.2 README, NOTICE, PRIVACY, `.gitignore`, stale comments
### [x] T27.3 The invariant check also finds ARGB integer literals
### [x] T27.4 Wording (the user's, 2026-12-24)
Host, Session, File, Channel, Unused Keys, Key Handle, Secret and Columns × Rows capitalised; every
word on buttons; "server" for saved entries.

## Tier 28: sane defaults, less is more (the user's, 2026-12-24)

### [x] T28.1 Removed: Key Enrolment, Session logs, the Recent row, the trusted Host Keys filter
Nothing in the app runs one-shot commands any more, so `exec` is gone from `ssh/port`. The sign-in
tests open a shell instead, `ShrunkSmokeTest` too.
### [x] T28.2 Settings is Font, Font size, trusted Host Keys and About
Removed: Fira Code, Source Code Pro, Roboto Mono, line height, Cursor style and blink, Scrollback
lines, Wheel speed, the Clipboard and Bell switches, hiding the Key Row. Stored values are ignored.
### [x] T28.3 A blinking bar Cursor
Blinks only for a connected Session on screen; typing restarts it, so it is visible while it moves.
### [x] T28.4 v0.11.0 converts the database, once
v0.10.0 added two columns to version 1 without converting saved files, so an update in place crashed
as soon as the server list loaded. `OneTimeConversion.kt` rebuilds a version 1 file (v0.2.0 to
v0.10.2) in the final layout, version 2, in one transaction. Tested with each shipped layout, and on
the emulator with a Key sealed by the Keystore.
### [x] T28.5 The next release drops the conversion
v0.11.0 converted the user's phone, the only install (confirmed 2026-12-24). The conversion, its
tests, its exception in the invariant check and the `bell` channel removal are gone.
### Needs a device
- A Physical Keyboard with the Key Row showing.
- The Bell.
- Scrolling in tmux and vim, and the Cursor in both.

## Tier 29: touch in tmux (the user's phone, 2026-12-24)

### [x] T29.1 Holding selects text in tmux
With mouse tracking on, the gesture code had no long press and no pinch. Both work now, and dragging
on after a hold extends the selection, with tracking or without.
### [x] T29.2 Faster scrolling, slower arrow keys
A wheel step per 3 rows of travel (was 5). A held arrow key dragged away repeats at most 3 times
faster (was 8), over twice the distance.
### [x] T29.3 Nerd Font symbols, and the three Fonts back
Symbols Nerd Font Mono 3.5.1 is the fallback behind every Font, a picked File too. Fira Code, Source
Code Pro and Roboto Mono are back (T28.2 removed them). `⏴⏵⏶⏷`, in no Android font, are drawn as
`◂▸▴▾`.
### [x] T29.4 A calmer Agent Forwarding prompt
"Sign with …?", who asked, and Cancel, like the sign-in prompt.
### Needs a device
- Holding and dragging in tmux, the scroll speed, and a dragged arrow key.

## Tier 30: a bug sweep, and faster wheel scrolling (2026-12-24)

Found by reading the whole app; each has a test that failed before its fix.

### [x] T30.1 A wheel step per 2 rows (was 3)
### [x] T30.2 Connections
- After a reconnect, a drag in less, man or vim still wrote to the old connection.
- Closing a Session ends a Jump Host's open question, and the question names the Jump Host.
- Reconnect delays keep growing until a connection has lasted 30 s: a server that ended every login
  was dialled every 2 s for good.
- A Session Android won't start from the background leaves no dead tab, and the error says so.
- Cancelling a Session that waits behind another Security Key prompt works at once.
### [x] T30.3 Touch and selection
- A selection is dropped when the grid changes or a drag redraws a full-screen program; a tap with
  text selected only dismisses it, on a link too.
- A touch Android takes away is no tap, flick or arrow key press.
- A drag no longer spends a latched Ctrl or Alt.
- Selection handles follow the new cells after a zoom, and the finger while their window moves.
- A wider grid while scrolled back keeps the view inside the shorter Scrollback.
### [x] T30.4 Screens
- A typed OVERRIDE counts for one changed Host Key only.
- A rotation during a save closes the form instead of offering to add the server twice.
- An emoji in a server's name is not cut in half in its badge.
### Checked, not a bug
- `clear` while scrolled back: the view already returns to the live screen.
### Needs a device
- The scroll speed in tmux; whether the selection handles still jitter; dragging in `less` after
  Wi-Fi to cellular.

## Tier 31: a Key Row that matches HeliBoard (2026-12-24)

### [x] T31.1 Ten keys above Q to P
HeliBoard v4.2's rounded theme at its defaults, from its own formulas (`KeyRowMetrics`): about 37 by
52dp on a 412dp phone. The session pill is a regular key, its status a small square in the corner.
Tablets lay letters out differently and don't line up.
### [x] T31.2 No Paste key and no keyboard button
A tap on the terminal brings a dismissed keyboard back, with mouse tracking too; Paste is in the menu
that holding opens.
### Needs a device
- Whether the keys line up with HeliBoard's, upright and sideways; the back gesture hiding the
  keyboard and a tap bringing it back.

## Tier 32: after v0.14.0 (2026-12-24)

### [x] T32.1 Shorter, more formal signing prompts
"Signature Request", then which Host requests it with which Key (the user's call); a Key with an
approval period still says how long the approval remains valid. Signing in matches: "Authentication
Request", then which server requests it with which Key.

## Tier 33: a deep bug search after v0.14.1 (2026-12-24)

Every item but the last four has a test that failed before the fix.

### [x] T33.1 Terminal input
- A latched Alt or Ctrl was ignored by Backspace and stayed on for the next letter.
- Ctrl+Alt with a letter on a Physical Keyboard lost the Alt (Emacs' C-M-f).
- A reconnect took the focus out of the search field.

### [x] T33.2 Selection and scrolling
- After a combining accent or an emoji variation selector, holding selected the wrong text.
- The right half of a wide (CJK) character selected the next one; an end could take in too much.
- With the view scrolled back, `clear` or a full-screen program left it pointing at rows that no
  longer exist; a selection stayed over the other screen's text.

### [x] T33.3 Rotation
- The terminal went back to the Session it was opened with, undoing a switch.
- After opening Caret from its notification, each rotation on Home reopened the terminal.

### [x] T33.4 Connecting
- Two quick taps on a server opened two Sessions.
- An approval period didn't cover requests for the same Key and Host that were already waiting.

### [x] T33.5 Small ones, without a test of their own
- A rotation brought back a dismissed keyboard, and moved an open search to its first match.
- A cancel at the moment a Security Key connects now reaches the key.
- The README claimed Certificates for every key type: sshj has none for Security Keys. The README
  says so, and picking one gives the reason (tested).
- The notification's button is "Disconnect All".

Needs a phone: rotation with a dismissed keyboard, and the search bar while a connection is repaired.

## Tier 34: a second deep bug search (2026-12-24)

Every item has a test that failed before the fix.

### [x] T34.1 Strings from the server
- The image filter could be passed: after a string too long for the engine, with a leading zero
  (`01337;`), or with an escape sequence inside a string. The engine would then buffer an image of
  100 MB or more, enough to end the app and every Session.
- An OSC, DCS or APC too long for the engine spilled onto the screen, such as a Clipboard copy (OSC 52)
  over about 100 KB. It is now dropped whole.
- `ImageSequenceFilter` holds each string back and passes it whole or not at all.
  `OverlongSequenceTest` checks it against the engine with random input.

### [x] T34.2 Questions while connecting
- With several login questions, closing the Session or tapping Cancel at the first showed the next.
- A Host Key that arrived after its attempt had ended opened a dialog nothing would close.

### [x] T34.3 Screens
- A server's tile opened a Session that had ended, though a live one was open too.
- Forgetting a Host Key that was already gone cleared its own message at once.

## Tier 35: a third deep bug search (2026-12-24)

Every item has a test that failed before the fix.

### [x] T35.1 A new server could open another one's Session
- Deleting the newest server while its Session was open, then adding a server, gave the new one the old
  id: its tile opened the old machine's Session, under the new name. Ids deleted while the app runs
  are no longer used again (`CaretDatabase.insertRow`; the layout is unchanged).

### [x] T35.2 Private Key files
- A Key pasted with a space or BOM in front, indented, with its line breaks lost, or with text around
  it was refused. `keyFileText` (`ssh/port`) keeps only the key block, for every backend.
- The error for a damaged Key could quote the Private Key on screen (sshj's wording). It has Caret's
  own wording now, and the server editor explains a wrong Passphrase or File as the Keys screen does.

### [x] T35.3 Security Keys and Jump Hosts
- Cancelling while a Security Key was being opened left its connection open and the search for keys on.
- One approval with a period covered every Jump Host on the same address, whatever its port.
- A login the Jump Host rejected was described by the server's own login type.

Needs a phone: cancelling just as a YubiKey connects, then using it again.

---

Tiers 36-41 lead to 1.0, with security as the selling point (2026-12-25). The user's calls: all four
security features and all four hardening items, GitHub only without Google's developer
verification, and a build anyone can reproduce.

## Tier 36: app hardening

### [x] T36.1 Secrets stay out of screenshots
`SecureWindow()` on the server editor, `secure` on the dialogs that take a secret
(`WindowProtectionTest`), and an invariant for new fields.
### [x] T36.2 No terminal in the recent apps screen
Android 13 and later. No test: the platform has no way to read it back.
### [x] T36.3 Other apps can't draw over a dialog
Every `AlertDialog`, not only the prompts, so none can be forgotten.

Needs a phone: the recent apps card, and a screenshot of the server editor being refused.

## Tier 37: trustworthy releases

### [x] T37.1 Reproducible build
It already was: v0.14.1, built by GitHub, came out identical here. `tools/reproduce.sh` checks it, and CI
builds twice. The dependency list only Google can read is gone from the APK.
### [x] T37.2 The release workflow in two jobs
Tests no longer run beside the signing key. The tag's signature is checked, and GitHub attests the
build. Its first real run is v0.15.0.
### [x] T37.3 Security policy and model
`SECURITY.md` and `docs/SECURITY-MODEL.md`. Writing it added a test that a server can't read the Clipboard.
### [x] T37.4 Weekly check for known vulnerabilities
### [x] T37.5 Repository settings
Private vulnerability reporting and alerts are on. `main` can't be force-pushed or deleted, and a
pushed `v*` tag can't be moved or deleted: a failed release gets the next version number.

## Tier 38: see what you sign
### [x] T38.1 Read the request, prove the destination, and show both
Logins, Git data, other signed data, or unidentified. A login's destination is proven by OpenSSH's
`session-bind@openssh.com`. Tested with the real `ssh`, `git` and `ssh-keygen`, and with forged,
replayed and damaged requests. Needs a phone: how much of a long request the fingerprint prompt shows.
### [x] T38.2 The command behind a request, and one Confirm Signatures switch (the user's, 2026-12-25)
The prompt lists facts instead of a sentence: command, process, requesting Host, proven Host Key, Key.
The command comes from the server's `ps` over the Session's connection. The approval periods are gone:
Confirm Signatures is a switch, on for new Keys. The period column left the layout without a conversion.
Needs a phone: how much of the prompt shows without scrolling, and the switch on the saved Key.

## Tier 39: Signature history
### [x] T39.1 A local history per Key
Filed under the Key's fingerprint, so nothing is passed through the connection code. A run of the same
request takes one line.
## Tier 40: Secure Hardware Keys
### [x] T40.1 Fingerprint enforced by the security chip
Needs the phone: generate a Key with the switch on, sign in twice (two prompts), refuse one, and a
forwarded `git push`. The emulator has no fingerprint.
### [x] T40.2 Share Proof, and a checker for it
Checked on Google's samples from Android 9, 16 and 17. Needs the phone: a proof from Caret itself.
## Tier 41: Certificates for Security Keys
### [x] T41.1 Sign in with an sk Certificate
Signs in to the real `sshd` with software keys of both types. Needs a real YubiKey. MINA has no type
for it, so its run is skipped.
### [x] T41.2 A wrong Passphrase for an old PEM Key sometimes read as "not a Key File"
About 1 in 256. Found by the gate failing at random.

## Tier 42: Towards 1.0
### [x] T42.1 Rebuilding a release matched only sometimes
R8 picked one of two parameter types for a coroutines method, at random per process: 6 of 10 rebuilds
of v0.17.0 differed from the published APK, in types only, not in code. A keep rule settles it (60 of 60 runs
identical), and `reproduce.sh --twice` repeats the R8 step.
### [x] T42.2 README opening for 1.0
### [x] T42.3 Dependencies
Libraries, plugins, Gradle and the SDK were current. Updated `checkout`, `setup-java` and
`upload-artifact` in the workflows; not yet run in CI.
### [x] T42.4 Bug search: signing, reconnects and the proof checker
- `verify-key-proof` without a public key said to compare the file's first line, which can name another
  Key than the one proven. It now writes the Key out from the certificate.
- A locked sensor, or Android closing the prompt, read as "You refused the Signature." The second also
  ended a reconnect for good. Each now has its own reason (`refusalFor`).
- A Session whose Key asks for a fingerprint waited up to 30 s after Caret was opened. Opening Caret
  now retries at once (`SessionManager.retryWaiting`).
- Needs the phone: drop a Session in the background, open Caret, and the prompt should come at once.

## Proposed commits

Not yet committed: nothing.

Committed as:
- `fix: reconnect when Caret opens, honest signing refusals, and the proven Key named` (T42.4)
- `chore(ci): update the workflow actions` (T42.3)
- `fix(build): make R8's output the same every time` (T42.1)
- `docs: open the README with what Caret can show` (T42.2)
- `feat(keys): fingerprint enforced in hardware, provable Keys, Security Key Certificates` (T40, T41: one commit, they share files)
- `feat(agent): see the command and purpose behind each Signature, and a history` (T38, T39)
- `feat(security): keep secrets out of screenshots and block overlays on dialogs` (T36)
- `build: reproducible releases, a split release workflow and a security policy` (T37)
- `fix: three bug searches: server ids, image filter, pasted Keys, rotation and more` (T33-T35, one commit, the tiers share files)
- `fix(ui): shorter, more formal signing prompts` (T32)
- `fix(ui): a neutral prompt when a Host uses the forwarded agent` (T29.4)
- `feat(terminal): select and pinch in tmux, Nerd Font symbols, and three Fonts back` (T29)
- `refactor(db): remove the one-time conversion` (T28.5)
- `feat(db): convert the database once to its final layout` (T28.4)
- `fix(db): open files saved before v0.10.0` (T28.4)
- `feat!: sane defaults, less is more: ...` (T28)
- `feat!: a full review: ...` (T22-T27, one commit, the tiers share files)

## Open follow-ups (for the user)
- Flaky test, MINA only: `LiveServerSessionManagerTest > exit ends the tab as disconnected and closes
  the connection [mina]` failed once in the v0.6.2 release run (2026-12-22) at the `awaitStatus` in
  line 59, then passed on rerun, 8 times locally, and 30 times under CPU load. An exit test on the
  same path (`LiveServerSessionTest > exit on the server reports a clean end`) failed once before
  (run 50909031386). The cause is unknown: CI printed only `AssertionError`, without the message
  naming the status the tab was stuck in, and kept no test report. MINA's server sends EOF before
  CLOSE and its client handles them in order, so `EofChecked` in `ssh/mina/MinaBackend.kt` should
  see a clean end. Since T26.3 CI prints full exceptions and
  keeps the reports, so the next failure will say. MINA is test-only, so the app is not affected.
- Stress run, 2026-12-22: the unit test suite 100 times in a row. 5 runs failed, all on MINA and all
  one test-server race: `TestSshServer.awaitShell` returned a shell MINA had created but not yet
  started, so `TERM` or the first PTY size could be missing (`LiveServerSessionTest`'s xterm PTY test
  3x, `LiveServerSessionManagerTest`'s connect and resize tests 1x each). Fixed: `awaitShell` waits
  for `start`; the two classes then passed 100 runs out of 100. No app bug showed up, and the exit
  flake above did not recur.
- `PRIVACY.md` has a generic contact; NOTICE names you as the copyright holder of the modifications.
