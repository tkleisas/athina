#!/usr/bin/env bash
# Builds transcribe.cpp (if needed) and the Cohere JNI wrapper for Linux desktop or Android.
#   scripts/build-native.sh desktop
#   scripts/build-native.sh android arm64-v8a
set -euo pipefail

MODE="${1:-desktop}"
ABI="${2:-arm64-v8a}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MODULE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
ATHINA_ROOT="$(cd "$MODULE_DIR/../.." && pwd)"
WORKSPACE_ROOT="$(cd "$ATHINA_ROOT/.." && pwd)"
TRANSCRIBE_SRC="$WORKSPACE_ROOT/engines/transcribe.cpp"
TRANSCRIBE_INCLUDE="$TRANSCRIBE_SRC/include"
if [ ! -d "$TRANSCRIBE_SRC" ]; then
  echo "transcribe.cpp source not found at $TRANSCRIBE_SRC" >&2
  echo "Run scripts/setup-transcribe.sh from the repository root to clone the pinned revision." >&2
  exit 1
fi

JOBS="$(nproc 2>/dev/null || echo 4)"

resolve_java_include() {
  if [ -n "${JAVA_INCLUDE_PATH:-}" ]; then
    RESOLVED_JAVA_INCLUDE="$JAVA_INCLUDE_PATH"
    return 0
  fi
  local java_home="${JAVA_HOME:-}"
  if [ -z "$java_home" ] && command -v javac >/dev/null 2>&1; then
    java_home="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
  fi
  if [ -n "$java_home" ] && [ -d "$java_home/include" ]; then
    RESOLVED_JAVA_INCLUDE="$java_home/include"
    return 0
  fi
  echo "JDK headers not found: set JAVA_HOME to a JDK (or JAVA_INCLUDE_PATH to its include directory)." >&2
  exit 1
}

build_transcribe_desktop() {
  local dir="$ATHINA_ROOT/build/desktop-transcribe"
  if [ -f "$dir/src/libtranscribe.a" ]; then
    return
  fi
  cmake -S "$TRANSCRIBE_SRC" -B "$dir" \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DGGML_NATIVE=ON \
    -DGGML_OPENMP=OFF -DGGML_OPENMP_FETCH=OFF -DTRANSCRIBE_BUILD_SHARED=OFF \
    -DTRANSCRIBE_BUILD_EXAMPLES=OFF -DTRANSCRIBE_BUILD_TOOLS=OFF \
    -DTRANSCRIBE_BUILD_TESTS=OFF -DTRANSCRIBE_BUILD_REAL_MODEL_TESTS=OFF \
    -DTRANSCRIBE_BUILD_EXAMPLES=OFF -DTRANSCRIBE_ENABLE_VALIDATION_HOOKS=OFF
  cmake --build "$dir" --target transcribe -j"$JOBS"
}

build_transcribe_android() {
  local dir="$ATHINA_ROOT/build/android-transcribe-$ABI"
  if [ -f "$dir/src/libtranscribe.a" ]; then
    return
  fi
  local sdk="${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}"
  local ndk="$sdk/ndk/27.2.12479018"
  cmake -S "$TRANSCRIBE_SRC" -B "$dir" \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-29 \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DGGML_NATIVE=OFF \
    -DGGML_OPENMP=OFF -DGGML_OPENMP_FETCH=OFF -DTRANSCRIBE_BUILD_SHARED=OFF \
    -DTRANSCRIBE_BUILD_EXAMPLES=OFF -DTRANSCRIBE_BUILD_TOOLS=OFF \
    -DTRANSCRIBE_BUILD_TESTS=OFF -DTRANSCRIBE_BUILD_REAL_MODEL_TESTS=OFF \
    -DTRANSCRIBE_ENABLE_VALIDATION_HOOKS=OFF
  cmake --build "$dir" --target transcribe -j"$JOBS"
}

if [ "$MODE" = "desktop" ]; then
  build_transcribe_desktop
  TRANS_DIR="$ATHINA_ROOT/build/desktop-transcribe"
  JNI_BUILD="$MODULE_DIR/build/cmake-desktop"
  OUT="$MODULE_DIR/build/native-desktop/libcohere_jni.so"
  resolve_java_include
  JAVA_INC="$RESOLVED_JAVA_INCLUDE"
  JAVA_INC2="${JAVA_INCLUDE_PATH2:-$JAVA_INC/linux}"
  cmake -S "$MODULE_DIR/native" -B "$JNI_BUILD" \
    -DCMAKE_BUILD_TYPE=Release \
    -DTRANSCRIBE_LIB_DIR="$TRANS_DIR" \
    -DTRANSCRIBE_INCLUDE_DIR="$TRANSCRIBE_INCLUDE" \
    -DJAVA_INCLUDE_PATH="$JAVA_INC" \
    -DJAVA_INCLUDE_PATH2="$JAVA_INC2"
  cmake --build "$JNI_BUILD" -j"$JOBS"
  mkdir -p "$(dirname "$OUT")"
  cp "$JNI_BUILD/libcohere_jni.so" "$OUT"
  echo "Built $OUT"
elif [ "$MODE" = "android" ]; then
  build_transcribe_android
  SDK="${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}"
  NDK="$SDK/ndk/27.2.12479018"
  TRANS_DIR="$ATHINA_ROOT/build/android-transcribe-$ABI"
  JNI_BUILD="$MODULE_DIR/build/cmake-android-$ABI"
  OUT="$MODULE_DIR/build/generated/jniLibs/$ABI/libcohere_jni.so"
  cmake -S "$MODULE_DIR/native" -B "$JNI_BUILD" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-29 \
    -DCMAKE_BUILD_TYPE=Release \
    -DTRANSCRIBE_LIB_DIR="$TRANS_DIR" \
    -DTRANSCRIBE_INCLUDE_DIR="$TRANSCRIBE_INCLUDE"
  cmake --build "$JNI_BUILD" -j"$JOBS"
  mkdir -p "$(dirname "$OUT")"
  cp "$JNI_BUILD/libcohere_jni.so" "$OUT"
  echo "Built $OUT"
else
  echo "Usage: $0 desktop | android [abi]" >&2
  exit 2
fi
