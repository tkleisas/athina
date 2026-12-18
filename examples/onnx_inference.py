#!/usr/bin/env python
# License: Apache-2.0 for this example file; the model weights are CC BY 4.0 (see LICENSE).
"""Minimal ONNX-only inference example for this checkpoint.

Two supported paths:

1. onnx-asr (recommended, pure ONNX Runtime, no PyTorch, no NeMo):
       pip install "onnx-asr[cpu]"
       python examples/onnx_inference.py --backend onnx-asr audio.wav

   The `onnx/` directory is laid out as an onnx-asr model: `encoder-model.onnx`, its external data
   file, `decoder_joint-model.onnx`, `vocab.txt` and `config.json`. The NumPy preprocessor is used
   so no extra preprocessor ONNX file is needed.

2. Raw ONNX Runtime with this file's own greedy TDT decoder (kept here so the decoding rules are
   explicit and auditable): `--backend ort`.

Both produce the same text as the NeMo model; see `evaluation/BENCHMARK_RESULTS.md`.
"""
from __future__ import annotations

import argparse
import json
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parents[1]


class OrtTdt:
    """Greedy TDT decoder on ONNX Runtime, mirroring NeMo's GreedyTDTInfer."""

    def __init__(self, model_dir: Path, threads: int = 4):
        import onnxruntime as ort

        so = ort.SessionOptions()
        so.log_severity_level = 3
        so.intra_op_num_threads = threads
        self.enc = ort.InferenceSession(str(model_dir / "encoder-model.onnx"), so, providers=["CPUExecutionProvider"])
        self.dec = ort.InferenceSession(str(model_dir / "decoder_joint-model.onnx"), so, providers=["CPUExecutionProvider"])
        self.meta = json.loads((model_dir / "metadata.json").read_text())
        self.sr = self.meta["sample_rate"]
        self.vocab = self.meta["vocab_size_with_blank"]
        self.blank = self.meta["blank_id"]
        self.rows = self.meta["joint_output_rows"]
        self._enc_types = {i.name: i.type for i in self.enc.get_inputs()}
        self._dec_types = {i.name: i.type for i in self.dec.get_inputs()}

    @staticmethod
    def _cast(typ: str, arr):
        if "int64" in typ:
            return np.asarray(arr).astype(np.int64)
        if "int32" in typ:
            return np.asarray(arr).astype(np.int32)
        return np.asarray(arr).astype(np.float32)

    def features(self, wav: np.ndarray) -> np.ndarray:
        import librosa

        n_fft = 512
        hop = int(round(self.meta["window_stride_s"] * self.sr))
        win = int(round(self.meta["window_size_s"] * self.sr))
        stft = librosa.stft(wav.astype(np.float32), n_fft=n_fft, hop_length=hop, win_length=win,
                            window="hann", center=True, pad_mode="constant")
        mel = librosa.filters.mel(sr=self.sr, n_fft=n_fft, n_mels=self.meta["n_mels"], htk=False)
        m = np.log(mel @ (np.abs(stft) ** 2) + 1e-5)
        m = (m - m.mean(axis=1, keepdims=True)) / (m.std(axis=1, keepdims=True) + 1e-5)
        return m[None, :, :].astype(np.float32)

    def transcribe(self, wav: np.ndarray) -> list[int]:
        feats = self.features(wav)
        lens = self._cast(self._enc_types["length"], [feats.shape[2]])
        enc, enc_lens = self.enc.run(["outputs", "encoded_lengths"], {"audio_signal": feats, "length": lens})
        enc_len = int(enc_lens[0])
        state1 = np.zeros((2, 1, 640), dtype=np.float32)
        state2 = np.zeros((2, 1, 640), dtype=np.float32)
        last, out, t = self.blank, [], 0
        while t < enc_len:
            sym, need, dur = 0, True, 0
            while need and sym < 10:
                o = self.dec.run(["outputs", "output_states_1", "output_states_2"], {
                    "encoder_outputs": enc[:, :, t:t + 1],
                    "targets": self._cast(self._dec_types["targets"], [[last]]),
                    "target_length": self._cast(self._dec_types["target_length"], [1]),
                    "input_states_1": state1,
                    "input_states_2": state2,
                })
                logits = o[0].reshape(1, -1, self.rows)[:, -1, :][0]
                tok = int(logits[: self.vocab].argmax())
                dur = int(logits[self.vocab: self.rows].argmax())
                if tok != self.blank:
                    out.append(tok)
                    state1, state2, last = o[1], o[2], tok
                sym += 1
                t += dur
                need = dur == 0
            # Mirror NeMo's GreedyTDTInfer: zero duration is raised to one frame, and hitting
            # max_symbols_per_step advances one extra frame.
            if dur == 0:
                dur = 1
            if sym == 10:
                t += 1
        return out


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("audio", nargs="+")
    ap.add_argument("--backend", choices=["onnx-asr", "ort"], default="onnx-asr")
    ap.add_argument("--onnx-dir", default=str(ROOT / "onnx" / "fp32"))
    args = ap.parse_args()

    import soundfile as sf

    model_dir = Path(args.onnx_dir)
    if args.backend == "onnx-asr":
        import onnx_asr

        model = onnx_asr.load_model("nemo-conformer-tdt", path=str(model_dir),
                                    preprocessor_config={"use_numpy_preprocessors": True})
        for p in args.audio:
            wav, sr = sf.read(p, dtype="float32", always_2d=False)
            if wav.ndim > 1:
                wav = wav.mean(axis=1)
            print(f"{p}\t{model.recognize(wav, sample_rate=sr)}")
        return 0

    import sentencepiece as spm

    sp = spm.SentencePieceProcessor(model_file=str(ROOT / "tokenizer" / "tokenizer.model"))
    engine = OrtTdt(model_dir)
    for p in args.audio:
        wav, sr = sf.read(p, dtype="float32", always_2d=False)
        if wav.ndim > 1:
            wav = wav.mean(axis=1)
        if sr != engine.sr:
            import soxr

            wav = soxr.resample(wav, sr, engine.sr, quality="HQ")
        print(f"{p}\t{sp.decode(engine.transcribe(wav))}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
