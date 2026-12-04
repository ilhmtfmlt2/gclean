#!/usr/bin/env python3
"""Scan .dex files for ASCII/UTF-8 needles (dex string pool is plain text).

Usage:
    py -3.12 dexscan.py <dex_dir> <needle> [needle ...]
    py -3.12 dexscan.py <dex_dir> --file needles.txt
"""
import glob
import os
import sys


def main() -> int:
    args = sys.argv[1:]
    if len(args) < 2:
        print(__doc__)
        return 2
    dex_dir = args[0]
    needles = args[1:]
    if needles[0] == "--file":
        with open(needles[1], "r", encoding="utf-8") as fh:
            needles = [ln.strip() for ln in fh if ln.strip()]

    files = sorted(glob.glob(os.path.join(dex_dir, "*.dex")))
    if not files:
        print(f"no dex under {dex_dir}")
        return 1
    blobs = {os.path.basename(f): open(f, "rb").read() for f in files}

    for needle in needles:
        raw = needle.encode("utf-8")
        hits = [name for name, blob in blobs.items() if raw in blob]
        status = "OK  " if hits else "MISS"
        print(f"{status} {needle:<48} {','.join(hits) if hits else '-'}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
