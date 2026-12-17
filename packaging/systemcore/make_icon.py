#!/usr/bin/env python3
"""Write a 128x128 yellow Photon-NAPA tile icon (no third-party deps)."""

from __future__ import annotations

import struct
import zlib
from pathlib import Path


def png(width: int, height: int, rgba_rows: list[bytes]) -> bytes:
    def chunk(tag: bytes, data: bytes) -> bytes:
        return (
            struct.pack(">I", len(data))
            + tag
            + data
            + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)
        )

    raw = b"".join(b"\x00" + row for row in rgba_rows)
    return b"".join(
        [
            b"\x89PNG\r\n\x1a\n",
            chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)),
            chunk(b"IDAT", zlib.compress(raw, 9)),
            chunk(b"IEND", b""),
        ]
    )


def main() -> None:
    size = 128
    cx = cy = size / 2
    outer = 54
    rows = []
    for y in range(size):
        row = bytearray()
        for x in range(size):
            dx = x + 0.5 - cx
            dy = y + 0.5 - cy
            r2 = dx * dx + dy * dy
            if r2 <= outer * outer:
                # 6238 yellow on a dark disc
                row.extend((255, 239, 0, 255))
            elif r2 <= (outer + 4) * (outer + 4):
                row.extend((20, 20, 20, 255))
            else:
                row.extend((18, 18, 22, 255))
        rows.append(bytes(row))
    out = Path(__file__).resolve().parent / "overlay" / "usr" / "share" / "photonvision-napa.png"
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_bytes(png(size, size, rows))
    print(f"Wrote {out}")


if __name__ == "__main__":
    main()
