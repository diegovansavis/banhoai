#!/usr/bin/env bash
# Build manual do BanhoAí em Kotlin (sem Gradle).
# Requer JDK 17, Android SDK (build-tools 34 + platform android-34) e
# Kotlin em ../../android-tools/ — ajuste JAVA_HOME/ANDROID_HOME/KOTLIN_HOME
# se estiverem em outro lugar.
set -euo pipefail
cd "$(dirname "$0")"

export JAVA_HOME="${JAVA_HOME:-$PWD/../../android-tools/jdk17}"
export ANDROID_HOME="${ANDROID_HOME:-$PWD/../../android-tools/sdk}"
if [ -z "${KOTLIN_HOME:-}" ]; then
  if [ -x "$PWD/../../android-tools/kotlin/kotlinc/bin/kotlinc" ]; then
    KOTLIN_HOME="$PWD/../../android-tools/kotlin/kotlinc"
  else
    KOTLIN_HOME="$PWD/../../android-tools/kotlin"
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
# shellcheck disable=SC2046
"$KOTLINC" -jvm-target 1.8 -language-version 1.9 -api-version 1.9 -classpath "$PLATFORM:build/classes" \
  -d build/classes $(find src -name '*.kt')

echo "== R8 (encolhe classes + kotlin-stdlib; APK leve) =="
cat > build/keep.pro <<'KEEP'
-keep class com.banhoai.app.** { *; }
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }
-dontwarn **
KEEP
# shellcheck disable=SC2046
java -cp "$ANDROID_HOME/cmdline-tools/latest/lib/r8.jar" com.android.tools.r8.R8 \
  --release --min-api 26 --lib "$PLATFORM" --pg-conf build/keep.pro \
  --output build/dex $(find build/classes -name '*.class') "$KOTLIN_STDLIB"

echo "== empacotar dex =="
(cd build/dex && zip -q ../app-unsigned.apk classes*.dex)

echo "== zipalign =="
"$BT/zipalign" -f 4 build/app-unsigned.apk build/app-aligned.apk

echo "== assinar =="
# Keystore PRÓPRIA do BanhoAí, fora do Git (ver .gitignore). Nunca publique.
# Senha em .keystore-pass (fora do Git); gerada na primeira vez se faltar.
if [ ! -f .keystore-pass ]; then
  (umask 077; head -c 24 /dev/urandom | base64 | tr -d '\n' > .keystore-pass)
fi
chmod 600 .keystore-pass
KS_PASS="$(cat .keystore-pass)"
if [ ! -f banhoai.keystore ]; then
  keytool -genkeypair -keystore banhoai.keystore -alias banhoai \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=BanhoAi, O=Diego, C=BR"
  chmod 600 banhoai.keystore
fi
"$BT/apksigner" sign --ks banhoai.keystore \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out build/BanhoAi.apk build/app-aligned.apk

"$BT/apksigner" verify --verbose build/BanhoAi.apk
"$BT/aapt2" dump badging build/BanhoAi.apk > build/badging.txt
head -20 build/badging.txt

mkdir -p ../web ../../your_files
cp build/BanhoAi.apk ../web/BanhoAi.apk
cp build/BanhoAi.apk ../../your_files/BanhoAi.apk
ls -lh ../web/BanhoAi.apk ../../your_files/BanhoAi.apk
echo "OK: web/BanhoAi.apk + your_files/BanhoAi.apk"
