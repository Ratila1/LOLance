from enum import Enum
from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class MemeSourceEnum(str, Enum):
    TELEGRAM_MEMACHH = "TELEGRAM_MEMACHH"
    TELEGRAM_ITHUMOR = "TELEGRAM_ITHUMOR"
    TELEGRAM_TWITT_OTA = "TELEGRAM_TWITT_OTA"
    TELEGRAM_RETRA = "TELEGRAM_RETRA"
    PINTEREST = "PINTEREST"
    STARTER = "STARTER"
    MANUAL = "MANUAL"


TELEGRAM_CHANNEL_MAP: dict[str, MemeSourceEnum] = {
    "memachh": MemeSourceEnum.TELEGRAM_MEMACHH,
    "ithumor": MemeSourceEnum.TELEGRAM_ITHUMOR,
    "twitt_ota": MemeSourceEnum.TELEGRAM_TWITT_OTA,
    "retra": MemeSourceEnum.TELEGRAM_RETRA,
}


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="MEME_SOURCE_", env_file=".env", extra="ignore")

    memeservice_url: str = "http://localhost:8080"
    internal_token: str = ""
    poll_interval_seconds: int = Field(default=300, ge=10)
    enable_scheduler: bool = True

    telegram_enabled: bool = True
    telegram_channels: list[str] = Field(
        default_factory=lambda: ["memachh", "ithumor", "twitt_ota", "retra"]
    )
    telegram_limit_per_channel: int = Field(default=10, ge=1, le=50)

    reddit_enabled: bool = True
    reddit_subreddits: list[str] = Field(default_factory=lambda: ["memes", "dankmemes", "ProgrammerHumor"])
    reddit_limit_per_subreddit: int = Field(default=10, ge=1, le=50)
    reddit_user_agent: str = "LOLanceMemeSource/1.0 (+https://github.com/lolance)"

    request_timeout_seconds: float = 15.0
    max_image_bytes: int = 10 * 1024 * 1024
    max_image_width: int = 1080
    webp_quality: int = 82
    host: str = "0.0.0.0"
    port: int = 8090
