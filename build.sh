#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_JAR:?Caminho do android.jar da API 35}"
: "${ANDROID_BUILD_TOOLS:?Pasta do Android Build Tools 35}"
: "${JAVA_HOME:?Pasta do JDK}"
export LD_LIBRARY_PATH="$ANDROID_BUILD_TOOLS/lib64${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
mkdir -p build
stage=$(mktemp -d build/stage.XXXXXX)
trap 'rm -rf "$stage"' EXIT
mkdir "$stage/classes" "$stage/dex"
(cd dependencies && sha256sum -c SHA256SUMS)
unzip -q dependencies/pdfbox-android-2.0.27.0.aar classes.jar 'assets/*' -d "$stage/pdfbox"
unzip -q dependencies/tesseract4android-4.9.0.aar classes.jar 'jni/*' -d "$stage/ocr"
mv "$stage/ocr/jni" "$stage/ocr/lib"
mkdir -p "$stage/pdfbox/assets/ocr" "$stage/pdfbox/assets/licenses"
cp licenses/* "$stage/pdfbox/assets/licenses/"
cp dependencies/*.traineddata dependencies/pdf.ttf "$stage/pdfbox/assets/ocr/"
mapfile -t sources < <(find src -name '*.java' | sort)
"$JAVA_HOME/bin/javac" --release 8 -classpath "$ANDROID_JAR:$stage/pdfbox/classes.jar:$stage/ocr/classes.jar:dependencies/zxing-core-3.5.3.jar" \
    -d "$stage/classes" "${sources[@]}"
"$JAVA_HOME/bin/jar" cf "$stage/classes.jar" -C "$stage/classes" .
"$JAVA_HOME/bin/java" -Xmx2g -cp "$ANDROID_BUILD_TOOLS/lib/d8.jar" com.android.tools.r8.D8 \
    --min-api 28 --lib "$ANDROID_JAR" --output "$stage/dex" "$stage/classes.jar" \
    "$stage/pdfbox/classes.jar" "$stage/ocr/classes.jar" dependencies/*.jar
"$ANDROID_BUILD_TOOLS/aapt2" compile --dir res -o "$stage/resources.zip"
"$ANDROID_BUILD_TOOLS/aapt2" link -I "$ANDROID_JAR" --manifest AndroidManifest.xml \
    -A "$stage/pdfbox/assets" -o "$stage/unsigned.apk" "$stage/resources.zip"
unsigned="$PWD/$stage/unsigned.apk"
(cd "$stage/dex" && "$JAVA_HOME/bin/jar" uf "$unsigned" classes*.dex)
"$JAVA_HOME/bin/jar" uf "$unsigned" -C "$stage/ocr" lib
"$ANDROID_BUILD_TOOLS/zipalign" -f 4 "$stage/unsigned.apk" "$stage/aligned.apk"
if [[ ! -f build/debug.p12 ]]; then
    "$JAVA_HOME/bin/keytool" -genkeypair -storetype PKCS12 -keystore build/debug.p12 \
        -storepass android -keypass android -alias folha -dname 'CN=Folha Debug' \
        -keyalg RSA -keysize 2048 -validity 10000
fi
"$ANDROID_BUILD_TOOLS/apksigner" sign --ks build/debug.p12 --ks-pass pass:android \
    --out build/LagoScanner.apk "$stage/aligned.apk"
"$ANDROID_BUILD_TOOLS/apksigner" verify build/LagoScanner.apk
"$ANDROID_BUILD_TOOLS/aapt2" dump permissions build/LagoScanner.apk
