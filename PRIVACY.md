# Privacy Policy for Caret

**Last updated:** 24 December 2026

Caret ("the app") is an SSH client for Android. This policy explains what data the app handles
and, just as importantly, what it does not.

## Summary

Caret does not collect, transmit, or share any of your data. It has no analytics, no crash
reporting, no advertising, and no account system. Everything you enter (hosts, credentials,
settings) stays on your device, and credentials are encrypted at rest.

## Data the app stores

Everything below is stored **locally on your device only**, in a local database, the app's
preferences and the Android Keystore. None of it is sent to the developer or any third party.

- **Host details** you add: hostname, port, username, label, colour, ProxyJump and agent
  forwarding settings.
- **Credentials** (passwords and private keys) you choose to save, encrypted with Android's
  hardware-backed Keystore. Access can be gated behind biometric authentication.
- **Trusted host keys**, so a changed server key can be detected.
- **App preferences**, such as the terminal font and bell settings.
- **The last-connected time per server**, used for the Recent row on the server list.
- **Session logs**, only when you start one: the session's output, written as plain text to a file
  you pick. It can hold anything the server printed, and it stays there when Caret is uninstalled.

## Data the app transmits

The app connects, over SSH, only to the hosts **you** configure. That traffic goes directly from
your device to the server you specified. Caret has no backend server of its own.

## Third parties

Caret does not integrate any third-party analytics, advertising, or tracking SDKs.

## Permissions

- **Internet / local network access**: to establish SSH connections to hosts you configure.
- **Network state**: to check open connections when the phone changes network, and to wait for one
  before reconnecting.
- **Foreground service**: to keep SSH sessions running while the app is in the background.
- **Notifications**: to show session status and terminal bell alerts.
- **Vibrate**: for the terminal bell.
- **NFC and USB**: to talk to a FIDO2 security key (such as a YubiKey) you tap against the phone
  or plug in, only while Caret is waiting for one to sign in or to read the keys stored on it.
  The key's PIN is sent to the key and never stored.
- **Biometric**: to confirm unlocking saved credentials and, if you enable it, each key signature,
  with your fingerprint or face. The check happens in Android's system prompt; the app never sees
  biometric data.

## Data deletion

All data lives only on your device. Uninstalling the app (or deleting individual hosts and
credentials within it) permanently removes it, except session logs, which you delete yourself.

## Children's privacy

Caret is not directed at children and collects no data from anyone.

## Changes to this policy

If this policy changes, the "Last updated" date above will be revised.

## Contact

Questions about this policy can be raised on the project's issue tracker.
