#!/usr/bin/env bash
set -euo pipefail

# Usage: test-apk-unsigned.sh UNSIGNED_APK
#
# Signs a copy with a throwaway key: apk-unsigned.py must give back exactly the unsigned APK, and
# notice a changed byte and data hidden beside the signature.

apk=$1
here=$(cd "$(dirname "$0")" && pwd)
apksigner=(java -jar "$ANDROID_HOME/build-tools/37.0.0/lib/apksigner.jar")
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

keytool -genkeypair -keystore "$work/key.jks" -storepass throwaway -alias key -keyalg RSA -keysize 2048 \
    -dname CN=throwaway -validity 2 2>/dev/null
"${apksigner[@]}" sign --ks "$work/key.jks" --ks-pass pass:throwaway --alignment-preserved true \
    --v1-signing-enabled false --v2-signing-enabled true --v4-signing-enabled false --in "$apk" --out "$work/signed.apk"

want=$(sha256sum "$apk" | cut -d' ' -f1)
fail() { echo "FAIL: $1" >&2; exit 1; }

cmp -s "$apk" "$work/signed.apk" && fail "signing changed nothing"
[[ "$("$here/apk-unsigned.py" "$apk")" == "$want" ]] || fail "an unsigned APK is not left alone"
[[ "$("$here/apk-unsigned.py" "$work/signed.apk")" == "$want" ]] || fail "removing the signature does not give the unsigned APK"

python3 - "$work/signed.apk" "$work" <<'PY'
import struct, sys
apk = open(sys.argv[1], "rb").read()
changed = bytearray(apk); changed[100] ^= 1
open(sys.argv[2] + "/changed.apk", "wb").write(changed)
end = apk.rfind(b"PK\x05\x06")
directory = struct.unpack_from("<I", apk, end + 16)[0]
start = directory - struct.unpack_from("<Q", apk, directory - 24)[0] - 8
hidden = bytearray(apk[:start] + b"hidden!!" + apk[start:])
struct.pack_into("<I", hidden, end + 8 + 16, directory + 8)
open(sys.argv[2] + "/hidden.apk", "wb").write(hidden)
PY
[[ "$("$here/apk-unsigned.py" "$work/changed.apk" 2>/dev/null)" != "$want" ]] || fail "a changed byte went unnoticed"
"$here/apk-unsigned.py" "$work/hidden.apk" >/dev/null 2>&1 && fail "data hidden before the signature went unnoticed"
echo "ok: the signature comes off cleanly"
