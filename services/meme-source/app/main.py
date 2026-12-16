import asyncio
from contextlib import asynccontextmanager
import logging
from typing import Literal

from fastapi import FastAPI, Query

from app.config import Settings
from app.sync_service import MemeSyncService

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s [%(levelname)s] %(name)s: %(message)s",
)
logger = logging.getLogger(__name__)


def create_app(settings: Settings | None = None, sync_service: MemeSyncService | None = None) -> FastAPI:
    cfg = settings or Settings()
    service = sync_service or MemeSyncService(cfg)

    async def scheduler_loop() -> None:
        while True:
            try:
                stats = await service.sync_once()
                logger.info("Scheduled sync completed: %s", stats)
            except Exception as exc:
                logger.exception("Scheduled sync failed: %s", exc)
            await asyncio.sleep(cfg.poll_interval_seconds)

    @asynccontextmanager
    async def lifespan(_app: FastAPI):
        task: asyncio.Task[None] | None = None
        if cfg.enable_scheduler:
            task = asyncio.create_task(scheduler_loop())
        try:
            yield
        finally:
            if task is not None:
                task.cancel()
                try:
                    await task
                except asyncio.CancelledError:
                    pass

    app = FastAPI(title="LOLance Meme Source", version="1.0.0", lifespan=lifespan)

    @app.get("/health")
    async def health() -> dict[str, object]:
        return {
            "status": "ok",
            "memeservice_url": cfg.memeservice_url,
            "last_run_at": service.last_run_at,
            "total_ingested": service.total_ingested,
        }

    @app.get("/status")
    async def status() -> dict[str, object]:
        return {
            "status": "ok",
            "scheduler_enabled": cfg.enable_scheduler,
            "poll_interval_seconds": cfg.poll_interval_seconds,
            "telegram_channels": cfg.telegram_channels if cfg.telegram_enabled else [],
            "reddit_subreddits": cfg.reddit_subreddits if cfg.reddit_enabled else [],
            "last_run_at": service.last_run_at,
            "total_ingested": service.total_ingested,
            "last_stats": service.last_stats,
        }

    @app.post("/sync")
    async def trigger_sync(
        source: Literal["telegram", "reddit"] | None = Query(default=None),
    ) -> dict[str, object]:
        stats = await service.sync_once(source_filter=source)
        return {
            "status": "ok",
            "last_run_at": service.last_run_at,
            "stats": stats,
        }

    return app


app = create_app()
