#!/usr/bin/env bash
set -euo pipefail

# Generates a private, recoverable release signing keystore OUTSIDE the git repo.
KEYSTORE_DIR="${1:-$HOME/.ink-signing}"
KEYSTORE_PATH="$KEYSTORE_DIR/ink-release.jks"
ALIAS="ink-release"

mkdir -p "$KEYSTORE_DIR"
chmod 700 "$KEYSTORE_DIR"

if [ -f "$KEYSTORE_PATH" ]; then
  echo "Keystore already exists at $KEYSTORE_PATH"
  exit 0
fi

JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home}"
KEYTOOL="$JAVA_HOME/bin/keytool"

PASS="$(openssl rand -base64 24)"
"$KEYTOOL" -genkeypair -v \
  -keystore "$KEYSTORE_PATH" \
  -keyalg RSA -keysize 4096 -validity 10000 \
  -alias "$ALIAS" \
  -storepass "$PASS" -keypass "$PASS" \
  -dname "${INK_SIGNING_DNAME:-CN=Ink Release}"

PROPS_FILE="$(cd "$(dirname "$0")/.." && pwd)/android/keystore.properties"
cat > "$PROPS_FILE" <<EOF
storeFile=$KEYSTORE_PATH
storePassword=$PASS
keyAlias=$ALIAS
keyPassword=$PASS
EOF
chmod 600 "$PROPS_FILE"

echo "Generated private release keystore at $KEYSTORE_PATH"
echo "Back up $KEYSTORE_PATH and $PROPS_FILE to your password manager / encrypted backup."
