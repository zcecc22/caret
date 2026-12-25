#!/usr/bin/env bash
set -euo pipefail

# Usage: reproduce.sh X.Y.Z [APK]   rebuild a release from its tag and compare it with the published
#                                   APK (downloaded from GitHub, or the one given)
#        reproduce.sh --twice       build the current commit twice, in different folders, and compare,
#                                   then repeat the R8 step five times
#
# Needs JDK 21, python3 and ANDROID_HOME with platform android-37.2 and build-tools 37.0.0. The
# comparison covers every byte but the signature: see apk-unsigned.py.

repository=https://github.com/zcecc22/caret
here=$(cd "$(dirname "$0")" && pwd)
: "${ANDROID_HOME:?set ANDROID_HOME to the Android SDK}"

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

# build SOURCE FOLDER VERSION [clone options]: prints the APK's path.
build() {
    local source=$1 folder=$2 version=$3; shift 3
    mkdir -p "$folder"
    git -c advice.detachedHead=false clone --quiet "$@" "$source" "$folder/caret" >&2
    (cd "$folder/caret" && ./gradlew --no-daemon --no-build-cache --no-configuration-cache --quiet \
        assembleRelease "-Pcaret.versionName=$version") >&2
    find "$folder/caret/app/build/outputs/apk/release" -name '*.apk' -print -quit
}

if [[ "${1:-}" == --twice ]]; then
    first=$(build "$here/.." "$work/a" 1.0.0)
    second=$(build "$here/.." "$work/another/longer/path" 1.0.0)
    names=("first build" "second build")
    "$here/test-apk-unsigned.sh" "$first"
    # R8 can choose differently from one process to the next, which two builds easily miss.
    cd "$work/another/longer/path/caret"
    dex=app/build/intermediates/dex/release/minifyReleaseWithR8
    before=$(cat "$dex"/*.dex | sha256sum)
    for run in 1 2 3 4 5; do
        ./gradlew --no-daemon --no-build-cache --no-configuration-cache --quiet \
            :app:minifyReleaseWithR8 --rerun -Pcaret.versionName=1.0.0 >&2
        [[ "$(cat "$dex"/*.dex | sha256sum)" == "$before" ]] || { echo "R8 gave another result in run $run." >&2; exit 1; }
    done
    cd - > /dev/null
elif [[ "${1:-}" =~ ^v?([0-9]+\.[0-9]+\.[0-9]+)$ ]]; then
    version=${BASH_REMATCH[1]}
    first=${2:-$work/caret-$version.apk}
    [[ -n "${2:-}" ]] || curl -fsSL -o "$first" "$repository/releases/download/v$version/caret-$version.apk"
    second=$(build "$repository" "$work/rebuilt" "$version" --depth 1 --branch "v$version")
    names=("published APK" "rebuilt APK")
else
    sed -n 's/^# \{0,1\}//; 4,11p' "$0" >&2
    exit 2
fi

a=$("$here/apk-unsigned.py" "$first")
b=$("$here/apk-unsigned.py" "$second")
echo "${names[0]}: $a"
echo "${names[1]}: $b"
if [[ "$a" == "$b" ]]; then
    echo "Identical, apart from the signature."
    exit 0
fi
echo "Different. Files inside that differ:" >&2
python3 - "$first" "$second" >&2 <<'PY'
import sys
import zipfile
a, b = ({i.filename: i.CRC for i in zipfile.ZipFile(p).infolist()} for p in sys.argv[1:])
print("\n".join(sorted(n for n in a.keys() | b.keys() if a.get(n) != b.get(n))) or "(none: only their order or position)")
PY
exit 1
