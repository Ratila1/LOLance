from dataclasses import dataclass, field
from app.config import MemeSourceEnum


@dataclass(frozen=True)
class RawMemeCandidate:
    external_id: str
    source: MemeSourceEnum
    title: str
    image_url: str
    description: str | None = None
    tags: list[str] = field(default_factory=list)


@dataclass(frozen=True)
class ProcessedImage:
    base64_data: str
    content_type: str
    file_size_bytes: int
    phash: str


@dataclass
class SyncStats:
    fetched: int = 0
    ingested: int = 0
    duplicates: int = 0
    skipped: int = 0
    errors: int = 0

    def merge(self, other: "SyncStats") -> None:
        self.fetched += other.fetched
        self.ingested += other.ingested
        self.duplicates += other.duplicates
        self.skipped += other.skipped
        self.errors += other.errors
