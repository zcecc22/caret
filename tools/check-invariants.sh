#!/usr/bin/env bash
set -euo pipefail

# Usage: check-invariants.sh <base-ref> | check-invariants.sh --cached
#
# CI passes github.event.before / pull_request.base.sha; a missing, all-zero, or unreachable
# base (new branch, force push) falls back to the merge-base with origin/main.
if [[ "${1:-}" == "--cached" ]]; then
    changed=$(git diff --cached --no-renames --name-only)
else
    base="${1:-}"
    if [[ -z "$base" ]] || [[ "$base" =~ ^0+$ ]] || ! git cat-file -e "$base^{commit}" 2>/dev/null; then
        base=$(git merge-base origin/main HEAD)
    fi
    changed=$(git diff --no-renames --name-only "$base"...HEAD)
fi

if grep -q '^terminal-core/src/' <<<"$changed"; then
    echo "terminal-core/src/ is vendored Termux and must not be modified" >&2
    exit 1
fi

if grep -rniE 'fallbackToDestructiveMigration|deleteDatabase|DROP TABLE|PromiscuousVerifier' app/src/main \
    | grep -vE '^[^:]*:[0-9]+:\s*(\*|//|/\*.*\*/\s*$)'; then
    echo "banned API above: destroys the vault (database deleted or dropped) or accepts any host key" >&2
    exit 1
fi

# Colours come from ui/design/Selenized.kt via the theme; a literal anywhere else drifts from the
# palette.
if grep -rnE 'Color\(0x|android\.graphics\.Color\.[A-Z]+\b' app/src/main/java \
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
