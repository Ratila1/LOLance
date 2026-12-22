import base64
import io

from PIL import Image

from app.image_processor import process_image_bytes
from app.sources.reddit import parse_reddit_listing
from app.sources.telegram_web import parse_telegram_channel_html
from app.title_sanitizer import is_placeholder_title, sanitize_title
from app.config import MemeSourceEnum


def _make_png_bytes(width: int = 120, height: int = 80) -> bytes:
    img = Image.new("RGB", (width, height), color=(255, 216, 234))
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return buf.getvalue()


def test_process_image_bytes_normalizes_to_webp_and_resizes():
    raw = _make_png_bytes(width=1600, height=800)
    processed = process_image_bytes(raw, max_width=800, webp_quality=80)

    assert processed.content_type == "image/webp"
    assert processed.file_size_bytes > 0
    assert len(processed.phash) > 0

    decoded = base64.b64decode(processed.base64_data)
    with Image.open(io.BytesIO(decoded)) as out_img:
        assert out_img.format == "WEBP"
        assert out_img.width == 800
        assert out_img.height == 400


def test_parse_telegram_channel_html_extracts_photo_posts():
    html = """
    <div class="tgme_widget_message" data-post="memachh/101">
      <div class="tgme_widget_message_photo_wrap" style="background-image:url('https://cdn.example.com/101.jpg')"></div>
      <div class="tgme_widget_message_text">Капибара пережила понедельник</div>
    </div>
    <div class="tgme_widget_message" data-post="memachh/102">
      <div class="tgme_widget_message_text">Пост без картинки</div>
    </div>
    """
    items = parse_telegram_channel_html(html, channel="memachh", limit=10)

    assert len(items) == 1
    assert items[0].external_id == "101"
    assert items[0].source == MemeSourceEnum.TELEGRAM_MEMACHH
    assert items[0].title == "Капибара пережила понедельник"
    assert items[0].image_url == "https://cdn.example.com/101.jpg"


def test_parse_reddit_listing_filters_nsfw_video_and_non_images():
    payload = {
        "data": {
            "children": [
                {
                    "data": {
                        "id": "abc1",
                        "title": "Valid meme",
                        "url": "https://i.redd.it/valid.png",
                        "over_18": False,
                        "is_video": False,
                        "stickied": False,
                    }
                },
                {
                    "data": {
                        "id": "abc2",
                        "title": "NSFW meme",
                        "url": "https://i.redd.it/nsfw.jpg",
                        "over_18": True,
                        "is_video": False,
                        "stickied": False,
                    }
                },
                {
                    "data": {
                        "id": "abc3",
                        "title": "Text post",
                        "url": "https://www.reddit.com/r/memes/comments/abc3",
                        "over_18": False,
                        "is_video": False,
                        "stickied": False,
                    }
                },
            ]
        }
    }

    items = parse_reddit_listing(payload, subreddit="memes", limit=10)
    assert len(items) == 1
    assert items[0].external_id == "reddit:memes:abc1"
    assert items[0].source == MemeSourceEnum.TELEGRAM_RETRA
    assert items[0].tags == ["reddit", "memes"]


def test_parse_telegram_channel_html_skips_ads_and_promo_links():
    html = """
    <div class="tgme_widget_message" data-post="memachh/201">
      <div class="tgme_widget_message_photo_wrap" style="background-image:url('https://cdn.example.com/201.jpg')"></div>
      <div class="tgme_widget_message_text">Обычный мем про понедельник <a href="https://t.me/memachh/201">источник</a></div>
    </div>
    <div class="tgme_widget_message" data-post="memachh/202">
      <div class="tgme_widget_message_photo_wrap" style="background-image:url('https://cdn.example.com/202.jpg')"></div>
      <div class="tgme_widget_message_text">Скидка 50% по промокоду MEM2026! erid: 2Vtzqx123</div>
    </div>
    <div class="tgme_widget_message" data-post="memachh/203">
      <div class="tgme_widget_message_photo_wrap" style="background-image:url('https://cdn.example.com/203.jpg')"></div>
      <div class="tgme_widget_message_text">Подписывайся на <a href="https://t.me/+AbCdEf123">закрытый канал</a></div>
    </div>
    <div class="tgme_widget_message" data-post="memachh/204">
      <div class="tgme_widget_message_photo_wrap" style="background-image:url('https://cdn.example.com/204.jpg')"></div>
      <div class="tgme_widget_message_text">Выгодный курс только сегодня</div>
      <div class="tgme_widget_message_inline_keyboard"><a href="https://shop.example.com/?utm_source=tg">Купить</a></div>
    </div>
    """
    items = parse_telegram_channel_html(html, channel="memachh", limit=10)

    assert len(items) == 1
    assert items[0].external_id == "201"


def test_sanitize_title_replaces_pinterest_and_numbered_placeholders():
    assert is_placeholder_title("Мем из Pinterest #213")
    assert is_placeholder_title("Мем из пинтерес №5")
    assert is_placeholder_title("Мем #42")
    assert not is_placeholder_title("Кот в центре Вселенной")

    cleaned = sanitize_title("Мем из Pinterest #213", seed="213", channel="memachh")
    assert cleaned
    assert "Pinterest" not in cleaned
    assert "№" not in cleaned

    html = """
    <div class="tgme_widget_message" data-post="memachh/305">
      <div class="tgme_widget_message_photo_wrap" style="background-image:url('https://cdn.example.com/305.jpg')"></div>
      <div class="tgme_widget_message_text">Мем из Pinterest #305</div>
    </div>
    """
    items = parse_telegram_channel_html(html, channel="memachh", limit=10)
    assert len(items) == 1
    assert "Pinterest" not in items[0].title


