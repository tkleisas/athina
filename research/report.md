# Open-source local speech-to-text for English + Greek
### Releases from 1 September to 17 December 2026, screened for PC and phone use

*Research date: 17 December 2026. Scope: open-weight ASR models published or materially updated between 1 Sep and 17 Dec 2026 that support both English (`en`) and Greek (`el`), with an emphasis on fully local PC and phone deployment.*

---

## 1. Bottom line

1. **Best overall English + Greek model that is genuinely practical on both PC and phone: Cohere Transcribe 2 Nano** (released 7 Dec 2026, 450M, Apache-2.0).
   - Full FLEURS Greek WER: **7.38%** (Cohere's run) / **8.07%** (independent transcribe.cpp Q8_0 run); English FLEURS: **3.95% / 4.05%**.
   - Only 335 MB at Q4_K_M and 528 MB at Q8_0 in GGUF; runs at useful speed on a laptop CPU (our local test: 30 Greek clips / 5.8 min in 23.4 s, ~14.8x real time, on an 8-thread Ryzen 5 7535HS).
   - Phone path: already used on-device for iOS/iPadOS in OpenCaptions (Nano); Cohere's model card also lists Core ML via FluidAudio. ONNX/GGUF builds exist for CPU and mobile packaging, though Android integration is still DIY.
   - Weak spots: no native streaming; weaker than the 2B model on mid-sentence Greek/English code-switching (14.91% vs 7.05% on SwitchLingua).

2. **Most phone-first official runtime: QVAC TranscribePsy2-0.6B** (released 10 Dec 2026, 627M, Apache-2.0).
   - Shipped as GGUF (411 / 492 / 715 MiB for Q4/Q5/Q8) for `qvac-fabric-speech.cpp`, with official Android/iOS/Linux/macOS support.
   - Vendor demo: a 5-year-old iPhone 13 transcribed a 17-minute audiobook in 42 s (24x real time) using the Q8 file on the GPU.
   - Strong English (5.28% on the Open ASR Leaderboard English track), 25 European languages including Greek — **but per-language Greek WER has not been published yet**. Treat Greek quality as unverified until benchmarked.
   - Batch/utterance transcription only, not streaming.

3. **Best fully open bilingual Greek specialist (community release): Petrouil Parakeet TDT 0.6B v3 — Greek (balanced)** (9 Dec 2026, CC-BY-4.0).
   - Published FP32 results: Greek FLEURS **12.11%**, Common Voice 17 Greek 8.11%, VoxForge 12.25%; English LibriSpeech test-clean 9.05%, test-other 12.11% (base Parakeet: ~2.1% / 3.8%).
   - **Important hands-on caveat:** the ONNX INT8 bundle (640 MiB) scored much worse on our local subset — **18.83% Greek and 32.99% English** — versus 12.11% / 9.05% published for FP32. Use the FP16 (1.25 GiB) or FP32 (2.43 GiB) export, or benchmark INT8 on your own audio before shipping. Mobile/NPU export was not validated by the author, though a community iOS-compatible MatMul-only INT8 export exists.

4. **Best Greek-enhanced Cohere variant (community, PC-focused): Petrouil Cohere Transcribe 2.0 Nano — Greek Enhanced** (11–17 Dec 2026, Apache-2.0).
   - FLEURS Greek 7.56%, LibriSpeech clean 2.37%, test-other 4.41%; four-family Greek macro improved from 9.29% to 8.44% over base Nano.
   - Standard Transformers checkpoint ~873 MiB; CPU ONNX INT4 bundle ~465 MiB (costs ~0.44 pp Greek macro WER, no word timestamps).
   - No NPU/phone artifact is distributed; this is the best choice for a Greek-leaning **PC** deployment.

5. **Best accuracy if the PC has a GPU and the phone is out of scope: Cohere Transcribe 2 (2B)** (7 Dec 2026, Apache-2.0).
   - Greek FLEURS 4.05% (Cohere) / 5.32% (transcribe.cpp Q8_0); English FLEURS 2.98% / 3.27%; Open ASR Leaderboard English 4.97% (9 sets).
   - Q8_0 GGUF is 2.35 GB and runs 3–4x slower than Nano; not a phone model. Best pick for Greek–English code-switching.

6. **Do not pick these for Greek even though their English is strong:** Fluid Speech Pro (Greek FLEURS 17.10%), Rumble-2-Flash (10.86–14.1% Greek), Parakeet Ultra (21–32% Greek), Orukeet (~33% Greek), NVIDIA Nemotron 3.5 Transcribe (26–29% Greek and 30B GPU-only). Phonon-2.5 (156 MB) is an impressive ultra-light PC CPU model with a community iPhone Core ML build (Nov 30), but its Greek WER is 20.83%.

---

## 2. Release timeline: 1 Sep – 17 Dec 2026

| Date | Release | Size / license | English + Greek? | PC / phone | Why it matters |
|---|---|---|---|---|---|
| 9–11 Sep | **Orukeet** (Oruk AI) | 627M, CC BY-SA 4.0 | 25 EU languages incl. Greek | PC: NeMo, ONNX INT8, native Q8/Metal; phone: no packaged path | Parakeet v3 retune with Gabor filters. English good, Greek still ~33% FLEURS. |
| 22 Sep | **Moondream Parakeet Redux** | 0.6B ternary, 178 MB, CC BY 4.0 | 25 EU languages incl. Greek | PC CPU/Mac via Photon; iPhone: Core ML via FluidAudio (~220 MB, iOS 18+) | Extremely small/fast CPU model, but Greek 33.25% FLEURS. |
| 22 Sep | **Moondream Parakeet Ultra** | 627M, CC BY 4.0 | 25 EU languages incl. Greek | PC via Photon / transcribe.cpp; iPhone Core ML (built into Whisper Notes), Android LiteRT community | Better English and speed; Greek still weak (20.96% on Whisper Notes FLEURS subset; 31.69–33.12% in other harnesses). |
| 11 Oct | **myned-ai/parakeet-tdt-0.6b-v3-greek** | 627M, CC BY 4.0 | Greek-focused; destroys English (75.75% LibriSpeech clean) | PC ONNX/NeMo | Precursor to Petrouil's bilingual fix. Greek FLEURS 11.64%, Common Voice Greek 7.67%. |
| 14 Oct | **QVAC TranscribePsy-250M** (first generation) | 254M, Apache 2.0 | 25 EU languages (full EU); on-device `-EU-sub` only 8 languages (no Greek) | PC/phone GGUF/Core ML for `-EU-sub` only at launch | Precursor; superseded by TranscribePsy2-0.6B for on-device Greek. |
| 22–28 Oct (Core ML 30 Nov) | **Phonon-2.5** (Fermion Research) | 156 MB 1.58-bit, CC BY 4.0 | 25 EU languages incl. Greek | PC CPU (Mac/Linux/Windows x86-64/Arm), MLX; iPhone: community Core ML via FluidAudio (`ferdinandl007/phonon-2.5-ane-coreml`, ~358 MB, iOS 18+, ANE 124–126x RT); no Android runtime | Amazing size/speed (143x RT on 8 Zen 5 cores), English 5.06% OASL (7 sets); Greek 20.83% is too high for Greek-first use. |
| 28 Oct | **NVIDIA Nemotron 3.5 Transcribe 30B-A4B** | 34B total / ~4.3B active, OpenMDW 1.1 | 40 languages incl. Greek | GPU server only | Strong English (3.13% FLEURS), but Greek 26.36% in Cohere's comparison, and a public bug report measured ~29% WER on an 8-clip Greek sample due to dropped final sigma (ς). Not a PC/phone option. |
| 30 Oct / Nov | **Fluid Speech Pro** (FluidVoice Labs) | 627M, CC BY 4.0 | 25 EU languages incl. Greek | PC: ONNX (801 MB int8), GGUF, MLX, Core ML; Android: published LiteRT runner by litert-community (4.3–7.6 GB peak RAM); Apple: Core ML via FluidAudio | Excellent English (6.06% OASL 9-set; best open under 1B at launch), but Greek FLEURS 17.10% — not enough for Greek-first dictation. |
| 18 Nov (weights 14 Oct) | **Reson8 Rumble-2-Flash** | 509M, Apache 2.0 | 45 languages incl. Greek | PC: Transformers/vLLM, community GGUF; Android: community LiteRT-LM bundle (596 MB) | English 6.60% OASL; Greek 10.86% (Cohere harness) / 14.1% (200-clip FLEURS run). Phone runs exist but are community/experimental and non-English unvalidated. |
| 27 Nov | **GigaAM-v4 + Multilingual-v2** (Sber) | ~0.3B, MIT | **No Greek** (21 languages: RU, EN, CIS, DE/FR/ES/IT/NL/PL/PT/RO) | PC ONNX/streaming | Excluded — no Greek. |
| 7 Dec | **Cohere Transcribe 2 (2B) + Transcribe 2 Nano (450M)** | 2.1B / 456M, Apache 2.0 | 14 languages incl. Greek & English | PC: Transformers, vLLM, GGUF (transcribe.cpp: Q4 335 MB / Q8 528 MB for Nano); phone: OpenCaptions iOS (on-device), Core ML/ONNX conversions (FluidAudio listed by Cohere), GGUF | Best Greek accuracy in the window; Nano is the best quality-per-byte PC/phone option. |
| 9 Dec | **Petrouil/parakeet-tdt-0.6b-v3-greek** (community) | 627M, CC BY 4.0 | Greek + English (balanced, Greek-first optional checkpoints) | PC ONNX INT8/FP16/FP32, NeMo; mobile not vendor-validated | Makes Parakeet viable for Greek: FLEURS 12.11%, VoxForge 12.25%, CV17 8.11%; English clean 9.05%. |
| 9–11 Dec | **TheWhisper Large V3 Turbo update** (TheStage AI) | 809M, CC BY 4.0 | 39 languages incl. Greek | PC; iOS/macOS Apple SDK, Android SDK (TheStage token) | Not a new model (weights from 2025) but new benchmark/engine update: FLEURS Greek 9.69%, English 3.57%; ~400 MB compressed, 16.7x RT on M2 Max ANE (short utterance). |
| 10 Dec | **QVAC TranscribePsy2-0.6B** | 627M, Apache 2.0 | 25 EU languages incl. Greek | PC + phone: GGUF 411/492/715 MiB via qvac-fabric-speech.cpp (Android/iOS/macOS/Linux) | Phone-first design; 24x RT on iPhone 13; English 5.28–5.46% OASL; Greek per-language WER not yet published. |
| 11 Dec (v1.1: 17 Dec) | **Petrouil/cohere-transcribe-2.0-nano-greek** (community) | 456M, Apache 2.0 | 14 languages, Greek-enhanced | PC: Transformers, ONNX INT4 CPU; **no NPU/phone artifact** | Greek macro 9.29% -> 8.44%; FLEURS Greek 7.56%, LibriSpeech clean 2.37%; ONNX INT4 465 MiB. |

*Outside the window but worth knowing:* **Sophea Canary ASR** (June 2026, CC BY 4.0, 1B) is a Greek/English-specialised Canary fine-tune with MLX weights, but it predates the requested window and is not phone-sized. **Qwen3-ASR 0.6B/1.7B** (Jan 2026) is a strong general multilingual family, but its Greek FLEURS WER is poor (49.12% / 26.95%), so it is not recommended here.

---

## 3. Accuracy comparison for English and Greek

Figures come from different harnesses. Do not compare a vendor's best number directly with another vendor's number on a different normalizer; the "same-harness" columns are the fairest.

### 3.1 Same-harness FLEURS Greek + English (WER %, lower is better)

**A. transcribe.cpp full-FLEURS Q8_0 run** (Whisper BasicTextNormalizer; single C++ engine, same decoding settings):

| Model | FLEURS Greek | FLEURS English |
|---|---:|---:|
| Cohere Transcribe 2 (2B), Q8_0 | **5.32** | **3.27** |
| Cohere Transcribe 2 Nano, Q8_0 | **8.07** | 4.05 |
| Parakeet Ultra, Q8_0 | 32.25 | 4.26 |
| Orukeet, Q8_0 | 33.12 | 4.43 |
| Qwen3-ASR 0.6B, Q8_0 (outside window) | 49.12 | 4.23 |
| Whisper large-v3-turbo, Q8_0 (baseline, 2024) | 13.26 | 4.38 |

**B. Cohere Transcribe 2 model card, FLEURS 14-language run** (Cohere's own normalizer; 2B and Nano columns are the headline rows):

| Model | FLEURS Greek | FLEURS English |
|---|---:|---:|
| Cohere Transcribe 2 | **4.05** | **2.98** |
| Cohere Transcribe 2 Nano | **7.38** | 3.95 |
| TheWhisper Large V3 Turbo (Dec update) | 9.48 | 4.05 |
| Rumble-2-Flash | 10.86 | 4.67 |
| Nemotron 3.5 Transcribe 30B | 26.36 | 3.13 |
| Parakeet Ultra | 31.69 | 4.18 |
| Parakeet TDT 0.6B v3 | 34.76 | 4.84 |

**C. Independent / vendor numbers for the new Greek-capable community and on-device models** (each has its own harness — read the notes):

| Model | Greek WER | English WER | Notes |
|---|---:|---:|---|
| Petrouil Cohere Nano Greek Enhanced | 7.56% FLEURS; 10.77% CV17; 9.99% VoxForge; 5.43% STOMA | LibriSpeech clean 2.37%, other 4.41% | Conventional scoring, author's run; 4-family Greek macro 8.44% vs 9.29% base Nano. |
| Petrouil Parakeet Greek (balanced) | 12.11% FLEURS; 8.11% CV17; 12.25% VoxForge | LibriSpeech clean 9.05%, other 12.11% | Published FP32. Local INT8 ONNX check was far worse (18.83% Greek / 32.99% English; section 5). Greek-optimised variant: VoxForge 11.94% but English 36.90%; English-first variant: clean 6.69%, VoxForge 13.21%. |
| myned-ai Parakeet Greek | 11.64% FLEURS; 7.67% CV17; 13.61% VoxForge | LibriSpeech clean 75.75% | Greek-only effectively; do not use as a bilingual model. |
| Rumble-2-Flash | 14.1% on 200-clip FLEURS Greek (Cypriot author) / 10.86% (Cohere harness) | 4.67% FLEURS (Cohere harness) | English OASL average 6.60% (9 sets). |
| Fluid Speech Pro | 17.10% FLEURS | OASL 7 public sets 5.43%; 9 sets 6.06% | FLEURS table published for 24 non-English languages only. |
| Phonon-2.5 | 20.83% FLEURS | 6.58% FLEURS; OASL 7 sets 5.06% | Same scoring code/normalizer across its comparison table. |
| Parakeet Ultra | 20.96% (Whisper Notes FLEURS subset); 31.69–32.25% in other runs | ~4.2–4.3% FLEURS | Harness differences on Greek are large; either way Greek is far behind Cohere Nano. |
| TranscribePsy2-0.6B | **Not published per language** | 5.28% OASL average (7 English sets, vendor); 5.46% (NeMo beam 4) | 25-language model; Greek supported but must be benchmarked locally. |

### 3.2 Other relevant English benchmarks (OASL average, lower is better)

| Model | English average | Notes |
|---|---:|---|
| Cohere Transcribe 2 | 4.97% | 9 sets (7 public + 2 private), vendor; 4.39% on 7 public sets |
| Cohere Transcribe 2 Nano | 5.77% | 9 sets; 5.22% on 7 public sets |
| TheWhisper Large V3 Turbo XL (Dec update) | 5.65% | 9 sets; leaderboard v1.18.2 |
| Fluid Speech Pro | 6.06% | 9 sets; 5.43% public 7 |
| Nemotron 3.5 Transcribe | ~5.5–6.1% | 9 sets, vendor/leaderboard |
| Rumble-2-Flash | 6.60% | 9 sets |
| Parakeet Ultra | 5.80% | 7 English sets, Moondream; Parakeet v3 was 6.26% |
| Phonon-2.5 | 5.06% | 7 public sets, Fermion's run |
| TranscribePsy2-0.6B | 5.28% | 7 English sets, vendor |
| Whisper large-v3-turbo | ~8.4–8.8% | baseline, pre-window |

---

## 4. PC vs phone deployment matrix

| Model | PC / laptop | iPhone | Android | Quantized footprint | Streaming? | License |
|---|---|---|---|---|---|---|
| **Cohere Transcribe 2 Nano** | Yes: Transformers, vLLM, transcribe.cpp GGUF (CPU/Metal/Vulkan/CUDA), ONNX, MLX | Yes: on-device in OpenCaptions iOS/iPadOS; Cohere lists Core ML via FluidAudio | Feasible: GGUF/transcribe.cpp or ONNX int4 (Whisperian export); no first-party Android app | 335 MB Q4_K_M / 528 MB Q8_0 GGUF; ~490 MB unpacked ONNX text-only | No native streaming | Apache 2.0 |
| **QVAC TranscribePsy2-0.6B** | Yes: GGUF via qvac-fabric-speech.cpp, NeMo, TensorRT (fast-gpu-asr) | Yes: qvac-fabric-speech.cpp (CPU/GPU); iPhone 13 24x RT | Yes: qvac-fabric-speech.cpp (CPU/GPU; Android is a first-class target) | 411 MB Q4 / 492 MB Q5 / 715 MB Q8 | No (complete utterances; chunk externally) | Apache 2.0 |
| **Petrouil Cohere Nano Greek Enhanced** | Yes: Transformers (FP32 compute, 873 MiB) or ONNX INT4 CPU (465 MiB) | Not distributed (no NPU/Core ML artifact) | Not distributed; ONNX could be ported | 873 MiB / 465 MiB | No native streaming | Apache 2.0 |
| **Petrouil Parakeet Greek (balanced)** | Yes: ONNX FP32 2.43 GiB / FP16 1.25 GiB / INT8 640 MiB; NeMo 2.4 GB. Our local INT8 test: 18.83% Greek, 32.99% English — prefer FP16/FP32 for quality | Community MatMul-only INT8 export tested on iOS ONNX Runtime (880+73 MB), no packaged app | Possible via ONNX Runtime; not vendor-validated | 640 MiB INT8 (degraded) / 1.25 GiB FP16 / 2.43 GiB FP32 | No | CC BY 4.0 |
| **Cohere Transcribe 2 (2B)** | Yes, GPU strongly preferred: Transformers, vLLM, transcribe.cpp | No | No | 2.35 GB Q8_0 | No native streaming | Apache 2.0 |
| **Fluid Speech Pro** | Yes: ONNX int8 801 MB, GGUF, MLX, Core ML, NeMo | Core ML package via FluidAudio (Mac-tested; iOS app exists) | Yes: litert-community Android LiteRT runner; Snapdragon S26 40x CPU / 117–180x NPU, Pixel 8a 12x CPU | CPU 1.95 GB (10/20/30 s encoders), NPU 1.44 GB; peak RAM **4.3–7.6 GB** on phones | No | CC BY 4.0 |
| **Rumble-2-Flash** | Yes: Transformers/vLLM (~1 GB BF16), community GGUF | LiteRT-LM Omni runtime is cross-platform; community bundle | Community LiteRT-LM bundle (596 MB): 5.8 s clip in 1.5 s on Snapdragon 8 Elite Gen 5 CPU; needs patched runner | 596 MB INT8 | LiteRT ASR session uses 5 s sliding windows (community wrapper) | Apache 2.0 |
| **Parakeet Ultra** | Yes: Photon, transcribe.cpp, ONNX/MLX | Yes: Core ML via FluidAudio; built into Whisper Notes (iPhone 12+/iOS 18) | Community LiteRT build (Oct 31) | 486 MB Q4 / 740 MB Q8 GGUF; 595 MB Core ML encoder | No | CC BY 4.0 |
| **Phonon-2.5** | Yes: CPU (Mac/Linux/Windows) and MLX; 143x RT on 8 Zen 5 cores | Community Core ML via FluidAudio (`ferdinandl007/phonon-2.5-ane-coreml`, iOS 18+, ~358 MB) | No | 156 MB CPU / ~358 MB Core ML | No | CC BY 4.0 |
| **TheWhisper Large V3 Turbo (update)** | Yes | Yes via TheStage Apple SDK (ANE); requires API token/engine download | Yes via TheStage Android SDK (Snapdragon QNN/GPU/CPU); requires API token | ~400 MB compressed engine | Yes (streaming API on Apple; Android via Voice Agent) | CC BY 4.0 (SDK terms separate) |

### Practical reading of the phone column
- **Turnkey-est open phone deployment:** TranscribePsy2 (official C++ engine for Android and iOS, tiny GGUF, phone-first benchmarks) and Fluid Speech Pro (published litert-community Android runner + Core ML package), plus Parakeet Ultra through FluidAudio/Whisper Notes if you use an existing app.
- **Best phone quality for Greek:** Cohere Nano, but expect integration work, especially on Android. On iPhone, OpenCaptions already ships Nano on-device, and Core ML/ONNX conversions exist.
- **Stay away from phone deployment for:** Cohere 2B, Nemotron 3.5 Transcribe, Orukeet (no phone path), and treat Parakeet Redux / Phonon-2.5 as iPhone-only community Core ML options with weak Greek (~21–33%).
- **Memory matters:** Fluid Speech Pro's phone runners peak at 4.3–7.6 GB (flagship phones only); TranscribePsy2's 0.6B GGUF is ~0.4–0.7 GB storage and was designed for older phones; Cohere Nano is 0.3–0.5 GB quantized.

---

## 5. Hands-on local check (this PC)

**Machine:** AMD Ryzen 5 7535HS (6 cores / 12 threads), 12 GB RAM, no NVIDIA GPU, Linux x86-64.

**What was built/run:**
- Built `handy-computer/transcribe.cpp` 0.6.0 (CPU, tinyBLAS) from source.
- Downloaded `handy-computer/cohere-transcribe-2.0-nano-gguf` `Q8_0` (527.8 MB).
- Evaluated on real FLEURS test audio converted to 16 kHz mono 16-bit PCM:
  - 30 Greek test clips (347 s total)
  - 17 English test clips (164.5 s total)
- Normalisation: NFKC, lowercase, strip accents/tonos, fold final sigma, remove punctuation, corpus-level WER.

**Results (Cohere Transcribe 2 Nano, Q8_0, CPU, 8 threads, explicit language hint):**

| Language | Clips | Audio | Corpus WER | Mean utterance WER | Standalone wall time | Throughput |
|---|---:|---:|---:|---:|---:|---:|
| Greek | 30 | 347.0 s | **6.88%** | 7.68% | 23.4 s | **14.8x real time** |
| English | 17 | 164.5 s | **5.41%** | 5.86% | 9.3 s | **17.7x real time** |

(8 CPU threads, `--batch-size 1`, `--timestamps none`. Running both languages concurrently on the same 6-core CPU raised wall time to 45.3 s and 29.2 s respectively.)

These are small subsets, so they are a sanity check, not a replacement for the full FLEURS numbers (official Cohere: 7.38% Greek / 3.95% English; transcribe.cpp full FLEURS: 8.07% / 4.05%). The local Greek result tracks the full-set numbers closely. The English subset happened to include a few harder clips (e.g. "one fifty" for "150", "Lion prize" for "Lion prides", "Dunlap/Broadside" capitalisation).

**Observation from the test:** the CLI's WAV loader expects 16-bit PCM; passing 32-bit float FLEURS WAVs directly produced truncated/empty transcripts. Always convert input to 16 kHz mono 16-bit PCM WAV (or resample/PCM-convert inside your app) before feeding C++ engines.

### Second local check: Petrouil Parakeet Greek balanced (ONNX INT8)

Same 30 Greek + 17 English clips, `onnx-asr` 0.13.0, ONNX Runtime CPU, 8 threads, `preprocessor_config={"use_numpy_preprocessors": True}`:

| Language | Clips | Audio | Corpus WER | Mean utterance WER | Wall time | Throughput | Peak RSS |
|---|---:|---:|---:|---:|---:|---:|---:|
| Greek | 30 | 347.0 s | **18.83%** | 17.69% | 29.6 s (26.7 s inference) | 13.0x real time | 1.40 GB |
| English | 17 | 164.5 s | **32.99%** | 31.73% | 17.9 s (14.9 s inference) | 11.0x real time | 1.42 GB |

This is much worse than the author's published FP32 numbers (Greek FLEURS 12.11%, LibriSpeech clean 9.05%) and worse than Cohere Nano on every axis except license flexibility. The English output was also all-caps and heavily misspelled (e.g. "THE NIGHT BETWEEN ON FIFTY AN TWO HUNDER COPPIES WERE MADE NOW KNOW AS THEN LAP RODSIDES"). Dynamic INT8 is the likely main culprit: the model card itself notes INT8 costs 5.1 points on English in its 100-utterance check, and our small subset suggests the damage can be much larger. **If you evaluate this model, download `onnx/fp16` (1.25 GiB) or `onnx/fp32` (2.43 GiB), not the INT8 bundle.** The published Greek-optimised and English-first checkpoints are also available if you need to trade one language for the other.

**Also prepared for reproducibility:** `audio/eval_clean/` manifests, `results/cohere_nano_clean_{el,en}.jsonl`, `results/parakeet_greek_{el,en}.jsonl`, `scripts/score_eval.py`, `scripts/run_parakeet_greek.py`, and `scripts/pdl.py` (parallel range downloader for the flaky link encountered during testing).

---

## 6. Recommendation for an English + Greek local app

### If quality on Greek is the priority
- **Phone:** Cohere Transcribe 2 Nano via Core ML (iPhone) / ONNX or GGUF (Android). Budget ~0.5 GB and do the platform packaging.
- **PC/laptop:** Cohere Transcribe 2 Nano (fast, 0.3–0.5 GB), or the community **Petrouil Cohere Nano Greek Enhanced** if you want a small Greek-specific accuracy bump and do not need phone/NPU support.
- **PC with GPU, offline batch, or heavy Greek–English code-switching:** Cohere Transcribe 2 (2B).

### If turnkey phone support and a tiny runtime matter more than maximum Greek accuracy
- **TranscribePsy2-0.6B** with `qvac-fabric-speech.cpp` (Android/iOS). Benchmark Greek on your own audio first; Greek per-language WER is not published.
- **Fallback for Greek on a phone with custom ONNX integration:** Petrouil Parakeet Greek balanced (CC BY 4.0; use the 1.25 GiB FP16 or 2.43 GiB FP32 export — the 640 MiB INT8 export tested poorly locally; published Greek FLEURS 12.11%, English 9.05%), if ~9% English WER is acceptable.

### Suggested architecture
1. Use **Silero VAD** to split speech into 5–25 s utterances (no native streaming in the winners; VAD also avoids silence hallucination).
2. Pass an **explicit language hint** (`el` or `en`) per utterance when known; run a small language-ID model only if you need automatic routing. Cohere's own guidance says auto mode is fine for clips >=4 s, but explicit hints help short clips.
3. Use **16 kHz mono 16-bit PCM** as the canonical audio format.
4. Start with **Cohere Nano** for quality; keep **TranscribePsy2** as the low-memory/mobile fallback if you need a single C++ runtime across Android and iOS without Core ML/ONNX work.
5. Evaluate on your own Greek recordings (Cypriot/regional accents, phone-line noise, code-switched terms) before committing; public benchmarks are clean read speech.

---

## 7. Sources

- Cohere Transcribe 2 announcement: https://docs.cohere.com/changelog/transcribe-2
- Cohere Transcribe 2 Nano model card: https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano
- Cohere Transcribe 2 technical report: https://arxiv.org/html/2612.19230v1
- QVAC TranscribePsy2 blog: https://qvac.tether.io/blog/on-device-speech-recognition-transcribepsy2
- QVAC TranscribePsy2 HF blog: https://huggingface.co/blog/qvac/transcribepsy2
- TranscribePsy2 GGUF card: https://huggingface.co/qvac/TranscribePsy2-0.6B-ggufs
- qvac-fabric-speech.cpp build/models docs: https://github.com/tetherto/qvac-fabric-speech.cpp/tree/master/engines/parakeet/docs
- Fluid Speech Pro: https://fluidvoice.com/fluid/blog/fluidspeech-pro and https://huggingface.co/FluidVoice-Labs/fluid-speech-pro
- Fluid Speech Pro ONNX: https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-onnx
- Fluid Speech Pro Core ML: https://huggingface.co/FluidVoice-Labs/fluid-speech-pro-coreml
- Fluid Speech Pro Android LiteRT: https://huggingface.co/litert-community/fluid-speech-pro
- Rumble-2-Flash blog: https://huggingface.co/blog/rumble-2-flash
- Rumble-2-Flash card: https://huggingface.co/Reson8/Rumble-2-Flash
- Rumble-2-Flash LiteRT-LM: https://huggingface.co/litert-community/Rumble-2-Flash-LiteRT
- Moondream Parakeet Redux/Ultra: https://moondream.ai/blog/introducing-parakeet-redux-and-ultra
- Parakeet Ultra card: https://huggingface.co/moondream/parakeet-ultra
- Parakeet Ultra Core ML: https://huggingface.co/FluidInference/parakeet-ultra-coreml
- Orukeet: https://oruk.ai/research/orukeet and https://huggingface.co/oruk/orukeet
- Phonon-2.5: https://fermionresearch.com/research/phonon-2-5 and https://huggingface.co/FermionResearch/Phonon-2.5
- Phonon-2.5 Core ML (community, FluidAudio/ANE): https://huggingface.co/ferdinandl007/phonon-2.5-ane-coreml
- FluidAudio Core ML SDK: https://github.com/FluidInference/FluidAudio
- Petrouil Cohere Nano Greek Enhanced: https://huggingface.co/Petrouil/cohere-transcribe-2.0-nano-greek
- Petrouil Parakeet Greek: https://huggingface.co/Petrouil/parakeet-tdt-0.6b-v3-greek
- myned-ai Parakeet Greek: https://huggingface.co/myned-ai/parakeet-tdt-0.6b-v3-greek
- taronogu iOS-compatible Parakeet Greek ONNX INT8: https://huggingface.co/taronogu/parakeet-tdt-0.6b-v3-greek-onnx-int8
- Whisperian Cohere Nano ONNX: https://huggingface.co/whisperian/cohere-transcribe-2.0-nano-onnx
- TheWhisper Large V3 Turbo: https://huggingface.co/TheStageAI/thewhisper-large-v3-turbo
- Nemotron 3.5 Transcribe: https://github.com/NVIDIA-NeMo/Nemotron/blob/main/docs/nemotron/transcribe35/README.md
- GigaAM-v4 / Multilingual-v2: https://giga.chat/blog/en/posts/giga-am-v4
- transcribe.cpp and per-model accuracy/benchmarks: https://github.com/handy-computer/transcribe.cpp/tree/main/docs/models
- Whisper Notes FLEURS comparison (Cohere Nano/2 vs Parakeet vs Whisper): https://whispernotes.app/whisper-models
- Whisper Notes Parakeet Ultra on iPhone/Mac: https://whispernotes.app/parakeet

*License note: this is a technical comparison, not legal advice. Check commercial-use terms for CC BY / CC BY-SA / OpenMDW and the vendor-stated intended-use language for TranscribePsy2 before shipping.*
