#!/usr/bin/env bash
# Generate Caret's release signing key. Run once, then back up the whole output folder.
# If the key is lost, no update can ever be installed over an existing install.
#
#   tools/gen-signing-key.sh [output-dir]     (default: ~/.local/share/caret-signing)
set -euo pipefail
umask 077

DIR="${1:-$HOME/.local/share/caret-signing}"
JKS="$DIR/caret-release.jks"
PASS="$DIR/caret-release.password"
ALIAS="caret"

command -v keytool >/dev/null || { echo "keytool not found (install a JDK)" >&2; exit 1; }
command -v openssl >/dev/null || { echo "openssl not found" >&2; exit 1; }
if [ -e "$JKS" ]; then
  echo "$JKS already exists. Refusing to overwrite a signing key." >&2
  exit 1
fi

mkdir -p "$DIR"
chmod 700 "$DIR"

# PKCS12 uses one password for the store and the key. Hex is safe in env vars and secrets.
openssl rand -hex 32 > "$PASS"

# Passwords are read from the file, so they never appear in the process list or shell history.
keytool -genkeypair \
  -keystore "$JKS" -storetype PKCS12 \
  -storepass:file "$PASS" -keypass:file "$PASS" \
  -alias "$ALIAS" -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=Caret" >/dev/null

base64 -w0 "$JKS" > "$JKS.base64"
chmod 600 "$JKS" "$PASS" "$JKS.base64"

SHA256=$(keytool -list -v -keystore "$JKS" -storepass:file "$PASS" -alias "$ALIAS" \
  | sed -n 's/^[[:space:]]*SHA256:[[:space:]]*//p')
echo "$SHA256" > "$DIR/caret-release.sha256"

cat <<EOF
Created in $DIR:
  caret-release.jks         the signing key: BACK THIS UP
  caret-release.password    its password:    BACK THIS UP
  caret-release.jks.base64  for the GitHub secret
  caret-release.sha256      certificate fingerprint

Add these in GitHub: zcecc22/caret, Settings > Secrets and variables > Actions.
  Secret   CARET_RELEASE_KEYSTORE_BASE64  = contents of caret-release.jks.base64
  Secret   CARET_RELEASE_STORE_PASSWORD   = contents of caret-release.password
  Secret   CARET_RELEASE_KEY_PASSWORD     = contents of caret-release.password
  Secret   CARET_RELEASE_KEY_ALIAS        = $ALIAS
  Variable CARET_CERT_SHA256              = $SHA256

Copy a value with:  xclip -sel clip < "$JKS.base64"   (or wl-copy < ...)
EOF
