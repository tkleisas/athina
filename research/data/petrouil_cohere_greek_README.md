---
license: apache-2.0
language:
  - ar
  - de
  - el
  - en
  - es
  - fr
  - it
  - ja
  - ko
  - nl
  - pl
  - pt
  - vi
  - zh
base_model: CohereLabs/cohere-transcribe-2.0-nano
base_model_relation: finetune
library_name: transformers
pipeline_tag: automatic-speech-recognition
tags:
  - audio
  - speech-recognition
  - transcription
  - greek
  - multilingual
  - word-timestamps
  - onnx
  - int4
  - quantized
  - cpu
datasets:
  - aangelakis/STOMA
  - google/fleurs
  - mozilla-foundation/common_voice_17_0
  - openslr/librispeech_asr
metrics:
  - wer
  - cer
model-index:
  - name: Cohere Transcribe 2.0 Nano — Greek Enhanced
    results:
      - task:
          type: automatic-speech-recognition
          name: Automatic Speech Recognition
        dataset:
          type: stoma
          name: STOMA Greek test
          split: test
        metrics:
          - type: wer
            value: 5.43
            name: WER (conventional, 1,478 utterances; in-domain speakers)
      - task:
          type: automatic-speech-recognition
          name: Automatic Speech Recognition
        dataset:
          type: voxforge
          name: VoxForge Greek test
          split: test
        metrics:
          - type: wer
            value: 9.99
            name: WER (conventional, 674 utterances)
      - task:
          type: automatic-speech-recognition
          name: Automatic Speech Recognition
        dataset:
          type: mozilla-foundation/common_voice_17_0
          name: Common Voice 17 Greek
          split: test
        metrics:
          - type: wer
            value: 10.77
            name: WER (conventional, 1,701 utterances)
      - task:
          type: automatic-speech-recognition
          name: Automatic Speech Recognition
        dataset:
          type: google/fleurs
          name: FLEURS Greek
          split: test
        metrics:
          - type: wer
            value: 7.56
            name: WER (conventional, 650 utterances)
      - task:
          type: automatic-speech-recognition
          name: Automatic Speech Recognition
        dataset:
          type: openslr/librispeech_asr
          name: LibriSpeech test-clean
          split: test
        metrics:
          - type: wer
            value: 2.37
            name: WER test-clean (conventional, 2,620 utterances)
      - task:
          type: automatic-speech-recognition
          name: Automatic Speech Recognition
        dataset:
          type: openslr/librispeech_asr
          name: LibriSpeech test-other
          split: test
        metrics:
          - type: wer
            value: 4.41
            name: WER test-other (conventional, 2,939 utterances)
---

# Cohere Transcribe 2.0 Nano — Greek Enhanced

A Greek-enhanced adaptation of [Cohere Transcribe 2.0 Nano](https://huggingface.co/CohereLabs/cohere-transcribe-2.0-nano)
that keeps the original ~456M-parameter FastConformer encoder–decoder architecture, 14-language
inventory, automatic language selection and standard Transformers loading. It improves measured
Greek recognition while broadly retaining English and the other languages, and offers optional
GPU and CPU inference paths from the same model family.

**Version 1.1.0 — published 2026-12-17.** Model weights, ONNX INT4 graphs, tokenizers, processor
files and generation settings are byte-identical to v1.0.0. Version 1.1.0 adds verified benchmark
records/figures and toolkit **1.2.0** with bounded long-form processing and offline diagnostics;
see [CHANGELOG.md](CHANGELOG.md). The v1.0.0 files remain available under the `v1.0.0` revision tag.

**Research and technical documentation:** the companion
[PetrouilFan/cohere-nano-quantization-research](https://github.com/PetrouilFan/cohere-nano-quantization-research)
repository contains methodology, aggregate results, figures, the focused
[academic preprint](https://github.com/PetrouilFan/cohere-nano-quantization-research/releases/download/v1.1.1/cohere_nano_preprint.pdf)
(*Padding-Aware Audit of a Deterministic W8A8 Conformer Correction on an Embedded NPU*; public
preprint, not peer-reviewed), the comprehensive
[technical report](https://github.com/PetrouilFan/cohere-nano-quantization-research/blob/v1.1.1/paper/technical_report.pdf)
and the practitioner
[engineering article](https://github.com/PetrouilFan/cohere-nano-quantization-research/blob/v1.1.1/docs/ENGINEERING_ARTICLE.md).
The research repository is versioned independently; its current release is **v1.1.1**.

## What it does

The primary interface is the standard Transformers checkpoint in this repository root. It loads
without the optional toolkit and supports all 14 languages (`ar, de, el, en, es, fr, it, ja, ko,
nl, pl, pt, vi, zh`), clean/verbatim transcript modes, automatic language selection and word
timestamps (timestamps additionally require `torchaudio`).

The optional `cohere_nano_asr` 1.2.0 toolkit adds explicit backends, batch transcription,
contextual vocabulary, bounded long-form VAD segmentation, offline diagnostics and a CLI. The
three distributed options are **not three separately trained models**:

| option | what it is | storage / execution | complete download | device | word timestamps |
|---|---|---|---:|---|---|
| **Standard Transformers** (primary) | root checkpoint + tokenizer/processor | FP16 weight storage, **FP32 execution** | ~873 MiB (915,556,427 B) | CPU or GPU | yes |
| **FastDecoder** | optimized greedy decoder over the same weights | FP16 storage, FP32 execution; CUDA path | standard + ~2 MB toolkit | **CUDA only** | via standard path |
| **ONNX INT4** | self-contained quantized CPU bundle | 4-bit weight quantization on covered MatMul paths; remaining weights/activations floating point | ~465 MiB (487,807,044 B), 46.7% smaller | CPU | **no** |

FastDecoder is an inference optimization, not a separate checkpoint. ONNX INT4 is a quantized
representation with partial coverage, **not a uniformly 4-bit model**, and has a measured
accuracy cost and no alignment heads. No accelerator/NPU artifact or compiled context is
distributed. Explicit unavailable backend/device requests fail with a clear error; the toolkit
does not silently fall back unless a caller explicitly allows it and receives a warning.

## Why choose this model

- **Best accuracy or word timestamps:** use the standard Transformers checkpoint on CPU or GPU.
- **Faster GPU decoding with the same weights:** use FastDecoder via the toolkit on CUDA
  (validated configuration: `torch==2.9.1+cu126` on an NVIDIA GTX 1080 Ti; not every CUDA
  PyTorch wheel contains kernels for older GPUs such as sm_61). It requires CUDA; CPU requests
  fail clearly. Use the standard path when timestamps are needed.
- **Smaller CPU footprint and faster CPU inference:** use the self-contained `onnx/int4/`
  directory with ONNX Runtime on CPU. It has no word timestamps and costs about 0.44 pp Greek
  macro WER versus the standard checkpoint on the matched 450-clip cohort.
- **Batch, context terms, long-form, diagnostics or CLI:** install the optional toolkit from the
  published wheel below and point it at a **local** model directory. It never downloads model
  files or Hub IDs and is not published on PyPI.
- **Not distributed here:** NPU/accelerator inference, research W8A8/INT8 graphs, and the experimental
  Extended/All decoder profiles. No production-readiness or streaming claim is made.

## Measured recognition

Historical Greek macro WER and the matched 450-clip comparison use **different cohorts and
definitions** and must not be interchanged. Values are percent WER; macro is the unweighted mean
of Greek family WERs, pooled is total edits / reference words. Greek Enhanced improves the full
historical four-family Greek macro from 9.2901% to 8.4378%, while English LibriSpeech test-other
moves slightly in the other direction (4.2489% → 4.4056%, +0.16 pp). The 10,062-clip historical
cohort contains Greek and English recordings, not 10,062 Greek recordings.

| configuration | full historical Greek4 macro (10,062 clips / 19.04 h) | matched450 Greek3 macro (450 Greek clips) | word timestamps |
|---|---:|---:|---|
| Original Cohere Nano | 9.2901 | 10.4385 | yes |
| **Greek Enhanced — Standard** | **8.4378** | **9.3152** | yes |
| Greek Enhanced — FastDecoder | 8.4747 | 9.3152 | via standard path |
| Greek Enhanced — ONNX INT4 | 8.6268 | 9.7599 | no |
| Cohere Transcribe 2B (reference) | — | **6.0624** | yes |

The matched450 cohort is 150 clips each from VoxForge, Common Voice 17 and FLEURS Greek
(1.0524 h; STOMA excluded; three-family macro). The full historical cohort includes STOMA
(four-family macro); its no-STOMA Greek macro improves from 10.1088% to 9.4402%. Cohere 2B has
about 4.7× more parameters and remains the stronger recognizer; this release is a compact model
with practical deployment options, not a state-of-the-art claim.

![Matched 450-clip Greek recognition: public baselines and research variants](benchmarks/figures/fig01_matched450_greek_recognition.png)

*Figure 1. Matched 450-clip Greek recognition summary. Full per-set tables, definitions,
confidence intervals, timing protocols and cohort details are in [BENCHMARKS.md](BENCHMARKS.md).*

## Installation

Standard Transformers inference needs only the usual dependencies:

```bash
python -m pip install "transformers>=5.0" "torch>=2.2" soundfile
# Word timestamps additionally need torchaudio matching your PyTorch build.
```

The optional toolkit is distributed **only** in this repository (not on PyPI). Install the
published wheel directly from the immutable `v1.1.0` revision:

```bash
python -m pip install "https://huggingface.co/Petrouil/cohere-transcribe-2.0-nano-greek/resolve/v1.1.0/inference/dist/cohere_nano_asr-1.2.0-py3-none-any.whl"
```

For a hash-pinned wheel install, create a requirements file containing:

```text
cohere-nano-asr @ https://huggingface.co/Petrouil/cohere-transcribe-2.0-nano-greek/resolve/v1.1.0/inference/dist/cohere_nano_asr-1.2.0-py3-none-any.whl --hash=sha256:fa122f73cffbb4bace33a623695a0708e917951e51ffca97da5ee53b8d3df87d
```

then install it with `python -m pip install --no-deps --require-hashes -r <file>` after
installing the runtime dependencies (`numpy>=1.24`, `torch>=2.2`, `transformers>=5.0`,
`onnxruntime>=1.18`, `soundfile>=0.12`, `soxr>=0.3`, `tokenizers>=0.15`). Hash mode requires all
dependencies to be hashed too if you remove `--no-deps`. The wheel SHA-256 is also listed in
[SHA256SUMS](SHA256SUMS); a wheel rebuilt from the published sdist is byte-identical.

### Smallest working transcription example

```python
import torch
from transformers import AutoModelForSpeechSeq2Seq, AutoProcessor

repo = "Petrouil/cohere-transcribe-2.0-nano-greek"  # or a local checkout directory
processor = AutoProcessor.from_pretrained(repo)
model = AutoModelForSpeechSeq2Seq.from_pretrained(
    repo, dtype=torch.float32
).to("cuda" if torch.cuda.is_available() else "cpu").eval()

inputs = processor.apply_transcription_request(
    ["greek.wav"], language=["el"], transcript_mode="clean"
).to(model.device, dtype=torch.float32)
with torch.inference_mode():
    output = model.generate(**inputs, max_new_tokens=512, num_beams=1)
print(processor.decode(output, skip_special_tokens=True)[0])
```

Replace `greek.wav` with any local 16 kHz mono audio file, or a local model path for offline
loading. Use `language=["en"]` for English or `language=None` for automatic selection. For a
ready-made script, run:

```bash
python examples/standard_transcribe.py greek.wav \
  --model Petrouil/cohere-transcribe-2.0-nano-greek --language el
```

## Working examples with the toolkit

`NanoASR` accepts a **local directory**, not a Hub ID. Download the needed files first with
`hf download` / `snapshot_download`, or use a local repository checkout. The complete
download-selection commands and dependency notes are in [DEPLOYMENT.md](DEPLOYMENT.md).

### FastDecoder (CUDA)

```python
from cohere_nano_asr import NanoASR

with NanoASR("/path/to/cohere-standard", backend="fast", device="cuda",
             precision="float32") as asr:
    result = asr.transcribe("greek.wav", language="el", mode="clean")
    print(result.text, result.timings)
```

Requires a CUDA PyTorch build with kernels for your GPU. On CPU this raises an explicit error;
there is no silent CPU FastDecoder fallback. When timestamps are needed, use the standard
`torch` path (`timestamps=True`) or `processor.align_word_timestamps`.

### ONNX INT4 (CPU, self-contained)

```python
from cohere_nano_asr import NanoASR

with NanoASR("/path/to/cohere-int4/onnx/int4", backend="int4",
             device="cpu", threads=8) as asr:
    result = asr.transcribe("greek.wav", language="el", mode="clean")
    print(result.text, result.timings)
```

The `onnx/int4/` directory contains its own config, tokenizer, processor, encoder, cached decoder
and cache initializer, so it does not load `model.safetensors`. It does not provide word
timestamps.

### Batch, long-form and offline diagnostics

```python
from cohere_nano_asr import NanoASR, diagnose, version_info

with NanoASR("/path/to/cohere-standard", backend="torch", device="cpu") as asr:
    results = asr.transcribe_batch(["a.wav", "b.wav"], language="el", mode="clean")
    for item in results:
        print(item.text, item.timings)

    long_result = asr.transcribe(
        "meeting.wav", language="el", longform=True, vad="energy",
        on_segment=lambda segment: print(segment.start, segment.text),
    )
    print(long_result.text[:200])

print(diagnose("/path/to/cohere-int4/onnx/int4", verify=False)["available_backends"])
print(version_info())
```

`transcribe_batch` runs recordings sequentially on the validated batch-1 backends. Long-form
processing is bounded offline VAD segmentation with overlap-aware stitching and optional
cancellation/resume controls; it is **not** a native streaming decoder or low-latency partial
hypothesis mode. All loading is local/offline; missing variants are reported and never
downloaded.

### CLI and diagnostics

```bash
nano-asr transcribe greek.wav --model /path/to/cohere-standard --backend torch --device cpu --language el --format json
nano-asr transcribe greek.wav --model /path/to/cohere-int4/onnx/int4 --backend int4 --device cpu --threads 8 --language el --format text
nano-asr diagnostics --model /path/to/cohere-standard --verify --format json
nano-asr verify --model /path/to/cohere-int4/onnx/int4
nano-asr version --format json
nano-asr capabilities --model /path/to/cohere-standard
```

The full capability matrix, FastDecoder GPU caveats, context/long-form options, selective
downloads and troubleshooting are in [DEPLOYMENT.md](DEPLOYMENT.md).

## Precision and quantization notes

- **Standard checkpoint:** approximately 456M parameters, stored in FP16 and executed in FP32.
  It is **not a BF16-native checkpoint** and the FP16 storage conversion is not lossless, even
  though no WER change was measured on the 900-clip precision cohort. A ~912 MB weight file
  expands to roughly 1.8 GB of FP32 weights at runtime, plus activations.
- **FastDecoder:** optimized decoding implementation over the same FP16-stored/FP32-executed
  weights, validated on CUDA. It does not change model accuracy on the matched cohorts shown;
  it accelerates GPU decoding. Word timestamps use the standard path.
- **ONNX INT4:** complete self-contained set 487,807,044 bytes (~465 MiB), about 46.7% smaller
  than the ~873 MiB standard representation. Symmetric 4-bit `MatMulNBits` weight quantization
  covers the encoder, cached decoder and cache-initializer MatMul paths; activations,
  convolution weights, embeddings, normalization and other non-MatMul operators remain
  floating point. It is **not uniformly 4-bit**. On the matched 450-clip Greek cohort its WER is
  9.7599% versus 9.3152% for the standard checkpoint (pooled 9.0774% vs 8.7397%); on the full
  historical Greek4 macro it is 8.6268% vs 8.4378%. It is CPU-oriented and has no timestamps.
- **No W8A8/INT8 public variant:** research W8A8/INT8 graphs are excluded from this release
  because they were worse than INT4 on the matched cohort and substantially slower on desktop
  CPU. See [QUANTIZATION.md](QUANTIZATION.md) for the measured facts and exclusions.

## Limitations

- **Historical, reused evaluation data.** The historical sets were assembled in earlier
  evaluation work; the upstream Cohere training corpus is unpublished. Results are regression
  comparisons, not a blind external benchmark or leaderboard claim.
- **STOMA is in-domain.** Adaptation and STOMA test audio share speaker codes. The no-STOMA
  Greek macro is the cross-domain view (9.4402% combined historical).
- **Language-specific trade-off.** English LibriSpeech test-other regresses slightly (+0.16 pp
  on the full historical cohort); the repository does not claim English improvement. FLEURS
  multilingual retention is measured on 150 utterances per language, not guaranteed.
- **Small differences and protocol sensitivity.** Matched450 has 450 clips; intervals are
  reported in [BENCHMARKS.md](BENCHMARKS.md). Don't compare macro and pooled values as if they
  were the same metric or compare across different cohorts.
- **FastDecoder is CUDA-only.** It requires a CUDA-enabled PyTorch build with kernels for the
  target GPU. A default newer CUDA wheel may not support older GPUs such as the GTX 1080 Ti
  (validated with `torch==2.9.1+cu126`); unsupported configurations raise an explicit error.
- **INT4 has a penalty and no timestamps.** Its quantization coverage is partial, not uniformly
  4-bit, and word alignment heads are absent. Use the standard path if timestamps are required.
- **No native streaming.** Long-form audio uses bounded offline VAD segmentation with
  overlap-aware stitching. Constructed long-form diagnostics are not real meeting/field audio.
  Memory scales with output text and per-window work, not with a fixed low-memory guarantee.
- **No accelerator / NPU distribution.** No QNN/NPU compiled context or vendor runtime is
  distributed; explicit NPU/accelerator requests error rather than silently running on CPU.
- **Empty or variable outputs.** Genuine silence can produce an empty result, and occasional
  empty greedy outputs were observed in long multi-clip loops on the evaluation GPU; check
  empty results and retry or inspect audio. Automatic language selection can fail on short,
  noisy or code-switched speech; bilingual code-switching was not validated on human data.
- **Not production-certified.** No safety-critical, medical, legal, surveillance or guaranteed
  accuracy use is supported. See [LIMITATIONS.md](LIMITATIONS.md) for the full list.

## Documentation and citation

- [BENCHMARKS.md](BENCHMARKS.md) — cohorts, model identities, full tables, intervals and timing protocols
- [DEPLOYMENT.md](DEPLOYMENT.md) — standard Transformers, FastDecoder, INT4, toolkit, long-form and selective downloads
- [QUANTIZATION.md](QUANTIZATION.md) — FP16/BF16 storage, INT4 coverage and research exclusions
- [RESEARCH.md](RESEARCH.md) — adaptation context, negative results and exclusions
- [LIMITATIONS.md](LIMITATIONS.md) — intended use, data limits and failure modes
- [CHANGELOG.md](CHANGELOG.md) — release history
- [NOTICE](NOTICE), [LICENSE](LICENSE) — Apache-2.0 license and third-party attribution
- [CITATION.cff](CITATION.cff) — machine-readable citation metadata

If you use this model, cite **Fanioudakis, P. (2026), Cohere Transcribe 2.0 Nano — Greek Enhanced
(v1.1.0), https://huggingface.co/Petrouil/cohere-transcribe-2.0-nano-greek**, and the upstream
Cohere Transcribe 2 report. The optional toolkit is distributed with this repository under
Apache-2.0 (with the Silero VAD MIT notice in `inference/cohere_nano_asr/assets/`); no model
weights or toolkit package were published to PyPI. The companion research repository has its
own release v1.1.1 and is a public technical report/preprint, not a peer-reviewed publication.
