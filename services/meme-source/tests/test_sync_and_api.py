import io
import json

from fastapi.testclient import TestClient
import httpx
from PIL import Image
import pytest

from app.config import Settings
from app.main import create_app
from app.sync_service import MemeSyncService


def _png_bytes() -> bytes:
    img = Image.new("RGB", (64, 64), color=(188, 169, 255))
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()


@pytest.mark.asyncio
async def test_sync_once_ingests_and_handles_duplicates():
    png = _png_bytes()
    ingest_calls: list[dict] = []

    def handler(request: httpx.Request) -> httpx.Response:
        url = str(request.url)
        if url == "https://t.me/s/memachh":
            html = """
            <div class="tgme_widget_message" data-post="memachh/500">
              <div class="tgme_widget_message_photo_wrap" style="background-image:url('https://img.test/500.png')"></div>
              <div class="tgme_widget_message_text">Новый мем</div>
            </div>
            """
            return httpx.Response(200, text=html)
        if url.startswith("https://www.reddit.com/r/memes/hot.json"):
            return httpx.Response(
                200,
                json={
                    "data": {
                        "children": [
                            {
                                "data": {
                                    "id": "r1",
                                    "title": "Reddit duplicate",
                                    "url": "https://img.test/dup.png",
                                    "over_18": False,
                                    "is_video": False,
                                    "stickied": False,
                                }
                            }
                        ]
                    }
                },
            )
        if url in ("https://img.test/500.png", "https://img.test/dup.png"):
            assert "X-Internal-Token" not in request.headers
            return httpx.Response(200, content=png)
        if url == "http://memeservice.test/api/v1/memes/ingest":
            assert request.headers["X-Internal-Token"] == "test-internal-token"
            body = json.loads(request.content.decode("utf-8"))
            ingest_calls.append(body)
            if body["externalId"] == "500":
                return httpx.Response(201, json={"id": "uuid-1"})
            return httpx.Response(409, json={"message": "Duplicate"})
        return httpx.Response(404)

    settings = Settings(
        memeservice_url="http://memeservice.test",
        internal_token="test-internal-token",
        enable_scheduler=False,
        telegram_channels=["memachh"],
        reddit_subreddits=["memes"],
    )

    async with httpx.AsyncClient(transport=httpx.MockTransport(handler)) as client:
        service = MemeSyncService(settings, http_client=client)
        stats = await service.sync_once()

    assert stats["telegram"] == {"fetched": 1, "ingested": 1, "duplicates": 0, "skipped": 0, "errors": 0}
    assert stats["reddit"] == {"fetched": 1, "ingested": 0, "duplicates": 1, "skipped": 0, "errors": 0}
    assert service.total_ingested == 1
    assert len(ingest_calls) == 2
    assert ingest_calls[0]["contentType"] == "image/webp"


def test_fastapi_endpoints():
    png = _png_bytes()

    def handler(request: httpx.Request) -> httpx.Response:
        url = str(request.url)
        if url == "https://t.me/s/memachh":
            return httpx.Response(
                200,
                text='<div class="tgme_widget_message" data-post="memachh/1"><div class="tgme_widget_message_photo_wrap" style="background-image:url(\'https://img.test/1.png\')"></div></div>',
            )
        if url == "https://img.test/1.png":
            return httpx.Response(200, content=png)
        if url == "http://memeservice.test/api/v1/memes/ingest":
            return httpx.Response(201, json={"id": "uuid-2"})
        return httpx.Response(404)

    settings = Settings(
        memeservice_url="http://memeservice.test",
        enable_scheduler=False,
        telegram_channels=["memachh"],
        reddit_enabled=False,
    )
    http_client = httpx.AsyncClient(transport=httpx.MockTransport(handler))
    service = MemeSyncService(settings, http_client=http_client)
    app = create_app(settings=settings, sync_service=service)

    with TestClient(app) as client:
        health = client.get("/health")
        assert health.status_code == 200
        assert health.json()["status"] == "ok"

        sync_resp = client.post("/sync?source=telegram")
        assert sync_resp.status_code == 200
        assert sync_resp.json()["stats"]["telegram"]["ingested"] == 1

        status_resp = client.get("/status")
        assert status_resp.status_code == 200
        assert status_resp.json()["total_ingested"] == 1
