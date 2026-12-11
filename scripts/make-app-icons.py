#!/usr/bin/env python3
"""
Makes every app icon and launch screen size for one app from a single
1024x1024 icon (square, no transparency, no rounded corners).

    python3 scripts/make-app-icons.py jhc assets/jhc/icon.png "#2F6F73"
    python3 scripts/make-app-icons.py jhc assets/jhc/icon.png "#2F6F73" --foreground assets/jhc/foreground.png

    python3 scripts/make-app-icons.py jhc assets/jhc/icon.png "#79C0D3" --foreground assets/jhc/foreground.png --splash-color "#F5802A"

The colour is the Android adaptive-icon background. --foreground is an optional
1024x1024 PNG for Android's adaptive icon, already padded (artwork in the middle
~2/3, transparent around it); without it the full icon is shrunk into the safe zone.
--splash-color gives the launch screens a coloured background with the icon in a
white ring and a soft shadow (Regine's launch screen design: rounded square on
iPhone, circle on Android). Without it the launch screens are white + icon.
With it, Android also gets res/values/splash.xml (@color/splash_background) and
drawable-xxxhdpi/splash_icon.png for the Android 12+ system splash; the flavor's
styles.xml has to point windowSplashScreenBackground / windowSplashScreenAnimatedIcon
at them.

Writes (Android flavor name = first argument; iOS target = its upper-case form):
  android/app/src/<app>/res/mipmap-*/ic_launcher*.png, values/ic_launcher_background.xml,
  drawable*/splash.png (white + icon)
  ios/App/App/Assets.xcassets/AppIcon-<APP>.appiconset/
  ios/App/<APP>/Splash.xcassets/Splash.imageset/
Needs Pillow (pip3 install pillow).
"""
import argparse
import json
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}
SPLASH_SIZES = {  # folder: (width, height), same as src/main
    "drawable": (480, 320),
    **{f"drawable-port-{d}": (round(320 * f), round(480 * f)) for d, f in DENSITIES.items()},
    **{f"drawable-land-{d}": (round(480 * f), round(320 * f)) for d, f in DENSITIES.items()},
}


def splash(icon, w, h, share=0.32):
    """White screen with the icon in the middle, corners rounded like an app icon."""
    img = Image.new("RGB", (w, h), "white")
    side = round(min(w, h) * share)
    scale = 4  # draw the mask large, then shrink, for smooth corners
    mask = Image.new("L", (side * scale, side * scale), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, side * scale - 1, side * scale - 1),
                                           radius=round(side * scale * 0.2237), fill=255)
    img.paste(icon.resize((side, side), Image.LANCZOS), ((w - side) // 2, (h - side) // 2),
              mask.resize((side, side), Image.LANCZOS))
    return img


# Regine's launch screen (Figma "1208 ver - launch screens"), in design points:
# iPhone frame 393x852, icon 128 (corner 22.37%), 5 white ring, centre 402 from the top;
# Android frame 412x915, icon 160 circle, 6 white ring, centred.
# Two drop shadows in a dark orange-brown: (offset y, blur, opacity).
SHADOW_RGB = (122, 46, 10)
SHADOWS = [(12, 32, 0.35), (2, 6, 0.20)]


def _shape_mask(size, shape, radius=None):
    """Smooth-edged circle or rounded-square mask, drawn large then shrunk."""
    big = size * 4
    m = Image.new("L", (big, big), 0)
    d = ImageDraw.Draw(m)
    if shape == "circle":
        d.ellipse((0, 0, big - 1, big - 1), fill=255)
    else:
        d.rounded_rectangle((0, 0, big - 1, big - 1), radius=round(radius * 4), fill=255)
    return m.resize((size, size), Image.LANCZOS)


def ringed_icon(icon, size, ring, unit, shape, shadows=SHADOWS):
    """The icon in a white ring with soft shadows, on a transparent canvas.
    Returns (image, offset of the icon's centre inside it)."""
    outer = size + 2 * ring
    pad = round(max(off + blur for off, blur, _ in shadows) * unit * 1.5) if shadows else 0
    side = outer + 2 * pad
    out = Image.new("RGBA", (side, side), (0, 0, 0, 0))
    r_in = size * 0.2237
    outer_mask = _shape_mask(outer, shape, r_in + ring)
    for off, blur, alpha in shadows:
        m = Image.new("L", (side, side), 0)
        m.paste(outer_mask, (pad, pad + round(off * unit)))
        m = m.filter(ImageFilter.GaussianBlur(blur * unit / 2))
        layer = Image.new("RGBA", (side, side), SHADOW_RGB + (0,))
        layer.putalpha(m.point(lambda v, a=alpha: round(v * a)))
        out = Image.alpha_composite(out, layer)
    white = Image.new("RGBA", (outer, outer), (255, 255, 255, 255))
    out.paste(white, (pad, pad), outer_mask)
    out.paste(icon.resize((size, size), Image.LANCZOS).convert("RGBA"), (pad + ring, pad + ring),
              _shape_mask(size, shape, r_in))
    return out, side // 2


def designed_splash(icon, w, h, color, shape, size, ring, unit, cy=None):
    """Full launch image: colour background, ringed icon centred (cy = icon centre y)."""
    img = Image.new("RGBA", (w, h), color)
    badge, c = ringed_icon(icon, size, ring, unit, shape)
    cy = h // 2 if cy is None else cy
    layer = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    layer.paste(badge, (w // 2 - c, round(cy) - c))  # may hang off the edges; paste crops
    return Image.alpha_composite(img, layer).convert("RGB")


def round_icon(icon, size):
    img = icon.resize((size, size), Image.LANCZOS).convert("RGBA")
    mask = Image.new("L", (size, size), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, size - 1, size - 1), fill=255)
    img.putalpha(mask)
    return img


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("app")
    ap.add_argument("icon")
    ap.add_argument("background")
    ap.add_argument("--foreground")
    ap.add_argument("--splash-color", help="launch screen colour, e.g. #F5802A (default: white + icon)")
    a = ap.parse_args()

    icon = Image.open(a.icon).convert("RGB")
    if icon.size != (1024, 1024):
        raise SystemExit(f"{a.icon} is {icon.size}, expected 1024x1024")
    fg_src = Image.open(a.foreground).convert("RGBA") if a.foreground else None

    res = ROOT / "android/app/src" / a.app / "res"
    for d, f in DENSITIES.items():
        out = res / f"mipmap-{d}"
        out.mkdir(parents=True, exist_ok=True)
        size = round(48 * f)
        icon.resize((size, size), Image.LANCZOS).save(out / "ic_launcher.png")
        round_icon(icon, size).save(out / "ic_launcher_round.png")
        # Adaptive foreground: 108dp canvas, only the middle 72dp is safe.
        canvas = round(108 * f)
        fg = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
        # A given foreground is already laid out for the 108dp canvas (logo padded
        # into the middle); the full icon instead is shrunk into the safe zone.
        inner = canvas if fg_src else round(canvas * 0.5)
        src = fg_src or icon.convert("RGBA")
        fg.paste(src.resize((inner, inner), Image.LANCZOS), ((canvas - inner) // 2,) * 2)
        fg.save(out / "ic_launcher_foreground.png")
    (res / "values").mkdir(parents=True, exist_ok=True)
    (res / "values/ic_launcher_background.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        f"<!-- Made by scripts/make-app-icons.py -->\n<resources>\n"
        f'    <color name="ic_launcher_background">{a.background}</color>\n</resources>\n')
    for folder, (w, h) in SPLASH_SIZES.items():
        (res / folder).mkdir(parents=True, exist_ok=True)
        if a.splash_color:
            u = min(w, h) / 412  # Android design frame is 412 wide
            img = designed_splash(icon, w, h, a.splash_color, "circle", round(160 * u), round(6 * u), u)
        else:
            img = splash(icon, w, h)
        img.save(res / folder / "splash.png")
    if a.splash_color:
        # Android 12+ system splash: background colour + a 288dp icon, of which only the
        # middle 192dp circle shows. Icon a little smaller than the 160dp design and the
        # shadow softer, so the shadow fades out before the system's circle cuts it off.
        u = 4  # xxxhdpi
        badge, c = ringed_icon(icon, 150 * u, 6 * u, u, "circle", shadows=[(4, 12, 0.30), (1, 4, 0.18)])
        canvas = Image.new("RGBA", (288 * u, 288 * u), (0, 0, 0, 0))
        canvas.paste(badge, (144 * u - c, 144 * u - c))
        (res / "drawable-xxxhdpi").mkdir(parents=True, exist_ok=True)
        canvas.save(res / "drawable-xxxhdpi" / "splash_icon.png")
        (res / "values/splash.xml").write_text(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            f"<!-- Made by scripts/make-app-icons.py -->\n<resources>\n"
            f'    <color name="splash_background">{a.splash_color}</color>\n</resources>\n')

    target = a.app.upper()
    appicon = ROOT / f"ios/App/App/Assets.xcassets/AppIcon-{target}.appiconset"
    appicon.mkdir(parents=True, exist_ok=True)
    icon.save(appicon / f"AppIcon-{target}-1024.png")
    (appicon / "Contents.json").write_text(json.dumps({
        "images": [{"filename": f"AppIcon-{target}-1024.png", "idiom": "universal",
                    "platform": "ios", "size": "1024x1024"}],
        "info": {"author": "xcode", "version": 1}}, indent=2) + "\n")

    splash_set = ROOT / f"ios/App/{target}/Splash.xcassets/Splash.imageset"
    splash_set.mkdir(parents=True, exist_ok=True)
    # iOS crops this square to the phone's shape (aspect fill), so the icon
    # looks bigger there; keep it smaller than on Android.
    if a.splash_color:
        # Shown "aspect fill" on a portrait iPhone: the square's height becomes the screen's
        # height and the sides are cut off, so size and place by the 852pt design height.
        u = 2732 / 852
        img = designed_splash(icon, 2732, 2732, a.splash_color, "rounded", round(128 * u),
                              round(5 * u), u, cy=402 * u)
    else:
        img = splash(icon, 2732, 2732, share=0.18)
    names = ["splash-2732x2732.png", "splash-2732x2732-1.png", "splash-2732x2732-2.png"]
    for n in names:
        img.save(splash_set / n)
    (splash_set / "Contents.json").write_text(json.dumps({
        "images": [{"idiom": "universal", "filename": n, "scale": f"{i + 1}x"} for i, n in enumerate(names)],
        "info": {"version": 1, "author": "xcode"}}, indent=2) + "\n")
    (splash_set.parent / "Contents.json").write_text(
        json.dumps({"info": {"version": 1, "author": "xcode"}}, indent=2) + "\n")
    print(f"Icons and splash written for {a.app} (Android) and {target} (iOS).")


if __name__ == "__main__":
    main()
