#!/usr/bin/env python3
"""Renders the Pocket Agents web icons (PNG + ICO) with no dependencies.

Same mark as the Android adaptive icon: a prompt chevron and cursor on an indigo square.
Usage: python3 make_icons.py <output-dir>
"""
import math
import struct
import sys
import zlib
from pathlib import Path

START = (0x1E, 0x1B, 0x4B)
END = (0x4F, 0x46, 0xE5)
WHITE = (0xFF, 0xFF, 0xFF)
CURSOR = (0xA5, 0xB4, 0xFC)
# Shapes in a 108-unit box, matching ic_launcher_foreground.xml (scaled up to fill the icon).
CHEVRON = [((37, 39), (53, 54)), ((53, 54), (37, 69))]
UNDERSCORE = [((59, 69), (73, 69))]
STROKE = 7.5 / 2


def seg_dist(px, py, a, b):
    (ax, ay), (bx, by) = a, b
    dx, dy = bx - ax, by - ay
    t = max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / (dx * dx + dy * dy)))
    return math.hypot(px - (ax + t * dx), py - (ay + t * dy))


def render(size, rounded=True):
    ss = 4
    scale = 108 / size
    zoom = 1.45  # the adaptive-icon safe zone is small; zoom the mark for flat icons
    radius = size * 0.22 if rounded else 0
    rows = []
    for y in range(size):
        row = bytearray([0])
        for x in range(size):
            acc = [0.0, 0.0, 0.0, 0.0]
            for sy in range(ss):
                for sx in range(ss):
                    fx = x + (sx + 0.5) / ss
                    fy = y + (sy + 0.5) / ss
                    # rounded-square mask
                    cx = min(max(fx, radius), size - radius)
                    cy = min(max(fy, radius), size - radius)
                    if radius and math.hypot(fx - cx, fy - cy) > radius:
                        continue
                    t = (fx + fy) / (2 * size)
                    color = tuple(START[i] + (END[i] - START[i]) * t for i in range(3))
                    ux = 54 + (fx * scale - 54) / zoom
                    uy = 54 + (fy * scale - 54) / zoom
                    if any(seg_dist(ux, uy, a, b) <= STROKE for a, b in CHEVRON):
                        color = WHITE
                    elif any(seg_dist(ux, uy, a, b) <= STROKE for a, b in UNDERSCORE):
                        color = CURSOR
                    for i in range(3):
                        acc[i] += color[i]
                    acc[3] += 255
            n = ss * ss
            alpha = acc[3] / n
            if alpha:
                cov = acc[3] / 255
                row += bytes(int(acc[i] / cov) for i in range(3)) + bytes([int(alpha)])
            else:
                row += bytes(4)
        rows.append(bytes(row))
    return png(size, size, b"".join(rows))


def png(w, h, raw):
    def chunk(kind, data):
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    return (
        b"\x89PNG\r\n\x1a\n"
        + chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0))
        + chunk(b"IDAT", zlib.compress(raw, 9))
        + chunk(b"IEND", b"")
    )


def ico(images):
    header = struct.pack("<HHH", 0, 1, len(images))
    offset = 6 + 16 * len(images)
    entries, blobs = b"", b""
    for size, data in images:
        entries += struct.pack("<BBBBHHII", size % 256, size % 256, 0, 0, 1, 32, len(data), offset)
        offset += len(data)
        blobs += data
    return header + entries + blobs


def main():
    out = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    out.mkdir(parents=True, exist_ok=True)
    for name, size in [
        ("favicon-16x16.png", 16),
        ("favicon-32x32.png", 32),
        ("apple-touch-icon.png", 180),
        ("icon-192x192.png", 192),
        ("icon-512x512.png", 512),
    ]:
        (out / name).write_bytes(render(size, rounded=name != "apple-touch-icon.png"))
    (out / "favicon.ico").write_bytes(ico([(s, render(s)) for s in (16, 32, 48)]))


if __name__ == "__main__":
    main()
