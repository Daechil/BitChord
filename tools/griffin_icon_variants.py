#!/usr/bin/env python3
"""Restyles the icon picker's variants (glass, neon, monochrome) with Griffin's mark.

The variants are raster art: a frame (glass squircle, neon ring...) with
BitChord's three arcs drawn on it in that style -- a sheen, a tube glow, a
shadow. Rather than redraw each by hand, this reads the original art from git
(upstream's tag, so it can always be run again) and, for every variant:

1. renders the old mark exactly where it was, and paints the frame back in
   under it (inpainting from just outside its glow);
2. measures what the old mark added to the frame -- per height through the
   mark and per distance from its edge, inside and out -- which is the style;
3. draws Griffin's mark (tools/griffin_icon.py) with that same style.

    python3 tools/griffin_icon_variants.py [--preview out.png]

Needs numpy, scipy, opencv-python-headless, cairosvg and Pillow.
"""
import io
import os
import re
import subprocess
import sys

import cairosvg
import cv2
import numpy as np
from PIL import Image
from scipy import ndimage

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import griffin_icon as mark  # noqa: E402

ROOT = mark.ROOT
RES = mark.RES
UPSTREAM = "v1.10.1"
SIZE = 432  # xxxhdpi; the other densities are scaled down from it
DENSITIES = (("mdpi", 108), ("hdpi", 162), ("xhdpi", 216), ("xxhdpi", 324), ("xxxhdpi", 432))
OUT_BAND = 16  # px around the mark that carry its shadow or glow
Y_BINS, IN_BINS = 24, 10
Y_SMOOTH = 4.0  # rows; wider than one old arc, narrower than the whole mark


def git_bytes(path):
    return subprocess.run(["git", "-C", ROOT, "show", f"{UPSTREAM}:{path}"], check=True, capture_output=True).stdout


def old_mark_svg():
    xml = git_bytes("app/src/main/res/drawable/ic_launcher_foreground.xml").decode()
    d = re.search(r'android:pathData="([^"]+)"', xml).group(1)
    # Same transform as the old launcher foreground: scaled 0.66 about the centre.
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{SIZE}" height="{SIZE}" viewBox="0 0 1024 1024">'
            f'<g transform="translate(512 512) scale(0.66) translate(-512 -512)"><path fill="#fff" d="{d}"/></g></svg>')


def new_mark_svg():
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{SIZE}" height="{SIZE}" viewBox="0 0 1024 1024">'
            f'{mark.svg_glyph(mark.LAUNCHER)}</svg>')


def coverage(svg):
    png = cairosvg.svg2png(bytestring=svg.encode())
    return np.asarray(Image.open(io.BytesIO(png)).convert("RGBA"), dtype=np.float32)[..., 3] / 255.0


class Geometry:
    def __init__(self, cov):
        self.cov = cov
        inside = cov >= 0.5
        self.d_in = ndimage.distance_transform_edt(inside)
        self.d_out = ndimage.distance_transform_edt(~inside)
        ys, _ = np.where(inside)
        self.y0, self.y1 = ys.min(), ys.max()
        # A stroke's half width: the deepest point of the thin parts, not the note head.
        self.half = max(np.percentile(self.d_in[inside], 90), 1.0)
        yy = np.arange(cov.shape[0], dtype=np.float32)[:, None] * np.ones_like(cov)
        self.yn = np.clip((yy - self.y0) / max(self.y1 - self.y0, 1), 0, 1)

    def bins(self):
        yb = np.minimum((self.yn * Y_BINS).astype(int), Y_BINS - 1)
        ib = np.minimum((self.d_in / self.half * IN_BINS).astype(int), IN_BINS - 1)
        ob = np.minimum(self.d_out.astype(int), OUT_BAND)
        return yb, ib, ob


def premul(rgba):
    out = rgba.copy()
    out[..., :3] *= rgba[..., 3:4] / 255.0
    return out


def unpremul(p):
    out = p.copy()
    a = np.clip(p[..., 3:4], 1e-3, 255)
    out[..., :3] = np.where(p[..., 3:4] > 0.5, p[..., :3] * 255.0 / a, 0)
    return np.clip(out, 0, 255)


def inpaint(p, region):
    mask = region.astype(np.uint8) * 255
    out = np.empty_like(p)
    rgb = np.clip(p[..., :3], 0, 255).astype(np.uint8)
    out[..., :3] = cv2.inpaint(rgb, mask, 9, cv2.INPAINT_TELEA).astype(np.float32)
    a = np.clip(p[..., 3], 0, 255).astype(np.uint8)
    out[..., 3] = cv2.inpaint(a, mask, 9, cv2.INPAINT_TELEA).astype(np.float32)
    return out


def table(values, keys, shape):
    """Mean of [values] per key; empty cells take their nearest filled neighbour."""
    sums = np.zeros(shape + (4,), np.float64)
    counts = np.zeros(shape, np.float64)
    np.add.at(sums, keys, values)
    np.add.at(counts, keys, 1)
    filled = counts > 0
    mean = np.where(filled[..., None], sums / np.maximum(counts, 1)[..., None], 0)
    if not filled.all():
        idx = ndimage.distance_transform_edt(~filled, return_distances=False, return_indices=True)
        mean = mean[tuple(idx)]
    return mean.astype(np.float32)


def restyle(img, old, new):
    p = premul(np.asarray(img.convert("RGBA"), dtype=np.float32))
    region = (old.d_out <= OUT_BAND + 2)
    frame = inpaint(p, region)
    delta = p - frame
    yb, ib, ob = old.bins()
    ins = old.cov >= 0.5
    band = (~ins) & (old.d_out <= OUT_BAND)
    lut_in = table(delta[ins], (yb[ins], ib[ins]), (Y_BINS, IN_BINS))
    # The glow or shadow outside depends only on distance: keyed by height too, the
    # neighbouring arcs of the old mark bled into it as streaks.
    lut_out = table(delta[band], (np.zeros_like(ob[band]), ob[band]), (1, OUT_BAND + 1))
    # The old mark was three arcs, each with its own highlight and shadow; read row by
    # row that cycle would stamp stripes down Griffin's stem. Keep only the slow change
    # down the mark (the glass fades towards the bottom) and blend between rows.
    lut_in = ndimage.gaussian_filter1d(lut_in, sigma=Y_SMOOTH, axis=0, mode="nearest")
    _, nib, nob = new.bins()
    yf = np.clip(new.yn * Y_BINS - 0.5, 0, Y_BINS - 1)
    y0 = np.floor(yf).astype(int)
    y1 = np.minimum(y0 + 1, Y_BINS - 1)
    w = (yf - y0)[..., None]
    add_in = lut_in[y0, nib] * (1 - w) + lut_in[y1, nib] * w
    add_out = np.where((new.d_out <= OUT_BAND)[..., None], lut_out[np.zeros_like(nob), nob], 0)
    c = new.cov[..., None]
    out = frame + c * add_in + (1 - c) * add_out
    out[..., 3] = np.clip(out[..., 3], 0, 255)
    out[..., :3] = np.clip(out[..., :3], 0, out[..., 3:4])
    return Image.fromarray(unpremul(out).round().astype(np.uint8), "RGBA")


def variants():
    names = set()
    for f in os.listdir(os.path.join(RES, "mipmap-xxxhdpi")):
        if f.endswith("_foreground.png") or f == "ic_glass_monochrome.png":
            names.add(f[:-4])
    return sorted(names)


def main():
    old = Geometry(coverage(old_mark_svg()))
    new = Geometry(coverage(new_mark_svg()))
    done = {}
    for name in variants():
        src = Image.open(io.BytesIO(git_bytes(f"app/src/main/res/mipmap-xxxhdpi/{name}.png")))
        if src.size != (SIZE, SIZE):
            src = src.resize((SIZE, SIZE), Image.LANCZOS)
        out = restyle(src, old, new)
        done[name] = out
        for dens, px in DENSITIES:
            im = out if px == SIZE else out.resize((px, px), Image.LANCZOS)
            im.save(os.path.join(RES, f"mipmap-{dens}", f"{name}.png"), optimize=True)
        print("restyled", name)
    if "--preview" in sys.argv:
        preview(sys.argv[sys.argv.index("--preview") + 1])


def preview(path):
    xmls = sorted(f for f in os.listdir(os.path.join(RES, "mipmap-anydpi")) if f.endswith(".xml"))
    cols, cell = 8, 230
    sheet = Image.new("RGBA", (cols * cell, ((len(xmls) + cols - 1) // cols) * cell), (230, 230, 230, 255))
    for i, x in enumerate(xmls):
        s = open(os.path.join(RES, "mipmap-anydpi", x)).read()
        canvas = Image.new("RGBA", (SIZE, SIZE), (250, 60, 80, 255))
        if "neon" in x:
            canvas = Image.new("RGBA", (SIZE, SIZE), (0, 0, 0, 255))
        if "monochrome" in x:
            canvas = Image.new("RGBA", (SIZE, SIZE), (240, 240, 240, 255))
        for layer in ("background", "foreground"):
            m = re.search(layer + r' android:drawable="@(\w+)/(\w+)"', s)
            if m and m.group(1) == "mipmap":
                f = os.path.join(RES, "mipmap-xxxhdpi", m.group(2) + ".png")
                if os.path.exists(f):
                    canvas.alpha_composite(Image.open(f).convert("RGBA"))
            elif m and m.group(2) == "ic_launcher_foreground":
                png = cairosvg.svg2png(bytestring=new_mark_svg().encode())
                canvas.alpha_composite(Image.open(io.BytesIO(png)).convert("RGBA"))
        sheet.alpha_composite(canvas.resize((216, 216), Image.LANCZOS), ((i % cols) * cell + 7, (i // cols) * cell + 7))
    sheet.save(path)


if __name__ == "__main__":
    main()
