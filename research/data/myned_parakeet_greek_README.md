---
language:
- el
library_name: nemo
license: cc-by-4.0
base_model: nvidia/parakeet-tdt-0.6b-v3
base_model_relation: finetune
pipeline_tag: automatic-speech-recognition
datasets:
- myned-ai/pocket-tts-greek-data
- google/fleurs
tags: [automatic-speech-recognition, speech-to-text, greek, cypriot-greek, parakeet, onnx, cpu]
---

# Parakeet TDT 0.6B — Greek and Cypriot Greek

Greek and Cypriot Greek speech recognition that runs faster than real time on a CPU: NVIDIA's
[Parakeet TDT 0.6B v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3), fine-tuned on 2,087 hours
of Greek speech, with the parts of Greek the base model cannot write fixed.

- **Writes Greek properly.** The base model has no final sigma (ς) in its vocabulary and drops the letter
  from every word; it never writes the Greek question mark (;); it drifts into Latin letters on short clips.
  This model writes ς on 99 % of words, marks questions with `;`, and stays in Greek.
- **Lower error than Whisper large-v3 on every Greek test set we ran**, and 7–14× faster on the same CPU.
- **Handles Cypriot Greek**: 26 % word error on unseen Cypriot speakers, where Whisper large-v3 makes 47 %,
  written in Cypriot spelling (τζαι, εν', ούλλοι).
- **Short replies work.** "Ναι", "Για πού;", "Τι έπαθες;": word error on 1–3-word clips falls from 29 % to
  6 %, and the empty and Latin-letter outputs the base model gives on short clips are gone.
- One model, 0.6 B parameters, 12–15× real time on a laptop CPU, 7× on a single core.

## Examples

Test clips from Common Voice speakers not in training, transcribed on a CPU. Chosen to show the
differences; the error rates over whole test sets are under [Results](#results).

| reference | Parakeet v3 | Whisper large-v3 | this model |
|---|---|---|---|
| Τι έπαθες; | Τι έπαθε, | Τι έπαθες? | Τι έπαθες; |
| Για ποιον ήταν το χαρτί; | Ja piątan tu charty. | Για ποιον ήταν το χαρτί? | Για ποιον ήταν το χαρτί; |
| Λες να τους το είπε; | Let's not stoy then. | Λες να τους το είπαν. | Λες να τους το είπε; |
| Σε περίμενα, αδελφέ μου, και ωστόσο ξέρεις τι έκανα; | Σε περίμενα, αδελφέ μου, και ωστόσο ξέρει τι έκανα, | Σε περίμενα αδελφέ μου και ωστόσο ξέρεις τι έκανα. | Σε περίμενα, αδελφέ μου, και ωστόσο ξέρεις τι έκανα; |
| εκτός σε ειδικές περιπτώσεις, αλλά κυρίως αυτά. *(Cypriot)* | Εκτό σε ειδικέ περιπτώσει, αλλά κυρίω αυτά. | εκτός ειδικές περιπτώσεις αλλά κυρίως αυτά | εκτός σε ειδικές περιπτώσεις, αλλά κυρίως αυτά. |
| νναι, τζαι συνήθως παίζουν αγγλικά τραούθκια. *(Cypriot)* | Ναι, και συνήθω παίζουν αγγλικά τραούθηκά. | Υπότιτλοι AUTHORWAVE | Νναι τζαι συνήθως παίζουν αγγλικά τραούθκια. |
| εν πρέπει να τρώμεν πολλά συχνά λόγον του λίπους. *(Cypriot)* | En previnant tormentable asigna logo on toile bus. | Εμπρεβήναν το ρομπέμπον λάσχηχνα λόγων του λίγους. | εν' πρέπει να τρώμεν πολλά συχνά λόγον του λίπους. |
| Σ' ενοχλούμε; | Σ'νοχλούμε, | Σε ενοχλούμε! | Σ' ενοχλούμε. |

The last row is a question this model heard correctly but did not mark; it misses about one question in four.

## Results

All numbers are on the same clips with the same scoring (lower-case, no punctuation, ς counted as a letter).
Test sets: 150 FLEURS clips (read news), 150 Common Voice Greek clips from speakers not in training,
and 646 Common Voice Cypriot clips from 3 speakers not in training (2.5 h).

![Word error rate on a CPU for NVIDIA Parakeet v3, Whisper large-v3 and turbo, and this model, fp32 and int8, on the three test sets](results.png)

### Against the base model

| word error rate | FLEURS Greek | Common Voice Greek | Cypriot |
|---|---|---|---|
| Parakeet v3 as released | 33.6 % | 23.0 % | 64.6 % |
| **this model** | **11.4 %** | **8.9 %** | **25.9 %** |

Most of the base model's Greek errors are the missing final sigma: ignoring it, the base model scores
21.0 % / 7.9 % / 56.4 %. Character error rates for this model: 3.6 % / 2.3 % / 8.1 %. (Both models run
here with NeMo; the base model's ONNX export, in the CPU tables below, scores within 0.4 points.)

| | base | this model |
|---|---|---|
| words ending in ς written correctly | 0 % | 99 % |
| questions marked with `;` (30 questions) | 0 | 23 (2 statements wrongly marked) |
| clips transcribed as empty | 9 of 946 | 0 |
| error on 1–3-word clips | 28.9 % | 6.0 % |
| clips written in Latin letters | 19 of 946 | 0 |

### Against Whisper, same clips

| word error rate | FLEURS Greek | Common Voice Greek | Cypriot | CPU speed |
|---|---|---|---|---|
| Whisper large-v3 (GPU, fp16) | 11.9 % | 16.9 % | 46.9 % | — |
| Whisper large-v3 (CPU, int8) | 12.0 % | 17.4 % | 47.1 % | 1–2× real time |
| Whisper large-v3-turbo (CPU, int8) | 12.8 % | 20.8 % | 48.2 % | 1–3× |
| **this model (CPU, fp32)** | **11.4 %** | **8.9 %** | **25.9 %** | 12–15× |
| this model (CPU, int8) | 18.7 % | 13.1 % | 33.8 % | 11–14× |

In int8, this model still beats Whisper int8 on conversational Greek and Cypriot, but not on read news;
use fp32 (see below). Whisper never writes the Greek question mark. Whisper's CPU speed is measured on
short clips, where it pays for a full 30-second window per clip. CPU figures are from one laptop
(Intel i7-13800H, 8 threads); Whisper runs with faster-whisper, greedy decoding.

### CPU: use full precision, not int8

| word error rate | FLEURS | Common Voice | Cypriot |
|---|---|---|---|
| this model, fp32 ONNX | 11.4 % | 8.9 % | 25.9 % |
| this model, dynamic int8 ONNX | 18.7 % | 13.1 % | 33.8 % |
| Parakeet v3, fp32 ONNX | 33.6 % | 22.9 % | 65.0 % |
| Parakeet v3, dynamic int8 ONNX (the common CPU download) | 40.7 % | 32.7 % | 73.9 % |

The usual int8 conversion loses 4–8 points on Greek for this model and 7–10 points for the base model,
while costing the base model only 0.3 points in English (LibriSpeech test-clean, 2.0 → 2.4 %): Parakeet's
int8 weakness is in Greek, not in the fine-tune. On the CPUs we tried, int8 is not faster than fp32.
Use fp32: 2.5 GB, 12–15× real time on 8 laptop threads, 7× on one thread. The int8 files are included
for devices where 2.5 GB does not fit; expect the numbers in the table above.

## Usage

**CPU, with [onnx_asr](https://github.com/istupakov/onnx-asr)** (downloads only the files of the precision you pick):

```bash
pip install "onnx-asr[cpu,hub]"
```

```python
import onnx_asr

# fp32: downloads 2.5 GB into ./parakeet-greek on first use
model = onnx_asr.load_model("myned-ai/parakeet-tdt-0.6b-v3-greek", "parakeet-greek")
# int8: 0.7 GB, less accurate; use its own folder
# model = onnx_asr.load_model("myned-ai/parakeet-tdt-0.6b-v3-greek", "parakeet-greek-int8", quantization="int8")

text = model.recognize("audio.wav")   # mono WAV
text = text.replace("?", ";")         # the model writes questions with "?"; ";" is the Greek question mark
```

Give `load_model` a folder: recent onnxruntime (1.31) refuses to read the 2.5 GB weights file through
the symlinks of the Hugging Face cache (the same happens with the ONNX export of NVIDIA's Parakeet).

**GPU or CPU, with [NeMo](https://github.com/NVIDIA/NeMo)** (`pip install "nemo_toolkit[asr]"`):

```python
from nemo.collections.asr.models import ASRModel

model = ASRModel.from_pretrained("myned-ai/parakeet-tdt-0.6b-v3-greek")
print(model.transcribe(["audio.wav"])[0].text.replace("?", ";"))
```

- Questions come out with the Latin `?`; replace it with `;` as above. Everything else is written the Greek way.
- Numbers come out sometimes as digits ("στις 10"), sometimes as words ("δέκα και μισή"), as in the
  training transcripts; there is no inverse text normalisation.
- Cypriot speech is written in Cypriot spelling, as in Common Voice el-CY, without the breve (τζαι, not τζ̆αι).

## Training

| | |
|---|---|
| data | 2,087 h: 2,003 h of Greek podcasts (automatically transcribed and aligned; sources and timestamps in [myned-ai/pocket-tts-greek-data](https://huggingface.co/datasets/myned-ai/pocket-tts-greek-data)), Mozilla Common Voice 27.0 Greek (17 h) and Spontaneous Speech el-CY (7 h, repeated 3×), FLEURS train (8 h), and 49,359 synthetic 1–3-word clips cut from the podcasts by word timings and padded with silence (38 h) |
| vocabulary | the base 8,192-piece tokenizer plus 33 pieces: ς, 24 common endings in ς, and 8 accented capitals the base lacks (Ί Ύ Ώ ΐ Ϊ Ϋ ΰ ϋ); the new output rows start from their σ spelling, so the extended model transcribes exactly like the base before training |
| recipe | full fine-tuning, AdamW, learning rate 1e-4 for every module (a 10× lower encoder rate, as in published vocabulary-extension recipes, was clearly worse here), 1,500 warm-up steps, cosine decay, bf16, 52,000 steps of 200 s of audio (1.4 passes), utterances under 2 s padded with silence |
| hardware | one A100 40 GB, 7.7 h |
| questions | the podcast transcripts mark questions with `?`; Common Voice with `;`. Both are trained as `?` and converted on output |

Pilot runs before this one, on 225 h, showed: the 1e-4 encoder rate beats 1e-5 by 5–12 points; adding
the synthetic short clips removed all empty outputs; halving the Cypriot hours cost 5.5 points, so
Cypriot accuracy is limited by its 7 training hours.

## Limitations

- **Cypriot** is trained on under 7 hours from 7 speakers; expect 20–30 % word error, and some dialect
  spellings follow Common Voice's conventions rather than any standard.
- **Questions:** 7 of 30 test questions were heard correctly but ended with "." or nothing; the model learns
  the question mark from intonation and about 2,000 examples.
- **Noise:** trained on podcast and read speech, evaluated on clean test sets. Robustness to noise, phone
  bandwidth and far-field microphones has not been measured.
- **Read, formal speech** (FLEURS) is where Whisper is closest; names and foreign words are its strength.
- Test sets are small (150 / 150 / 646 clips); differences under 2 points are within noise.

## Files

| | |
|---|---|
| `parakeet-tdt-0.6b-v3-greek.nemo` | the model for NeMo (GPU or CPU), 2.5 GB |
| `encoder-model.onnx` + `encoder-model.onnx.data`, `decoder_joint-model.onnx`, `vocab.txt`, `config.json` | fp32 ONNX for onnx_asr, 2.5 GB, same output as the `.nemo` |
| `encoder-model.int8.onnx`, `decoder_joint-model.int8.onnx` | int8 ONNX (dynamic quantization), 0.7 GB: smaller, less accurate, not faster |
| `nemo128.onnx` | the log-mel preprocessor graph (128 mel bins, 16 kHz), shared by both ONNX precisions. onnx_asr carries its own copy, so it is here for runtimes that load the ONNX files directly. From [onnx-asr](https://github.com/istupakov/onnx-asr), © 2025 Ilya Stupakov, MIT (see `LICENSE-nemo128.txt`) |

## License

CC BY 4.0, as the base model. `nemo128.onnx` is MIT, from onnx-asr; its notice is in `LICENSE-nemo128.txt`. The podcast training audio is not redistributed; the dataset card lists
its sources. Common Voice is CC0. Please do not use this model to transcribe people without their consent.

Built with the [NeMo](https://github.com/NVIDIA/NeMo) toolkit; CPU inference with
[onnx_asr](https://github.com/istupakov/onnx-asr).
