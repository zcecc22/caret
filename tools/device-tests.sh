#!/usr/bin/env bash
# The device tests, on the connected emulator (never a phone with real data: the test run uninstalls
# the app afterwards, and its Vault with it).
#
# 1. app/src/androidTest against the debug build.
# 2. ShrunkSmokeTest against the R8 build, signing in to a real sshd started here as this user.
set -euo pipefail
cd "$(dirname "$0")/.."

[[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" == 1 || "$(adb shell getprop ro.boot.qemu | tr -d '\r')" == 1 ]] \
    || { echo "not an emulator: refusing to run, this uninstalls Caret" >&2; exit 1; }

./gradlew --no-daemon connectedDebugAndroidTest

dir=$(mktemp -d)
sshd_pid=
trap '[[ -z "$sshd_pid" ]] || kill "$sshd_pid"; rm -rf "$dir"' EXIT
ssh-keygen -q -t ed25519 -N '' -f "$dir/host_key"
ssh-keygen -q -t ed25519 -N '' -f "$dir/user_key"
cat > "$dir/sshd_config" <<EOF
ListenAddress 127.0.0.1
Port 2222
HostKey $dir/host_key
AuthorizedKeysFile $dir/user_key.pub
PidFile none
UsePAM no
StrictModes no
PasswordAuthentication no
KbdInteractiveAuthentication no
EOF
/usr/sbin/sshd -D -e -f "$dir/sshd_config" 2> "$dir/sshd.log" &
sshd_pid=$!

# Through adb, not the emulator's network: on CI, 10.0.2.2 (this machine, seen from the emulator)
# refused the connection. The probe's banner line tells a broken path from a broken app.
adb reverse tcp:2222 tcp:2222
echo "sshd, seen from the emulator: $(adb shell 'echo | nc -w 5 127.0.0.1 2222' | head -n 1 || true)"
adb logcat -b crash -c || true
arg=-Pandroid.testInstrumentationRunnerArguments
./gradlew --no-daemon connectedReleaseAndroidTest -Pcaret.testShrunk -Pcaret.allowDebugSignedRelease=true \
    "$arg.class=xyz.frentzel.caret.ssh.ShrunkSmokeTest" "$arg.sshHost=127.0.0.1" "$arg.sshPort=2222" \
    "$arg.sshUser=$(id -un)" "$arg.sshKey=$(base64 -w0 "$dir/user_key")" \
    || { adb logcat -d -b crash | tail -n 80; cat "$dir/sshd.log"; exit 1; }

# A skipped test passes too, so ask the server: no login means the shrunk build was never tried.
find app/build/outputs/androidTest-results -name '*.xml' -exec grep -hE '<testsuite |<testcase |<skipped' {} + || true
cat "$dir/sshd.log"
grep -q 'Accepted publickey' "$dir/sshd.log" \
    || { echo "the shrunk build never signed in to sshd" >&2; exit 1; }
