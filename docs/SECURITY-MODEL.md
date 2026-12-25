# What Caret protects, and what it doesn't

Each promise names the test or script that checks it. Tests marked *emulator* run in CI on an
Android emulator, the others on the JVM. Paths are left out: test names are unique in `app/src`.

## Your Keys and Passwords

| Promise | Checked by |
|---|---|
| Saved Passwords and Private Keys are encrypted with a key held in the Android Keystore. | `VaultCryptoTest` (*emulator*) |
| A Secure Hardware Key is generated in the phone's security chip and can't be exported. If the chip can't make it, Caret refuses instead of falling back to software. | `HardwareKeyTest` (*emulator*) |
| A Key set to confirm Signatures never signs without your approval. An approval period covers one Key and Host, and ends when the screen turns off. | `SignatureGateTest`, `ApprovalResetTest` |
| A forwarded agent offers only the Keys you picked for that server, and never sends a Private Key. | `AgentForwardingTest`, `AgentKeyResolutionTest` |
| A Security Key's PIN goes to the Security Key and is never stored. | `LiveServerSecurityKeyTest`, `SecurityKeyGateTest` |
| Dialogs and screens where you enter a Password, Passphrase, PIN or Private Key can't be captured in a screenshot or recording. | `WindowProtectionTest`, `tools/check-invariants.sh` |
| No other app can draw over Caret's dialogs. | `WindowProtectionTest` |
| Errors about a Private Key never quote it. | `KeyFormatsContractTest` |

## The connection

| Promise | Checked by |
|---|---|
| A server's Host Key is never trusted without your answer, and there is no "accept all". | `LiveServerHostKeyTest`, `HostKeyRevokeTest`, `tools/check-invariants.sh` |
| A changed Host Key blocks the connection, also if the server presents a Key Type it never used before. | `LiveServerHostKeyTest` |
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
- **Your unlocked phone in someone else's hands**, unless the Credential needs Biometric Unlock or
  the Key confirms its Signatures. Both are off by default.
- **The confirmation is Caret's own.** For Confirm Signatures, Caret asks for your fingerprint and
  then signs. The security chip itself would sign without it.
- **A hostile server you type into.** It sees everything you type and can show you anything. With
  Agent Forwarding on, its administrator can ask your Keys to sign while you are connected.
  Confirm Signatures shows each request, but not yet what the Signature is for.
- **A first connection someone intercepts.** Compare the Fingerprint with one you got another way.
- **What you copy.** Text on the Clipboard can be read by the app you paste it into and by your
  keyboard.
- **Screenshots of the terminal.** They are allowed on purpose. On Android 13 and later the recent
  apps screen doesn't show the terminal. Android 12 has no way to hide it.
- **The source itself.** Reproducing a build proves that the APK is this source, not that the source
  is good. Caret has not been audited by an outside party.
