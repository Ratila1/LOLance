# ADR-0006: `GET /api/portfolio?enrich=true` — не реализовано

- Статус: Accepted
- Дата: 2026-12-14
- Зона: `exchange-service`

## Контекст

`GET /api/portfolio?enrich=true` — опциональная возможность спеки §7.2
(параллельный запрос last price у market-data и данные мема у meme-service
через Structured Concurrency, preview). По PLAN §18 она режется первым,
BFF не использует эту ручку.

## Решение

Не реализовано: `?enrich=true` не поддерживается, параметр игнорируется.
`GET /api/portfolio` возвращает позиции без `lastPriceMinor`, `title`,
`imageUrl`.

## Следствия

- Плюсы: меньше поверхности контракта, нет зависимости от market-data/meme-service.
- Минусы: позиции не обогащены по спецификации; при необходимости —
  отдельный ADR и задача.
