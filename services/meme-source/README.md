# meme-source

Python-микросервис для автоматического пополнения мемов в `memeservice` (`POST /api/v1/memes/ingest`) из публичных Telegram-каналов (`t.me/s/<channel>`) и Reddit (`r/memes`, `r/dankmemes`, `r/ProgrammerHumor`).

## Возможности
- Фоновая синхронизация по расписанию (`MEME_SOURCE_POLL_INTERVAL_SECONDS`, по умолчанию 300 с).
- Нормализация изображений в `WEBP` (до 1080 px по ширине) и расчёт `phash` для дедупликации на стороне `memeservice`.
- HTTP API для мониторинга и ручного запуска:
  - `GET /health` — состояние сервиса;
  - `GET /status` — статистика последнего запуска и список источников;
  - `POST /sync` (опционально `?source=telegram` или `?source=reddit`) — немедленный запуск синхронизации.

## Локальный запуск
```bash
pip install -r requirements.txt
uvicorn app.main:app --host 0.0.0.0 --port 8090
```

## Переменные окружения
Все переменные используют префикс `MEME_SOURCE_`:
- `MEME_SOURCE_MEMESERVICE_URL` (по умолчанию `http://localhost:8080`)
- `MEME_SOURCE_POLL_INTERVAL_SECONDS` (по умолчанию `300`)
- `MEME_SOURCE_ENABLE_SCHEDULER` (по умолчанию `true`)
- `MEME_SOURCE_TELEGRAM_ENABLED` (по умолчанию `true`)
- `MEME_SOURCE_TELEGRAM_CHANNELS` (JSON-список каналов, по умолчанию `["memachh","ithumor","twitt_ota","retra"]`)
- `MEME_SOURCE_REDDIT_ENABLED` (по умолчанию `true`)
- `MEME_SOURCE_REDDIT_SUBREDDITS` (JSON-список сабреддитов, по умолчанию `["memes","dankmemes","ProgrammerHumor"]`)
