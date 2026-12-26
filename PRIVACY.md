# Privacy Policy for Caret SSH

**Last updated:** 26 December 2026

Caret SSH ("Caret" or "the app") is an SSH client for Android. This policy explains what data the app handles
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
- **Signature history**: for the last 500 uses of your keys (shown by key, and by open session), when, what for (such as the login or
  "Git data"), which host asked, the command it reported and whether it was signed. Never the signed
  data. A command can contain whatever was typed into it, a secret included. Deleting a key
  deletes its entries, you can clear them yourself, and Android doesn't copy them to a new phone.
- **App preferences**, such as the terminal font, and the address you last installed public keys from.

## Data the app transmits

The app connects, over SSH, only to the hosts **you** configure. That traffic goes directly from
your device to the server you specified. Caret has no backend server of its own.

**Installing public keys from a URL** asks the web address you entered for its file, over https, when you
tap Get Public Keys. The web server sees your IP address and that Caret is asking, as for any download.

**Share Proof** hands the app you pick a key's public key and the certificates your phone made for it.
They can show the phone's Android version, patch level and kind of security chip. Caret never sends
them by itself. When a key is generated, Android may fetch such certificates from Google; Caret
isn't part of that.

## Third parties

Caret does not integrate any third-party analytics, advertising, or tracking SDKs.

## Permissions

- **Internet / local network access**: to establish SSH connections to hosts you configure. When a
  host you forward keys to asks for a signature that needs your approval, Caret lists your processes
  on that host (`ps`) to show the command behind it. For a Git signature it also
  reads the commit or tag Git is having signed. Neither is kept.
- **Network state**: to check open connections when the phone changes network, and to wait for one
  before reconnecting.
- **Foreground service**: to keep SSH sessions running while the app is in the background.
- **Notifications**: to show session status, a request to use one of your keys, and a terminal bell
  rung in the background.
- **Vibrate**: for the terminal bell while the app is on screen.
- **NFC and USB**: to talk to a FIDO2 security key (such as a YubiKey) you tap against the phone
  or plug in, only while Caret is waiting for one to sign in or to read the keys stored on it.
  The key's PIN is sent to the key and never stored.
- **Hide overlay windows**: to keep other apps from drawing over Caret's dialogs.
- **Biometric**: to confirm unlocking saved credentials and each key signature, unless you turn
  that off for the key, with your fingerprint or face. The check happens in Android's system prompt; the app never sees
  biometric data.

## Data deletion

All data lives only on your device. Uninstalling the app (or deleting individual hosts and
credentials within it) permanently removes it.

## Children's privacy

Caret is not directed at children and collects no data from anyone.

## Changes to this policy

If this policy changes, the "Last updated" date above will be revised.

## Contact

Questions about this policy can be raised on the project's issue tracker.
