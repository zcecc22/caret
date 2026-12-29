# What Caret protects, and what it doesn't

Each promise names the test or script that checks it. Tests marked *emulator* run in CI on an
Android emulator, the others on the JVM. Paths are left out: test names are unique in `app/src`.

## Your Keys and Passwords

| Promise | Checked by |
|---|---|
| Saved Passwords and Private Keys are encrypted with a key held in the Android Keystore. | `VaultCryptoTest` (*emulator*) |
| A Secure Hardware Key is generated in the phone's security chip and can't be exported. If the chip can't make it, Caret refuses instead of falling back to software. | `HardwareKeyTest` (*emulator*) |
| You can prove that to someone else: the phone's certificates for the Key lead to Google's roots. | `tools/verify-key-proof`, `tools/test-verify-key-proof.py`, `HardwareKeyProofTest` |
| With Require Fingerprint for Every Signature, the prompt unlocks one Signature and no more, and a Key is never made without the requirement you asked for. | `SignatureGateTest`, `HardwareKeyTest` (*emulator*) |
| A Key asks before every Signature, unless you turned that off for it. No approval covers a second one. Turning it off needs your fingerprint. | `SignatureGateTest`, `ConfirmSignaturesTest`, `LiveServerSessionTest` |
| While Caret is off the screen nothing is signed with a Key that asks. A request waits up to a minute for you to open Caret, and the usual prompt follows. The notification can't approve it, and leaves out the command. | `SignatureGateTest`, `SecurityKeyGateTest`, `SessionAlertsTest`, `LiveServerSessionTest` |
| A server that asks again and again while Caret is off the screen has one request waiting, and makes a sound at most every five minutes. | `SessionAlertsTest` |
| A request through the forwarded agent says what it is for. A destination is named only if that Host's own signature proves it, and data Caret can't identify is said to be unidentified. | `AgentRequestTest`, `OpenSshAgentTest` (the real `ssh` and `git`) |
| A commit or tag is shown only if its hash is the one being signed; otherwise the prompt says just "Git data". | `GitContentTest`, `OpenSshAgentTest` (the real `git`) |
| Text a Host puts in a request, a commit or a command line can't hide, reorder or add lines to the prompt. | `AgentRequestTest`, `RemoteCommandTest`, `GitContentTest` |
| Every use of a Key is in its Signature History, on this phone only. | `SignatureHistoryTest`, `LiveServerAuthTest`, `OpenSshAgentTest` |
| A forwarded agent offers only the Keys you picked for that server, and never sends a Private Key. | `AgentForwardingTest`, `AgentKeyResolutionTest` |
| Retrying a Session never forwards a Key you have since deselected or deleted, or one it didn't forward before, and a Key you have since set to confirm its Signatures asks. | `MainActivityTest` |
| A Security Key's PIN goes to the Security Key and is never stored. | `LiveServerSecurityKeyTest`, `SecurityKeyGateTest` |
| Dialogs and screens where you enter a Password, Passphrase, PIN or Private Key can't be captured in a screenshot or recording. | `WindowProtectionTest`, `tools/check-invariants.sh` |
| No other app can draw over Caret's dialogs. | `WindowProtectionTest` |
| Stop Agent Forwarding takes the Keys back at once: a waiting request is refused, later ones get no Key, a reconnect doesn't forward again, and the Session stays open. | `LiveServerSessionTest`, `OpenSshStopForwardingTest` (the real `sshd`), `SessionManagerTest` |
| After you refuse a request, Caret asks whether to stop Agent Forwarding too, and for 15 seconds that Session's requests wait for your answer instead of covering the question. | `LiveServerSessionTest`, `SessionAgentTest`, `SessionManagerTest`, `SecurityKeyGateTest` |
| Adding or removing one Key leaves every other byte of a server's File as it was. | `KeyChangesTest`, `LiveServerKeyInstallTest` |
| Installing Public Keys shows every Key first, and refuses a pasted File with any line that isn't one. | `AuthorizedKeysTest`, `InstallKeysScreenTest` |
| Before a server's Keys are replaced, Caret shows which go, come or change, with lines it can't read; if the File changed since, it stays. | `KeyChangesTest`, `LiveServerKeyInstallTest` (also the real `sshd`), `InstallKeysScreenTest` |
| Installed Keys stay only if a second login works and gets a Shell; if it doesn't, the old File is put back over the first connection. Half a File is never installed. | `LiveServerKeyInstallTest` (also the real `sshd`) |
| Errors about a Private Key never quote it. | `KeyFormatsContractTest` |

## The connection

| Promise | Checked by |
|---|---|
| A server's Host Key is never trusted without your answer, and there is no "accept all". | `LiveServerHostKeyTest`, `HostKeyRevokeTest`, `tools/check-invariants.sh` |
| A changed Host Key blocks the connection, also if the server presents a Key Type it never used before. | `LiveServerHostKeyTest` |
| A server with a Host Certificate is known by the Host Key in it: the Fingerprint shown is the one the server's owner sees, and a renewed Certificate raises no false alarm. | `OpenSshHostCertificateTest` (the real `sshd`) |
| The key exchange is post-quantum with every server that offers one Caret knows. | `OpenSshCryptoTest`, `LiveServerCryptoTest` |
| Older algorithms are used only for servers where you allow them. | `LiveServerCryptoTest`, `SshjConfigTest` |

## A hostile server's output

| Promise | Checked by |
|---|---|
| Only the Session on screen can set the Clipboard. It can't read it. | `LiveServerTerminalTest` |
| Inline images, which could use up the phone's memory, never reach the terminal engine. | `ImageSequenceFilterTest`, `OverlongSequenceTest` |
| An error in the terminal engine ends that Session, not the app. | `LiveServerTerminalTest` |

## The app you install

| Promise | Checked by |
|---|---|
| The published APK can be rebuilt from its source, byte for byte except the signature. | `tools/reproduce.sh`, CI's `reproducible` job |
| GitHub signs a statement of which commit and workflow built it (from v0.15.0). | `gh attestation verify` |
| Every dependency is checked against a recorded SHA-256. | `gradle/verification-metadata.xml` |
| The libraries in the app are looked up weekly in a public vulnerability database. | `tools/check-advisories.py` |
| No analytics, crash reports or accounts. Caret connects only to the servers you add. | the source |

## What Caret can't protect against

- **A rooted or infected phone.** Whoever controls Android can read what the app reads, and can use
  a Secure Hardware Key while the phone is in their hands, though not copy it.
- **Your unlocked phone in someone else's hands**, unless the Credential needs Biometric Unlock (off
  by default) or the Key confirms its Signatures (on by default, but off on a phone that had no
  fingerprint set up when the Key was added).
- **Confirm Signatures is Caret's own check.** Caret asks for your fingerprint and then signs; the
  security chip itself would sign without it. Only a Secure Hardware Key generated with Require
  Fingerprint for Every Signature is refused by the chip. That refusal is Android's and the chip's
  work: no automatic test here covers it, as the emulator has no fingerprint.
- **A proof's limits.** It shows where a Key was made and what its hardware enforces, not who holds the
  phone. It rests on Google's roots and the phone maker's keys.
- **A hostile server you type into.** It sees everything you type and can show you anything. With
  Agent Forwarding on, its administrator can ask your Keys to sign while you are connected. A Key that
  confirms its Signatures shows what each is for. One that doesn't signs without asking, and you only
  see it in the Signature History, which holds the last 500 requests and can be pushed out by more.
- **What was signed before you stopped.** Stop Agent Forwarding ends further Signatures. A login already
  approved stays open, and so does anything the server did with it.
- **A server that lies about the command.** Caret asks the server which command is behind a request, by
  listing your processes there. A hacked server can answer anything. Trust the title of the
  prompt, which names only a proven destination, more than the command at its end.
- **What a commit changes.** A proven commit's message and author are what you sign, but the author is
  whatever was typed, and the prompt can't show the changes themselves. If the server doesn't show
  Caret the commit, the prompt says only "Git data".
- **Wrong Public Keys that you paste.** Whoever wrote the list you copied decides who gets in. Compare the Fingerprints before you replace anything.
- **A server that lies about its Keys.** A check shows what the server says is in one File. A hacked server can
  hide a Key, and one that also reads Keys from elsewhere lets those in too. Removing a Key doesn't end
  connections it already opened.
- **A login check that proves too little.** After installing Keys, Caret knows that its own login still
  works, not that every Key does. A server that also reads Keys from another file still accepts those.
  If the phone loses both connections between the change and the check, the new Keys stay, and the old
  File is beside them as `authorized_keys.caret-old`.
- **A first connection someone intercepts.** Compare the Fingerprint with one you got another way.
- **What you copy.** Text on the Clipboard can be read by the app you paste it into and by your
  keyboard.
- **Screenshots of the terminal.** They are allowed on purpose. On Android 13 and later the recent
  apps screen doesn't show the terminal. Android 12 has no way to hide it.
- **The source itself.** Reproducing a build proves that the APK is this source, not that the source
  is good. Caret has not been audited by an outside party.
