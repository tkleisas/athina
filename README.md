# Athina (Αθηνά) — local English & Greek voice agent

**Athina (Αθηνά)** is a fully local voice assistant for **Android** and **Linux desktop**, built with Kotlin / Compose Multiplatform around small, reusable speech libraries. It runs English and Greek speech recognition, text-to-speech, and an agent with an embedded LLM entirely on-device — no server or network required for the default profile — and can also connect to OpenAI-compatible LLM providers.

See **[`athina/README.md`](athina/README.md)** for architecture, library APIs, setup details, benchmarks, and limitations. The repository also includes the supporting **[STT research report](research/report.md)** (releases Sep–Dec 2026, PC + phone deployment, accuracy comparison, sources) and evaluation scripts.

## Highlights

- **STT:** Cohere Transcribe 2 Nano (GGUF via `transcribe.cpp` + JNI) — English & Greek, on-device.
- **TTS:** Supertonic 3 (ONNX Runtime, CPU, on-device) — 10 voices (`F1–F5`, `M1–M5`), **F2 default**.
- **On-device LLM:** embedded **llama.cpp** (JNI; ARMv8.2 dotprod/FP16 on Android). Ships with a model picker and prefers **Krikri 8B Instruct (Q3_K_M)** on desktop for best Greek quality (benchmarked 12/13; raw-JSON tool-call fallback included), with **Gemma 4 E2B/E4B** and **Qwen3.5-2B** also supported — no Ollama/server/network. KV-cache prefix reuse, compact tool prompt, configurable context window (default 8K, up to 32K).
- **Agent:** Pi-inspired tool-calling loop with live progress timeline, configurable spoken progress (`Silent` / `Brief` / `Detailed`), and Android notifications for long turns. Tools: `get_datetime`, Android `get_location` (with injected device location context), **`get_weather`** (Open-Meteo, keyless), long-term memory (`remember` / `recall` / `forget`), **`web_search`** (DuckDuckGo when reachable plus keyless Wikipedia/Google News/DDG Instant Answer fallback; optional Brave/SearXNG) and **`web_fetch`** page reader. Every user turn carries current local date/time context, and the default prompt prefers web search/browser for recent/current/time-sensitive info. Configurable max tool steps (default 20, max 50) and conversation history (default 64 messages); recent transcripts and agent context persist across restarts (`session.json`). In-app import is available for STT/LLM GGUFs and Supertonic 3 TTS folders (desktop path or Android copy into app storage).
- **Hands-free wake word:** local continuous VAD + Cohere STT matcher for **«Έλα Αθηνά»**, with one-breath commands or an 8-second follow-up window, automatic pause during recording/thinking/speech, and selectable multiple on-device GGUF models. Desktop verified; Android microphone foreground-service implementation included (device QA pending).
- **Model profiles:** On-device, Ollama, LM Studio, llama.cpp server, OpenAI, OpenRouter, DeepSeek, OpenCode Zen (OpenAI-compatible HTTP with API key + tool calling).
- **Reusable libraries:** `athina/libs/speech-core`, `speech-stt`, `speech-tts`, `llm`, `llm-llamacpp`, `speech-agent`; plus a JVM CLI (`tools/speech-cli`) and IVR reference pipeline (`tools/ivr-demo`: WAV / 8 kHz G.711 μ-law → VAD → STT → agent → TTS → WAV + μ-law).
- **Tests:** 68 desktop tests pass (48 library + 20 shared app logic tests, including streaming VAD, wake-word matching, language-aware tool contexts, tool-call loop guards + restated Greek/English final-answer directives, session/settings persistence, web search/fetch parsing and security checks, English/Greek weather formatting, Krikri tool-call fallback + loop, location context and tool loop).

## Quick start

Models, evaluation audio, and the third-party `transcribe.cpp` checkout are **not committed** to this repository (see below).

```bash
# 1. Clone the pinned transcribe.cpp source used by the Cohere STT JNI wrapper
bash scripts/setup-transcribe.sh

# 2. Put the model files where Athina expects them (see "Models" below)

# Linux desktop (script finds JDK/models; add --detach to run in background)
./run-desktop.sh

# Android debug APK (package com.tkleisas.athina, arm64-v8a)
cd athina
./gradlew :androidApp:assembleDebug
adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk
```

Android requires the Android SDK, NDK `27.2.12479018`, CMake `3.22.1`, and a JDK 21 `JAVA_HOME`; native builds run automatically when outputs are missing. For the tablet installation flow and model push commands, see [`athina/README.md`](athina/README.md#android-installation).

## Models (not included in this repository)

Download the weights from their upstream sources and keep them in the paths below (all are gitignored). Model licenses/terms are separate from this repository's code license — see [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).

| Model | Expected local path | License / source |
|---|---|---|
| Cohere Transcribe 2 Nano (STT) | `models/cohere-nano/cohere-nano-Q8_0.gguf` (Q4_K_M also works) | Apache-2.0; `handy-computer/cohere-transcribe-2.0-nano-gguf` (upstream model: `CohereLabs/cohere-transcribe-2.0-nano`) |
| Supertonic 3 (desktop TTS, fp32) | `models/tts/supertonic-3/` (`onnx/*.onnx`, `tts.json`, `unicode_indexer.json`, `voice_styles/*.json`) | Weights OpenRAIL-M, runtime MIT; `supertone-oss-archive/supertonic-3` |
| Supertonic 3 (Android TTS, int8) | `models/tts/supertonic-3-int8/` (flat `*.int8.onnx` + metadata + 10 voice JSONs) | OpenRAIL-M weights, MIT runtime/export; `sherpa-onnx-supertonic-3-tts-int8-2026-05-11` |
| Qwen3.5-2B (on-device LLM) | `models/llm/Qwen3.5-2B-Q4_K_M.gguf` | Apache-2.0; `unsloth/Qwen3.5-2B-GGUF` |
| Krikri 8B Instruct (optional Greek LLM) | `models/llm/llama-krikri-8b-instruct-q3_k_m.gguf` (or `q4_k_m.gguf`) | Llama 3.1 Community License; `ilsp/Llama-Krikri-8B-Instruct-GGUF` |
| Gemma 4 E2B/E4B QAT (optional) | `models/llm/gemma-4-E2B-it-qat-UD-Q4_K_XL.gguf` / `...E4B...` | Apache-2.0; `unsloth/gemma-4-E2B-it-qat-GGUF` / `unsloth/gemma-4-E4B-it-qat-GGUF` |

The evaluation clips (`audio/`), voice audition clips (`voice-audition/`), `engines/` checkouts, `build-transcribe/`, `.venv/`, and `tokenizer/` are also gitignored and not committed. The research scripts and report remain in the repo for reproducibility; the FLEURS clips are available from their upstream dataset.

## Repository layout

| Path | Contents |
|---|---|
| `athina/` | Athina voice agent: Kotlin / Compose Multiplatform desktop + Android apps, reusable speech/agent libraries, JNI wrappers, vendored llama.cpp (`athina/third_party/llama.cpp`, MIT), `tools/speech-cli`, `tools/ivr-demo` |
| `research/report.md` | STT research report (timeline, accuracy tables, PC/phone matrix, local test, recommendations, sources) |
| `research/data/` | Saved model cards / TSV manifests used for analysis |
| `results/` | Local prediction JSONL files and logs from the research evaluation |
| `run-desktop.sh` | One-command launcher for the Linux desktop app (`./run-desktop.sh`, or `--detach`) |
| `scripts/` | `setup-transcribe.sh` and research scripts (`pdl.py`, `score_eval.py`, `run_parakeet_greek.py`) |
| `athina/tools/model-bench/` | Local GGUF Greek/English voice-assistant benchmark (13 chat/tool cases incl. web tools, latency, JSON report) |
| `examples/` | ONNX inference example |
| `LICENSE`, `NOTICE` | Apache-2.0 license for original code/docs and attribution notice |
| `THIRD_PARTY_NOTICES.md` | Third-party software, model, and data license notes |

## Research summary

- **Best overall on PC + phone:** Cohere Transcribe 2 Nano (Apache-2.0, 450M): FLEURS Greek 7.38–8.07%, English 3.95–4.05%; 335 MB Q4 / 528 MB Q8 GGUF; 14.8× real time on this laptop's CPU.
- **Phone-first runtime:** QVAC TranscribePsy2-0.6B (Apache-2.0, 627M): official GGUF + `qvac-fabric-speech.cpp` for Android/iOS, 411–715 MiB; Greek per-language WER not published yet.
- **Greek-specialist community models:** Petrouil Parakeet Greek balanced (CC BY 4.0; published FP32 Greek FLEURS 12.11%, English LibriSpeech clean 9.05%; its 640 MiB INT8 export scored 18.83% Greek / 32.99% English in our local check, so use FP16/FP32 if you try it) and Petrouil Cohere Nano Greek Enhanced (Apache-2.0; Greek FLEURS 7.56%, English LibriSpeech clean 2.37%).
- **Best PC-only accuracy:** Cohere Transcribe 2 (2B): Greek FLEURS 4.05–5.32%, English 2.98–3.27%, 2.35 GB Q8.

### Reproduce the Cohere Nano local test

Prerequisites: models in `models/`, FLEURS evaluation clips/manifests in `audio/eval_clean/`, and a local `transcribe.cpp` build (`engines/transcribe.cpp` via `scripts/setup-transcribe.sh`). See `research/report.md` for dataset details.

```bash
# Greek (30 FLEURS test clips, 347 s)
build-transcribe/bin/transcribe-cli -q \
  -m models/cohere-nano/cohere-nano-Q8_0.gguf \
  -l el --timestamps none --threads 8 --batch-size 1 \
  --batch audio/eval_clean/el.list --batch-jsonl > results/cohere_nano_clean_el.jsonl

.venv/bin/python scripts/score_eval.py \
  audio/eval_clean/el_manifest.json results/cohere_nano_clean_el.jsonl

# English (17 FLEURS test clips, 164.5 s)
build-transcribe/bin/transcribe-cli -q \
  -m models/cohere-nano/cohere-nano-Q8_0.gguf \
  -l en --timestamps none --threads 8 --batch-size 1 \
  --batch audio/eval_clean/en.list --batch-jsonl > results/cohere_nano_clean_en.jsonl

.venv/bin/python scripts/score_eval.py \
  audio/eval_clean/en_manifest.json results/cohere_nano_clean_en.jsonl
```

### Reproduce the Parakeet Greek local test

```bash
.venv/bin/python scripts/run_parakeet_greek.py audio/eval_clean/el_manifest.json results/parakeet_greek_el.jsonl
.venv/bin/python scripts/score_eval.py audio/eval_clean/el_manifest.json results/parakeet_greek_el.jsonl

.venv/bin/python scripts/run_parakeet_greek.py audio/eval_clean/en_manifest.json results/parakeet_greek_en.jsonl
.venv/bin/python scripts/score_eval.py audio/eval_clean/en_manifest.json results/parakeet_greek_en.jsonl
```

## License

Original code and documentation in this repository are licensed under the **Apache License, Version 2.0** — see [`LICENSE`](LICENSE) and [`NOTICE`](NOTICE). Third-party components retain their own licenses; see [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md). Model weights, evaluation audio, and third-party engine checkouts are not included and remain subject to their own licenses and terms.
