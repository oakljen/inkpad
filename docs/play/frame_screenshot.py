"""Turn a tablet screenshot into a Google Play store screenshot: 9:16, with a caption band on top.

Play wants store screenshots in 16:9 or 9:16. A tablet screenshot (e.g. 1600 x 2560) is taller than that, so this keeps
the whole screenshot and adds a band above it, sized so the result is exactly 9:16.

    python docs/play/frame_screenshot.py shot.png "Real A4 pages, or infinite" out.png
"""
import sys
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

TOP, BOTTOM = (20, 26, 85), (63, 81, 181)  # the indigo used across Inkpad's art


def font(size: int) -> ImageFont.FreeTypeFont:
    for name in ("seguisb.ttf", "segoeuib.ttf", "DejaVuSans-Bold.ttf", "Arial.ttf"):
        for base in (Path("C:/Windows/Fonts"), Path("/usr/share/fonts/truetype/dejavu"), Path("/Library/Fonts")):
            p = base / name
            if p.exists():
                return ImageFont.truetype(str(p), size)
    return ImageFont.load_default(size)


def frame(src: Path, caption: str, out: Path) -> None:
    shot = Image.open(src).convert("RGB")
    w, h = shot.size
    total = round(w * 16 / 9)
    if total < h:
        raise SystemExit(f"{src} is already wider than 9:16; crop it instead")
    band = total - h
    img = Image.new("RGB", (w, total))
    draw = ImageDraw.Draw(img)
    for y in range(band):  # vertical gradient for the band
        t = y / max(band - 1, 1)
        draw.line([(0, y), (w, y)], fill=tuple(round(a + (b - a) * t) for a, b in zip(TOP, BOTTOM)))
    img.paste(shot, (0, band))

    # Largest font (up to 7% of the width) that fits the caption on one line with side margins.
    size = round(w * 0.07)
    while size > 12:
        f = font(size)
        box = draw.textbbox((0, 0), caption, font=f)
        if box[2] - box[0] <= w * 0.88 and box[3] - box[1] <= band * 0.6:
            break
        size -= 2
    box = draw.textbbox((0, 0), caption, font=f)
    x = (w - (box[2] - box[0])) / 2 - box[0]
    y = (band - (box[3] - box[1])) / 2 - box[1]
    draw.text((x, y), caption, font=f, fill=(255, 255, 255))
    img.save(out)
    print(f"{out}: {img.size[0]} x {img.size[1]}")


if __name__ == "__main__":
    if len(sys.argv) != 4:
        raise SystemExit(__doc__)
    frame(Path(sys.argv[1]), sys.argv[2], Path(sys.argv[3]))
