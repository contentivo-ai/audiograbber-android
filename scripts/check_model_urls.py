#!/usr/bin/env python3
"""Fail the build if any speech-model download address in models.json has stopped working.

The app downloads these files on the phone the first time a transcript is made. A broken
address would only show up there, as a failed transcript, so the build checks them first.

Usage: python3 scripts/check_model_urls.py app/src/main/assets/models.json
"""
import json
import sys
import urllib.error
import urllib.request


def probe(url: str) -> str:
    """Fetch the first byte of `url` and return its total size, or raise on any failure."""
    request = urllib.request.Request(url, headers={"Range": "bytes=0-0", "User-Agent": "audiograbber-build"})
    with urllib.request.urlopen(request, timeout=60) as response:
        if response.status not in (200, 206):
            raise RuntimeError(f"HTTP {response.status}")
        content_range = response.headers.get("Content-Range", "")
        total = content_range.rsplit("/", 1)[-1] if "/" in content_range else response.headers.get("Content-Length", "?")
        return f"{int(total) / 1_000_000:.1f} MB" if total.isdigit() else "size unknown"


def main() -> int:
    if len(sys.argv) != 2:
        print(__doc__)
        return 2
    with open(sys.argv[1], encoding="utf-8") as handle:
        catalog = json.load(handle)

    urls = [("voice detector", catalog["vadUrl"])]
    for model in catalog["models"]:
        for part in ("encoderUrl", "decoderUrl", "tokensUrl"):
            urls.append((f"{model['id']} {part[:-3]}", model[part]))

    failures = 0
    for name, url in urls:
        try:
            print(f"ok    {name:<16} {probe(url):>12}  {url}")
        except (urllib.error.URLError, RuntimeError, OSError) as error:
            failures += 1
            print(f"FAIL  {name:<16} {error}  {url}")
    if failures:
        print(f"\n{failures} of {len(urls)} download addresses failed. Fix them in {sys.argv[1]}.")
        return 1
    print(f"\nAll {len(urls)} download addresses work.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
