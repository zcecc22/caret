#!/usr/bin/env bash
set -euo pipefail

# Usage: check-invariants.sh
#
# Every check scans the working tree, so it takes no arguments: run it from the repository root
# (the gate, CI, the release workflow and the pre-commit hook all do).

# JitPack builds artifacts from GitHub on request: only the Termux engine may come from it. Every
# JitPack repository block in settings.gradle.kts must keep the group filter.
jitpack=$(grep -c 'jitpack\.io' settings.gradle.kts || true)
filtered=$(grep -A2 'jitpack\.io' settings.gradle.kts | grep -c 'includeGroup("com.github.termux.termux-app")' || true)
if [[ "$jitpack" -ne "$filtered" ]]; then
    echo "settings.gradle.kts: every jitpack.io repository needs includeGroup(\"com.github.termux.termux-app\")" >&2
    exit 1
fi

if grep -rniE 'fallbackToDestructiveMigration|deleteDatabase|DROP TABLE|PromiscuousVerifier' app/src/main \
    | grep -vE '^[^:]*:[0-9]+:\s*(\*|//|/\*.*\*/\s*$)'; then
    echo "banned API above: destroys the vault (database deleted or dropped) or accepts any host key" >&2
    exit 1
fi

# Dialogs use ui/design's AlertDialog: Material's sets the body in dim_0, under 3:1 on bg_1.
if grep -rnE 'import androidx\.compose\.material3\.(Basic)?AlertDialog$' app/src/main/java; then
    echo "Material AlertDialog above: use xyz.frentzel.caret.ui.design.AlertDialog" >&2
    exit 1
fi

# Colours come from ui/design/Selenized.kt via the theme; a literal anywhere else drifts from the
# palette.
if grep -rnE 'Color\(0x|\b0x[0-9A-Fa-f]{8}(\.toInt\(\))?\b|android\.graphics\.Color\.[A-Z]+\b' app/src/main/java \
    | grep -v '/ui/design/Selenized\.kt:' \
    | grep -vE '^[^:]*:[0-9]+:\s*(\*|//)'; then
    echo "colour literal above: take it from ui/design/Selenized.kt" >&2
    exit 1
fi

# The SSH library sits behind ssh/port: only its backend, ssh/sshj/, names it (AppContainer picks
# the backend). MINA SSHD is a test-only server and second backend.
if grep -rnE '\b(net\.schmizz|com\.hierynomus)\.' app/src/main/java | grep -v '/ssh/sshj/'; then
    echo "sshj above, outside ssh/sshj/: go through ssh/port" >&2
    exit 1
fi
if grep -rn 'org\.apache\.sshd\.' app/src/main app/src/androidTest; then
    echo "MINA SSHD above, outside the unit test sources: it is test-only" >&2
    exit 1
fi

# A field that takes a secret keeps its window out of screenshots (ui/design/WindowProtection.kt).
unprotected=$(grep -rlE 'PasswordVisualTransformation\(\)|SecureTextField\(|paste Private Key' app/src/main/java \
    | xargs -r grep -LE '^\s*(SecureWindow\(\)|secure = )' || true)
if [[ -n "$unprotected" ]]; then
    echo "$unprotected" >&2
    echo "secret field above without SecureWindow() or a dialog's secure" >&2
    exit 1
fi
