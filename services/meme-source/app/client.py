from typing import Literal

import httpx

from app.models import ProcessedImage, RawMemeCandidate

IngestResult = Literal["ingested", "duplicate"]


class MemeserviceClient:
    def __init__(
        self,
        http_client: httpx.AsyncClient,
        base_url: str,
        max_image_bytes: int = 10 * 1024 * 1024,
        internal_token: str = "",
    ) -> None:
        self._http = http_client
        self._base_url = base_url.rstrip("/")
        self._max_image_bytes = max_image_bytes
        self._internal_token = internal_token.strip()

    async def download_image(self, url: str) -> bytes:
        resp = await self._http.get(url, follow_redirects=True)
        resp.raise_for_status()
        content = resp.content
        if len(content) > self._max_image_bytes:
            raise ValueError(f"Image exceeds max size ({len(content)} > {self._max_image_bytes})")
        return content

    async def ingest_meme(
        self,
        candidate: RawMemeCandidate,
        image: ProcessedImage,
    ) -> IngestResult:
        payload = {
            "externalId": candidate.external_id,
            "source": candidate.source.value,
            "title": candidate.title,
            "description": candidate.description,
            "phash": image.phash,
            "contentType": image.content_type,
            "fileSizeBytes": image.file_size_bytes,
            "imageBase64": image.base64_data,
            "tags": candidate.tags,
        }
        headers = {"X-Internal-Token": self._internal_token} if self._internal_token else {}
        resp = await self._http.post(
            f"{self._base_url}/api/v1/memes/ingest",
            json=payload,
            headers=headers,
        )
        if resp.status_code == 409:
            return "duplicate"
        resp.raise_for_status()
        return "ingested"
