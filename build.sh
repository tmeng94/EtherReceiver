#!/usr/bin/env bash
set -euo pipefail

# POSIX build script for Linux / macOS / GitHub Actions.
#
# Environment variables:
#   ANDROID_HOME        Path to Android SDK (required)
#   BUILD_TOOLS_VERSION Build-tools version (default: latest installed)
#   COMPILE_SDK         Platform API level (default: 34)
#   UNSIGNED            If "1", output unsigned aligned APK
#   BUNDLE_KEY_FILE     Optional path to a 2048-bit RSA PEM key to embed as assets/default_rsa.pem
#   OUTPUT_APK          Optional output APK path (default: build/EtherReceiver.apk)
#   KEYSTORE_PATH       Optional release keystore path (otherwise generates/uses debug.keystore)
#   KEYSTORE_PASS       Store password (required when KEYSTORE_PATH is set)
#   KEY_ALIAS           Key alias (required when KEYSTORE_PATH is set)
#   KEY_PASS            Key password (defaults to KEYSTORE_PASS)

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
if [ -z "$SDK" ] || [ ! -d "$SDK" ]; then
    echo "ERROR: ANDROID_HOME is not set or does not exist." >&2
    exit 1
fi

COMPILE_SDK="${COMPILE_SDK:-34}"
if [ -n "${BUILD_TOOLS_VERSION:-}" ]; then
    BT_DIR="$SDK/build-tools/$BUILD_TOOLS_VERSION"
else
    BT_DIR="$(find "$SDK/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"
fi

ANDROID_JAR="$SDK/platforms/android-$COMPILE_SDK/android.jar"
AAPT2="$BT_DIR/aapt2"
D8="$BT_DIR/d8"
ZIPALIGN="$BT_DIR/zipalign"
APKSIGNER="$BT_DIR/apksigner"

BUILD_DIR="$ROOT/build"
GEN_DIR="$BUILD_DIR/gen"
CLASSES_DIR="$BUILD_DIR/classes"
RES_ZIP="$BUILD_DIR/res.zip"
UNALIGNED_APK="$BUILD_DIR/unaligned.apk"
ALIGNED_APK="$BUILD_DIR/EtherReceiver-unsigned.apk"
FINAL_APK="${OUTPUT_APK:-$BUILD_DIR/EtherReceiver.apk}"

rm -rf "$BUILD_DIR"
mkdir -p "$GEN_DIR" "$CLASSES_DIR"

AAPT2_LINK_ARGS=(
    link -o "$UNALIGNED_APK"
    -I "$ANDROID_JAR"
    --manifest "$ROOT/AndroidManifest.xml"
    --java "$GEN_DIR"
    --min-sdk-version 14
    --target-sdk-version 34
    --auto-add-overlay
)

if [ -n "${BUNDLE_KEY_FILE:-}" ]; then
    if [ ! -f "$BUNDLE_KEY_FILE" ]; then
        echo "ERROR: BUNDLE_KEY_FILE not found: $BUNDLE_KEY_FILE" >&2
        exit 1
    fi
    ASSETS_DIR="$BUILD_DIR/assets"
    mkdir -p "$ASSETS_DIR"
    cp "$BUNDLE_KEY_FILE" "$ASSETS_DIR/default_rsa.pem"
    AAPT2_LINK_ARGS+=(-A "$ASSETS_DIR")
    echo "Variant: BUNDLED (embedding assets/default_rsa.pem)"
else
    echo "Variant: FOSS (no embedded key, BYOK mode)"
fi

AAPT2_LINK_ARGS+=("$RES_ZIP")

echo "[1/5] Compiling resources with aapt2..."
"$AAPT2" compile --dir "$ROOT/res" -o "$RES_ZIP"

echo "[2/5] Linking resources and manifest with aapt2..."
"$AAPT2" "${AAPT2_LINK_ARGS[@]}"

echo "[3/5] Compiling Java sources..."
mapfile -t JAVA_FILES < <(find "$ROOT/src" "$GEN_DIR" -name "*.java" | sort)
javac --release 8 -encoding UTF-8 -cp "$ANDROID_JAR" -d "$CLASSES_DIR" "${JAVA_FILES[@]}"

echo "[4/5] Dexing with d8 (min-api 14)..."
mapfile -t CLASS_FILES < <(find "$CLASSES_DIR" -name "*.class" | sort)
"$D8" --min-api 14 --lib "$ANDROID_JAR" --output "$BUILD_DIR" "${CLASS_FILES[@]}"

echo "[5/5] Packaging and aligning APK..."
(cd "$BUILD_DIR" && jar uf "$UNALIGNED_APK" classes.dex)
"$ZIPALIGN" -f -p 4 "$UNALIGNED_APK" "$ALIGNED_APK"

if [ "${UNSIGNED:-0}" = "1" ]; then
    echo "SUCCESS (unsigned): $ALIGNED_APK"
    exit 0
fi

mkdir -p "$(dirname "$FINAL_APK")"

if [ -n "${KEYSTORE_PATH:-}" ]; then
    : "${KEYSTORE_PASS:?KEYSTORE_PASS is required when KEYSTORE_PATH is set}"
    : "${KEY_ALIAS:?KEY_ALIAS is required when KEYSTORE_PATH is set}"
    KEYSTORE="$KEYSTORE_PATH"
    STORE_PASS="$KEYSTORE_PASS"
    ALIAS="$KEY_ALIAS"
    K_PASS="${KEY_PASS:-$KEYSTORE_PASS}"
    echo "Signing with release keystore..."
else
    KEYSTORE="$ROOT/debug.keystore"
    STORE_PASS="android"
    ALIAS="androiddebugkey"
    K_PASS="android"
    if [ ! -f "$KEYSTORE" ]; then
        keytool -genkeypair -keystore "$KEYSTORE" -alias "$ALIAS" \
            -keyalg RSA -keysize 2048 -validity 10000 \
            -storepass "$STORE_PASS" -keypass "$K_PASS" \
            -dname "CN=Android Debug,O=Android,C=US"
    fi
    echo "Signing with debug.keystore..."
fi

"$APKSIGNER" sign \
    --ks "$KEYSTORE" \
    --ks-key-alias "$ALIAS" \
    --ks-pass "pass:$STORE_PASS" \
    --key-pass "pass:$K_PASS" \
    --v1-signing-enabled true \
    --v2-signing-enabled true \
    --out "$FINAL_APK" \
    "$ALIGNED_APK"

"$APKSIGNER" verify "$FINAL_APK"
echo "SUCCESS: $FINAL_APK"
