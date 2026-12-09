from PIL import Image, ImageDraw, ImageFont
import sys
out = sys.argv[1]
B = "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"
N = 2048  # supersampled

def grad(w, h):
    g = Image.new("RGB", (w, h))
    px = g.load()
    a, b = (0x7C, 0x4D, 0xFF), (0x00, 0xE5, 0xFF)
    for y in range(h):
        for x in range(w):
            t = (x / w + (1 - y / h)) / 2  # bottom-left purple -> top-right cyan
            px[x, y] = tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))
    return g

def center_text(d, text, font, cx, y):
    l, t, r, bt = d.textbbox((0, 0), text, font=font)
    d.text((cx - (r - l) / 2 - l, y - t), text, font=font, fill="white")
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

m = mark(1024)
m.save(f"{out}/logo-1024.png")
# Android launcher sizes
import os
res = sys.argv[2]
for d, s in [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]:
    mark(s).save(f"{res}/mipmap-{d}/ic_launcher.png")
# Play Store icon 512
mark(512).save(f"{out}/play-store-512.png")
# Samsung TV icon 512x423: mark + name
tv = Image.new("RGBA", (512 * 4, 423 * 4), (0x0B, 0x0D, 0x14, 255))
mk = mark(220 * 4)
tv.paste(mk, ((tv.width - mk.width) // 2, 60 * 4), mk)
d = ImageDraw.Draw(tv)
center_text(d, "AT-gaming", ImageFont.truetype(B, 38 * 4), tv.width / 2, 302 * 4)
l = ImageFont.truetype(B, 24 * 4)
bb = d.textbbox((0, 0), "Samsung TV", font=l)
d.text((tv.width / 2 - (bb[2] - bb[0]) / 2 - bb[0], 355 * 4 - bb[1]), "Samsung TV", font=l, fill=(0x00, 0xE5, 0xFF))
tv.convert("RGB").resize((512, 423), Image.LANCZOS).save(sys.argv[3])
