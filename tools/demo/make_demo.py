"""Builds clean demo notebooks (Inkpad file format v3) for screenshots and promo art.

Usage: python make_demo.py <out_dir>
Writes <out_dir>/<name>.inkpad plus <name>-pN.png previews. Handwriting uses Hershey single-stroke fonts
with slant, jitter and pressure variation so it reads as pen ink.
"""
import math
import random
import struct
import sys
import time
from pathlib import Path

from HersheyFonts import HersheyFonts
from PIL import Image, ImageDraw

random.seed(11)

GRID = 32.0
A4P = (794, 1123)

BLACK = 0xFF1F2430
BLUE = 0xFF1E5FD8
RED = 0xFFE0383E
GREEN = 0xFF2E9E57
YELLOW = 0xFFFDD835
WHITE = 0xFFF5F5F5
ORANGE = 0xFFF2800A
PURPLE = 0xFF7B3FB5

PAT_BLANK, PAT_LINED, PAT_GRID, PAT_DOTS, PAT_CORNELL, PAT_TODO, PAT_MUSIC, PAT_ISO = range(8)
PAPER_WHITE, PAPER_CREAM, PAPER_DARK = range(3)


class Stroke:
    def __init__(self, pts, color, width, hl=False):
        self.pts = pts  # list of (x, y, p)
        self.color = color
        self.width = width
        self.hl = hl


def _pressure(n, base=0.82):
    out = []
    for i in range(n):
        t = i / max(n - 1, 1)
        p = base + 0.18 * math.sin(t * math.pi) - 0.1 * (1 - math.sin(t * math.pi) ** 0.5)
        out.append(min(1.0, max(0.35, p + random.uniform(-0.03, 0.03))))
    return out


def polyline(points, color, width=3.0, jitter=0.35, step=3.0, hl=False):
    """Resample a polyline to ~step spacing, add jitter and pressure."""
    pts = []
    for (x0, y0), (x1, y1) in zip(points, points[1:]):
        d = math.hypot(x1 - x0, y1 - y0)
        k = max(1, int(d / step))
        for j in range(k):
            t = j / k
            pts.append((x0 + (x1 - x0) * t, y0 + (y1 - y0) * t))
    pts.append(points[-1])
    ps = [1.0] * len(pts) if hl else _pressure(len(pts))
    jit = 0 if hl else jitter
    return Stroke([(x + random.uniform(-jit, jit), y + random.uniform(-jit, jit), p) for (x, y), p in zip(pts, ps)],
                  color, width, hl)


def write_text(txt, x, baseline, size, color, font="futural", width=2.8, slant=0.16):
    """Single-stroke handwriting. Returns (strokes, text_width). Hershey y points up from the baseline."""
    f = HersheyFonts()
    f.load_default_font(font)
    f.normalize_rendering(size)
    segs = list(f.lines_for_text(txt))
    chains, cur, last = [], [], None
    for (x1, y1), (x2, y2) in segs:
        a = (x1, y1)
        if last is None or math.hypot(a[0] - last[0], a[1] - last[1]) > 0.01:
            if len(cur) > 1:
                chains.append(cur)
            cur = [a]
        cur.append((x2, y2))
        last = (x2, y2)
    if len(cur) > 1:
        chains.append(cur)
    if not chains:
        return [], 0.0
    minx = min(p[0] for c in chains for p in c)
    maxx = max(p[0] for c in chains for p in c)
    out = []
    for c in chains:
        pts = [(x - minx + x0 + y * slant, baseline - y) for (x, y), x0 in ((p, x) for p in c)] if False else \
              [(px - minx + x + py * slant, baseline - py) for (px, py) in c]
        out.append(polyline(pts, color, width, jitter=0.22, step=2.2))
    return out, maxx - minx

def circle(cx, cy, r, color, width=3.2, wob=1.2, start=-math.pi / 2, sweep=2 * math.pi + 0.14):
    n = 80
    pts = []
    for i in range(n + 1):
        a = start + sweep * i / n
        rr = r + math.sin(a * 3 + 1) * wob
        pts.append((cx + rr * math.cos(a), cy + rr * math.sin(a)))
    return polyline(pts, color, width, step=2.5)


def ellipse(cx, cy, rx, ry, color, width=3.0, wob=0.8):
    n = 70
    pts = [(cx + rx * math.cos(2 * math.pi * i / n) + math.sin(i) * wob,
            cy + ry * math.sin(2 * math.pi * i / n) + math.cos(i) * wob) for i in range(n + 1)]
    return polyline(pts, color, width, step=2.5)


def rect(x0, y0, x1, y1, color, width=3.0):
    return polyline([(x0, y0), (x1, y0 + 1.2), (x1 + 1, y1), (x0 - 0.8, y1 - 1), (x0, y0 - 1)], color, width)


def line(x0, y0, x1, y1, color, width=3.0, bow=0.0):
    mx, my = (x0 + x1) / 2, (y0 + y1) / 2 + bow
    return polyline([(x0, y0), (mx, my), (x1, y1)], color, width)


def arrow(x0, y0, x1, y1, color, width=3.0):
    a = math.atan2(y1 - y0, x1 - x0)
    h = 16
    out = [line(x0, y0, x1, y1, color, width, bow=3)]
    for da in (2.6, -2.6):
        out.append(line(x1, y1, x1 + h * math.cos(a + da), y1 + h * math.sin(a + da), color, width))
    return out


def highlight(x0, y0, x1, y1, color=YELLOW, h=24):
    ym = (y0 + y1) / 2
    return polyline([(x0, ym), ((x0 + x1) / 2, ym + 1.5), (x1, ym)], color, h, hl=True, step=4)


def flat(items):
    out = []
    for it in items:
        out.extend(flat(it) if isinstance(it, list) else [it])
    return out


def txt(*args, **kw):
    s, w = write_text(*args, **kw)
    return s


def txtw(*args, **kw):
    return write_text(*args, **kw)


class Page:
    def __init__(self, pattern, paper, strokes, texts=None):
        self.pattern, self.paper, self.strokes, self.texts = pattern, paper, strokes, texts or []


def write_notebook(path, title, color, fmt, pages, age=0):
    b = bytearray()
    b += struct.pack(">ii", 0x494E4B50, 3)
    t = title.encode()
    b += struct.pack(">H", len(t)) + t
    now = int(time.time() * 1000) - age
    b += struct.pack(">iiqqii", color - (1 << 32) if color >= 1 << 31 else color, fmt, now, now, len(pages), 0)
    for pg in pages:
        b += struct.pack(">iifffi", pg.pattern, pg.paper, 0.0, 0.0, 1.0, len(pg.strokes))
        for s in pg.strokes:
            col = s.color - (1 << 32) if s.color >= 1 << 31 else s.color
            b += struct.pack(">ifB", col, s.width, 1 if s.hl else 0)
            b += struct.pack(">B", 0)  # no text element
            b += struct.pack(">i", len(s.pts))
            for x, y, p in s.pts:
                b += struct.pack(">fff", x, y, p)
    Path(path).write_bytes(bytes(b))


def preview(path, pg, size=A4P, scale=1.2):
    w, h = int(size[0] * scale), int(size[1] * scale)
    bg = {PAPER_WHITE: (255, 255, 255), PAPER_CREAM: (251, 246, 233), PAPER_DARK: (31, 33, 36)}[pg.paper]
    im = Image.new("RGB", (w, h), bg)
    d = ImageDraw.Draw(im, "RGBA")
    lc = (80, 112, 160, 70) if pg.paper != PAPER_DARK else (255, 255, 255, 50)
    if pg.pattern in (PAT_LINED, PAT_CORNELL, PAT_TODO, PAT_GRID):
        y = GRID
        while y < size[1]:
            d.line([(0, y * scale), (w, y * scale)], fill=lc, width=1)
            y += GRID
    if pg.pattern in (PAT_GRID,):
        x = GRID
        while x < size[0]:
            d.line([(x * scale, 0), (x * scale, h)], fill=lc, width=1)
            x += GRID
    for s in pg.strokes:
        col = s.color & 0xFFFFFF
        rgba = ((col >> 16) & 255, (col >> 8) & 255, col & 255, 96 if s.hl else 255)
        pts = [(x * scale, y * scale) for x, y, _ in s.pts]
        wd = max(1, int(s.width * scale * (1 if s.hl else 0.85)))
        d.line(pts, fill=rgba, width=wd, joint="curve")
    im.save(path)


# ---------------- demo content ----------------

def words(text, x, baseline, size, color, hl=(), hl_color=YELLOW, font="futural", width=2.8):
    """Write a line word by word so words can be highlighted precisely. Returns (strokes, highlights)."""
    strokes, hls = [], []
    cx = x
    for w in text.split(" "):
        s, ww = write_text(w, cx, baseline, size, color, font=font, width=width)
        strokes += s
        if w.strip(".,:;") in hl:
            hls.append(highlight(cx - 3, baseline - size * 0.32, cx + ww + 3, baseline - size * 0.32, hl_color, size * 0.95))
        cx += ww + size * 0.52
    return strokes, hls


def biology_page1():
    hl = []
    st = []
    st += txt("Cell Structure", 64, 160, 64, BLUE, font="scripts", width=3.4)
    st.append(line(64, 178, 440, 172, RED, 3.4, bow=4))
    items = [("Nucleus: stores DNA", 256, {"DNA"}), ("Mitochondria: makes energy", 320, set()),
             ("Membrane: controls entry", 384, set())]
    for s, y, h in items:
        st.append(ellipse(70, y - 12, 4.5, 4.5, BLACK, 3.0, 0.2))
        w, hh = words(s, 96, y - 2, 30, BLACK, hl=h)
        st += w
        hl += hh
    # quiz note
    st.append(rect(520, 110, 744, 216, RED, 3.0))
    st += txt("Quiz", 580, 160, 36, RED, width=3.0)
    st += txt("Friday!", 560, 200, 36, RED, width=3.0)
    # diagram: the cell
    cx, cy = 400, 770
    st.append(ellipse(cx, cy, 250, 190, GREEN, 3.6, 1.6))
    st.append(ellipse(cx - 40, cy - 20, 62, 54, BLUE, 3.4, 1.0))
    st.append(circle(cx - 40, cy - 20, 18, BLUE, 3.2, 0.4))
    st.append(ellipse(cx + 110, cy + 60, 46, 22, ORANGE, 3.0, 0.5))
    st.append(line(cx + 80, cy + 60, cx + 140, cy + 60, ORANGE, 2.6, bow=-6))
    # labels + arrows
    st += txt("nucleus", 52, 640, 28, BLUE)
    st += arrow(150, 652, 330, 722, BLUE, 3.0)
    st += txt("mitochondria", 520, 536, 28, ORANGE)
    st += arrow(640, 548, 548, 806, ORANGE, 3.0)
    st += txt("membrane", 520, 1030, 28, GREEN)
    st += arrow(600, 1002, 586, 945, GREEN, 3.0)
    st += txt("cytoplasm", 90, 1000, 28, GREEN)
    st += arrow(180, 972, 250, 890, GREEN, 3.0)
    return Page(PAT_LINED, PAPER_WHITE, hl + st)  # highlights first so ink sits on top


def biology_page2():
    st = []
    st += txt("Remember", 64, 160, 50, BLUE, font="scripts", width=3.2)
    n_title = len(st)
    st += txt("Mitochondria are the", 64, 320, 40, BLACK)
    st += txt("powerhouse of the cell.", 64, 384, 40, BLACK)
    pg = Page(PAT_LINED, PAPER_WHITE, st)
    pg.n_title = n_title
    return pg


def weekly_page():
    st = []
    st += txt("This week", 64, 128, 58, PURPLE, font="scripts", width=3.4)
    st.append(line(64, 144, 330, 140, PURPLE, 3.2, bow=3))
    tasks = [("Finish lab report", True), ("Email Sam about Friday", True), ("Gym: legs + core", False),
             ("Buy printer paper", False), ("Read chapter 4", False), ("Call mum", False), ("Plan weekend trip", False)]
    y = 224
    for label, done in tasks:
        base = y - 8
        grey = 0xFF7A7F8C
        s, ww = txtw(label, 76, base, 26, grey if done else BLACK, width=2.6)
        st += s
        if done:
            st.append(polyline([(34, y - 18), (41, y - 10), (54, y - 30)], GREEN, 4.0))
            st.append(line(74, base - 8, 78 + ww, base - 9, grey, 2.4))
        y += 64
    # circle "Read chapter 4" and annotate
    ry = 224 + 64 * 4 - 14
    st.append(ellipse(190, ry - 2, 150, 30, RED, 3.0, 0.8))
    st += txt("Due Friday!", 440, ry + 6, 30, RED)
    st += arrow(436, ry - 6, 348, ry - 4, RED, 3.0)
    return Page(PAT_TODO, PAPER_CREAM, st)


def sketch_page():
    st = []
    W = WHITE
    st += txt("Ideas", 64, 130, 70, 0xFF8EC5FF, font="scripts", width=3.6)
    st.append(rect(120, 520, 340, 720, W, 3.4))
    st += [polyline([(100, 520), (230, 400), (360, 520), (100, 520)], 0xFFFF8A80, 3.6)]
    st.append(rect(200, 610, 260, 720, 0xFF8EC5FF, 3.2))
    st.append(rect(140, 560, 190, 610, 0xFFFDD835, 3.0))
    st.append(rect(270, 560, 320, 610, 0xFFFDD835, 3.0))
    sx, sy = 600, 300
    st.append(circle(sx, sy, 56, 0xFFFDD835, 3.8, 0.8))
    for i in range(12):
        a = i * math.pi / 6
        st.append(line(sx + 74 * math.cos(a), sy + 74 * math.sin(a), sx + 104 * math.cos(a), sy + 104 * math.sin(a),
                       0xFFFDD835, 3.2))
    st.append(line(560, 720, 560, 600, 0xFFB98A5B, 6.0))
    st.append(circle(560, 560, 56, 0xFF66D18B, 3.6, 2.0))
    st.append(line(60, 724, 740, 720, W, 3.0, bow=2))
    st += arrow(430, 900, 650, 900, 0xFFFF8A80, 3.4)
    st += txt("next: add a path", 100, 906, 34, W)
    star = []
    for i in range(6):
        a = -math.pi / 2 + i * math.pi * 4 / 5
        star.append((660 + 46 * math.cos(a), 1010 + 46 * math.sin(a)))
    st.append(polyline(star, 0xFFFDD835, 3.6))
    return Page(PAT_DOTS, PAPER_DARK, st)


def meeting_page():
    st, hl = [], []
    st += txt("Project sync", 232, 72, 42, BLUE, font="scripts", width=3.0)
    st += txt("Mon 10:00", 560, 72, 28, 0xFF6B7280)
    for s, y in [("Goals", 160), ("Risks", 352), ("Next", 544)]:
        st += txt(s, 32, y, 30, RED, font="scripts", width=3.0)
    body = [("Ship v1 to testers", 160, set()), ("Fix export bug", 192, set()), ("Design review Weds", 224, set()),
            ("Vendor delay (2 wks)", 352, set()), ("Budget tight", 384, {"tight"}),
            ("Sam: pen tests", 544, set()), ("Ana: release notes", 576, set())]
    for s, y, h in body:
        w, hh = words(s, 256, y - 4, 26, BLACK, hl=h, width=2.6)
        st += w
        hl += hh
    return Page(PAT_CORNELL, PAPER_WHITE, hl + st)

def svg_page(path, pg, size=A4P):
    """Vector render of a demo page (paper, ruling and ink) for docs art."""
    w, h = size
    paper = {PAPER_WHITE: "#ffffff", PAPER_CREAM: "#fbf6e9", PAPER_DARK: "#1f2124"}[pg.paper]
    dark = pg.paper == PAPER_DARK
    lc = "rgba(255,255,255,0.20)" if dark else "rgba(80,112,160,0.30)"
    strong = "rgba(229,115,115,0.60)" if dark else "rgba(217,83,79,0.60)"
    o = [f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" width="{w}" height="{h}">',
         f'<rect width="{w}" height="{h}" fill="{paper}"/>']
    if pg.pattern in (PAT_LINED, PAT_GRID, PAT_CORNELL, PAT_TODO):
        y = GRID
        while y < h:
            o.append(f'<line x1="0" y1="{y:.0f}" x2="{w}" y2="{y:.0f}" stroke="{lc}" stroke-width="1"/>')
            y += GRID
    if pg.pattern == PAT_GRID:
        x = GRID
        while x < w:
            o.append(f'<line x1="{x:.0f}" y1="0" x2="{x:.0f}" y2="{h}" stroke="{lc}" stroke-width="1"/>')
            x += GRID
    if pg.pattern == PAT_DOTS:
        dc = "rgba(255,255,255,0.45)" if dark else "rgba(80,96,128,0.5)"
        y = GRID
        while y < h:
            x = GRID
            while x < w:
                o.append(f'<circle cx="{x:.0f}" cy="{y:.0f}" r="1.3" fill="{dc}"/>')
                x += GRID
            y += GRID
    if pg.pattern == PAT_CORNELL:
        o.append(f'<line x1="{GRID*7:.0f}" y1="0" x2="{GRID*7:.0f}" y2="{h}" stroke="{strong}" stroke-width="2"/>')
        o.append(f'<line x1="0" y1="{GRID*3:.0f}" x2="{w}" y2="{GRID*3:.0f}" stroke="{strong}" stroke-width="2"/>')
    if pg.pattern == PAT_TODO:
        y = GRID
        while y < h + GRID:
            o.append(f'<rect x="{GRID:.0f}" y="{y-GRID+8:.0f}" width="16" height="16" fill="none" stroke="{strong}" stroke-width="1.6"/>')
            y += GRID
    for s in pg.strokes:
        col = s.color & 0xFFFFFF
        pts = " ".join(f"{x:.1f},{y:.1f}" for x, y, _ in s.pts)
        if s.hl:
            o.append(f'<polyline points="{pts}" fill="none" stroke="#{col:06x}" stroke-opacity="0.38" stroke-width="{s.width:.1f}" stroke-linecap="square" stroke-linejoin="round"/>')
        else:
            o.append(f'<polyline points="{pts}" fill="none" stroke="#{col:06x}" stroke-width="{s.width*0.82:.2f}" stroke-linecap="round" stroke-linejoin="round"/>')
    o.append("</svg>")
    Path(path).write_text("\n".join(o), encoding="utf-8")


def main(out):
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    books = [
        ("biology", "Biology 101", 0xFF00796B, 1, [biology_page1(), biology_page2()]),
        ("weekly", "Weekly Plan", 0xFFEF6C00, 1, [weekly_page()]),
        ("sketch", "Sketchbook", 0xFF37474F, 1, [sketch_page()]),
        ("meeting", "Meeting Notes", 0xFF6A1B9A, 1, [meeting_page()]),
    ]
    for i, (key, title, color, fmt, pages) in enumerate(books):
        write_notebook(out / f"{key}.inkpad", title, color, fmt, pages, age=i * 60000)
        for i, pg in enumerate(pages, 1):
            preview(out / f"{key}-p{i}.png", pg)
            svg_page(out / f"{key}-p{i}.svg", pg)
            if hasattr(pg, "n_title"):  # same page with the handwriting removed (for the "converted to text" step)
                svg_page(out / f"{key}-p{i}-title.svg", Page(pg.pattern, pg.paper, pg.strokes[:pg.n_title]))
        print("wrote", key, sum(len(p.strokes) for p in pages), "strokes")


if __name__ == "__main__":
    main(sys.argv[1] if len(sys.argv) > 1 else "demo_out")
