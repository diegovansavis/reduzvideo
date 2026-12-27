#!/usr/bin/env bash
# Build manual do ReduzVídeo em Kotlin (sem Gradle).
# Requer JDK 17, Android SDK (build-tools 34 + platform android-34) e
# Kotlin em /c/Android — ajuste JAVA_HOME/ANDROID_HOME/KOTLIN_HOME se preciso.
set -euo pipefail
cd "$(dirname "$0")"

export JAVA_HOME="${JAVA_HOME:-/c/Program Files/Eclipse Adoptium/jdk-17.0.21.10002-hotspot}"
export ANDROID_HOME="${ANDROID_HOME:-/c/Android}"
if [ -z "${KOTLIN_HOME:-}" ]; then
  if [ -x "$ANDROID_HOME/kotlin/kotlinc/bin/kotlinc" ]; then
    KOTLIN_HOME="$ANDROID_HOME/kotlin/kotlinc"
  else
    KOTLIN_HOME="$ANDROID_HOME/kotlin"
  fi
fi
BT="$ANDROID_HOME/build-tools/34.0.0"
PLATFORM="$ANDROID_HOME/platforms/android-34/android.jar"
KOTLINC="$KOTLIN_HOME/bin/kotlinc"
KOTLIN_STDLIB="$KOTLIN_HOME/lib/kotlin-stdlib.jar"
export PATH="$JAVA_HOME/bin:$PATH"

rm -rf build && mkdir -p build/compiled build/classes build/dex build/gen

echo "== aapt2 compile =="
"$BT/aapt2" compile --dir res -o build/compiled/res.zip

echo "== aapt2 link =="
"$BT/aapt2" link -o build/app-unsigned.apk \
  -I "$PLATFORM" \
  --manifest AndroidManifest.xml \
  --java build/gen \
  --min-sdk-version 26 --target-sdk-version 34 \
  build/compiled/res.zip

echo "== javac (R.java) =="
find build/gen -name '*.java' > build/sources.txt
javac -encoding UTF-8 -source 8 -target 8 -classpath "$PLATFORM" \
  -d build/classes @build/sources.txt

echo "== kotlinc =="
find src -name '*.kt' > build/kt_sources.txt
"$KOTLINC" -jvm-target 1.8 -language-version 1.9 -api-version 1.9 -classpath "$PLATFORM;build/classes" \
  @build/kt_sources.txt -d build/classes

echo "== R8 (encolhe classes + kotlin-stdlib; APK leve) =="
cat > build/keep.pro <<'KEEP'
-keep class com.reduzvideo.app.** { *; }
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
-dontwarn **
KEEP
java -cp "$ANDROID_HOME/cmdline-tools/latest/lib/r8.jar" com.android.tools.r8.R8 \
  --release --min-api 26 --lib "$PLATFORM" --pg-conf build/keep.pro \
  --output build/dex $(find build/classes -name '*.class') "$KOTLIN_STDLIB"

echo "== empacotar dex =="
(cd build/dex && jar uf ../app-unsigned.apk classes*.dex)

echo "== lib nativas (ffmpeg vai como .so p/ nativeLibraryDir, onde exec é permitido) =="
mkdir -p build/libsrc/x86_64 build/libsrc/arm64-v8a
cp bin/ffmpeg_x64 build/libsrc/x86_64/libffmpeg.so
cp bin/libc_x64 build/libsrc/x86_64/libc++_shared.so
cp bin/ffmpeg_arm64 build/libsrc/arm64-v8a/libffmpeg.so
cp bin/libc_arm64 build/libsrc/arm64-v8a/libc++_shared.so
node addzip.js build/app-unsigned.apk \
  build/libsrc/x86_64/libffmpeg.so=lib/x86_64/libffmpeg.so \
  build/libsrc/x86_64/libc++_shared.so=lib/x86_64/libc++_shared.so \
  build/libsrc/arm64-v8a/libffmpeg.so=lib/arm64-v8a/libffmpeg.so \
  build/libsrc/arm64-v8a/libc++_shared.so=lib/arm64-v8a/libc++_shared.so

echo "== zipalign =="
"$BT/zipalign" -f 4 build/app-unsigned.apk build/app-aligned.apk

echo "== assinar =="
# Keystore PRÓPRIA do ReduzVídeo, fora do Git (ver .gitignore). Nunca publique.
# Senha em .keystore-pass (fora do Git); gerada na primeira vez se faltar.
if [ ! -f .keystore-pass ]; then
  (umask 077; head -c 24 /dev/urandom | base64 | tr -d '\n' > .keystore-pass)
fi
chmod 600 .keystore-pass
KS_PASS="$(cat .keystore-pass)"
if [ ! -f reduzvideo.keystore ]; then
  keytool -genkeypair -keystore reduzvideo.keystore -alias reduzvideo \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=ReduzVideo, O=Diego, C=BR"
  chmod 600 reduzvideo.keystore
fi
"/c/Windows/System32/cmd.exe" //c "$BT/apksigner.bat" sign --ks reduzvideo.keystore \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out build/ReduzVideo.apk build/app-aligned.apk

"/c/Windows/System32/cmd.exe" //c "$BT/apksigner.bat" verify --verbose build/ReduzVideo.apk
"$BT/aapt2" dump badging build/ReduzVideo.apk > build/badging.txt || true
head -20 build/badging.txt

mkdir -p ../web ../../your_files
cp build/ReduzVideo.apk ../web/ReduzVideo.apk
cp build/ReduzVideo.apk ../../your_files/ReduzVideo.apk
ls -lh ../web/ReduzVideo.apk ../../your_files/ReduzVideo.apk
echo "OK: web/ReduzVideo.apk + your_files/ReduzVideo.apk"
