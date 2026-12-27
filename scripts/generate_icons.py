"""Generates unified SLT Desktop Control Remote icons for Windows (.ico) and Android (mipmap PNGs)."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parents[1]

def render_icon(size: int, full_bleed: bool = False) -> Image.Image:
    scale = 4
    s = size * scale
    img = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    draw = ImageDraw.Draw(img)

    # Background rounded dark slate card
    bg_color = (14, 17, 23, 255)
    border_color = (255, 107, 44, 255)
    accent = (255, 118, 46, 255)
    accent_light = (255, 168, 92, 255)
    screen_fill = (24, 30, 40, 255)

    pad = 0 if full_bleed else int(s * 0.04)
    radius = 0 if full_bleed else int(s * 0.22)
    draw.rounded_rectangle([pad, pad, s - pad, s - pad], radius=radius, fill=bg_color)

    # Subtle ambient orange glow behind monitor
    glow = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gd.ellipse([int(s * 0.16), int(s * 0.14), int(s * 0.84), int(s * 0.78)], fill=(255, 107, 44, 52))
    glow = glow.filter(ImageFilter.GaussianBlur(radius=int(s * 0.09)))
    img = Image.alpha_composite(img, glow)
    draw = ImageDraw.Draw(img)

    if not full_bleed:
        stroke_w = max(2, int(s * 0.022))
        draw.rounded_rectangle([pad + stroke_w // 2, pad + stroke_w // 2, s - pad - stroke_w // 2, s - pad - stroke_w // 2],
                               radius=radius, outline=(255, 107, 44, 140), width=stroke_w)

    # Desktop monitor (upper-left to center)
    mx1, my1, mx2, my2 = int(s * 0.15), int(s * 0.20), int(s * 0.77), int(s * 0.62)
    mw = max(3, int(s * 0.036))
    draw.rounded_rectangle([mx1, my1, mx2, my2], radius=int(s * 0.055), fill=screen_fill, outline=accent, width=mw)

    # Monitor stand
    cx = (mx1 + mx2) // 2
    draw.rectangle([cx - int(s * 0.045), my2, cx + int(s * 0.045), int(s * 0.71)], fill=accent)
    draw.rounded_rectangle([cx - int(s * 0.14), int(s * 0.69), cx + int(s * 0.14), int(s * 0.745)], radius=int(s * 0.025), fill=accent)

    # Subtle UI lines & cursor arrow inside monitor
    draw.rounded_rectangle([int(s * 0.22), int(s * 0.28), int(s * 0.48), int(s * 0.335)], radius=int(s * 0.015), fill=(62, 76, 98, 255))
    draw.rounded_rectangle([int(s * 0.22), int(s * 0.37), int(s * 0.40), int(s * 0.415)], radius=int(s * 0.015), fill=(45, 56, 74, 255))

    # Crisp cursor arrow on screen
    cursor = [
        (int(s * 0.49), int(s * 0.35)),
        (int(s * 0.49), int(s * 0.54)),
        (int(s * 0.545), int(s * 0.49)),
        (int(s * 0.595), int(s * 0.56)),
        (int(s * 0.625), int(s * 0.54)),
        (int(s * 0.575), int(s * 0.47)),
        (int(s * 0.635), int(s * 0.465)),
    ]
    draw.polygon(cursor, fill=(245, 248, 252, 255))

    # Smartphone overlay on bottom-right (touch controller)
    px1, py1, px2, py2 = int(s * 0.59), int(s * 0.43), int(s * 0.86), int(s * 0.84)
    # Dark knockout halo around phone
    halo = int(s * 0.025)
    draw.rounded_rectangle([px1 - halo, py1 - halo, px2 + halo, py2 + halo], radius=int(s * 0.07), fill=bg_color)
    draw.rounded_rectangle([px1, py1, px2, py2], radius=int(s * 0.055), fill=(18, 23, 32, 255), outline=accent_light, width=max(3, int(s * 0.032)))

    # Phone mini-screen + touch pulse dot
    draw.rounded_rectangle([px1 + int(s * 0.035), py1 + int(s * 0.06), px2 - int(s * 0.035), py2 - int(s * 0.075)],
                           radius=int(s * 0.02), fill=(30, 38, 52, 255))
    pcx, pcy = (px1 + px2) // 2, (py1 + py2) // 2
    r1, r2 = int(s * 0.055), int(s * 0.028)
    draw.ellipse([pcx - r1, pcy - r1, pcx + r1, pcy + r1], outline=accent, width=max(2, int(s * 0.018)))
    draw.ellipse([pcx - r2, pcy - r2, pcx + r2, pcy + r2], fill=accent_light)
    # Phone bottom pill
    draw.rounded_rectangle([pcx - int(s * 0.045), py2 - int(s * 0.048), pcx + int(s * 0.045), py2 - int(s * 0.028)],
                           radius=int(s * 0.01), fill=(150, 165, 185, 220))

    return img.resize((size, size), Image.Resampling.LANCZOS)


def main():
    win_assets = ROOT / "windows" / "SltDesktopControlRemote.Host" / "Assets"
    win_assets.mkdir(parents=True, exist_ok=True)

    icon_512 = render_icon(512, full_bleed=False)
    icon_512.save(win_assets / "app-icon.png")

    ico_sizes = [16, 24, 32, 48, 64, 128, 256]
    ico_images = [render_icon(sz, full_bleed=False) for sz in ico_sizes]
    ico_images[-1].save(win_assets / "app.ico", format="ICO", sizes=[(sz, sz) for sz in ico_sizes])

    # Android mipmap icons
    res_root = ROOT / "android" / "app" / "src" / "main" / "res"
    densities = {
        "mipmap-mdpi": 48,
        "mipmap-hdpi": 72,
        "mipmap-xhdpi": 96,
        "mipmap-xxhdpi": 144,
        "mipmap-xxxhdpi": 192,
    }
    for folder, px in densities.items():
        d = res_root / folder
        d.mkdir(parents=True, exist_ok=True)
        render_icon(px, full_bleed=False).save(d / "ic_launcher.png")
        render_icon(px, full_bleed=False).save(d / "ic_launcher_round.png")

    # Adaptive icon foreground (432px xxxhdpi safe zone)
    fg_dir = res_root / "drawable-nodpi"
    fg_dir.mkdir(parents=True, exist_ok=True)
    canvas = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
    inner = render_icon(288, full_bleed=False)
    canvas.paste(inner, (72, 72), inner)
    canvas.save(fg_dir / "ic_launcher_foreground.png")

    print("Icons generated successfully.")

if __name__ == "__main__":
    main()
