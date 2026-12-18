# Athina — local English & Greek voice assistant (Kotlin / Compose Multiplatform)

**Athina (Αθηνά)** is a voice agent for **Android** and **Linux desktop**, built from small reusable Kotlin libraries:

- **Speech-to-text:** Cohere Transcribe 2 Nano (GGUF via `transcribe.cpp` + JNI) — English & Greek, on-device.
- **Text-to-speech:** Supertonic 3 (ONNX Runtime, CPU) — English & Greek, 10 voices, **F2 is the default female voice**.
- **Agent brain:** a Pi-inspired tool-calling loop with **embedded llama.cpp** running **Qwen3.5-2B Q4_K_M** fully on-device (no server, no network), or any OpenAI-compatible HTTP profile (Ollama, LM Studio, llama.cpp server, OpenAI, OpenRouter, **DeepSeek**, **OpenCode Zen**).
- **Tools:** `utility` tool with `get_datetime`, `get_location` and long-term memory (`remember` / `recall` / `forget`), persisted in `memory.json`. Android location uses GPS/network with a runtime permission prompt and optional reverse geocoding; when enabled, the cached approximate location is also added to the agent's system prompt as device context.
- **Progress:** a live step timeline (thinking → tool → result), configurable spoken progress (`Silent` / `Brief` / `Detailed`, default `Brief`), and Android notifications for turns taking over 6 seconds.
- **Echo + agent flow:** mic / WAV / typed text → STT → optional echo of the transcript through TTS → agent → reply spoken back. Conversation history (default 64 messages, presets 16/32/64/128) is trimmed at user-turn boundaries and further capped by the on-device context budget.

```
┌──────────────────────────────────────────────────────────────────────────────────┐
│ androidApp / desktopApp / tools:speech-cli / tools:ivr-demo                       │
├──────────────────────────────────────────────────────────────────────────────────┤
│ assistant-shared (jvmCommonMain UI sources compiled for Android + desktop)       │
│   ui/App.kt · AppController.kt · Models.kt · Settings.kt · Platform(expect)      │
├──────────────┬──────────────┬──────────────┬──────────────┬──────────────────────┤
│ speech-core  │ speech-stt   │ speech-tts   │ llm +        │ speech-agent         │
│ PCM/WAV/G711 │ Cohere JNI → │ Supertonic 3 │ llm-llamacpp │ Pi-style loop, tools,│
│ resample/VAD │ transcribe.  │ ONNX Runtime │ OpenAI HTTP  │ AgentEvent timeline, │
│ public APIs  │ cpp (JNI)    │ (fp32/int8)  │ + llama.cpp  │ MemoryStore          │
└──────────────┴──────────────┴──────────────┴──────────────┴──────────────────────┘
```

## Modules

| Module | What it contains | Targets |
|---|---|---|
| `libs/speech-core` | `PcmAudio`, WAV codec (PCM 8/16/24/32 + float), windowed-sinc resampler, **G.711 μ-law/A-law**, energy VAD/utterance segmenter, `TextChunker`, `SpeechRecognizer` / `SpeechSynthesizer` interfaces, `DeviceLocation` | commonMain (JVM + Android) |
| `libs/speech-stt` | `CohereSpeechRecognizer` + JNI wrapper (`libs/speech-stt/native/cohere_jni.cpp`), bundles `libcohere_jni.so` as a desktop resource | JVM + Android |
| `libs/speech-tts` | `SupertonicSynthesizer` (ONNX Runtime, 10 voices, streaming chunks), `TtsFiles`, preprocessing/tokenizer | JVM + Android |
| `libs/llm` | `LlmMessage` / `LlmToolCall` / `LlmToolSpec` / `LlmBackend`, `ModelProfile`, `LlmCatalog` presets, `OpenAiHttpBackend` (tools, auth, error reporting) | JVM + Android |
| `libs/llm-llamacpp` | `LlamaCppBackend` + JNI (`native/llama_jni.cpp`), vendored `third_party/llama.cpp`, ARMv8.2 dotprod/FP16 Android build, KV prefix reuse, tool calls via llama.cpp chat templates | JVM + Android |
| `libs/speech-agent` | `AgentRuntime` loop + `AgentEvent` stream, `ToolRegistry`, `BuiltinTools.UtilityTool` (`get_datetime`, `get_location`, `remember`, `recall`, `forget`), `MemoryStore` | JVM + Android |
| `assistant-shared` | Compose Multiplatform UI, `AppController`, state, persisted settings, Android/desktop platform I/O | Android + desktop |
| `androidApp` / `desktopApp` | Athina apps (`com.tkleisas.athina`, APK arm64-v8a; desktop `Athina` 1280×880) | — |
| `tools/speech-cli` | Reusable-library CLI: `voices`, `speak`, `transcribe` | JVM |
| `tools/ivr-demo` | Reference IVR pipeline: WAV / raw 8 kHz μ-law → VAD → STT → agent → TTS → 16 kHz WAV + 8 kHz G.711 μ-law | JVM |

## What the app does

- **Speech-to-text card:** auto-detects `cohere-nano-Q8_0.gguf`, loads/reloads/unloads or imports a GGUF (Android copies it to app storage).
- **Input card:** tap-to-talk microphone (16 kHz mono PCM16; Android `AudioRecord`, desktop Java Sound with 48 kHz fallback + resampling), WAV transcription, and a typed command composer.
- **Voice · Supertonic 3 card:** 10 voices (`F1–F5`, `M1–M5`, **F2 default**), speed 0.75×–1.50×, **Echo transcript** toggle (default on), Test voice / Stop / Reload. Long text is split into ≤300-char chunks; the next chunk is synthesized while the current one plays.
- **Agent · model & tools card:**
  - **Model profile chips:** `On-device`, `Ollama`, `LM Studio`, `llama.cpp`, `OpenAI`, `OpenRouter`, `DeepSeek`, `OpenCode Zen` (scrollable row).
  - On-device shows GGUF path/status; HTTP profiles edit Base URL, Model, optional API key.
  - Editable system prompt (default persona: Athina/Αθηνά, English or Greek, 1–3 short spoken sentences, use tools, never invent results). When Location context is on and a location is cached, the approximate place/coordinates are appended to the turn's system prompt as device context.
  - **Spoken progress**: `Silent` / `Brief` (default: one short cue if a turn passes 4.5 s) / `Detailed`. The step timeline always updates visually.
  - **Max tool steps**: number of tool-call rounds allowed per command, 1–50, **default 20**; adjustable with −/+ or the `5 / 10 / 20 / 50` presets (saved in settings).
  - **On-device context window**: `4K / 8K / 16K / 32K` presets, **default 8K**. Qwen3.5-2B itself supports 262,144 tokens (256K); Athina caps the runtime at 32K, reloads the model when changed, and larger windows use more RAM.
  - **Conversation history**: `16 / 32 / 64 / 128` message presets, **default 64**; trimmed at whole-turn boundaries and further capped to fit the on-device context budget.
  - **Location context**: on by default. **Enable location / Update** requests Android location permission (once) and fetches an approximate fix; the status line shows place, coordinates and accuracy. The same location is exposed to the agent via the `get_location` tool and injected as device context when enabled. Turning it off disables both the injected context and the tool.
  - Context turn count, memory count, Clear chat.
- **Transcript & reply card:**
  - transcript chips (language/style/source), duration/STT speed, copy;
  - reply section with `THINKING / SPEAKING / REPLY` pill, **step timeline** (`Thinking with Qwen3.5-2B Q4_K_M ✓`, `Checking local date & time ✓ Local time 16:18 · 6 ms`, `Reviewing tool result ✓`), reply text, Copy reply, Replay / Stop;
  - Send clears focus (hides the Android keyboard); auto-scrolls to reply/timeline.
- **Settings persistence:** voice, speed, echo, active profile, per-profile URL/model/key, system prompt, progress mode, max tool steps, on-device context size, conversation history window, location context toggle, STT language/style are saved to `<dataDir>/settings.json` (desktop `~/.local/share/athina/`, Android app `files/`). Memories live in `memory.json` in the same directory.
- **Notifications:** on Android, turns longer than 6 s post an "Athina is working" notification and a completion notification (permission is requested at that point; the `POST_NOTIFICATIONS` permission is declared).
- **On-device optimisation:**
  - On-device plain chat uses a compact no-tool prompt (≈58–81 tokens) for speed; tool intent (time/date/location/memory keywords in English or Greek) switches to the full tool prompt. Remote HTTP profiles always expose tools.
  - llama.cpp reuses the KV cache when the next prompt extends the cached tokens (e.g. a tool result after a tool call). On Qwen3.5 hybrid layers partial removal is unsupported, so a divergent prompt falls back to a full re-evaluation.
  - Android native build targets `armv8.2-a+dotprod+fp16` (≈4× faster prompt eval on the test tablet than the baseline ARMv8 build).

## Models

The app never bundles weights. All models are local files; keep them out of version control. Model weights are **not included in this repository** — download them from the upstream sources below (their own licenses/terms apply; see `../THIRD_PARTY_NOTICES.md`).

| Model | File(s) | Size | Licence / source |
|---|---|---|---|
| Cohere Transcribe 2 Nano (STT) | `models/cohere-nano/cohere-nano-Q8_0.gguf` (Q4_K_M ≈335 MB also works) | ≈528 MB | Apache-2.0, `handy-computer/cohere-transcribe-2.0-nano-gguf` |
| Supertonic 3 (TTS) — desktop fp32 | `models/tts/supertonic-3/onnx/*.onnx` + `tts.json`, `unicode_indexer.json`, `voice_styles/*.json` | ≈383 MB | Weights OpenRAIL-M, runtime MIT; `supertone-oss-archive/supertonic-3` (upstream repo archived Sep 2026) |
| Supertonic 3 (TTS) — Android int8 | `models/tts/supertonic-3-int8/` flat `*.int8.onnx` + metadata + 10 voice JSONs | ≈141 MB | int8 export from `sherpa-onnx-supertonic-3-tts-int8-2026-05-11` (MIT) |
| Qwen3.5-2B (on-device LLM) | `models/llm/Qwen3.5-2B-Q4_K_M.gguf` | ≈1.28 GB | Apache-2.0, `unsloth/Qwen3.5-2B-GGUF` |

**Voice audition:** the 20 clips (F1–F5, M1–M5; Greek and English; named e.g. `F2_en.wav`, `F2_el.wav`) can be generated locally with `tools/speech-cli speak`; F2 was chosen as the default. Generated clips are not committed to the repository.

### Desktop auto-discovery

- STT: `models/cohere-nano/cohere-nano-Q8_0.gguf` relative to the repo root; override with `COHERE_MODEL` or `-Dathina.stt.model`.
- TTS: `models/tts/supertonic-3` or `models/tts/supertonic-3-int8`; override with `SUPERTONIC_DIR` or `-Dathina.tts.dir`.
- LLM: `models/llm/Qwen3.5-2B-Q4_K_M.gguf`; override with `ATHINA_LLM_MODEL` or `-Dathina.llm.model`. The `:desktopApp:run` task passes all three paths.
- Native libraries (`libcohere_jni.so`, `libllama_jni.so`) are bundled inside the `speech-stt` and `llm-llamacpp` jars as `/native/linux-x64/…` and extracted/loaded automatically; `COHERE_JNI_LIB` / `ATHINA_LLAMA_LIB` override them.

### Android installation

Install the debug APK and copy the three model files into the app's private storage. If multiple devices are connected, replace `ADB="adb"` with `ADB="adb -s <device-serial>"`.

```bash
ADB="adb"
$ADB install -r athina/androidApp/build/outputs/apk/debug/androidApp-debug.apk

$ADB shell 'rm -rf /data/local/tmp/athina-models && mkdir -p /data/local/tmp/athina-models'
$ADB push models/cohere-nano/cohere-nano-Q8_0.gguf /data/local/tmp/athina-models/cohere-nano-Q8_0.gguf
$ADB push models/tts/supertonic-3-int8 /data/local/tmp/athina-models/tts-supertonic-3
$ADB push models/llm/Qwen3.5-2B-Q4_K_M.gguf /data/local/tmp/athina-models/Qwen3.5-2B-Q4_K_M.gguf

$ADB shell 'run-as com.tkleisas.athina sh -c "mkdir -p files/models files/tts files/llm && \
  cp /data/local/tmp/athina-models/cohere-nano-Q8_0.gguf files/models/ && \
  cp /data/local/tmp/athina-models/Qwen3.5-2B-Q4_K_M.gguf files/llm/ && \
  cp -r /data/local/tmp/athina-models/tts-supertonic-3 files/tts/supertonic-3"'
```

Then launch `com.tkleisas.athina/.android.MainActivity`. `run-as` requires a debug build. The app scans `files/models/` + external `models/` for STT GGUF (largest), `files/tts/` for Supertonic, and `files/llm/` + `models/` for the largest GGUF (preferring names containing `qwen`). Location permission is requested at first use (see Location context below); for automated testing you can pre-grant it with `adb shell pm grant com.tkleisas.athina android.permission.ACCESS_FINE_LOCATION` and `ACCESS_COARSE_LOCATION`.

## Agent & model profiles

The agent loop is `libs/speech-agent/AgentRuntime.kt`: system prompt + history + user text + tool schemas → model → if tool calls: emit `ToolStarted`, run tool (`ToolProgress` optional), `ToolFinished`, feed result back; repeat up to the configured max tool steps (default 20, range 1–50) → final reply. Events feed both the UI timeline and the spoken-progress scheduler. `BuiltinTools` currently exposes one compact safe tool to keep prompt cost low:

```json
{"name":"utility","parameters":{"type":"object","properties":{
  "action":{"type":"string","enum":["get_datetime","get_location","remember","recall","forget"]},
  "text":{"type":"string"}},"required":["action"]}}
```

### Location context

- **Android:** `Platform.android.kt` uses `LocationManager` (last known fix from network/GPS/passive, or a single fresh network/GPS fix with a short timeout) and reverse-geocodes via `Geocoder` (best-effort, usually needs network) to produce e.g. `Athens, Attica, Greece · 37.9838, 23.7275 · ±35 m`. Permissions `ACCESS_COARSE_LOCATION` and `ACCESS_FINE_LOCATION` are declared; the runtime prompt appears when you tap **Enable location / Update**, when you toggle Location context on, or when the agent calls `get_location`. Denying permission leaves the tool returning "Device location unavailable" and no context is injected.
- **Injected context:** with Location context on, each turn appends `User device context: approximate location is <place> · <lat>, <lon> · ±<acc> m` to the system prompt (stable cached value so llama.cpp KV reuse works). This means the location is sent to the active model profile: stays on-device with Qwen, or goes to the remote provider when an HTTP profile is selected.
- **Desktop:** no system geolocation; set `ATHINA_LOCATION="37.9838,23.7275,Athens, Greece"` or `-Dathina.location=...` to test/supply a manual location; otherwise the row explains how to set it and `get_location` reports unavailable.
- **Other local context:** date/time stays tool-based (`get_datetime`) so the system prompt doesn't change every minute and break the KV cache.

Built-in profiles (`LlmCatalog.defaults()`; editable and persisted):

| Profile | Kind | Base URL | Default / example model |
|---|---|---|---|
| On-device | llama.cpp | local GGUF | Qwen3.5-2B Q4_K_M |
| Ollama | HTTP | `http://127.0.0.1:11434/v1` | `qwen3.5:2b`, `qwen3.5:4b`, `qwen3.5:9b` |
| LM Studio | HTTP | `http://localhost:1234/v1` | loaded model |
| llama.cpp server | HTTP | `http://localhost:8080/v1` | served model |
| OpenAI | HTTP | `https://api.openai.com/v1` | `gpt-5.4-mini`, `gpt-5-mini`, `gpt-4o-mini` |
| OpenRouter | HTTP | `https://openrouter.ai/api/v1` | `openai/gpt-5.4-mini`, … |
| DeepSeek | HTTP | `https://api.deepseek.com/v1` | `deepseek-flash` (or `deepseek-v4-pro`) |
| OpenCode Zen | HTTP | `https://opencode.ai/zen/v1` | `deepseek-v4.1-flash-free` (examples: `gpt-5.4-mini`, `claude-haiku-4-5`) |

On Android, `127.0.0.1` is the device; use your computer's LAN IP (or `adb reverse`) for local HTTP servers. `INTERNET` and cleartext traffic are enabled for HTTP profiles; On-device mode, STT, TTS and Echo need no network.

## Reusable speech libraries (STT / TTS for IVR etc.)

`speech-core` defines the engine-agnostic APIs; `speech-stt` and `speech-tts` implement them with no Compose/Android-UI dependencies:

```kotlin
val stt = CohereSpeechRecognizer("models/cohere-nano/cohere-nano-Q8_0.gguf", threads = 4)
val transcript = stt.transcribe(PcmAudio(samples, sampleRateHz = 8_000), TranscribeOptions(language = "el"))
stt.close()

val tts = SupertonicSynthesizer(File("models/tts/supertonic-3"), preferInt8 = false, threads = 8)
val audio = tts.synthesize(TtsRequest(text = "Γεια σου!", language = "el", voice = "F2"))   // 44.1 kHz mono PcmAudio
tts.stream(TtsRequest(text = longText, language = "el", voice = "F2")).collect { chunk -> /* play/send */ }
tts.close()
```

On the telephony side, `speech-core` provides `PcmAudio.resample(8000)`, `Resampler`, `G711.encodeMuLaw/decodeMuLaw` / `encodeALaw/decodeALaw`, `EnergyVad.segment(...)`, `WavCodec` and `AudioSource`/`AudioSink` interfaces. Third-party callers can use blocking code or coroutines; both engines resample internally.

### `speech-cli`

```bash
./gradlew :tools:speech-cli:run --args="voices ../models/tts/supertonic-3"
./gradlew :tools:speech-cli:run --args="speak ../models/tts/supertonic-3 /tmp/out.wav Γεια σου, είμαι η Αθηνά. --voice F2 --lang el"
./gradlew :tools:speech-cli:run --args="transcribe ../models/cohere-nano/cohere-nano-Q8_0.gguf ../sample.wav --lang el"
```

### `ivr-demo`

```bash
./gradlew :tools:ivr-demo:run --args="--audio ../audio/eval_clean/el/000.wav \
  --stt ../models/cohere-nano/cohere-nano-Q8_0.gguf \
  --tts ../models/tts/supertonic-3 \
  --llm ../models/llm/Qwen3.5-2B-Q4_K_M.gguf --lang el --out /tmp/athina-ivr-out"
```

It prints VAD segments, STT latency, agent tool/progress events, TTS timing, writes `<out>/ivr-reply-N.wav` (16 kHz-playable 44.1 kHz PCM WAV) and `<out>/ivr-reply-N.ulaw` (raw 8 kHz G.711 μ-law telephony payload). `ivr-demo --text "What time is it?" --tts … --llm …` runs a text-only turn. Raw `.ulaw` input is also accepted (`--audio file.ulaw`).

## Build & tests

```bash
# From the repository root (clone pinned transcribe.cpp if missing; not needed if already present)
bash scripts/setup-transcribe.sh

export JAVA_HOME=/path/to/jdk-21
export PATH="$JAVA_HOME/bin:$PATH"
cd athina

# Native builds (auto-run by Gradle when outputs are missing)
bash libs/speech-stt/scripts/build-native.sh desktop
bash libs/speech-stt/scripts/build-native.sh android arm64-v8a
bash libs/llm-llamacpp/scripts/build-native.sh desktop
bash libs/llm-llamacpp/scripts/build-native.sh android arm64-v8a   # armv8.2-a+dotprod+fp16

# Desktop app
./gradlew :desktopApp:run --console=plain

# Android debug APK (~77 MB; arm64-v8a only)
./gradlew :androidApp:assembleDebug --console=plain

# Tests
./gradlew :libs:speech-core:desktopTest :libs:llm:desktopTest :libs:speech-agent:desktopTest \
          :libs:speech-tts:desktopTest :libs:speech-stt:desktopTest :libs:llm-llamacpp:desktopTest \
          :assistant-shared:desktopTest
```

**36 desktop tests pass:** `speech-core` 9 (WAV decode/encode, resample, G.711 μ-law + A-law, energy VAD, chunker), `llm` 4 (URL builder, chat/tool-call parsing against embedded HTTP mock, error surfacing), `speech-agent` 9 (tool loop/events, unknown tool, memory persistence, datetime formatting/action, get_location with provider/unavailable, 8-step run within a 20-step limit, stopping at a 5-step limit), `assistant-shared` 7 (history window whole-turn trimming and budgets, location context injection/local spec parsing/UI label, English+Greek location tool-intent routing), `speech-tts` 5 (preprocessing/tokenization/language + fp32/int8 synthesis & streaming), `speech-stt` 1, `llm-llamacpp` 1 (real Qwen3.5-2B tool call + Greek reply when `models/llm/Qwen3.5-2B-Q4_K_M.gguf` is present). `llm-llamacpp` uses a bundled copy of llama.cpp at commit `28c8a81` (Dec 18 2026, MIT).

Build prerequisites: JDK 21 (`JAVA_HOME`; native scripts derive JNI headers from `$JAVA_HOME/include`, overridable with `JAVA_INCLUDE_PATH`), Android SDK/NDK `27.2.12479018` / CMake `3.22.1` (for Android builds; set `ANDROID_SDK_ROOT` if not `$HOME/Android/Sdk`), and `transcribe.cpp` source at `../engines/transcribe.cpp` (run `scripts/setup-transcribe.sh` from the repo root to clone the pinned release 0.6.0 commit). The native scripts build static archives under `athina/build/` on demand. Evaluation WAV clips referenced in the CLI/IVR examples are not committed; pass any local WAV file.

## Tested behavior

- **Desktop (Linux, Ryzen 5 7535HS):**
  - Athina final UI shows STT READY, TTS READY (F2 selected), On-device profile READY, 8 profile chips, progress selector, timeline.
  - On-device tool turn `What time is it?`: first call prompt 406 → 26 completion tokens in 5.0 s, tool `get_datetime` ran in 56 ms, second call reused 432/484 tokens in 1.77 s, total agent 6.9 s; reply `It's 4:21 PM on Saturday, December 18th in Athens.`; TTS chunk 4.67 s audio ready in 2.28 s and played. Timeline shows all 3 steps and Replay/Copy work.
  - `speech-cli voices` lists F1–F5/M1–M5; Greek F2 synthesis: 2.09 s audio in 878 ms; Cohere STT on `el/000.wav`: 6.96 s audio in 2.86 s (2.4× RT, noisy host load).
  - `ivr-demo` with `el/000.wav`: 1 VAD segment (4.80 s) → STT 403 ms (11.9× RT) → Qwen3.5-2B reply in Greek (12 s) → TTS 6.62 s audio in 1.8 s → 52,941 bytes 8 kHz μ-law.
  - Round-trip quality (earlier build): Supertonic fp32 & int8 Greek/English clips transcribed back exactly by Cohere STT. Supertonic reference benchmark RTF 0.26–0.33.
- **Tablet (Lenovo Android 16 tablet, arm64-v8a, 12 GB RAM, 2 big + 6 little cores):**
  - New package `com.tkleisas.athina` with Cohere STT, Supertonic int8 and Qwen3.5-2B GGUF in app storage: STT READY, Voice READY (F2 default), On-device READY.
  - Plain chat `Say hi`: prompt 58 tokens / 9 completion tokens → **3.7 s** LLM, echo F2 chunk ready in 5.0 s, reply TTS chunk 2.44 s audio ready in 4.2 s. (First call includes model load ~2 s before generation.)
  - Tool query `What time is it?`: tool call decided (26 completion tokens, 16.7 s) → `get_datetime` 6 ms → second call reused 432/484 KV tokens (6.5 s, 28 completion tokens) → total LLM 23.1 s; reply `It's 4:18 PM on Saturday, December 18th, 2026, in Athens, Greece.`; timeline shows Thinking / Checking local date & time / Reviewing tool result; F2 reply spoken via AudioTrack.
  - Android notification permission is requested once when a turn exceeds 6 s; long turns post working/completion notifications.
  - APK ~77 MB with stripped `libcohere_jni.so` 3.8 MB, `libllama_jni.so` 7.7 MB, `libonnxruntime.so` 36 MB. With STT + int8 TTS + Qwen3.5-2B + llama context warm: TOTAL PSS ≈ 3.15 GB / RSS ≈ 3.3 GB (on a 12 GB device).
- **Phone (Motorola moto g54 5G, Android 15, 12 GB RAM):**
  - New APK installed with all three models in app storage; location runtime permission flow verified live: tapping **Enable location** shows the Android permission dialog (Greek locale), granting returns a network fix reverse-geocoded as `Καλαμάτα, Ελλάδα · 37.0398, 22.1082 · ±200 m`.
  - Typed `Where am I?` with Location context on: prompt 522 tokens (tool prompt + injected location context + history), completion 9 tokens, 22.8 s first call (host/phone cold), reply `Είμαστε στην Καλαμάτα.` — answered from the injected device context without an extra tool round; F2 TTS spoken reply.
  - Location permission is `ACCESS_FINE_LOCATION` + `ACCESS_COARSE_LOCATION` (granted at runtime); re-launching after grant refreshes location silently.
- **Desktop location override:** launched with `ATHINA_LOCATION="37.9838,23.7275,Athens, Greece"`; Agent card shows **Location context ON** and `Athens, Greece · 37.9838, 23.7275` after startup.
- **Known perf note:** on the tablet, Qwen3.5-2B generation is ~4 tok/s and tool turns take ~23 s of LLM time (plus ~5 s TTS). The dotprod/FP16 rebuild cut the first tool call from 65 s (baseline build, 4 threads) to ~16 s. For fast or heavy agent work on the tablet, switch to a remote/PC HTTP profile; On-device is best for offline plain chat (~4 s) and occasional simple tool commands.

## Known limitations / next steps

- **Weights are not bundled** (APK ~77 MB; all models are copied to app storage). In-app download/import for the on-device GGUF and TTS folder is not implemented yet.
- **On-device context** defaults to 8,192 tokens (configurable up to 32,768 in the Agent card). Measured on the tablet: 8K warm PSS ≈ 3.15 GB, 16K ≈ 3.25 GB (+≈100 MB), both ~3.6–3.8 s for plain chat; 4K was the previous default. Only 6 of Qwen3.5-2B's 24 layers keep a full KV cache (2 KV heads × 256 dims), so KV growth is ≈12 KB/token at f16 while the recurrent state is fixed.
- **On-device latency** on the test tablet as above; possible improvements: smaller/faster dense model (e.g. Qwen3-1.7B / LFM3-1.7B — not benchmarked due to flaky network), on-device tool routing is keyword-based, and Qwen3.5 hybrid layers cannot reuse partial KV tails (only extending prefixes reuse cache).
- **Agent scope:** tools are the safe built-ins (`utility`: datetime, approximate location, memory). No confirmation-gated device actions (calls/messages/files/shell), no MCP, no web search yet. Tool loop is capped by the Max tool steps setting (default 20, max 50); conversation context is the configured history window (default 64 messages) in memory only (not persisted across restarts).
- **Location:** Android GPS/network fixes can be slow or unavailable indoors without network location; reverse geocoding needs network and is best-effort (coordinates are still returned). Desktop location is a manual override only. Location context is privacy-sensitive: when enabled it is sent to the active model profile.
- **No token streaming** yet: progress events and tool steps stream live, but the final reply is spoken after the complete reply arrives (then chunked for TTS). Spoken progress is timer-based (`Brief` = one cue after 4.5 s; `Detailed` = 1.5 s with step title); no barge-in/wake word.
- **Notifications** only fire for turns >6 s; background execution stops if the app process is killed. No persistent reminders/timers yet.
- **Android ABI** arm64-v8a only; emulator x86_64 needs a separate native build. LLM inference is CPU-only (`n_gpu_layers=0`).
- **License:** original Athina code and documentation are Apache-2.0 — see `../LICENSE`, `../NOTICE`, and `../THIRD_PARTY_NOTICES.md`. Third-party components and models keep their own licenses: Cohere Transcribe 2 Apache-2.0; transcribe.cpp MIT; Supertonic runtime MIT, weights OpenRAIL-M; Qwen3.5-2B Apache-2.0; llama.cpp MIT; sherpa-onnx int8 export MIT. Model weights and evaluation audio are not included in this repository.
