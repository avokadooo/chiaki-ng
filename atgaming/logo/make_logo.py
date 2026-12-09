"""
The AT-gaming logo (AT + SubGame on the purple-cyan square) and every place it is used.
Run from anywhere: python3 atgaming/logo/make_logo.py
"""
import os
from PIL import Image, ImageDraw, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
B = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
N = 2048  # supersampled
BG = (0x0B, 0x0D, 0x14, 255)
CYAN = (0x00, 0xE5, 0xFF)


def grad(w, h):
    g = Image.new("RGB", (w, h))
    px = g.load()
    a, b = (0x7C, 0x4D, 0xFF), CYAN
    for y in range(h):
        for x in range(w):
            t = (x / w + (1 - y / h)) / 2  # bottom-left purple -> top-right cyan
            px[x, y] = tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))
    return g


def center_text(d, text, font, cx, y, fill="white"):
    l, t, r, bt = d.textbbox((0, 0), text, font=font)
    d.text((cx - (r - l) / 2 - l, y - t), text, font=font, fill=fill)
    return bt - t


def mark(size):
    """Rounded gradient square: AT + SubGame."""
    g = grad(256, 256).resize((N, N), Image.BICUBIC)
    mask = Image.new("L", (N, N), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, N - 1, N - 1), radius=int(N * 0.22), fill=255)
    img = Image.new("RGBA", (N, N), (0, 0, 0, 0))
    img.paste(g, (0, 0), mask)
    d = ImageDraw.Draw(img)
    f1 = ImageFont.truetype(B, int(N * 0.40))
    f2 = ImageFont.truetype(B, int(N * 0.135))
    h1 = d.textbbox((0, 0), "AT", font=f1); h1 = h1[3] - h1[1]
    h2 = d.textbbox((0, 0), "SubGame", font=f2); h2 = h2[3] - h2[1]
    gap = int(N * 0.06)
    top = (N - (h1 + gap + h2)) / 2
    center_text(d, "AT", f1, N / 2, top)
    center_text(d, "SubGame", f2, N / 2, top + h1 + gap)
    return img.resize((size, size), Image.LANCZOS)


def fit_font(d, text, max_w, start):
    s = start
    while s > 8:
        f = ImageFont.truetype(B, s)
        l, _, r, _ = d.textbbox((0, 0), text, font=f)
        if r - l <= max_w:
            return f
        s -= 2
    return ImageFont.truetype(B, s)


def banner(w, h, label):
    """Wide card: mark on the left, name + platform on the right (Android TV launcher banner)."""
    k = 4
    W, H = w * k, h * k
    img = Image.new("RGBA", (W, H), BG)
    m = int(H * 0.70)
    mk = mark(m)
    pad = (H - m) // 2
    img.paste(mk, (pad, pad), mk)
    d = ImageDraw.Draw(img)
    x0 = pad + m + int(H * 0.08)
    max_w = W - x0 - int(H * 0.08)
    f1 = fit_font(d, "AT-gaming", max_w, int(H * 0.22))
    f2 = fit_font(d, label, max_w, int(H * 0.13))
    b1 = d.textbbox((0, 0), "AT-gaming", font=f1)
    b2 = d.textbbox((0, 0), label, font=f2)
    h1, h2 = b1[3] - b1[1], b2[3] - b2[1]
    gap = int(H * 0.06)
    y = (H - (h1 + gap + h2)) / 2
    d.text((x0 - b1[0], y - b1[1]), "AT-gaming", font=f1, fill="white")
    d.text((x0 - b2[0], y + h1 + gap - b2[1]), label, font=f2, fill=CYAN)
    return img.resize((w, h), Image.LANCZOS)


def save(img, *parts):
    p = os.path.join(ROOT, *parts)
    os.makedirs(os.path.dirname(p), exist_ok=True)
    img.save(p)
    print("wrote", os.path.relpath(p, ROOT))


save(mark(1024), "logo", "logo-1024.png")
save(mark(512), "logo", "play-store-512.png")

# launcher icons (phone and Android TV app)
for app in ("phone", "android-tv"):
    for dpi, s in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]:
        save(mark(s), app, "app", "src", "main", "res", f"mipmap-{dpi}", "ic_launcher.png")

# the logo inside the apps (headers, status bars, cards)
for app in ("phone", "android-tv"):
    save(mark(256), app, "app", "src", "main", "res", "drawable-nodpi", "ic_logo.png")

# Android TV launcher banner 320x180 (xhdpi)
save(banner(320, 180, "Android TV"), "android-tv", "app", "src", "main", "res", "drawable-xhdpi", "banner.png")

# Samsung TV: launcher icon 512x423 and the logo inside the app
tv = Image.new("RGBA", (512 * 4, 423 * 4), BG)
mk = mark(220 * 4)
tv.paste(mk, ((tv.width - mk.width) // 2, 60 * 4), mk)
d = ImageDraw.Draw(tv)
center_text(d, "AT-gaming", ImageFont.truetype(B, 38 * 4), tv.width / 2, 302 * 4)
center_text(d, "Samsung TV", ImageFont.truetype(B, 24 * 4), tv.width / 2, 355 * 4, fill=CYAN)
save(tv.convert("RGB").resize((512, 423), Image.LANCZOS), "samsung-tv", "icon.png")
save(mark(256), "samsung-tv", "img", "logo.png")
