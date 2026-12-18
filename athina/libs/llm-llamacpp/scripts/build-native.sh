#!/usr/bin/env bash
# Builds llama.cpp static libraries + libllama_jni.so for Linux desktop or Android.
#   scripts/build-native.sh desktop
#   scripts/build-native.sh android arm64-v8a
set -euo pipefail

MODE="${1:-desktop}"
ABI="${2:-arm64-v8a}"

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
MODULE_DIR="$(cd "$SCRIPT_DIR/.." && pwd)"
ATHINA_ROOT="$(cd "$MODULE_DIR/../.." && pwd)"
LLAMA_SRC="$ATHINA_ROOT/third_party/llama.cpp"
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

build_llama_desktop() {
  local dir="$MODULE_DIR/build/llama-desktop"
  if [ -f "$dir/common/libllama-common.a" ] && [ -f "$dir/src/libllama.a" ] && [ -f "$dir/ggml/src/libggml-cpu.a" ]; then
    return
  fi
  cmake -S "$LLAMA_SRC" -B "$dir" \
    -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DGGML_NATIVE=ON \
    -DGGML_OPENMP=OFF -DLLAMA_BUILD_COMMON=ON -DLLAMA_BUILD_EXAMPLES=OFF \
    -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_BUILD_TESTS=OFF -DLLAMA_BUILD_SERVER=OFF \
    -DLLAMA_BUILD_APP=OFF -DLLAMA_OPENSSL=OFF -DLLAMA_LLGUIDANCE=OFF \
    -DCMAKE_POSITION_INDEPENDENT_CODE=ON
  cmake --build "$dir" --target llama-common llama-common-base llama -j"$JOBS"
}

build_llama_android() {
  local dir="$MODULE_DIR/build/llama-android-$ABI"
  if [ -f "$dir/common/libllama-common.a" ] && [ -f "$dir/src/libllama.a" ] && [ -f "$dir/ggml/src/libggml-cpu.a" ]; then
    return
  fi
  local sdk="${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}"
  local ndk="$sdk/ndk/27.2.12479018"
  # Cortex-A55/A76-class phones and tablets support ARMv8.2 dot-product + FP16 NEON.
  local arm_arch="${LLAMA_ARM_ARCH:-armv8.2-a+dotprod+fp16}"
  cmake -S "$LLAMA_SRC" -B "$dir" \
    -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-29 \
    -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DGGML_NATIVE=OFF \
    -DGGML_CPU_ARM_ARCH="$arm_arch" \
    -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF -DLLAMA_BUILD_COMMON=ON \
    -DLLAMA_BUILD_EXAMPLES=OFF -DLLAMA_BUILD_TOOLS=OFF -DLLAMA_BUILD_TESTS=OFF \
    -DLLAMA_BUILD_SERVER=OFF -DLLAMA_BUILD_APP=OFF -DLLAMA_OPENSSL=OFF \
    -DLLAMA_LLGUIDANCE=OFF -DCMAKE_POSITION_INDEPENDENT_CODE=ON
  cmake --build "$dir" --target llama-common llama-common-base llama -j"$JOBS"
}

if [ "$MODE" = "desktop" ]; then
  build_llama_desktop
  LLAMA_BUILD="$MODULE_DIR/build/llama-desktop"
  JNI_BUILD="$MODULE_DIR/build/cmake-desktop"
  OUT="$MODULE_DIR/build/native-desktop/libllama_jni.so"
  resolve_java_include
  JAVA_INC="$RESOLVED_JAVA_INCLUDE"
  JAVA_INC2="${JAVA_INCLUDE_PATH2:-$JAVA_INC/linux}"
  cmake -S "$MODULE_DIR/native" -B "$JNI_BUILD" \
    -DCMAKE_BUILD_TYPE=Release \
    -DLLAMA_BUILD_DIR="$LLAMA_BUILD" \
    -DLLAMA_SRC_DIR="$LLAMA_SRC" \
    -DJAVA_INCLUDE_PATH="$JAVA_INC" \
    -DJAVA_INCLUDE_PATH2="$JAVA_INC2"
  cmake --build "$JNI_BUILD" -j"$JOBS"
  mkdir -p "$(dirname "$OUT")"
  cp "$JNI_BUILD/libllama_jni.so" "$OUT"
  echo "Built $OUT"
elif [ "$MODE" = "android" ]; then
  build_llama_android
  SDK="${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}"
  NDK="$SDK/ndk/27.2.12479018"
  LLAMA_BUILD="$MODULE_DIR/build/llama-android-$ABI"
  JNI_BUILD="$MODULE_DIR/build/cmake-android-$ABI"
  OUT="$MODULE_DIR/build/generated/jniLibs/$ABI/libllama_jni.so"
  cmake -S "$MODULE_DIR/native" -B "$JNI_BUILD" \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-29 \
    -DCMAKE_BUILD_TYPE=Release \
    -DLLAMA_BUILD_DIR="$LLAMA_BUILD" \
    -DLLAMA_SRC_DIR="$LLAMA_SRC"
  cmake --build "$JNI_BUILD" -j"$JOBS"
  mkdir -p "$(dirname "$OUT")"
  cp "$JNI_BUILD/libllama_jni.so" "$OUT"
  echo "Built $OUT"
else
  echo "Usage: $0 desktop | android [abi]" >&2
  exit 2
fi
