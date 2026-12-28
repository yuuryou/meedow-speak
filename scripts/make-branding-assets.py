#!/usr/bin/env python3
"""Regenerate the Meedow Speak launcher and bubble artwork from icon/meedow-speak-icon.png.

The supplied PNG is the single source of truth for the branding artwork. This script
turns it into the density buckets the app ships, so a new icon only ever needs the PNG
replaced and this script re-run.

What it produces, all under app/src/main/res:

  mipmap-anydpi-v26/ic_launcher.xml, ic_launcher_round.xml
      Adaptive icons. Background is the solid deep teal #123E38; foreground is the
      artwork. There is no <monochrome> layer: the art is white + black + orange and
      cannot be reduced to one tint without losing the cat.

  mipmap-<density>/ic_launcher_foreground.png
      Adaptive foreground layer, 108dp canvas, artwork scaled into the 66dp safe
      circle so no launcher mask can clip the sound waves.

  mipmap-<density>/ic_launcher.png, ic_launcher_round.png
      48dp legacy fallbacks for anything that ignores adaptive icons: the artwork
      composited onto a solid teal rounded square / circle.

  drawable-<density>/ic_bubble_cat.png
      The floating dictation bubble artwork, transparent, sized for the 60dp bubble.
      The solid backing is the bubble's own circle background (teal when idle, red
      while recording), so the white sound waves always sit on a solid colour.

Two things this script does on purpose:

  * It strips a faint ghost outline left over from the previous opaque icon. Those
    pixels sit within ~73px of the canvas edge, outside the artwork, and would
    otherwise show as a pale halo on the teal backing.
  * It resamples with premultiplied alpha. The transparent pixels in the source carry
    near-white RGB, and averaging straight alpha would bleed that white into the
    edges of the artwork.

No third-party dependency: PNG decode and encode are done with zlib and struct.
"""

import json
import math
import os
import struct
import zlib

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "icon", "meedow-speak-icon.png")
RES = os.path.join(ROOT, "app", "src", "main", "res")

TEAL = (0x12, 0x3E, 0x38)  # existing deep teal, used as the solid backing

# name -> density scale relative to mdpi
DENSITIES = [("mdpi", 1.0), ("hdpi", 1.5), ("xhdpi", 2.0), ("xxhdpi", 3.0), ("xxxhdpi", 4.0)]

ADAPTIVE_CANVAS_DP = 108   # adaptive icon layer size
ADAPTIVE_SAFE_DP = 66      # circle guaranteed visible under every launcher mask
LEGACY_DP = 48             # legacy launcher icon size
BUBBLE_DP = 60             # floating bubble hit zone

# Fraction of the target that the artwork's enclosing circle may fill.
FOREGROUND_FILL = ADAPTIVE_SAFE_DP / ADAPTIVE_CANVAS_DP
LEGACY_FILL = 0.74
ROUND_FILL = 0.78
BUBBLE_FILL = 0.86


def decode_png(path):
    """Minimal PNG reader: 8-bit, non-interlaced, RGB or RGBA. Returns (w, h, rgba)."""
    data = open(path, "rb").read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise SystemExit("not a PNG: " + path)
    pos, idat = 8, bytearray()
    width = height = depth = colour = None
    while pos < len(data):
        length = struct.unpack(">I", data[pos:pos + 4])[0]
        kind = data[pos + 4:pos + 8]
        body = data[pos + 8:pos + 8 + length]
        if kind == b"IHDR":
            width, height, depth, colour, _, _, interlace = struct.unpack(">IIBBBBB", body)
            if depth != 8 or interlace != 0 or colour not in (2, 6):
                raise SystemExit("unsupported PNG variant: depth=%s colour=%s" % (depth, colour))
        elif kind == b"IDAT":
            idat += body
        pos += 12 + length
    channels = 4 if colour == 6 else 3
    raw = zlib.decompress(bytes(idat))
    stride = width * channels
    out = bytearray(width * height * 4)
    previous = bytearray(stride)
    i = 0
    for y in range(height):
        filter_type = raw[i]
        i += 1
        line = bytearray(raw[i:i + stride])
        i += stride
        if filter_type == 1:
            for x in range(channels, stride):
                line[x] = (line[x] + line[x - channels]) & 0xFF
        elif filter_type == 2:
            for x in range(stride):
                line[x] = (line[x] + previous[x]) & 0xFF
        elif filter_type == 3:
            for x in range(stride):
                left = line[x - channels] if x >= channels else 0
                line[x] = (line[x] + ((left + previous[x]) >> 1)) & 0xFF
        elif filter_type == 4:
            for x in range(stride):
                left = line[x - channels] if x >= channels else 0
                up = previous[x]
                upleft = previous[x - channels] if x >= channels else 0
                pa, pb, pc = abs(up - upleft), abs(left - upleft), abs(left + up - 2 * upleft)
                pred = left if (pa <= pb and pa <= pc) else (up if pb <= pc else upleft)
                line[x] = (line[x] + pred) & 0xFF
        base = y * width * 4
        if channels == 4:
            out[base:base + stride] = line
        else:
            for x in range(width):
                out[base + x * 4:base + x * 4 + 3] = line[x * 3:x * 3 + 3]
                out[base + x * 4 + 3] = 255
        previous = line
    return width, height, out


def encode_png(path, width, height, rgba):
    """Write an 8-bit RGBA PNG. Filter 0 on every row: correct, and the files are small."""
    stride = width * 4
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        raw += rgba[y * stride:(y + 1) * stride]

    def chunk(kind, body):
        return (struct.pack(">I", len(body)) + kind + body
                + struct.pack(">I", zlib.crc32(kind + body) & 0xFFFFFFFF))

    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as handle:
        handle.write(b"\x89PNG\r\n\x1a\n")
        handle.write(chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)))
        handle.write(chunk(b"IDAT", zlib.compress(bytes(raw), 9)))
        handle.write(chunk(b"IEND", b""))


def clean_and_measure(width, height, rgba):
    """Drop the ghost outline and find the artwork's enclosing circle.

    Returns (cx, cy, r, report). The circle is what gets fitted to each target, so the
    whole cat including the sound waves stays inside every mask.
    """
    def alpha(x, y):
        return rgba[(y * width + x) * 4 + 3]

    minx, miny, maxx, maxy = width, height, -1, -1
    for y in range(height):
        row = y * width * 4
        for x in range(width):
            if rgba[row + x * 4 + 3] > 200:
                minx, maxx = min(minx, x), max(maxx, x)
                miny, maxy = min(miny, y), max(maxy, y)
    if maxx < 0:
        raise SystemExit("no opaque artwork found")

    margin = 12
    removed = 0
    removed_max_alpha = 0
    for y in range(height):
        row = y * width * 4
        for x in range(width):
            if (x < minx - margin or x > maxx + margin
                    or y < miny - margin or y > maxy + margin):
                a = rgba[row + x * 4 + 3]
                if a:
                    removed += 1
                    removed_max_alpha = max(removed_max_alpha, a)
                    rgba[row + x * 4 + 3] = 0
    # Transparent pixels must not carry colour, or they tint the resampled edges.
    for i in range(0, len(rgba), 4):
        if rgba[i + 3] == 0:
            rgba[i] = rgba[i + 1] = rgba[i + 2] = 0

    points = []
    for y in range(miny, maxy + 1, 2):
        row = y * width * 4
        for x in range(minx, maxx + 1, 2):
            if rgba[row + x * 4 + 3] > 128:
                points.append((x, y))

    def cross(o, p, q):
        return (p[0] - o[0]) * (q[1] - o[1]) - (p[1] - o[1]) * (q[0] - o[0])

    points.sort()
    lower = []
    for p in points:
        while len(lower) >= 2 and cross(lower[-2], lower[-1], p) <= 0:
            lower.pop()
        lower.append(p)
    upper = []
    for p in reversed(points):
        while len(upper) >= 2 and cross(upper[-2], upper[-1], p) <= 0:
            upper.pop()
        upper.append(p)
    hull = lower[:-1] + upper[:-1]

    best = None
    for cy in range(miny, maxy + 1, 4):
        for cx in range(minx, maxx + 1, 4):
            r = max(math.hypot(cx - hx, cy - hy) for hx, hy in hull)
            if best is None or r < best[0]:
                best = (r, cx, cy)
    r, cx, cy = best
    report = {
        "source_size": [width, height],
        "art_bbox": [minx, miny, maxx, maxy],
        "art_size": [maxx - minx + 1, maxy - miny + 1],
        "ghost_pixels_removed": removed,
        "ghost_max_alpha_removed": removed_max_alpha,
        "enclosing_circle": {"cx": cx, "cy": cy, "r": round(r, 1)},
    }
    return cx, cy, r, report


def resample(rgba, width, height, cx, cy, r, out, art_diameter):
    """Place the artwork's enclosing circle, centred, into an out x out RGBA buffer.

    Box filter over the source footprint with premultiplied alpha, applied separably.
    """
    scale = art_diameter / (2.0 * r)      # destination pixels per source pixel
    inv = 1.0 / scale
    half = 0.5 * inv

    def build(count, origin):
        result = []
        for index in range(count):
            centre = (index + 0.5 - count / 2.0) * inv + origin
            lo, hi = centre - half, centre + half
            weights, total = [], 0.0
            for i in range(int(math.floor(lo)), int(math.ceil(hi))):
                w = min(hi, i + 1) - max(lo, i)
                if w > 0:
                    weights.append((i, w))
                    total += w
            result.append([(i, w / total) for i, w in weights])
        return result

    cols = build(out, cx)
    rows = build(out, cy)

    needed = set()
    for taps in rows:
        for i, _ in taps:
            needed.add(i)

    horizontal = {}
    for y in sorted(needed):
        if y < 0 or y >= height:
            continue
        base = y * width * 4
        line = [0.0] * (out * 4)
        for u in range(out):
            ar = ag = ab = aa = 0.0
            for i, w in cols[u]:
                if 0 <= i < width:
                    o = base + i * 4
                    a = rgba[o + 3]
                    if a:
                        ar += rgba[o] * a * w
                        ag += rgba[o + 1] * a * w
                        ab += rgba[o + 2] * a * w
                        aa += a * w
            o = u * 4
            line[o], line[o + 1], line[o + 2], line[o + 3] = ar, ag, ab, aa
        horizontal[y] = line

    result = bytearray(out * out * 4)
    for v in range(out):
        acc = [0.0] * (out * 4)
        for y, w in rows[v]:
            line = horizontal.get(y)
            if line is None:
                continue
            for k in range(out * 4):
                acc[k] += line[k] * w
        base = v * out * 4
        for u in range(out):
            o = u * 4
            pr, pg, pb, pa = acc[o], acc[o + 1], acc[o + 2], acc[o + 3]
            if pa <= 0.0:
                continue
            result[base + o] = max(0, min(255, int(round(pr / pa))))
            result[base + o + 1] = max(0, min(255, int(round(pg / pa))))
            result[base + o + 2] = max(0, min(255, int(round(pb / pa))))
            result[base + o + 3] = max(0, min(255, int(round(pa))))
    return result


def composite_on_backing(art, out, shape):
    """Artwork over a solid teal backing, cut to a rounded square or a circle."""
    result = bytearray(out * out * 4)
    centre = out / 2.0
    radius = out / 2.0
    corner = out * 0.22
    for v in range(out):
        for u in range(out):
            px, py = u + 0.5 - centre, v + 0.5 - centre
            if shape == "circle":
                distance = math.hypot(px, py) - radius
            else:
                qx = abs(px) - (radius - corner)
                qy = abs(py) - (radius - corner)
                distance = (math.hypot(max(qx, 0.0), max(qy, 0.0))
                            + min(max(qx, qy), 0.0) - corner)
            coverage = max(0.0, min(1.0, 0.5 - distance))
            if coverage <= 0.0:
                continue
            o = (v * out + u) * 4
            a = art[o + 3] / 255.0
            for k in range(3):
                value = art[o + k] * a + TEAL[k] * (1.0 - a)
                result[o + k] = max(0, min(255, int(round(value))))
            result[o + 3] = max(0, min(255, int(round(coverage * 255))))
    return result


ADAPTIVE_XML = """<?xml version="1.0" encoding="utf-8"?>
<!--
  Adaptive launcher icon for Meedow Speak. Generated by scripts/make-branding-assets.py
  from icon/meedow-speak-icon.png; do not hand-edit the foreground PNGs.

  The background is the solid deep teal #123E38 rather than a picture, so the white
  sound waves in the artwork always sit on a solid, high-contrast backing whatever
  mask the launcher applies.

  No <monochrome> layer: the artwork is white, black and orange, and a single-tint
  version would lose the cat.
-->
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/meedow_primary" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
</adaptive-icon>
"""


def main():
    width, height, rgba = decode_png(SRC)
    cx, cy, r, report = clean_and_measure(width, height, rgba)

    written = []

    adaptive_dir = os.path.join(RES, "mipmap-anydpi-v26")
    os.makedirs(adaptive_dir, exist_ok=True)
    for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
        path = os.path.join(adaptive_dir, name)
        with open(path, "w", encoding="utf-8") as handle:
            handle.write(ADAPTIVE_XML)
        written.append(os.path.relpath(path, ROOT))

    for bucket, scale in DENSITIES:
        # Adaptive foreground: 108dp canvas, artwork inside the 66dp safe circle.
        size = int(round(ADAPTIVE_CANVAS_DP * scale))
        art = resample(rgba, width, height, cx, cy, r, size, FOREGROUND_FILL * size)
        path = os.path.join(RES, "mipmap-" + bucket, "ic_launcher_foreground.png")
        encode_png(path, size, size, art)
        written.append(os.path.relpath(path, ROOT))

        # Legacy fallbacks: artwork on a solid teal rounded square / circle.
        legacy = int(round(LEGACY_DP * scale))
        art = resample(rgba, width, height, cx, cy, r, legacy, LEGACY_FILL * legacy)
        path = os.path.join(RES, "mipmap-" + bucket, "ic_launcher.png")
        encode_png(path, legacy, legacy, composite_on_backing(art, legacy, "rounded"))
        written.append(os.path.relpath(path, ROOT))

        art = resample(rgba, width, height, cx, cy, r, legacy, ROUND_FILL * legacy)
        path = os.path.join(RES, "mipmap-" + bucket, "ic_launcher_round.png")
        encode_png(path, legacy, legacy, composite_on_backing(art, legacy, "circle"))
        written.append(os.path.relpath(path, ROOT))

        # Bubble artwork: transparent, the bubble's own circle is the backing.
        bubble = int(round(BUBBLE_DP * scale))
        art = resample(rgba, width, height, cx, cy, r, bubble, BUBBLE_FILL * bubble)
        path = os.path.join(RES, "drawable-" + bucket, "ic_bubble_cat.png")
        encode_png(path, bubble, bubble, art)
        written.append(os.path.relpath(path, ROOT))

    report["files"] = written
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
