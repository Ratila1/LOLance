from urllib.parse import urlparse
import httpx

from app.ad_filter import is_ad_text
from app.config import MemeSourceEnum
from app.models import RawMemeCandidate
from app.title_sanitizer import sanitize_title

IMAGE_EXTENSIONS = (".jpg", ".jpeg", ".png", ".webp")


def _is_direct_image_url(url: str) -> bool:
    parsed = urlparse(url)
    path_lower = parsed.path.lower()
    return path_lower.endswith(IMAGE_EXTENSIONS)


def parse_reddit_listing(
    payload: dict,
    subreddit: str,
    limit: int = 10,
) -> list[RawMemeCandidate]:
    children = payload.get("data", {}).get("children", [])
    candidates: list[RawMemeCandidate] = []

    for child in children:
        if len(candidates) >= limit:
            break
        data = child.get("data")
        if not isinstance(data, dict):
            continue
        if data.get("stickied") or data.get("over_18") or data.get("is_video") or data.get("promoted"):
            continue

        url = data.get("url_overridden_by_dest") or data.get("url")
        if not isinstance(url, str) or not _is_direct_image_url(url):
            continue

        post_id = str(data.get("id", "")).strip()
        title = str(data.get("title", "")).strip()
        if not post_id or not title or is_ad_text(title):
            continue

        candidates.append(
            RawMemeCandidate(
                external_id=f"reddit:{subreddit.lower()}:{post_id}",
                source=MemeSourceEnum.TELEGRAM_RETRA,
                title=sanitize_title(title[:255], seed=post_id),
                description=f"r/{subreddit}",
                image_url=url,
                tags=["reddit", subreddit.lower()],
            )
        )

    return candidates


async def fetch_reddit_subreddit(
    http_client: httpx.AsyncClient,
    subreddit: str,
    limit: int = 10,
    user_agent: str = "LOLanceMemeSource/1.0",
) -> list[RawMemeCandidate]:
    url = f"https://www.reddit.com/r/{subreddit}/hot.json"
    resp = await http_client.get(
        url,
        params={"limit": min(max(limit * 2, 10), 100)},
        headers={"User-Agent": user_agent},
        follow_redirects=True,
    )
    resp.raise_for_status()
    return parse_reddit_listing(resp.json(), subreddit=subreddit, limit=limit)
