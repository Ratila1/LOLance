import re
import zlib

_PLACEHOLDER_TITLE_RE = re.compile(
    r"^\s*(?:мем(?:\s+из\s+пинтерес\w*|\s+из\s+pinterest)?\s*(?:#|№)?\s*\d+|мем\s+pin-\d+)\s*$",
    re.IGNORECASE,
)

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


def is_placeholder_title(title: str | None) -> bool:
    """Return True when title is empty or a generic numbered placeholder."""
    if not title or not title.strip():
        return True
    return bool(_PLACEHOLDER_TITLE_RE.match(title))


def generate_fallback_title(channel: str, seed: str) -> str:
    """Pick a deterministic Russian title for a channel/seed pair."""
    pool = _CHANNEL_FALLBACK_TITLES.get(channel, _DEFAULT_FALLBACK_TITLES)
    idx = zlib.crc32(f"{channel}:{seed}".encode("utf-8")) % len(pool)
    return pool[idx]


def sanitize_title(title: str | None, seed: str, channel: str = "") -> str:
    """Replace empty or placeholder meme titles with a deterministic fallback."""
    if is_placeholder_title(title):
        return generate_fallback_title(channel, seed)
    return title.strip()  # type: ignore[union-attr]
