import argparse
import json
import subprocess
import sys
from pathlib import Path

import imagehash
from PIL import Image

SUPPORTED_EXTENSIONS = {".jpg", ".jpeg", ".png", ".webp"}
MAX_WIDTH = 1080
WEBP_QUALITY = 82


def fetch_pinterest(raw_dir: Path, query: str, limit: int) -> None:
    raw_dir.mkdir(parents=True, exist_ok=True)
    url = f"https://www.pinterest.com/search/pins/?q={query}"
    cmd = [sys.executable, "-m", "gallery_dl", "--range", f"1-{limit}", "-d", str(raw_dir), url]
    print(f"Running: {' '.join(cmd)}")
    subprocess.run(cmd, check=False)


def process_images(raw_dir: Path, out_dir: Path, manifest_path: Path, limit: int) -> None:
    out_dir.mkdir(parents=True, exist_ok=True)
    seen_hashes: set[str] = set()
    entries: list[dict] = []

    files = sorted(
        p for p in raw_dir.rglob("*")
        if p.is_file() and p.suffix.lower() in SUPPORTED_EXTENSIONS
    )

    idx = 0
    for src_path in files:
        if idx >= limit:
            break
        try:
            with Image.open(src_path) as img:
                rgb = img.convert("RGB")
                phash = str(imagehash.phash(rgb))
                if phash in seen_hashes:
                    continue
                seen_hashes.add(phash)

                if rgb.width > MAX_WIDTH:
                    ratio = MAX_WIDTH / rgb.width
                    rgb = rgb.resize((MAX_WIDTH, int(rgb.height * ratio)), Image.Resampling.LANCZOS)

                idx += 1
                filename = f"{idx:03d}.webp"
                dest_path = out_dir / filename
                rgb.save(dest_path, format="WEBP", quality=WEBP_QUALITY, method=4)

                entries.append({
                    "index": idx,
                    "ticker": f"PIN-{idx:03d}",
                    "file": filename,
                    "phash": phash,
                    "content_type": "image/webp",
                    "file_size_bytes": dest_path.stat().st_size,
                    "title": f"Мем #{idx}",
                    "description": "",
                    "tags": ["classic"],
                })
        except Exception as exc:
            print(f"Skipping {src_path}: {exc}")

    manifest_path.write_text(json.dumps(entries, ensure_ascii=False, indent=2), encoding="utf-8")
    print(f"Prepared {len(entries)} unique memes -> {out_dir} and {manifest_path}")


def main() -> None:
    parser = argparse.ArgumentParser(description="Prepare starter memes and manifest")
    parser.add_argument("--raw-dir", type=Path, default=Path("raw_memes"))
    parser.add_argument("--out-dir", type=Path, default=Path("processed_memes"))
    parser.add_argument("--manifest", type=Path, default=Path("memes_manifest.json"))
    parser.add_argument("--limit", type=int, default=250)
    parser.add_argument("--fetch", action="store_true", help="Try fetching from Pinterest via gallery-dl")
    parser.add_argument("--query", type=str, default="мемы")
    args = parser.parse_args()

    if args.fetch:
        fetch_pinterest(args.raw_dir, args.query, args.limit)

    process_images(args.raw_dir, args.out_dir, args.manifest, args.limit)


if __name__ == "__main__":
    main()
