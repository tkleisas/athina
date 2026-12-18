#!/usr/bin/env python3
"""Parallel HTTP range downloader for flaky links.

Usage: pdl.py URL OUT [--workers 16] [--chunk-mb 2] [--timeout 25]
"""
import argparse
import os
import sys
import threading
import time
from concurrent.futures import ThreadPoolExecutor, as_completed

import requests

print_lock = threading.Lock()


def log(*a):
    with print_lock:
        print(*a, flush=True)


def get_size_and_url(url, timeout):
    for attempt in range(8):
        try:
            r = requests.get(url, stream=True, allow_redirects=True, timeout=timeout)
            if r.status_code in (200, 206):
                final_url = r.url
                total = int(r.headers.get("Content-Length") or 0)
                accept_ranges = r.headers.get("Accept-Ranges", "")
                r.close()
                if total > 0:
                    return total, final_url, accept_ranges
            log("HEAD-ish status", r.status_code)
            r.close()
        except Exception as e:
            log("size attempt failed:", repr(e))
        time.sleep(2 + attempt)
    raise RuntimeError("could not determine size")


def fetch_chunk(url, start, end, part_path, timeout, idx):
    want = end - start + 1
    if os.path.exists(part_path) and os.path.getsize(part_path) == want:
        return idx, want, 0.0
    for attempt in range(12):
        try:
            headers = {"Range": f"bytes={start}-{end}"}
            with requests.get(url, headers=headers, stream=True, timeout=(timeout, timeout), allow_redirects=True) as r:
                if r.status_code not in (200, 206):
                    raise RuntimeError(f"HTTP {r.status_code}")
                got = 0
                with open(part_path + ".tmp", "wb") as f:
                    for block in r.iter_content(256 * 1024):
                        if not block:
                            continue
                        f.write(block)
                        got += len(block)
                        # Some CDNs ignore Range and return the full body (200); take the first `want` bytes.
                        if got >= want:
                            break
                if got >= want:
                    os.replace(part_path + ".tmp", part_path)
                    return idx, want, 0.0
                raise RuntimeError(f"short body {got}/{want}")
        except Exception as e:
            if attempt in (0, 3, 7, 11):
                log(f"chunk {idx} retry {attempt}: {e}")
            time.sleep(1 + min(attempt, 5))
    raise RuntimeError(f"chunk {idx} failed")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("url")
    ap.add_argument("out")
    ap.add_argument("--workers", type=int, default=16)
    ap.add_argument("--chunk-mb", type=float, default=2.0)
    ap.add_argument("--timeout", type=float, default=25.0)
    args = ap.parse_args()

    total, final_url, ar = get_size_and_url(args.url, args.timeout)
    log(f"size={total/1e6:.1f} MB accept-ranges={ar!r}")
    chunk = max(256 * 1024, int(args.chunk_mb * 1024 * 1024))
    parts_dir = args.out + ".parts"
    os.makedirs(parts_dir, exist_ok=True)
    # Rewrite the URL to the origin file URL so every range request gets a fresh redirect.
    tasks = []
    n = (total + chunk - 1) // chunk
    for i in range(n):
        start = i * chunk
        end = min(total - 1, start + chunk - 1)
        tasks.append((i, start, end, os.path.join(parts_dir, f"{i:05d}")))

    t0 = time.time()
    done = 0
    with ThreadPoolExecutor(max_workers=args.workers) as ex:
        futs = [ex.submit(fetch_chunk, args.url, s, e, p, args.timeout, i) for i, s, e, p in tasks]
        for fut in as_completed(futs):
            idx, nbytes, _ = fut.result()
            done += 1
            if done % 10 == 0 or done == len(futs):
                elapsed = time.time() - t0
                log(f"{done}/{len(futs)} chunks, {min(total, done*chunk)/1e6:.0f} MB, {elapsed:.0f}s")

    with open(args.out, "wb") as out:
        for i, s, e, p in tasks:
            with open(p, "rb") as f:
                while True:
                    b = f.read(4 * 1024 * 1024)
                    if not b:
                        break
                    out.write(b)
    size = os.path.getsize(args.out)
    log(f"wrote {args.out} ({size} bytes) in {time.time()-t0:.0f}s")
    if size != total:
        raise SystemExit(f"size mismatch {size} != {total}")


if __name__ == "__main__":
    main()
