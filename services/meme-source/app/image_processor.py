import base64
import io

import imagehash
from PIL import Image

from app.models import ProcessedImage


def process_image_bytes(
    raw_bytes: bytes,
    max_width: int = 1080,
    webp_quality: int = 82,
) -> ProcessedImage:
    """Normalize image to WEBP, resize if needed, compute perceptual hash and base64."""
    with Image.open(io.BytesIO(raw_bytes)) as img:
        rgb = img.convert("RGB")
        phash = str(imagehash.phash(rgb))

        if rgb.width > max_width:
            ratio = max_width / rgb.width
            new_height = max(1, int(rgb.height * ratio))
            rgb = rgb.resize((max_width, new_height), Image.Resampling.LANCZOS)

        buf = io.BytesIO()
        rgb.save(buf, format="WEBP", quality=webp_quality, method=4)
        webp_bytes = buf.getvalue()

    return ProcessedImage(
        base64_data=base64.b64encode(webp_bytes).decode("ascii"),
        content_type="image/webp",
        file_size_bytes=len(webp_bytes),
        phash=phash,
    )
