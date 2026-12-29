# Third-party notices

Athina's original source code and documentation are licensed under the Apache License,
Version 2.0 (see `LICENSE` and `NOTICE`). This file lists third-party components that
are included in, built by, or required to run the project. Each component remains under
its own license. Nothing here changes the terms of those licenses.

## Vendored or build-time source

| Component | License | Where / notes |
|---|---|---|
| **llama.cpp** (ggml-org, commit `28c8a81`, Dec 2026) | MIT | Vendored in `athina/third_party/llama.cpp`; license copy at `athina/third_party/llama.cpp/LICENSE` |
| **transcribe.cpp** (handy-computer, release 0.6.0, commit `fcdf11ce393741db1bf7a84c9d3b6d74c6684866`) | MIT | Not vendored; fetched to `engines/transcribe.cpp` by `scripts/setup-transcribe.sh`; upstream: https://github.com/handy-computer/transcribe.cpp |

## Runtime and build dependencies (resolved by Gradle / system)

| Component | License | Notes |
|---|---|---|
| **Kotlin** and **kotlinx.coroutines**, **kotlinx.serialization** | Apache-2.0 | Kotlin Multiplatform / JVM / Android |
| **Compose Multiplatform** and **Jetpack Compose / Material 3** | Apache-2.0 | Desktop and Android UI |
| **AndroidX** (`core-ktx`, `activity-compose`) and Android Gradle Plugin | Apache-2.0 | Android app |
| **ONNX Runtime** (`onnxruntime` Java/Android) | MIT | Supertonic 3 TTS inference; upstream: https://github.com/microsoft/onnxruntime |
| **Gradle** (wrapper) | Apache-2.0 | Build tooling |

## Speech engines and model weights (not committed)

Model weights are not included in this repository. Download them from their upstream
sources and follow each model's own license/terms.

| Model / asset | License / terms | Notes |
|---|---|---|
| **Cohere Transcribe 2 Nano** (CohereLabs) | Apache-2.0 (model card `research/data/cohere_nano_README.md`) | Upstream: https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano ; GGUF conversion used here: `handy-computer/cohere-transcribe-2.0-nano-gguf` |
| **Supertonic 3** (weights) | OpenRAIL-M (use restrictions apply) | Upstream archive `supertone-oss-archive/supertonic-3`; int8 export from `sherpa-onnx-supertonic-3-tts-int8-2026-05-11` |
| **Supertonic runtime / sherpa-onnx int8 export** | MIT | See `LICENSE.sherpa-runtime` in the upstream int8 distribution (not committed) |
| **Qwen3.5-2B** (GGUF) | Apache-2.0 | Upstream: `unsloth/Qwen3.5-2B-GGUF`; supported by the embedded llama.cpp on-device profile |
| **Krikri 8B Instruct** (GGUF, ILSP) | Llama 3.1 Community License | Upstream: `ilsp/Llama-Krikri-8B-Instruct-GGUF`; optional Greek on-device model (not included) |
| **Gemma 4 E2B / E4B** (GGUF QAT, Google) | Apache-2.0 | Upstream: `unsloth/gemma-4-E2B-it-qat-GGUF`, `unsloth/gemma-4-E4B-it-qat-GGUF`; optional on-device models (not included) |

## Research data and reference material

- **FLEURS** evaluation clips and transcripts referenced by the research scripts/report are
  distributed by Google under **CC BY 4.0**; the audio clips (`audio/`) are not committed.
- Saved model cards under `research/data/*_README.md` are copies of upstream model
  documentation kept for research/reference and remain subject to their original terms.
- `research/data/fleurs_*.tsv` contain FLEURS transcript/manifest data used for evaluation.
- Weather data/forecast in `get_weather` uses **Open-Meteo** (https://open-meteo.com); data is CC BY 4.0 and the free API tier has non-commercial usage terms — review Open-Meteo terms for commercial deployments.
- Web search uses public DuckDuckGo HTML/Lite and Instant Answer endpoints, Wikipedia API, and Google News RSS when no Brave Search / SearXNG provider is configured; respect their terms and rate limits.
- Scripts under `examples/` and `scripts/` reference third-party Python packages
  (e.g. `transformers`, `onnx-asr`, `sentencepiece`, `jiwer`) installed in a local `.venv`,
  which is not committed; each package keeps its own license.
