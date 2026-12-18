#!/usr/bin/env python3
"""Score transcribe.cpp JSONL output against a FLEURS manifest.

Usage: score_eval.py MANIFEST.json PREDICTIONS.jsonl [--show 5]
Normalisation: NFKC, lowercase, strip combining accents (Greek tonos etc.),
fold final sigma, drop punctuation/symbols, collapse whitespace.
"""
import argparse
import json
import re
import unicodedata
from pathlib import Path

from jiwer import wer


def normalize(text: str) -> str:
    text = unicodedata.normalize("NFKC", text).lower().replace("ς", "σ")
    text = unicodedata.normalize("NFD", text)
    out = []
    for ch in text:
        cat = unicodedata.category(ch)
        if cat == "Mn":
            continue
        if cat[0] in ("P", "S"):
            out.append(" ")
        else:
            out.append(ch)
    return re.sub(r"\s+", " ", "".join(out)).strip()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("manifest")
    ap.add_argument("predictions")
    ap.add_argument("--show", type=int, default=3)
    args = ap.parse_args()

    manifest = json.loads(Path(args.manifest).read_text(encoding="utf-8"))
    by_path = {m["audio"]: m for m in manifest}
    by_base = {Path(m["audio"]).name: m for m in manifest}
    preds = {}
    for line in Path(args.predictions).read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line.startswith("{"):
            continue
        d = json.loads(line)
        if "file" not in d:
            continue
        key = Path(d["file"]).name
        preds[key] = d

    refs, hyps, rows = [], [], []
    for m in manifest:
        key = Path(m["audio"]).name
        if key not in preds:
            raise SystemExit(f"missing prediction for {m['audio']}")
        hyp = preds[key].get("text", "")
        nr, nh = normalize(m["ref"]), normalize(hyp)
        refs.append(nr)
        hyps.append(nh)
        rows.append((wer(nr, nh), m["idx"], m["duration"], m["ref"], hyp, nr, nh))
    corpus = wer(refs, hyps) * 100
    avg = sum(r[0] for r in rows) / len(rows) * 100
    total_audio = sum(m["duration"] for m in manifest)
    print(f"clips={len(rows)} audio={total_audio:.1f}s corpus_WER={corpus:.2f}% mean_utterance_WER={avg:.2f}%")
    worst = sorted(rows, key=lambda r: -r[0])[: args.show]
    for r in worst:
        print(f"\n--- idx={r[1]} dur={r[2]:.1f}s WER={r[0]*100:.1f}%")
        print("REF:", r[3])
        print("HYP:", r[4])


if __name__ == "__main__":
    main()
