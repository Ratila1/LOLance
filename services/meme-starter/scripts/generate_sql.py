import argparse
import base64
import json
import re
import uuid
import zlib
from pathlib import Path

_PLACEHOLDER_TITLE_RE = re.compile(
    r"^\s*(?:мем(?:\s+из\s+пинтерес\w*|\s+из\s+pinterest)?\s*(?:#|№)?\s*\d+|мем\s+pin-\d+)\s*$",
    re.IGNORECASE,
)

_FALLBACK_TITLES: tuple[str, ...] = (
    "Свежий мем из коллекции",
    "Находка дня",
    "Тот самый кадр",
    "Жиза в одной картинке",
    "Классика жанра",
    "Настроение дня",
    "Неожиданный поворот",
    "Момент, знакомый каждому",
)


def resolve_title(raw_title: str | None, ticker: str) -> str:
    """Return a clean meme title, replacing empty or placeholder values."""
    title = (raw_title or "").strip()
    if not title or _PLACEHOLDER_TITLE_RE.match(title):
        idx = zlib.crc32(ticker.encode("utf-8")) % len(_FALLBACK_TITLES)
        return _FALLBACK_TITLES[idx]
    return title


def sql_escape(value: str) -> str:
    return value.replace("'", "''")


def format_pg_text_array(tags: list[str]) -> str:
    cleaned = [sql_escape(t.strip().lower()) for t in tags if t.strip()]
    if not cleaned:
        return "ARRAY[]::TEXT[]"
    items = ", ".join(f"'{t}'" for t in cleaned)
    return f"ARRAY[{items}]::TEXT[]"


def generate_sql(manifest_path: Path, images_dir: Path, output_sql: Path) -> None:
    entries = json.loads(manifest_path.read_text(encoding="utf-8"))
    output_sql.parent.mkdir(parents=True, exist_ok=True)

    lines = [
        "-- Auto-generated starter memes seed",
        "BEGIN;",
        "",
    ]

    count = 0
    for item in entries:
        img_path = images_dir / item["file"]
        if not img_path.is_file():
            print(f"Warning: missing image {img_path}, skipping")
            continue

        raw_bytes = img_path.read_bytes()
        b64_data = base64.b64encode(raw_bytes).decode("ascii")
        meme_id = str(uuid.uuid5(uuid.NAMESPACE_DNS, f"lolance-starter-{item['ticker']}"))
        ticker = sql_escape(item["ticker"])
        title = sql_escape(resolve_title(item.get("title"), item["ticker"]))
        description = sql_escape(item.get("description") or "")
        tags_sql = format_pg_text_array(item.get("tags") or [])
        content_type = sql_escape(item.get("content_type") or "image/webp")
        phash = sql_escape(item.get("phash") or "")

        lines.append(
            f"INSERT INTO starter_memes "
            f"(id, ticker, title, description, tags, content_type, file_size_bytes, phash, image_data, source) "
            f"VALUES ('{meme_id}', '{ticker}', '{title}', '{description}', {tags_sql}, "
            f"'{content_type}', {len(raw_bytes)}, '{phash}', decode('{b64_data}', 'base64'), 'PINTEREST') "
            f"ON CONFLICT (ticker) DO UPDATE SET "
            f"title = EXCLUDED.title, description = EXCLUDED.description, tags = EXCLUDED.tags;"
        )
        count += 1

    lines.extend(["", "COMMIT;", ""])
    output_sql.write_text("\n".join(lines), encoding="utf-8")
    print(f"Generated {output_sql} with {count} memes")


def main() -> None:
    parser = argparse.ArgumentParser(description="Generate 02_seed_memes.sql from manifest")
    parser.add_argument("--manifest", type=Path, default=Path("memes_manifest.json"))
    parser.add_argument("--images-dir", type=Path, default=Path("processed_memes"))
    parser.add_argument("--output", type=Path, default=Path("init/02_seed_memes.sql"))
    args = parser.parse_args()

    generate_sql(args.manifest, args.images_dir, args.output)


if __name__ == "__main__":
    main()
