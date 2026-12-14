#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")" && pwd)"
TOOLING="${TOOLING:-$ROOT/tooling}"
export JAVA_HOME="$TOOLING/jdk"
export ANDROID_HOME="$TOOLING/android-sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/build-tools/34.0.0:$ANDROID_HOME/platform-tools:$PATH"

BT="$ANDROID_HOME/build-tools/34.0.0"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
BUILD="$ROOT/build"
APP="$ROOT/app"

rm -rf "$BUILD"
mkdir -p "$BUILD/gen" "$BUILD/classes" "$BUILD/dex"

"$BT/aapt2" compile --dir "$APP/res" -o "$BUILD/res.zip"
"$BT/aapt2" link \
  -o "$BUILD/unsigned.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$APP/AndroidManifest.xml" \
  -A "$APP/assets" \
  --java "$BUILD/gen" \
  "$BUILD/res.zip"

mapfile -t SOURCES < <(find "$APP/src" "$BUILD/gen" -name '*.java' | sort)
javac -encoding UTF-8 -source 8 -target 8 -classpath "$ANDROID_JAR" \
  -d "$BUILD/classes" "${SOURCES[@]}"

mapfile -t CLASSES < <(find "$BUILD/classes" -name '*.class' | sort)
"$BT/d8" --lib "$ANDROID_JAR" --min-api 23 --output "$BUILD/dex" "${CLASSES[@]}"

(cd "$BUILD/dex" && zip -q -j "$BUILD/unsigned.apk" classes.dex)
"$BT/zipalign" -f -p 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

KEYSTORE="$ROOT/debug.keystore"
if [ ! -f "$KEYSTORE" ]; then
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -storepass "${KEYSTORE_PASS:?defina KEYSTORE_PASS}" \
    -alias androiddebugkey \
    -keypass "${KEY_PASS:?defina KEY_PASS}" \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null
fi

"$BT/apksigner" sign \
  --ks "$KEYSTORE" \
  --ks-pass "pass:${KEYSTORE_PASS:?defina KEYSTORE_PASS}" \
  --key-pass "pass:${KEY_PASS:?defina KEY_PASS}" \
  --out "$BUILD/Musica750-Lite.apk" \
  "$BUILD/aligned.apk"

"$BT/apksigner" verify --verbose --print-certs "$BUILD/Musica750-Lite.apk"
"$BT/aapt" dump badging "$BUILD/Musica750-Lite.apk"
unzip -l "$BUILD/Musica750-Lite.apk"

mkdir -p "$HOME/workspace/your_files"
cp "$BUILD/Musica750-Lite.apk" "$HOME/workspace/your_files/Musica750-Lite.apk"
ls -lh "$HOME/workspace/your_files/Musica750-Lite.apk"
sha256sum "$HOME/workspace/your_files/Musica750-Lite.apk"
