---
license: apache-2.0
language:
- bg
- hr
- cs
- da
- nl
- en
- et
- fi
- fr
- de
- el
- hu
- it
- lv
- lt
- mt
- pl
- pt
- ro
- ru
- sk
- sl
- es
- sv
- uk
library_name: nemo
pipeline_tag: automatic-speech-recognition
tags:
- automatic-speech-recognition
- asr
- speech
- multilingual
- european-languages
- fastconformer
- transducer
base_model:
- nvidia/parakeet-tdt-0.6b-v3
base_model_relation: finetune
---

# TranscribePsy2-0.6B

**TranscribePsy2** is a family of multilingual speech recognition models. **TranscribePsy2-0.6B**
(this card) is its 0.6B-parameter model for the same 25 European languages as
[Parakeet-TDT-0.6B-v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3), from which it is
fine-tuned. The family also has
[TranscribePsy2-250M-EU-sub](https://huggingface.co/qvac/TranscribePsy2-250M-EU-sub), a smaller
model for eight languages, and GGUF builds of both (see [Which model should I use?](#which-model-should-i-use)).

**Highlights**

- **Better than Parakeet-TDT-0.6B-v3 on all 25 Open ASR Leaderboard test sets**: 19% fewer
  errors in English and 17% fewer in the multilingual track, at the same size and speed.
- **Better in 21 of 24 languages on Common Voice**: on the Common Voice 25.0 test sets, a
  multilingual benchmark of 24 languages, it makes 20% fewer errors than Parakeet-TDT-0.6B-v3 on
  average.
- **On the Pareto frontier** of accuracy vs speed and accuracy vs model size, in both the English
  and the multilingual tracks of the Open ASR Leaderboard.
- **Open weights**, together with the GGUF builds and the evaluation scripts behind the benchmark
  numbers.

**Supported languages (25):** Bulgarian (`bg`), Croatian (`hr`), Czech (`cs`), Danish (`da`), Dutch (`nl`), English (`en`), Estonian (`et`), Finnish (`fi`), French (`fr`), German (`de`), Greek (`el`), Hungarian (`hu`), Italian (`it`), Latvian (`lv`), Lithuanian (`lt`), Maltese (`mt`), Polish (`pl`), Portuguese (`pt`), Romanian (`ro`), Russian (`ru`), Slovak (`sk`), Slovenian (`sl`), Spanish (`es`), Swedish (`sv`), Ukrainian (`uk`).

TranscribePsy is part of **QVAC Psy**, Tether's family of open foundational models built for
on-device AI. Explore all QVAC models at
[qvac.tether.io/products/models](https://qvac.tether.io/products/models).

---

## Which model should I use?

| Model | Parameters | Languages | Format |
| --- | --- | --- | --- |
| **[TranscribePsy2-0.6B](https://huggingface.co/qvac/TranscribePsy2-0.6B)** (this card) | 627.02M + 27.53M (clean mode) | 25, the same as Parakeet-TDT-0.6B-v3 | NeMo |
| [TranscribePsy2-0.6B-ggufs](https://huggingface.co/qvac/TranscribePsy2-0.6B-ggufs) | 627.02M | 25, the same as Parakeet-TDT-0.6B-v3 | GGUF |
| [TranscribePsy2-250M-EU-sub](https://huggingface.co/qvac/TranscribePsy2-250M-EU-sub) | 253.93M | 8, the languages of Multilingual LibriSpeech * | NeMo |
| [TranscribePsy2-250M-EU-sub-ggufs](https://huggingface.co/qvac/TranscribePsy2-250M-EU-sub-ggufs) | 253.93M | 8, the languages of Multilingual LibriSpeech * | GGUF |

\* English, German, Dutch, Polish, Spanish, French, Italian and Portuguese.

Both models run on GPUs, servers, laptops and phones: the NeMo checkpoints on GPUs, the GGUF
builds on CPUs and phones. Choose **0.6B** for all 25 languages and the highest accuracy, and
**250M-EU-sub** when the eight Multilingual LibriSpeech languages are enough and you want a smaller,
faster model.

---

## Open ASR Leaderboard

*Leaderboard comparisons in this model card were prepared and internally reviewed against the Open ASR Leaderboard as of 2 December 2026, and do not reflect later models or leaderboard changes.*

### Accuracy vs speed

![English: average WER vs RTFx](assets/pareto_en_rtfx.gif)

![Multilingual: average WER vs RTFx](assets/pareto_ml_rtfx.gif)

### Accuracy vs model size

![English: average WER vs parameters](assets/pareto_en_size.gif)

![Multilingual: average WER vs parameters](assets/pareto_ml_size.gif)

*Positions are projected from the official leaderboard data; the leaderboard submission is in progress.*

### Against Parakeet-TDT-0.6B-v3, all 25 test sets

![All 25 Open ASR Leaderboard test sets vs Parakeet-TDT-0.6B-v3](assets/vs_parakeet_open_asr.gif)

## Common Voice, 24 languages

![Common Voice 25.0, 24 languages vs Parakeet-TDT-0.6B-v3](assets/vs_parakeet_common_voice.gif)

---

## Model details

| Property | Value |
| --- | --- |
| Developed by | [Tether AI Research](https://tether.io/) * |
| Parameters | 627.02M + 27.53M (clean mode) |
| Architecture | FastConformer encoder, TDT decoder |
| Base model | [Parakeet-TDT-0.6B-v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) |
| Languages | 25, the same as Parakeet-TDT-0.6B-v3 |

\* References to Tether AI Research are references to Tether Data, S.A. de C.V.

### Training

TranscribePsy2-0.6B is fine-tuned from
[Parakeet-TDT-0.6B-v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) on the datasets below.
We relabelled the training data with
[NVIDIA-Nemotron-3.5-Transcribe-30B-A4B](https://huggingface.co/nvidia/NVIDIA-Nemotron-3.5-Transcribe-30B-A4B)
and [TheStageAI thewhisper-large-v3-turbo](https://huggingface.co/TheStageAI/thewhisper-large-v3-turbo), keeping
human transcriptions where available. The optional clean mode builds on the clean-mode module of
[Fluid Speech Pro](https://huggingface.co/FluidVoice-Labs/fluid-speech-pro) by FluidVoice, which
we fine-tuned. Details will be described in the technical report (coming soon).

**Training data**

- [Common Voice Scripted Speech 25.0](https://commonvoice.mozilla.org/en/datasets)
- [Multilingual LibriSpeech](https://www.openslr.org/94/)
- [LibriSpeech](https://www.openslr.org/12) (with [LibriSpeech-PC](https://www.openslr.org/145/))
- [AMI Meeting Corpus](https://groups.inf.ed.ac.uk/ami/corpus/)
- [VCTK](https://datashare.ed.ac.uk/handle/10283/3443)
- [National Speech Corpus](https://www.imda.gov.sg/how-we-can-help/national-speech-corpus)
- [VoxPopuli](https://github.com/facebookresearch/voxpopuli)
- [YODAS2](https://huggingface.co/datasets/espnet/yodas2)
- [YODAS-Granary](https://huggingface.co/datasets/espnet/yodas-granary)
- [Libri-Light](https://github.com/facebookresearch/libri-light)
- [Europarl-ASR](https://www.mllp.upv.es/europarl-asr/)
- [FalAR](https://huggingface.co/datasets/inesc-id/FalAR)
- [People's Speech](https://huggingface.co/datasets/MLCommons/peoples_speech)

---

## Usage

| File | Size | What it is |
| --- | --- | --- |
| `TranscribePsy2-0.6B.nemo` | 2.62 GB | The model as a NeMo checkpoint, with the optional clean mode |
| `transcribepsy2.py` | | Loader, with the clean-mode switch |
| `open_asr_leaderboard/transcribepsy2/` | | [Evaluation scripts](#evaluation-scripts) behind the Open ASR Leaderboard numbers |

Requirements: `nemo_toolkit[asr]` (tested with 2.7.2). Audio must be 16 kHz mono.

```bash
hf download qvac/TranscribePsy2-0.6B --local-dir TranscribePsy2-0.6B
cd TranscribePsy2-0.6B
```

```python
import transcribepsy2

model = transcribepsy2.load("TranscribePsy2-0.6B.nemo")   # verbatim, the default
print(model.transcribe(["audio.wav"])[0].text)

# Beam search with 4 beams, as on the Open ASR Leaderboard
model.cfg.decoding.strategy = "malsd_batch"
model.cfg.decoding.beam.beam_size = 4
model.cfg.decoding.beam.return_best_hypothesis = True
model.change_decoding_strategy(model.cfg.decoding)
print(model.transcribe(["audio.wav"])[0].text)
```

**Clean mode is off by default, and we recommend leaving it off.** Turn it on only when you want
edited text without repeated words and filler words:

```python
clean = transcribepsy2.load("TranscribePsy2-0.6B.nemo", clean_mode=True)
```

On the Open ASR Leaderboard it is used for SPGISpeech only, whose references are edited
transcripts; every other test set is transcribed verbatim.

Load the model through `transcribepsy2.py`: the checkpoint holds both transcription modes, so a
plain `ASRModel.restore_from` stops with an error instead of loading only one of them.

### fast-gpu-asr (TensorRT)

TranscribePsy2-0.6B has the same architecture as Parakeet-TDT-0.6B-v3, so it can be exported to
[fast-gpu-asr](https://github.com/SoundsGoodAI/fast-gpu-asr) for 2.5 to 3.3 times the throughput
of NeMo on the same GPU. The initial release included a sample TensorRT build. We have since
removed it: prebuilt TensorRT engines contain compiled GPU code and only run on the GPU they were
built on and with the same fast-gpu-asr and TensorRT versions, so export the NeMo checkpoint on
your GPU:

```bash
fast-gpu-asr-export-parakeet \
  --model-path TranscribePsy2-0.6B.nemo --output-dir exported/transcribepsy2 \
  --batch-size 256 --decoder-type transducer_modified_beam_search --beam 4 \
  --encoder-precision fp16 --decoder-precision fp16 \
  --min-audio-seconds 0.1 --opt-audio-seconds 10 --max-audio-seconds 40 --optimization-level 5
```

```python
from fast_gpu_asr import ASR

asr = ASR("exported/transcribepsy2")
texts, timestamps = asr(audios)  # list of 16 kHz mono float32 arrays
```

The exporter reads only the standard model weights and leaves the clean-mode weights out, so the
engine transcribes verbatim, the recommended default.

| Runtime, decoding | English average WER | Multilingual average WER | RTFx, English | RTFx, multilingual |
| --- | --- | --- | --- | --- |
| NeMo, beam 4 (reference) | 5.46 | 4.39 | 4,216 | 4,132 |
| fast-gpu-asr, greedy | 5.53 | 4.46 | 14,753 | 11,344 |
| fast-gpu-asr, beam 4 | 5.48 | 4.39 | 13,750 | 10,376 |
| fast-gpu-asr, beam 6 | 5.47 | 4.38 | 12,419 | 9,636 |

*Verbatim on every test set, SPGISpeech included (the leaderboard results above use clean mode on
SPGISpeech). One NVIDIA H100, fast-gpu-asr 0.2.0, TensorRT 11.5, FP16, batch 256 for English and
128 for multilingual, one engine instance. Speed depends on the GPU, the batch size and the
software versions. The Pareto figures above show RTFx for the NVIDIA H200 used by the Open ASR
Leaderboard; the numbers here are measured on an H100.*

### Evaluation scripts

`open_asr_leaderboard/transcribepsy2/` holds the scripts behind the Open ASR Leaderboard numbers.
They follow the leaderboard's NeMo runner, with beam search (4 beams) on every test set and clean
mode on SPGISpeech only. Copy the folder into a clone of the
[open_asr_leaderboard](https://github.com/huggingface/open_asr_leaderboard) repository:
`run_eval.py` and `run_eval_ml.py` evaluate one English or multilingual test set, and
`submit_jobs.sh` and `submit_jobs_ml.sh` run all of them on Hugging Face Jobs, in the leaderboard's
NeMo Space ([hf-audio/open-asr-leaderboard-nemo](https://huggingface.co/spaces/hf-audio/open-asr-leaderboard-nemo)).
They write to the leaderboard's results buckets by default; set `RESULTS_BUCKET` to a bucket you can
write to.

---

## Intended use

Transcription of European-language speech, such as meetings, media, dictation, captioning and
voice interfaces, on GPUs, servers, laptops and phones (the GGUF builds for CPUs and phones).

## Limitations

- **25 European languages only.** Languages outside the list are not supported.
- **Batch transcription, not streaming.** This release transcribes complete utterances.
- **Clean mode edits the text.** It is off by default; do not turn it on where you need an exact
  record.
- Not intended for safety-critical, medical, legal or other high-stakes systems without human oversight.

## Acknowledgements

Built on NVIDIA's [Parakeet-TDT-0.6B-v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) and the
[NeMo](https://github.com/NVIDIA/NeMo) toolkit. Training labels from
[NVIDIA-Nemotron-3.5-Transcribe-30B-A4B](https://huggingface.co/nvidia/NVIDIA-Nemotron-3.5-Transcribe-30B-A4B)
and [TheStageAI thewhisper-large-v3-turbo](https://huggingface.co/TheStageAI/thewhisper-large-v3-turbo).
Clean mode builds on [Fluid Speech Pro](https://huggingface.co/FluidVoice-Labs/fluid-speech-pro)
by FluidVoice. Evaluated with the
[Open ASR Leaderboard](https://huggingface.co/spaces/hf-audio/open_asr_leaderboard) protocol and
text normalizer.

## Citation

```bibtex
@misc{transcribepsy2_2026,
  title        = {{QVAC TranscribePsy2: More Accurate Multilingual Speech Recognition, from Phone to GPU}},
  author       = {{Tether Data, S.A. de C.V. dba Tether AI Research}},
  year         = {2026},
  howpublished = {\url{https://huggingface.co/blog/qvac/transcribepsy2}},
  note         = {Hugging Face blog}
}
```

**Technical report**

Coming soon.

## Copyright

We will take appropriate actions in response to notices of copyright infringement. If you believe
your work has been used or copied in a manner that infringes upon your intellectual property
rights, please email data-apps@tether.io identifying and describing both the copyrighted work and
alleged infringing content.

## Licensing Information

This model which was trained as described in the blog post (https://huggingface.co/blog/qvac/transcribepsy2) is licensed by Tether Data, S.A. de C.V. under the [Apache 2.0](https://huggingface.co/datasets/choosealicense/licenses/blob/main/markdown/apache-2.0.md) license. As described in the blog post, this model is a version of the Parakeet-TDT-0.6B-v3 model (https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) which is licensed under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/).

As described in the blog post, the following models were used to relabel, including by creating transcripts from and correcting capitalization and punctuation, certain of the data sets described below and those relabeled datasets were used to fine tune the model:

- NVIDIA-Nemotron-3.5-Transcribe-30B-A4B model (https://huggingface.co/nvidia/NVIDIA-Nemotron-3.5-Transcribe-30B-A4B) made available under the OpenMDW License Agreement, version 1.1 (OpenMDW-1.1) (https://openmdw.ai/license/1-1/); and
- the thewhisper-large-v3-turbo model (https://huggingface.co/TheStageAI/thewhisper-large-v3-turbo) made available under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/), which is a fine-tuned version of the whisper-large-v3-turbo model (https://huggingface.co/openai/whisper-large-v3-turbo) made available under the Apache 2.0 license (https://choosealicense.com/licenses/apache-2.0/).

The model was fine tuned as described in the blog post using the following datasets, some of which were relabelled by the models set out above:

- a subset of the Common Voice Scripted Speech 25.0 dataset (https://commonvoice.mozilla.org/en/datasets) made available under the CC0 1.0 (Creative Commons Zero v1.0 Universal) license (https://creativecommons.org/publicdomain/zero/1.0/legalcode) consisting of the following languages: bg (Bulgarian), cs (Czech), da (Danish), de (German), el (Greek), en (English), es (Spanish), et (Estonian), fi (Finnish), fr (French), hu (Hungarian), it (Italian), lt (Lithuanian), lv (Latvian), mt (Maltese), nl (Dutch), pl (Polish), pt (Portuguese), ro (Romanian), ru (Russian), sk (Slovak), sl (Slovenian), sv (Swedish), and uk (Ukrainian);
- Multilingual LibriSpeech dataset (https://huggingface.co/datasets/facebook/multilingual_librispeech) made available under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/);
- LibriSpeech dataset (https://www.openslr.org/12) augmented by the LibriSpeech-PC dataset (https://www.openslr.org/145), each made available under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/);
- AMI Meeting Corpus dataset (https://groups.inf.ed.ac.uk/ami/corpus/) made available under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/);
- VCTK dataset (https://datashare.ed.ac.uk/handle/10283/3443) made available under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/);
- National Speech Corpus dataset (https://www.imda.gov.sg/how-we-can-help/national-speech-corpus) made available under the Singapore Open Data Licence version 1.0 (https://data.gov.sg/open-data-licence) which was accessed on June 7, 2026 from the link noted above;
- VoxPopuli dataset (https://huggingface.co/datasets/facebook/voxpopuli) made available under the CC0 1.0 (Creative Commons Zero v1.0 Universal) license (https://creativecommons.org/publicdomain/zero/1.0/legalcode);
- YODAS2 dataset (previously at the link https://huggingface.co/datasets/espnet/yodas2 but no longer available at that link) which was made available under the CC-BY 3.0 (Creative Commons Attribution 3.0 Unported) license (https://creativecommons.org/licenses/by/3.0/legalcode);
- the Yodas-granary dataset (https://huggingface.co/datasets/espnet/yodas-granary) is made available under the CC-BY-3.0 ([Creative Commons Attribution 3.0 Unported](https://spdx.org/licenses/CC-BY-3.0)) license (https://creativecommons.org/licenses/by/3.0/legalcode). Yodas-granary is a subset of the Granary dataset (https://huggingface.co/datasets/nvidia/Granary) made available under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/);
- Libri-Light dataset (https://github.com/facebookresearch/libri-light) made available under the MIT license (https://github.com/facebookresearch/libri-light/blob/main/LICENSE);
- The Europarl-ASR dataset (https://www.mllp.upv.es/git-pub/ggarces/Europarl-ASR) is made available under the CC-BY-4.0 license ([Creative Commons Attribution 4.0 International](https://creativecommons.org/licenses/by/4.0/)) except that: (a) speech and text data from the European Parliament website (audio, official transcriptions and translations) incorporated into the Europarl-ASR dataset are the exclusive property of the European Union represented by the European Parliament and these data are reused here under the conditions stated European Parliament website's Legal notice (https://www.europarl.europa.eu/legal-notice/en/); (b) text data from the DCEP Digital Corpus of the European Parliament incorporated into the Europarl-ASR dataset are the exclusive property of the European Parliament and remain owned by the European Parliament and these data are reused here under the usage conditions of the DCEP Digital Corpus of the European Parliament (https://joint-research-centre.ec.europa.eu/language-technology-resources/dcep-digital-corpus-european-parliament_en#Usage%20Conditions); and (c) text data from the Europarl v10 corpus (https://www.statmt.org/europarl/) are reused here under the Europarl corpus [terms of use](https://www.statmt.org/europarl/);
- FalAR dataset (https://huggingface.co/datasets/inesc-id/FalAR) made available under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/); and
- a subset of the People’s Speech dataset (https://huggingface.co/datasets/MLCommons/peoples_speech) which subsets were made available under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/), CC-BY 3.0 (Creative Commons Attribution 3.0 Unported) license (https://spdx.org/licenses/CC-BY-3.0), CC-BY 2.5 (Creative Commons Attribution 2.5 Generic) license (https://spdx.org/licenses/CC-BY-2.5) and CC-BY 2.0 (Creative Commons Attribution 2.0 Generic) license (https://spdx.org/licenses/CC-BY-2.0).

As described in the blog post, the TranscribePsy2-0.6B model includes an optional clean mode which uses a fine tuned version of the clean mode module of the Fluid Speech Pro model (https://huggingface.co/FluidVoice-Labs/fluid-speech-pro) and is made available under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/). The clean mode module of the Fluid Speech Pro model was fine tuned using the following datasets:

- a subset of the YODAS2 dataset comprising the English portions of the dataset (previously at the link https://huggingface.co/datasets/espnet/yodas2 but no longer available at that link) which was made available under the CC-BY 3.0 (Creative Commons Attribution 3.0 Unported) license (https://creativecommons.org/licenses/by/3.0/legalcode);
- AMI Meeting Corpus dataset (https://groups.inf.ed.ac.uk/ami/corpus/) made available under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/);
- National Speech Corpus dataset (https://www.imda.gov.sg/how-we-can-help/national-speech-corpus) made available under the Singapore Open Data Licence version 1.0 (https://data.gov.sg/open-data-licence) which was accessed on June 7, 2026 from the link noted above;
- Europarl-ASR dataset (https://www.mllp.upv.es/europarl-asr/) made available under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/); and
- a subset of the People’s Speech dataset (https://huggingface.co/datasets/MLCommons/peoples_speech) which subsets were made available under the CC-BY 4.0 (Creative Commons Attribution 4.0 International) license (https://choosealicense.com/licenses/cc-by-4.0/), CC-BY 3.0 (Creative Commons Attribution 3.0 Unported) license (https://spdx.org/licenses/CC-BY-3.0), CC-BY 2.5 (Creative Commons Attribution 2.5 Generic) license (https://spdx.org/licenses/CC-BY-2.5) and CC-BY 2.0 (Creative Commons Attribution 2.0 Generic) license (https://spdx.org/licenses/CC-BY-2.0).
