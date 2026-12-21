import asyncio
from dataclasses import replace
from datetime import datetime, timezone
import logging

import httpx

from app.client import MemeserviceClient
from app.config import Settings
from app.image_processor import process_image_bytes
from app.models import RawMemeCandidate, SyncStats
from app.sources.reddit import fetch_reddit_subreddit
from app.sources.telegram_web import fetch_telegram_channel
from app.title_sanitizer import sanitize_title

logger = logging.getLogger(__name__)


class MemeSyncService:
    def __init__(self, settings: Settings, http_client: httpx.AsyncClient | None = None) -> None:
        self._settings = settings
        self._external_http = http_client
        self._lock = asyncio.Lock()
        self.last_run_at: str | None = None
        self.last_stats: dict[str, dict[str, int]] = {}
        self.total_ingested: int = 0

    async def _ingest_candidates(
        self,
        client: MemeserviceClient,
        candidates: list[RawMemeCandidate],
    ) -> SyncStats:
        stats = SyncStats(fetched=len(candidates))
        for candidate in candidates:
            try:
                sanitized_candidate = replace(
                    candidate,
                    title=sanitize_title(candidate.title, seed=candidate.external_id),
                )
                raw_bytes = await client.download_image(sanitized_candidate.image_url)
                processed = process_image_bytes(
                    raw_bytes,
                    max_width=self._settings.max_image_width,
                    webp_quality=self._settings.webp_quality,
                )
                result = await client.ingest_meme(sanitized_candidate, processed)
                if result == "ingested":
                    stats.ingested += 1
                else:
                    stats.duplicates += 1
            except Exception as exc:
                logger.warning("Failed to ingest candidate %s: %s", candidate.external_id, exc)
                stats.errors += 1
        return stats

    async def sync_once(self, source_filter: str | None = None) -> dict[str, dict[str, int]]:
        async with self._lock:
            own_client = self._external_http is None
            http = self._external_http or httpx.AsyncClient(timeout=self._settings.request_timeout_seconds)
            try:
                ms_client = MemeserviceClient(
                    http_client=http,
                    base_url=self._settings.memeservice_url,
                    max_image_bytes=self._settings.max_image_bytes,
                    internal_token=self._settings.internal_token,
                )
                run_stats: dict[str, SyncStats] = {}

                if self._settings.telegram_enabled and source_filter in (None, "telegram"):
                    tg_stats = SyncStats()
                    for channel in self._settings.telegram_channels:
                        try:
                            candidates = await fetch_telegram_channel(
                                http,
                                channel=channel,
                                limit=self._settings.telegram_limit_per_channel,
                            )
                            tg_stats.merge(await self._ingest_candidates(ms_client, candidates))
                        except Exception as exc:
                            logger.warning("Telegram channel %s fetch failed: %s", channel, exc)
                            tg_stats.errors += 1
                    run_stats["telegram"] = tg_stats

                if self._settings.reddit_enabled and source_filter in (None, "reddit"):
                    rd_stats = SyncStats()
                    for subreddit in self._settings.reddit_subreddits:
                        try:
                            candidates = await fetch_reddit_subreddit(
                                http,
                                subreddit=subreddit,
                                limit=self._settings.reddit_limit_per_subreddit,
                                user_agent=self._settings.reddit_user_agent,
                            )
                            rd_stats.merge(await self._ingest_candidates(ms_client, candidates))
                        except Exception as exc:
                            logger.warning("Reddit r/%s fetch failed: %s", subreddit, exc)
                            rd_stats.errors += 1
                    run_stats["reddit"] = rd_stats

                serialized = {
                    name: {
                        "fetched": s.fetched,
                        "ingested": s.ingested,
                        "duplicates": s.duplicates,
                        "skipped": s.skipped,
                        "errors": s.errors,
                    }
                    for name, s in run_stats.items()
                }
                self.last_run_at = datetime.now(timezone.utc).isoformat()
                self.last_stats = serialized
                self.total_ingested += sum(s.ingested for s in run_stats.values())
                return serialized
            finally:
                if own_client:
                    await http.aclose()
