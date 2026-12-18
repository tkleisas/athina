---
language:
  - el
  - en
license: cc-by-4.0
library_name: nemo
pipeline_tag: automatic-speech-recognition
base_model: myned-ai/parakeet-tdt-0.6b-v3-greek
base_model_relation: finetune
tags:
  - automatic-speech-recognition
  - speech
  - parakeet
  - tdt
  - conformer
  - greek
  - english
  - bilingual
  - nemo
  - onnx
datasets:
  - mozilla-foundation/common_voice_17_0
  - google/fleurs
  - openslr/librispeech_asr
metrics:
  - wer
  - cer
model-index:
  - name: Parakeet TDT 0.6B v3 — Greek (balanced Greek–English)
    results:
      - task:
          type: automatic-speech-recognition
          name: Automatic Speech Recognition
        dataset:
          type: voxforge
          name: VoxForge Greek
          split: test
        metrics:
          - type: wer
            value: 12.25
            name: WER (conventional, 674 utterances, 22 unseen speakers)
      - task:
          type: automatic-speech-recognition
          name: Automatic Speech Recognition
        dataset:
          type: mozilla-foundation/common_voice_17_0
          name: Common Voice 17 Greek
          split: test
        metrics:
          - type: wer
            value: 8.11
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
            value: 12.11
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
            value: 9.05
            name: WER (conventional, 2,620 utterances)
      - task:
          type: automatic-speech-recognition
          name: Automatic Speech Recognition
        dataset:
          type: openslr/librispeech_asr
          name: LibriSpeech test-other
          split: test
        metrics:
          - type: wer
            value: 12.11
            name: WER (conventional, 2,939 utterances)
---

# Parakeet TDT 0.6B v3 — Greek

A bilingual Greek–English speech recogniser built by continuing [Myned AI's Greek fine-tune](https://huggingface.co/myned-ai/parakeet-tdt-0.6b-v3-greek) of [NVIDIA Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3).

It improves Greek recognition on speakers it has never heard, and it reverses most of the English
degradation that the original Greek fine-tune introduced — without changing the architecture, the
tokenizer or the decoding procedure.

## What this model is

NVIDIA's Parakeet TDT 0.6B v3 is a multilingual token-and-duration transducer (TDT): at each
encoder frame the network emits one token and one duration, and the duration advances the frame
pointer, which is what lets it skip blank audio instead of predicting a token for every frame. It
transcribes English well and Greek poorly. Myned AI then fine-tuned it on roughly 2,087 hours of Greek speech,
mostly podcasts with automatically generated transcripts, and in doing so raised Greek to a usable
level. That fine-tune also left the model close to unable to transcribe English: on LibriSpeech
test-clean it returns an empty transcript for 36% of utterances, and its corpus-level word error
rate — which counts those empty outputs as deletions — is 75.75%.

This release continues from Myned's checkpoint. Using a small amount of accurately transcribed
Greek speech, a larger pool of Greek speakers, and replay training on English, it delivers:

- better Greek on unseen speakers than the checkpoint it starts from;
- English recovered from 75.75% to 9.05% word error rate on LibriSpeech test-clean, with no empty
  transcripts;
- the same Parakeet TDT architecture, the same 8,225-token Greek-extended vocabulary, and the same
  greedy decoding, so existing NeMo and ONNX pipelines keep working;
- validated NeMo and ONNX Runtime artifacts, including FP16 and dynamic INT8 exports.

### Technical specification

| Property | Value |
|---|---|
| Architecture | Token-and-duration transducer (TDT): 24-layer Conformer encoder (d_model 1024, 8 attention heads, relative-position attention, convolution kernel 9, BatchNorm in the convolution modules) + 2-layer LSTM prediction network (640) + joint network (640, ReLU) |
| Parameters | 627.1 M in total: encoder 608.9 M, prediction network 11.8 M, joint network 6.3 M |
| Audio input | 16 kHz mono, any length; resampling required for other rates |
| Features | 128-bin log-mel spectrogram, 25 ms Hann window, 10 ms stride, n_fft 512, per-feature normalisation (no global mean/variance file needed) |
| Subsampling | 8× in the encoder (depthwise striding), so one encoder frame ≈ 80 ms |
| Vocabulary | 8,192 base SentencePiece pieces + 33 Greek pieces = 8,225 tokens; plus a blank row (id 8,225) = 8,226 rows. The joint head adds five duration outputs (ids 8,226–8,230), i.e. 8,231 output rows |
| Decoding | Greedy TDT with up to 10 symbols per step, no external language model, no beam search. Punctuation and casing are emitted by the model itself |
| Output formats | NeMo `.nemo` (FP32, recommended for accuracy and bit-exact reproduction); ONNX encoder + decoder-joint in FP32, FP16 and dynamic INT8 |
| Languages evaluated | Greek (`el`), English (`en`), and Greek-accented English as a diagnostic. No other language was evaluated, and no code-switching benchmark exists |
| Runtime requirements | NeMo (`nemo_toolkit[asr]`; tested with 3.0.0) or ONNX Runtime with `onnx-asr`; no adapters, no custom operators |

## Key results

All numbers are corpus-level word error rate (WER, lower is better) on held-out test sets that no
released checkpoint was trained on. "Balanced" is the recommended checkpoint in this repository.

| Benchmark | NVIDIA base | Myned Greek | **Balanced (this release)** |
|---|---:|---:|---:|
| VoxForge Greek, test (674 utts, 22 unseen speakers) | 33.65% | 13.61% | **12.25%** |
| Common Voice 17 Greek, test (1,701 utts) | 17.98% | **7.67%** | 8.11% |
| FLEURS Greek, test (650 utts) | 35.36% | **11.64%** | 12.11% |
| LibriSpeech test-clean (2,620 utts) | **2.12%** | 75.75% | 9.05% |
| LibriSpeech test-other (2,939 utts) | **3.79%** | 81.63% | 12.11% |
| Empty transcripts on LibriSpeech test-clean | 0 | 944 | **0** |

Three things are worth reading from that table.

**Greek improves where it is hardest to improve.** On VoxForge — 22 speakers who appear nowhere in
training — the balanced model is 1.36 percentage points better than Myned (95% paired bootstrap
interval [−2.42, −0.27]), and roughly 21 points better than the original NVIDIA model. It is *not*
better than Myned on Common Voice or FLEURS. Those corpora belong to Myned's training families, so
Myned starts there with an advantage and our figures should be read in that light. Training-family
overlap does not make improvement impossible — a better model can still win on a family it has
seen less of — but it does mean these columns measure retention and comparison, not independent
generalisation. The differences are small and within uncertainty.

**English is substantially recovered, and the recovery is measured two ways.** Word error rate on
test-clean falls from 75.75% to 9.05%, an **88.1% relative reduction**. Measured against NVIDIA's
2.12%, the model has removed **90.6% of the excess error** (from 73.63 points above NVIDIA to 6.93).
These are different quantities: the first describes the improvement over the starting checkpoint,
the second how much of the original gap is closed. Neither equals NVIDIA's performance.

The mechanism is calibration and component compatibility, not a language-model shim or a decoder
hack. Interpolating the joint network and the encoder toward the pretrained weights, and
recalibrating BatchNorm statistics, each recover a large part of the loss before any gradient step;
replay training on human-transcribed English then closes most of the remainder. This demonstrates
that a substantial portion of the degradation was recoverable through calibration and component
compatibility. It does not establish that the acoustic representations were unaffected.

![Headline word error rates on the held-out Greek and English test sets](research/plots/improvements.png)

*Locked-test word error rates for the original NVIDIA model, Myned's Greek fine-tune and the
balanced checkpoint in this repository. Greek panels are read speech; the Common Voice and FLEURS
columns are in Myned's training families and measure retention, not generalisation.*

**The empty transcripts were the corpus-level story.** Myned returns nothing on 944 of 2,620
LibriSpeech test-clean utterances; the balanced model emits a transcript for every one of them. Much of the
apparent English "degradation" was the transducer declining to emit at all.

## Available variants

Three checkpoints are released. They share the same architecture, tokenizer and decoding, and
differ only in weights and in what they optimise for.

| File | Description | VoxForge Greek test | LibriSpeech test-clean | LibriSpeech test-other |
|---|---|---:|---:|---:|
| `model.nemo` | **Balanced Greek–English** — recommended | **12.25%** | 9.05% | 12.11% |
| `model-greek-optimised.nemo` | Greek-optimised | **11.94%** | 36.90% | 42.34% |
| `model-english-first.nemo` | English-first | 13.21% | **6.69%** | **9.74%** |

**Balanced Greek–English** (`model.nemo`) is the model to use unless you have a specific reason
otherwise. It was produced by restoring the model's English calibration, then training on a mixture
of Greek speech from many speakers and human-transcribed English, with Greek kept in the majority.
It is the only checkpoint with validated ONNX exports.

**Greek-optimised** (`model-greek-optimised.nemo`) is the best Greek-oriented checkpoint released
here: 11.94% on VoxForge test and 5.88% on the in-domain STOMA development set, at the cost of
English (36.90% on LibriSpeech test-clean). The strongest VoxForge test figure measured in the
project was 11.90%, from a diverse-Greek run that is not released; the released Greek-optimised
checkpoint is 0.04 pp behind it. It is useful for Greek-only transcription, or as a starting point
if you intend to do your own English replay. Its weak English is the observed trade-off of its
training configuration, not an intentional feature.

**English-first** (`model-english-first.nemo`) is a deterministic interpolation of previously
trained checkpoints: the encoder and joint network of the earlier Greek checkpoint are blended 25%
toward NVIDIA's weights, with the Greek vocabulary rows preserved. It requires no additional
gradient updates, is fully reversible, and gives the best English in the repository (6.69% on
test-clean, 3.2× the NVIDIA model's error) while returning Greek to roughly the level of Myned's
checkpoint. Choose it
when English matters more than the last half point of Greek, or as a reference point when studying
the trade-off.

The Greek–English frontier is genuinely multi-objective: moving from English-first to Greek-optimised
costs about 30 points of English and buys about 1.3 points of Greek. The balanced model sits in
the middle, and was selected on development data before the test sets were opened.

## Quick start

The repository is about 12 GB because it contains three checkpoints and seven ONNX graphs. Nothing
below requires downloading all of it: the Hub client fetches only the files you ask for. The commands
use the `hf` CLI, installed with `pip install "huggingface_hub[cli]>=0.30"`; the Python API
(`hf_hub_download`) does the same from code.

```bash
# just the recommended checkpoint (about 2.4 GB)
hf download Petrouil/parakeet-tdt-0.6b-v3-greek model.nemo --local-dir .

# one ONNX variant, the tokenizer and the inference script
# (about 0.65 GB for INT8, 2.4 GB for FP32)
hf download Petrouil/parakeet-tdt-0.6b-v3-greek \
    --include "onnx/int8/*" --include "tokenizer/*" \
    --include "examples/onnx_inference.py" --local-dir .
```

### NeMo

Tested with `nemo-toolkit==3.0.0` (Python 3.12, CUDA 12.6 build) and `torch==2.12.0+cu126`.

```bash
pip install "nemo_toolkit[asr]" "huggingface_hub>=0.30" soundfile
```

```python
import nemo.collections.asr as nemo_asr
from huggingface_hub import hf_hub_download

path = hf_hub_download("Petrouil/parakeet-tdt-0.6b-v3-greek", "model.nemo")
model = nemo_asr.models.ASRModel.restore_from(path)
model.eval()

print(model.transcribe(["audio.wav"])[0].text)
```

The checkpoint is a merged FP32 NeMo archive: no adapters, no training code, no extra files. If the
model is already downloaded, pass its path to `ASRModel.restore_from` and skip the download.

### ONNX Runtime

```bash
pip install onnxruntime onnx-asr soundfile librosa soxr
python examples/onnx_inference.py audio.wav                       # onnx-asr, fp32
python examples/onnx_inference.py --backend ort audio.wav         # built-in ONNX loop
python examples/onnx_inference.py --onnx-dir onnx/fp16 audio.wav  # FP16 weights
python examples/onnx_inference.py --onnx-dir onnx/int8 audio.wav  # dynamic INT8 weights
```

`examples/onnx_inference.py` loads only the directory named by `--onnx-dir`, so a single variant is
enough to run it.

The ONNX exports use NeMo's split-subnet export (encoder and decoder-joint as separate graphs) and a
greedy TDT decoding loop implemented in about 100 lines in `examples/onnx_inference.py`, which
doubles as a reference for other runtimes. The `--backend onnx-asr` option uses
[onnx-asr](https://github.com/istupakov/onnx-asr) instead of the built-in loop; it is the recommended
runtime for production use.

See [DEPLOYMENT.md](DEPLOYMENT.md) for artifact sizes, runtime requirements, precision trade-offs
and the numerical guarantees (and non-guarantees) of each format.

## Benchmark results

Word error rate counts substitutions, deletions and insertions against the reference transcript,
divided by the number of reference words. It is computed over the whole corpus, not averaged per
utterance, and an empty hypothesis counts as deletions, so a model cannot improve its score by
refusing to transcribe.

### What was evaluated

| Corpus | Domain | Split | Utts | Speakers | Hours | Relationship to training |
|---|---|---|---:|---:|---:|---|
| STOMA | Greek read speech | dev | 1,456 | 6 | 2.40 | in-domain: other utterances from the same six speakers (prompt texts are shared across speakers) |
| VoxForge Greek | Greek read speech, volunteer | dev | 703 | 22 | 1.97 | disjoint speakers; no recording used in training |
| VoxForge Greek | Greek read speech, volunteer | test | 674 | 22 | 1.97 | disjoint speakers, opened once |
| Common Voice 17 Greek | Greek crowd-sourced read | dev / test | 1,700 / 1,701 | 38 / 257 | 1.95 / 2.03 | evaluation split unused by us; Common Voice is a Myned training family (CV 27) |
| FLEURS Greek | Greek read speech | dev / test | 271 / 650 | unpublished | 0.77 / 1.91 | evaluation split unused by us; FLEURS train is in Myned's training data and in our Greek pool |
| LibriSpeech dev-clean | English read speech | dev | 1,000 | 29 | 1.91 | unused by us; LibriSpeech is a NVIDIA upstream training family |
| LibriSpeech test-clean / test-other | English read speech | test | 2,620 / 2,939 | 40 / 33 | 5.40 / 5.34 | unused by us; LibriSpeech is a NVIDIA upstream training family |
| Speech Accent Archive | Greek-accented English | diagnostic | 11 (10 scored) | 11 | 0.09 | none |

Three caveats matter for interpretation.

*Evaluation-recording separation is not the same as training independence.* Every evaluation
recording used here was excluded from our training: splits were checked by file hash and by
utterance identifier against every training manifest, and no overlap was found. That part we can
verify. It does not make the benchmarks independent of the models' upstream training. LibriSpeech
belongs to NVIDIA's upstream English training family even though we replayed only its train-clean-100
split; Common Voice and FLEURS belong to Myned's Greek training families even though we trained only
on recordings outside their dev and test splits. The honest description is "no overlap with the
recordings we train on", not "independent of the model's ancestry".

*Training-family overlap shapes interpretation, not possibility.* Common Voice and FLEURS results
are retention and comparison checks rather than independent generalisation measurements, and they
are not used for model selection. They can still move in either direction.

*VoxForge label noise affects differences as well as absolutes.* Its transcripts are volunteer-written
and have not been checked against the audio, so absolute WER carries label noise of unknown size.
Shared references make paired comparisons meaningful — both systems are scored against the same
transcript — but reference errors can shift measured differences and can reorder close candidates.
Conclusions rest on differences large relative to the reported intervals, not on small rank changes.

*The VoxForge test set is not untouched for the project as a whole.* It was first used in an earlier
phase to study generalisation, and was reused here to evaluate a frozen list of candidates after
model selection was complete. The protocol is described in [BENCHMARKS.md](BENCHMARKS.md).

### Development results

Selected development results, conventional WER (%). These are the numbers selection was made on;
the full matrix, including all experimental checkpoints, is in [BENCHMARKS.md](BENCHMARKS.md).

| Model | STOMA dev | VoxForge dev | Common Voice dev | FLEURS dev | LibriSpeech dev-clean |
|---|---:|---:|---:|---:|---:|
| NVIDIA base | 34.25 | 34.70 | 17.36 | 36.65 | 2.08 |
| Myned Greek | 8.08 | 13.69 | 6.36 | 12.82 | 75.60 |
| Balanced (released) | 6.29 | 13.13 | 6.58 | 12.71 | 8.54 |
| Greek-optimised (released) | 5.88 | 12.50 | 7.34 | 13.02 | 34.48 |
| English-first (released) | 6.93 | 13.65 | 6.87 | 15.18 | 5.69 |

### How uncertain are these numbers?

Comparisons are paired at the utterance level and resampled over speaker units (2,000 bootstrap
resamples), because utterances from one speaker are not independent. The intervals are honest but
not narrow: VoxForge has 22 speaker units, so differences below roughly one percentage point are
usually not resolvable there, and the 6-speaker STOMA set resolves only about 0.2 points.

The most important intervals, balanced model versus Myned:

| Comparison | Corpus | Difference | 95% interval |
|---|---|---:|---|
| Greek | VoxForge test | −1.36 pp | [−2.42, −0.27] |
| Greek | Common Voice test | +0.44 pp | [−0.09, +1.01] |
| Greek | FLEURS test | +0.47 pp | not resolvable (two pseudo-speakers) |
| English | LibriSpeech test-clean | −66.70 pp | [−70.68, −62.47] |

Model ranking transferred from development to test: Spearman ρ = 0.91 for Greek over 16 candidates
and ρ = 1.00 for English.

## How the model was built

The work started from a practical question: Myned's Greek fine-tune was trained on a very large
amount of automatically transcribed audio, and the transcripts must contain errors. Could a small
amount of accurately transcribed Greek speech improve it further, and would that improvement
generalise to new speakers?

### The research questions

**1. Does a small clean corpus improve an extensively fine-tuned model?** Yes, in-domain. 19.16 hours
of human-transcribed Greek from six speakers (STOMA) lowered in-domain WER from 8.08% to 6.43%, and
the direction replicated across training configurations. It did not prove that human transcripts are
universally better than pseudo-labels — that comparison would need the pseudo-labelled source audio,
which was not available.

**2. Does more training capacity help generalisation?** No, not on this data. Eight passes over the
same six speakers made unseen-speaker WER *worse* than the untouched checkpoint, and increasing the
adapter rank from 8 to 16 or 32 changed nothing outside the noise. (Rank here refers to LoRA —
low-rank adapters, small trainable matrices added to the encoder's projections while the pretrained
weights stay frozen; the rank bounds how much new linear structure those adapters can express.) The binding constraint is speaker
diversity, not optimisation. This conclusion is specific to the available corpus: it does not say
that larger capacity can never help.

**3. Why did the Greek fine-tune lose English?** Substantial recovery through calibration and
component restoration. Swapping components showed that Myned's encoder under NVIDIA's joint network
reaches 15.5% English WER, and that interpolating the joint network alone toward NVIDIA's weights
halves English error for 0.2 points of Greek. BatchNorm running statistics had also drifted: interpolating them 25% toward
the pretrained values improved Greek and English at the same time, without any gradient step.
(BatchNorm normalises each convolution's output using running mean and variance estimated during
training; adaptation moves those statistics, and restoring them is a training-free calibration.)
Together these results show that a substantial portion of the English degradation is recoverable
through calibration and component compatibility. They do not show that the acoustic representations
were unaffected, and the loss they do not explain is not attributed to a specific cause here.

![Training convergence and generalisation](research/plots/convergence.png)

*Word error rate as training proceeds on the 19.16-hour six-speaker corpus. In-domain error
plateaus after about three passes; unseen-speaker error is best at 0.72 passes and ends worse than
the untouched checkpoint. On this corpus, training longer did not substitute for speaker diversity.*

**4. Does data diversity improve Greek generalisation?** Yes. Adding Common Voice 17 Greek and FLEURS
Greek to STOMA created a 31.32-hour pool with about 23 speaker groups, and training on it lowered
VoxForge dev WER from 13.08% to 12.57% (paired speaker bootstrap [−0.74, −0.14]) — the only
intervention in the project to produce a significant cross-speaker gain. The cost was English:
without replay, it degraded to 66.28%.

**5. Can replay recover English while preserving Greek?** Yes, with a measurable trade-off. (Replay
training means mixing English audio into the Greek training stream so the model keeps both
languages, rather than fine-tuning on Greek alone and losing the other.) Mixing human-transcribed
English (LibriSpeech train-clean-100) into Greek training recovered English from
75.75% to 9.05% on test-clean while keeping Greek at 12.25% on VoxForge test. The mixture ratio and
the training duration interact: the head adapts to English early and is then pulled back by Greek,
so more updates are not monotonically better for English.

![Stages of English recovery](research/plots/english_recovery.png)

*English recovery on LibriSpeech test-clean (left) and the Greek cost on VoxForge test (right) for
each intervention. Interpolating the joint network toward the pretrained weights is the dominant
single lever; replay training then trades a small amount of Greek for a large amount of English.*

**6. Can the result stay deployable?** Yes. The adapters are merged into a plain FP32 NeMo archive,
the architecture and tokenizer are unchanged, and the model exports to ONNX with encoder parity of
3.8 × 10⁻⁷. FP16 halves storage with identical measured accuracy; dynamic INT8 shrinks it to 640 MiB
but costs accuracy, mainly on English.

![Greek and English word error rate of every evaluated candidate](research/plots/tradeoff.png)

*Greek (VoxForge test) against English (LibriSpeech test-clean) for the candidates on the frozen
test list. Filled markers are the three released checkpoints; the dashed line is the Pareto
frontier. The NVIDIA base model is outside the plotted range (33.7% Greek, 2.1% English); three
short screening runs whose points coincide with checkpoints shown here are omitted and listed in
`BENCHMARKS.md`.*

### What did not work

Documenting failed experiments is part of the result:

- Longer training on the same six speakers degraded unseen-speaker accuracy and grew insertions.
- Larger LoRA ranks (16, 32) and unfreezing the last four encoder blocks did not improve
  generalisation; partial fine-tuning reached the best in-domain number and the worst external one.
- SpecAugment, speed perturbation and speaker-balanced sampling did not improve cross-speaker
  accuracy within noise.
- Recomputing BatchNorm statistics on Greek audio was catastrophic (VoxForge 40.6%).
- Decode-time blank-logit penalties removed empty transcripts but converted them into insertions.
- Dynamic INT8 costs 1.5 points in-domain, 2.6 cross-speaker and 5.1 on English.
- A reported final-sigma "orthography defect" was a scoring bug: the tokenizer is correct (93.4%
  final-sigma accuracy on STOMA dev, versus 25% from the broken metric).

## Training data

Only human-transcribed, permissively licensed audio was used for training. No synthetic speech, no
text-to-speech, no teacher-generated labels, no pseudo-labels and no distillation.

| Corpus | Licence | Used for | Hours | Speakers |
|---|---|---|---:|---:|
| STOMA | CC BY 4.0 | Greek adaptation | 19.16 | 6 |
| Common Voice 17 Greek | CC0 | Greek diversity | 2.12 | 15 |
| FLEURS Greek (`el_gr`) | CC BY 4.0 | Greek diversity | 10.04 | unpublished |
| LibriSpeech train-clean-100 | CC BY 4.0 | English replay | 100.59 available; 9.7 sampled | 251 |

Three duration figures are easy to confuse, so all three are given. A **manifest** lists clips whose
durations sum to 41.77 hours, but clips longer than 15 s cannot be drawn, leaving **35.46 eligible
hours** for that mixture. **Recorded exposure** is the audio actually decoded into batches: 38.66
hours for the balanced checkpoint over 20,000 updates, an average of 1.09 passes over the eligible
35.46 hours, with 18,308 of 19,695 clips (93%) drawn at least once. Coverage counts distinct clips;
passes count audio. Because sampling is by utterance with replacement, passes can exceed 1 while
coverage stays below 100%.

The Greek-optimised checkpoint made 1.23 passes (35.48 hours) over the 28.77 eligible hours of a
31.32-hour Greek manifest (96.9% clip coverage), then 0.59 passes (18.28 hours) over a 90:10
Greek–English mixture. Exposure is reported separately from corpus size throughout this repository
because the two are frequently confused.

No evaluation recording was used in training. A contamination audit checked file SHA-256 hashes and
utterance identifiers between every training pool and every evaluation manifest, and found zero
overlap. That is a statement about the recordings in our training data, not about the upstream
families described above. Manifest construction, the line schema, per-corpus counts and the audit record are in
`training/manifests/README.md` and `evaluation/contamination_audit.json`; the manifests themselves
are rebuilt from the public corpora because they name files on the machine that unpacked them.

## Hardware

Everything was trained and evaluated on one consumer workstation: AMD Ryzen 7 3700X, 32 GB RAM,
NVIDIA GTX 1080 Ti (11 GB, Pascal, FP32 only). Training used rank-8 LoRA on the encoder with the
prediction and joint networks trained densely, gradient checkpointing, one utterance per step, and
peaked at 7.0–7.8 GiB of VRAM.

Total compute for the final phase was 5.6 GPU-hours of training across nine runs plus about one hour
of evaluation and export; the two earlier phases used roughly 17 GPU-hours combined. Full
fine-tuning was investigated and rejected as disproportionate: it needs CPU-offloaded optimiser
states and runs at 2.93 seconds per step, 8.6× slower than the adapter recipe.

## Deployment and quantisation

| Artifact | Size | Precision | Validated on | CPU real-time factor | Peak memory (measured) |
|---|---:|---|---|---:|---:|
| `model.nemo` | 2,393 MiB | FP32 | NeMo, GPU or CPU | 0.0045 on GPU (batch 8) | 3,985 MiB GPU memory |
| `onnx/fp32` | 2,432 MiB | FP32 | ONNX Runtime, CPU | 0.045 | 2,787 MiB RSS |
| `onnx/fp16` | 1,251 MiB | FP16 weights | ONNX Runtime, CPU | 0.047 | 3,369 MiB RSS |
| `onnx/int8` | 640 MiB | dynamic INT8 | ONNX Runtime, CPU | 0.045 | 1,471 MiB RSS |

Measurements: RTF is transcription seconds divided by audio seconds, single stream, batch 1, greedy
decoding, on an AMD Ryzen 7 3700X (no GPU) over 20 VoxForge utterances (202 s of audio) through
`onnx-asr` with its numpy front end; the NeMo row is on a GTX 1080 Ti with batch 8. Peak memory is
the process's measured maximum resident set including the runtime and the model, not an estimate
from file size. FP16 storage is half of FP32 but runtime memory is not: ONNX Runtime's CPU execution
provider has no FP16 arithmetic kernels for these operators, so the graph executes in FP32.

![Size and accuracy of the released exports](research/plots/deployment.png)

*Storage and accuracy of the three ONNX exports of the balanced checkpoint, measured on
100-utterance subsets. FP16 halves storage with identical accuracy in our tests; dynamic INT8
shrinks it further at a measurable cost, mostly on English.*

FP16 is free in accuracy terms in our measurements but does not speed up CPU inference here: the
CPU provider lacks FP16 arithmetic kernels for these operators and runs them in FP32. Dynamic INT8
stores weights as INT8 and quantises activations at runtime (`DynamicQuantizeLinear`), with
unsupported operators left in FP32; it is not static W8A8 with calibrated activation ranges, and it
is not weight-only. It costs about 1.49 points in-domain, 2.65 cross-speaker and 5.05 on English.
Use FP32 for accuracy, FP16 for storage, and INT8 only when size dominates and you have measured the
penalty on your own audio.

The ONNX exports correspond to the balanced checkpoint only. No GPU, TensorRT, mobile or NPU export
has been produced or validated, and nothing in this release should be assumed to run on an NPU.

## Limitations

- **Read speech.** Training and most evaluation audio is read or scripted. Spontaneous,
  conversational, telephone and noisy Greek are not represented; no eligible corpus with those
  properties and a permissive licence was available.
- **Limited speaker diversity.** The Greek training pool has about 23 speaker groups, six of them
  from STOMA. VoxForge numbers (22 unseen speakers) are the honest external estimate and are
  roughly two to seven points worse than in-domain numbers depending on the model.
- **English is improved, not restored.** 9.05% against 2.12% for the NVIDIA base model: an 88.1%
  relative reduction from the starting checkpoint's 75.75%, and 90.6% of the excess error over
  NVIDIA removed, but still 4.3× NVIDIA's absolute error. Greek-accented English is better than
  before and remains difficult.
- **Bilingual, not code-switching.** Greek and English were evaluated separately. The model has not
  been validated on Greek sentences containing English words, and no mixed-language benchmark was
  available.
- **Upstream data overlap.** No evaluation recording was used in our training, but the benchmark
  families are not independent of the models' ancestry: Common Voice 27 and FLEURS are in Myned's
  training data, and LibriSpeech is in NVIDIA's upstream English training family. Those columns
  measure retention and comparison, not independent generalisation.
- **VoxForge label quality.** Transcripts are volunteer-written and were not audio-verified.
  Shared references support paired comparisons, but reference errors can move measured differences
  and reorder close candidates.
- **No language model, punctuation model or diarisation.** Punctuation and casing come from the
  acoustic model; decoding is greedy TDT.
- **ONNX parity is measured, not universal.** On the 100 evaluated utterances the shipped ONNX loop
  produces token sequences identical to NeMo's sequential greedy decoder, with equal WER (13.20%
  both). Against `model.transcribe()`, which uses a batched decoder, some sequences differ. The claim
  is a measured equality on that subset, not bit-exact equivalence for every input; use the `.nemo`
  file when reproduction must be exact.
- **Quantisation is measured, not guaranteed.** INT8 numbers come from 100-utterance subsets.

## Reproducibility and research resources

| Document | What it contains |
|---|---|
| [BENCHMARKS.md](BENCHMARKS.md) | Every dataset definition, evaluation split, full result matrix, statistical analysis and traceability table |
| [DEPLOYMENT.md](DEPLOYMENT.md) | Artifact inventory, runtime instructions, precision and quantisation trade-offs, parity guarantees |
| [research/RESEARCH_REPORT.md](research/RESEARCH_REPORT.md) | The complete technical study: method, experiments, results, corrections, limitations |
| [research/EXPERIMENT_REGISTRY.md](research/EXPERIMENT_REGISTRY.md) | Configuration and lineage of every checkpoint cited here, with hashes |
| [research/CORRECTIONS_AND_LIMITATIONS.md](research/CORRECTIONS_AND_LIMITATIONS.md) | Errors found during the work, what changed, and what the repository does not claim |
| [research/reports/](research/reports/) | Individual reports: component recovery, BatchNorm calibration, English replay, Greek diversity, export validation, quantisation, selection |
| [research/plots/](research/plots/) | Figures generated from the measured records (PNG and SVG) |
| [training/REPRODUCTION.md](training/REPRODUCTION.md) | Environment, data manifests, training, evaluation, export and quantisation commands |
| [evaluation/](evaluation/) | Machine-readable results, paired comparisons, number-normalised scores and the locked-test record |
| [PUBLICATION_REVIEW.md](PUBLICATION_REVIEW.md) | Release notes: what changed in this documentation revision, which figures and claims were corrected, and what remains limited |

Checksums for every binary artifact are in [SHA256SUMS](SHA256SUMS).

## Licence and attribution

The model weights are released under **CC BY 4.0**, inherited from NVIDIA's and Myned's
checkpoints. No training audio is redistributed. The code in `examples/` is Apache-2.0.

If you use this model, please attribute:

- **NVIDIA** — Parakeet TDT 0.6B v3, the original model;
- **Myned AI** — the Greek fine-tune this model continues, and the adaptation work that made Greek
  recognition possible in the first place;
- **the STOMA corpus authors**, and the Common Voice, FLEURS and LibriSpeech contributors, whose
  audio made the adaptation and the English recovery possible.

[ATTRIBUTION.md](ATTRIBUTION.md) lists every component, dataset and tool with links and licence
notes.

## Citation

```bibtex
@misc{parakeet_greek_2026,
  title  = {Parakeet TDT 0.6B v3 Greek: clean-speech adaptation and bilingual recovery},
  author = {Petrouil},
  year   = {2026},
  note   = {Continued fine-tune of myned-ai/parakeet-tdt-0.6b-v3-greek, itself a fine-tune of
            nvidia/parakeet-tdt-0.6b-v3},
  url    = {https://huggingface.co/Petrouil/parakeet-tdt-0.6b-v3-greek}
}
```
