"""Copy your redrawn images from art/new/ into the app, at every size Android needs.

Usage (from the project folder):  python tools/import_art.py

Each art/new/<name>.png (or .webp) replaces every app/src/main/res/*/<name>.png. It is scaled to
fit each existing file's pixel size (keeping its proportions, padding with transparency), so
layouts don't shift. Draw big (2x the reference size or more) and it will be scaled down cleanly.

The notification icons must be white on transparent. If one is drawn with black lines, those
lines are made see-through (how bright each pixel is becomes how solid it is), so it still reads.
"""
import glob
import os
import sys

from PIL import Image, ImageChops

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
NEW = os.path.join(ROOT, "art", "new")
RES = os.path.join(ROOT, "app", "src", "main", "res")
# Android shows these as one-colour silhouettes, using only their transparency
SILHOUETTES = {"ic_stat_name", "ic_reply_notification", "ic_tick_notification"}


def fit(src: Image.Image, size):
    w, h = size
    im = src.copy()
    im.thumbnail((w, h), Image.LANCZOS)
    out = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    out.paste(im, ((w - im.width) // 2, (h - im.height) // 2), im)
    return out


def silhouette(src: Image.Image) -> Image.Image:
    """White, as solid as each pixel is bright: white parts stay, black lines become see-through."""
    light = src.convert("RGB").convert("L")
    out = Image.new("RGBA", src.size, (255, 255, 255, 0))
    out.putalpha(ImageChops.multiply(light, src.getchannel("A")))
    return out


DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}


def trimmed(im: Image.Image) -> Image.Image:
    return im.crop(im.getchannel("A").point(lambda v: 255 if v > 24 else 0).getbbox())


def on_canvas(art: Image.Image, px: int, art_dp: float) -> Image.Image:
    """[art] centred on a 108dp adaptive-icon layer [px] wide, [art_dp] across."""
    out = Image.new("RGBA", (px, px), (0, 0, 0, 0))
    a = art.copy(); a.thumbnail((round(px * art_dp / 108),) * 2, Image.LANCZOS)
    out.alpha_composite(a, ((px - a.width) // 2, (px - a.height) // 2))
    return out


def adaptive_icon(sources):
    """
    Builds the layers phones use to shape the app icon (circle, squircle...): the drawing as the
    foreground over black, and the notification silhouette as the one-colour "themed" icon.
    Also writes the 512px Play Store icon to store/.
    """
    if "ic_launcher" in sources:
        art = trimmed(Image.open(sources["ic_launcher"]).convert("RGBA"))
        for dens, k in DENSITIES.items():
            on_canvas(art, round(108 * k), 76).save(os.path.join(RES, f"mipmap-{dens}", "ic_launcher_foreground.png"), optimize=True)
        play = Image.new("RGBA", (512, 512), (0, 0, 0, 255))
        a = art.copy(); a.thumbnail((512, 512), Image.LANCZOS)          # the drawing's own frame fills the square
        play.alpha_composite(a, ((512 - a.width) // 2, (512 - a.height) // 2))
        os.makedirs(os.path.join(ROOT, "store"), exist_ok=True)
        play.convert("RGB").save(os.path.join(ROOT, "store", "icon-512.png"))
        print("ic_launcher: adaptive foreground + store/icon-512.png")
    if "ic_stat_name" in sources:
        mono = trimmed(silhouette(Image.open(sources["ic_stat_name"]).convert("RGBA")))
        for dens, k in DENSITIES.items():
            on_canvas(mono, round(108 * k), 48).save(os.path.join(RES, f"mipmap-{dens}", "ic_launcher_monochrome.png"), optimize=True)
        print("ic_stat_name: themed-icon layer")


def main():
    done, unknown = 0, []
    sources = {}
    for path in sorted(glob.glob(os.path.join(NEW, "*.png")) + glob.glob(os.path.join(NEW, "*.webp"))):
        sources.setdefault(os.path.splitext(os.path.basename(path))[0], path)   # a .png wins over a .webp
    for stem, path in sorted(sources.items()):
        name = stem + ".png"
        targets = glob.glob(os.path.join(RES, "drawable*", name)) + glob.glob(os.path.join(RES, "mipmap*", name))
        if not targets:
            unknown.append(name)
            continue
        src = Image.open(path).convert("RGBA")
        if stem in SILHOUETTES:
            src = silhouette(src)
        for t in targets:
            fit(src, Image.open(t).size).save(t, optimize=True)
        print(f"{name}: {len(targets)} file(s)")
        done += 1
    adaptive_icon(sources)
    print(f"\n{done} image(s) imported.")
    if unknown:
        print("Not used by the app (check the name):", ", ".join(unknown))
        sys.exit(1)


if __name__ == "__main__":
    main()
