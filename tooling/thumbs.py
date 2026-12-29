"""Small square pictures for the pins on the map and the rows of a list: thumb.webp beside every photo.webp.

    uv run --with pillow tooling/thumbs.py

Makes what is missing or older than its photo. A list that opened the photos themselves, 1280 pixels wide,
would need a hundred megabytes for a screen of them.
"""
import json
import pathlib

from PIL import Image

SIDE = 192  # 64 dp on a sharp screen

stories = pathlib.Path(__file__).resolve().parent.parent / "content" / "stories"
made = 0
for described in sorted(stories.glob("*/photo.json")):
    photo = json.loads(described.read_text()).get("photo")
    if not photo:
        continue
    whole, small = described.parent / photo["file"], described.parent / "thumb.webp"
    if small.exists() and small.stat().st_mtime >= max(whole.stat().st_mtime, described.stat().st_mtime):
        continue
    with Image.open(whole) as picture:
        # The same cut as the app makes: what hangs over is shared out by the photo's focus.
        side = min(picture.size)
        x, y = photo.get("focus", [0.5, 0.5])
        left, top = round((picture.width - side) * x), round((picture.height - side) * y)
        picture.convert("RGB").crop((left, top, left + side, top + side)).resize((SIDE, SIDE), Image.LANCZOS).save(small, quality=80, method=6)
    made += 1
all_of_them = list(stories.glob("*/thumb.webp"))
print(f"{made} made, {len(all_of_them)} in all, {sum(f.stat().st_size for f in all_of_them) / 1e6:.1f} MB")
