import re

_HARD_AD_RE = re.compile(
    r"(?:"
    r"\berid\s*[:=]"
    r"|#\s*(?:реклама|промо|ad|ads|promo|sponsored)\b"
    r"|\bреклам[аеуой]\b"
    r"|\bрекламодател"
    r"|\bинн\s*\d{10,12}\b"
    r"|\bпромокод\w*"
    r"|\butm_(?:source|medium|campaign)="
    r"|\bt\.me/\+"
    r"|\bt\.me/\S+\?start="
    r")",
    re.IGNORECASE,
)

_PROMO_PHRASES_RE = re.compile(
    r"(?:"
    r"\b(?:розыгрыш|конкурс|гив|giveaway)\b"
    r"|\b(?:скидк[аиуе]|к[еэ]шбэк|распродаж[аиу]|акция\s+до)\b"
    r"|\b(?:казино|букмекер|ставк[аиу]|фрибет|слоты|азино)\b"
    r"|\b(?:переходи\s+по\s+ссылке|подробнее\s+по\s+ссылке|ссылка\s+в\s+(?:комментариях|описании|профиле))\b"
    r"|\b(?:успей\s+(?:забрать|купить|подписаться)|забирай\s+(?:бонус|подарок|приз))\b"
    r"|\b(?:при\s+поддержке|наш\s+спонсор|партн[её]рск(?:ий|ая)|sponsored\s+by)\b"
    r"|\b(?:подписывайся\s+на\s+канал|подпишись\s+на\s+канал|в\s+нашем\s+боте)\b"
    r")",
    re.IGNORECASE,
)

_HTTP_URL_RE = re.compile(r"https?://\S+", re.IGNORECASE)
_TG_CHANNEL_LINK_RE = re.compile(r"(?:https?://)?t\.me/([A-Za-z0-9_]{3,})", re.IGNORECASE)


def is_ad_text(text: str | None, *, current_channel: str | None = None, urls: list[str] | None = None) -> bool:
    """Return True if the post text or embedded links look like an advertisement or promo."""
    combined_parts = [text or ""]
    if urls:
        combined_parts.extend(urls)
    combined = " ".join(part for part in combined_parts if part).strip()
    if not combined:
        return False

    if _HARD_AD_RE.search(combined):
        return True

    if _PROMO_PHRASES_RE.search(combined):
        return True

    if _HTTP_URL_RE.search(text or "") or any(u.lower().startswith(("http://", "https://")) for u in (urls or [])):
        # Allow links pointing back to the same Telegram channel; treat other external URLs as promo/ads.
        if current_channel:
            channel_lower = current_channel.lower()
            non_self_tg = [
                m.group(1).lower()
                for m in _TG_CHANNEL_LINK_RE.finditer(combined)
                if m.group(1).lower() != channel_lower
            ]
            has_non_tg_http = any(
                not _TG_CHANNEL_LINK_RE.match(u)
                for u in _HTTP_URL_RE.findall(combined)
            )
            if non_self_tg or has_non_tg_http:
                return True
        else:
            return True

    return False
