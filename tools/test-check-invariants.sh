#!/usr/bin/env bash
set -euo pipefail

repo=$(mktemp -d)
trap 'rm -rf "$repo"' EXIT
cd "$repo"
git init -q
git config user.email test@test
git config user.name test
git config commit.gpgsign false
git config tag.gpgsign false
mkdir -p app/src/main/java
cp "$OLDPWD/tools/check-invariants.sh" check-invariants.sh
echo 'class A' > app/src/main/java/A.kt
cat > settings.gradle.kts <<'KTS'
        maven("https://jitpack.io") {
            content { includeGroup("com.github.termux.termux-app") }
        }
KTS
git add -A && git commit -qm init

check() {
    local desc="$1" want="$2"; shift 2
    set +e; ./check-invariants.sh "$@" >/dev/null 2>&1; local got=$?; set -e
    [[ "$got" == "$want" ]] || { echo "FAIL: $desc (want $want, got $got)" >&2; exit 1; }
    echo "ok: $desc"
}

check "clean tree" 0

sed -i 's/com.github.termux.termux-app/com.example/' settings.gradle.kts
check "JitPack without the Termux group filter" 1
git checkout -q -- settings.gradle.kts
printf '        maven("https://jitpack.io")\n' >> settings.gradle.kts
check "a second, unfiltered JitPack repository" 1
git checkout -q -- settings.gradle.kts

echo 'db.fallbackToDestructiveMigration() // `fallbackToDestructiveMigration`' > app/src/main/java/A.kt
git add app/src/main/java/A.kt
check "banned API, backtick-escaped comment" 1
git reset -q -- app/src/main/java/A.kt && git checkout -q -- app/src/main/java/A.kt

echo ' * `PromiscuousVerifier` is never used' > app/src/main/java/A.kt
git add app/src/main/java/A.kt
check "kdoc-only mention" 0
git reset -q -- app/src/main/java/A.kt && git checkout -q -- app/src/main/java/A.kt

echo 'PromiscuousVerifier()' > app/src/main/java/B.kt
git add app/src/main/java/B.kt
check "banned call in a new file" 1
git reset -q
rm -f app/src/main/java/B.kt

echo 'val c = Color(0xFF103C48)' > app/src/main/java/B.kt
check "colour literal outside Selenized.kt" 1
mkdir -p app/src/main/java/ui/design && mv app/src/main/java/B.kt app/src/main/java/ui/design/Selenized.kt
check "colour literal inside Selenized.kt" 0
echo 'fun f(color: Int = 0x662196F3) {}' > app/src/main/java/B.kt
check "ARGB integer literal outside Selenized.kt" 1
rm -rf app/src/main/java/ui app/src/main/java/B.kt

echo 'TextField(visualTransformation = PasswordVisualTransformation())' > app/src/main/java/B.kt
check "secret field in an unprotected window" 1
printf '    SecureWindow()\n' >> app/src/main/java/B.kt
check "secret field in a protected window" 0
rm -f app/src/main/java/B.kt

echo "all tests passed"
