#!/usr/bin/env python3
"""Run Petrouil Parakeet Greek (ONNX INT8) on a FLEURS manifest and emit transcribe.cpp-style JSONL."""
import argparse
import json
import time
from pathlib import Path

import onnx_asr
import soundfile as sf


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("manifest")
    ap.add_argument("out")
    ap.add_argument("--model", default="models/parakeet-greek-int8")
    args = ap.parse_args()

    manifest = json.loads(Path(args.manifest).read_text(encoding="utf-8"))
    print("loading", args.model, flush=True)
    t0 = time.perf_counter()
    model = onnx_asr.load_model(
        "nemo-conformer-tdt", path=args.model,
        preprocessor_config={"use_numpy_preprocessors": True},
    )
    print(f"loaded in {time.perf_counter()-t0:.1f}s", flush=True)

    audio_s = 0.0
    infer_s = 0.0
    with open(args.out, "w", encoding="utf-8") as f:
        for m in manifest:
            wav, sr = sf.read(m["audio"], dtype="float32", always_2d=False)
            if wav.ndim > 1:
                wav = wav.mean(axis=1)
            t = time.perf_counter()
            text = model.recognize(wav, sample_rate=sr)
            dt = time.perf_counter() - t
            audio_s += len(wav) / sr
            infer_s += dt
            rec = {"file": m["audio"], "text": text, "infer_ms": round(dt * 1000, 1)}
            f.write(json.dumps(rec, ensure_ascii=False) + "\n")
            f.flush()
            print(f"{m['audio']} {dt:.2f}s {text[:70]}", flush=True)
    print(f"audio={audio_s:.1f}s infer={infer_s:.1f}s throughput={audio_s/infer_s:.1f}x real-time", flush=True)


if __name__ == "__main__":
    main()
