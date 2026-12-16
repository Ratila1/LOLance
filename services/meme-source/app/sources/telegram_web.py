import re
import zlib
from bs4 import BeautifulSoup
import httpx

from app.ad_filter import is_ad_text
from app.config import MemeSourceEnum, TELEGRAM_CHANNEL_MAP
from app.models import RawMemeCandidate

_BG_URL_RE = re.compile(r"background-image:\s*url\(['\"]?([^'\")]+)['\"]?\)")
_URL_RE = re.compile(r"https?://\S+|t\.me/\S+", re.IGNORECASE)

_CHANNEL_FALLBACK_TITLES: dict[str, list[str]] = {
    "ithumor": [
        "Когда прод упал в пятницу вечером",
        "Фикс на пять минут затянулся до утра",
        "Код работает, но никто не знает почему",
        "Деплой без тестов: верим в лучшее",
        "Тот самый созвон, который мог быть письмом",
        "Пятничный релиз и спокойные выходные",
        "Когда нашёл свой же комментарий в коде",
        "Джуниор против легаси-монолита",
    ],
    "twitt_ota": [
        "Тред, который объясняет вообще всё",
        "Коротко о главном за сегодня",
        "Мысль дня из ленты",
        "Тот самый пост, под которым кипит спор",
        "Скрин, который невозможно не сохранить",
        "Идеальная формулировка ситуации",
        "Когда интернет снова попал в точку",
        "Хроники сегодняшней ленты",
    ],
    "memachh": [
        "Жиза дня в одной картинке",
        "Настроение: режим энергосбережения",
        "Когда план пошёл по своему сценарию",
        "Уровень спокойствия — капибара",
        "Ситуация, знакомая абсолютно каждому",
        "Ожидание и реальность в одном кадре",
        "Когда просто хотел отдохнуть",
        "Классика понедельника",
    ],
    "retra": [
        "Находка дня с просторов сети",
        "Тот самый мем из горячего",
        "Свежий завоз из вечерней ленты",
        "Картинка со звуком",
        "Когда комментарий смешнее самого поста",
        "Выбор редакции на сегодня",
        "Мем, который уже ушёл в репосты",
        "Редкий экземпляр в коллекцию",
    ],
}

_DEFAULT_FALLBACK_TITLES: list[str] = [
    "Свежий мем из ленты",
    "Находка дня",
    "Тот самый момент",
    "Жиза в одном кадре",
    "Мем дня от сообщества",
]


def generate_fallback_title(channel: str, seed: str) -> str:
    pool = _CHANNEL_FALLBACK_TITLES.get(channel, _DEFAULT_FALLBACK_TITLES)
    idx = zlib.crc32(f"{channel}:{seed}".encode("utf-8")) % len(pool)
    return pool[idx]


def _extract_title_and_description(text: str | None, channel: str, msg_id: str) -> tuple[str, str | None]:
    if not text:
        return generate_fallback_title(channel, msg_id), None
    without_urls = _URL_RE.sub("", text)
    cleaned = " ".join(without_urls.split()).strip(" —-|:")
    if not cleaned or cleaned.startswith("@") and " " not in cleaned:
        return generate_fallback_title(channel, msg_id), None
    title = cleaned[:120].rstrip()
    if len(cleaned) > 120:
        title = f"{title}..."
    description = cleaned if len(cleaned) > 120 else None
    return title, description


def parse_telegram_channel_html(
    html: str,
    channel: str,
    limit: int = 10,
) -> list[RawMemeCandidate]:
    soup = BeautifulSoup(html, "html.parser")
    source_enum = TELEGRAM_CHANNEL_MAP.get(channel, MemeSourceEnum.MANUAL)
    candidates: list[RawMemeCandidate] = []

    messages = soup.select(".tgme_widget_message")
    for msg in reversed(messages):
        if len(candidates) >= limit:
            break

        post_attr = msg.get("data-post")
        if not isinstance(post_attr, str) or "/" not in post_attr:
            continue
        msg_id = post_attr.split("/", 1)[1]

        photo_el = msg.select_one(".tgme_widget_message_photo_wrap")
        if not photo_el:
            continue
        style = photo_el.get("style")
        if not isinstance(style, str):
            continue
        match = _BG_URL_RE.search(style)
        if not match:
            continue
        image_url = match.group(1)

        text_el = msg.select_one(".tgme_widget_message_text")
        raw_text = text_el.get_text(" ", strip=True) if text_el else None
        embedded_urls = [
            str(a.get("href"))
            for a in msg.select(".tgme_widget_message_text a[href], .tgme_widget_message_inline_keyboard a[href]")
            if a.get("href")
        ]
        if is_ad_text(raw_text, current_channel=channel, urls=embedded_urls):
            continue

        title, description = _extract_title_and_description(raw_text, channel, msg_id)

        tags = [channel.lower()] if source_enum == MemeSourceEnum.MANUAL else []
        candidates.append(
            RawMemeCandidate(
                external_id=msg_id,
                source=source_enum,
                title=title,
                description=description,
                image_url=image_url,
                tags=tags,
            )
        )

    return candidates


async def fetch_telegram_channel(
    http_client: httpx.AsyncClient,
    channel: str,
    limit: int = 10,
) -> list[RawMemeCandidate]:
    url = f"https://t.me/s/{channel}"
    resp = await http_client.get(url, follow_redirects=True)
    resp.raise_for_status()
    return parse_telegram_channel_html(resp.text, channel=channel, limit=limit)
