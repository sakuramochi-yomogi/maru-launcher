#!/usr/bin/env bash
# Gradleデーモンが使えない環境向けの手動ビルド。
# aapt2 -> javac(R) -> kotlinc -> d8 -> zipalign -> apksigner
set -euo pipefail
cd "$(dirname "$0")"

: "${JAVA_HOME:?JAVA_HOME (JDK 17) を設定してね}"
: "${ANDROID_HOME:?ANDROID_HOME (Android SDK) を設定してね}"
: "${KOTLINC_HOME:?KOTLINC_HOME (Kotlinコンパイラ) を設定してね}"

export PATH="$JAVA_HOME/bin:$PATH"
BT="$ANDROID_HOME/build-tools/35.0.0"
ANDROID_JAR="$ANDROID_HOME/platforms/android-35/android.jar"
WORK="app/build/manual"
OUT="app/build/outputs/apk/debug/app-debug.apk"
PKG="jp.maruclaude.diagnostic"

rm -rf "$WORK"
mkdir -p "$WORK/gen" "$WORK/classes" "$WORK/dex" "$(dirname "$OUT")"

echo "[1/6] aapt2 compile"
"$BT/aapt2" compile --dir app/src/main/res -o "$WORK/res.zip"

echo "[2/6] aapt2 link"
# AGP向けマニフェストにはpackage属性がないので、手動ビルド用に補う
sed "s|<manifest |<manifest package=\"$PKG\" |" \
  app/src/main/AndroidManifest.xml > "$WORK/AndroidManifest.xml"
"$BT/aapt2" link -o "$WORK/base.apk" \
  -I "$ANDROID_JAR" \
  --manifest "$WORK/AndroidManifest.xml" \
  --java "$WORK/gen" \
  --min-sdk-version 33 --target-sdk-version 35 \
  --version-code 19 --version-name 2.1 \
  "$WORK/res.zip"

echo "[3/6] javac (R.java)"
find "$WORK/gen" -name '*.java' > "$WORK/java-sources.txt"
"$JAVA_HOME/bin/javac" -classpath "$ANDROID_JAR" -d "$WORK/classes" @"$WORK/java-sources.txt"

echo "[4/6] kotlinc"
"$KOTLINC_HOME/bin/kotlinc" \
  app/src/main/java/jp/maruclaude/diagnostic/*.kt \
  -classpath "$ANDROID_JAR:$WORK/classes" \
  -jvm-target 17 \
  -d "$WORK/classes"

echo "[5/6] d8"
# shellcheck disable=SC2046
"$BT/d8" --lib "$ANDROID_JAR" --min-api 33 --output "$WORK/dex" \
  $(find "$WORK/classes" -name '*.class') \
  "$KOTLINC_HOME/lib/kotlin-stdlib.jar"

cp "$WORK/base.apk" "$WORK/unsigned.apk"
python3 - "$WORK/unsigned.apk" "$WORK/dex/classes.dex" <<'PY'
import sys, zipfile
apk, dex = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk, "a", zipfile.ZIP_DEFLATED) as z:
    z.write(dex, "classes.dex")
PY
"$BT/zipalign" -f 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"

echo "[6/6] apksigner (debug key)"
if [ ! -f "debug.keystore" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "debug.keystore" \
    -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Android,C=US" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "debug.keystore" \
  --ks-pass pass:android --key-pass pass:android \
  --out "$OUT" "$WORK/aligned.apk"

echo "done: $OUT"
