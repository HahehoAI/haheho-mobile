#!/usr/bin/env python3
"""
Makes every app icon and launch screen size for one app from a single
1024x1024 icon (square, no transparency, no rounded corners).

    python3 scripts/make-app-icons.py jhc assets/jhc/icon.png "#2F6F73"
    python3 scripts/make-app-icons.py jhc assets/jhc/icon.png "#2F6F73" --foreground assets/jhc/foreground.png

The colour is the Android adaptive-icon background. --foreground is an optional
1024x1024 PNG for Android's adaptive icon, already padded (artwork in the middle
~2/3, transparent around it); without it the full icon is shrunk into the safe zone.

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

from PIL import Image, ImageDraw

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
        splash(icon, w, h).save(res / folder / "splash.png")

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
