#!/usr/bin/env bash
# Starts the Athina Linux desktop app from this repository.
#   ./run-desktop.sh            run in the foreground (Ctrl+C stops it)
#   ./run-desktop.sh --detach   start in the background and print PID + log path
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$ROOT_DIR"

DETACH=0
GRADLE_ARGS=()
for arg in "$@"; do
  case "$arg" in
    --detach|-d) DETACH=1 ;;
    *) GRADLE_ARGS+=("$arg") ;;
  esac
done

# Find a JDK (JAVA_HOME if valid, common Linux/Android Studio locations, or java on PATH).
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "${JAVA_HOME}/bin/java" ]; then
  unset JAVA_HOME
  for candidate in \
    "$HOME/Apps/android-studio/jbr" \
    "$HOME/android-studio/jbr" \
    "/opt/android-studio/jbr" \
    "/opt/android-studio/jre" \
    "/usr/lib/jvm/java-21-openjdk-amd64" \
    "/usr/lib/jvm/java-21-openjdk" \
    "/usr/lib/jvm/java-17-openjdk-amd64" \
    "/usr/lib/jvm/default-java"; do
    if [ -x "$candidate/bin/java" ]; then
      export JAVA_HOME="$candidate"
      break
    fi
  done
fi
if [ -z "${JAVA_HOME:-}" ] && command -v java >/dev/null 2>&1; then
  JAVA_BIN="$(readlink -f "$(command -v java)")"
  export JAVA_HOME="$(dirname "$(dirname "$JAVA_BIN")")"
fi
if [ -z "${JAVA_HOME:-}" ] || [ ! -x "$JAVA_HOME/bin/java" ]; then
  echo "Java not found. Install JDK 17/21 or set JAVA_HOME to a JDK installation." >&2
  exit 1
fi
export PATH="$JAVA_HOME/bin:$PATH"

# Friendly preflight warnings for missing local models (the app still starts).
if [ -d models/cohere-nano ]; then
  if ! find models/cohere-nano -maxdepth 1 -name '*.gguf' -print -quit 2>/dev/null | grep -q .; then
    echo "Warning: no Cohere STT GGUF in models/cohere-nano/ (see README Models)." >&2
  fi
else
  echo "Warning: models/cohere-nano/ not found (see README Models)." >&2
fi
if [ ! -d models/tts/supertonic-3 ] && [ ! -d models/tts/supertonic-3-int8 ]; then
  echo "Warning: Supertonic 3 TTS folder not found in models/tts/ (see README Models)." >&2
fi
if [ -d models/llm ]; then
  if ! find models/llm -maxdepth 1 -name '*.gguf' -print -quit 2>/dev/null | grep -q .; then
    echo "Warning: no on-device LLM GGUF in models/llm/ (see README Models)." >&2
  fi
else
  echo "Warning: models/llm/ not found (see README Models)." >&2
fi
if [ ! -d engines/transcribe.cpp ] && [ ! -f athina/libs/speech-stt/build/native-desktop/libcohere_jni.so ]; then
  echo "transcribe.cpp source is missing. Run ./scripts/setup-transcribe.sh first." >&2
  exit 1
fi

cd "$ROOT_DIR/athina"
if [ "$DETACH" = "1" ]; then
  LOG="${ATHINA_DESKTOP_LOG:-${TMPDIR:-/tmp}/athina-desktop.log}"
  echo "Starting Athina desktop in background (log: $LOG)" >&2
  setsid nohup ./gradlew :desktopApp:run --console=plain "${GRADLE_ARGS[@]}" >"$LOG" 2>&1 < /dev/null &
  echo "Started Gradle PID $!" >&2
else
  exec ./gradlew :desktopApp:run --console=plain "${GRADLE_ARGS[@]}"
fi
