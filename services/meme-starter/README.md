# Meme Starter DB

Независимый PostgreSQL-контейнер со стартовым набором мемов (Pinterest + метаданные + бинарные картинки в `BYTEA`).

## 1. Подготовка картинок (через Docker, Python на хосте не нужен)

Положи картинки в `raw_memes/` (или запусти с `--fetch`, чтобы попробовать скачать через `gallery-dl`):
```powershell
docker run --rm -v "${PWD}:/work" -w /work python:3.12-slim sh -c "pip install -q -r scripts/requirements.txt && python scripts/prepare_memes.py --limit 250 --fetch"
```
Это создаст сжатые WebP-файлы в `processed_memes/` и файл `memes_manifest.json` (с `ticker`, `phash` и пустыми полями `title`/`description`/`tags` для заполнения).

## 2. Генерация SQL-сида
После заполнения `memes_manifest.json`:
```powershell
docker run --rm -v "${PWD}:/work" -w /work python:3.12-slim python scripts/generate_sql.py
```
Это создаст `init/02_seed_memes.sql`.

## 3. Запуск контейнера
```powershell
docker compose up -d
```
БД будет доступна на порту `5433` (`postgresql://starter:starter@localhost:5433/meme_starter`).

Для полной переинициализации с нуля:
```powershell
docker compose down -v
docker compose up -d
```
