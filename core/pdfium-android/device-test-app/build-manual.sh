#!/usr/bin/env bash
# Manual build of the standalone PDFium spike device-test APK (arm64-v8a).
#
# Why manual: in this environment Java loopback TCP is blocked, so the
# Gradle daemon (single-use fork) can never connect back to its client
# ("Could not receive a message from the daemon"), and the wrapper cannot
# download its distribution through the egress proxy (SSL failure). No
# project Java/Gradle/AGP versions are changed; this script only packages
# already-built native libraries with the official SDK build-tools.
# When Gradle works again, prefer a proper application module instead.
set -euo pipefail

REPO="$(cd "$(dirname "$0")/../../.." && pwd)"
TOOLCHAIN="$HOME/workspace/android-toolchain"
SDK="$TOOLCHAIN/android-sdk"
BT="$SDK/build-tools/35.0.0"
JAVA_HOME="$TOOLCHAIN/jdk"
export JAVA_HOME
export PATH="$JAVA_HOME/bin:$PATH"
KOTLIN_LIB="$(echo "$HOME"/workspace/tools/gradle-home/wrapper/dists/gradle-9.5.0-bin/*/gradle-9.5.0/lib)"
# Batch 2B: module sources now depend on coroutines 1.9.0 (catalog version).
COROUTINES_JAR="$HOME/workspace/wathiq-pdf-studio/local-build/local-maven/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.9.0/kotlinx-coroutines-core-jvm-1.9.0.jar"
OUT="${1:-/tmp/wathiq-pdfium-spike-build}"
mkdir -p "$OUT/classes" "$OUT/dex" "$OUT/apk/lib/arm64-v8a"

# 1) Compile Kotlin: pdfium module sources + shared fixtures + harness.
"$JAVA_HOME/bin/java" -cp "$KOTLIN_LIB/*" \
  org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -classpath "$SDK/platforms/android-35/android.jar:$KOTLIN_LIB/kotlin-stdlib-2.3.20.jar:$COROUTINES_JAR" \
  -jvm-target 17 -no-stdlib -no-reflect \
  -d "$OUT/classes" \
  "$REPO"/core/pdfium-android/src/main/kotlin/com/wathiq/pdfstudio/core/pdfium/*.kt \
  "$REPO/core/pdfium-android/src/androidTest/kotlin/com/wathiq/pdfstudio/core/pdfium/PdfiumTestFixtures.kt" \
  "$REPO/core/pdfium-android/src/androidTest/kotlin/com/wathiq/pdfstudio/core/pdfium/PdfiumStressRunner.kt" \
  "$REPO"/core/pdfium-android/device-test-app/src/com/wathiq/pdfiumspiketest/*.kt

# 2) Dex (classes + kotlin-stdlib).
(cd "$OUT/classes" && "$JAVA_HOME/bin/jar" cf "$OUT/classes.jar" .)
"$BT/d8" --lib "$SDK/platforms/android-35/android.jar" \
  --min-api 24 --output "$OUT/dex" \
  "$OUT/classes.jar" "$KOTLIN_LIB/kotlin-stdlib-2.3.20.jar" "$COROUTINES_JAR"

# 3) Link manifest/resources with aapt2.
"$BT/aapt2" link \
  -I "$SDK/platforms/android-35/android.jar" \
  --manifest "$REPO/core/pdfium-android/device-test-app/AndroidManifest.xml" \
  --min-sdk-version 24 --target-sdk-version 35 \
  -o "$OUT/base.apk"

# 4) Add dex + native libs (stored, page-aligned by zipalign -p).
cp "$OUT/dex/classes.dex" "$OUT/apk/classes.dex"
cp "$REPO/core/pdfium-android/src/main/jniLibs/arm64-v8a/libpdfium.so" \
   "$OUT/apk/lib/arm64-v8a/"
# Build the JNI library fresh so manual APKs never package a stale .so.
NDK_BIN="$SDK/ndk/27.3.13750724/toolchains/llvm/prebuilt/linux-x86_64/bin"
# Link PDFium explicitly (DT_NEEDED libpdfium.so, as CMake does) and the
# C++ runtime statically: without these the manual .so depended on an
# unpackaged libc++_shared.so and failed to load on device (2C diagnosis).
"$NDK_BIN/aarch64-linux-android24-clang++" -std=c++17 -Wall -Wextra -Werror \
  -fPIC -shared -static-libstdc++ -Wl,-z,max-page-size=16384 \
  -Wl,--no-undefined -Wl,-soname,libwathiq_pdfium.so \
  -I"$REPO/core/pdfium-android/src/main/cpp/include" \
  "$REPO/core/pdfium-android/src/main/cpp/wathiq_pdfium_jni.cpp" \
  -L"$REPO/core/pdfium-android/src/main/jniLibs/arm64-v8a" -lpdfium -llog \
  -o "$OUT/apk/lib/arm64-v8a/libwathiq_pdfium.so"
# Verify DT_NEEDED before packaging: libpdfium.so required, no unpackaged
# libc++_shared.so. Fail the build instead of shipping an unloadable APK.
READELF="$NDK_BIN/llvm-readelf"
NEEDED="$("$READELF" -d "$OUT/apk/lib/arm64-v8a/libwathiq_pdfium.so" | grep NEEDED || true)"
echo "libwathiq_pdfium.so DT_NEEDED:"; echo "$NEEDED"
echo "$NEEDED" | grep -q 'libpdfium\.so' || { echo "ERROR: libpdfium.so missing from DT_NEEDED"; exit 1; }
if echo "$NEEDED" | grep -q 'libc++_shared\.so'; then
  echo "ERROR: libc++_shared.so in DT_NEEDED but not packaged"; exit 1
fi
cp "$OUT/base.apk" "$OUT/unsigned.apk"
(cd "$OUT/apk" && zip -0 -r "$OUT/unsigned.apk" classes.dex lib >/dev/null)

# 5) Align (16KB page alignment for .so) and sign with a local debug key.
"$BT/zipalign" -f -p 16 "$OUT/unsigned.apk" "$OUT/aligned.apk"
if [ ! -f "$OUT/debug.keystore" ]; then
  "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$OUT/debug.keystore" \
    -storepass android -keypass android -alias androiddebugkey \
    -keyalg RSA -keysize 2048 -validity 10000 \
    -dname "CN=Android Debug,O=Wathiq Spike,C=SA" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$OUT/debug.keystore" \
  --ks-pass pass:android --key-pass pass:android \
  --out "$OUT/WathiqPdfiumSpikeTest.apk" "$OUT/aligned.apk"
"$BT/apksigner" verify --verbose "$OUT/WathiqPdfiumSpikeTest.apk"
echo "APK native contents:"
unzip -l "$OUT/WathiqPdfiumSpikeTest.apk" | grep -E 'lib/arm64-v8a/|classes\.dex'
for lib in libpdfium.so libwathiq_pdfium.so; do
  unzip -l "$OUT/WathiqPdfiumSpikeTest.apk" | grep -q "lib/arm64-v8a/$lib" \
    || { echo "ERROR: $lib missing from APK"; exit 1; }
done
ls -l "$OUT/WathiqPdfiumSpikeTest.apk"
sha256sum "$OUT/WathiqPdfiumSpikeTest.apk"
